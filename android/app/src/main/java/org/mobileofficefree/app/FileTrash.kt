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
 * their own and do not show MediaStore's, so the app lists it itself. Every function does I/O:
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
            warn("trash: MediaStore would not list the trash", e)
            throw e
        }
        log("trash: ${out.size} document(s) listed")
        return out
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
        return try {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, 0) }
            val changed = context.contentResolver.update(uri, values, onlyTrashed())
            log("restore: $uri: $changed row(s) changed; now ${FileOps.pathOf(context, uri)?.path}")
            changed > 0
        } catch (e: Exception) {
            warn("restore: MediaStore refused to restore $uri", e)
            false
        }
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
            if (removed > 0 && !stillThere) return true
        } catch (e: Exception) {
            warn("delete from trash: MediaStore refused to delete ${item.uri}", e)
        }
        if (file != null && file.isFile && file.name.startsWith(".trashed-") && FileOps.canWriteFiles()) {
            val deleted = file.delete()
            log("delete from trash: File.delete(${file.path}): $deleted")
            if (deleted) {
                FileOps.scan(context, listOf(file.path))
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
