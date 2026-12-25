package org.mobileofficefree.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

/** A document found on the device's shared storage. */
/** [folder]: the name of the folder it lies in, when known (null at the top of the storage). */
data class DeviceFile(val uri: Uri, val name: String, val kind: DocumentKind, val size: Long, val modifiedAt: Long, val folder: String? = null)

/**
 * Lists every supported document on shared storage, newest first, through MediaStore.
 *
 * Seeing documents other apps made needs "All files access" on Android 11+ (Play allows it for
 * document managers, with a declaration) and READ_EXTERNAL_STORAGE before that. Without it the
 * app still opens anything handed to it; the home screen only shows the files it opened.
 */
object DeviceFiles {
    /** When the folders were last walked for unindexed documents (elapsed realtime). */
    @Volatile private var lastWalk = 0L
    /** Documents the last walk found that the system would not index: listed by path every scan. */
    @Volatile private var byPath: List<java.io.File> = emptyList()

    /** A file listed by path was renamed from the home list: listed under its new name until the next walk. */
    fun pathRenamed(old: java.io.File, new: java.io.File) {
        byPath = byPath.map { if (it.path == old.path) new else it }
    }

    /** A copy the system would not index was made from the home list: listed by path. */
    fun pathAdded(file: java.io.File) {
        if (byPath.none { it.path == file.path }) byPath = byPath + file
    }

    /** A file listed by path was deleted from the home list. */
    fun pathRemoved(file: java.io.File) {
        byPath = byPath.filter { it.path != file.path }
    }

    fun hasAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    /** Android 11+: the system screen where the person turns on "All files access" for this app. */
    fun accessSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:${context.packageName}".toUri())

    fun fallbackSettingsIntent(): Intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

    /**
     * How a found file is listed, or null to leave it out. XML files are listed only when they
     * are GİB e-invoices (their first KB say so); other XML belongs to apps, not people.
     */
    fun listedKind(context: Context, uri: Uri, name: String, mime: String?): DocumentKind? {
        if (name.endsWith(".xml", ignoreCase = true)) {
            val head = runCatching { context.contentResolver.openInputStream(uri)?.use { String(it.readNBytesUpTo(8 * 1024)) } }.getOrNull()
            return if (head != null && Invoices.looksLikeUbl(head)) DocumentKind.INVOICE else null
        }
        return DocumentKind.of(name, mime).takeIf { it != DocumentKind.OTHER }
    }

    /** Every supported document, newest first. Call off the main thread. */
    fun scan(context: Context, limit: Int = 5_000, refreshFolders: Boolean = false): List<DeviceFile> {
        val extensions = DocumentKind.listedExtensions.toList()
        // MediaStore keeps names as typed; LIKE is case-insensitive for ASCII, which file extensions are.
        // Folders are left out: a folder can be named like a document ("Dilekçe.udf" unpacked).
        val selection = "(" + extensions.joinToString(" OR ") { "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?" } + ")" +
            " AND ($FORMAT_COLUMN IS NULL OR $FORMAT_COLUMN != $FORMAT_FOLDER)"
        val args = extensions.map { "%.$it" }.toTypedArray()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.Files.FileColumns.DATA,
        )
        val out = ArrayList<DeviceFile>()
        val known = HashSet<String>()
        val top = Environment.getExternalStorageDirectory().path
        context.contentResolver.query(
            collection, projection, selection, args, "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
        )?.use { c ->
            while (c.moveToNext() && out.size < limit) {
                val path = c.getString(5)
                if (path != null) known += path
                val name = c.getString(1) ?: continue
                val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                val kind = listedKind(context, uri, name, c.getString(4)) ?: continue
                out += DeviceFile(
                    uri = uri,
                    name = name,
                    kind = kind,
                    size = c.getLong(2),
                    modifiedAt = c.getLong(3) * 1000,
                    folder = folderName(path, top),
                )
            }
        }
        // MediaStore leaves out files it has not indexed (often UYAP's .udf and other types it
        // does not know): with access to every file, the folders are walked for them and the
        // system is asked to index what was missing, which gives each one its content address.
        // Files indexed this way stay in MediaStore, so the walk is needed only now and then.
        val now = android.os.SystemClock.elapsedRealtime()
        if (hasAccess(context) && out.size < limit && (refreshFolders || lastWalk == 0L || now - lastWalk > WALK_EVERY_MS)) {
            val roots = storageRoots(Environment.getExternalStorageDirectory(), context.getExternalFilesDirs(null).toList())
            // XML is left to the index: most of it belongs to apps, not people.
            val missing = roots.flatMap { root ->
                findDocuments(root, extensions.map { it.lowercase(java.util.Locale.ROOT) }.toSet() - "xml") { it.path !in known }
            }.distinctBy { it.path }.sortedByDescending { it.lastModified() }.take(limit)
            // Limit only the indexing work, not the documents shown. Unknown formats can remain
            // unindexed forever; they must not hide every file after the first batch.
            val got = indexed(context, missing.take(MAX_INDEXED).map { it.path })
            val gotPaths = got.map { it.first.path }.toSet()
            // What the system would not index is listed by its path: with access to every file
            // the app reads it directly.
            byPath = missing.filter { it.path !in gotPaths }
            lastWalk = now
            out += got.mapNotNull { (file, uri) ->
                val kind = listedKind(context, uri, file.name, null) ?: return@mapNotNull null
                DeviceFile(uri = uri, name = file.name, kind = kind, size = file.length(), modifiedAt = file.lastModified(), folder = folderName(file.path, top))
            }
        }
        if (hasAccess(context)) {
            out += byPath.filter { it.isFile && it.path !in known }.mapNotNull { file ->
                val uri = android.net.Uri.fromFile(file)
                val kind = listedKind(context, uri, file.name, null) ?: return@mapNotNull null
                DeviceFile(uri = uri, name = file.name, kind = kind, size = file.length(), modifiedAt = file.lastModified(), folder = folderName(file.path, top))
            }
        }
        out.sortByDescending { it.modifiedAt }
        return out.distinctBy { it.uri }.take(limit)
    }

    /**
     * Files under [root] whose extension is one of [extensions] (lower case) and that [wanted]
     * accepts, newest first. Hidden folders and Android/data and Android/obb are skipped; at most
     * [maxEntries] entries are looked at, so a huge card cannot stall the list.
     */
    fun findDocuments(root: java.io.File, extensions: Set<String>, maxEntries: Int = 200_000, wanted: (java.io.File) -> Boolean): List<java.io.File> {
        val found = ArrayList<java.io.File>()
        val stack = ArrayDeque<java.io.File>().apply { add(root) }
        var seen = 0
        while (stack.isNotEmpty() && seen < maxEntries) {
            val dir = stack.removeLast()
            val entries = dir.listFiles() ?: continue
            for (f in entries) {
                if (++seen > maxEntries) break
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) {
                    // Android/data and Android/obb are apps' own; Android/media holds what apps
                    // share, such as WhatsApp's received documents (UDF files among them).
                    val appsOwn = dir.name.equals("Android", ignoreCase = true) && dir.parentFile == root &&
                        (f.name.equals("data", ignoreCase = true) || f.name.equals("obb", ignoreCase = true))
                    if (!appsOwn) stack.add(f)
                } else if (f.name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in extensions && wanted(f)) {
                    found += f
                }
            }
        }
        return found.sortedByDescending { it.lastModified() }
    }

    /** Asks the system to index [paths] and waits a little for their content addresses. */
    private fun indexed(context: Context, paths: List<String>): List<Pair<java.io.File, Uri>> {
        if (paths.isEmpty()) return emptyList()
        val got = java.util.Collections.synchronizedList(ArrayList<Pair<java.io.File, Uri>>())
        val done = java.util.concurrent.CountDownLatch(paths.size)
        android.media.MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { path, uri ->
            if (uri != null) got += java.io.File(path) to uri
            done.countDown()
        }
        done.await(INDEX_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
        return synchronized(got) { got.toList() }
    }
}

/** Shared storage roots, including removable volumes exposed through app-specific directories. */
internal fun storageRoots(primary: java.io.File, appDirectories: List<java.io.File?>): List<java.io.File> =
    (listOf(primary) + appDirectories.mapNotNull { directory ->
        // Android guarantees <volume>/Android/data/<package>/files for these directories.
        val data = directory?.parentFile?.parentFile
        val android = data?.parentFile
        if (directory?.name == "files" && data?.name == "data" && android?.name == "Android") android.parentFile else null
    }).distinctBy { it.absolutePath }

/** At most this many documents are submitted to MediaStore; others are listed directly. */
private const val MAX_INDEXED = 300
private const val INDEX_WAIT_SECONDS = 15L
private const val WALK_EVERY_MS = 10 * 60 * 1000L

/** MediaStore's `format` column (public in the provider, hidden in the SDK) and its value for a folder (MTP "association"). */
internal const val FORMAT_COLUMN = "format"
internal const val FORMAT_FOLDER = 0x3001
