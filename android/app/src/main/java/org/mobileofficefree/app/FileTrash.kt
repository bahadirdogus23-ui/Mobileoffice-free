package org.mobileofficefree.app

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File

/**
 * A file in Android's trash (MediaStore, Android 11+), as the home screen's "Trash" lists it.
 * [name] is the name it had (and gets back when restored); [expiresAt] is when Android removes it
 * for good (ms; 0 when not known); [path] is where the trashed file is now (".trashed-…").
 */
data class TrashedFile(
    val uri: Uri,
    val name: String,
    val kind: DocumentKind,
    val size: Long,
    val folder: String?,
    val expiresAt: Long,
    val path: String?,
)

/**
 * The app's view of Android's trash: what MediaStore holds as trashed (the home list's "Delete"
 * puts files there, see [FileOps.trashDirectly]), for the document types the home list shows;
 * restoring and deleting for good. Some phones' file managers (Samsung My Files) keep a trash of
 * their own and do not show MediaStore's, so the app lists it itself. What the app trashed itself
 * is also listed from its own records ([TrashRecords]) when MediaStore's trash query leaves it out. Every function does I/O:
 * call off the main thread.
 */
object FileTrash {
    /** Android 11+: MediaStore has a trash. Before that a deleted file is gone for good. */
    fun available(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

    private fun log(message: String) {
        Log.i(FILES_LOG_TAG, message)
    }

    private fun warn(message: String, e: Throwable? = null) {
        Log.w(FILES_LOG_TAG, message, e)
    }

    /** Only rows in the trash: an action never touches a file that is no longer trashed. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun onlyTrashed(): Bundle = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }

    /**
     * The trashed documents MediaStore lets the app see (every one with "All files access"; without
     * it only those the app trashed itself), most recently trashed first.
     */
    fun list(context: Context, limit: Int = 2_000): List<TrashedFile> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val extensions = DocumentKind.listedExtensions.toList()
        // The same documents as the home list (DeviceFiles.scan); folders are left out.
        val selection = "(" + extensions.joinToString(" OR ") { "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" } + ")" +
            " AND ($FORMAT_COLUMN IS NULL OR $FORMAT_COLUMN != $FORMAT_FOLDER)"
        val extras = onlyTrashed().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, extensions.map { "%.$it" }.toTypedArray())
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_EXPIRES} DESC")
        }
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_EXPIRES,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val root = Environment.getExternalStorageDirectory().path
        val out = ArrayList<TrashedFile>()
        var queryFailed: Exception? = null
        try {
            context.contentResolver.query(collection, projection, extras, null)?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val path = c.getString(5)
                    val shown = c.getString(1) ?: path?.substringAfterLast('/') ?: continue
                    // MediaStore gives the name as it was; the prefix is taken off in case a phone does not.
                    val name = FileNames.untrashedName(shown)
                    val kind = kindOf(name, c.getString(6), path) ?: continue
                    val folder = c.getString(4)?.trimEnd('/')?.ifEmpty { null }
                        ?: path?.let { File(it).parent }?.removePrefix(root)?.trimStart('/')?.ifEmpty { null }
                    out += TrashedFile(
                        uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                        name = name,
                        kind = kind,
                        size = if (c.isNull(2)) -1 else c.getLong(2),
                        folder = folder,
                        expiresAt = if (c.isNull(3)) 0 else c.getLong(3) * 1000,
                        path = path,
                    )
                }
            }
        } catch (e: Exception) {
            // The app's own records are still listed below; with none, the caller keeps what it showed.
            warn("trash: MediaStore would not list the trash", e)
            queryFailed = e
        }
        val fromMediaStore = out.size
        // What the app trashed itself and MediaStore's query left out (some phones, other file types).
        val records = TrashRecords.all(context)
        val stale = ArrayList<Uri>()
        for (r in records) {
            if (out.size >= limit) break
            if (out.any { TrashRecords.same(it.uri, r.uri) || (r.path != null && it.path == r.path) }) continue
            val found = try {
                fromRecord(context, r, root)
            } catch (e: Exception) {
                // Not known now: kept for the next look.
                continue
            }
            if (found == null) stale += r.uri else out += found
        }
        if (stale.isNotEmpty()) TrashRecords.forget(context, stale)
        queryFailed?.let { if (out.isEmpty()) throw it }
        out.sortByDescending { it.expiresAt }
        log(
            "trash: ${out.size} document(s) listed ($fromMediaStore from MediaStore, ${out.size - fromMediaStore} from the app's own " +
                "records of ${records.size}, ${stale.size} record(s) no longer in the trash): ${out.joinToString { it.name }}",
        )
        return out
    }

    private val EXPIRY = Regex("""^\.trashed-(\d+)-""")

    /**
     * A file the app trashed, as MediaStore answers for its own address (asked directly, trashed
     * rows included), or else from the trashed file itself when it is still on disk. Null when it
     * is no longer in the trash (restored elsewhere, deleted, or removed by Android); throws when
     * MediaStore did not answer and the file is not on disk (not known either way).
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun fromRecord(context: Context, r: TrashRecords.Record, root: String): TrashedFile? {
        // MediaStore's failure to answer, thrown at the end when the file is not found on disk either:
        // the record is then kept (unknown is not gone).
        var failure: Exception? = null
        if (r.uri.scheme == "content") {
            val extras = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
            val projection = arrayOf(
                MediaStore.MediaColumns.IS_TRASHED,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_EXPIRES,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.MIME_TYPE,
            )
            // 1: in the trash (the file as MediaStore has it), 0: out of it, null: no row or no answer.
            var trashed: Int? = null
            var row: TrashedFile? = null
            try {
                context.contentResolver.query(r.uri, projection, extras, null)?.use { c ->
                    if (c.moveToFirst()) {
                        trashed = c.getInt(0)
                        val path = c.getString(5)
                        val name = c.getString(1)?.let(FileNames::untrashedName) ?: r.name
                        row = TrashedFile(
                            uri = r.uri,
                            name = name,
                            kind = DocumentKind.of(name, c.getString(6)),
                            size = if (c.isNull(2)) -1 else c.getLong(2),
                            folder = c.getString(4)?.trimEnd('/')?.ifEmpty { null } ?: r.folder,
                            expiresAt = if (c.isNull(3)) 0 else c.getLong(3) * 1000,
                            path = path ?: r.path,
                        )
                    }
                }
            } catch (e: Exception) {
                warn("trash: MediaStore would not answer for record ${r.uri}", e)
                failure = e
            }
            if (trashed == 0) {
                // Out of the trash (restored from another app): nothing to show.
                log("trash: record ${r.uri} \"${r.name}\" is no longer trashed")
                return null
            }
            if (trashed == 1 && row != null) {
                log("trash: record ${r.uri} \"${r.name}\" found by its address (left out of the trash query)")
                return row
            }
        }
        // MediaStore has no row for it: the trashed file itself, if it is still there.
        val file = r.path?.let(::File)?.takeIf { it.isFile && it.name.startsWith(".trashed-") }
        if (file == null) {
            failure?.let { throw it }
            return null
        }
        val name = FileNames.untrashedName(file.name)
        log("trash: record ${r.uri} \"${r.name}\" found only on disk at ${file.path}")
        return TrashedFile(
            uri = Uri.fromFile(file),
            name = name,
            kind = DocumentKind.of(name, null),
            size = file.length(),
            folder = r.folder ?: file.parent?.removePrefix(root)?.trimStart('/')?.ifEmpty { null },
            expiresAt = EXPIRY.find(file.name)?.groupValues?.get(1)?.toLongOrNull()?.let { it * 1000 } ?: 0,
            path = file.path,
        )
    }

    /**
     * Keeps the app's own record of [media], just moved to the trash (named [name], from
     * [originalPath]), so that the trash still lists it if MediaStore's trash query does not.
     */
    fun recordTrashed(context: Context, media: Uri, name: String, originalPath: String?) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val extras = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        var trashedPath: String? = null
        var relative: String? = null
        try {
            context.contentResolver.query(
                media,
                arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.RELATIVE_PATH),
                extras,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    trashedPath = c.getString(0)
                    relative = c.getString(1)
                }
            }
        } catch (e: Exception) {
            warn("trash records: MediaStore would not answer for $media", e)
        }
        val root = Environment.getExternalStorageDirectory().path
        val folder = relative?.trimEnd('/')?.ifEmpty { null }
            ?: originalPath?.let { File(it).parent }?.removePrefix(root)?.trimStart('/')?.ifEmpty { null }
        TrashRecords.add(context, TrashRecords.Record(media, name, folder, trashedPath, System.currentTimeMillis()))
    }

    /** XML is listed only when it is a GİB e-invoice (as on the home list); it is read from its path, if the app may. */
    private fun kindOf(name: String, mime: String?, path: String?): DocumentKind? {
        if (name.endsWith(".xml", ignoreCase = true)) {
            val head = runCatching { path?.let { File(it).inputStream().use { s -> String(s.readNBytesUpTo(8 * 1024)) } } }.getOrNull()
            return if (head != null && Invoices.looksLikeUbl(head)) DocumentKind.INVOICE else null
        }
        return DocumentKind.of(name, mime).takeIf { it != DocumentKind.OTHER }
    }

    /** The name MediaStore gives [uri] now (after a restore: the name it got back), if it answers. */
    fun nameOf(context: Context, uri: Uri): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (uri.scheme == "file") return uri.lastPathSegment?.let(FileNames::untrashedName)
        val extras = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), extras, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let(FileNames::untrashedName) else null
            }
        }.getOrNull()
    }

    /**
     * Takes [uri] out of the trash (IS_TRASHED = 0: MediaStore gives the file its name and folder
     * back), which the app may do itself with "All files access" or for a file it trashed. False when
     * it may not; the caller then asks Android through [restoreRequest].
     */
    fun restoreDirectly(context: Context, uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        if (uri.scheme == "file") return restoreFile(context, uri)
        val restored = try {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
            val changed = context.contentResolver.update(uri, values, onlyTrashed())
            log("restore: $uri: $changed row(s) changed; now ${FileOps.pathOf(context, uri)?.path}")
            changed > 0
        } catch (e: Exception) {
            warn("restore: MediaStore refused to restore $uri", e)
            false
        }
        if (restored) TrashRecords.forget(context, listOf(uri))
        return restored
    }

    /**
     * A trashed file MediaStore no longer knows (listed from the app's own record): renamed back
     * from ".trashed-<expiry>-<name>" to its name in the same folder, with "All files access", and
     * only when nothing has that name there (nothing is written over).
     */
    private fun restoreFile(context: Context, uri: Uri): Boolean {
        val file = uri.path?.let(::File)
        if (file == null || !file.isFile || !file.name.startsWith(".trashed-") || !FileOps.canWriteFiles()) {
            log("restore: $uri is not a trashed file the app may rename (exists ${file?.isFile}, all files access ${FileOps.canWriteFiles()})")
            return false
        }
        val target = File(file.parentFile, FileNames.untrashedName(file.name))
        if (target.exists()) {
            log("restore: ${target.path} already exists; ${file.path} left in the trash")
            return false
        }
        val renamed = file.renameTo(target)
        log("restore: File.renameTo(${target.path}) from ${file.path}: $renamed")
        if (!renamed) return false
        FileOps.scan(context, listOf(file.path, target.path))
        TrashRecords.forget(context, listOf(uri))
        return true
    }

    /** Android's own question for restoring [uris], or null when it will not make one (it may not for documents). */
    fun restoreRequest(context: Context, uris: List<Uri>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return null
        return try {
            MediaStore.createTrashRequest(context.contentResolver, uris, false).intentSender
        } catch (e: Exception) {
            warn("restore request: Android would not make one for ${uris.size} file(s)", e)
            null
        }
    }

    /**
     * Deletes [item] for good, only while it is still in the trash. With "All files access", when
     * MediaStore would not, the trashed file itself is deleted, and only if its name shows it is a
     * trash entry (".trashed-…"). False when the app may not; the caller then asks Android through
     * [deleteRequest].
     */
    fun deleteDirectly(context: Context, item: TrashedFile): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val file = item.path?.let(::File)
        try {
            val removed = context.contentResolver.delete(item.uri, onlyTrashed())
            val stillThere = file?.exists() == true
            log("delete from trash: ${item.uri} (file ${file?.path}): $removed row(s) removed, file still there: $stillThere")
            if (removed > 0 && !stillThere) {
                TrashRecords.forget(context, listOf(item.uri))
                return true
            }
        } catch (e: Exception) {
            warn("delete from trash: MediaStore refused to delete ${item.uri}", e)
        }
        if (file != null && file.isFile && file.name.startsWith(".trashed-") && FileOps.canWriteFiles()) {
            val deleted = file.delete()
            log("delete from trash: File.delete(${file.path}): $deleted")
            if (deleted) {
                FileOps.scan(context, listOf(file.path))
                TrashRecords.forget(context, listOf(item.uri))
                return true
            }
        }
        return false
    }

    /** Android's own question for deleting [uris] for good, or null when it will not make one. */
    fun deleteRequest(context: Context, uris: List<Uri>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) return null
        return try {
            MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
        } catch (e: Exception) {
            warn("delete request: Android would not make one for ${uris.size} trashed file(s)", e)
            null
        }
    }
}
