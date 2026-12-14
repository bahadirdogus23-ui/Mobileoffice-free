package org.mobileofficefree.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Share" for texts and files, always through the system's chooser; the app itself never goes
 * online.
 *
 * Long texts (the measurements report holds up to 1500 kept lines) are cut before they go into
 * the intent: Android passes an intent's extras through a binder buffer of about 1 MB, the chooser
 * copies the text into its ClipData, and when that is too large the chooser finds no app at all
 * ("No apps can perform this action"). The whole text then goes along as a `.txt` file from the
 * app's own provider.
 */
object Share {
    /** About 100 KB as UTF-16; twice that with the chooser's copy, well under the binder limit. */
    const val MAX_TEXT_CHARS = 50_000

    /** Files handed out for sharing, in the provider's `reports/` path (res/xml/file_paths.xml). */
    private const val SHARED_TEXT_FILE = "BadoOffice-rapor.txt"

    /**
     * [text] cut to at most [max] characters, ending with [note] (on a line of its own), so the
     * reader sees it was shortened. Cut at a line end when one is near, never inside a surrogate
     * pair. Text that fits is returned as it is.
     */
    fun clipText(text: String, max: Int = MAX_TEXT_CHARS, note: String): String {
        if (text.length <= max) return text
        val room = (max - note.length - 2).coerceAtLeast(0)
        var end = room
        val newline = text.lastIndexOf('\n', (room - 1).coerceAtLeast(0))
        if (newline >= room / 2) end = newline
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end).trimEnd() + "\n\n" + note
    }

    /**
     * Hands [text] to the app the person picks. A text too long for an intent is cut, and the
     * whole of it attached as a `.txt` file ([fileName], in the app's cache).
     */
    fun text(context: Context, text: String, title: CharSequence? = null, fileName: String = SHARED_TEXT_FILE) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        if (text.length <= MAX_TEXT_CHARS) {
            send.putExtra(Intent.EXTRA_TEXT, text)
        } else {
            val file = runCatching { textFile(context, text, fileName) }.getOrNull()
            val note = context.getString(if (file != null) R.string.share_text_cut else R.string.share_text_cut_no_file)
            send.putExtra(Intent.EXTRA_TEXT, clipText(text, MAX_TEXT_CHARS, note))
            if (file != null) attach(send, file, fileName, "text/plain")
        }
        start(context, Intent.createChooser(send, title))
    }

    /** The whole [text] as a file other apps may read; null when it cannot be written. */
    fun textFile(context: Context, text: String, fileName: String = SHARED_TEXT_FILE): Uri? {
        val file = File(Diagnostics.reportsDir(context), fileName)
        file.writeText(text, Charsets.UTF_8)
        return runCatching { FileProvider.getUriForFile(context, ArchiveFiles.authority(context), file) }.getOrNull()
    }

    /** One file to share: its address and the name the person knows it by. */
    data class Item(val uri: Uri, val name: String)

    /** A file ready to hand out: an address other apps may read, its name and its type. */
    private data class Ready(val uri: Uri, val name: String, val mime: String)

    private const val LOG_TAG = "BadoShare"

    /** A copy that takes longer than this shows a short "preparing" note. */
    private const val PROGRESS_AFTER_MS = 300L

    /**
     * Shares outlive the screen that started them (the chooser opens once the copy is ready).
     * Made on first use: the unit tests load this object without Android's main thread.
     */
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** Tells apart the folders of shares started in the same millisecond. */
    private val sequence = AtomicInteger()

    /**
     * Hands the file at [uri] (a content address, or a path the app listed) to the app the person
     * picks. [type] defaults to what the file name or the provider says. The file is first copied
     * into the app's cache (see [ShareCopies]) off the main thread; the chooser opens once it is.
     */
    fun file(context: Context, uri: Uri, name: String, type: String? = null) {
        files(context, listOf(Item(uri, name)), type)
    }

    /**
     * Hands [items] to the app the person picks, one file with "send", several with "send
     * multiple". Each is copied into the app's cache first ([ShareCopies]); a file that cannot be
     * copied (no room, unreadable) goes out by its own address instead. [type] (one file only)
     * overrides the type the name says.
     */
    fun files(context: Context, items: List<Item>, type: String? = null) {
        if (items.isEmpty()) return
        val app = context.applicationContext
        scope.launch {
            var preparing: Toast? = null
            val note = launch {
                delay(PROGRESS_AFTER_MS)
                val toast = Toast.makeText(context, R.string.share_preparing, Toast.LENGTH_SHORT)
                toast.show()
                preparing = toast
            }
            val ready = withContext(Dispatchers.IO) { prepare(app, items) }
            note.cancel()
            preparing?.cancel()
            // The screen may have closed while the copy was made: the chooser then opens on its own.
            val host = if (context is Activity && (context.isFinishing || context.isDestroyed)) app else context
            if (ready.isEmpty()) {
                Toast.makeText(host, R.string.share_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (ready.size == 1) {
                val one = ready[0]
                val mime = type?.takeIf { it.isNotBlank() && items.size == 1 } ?: one.mime
                val send = Intent(Intent.ACTION_SEND).setType(mime)
                attach(send, one.uri, one.name, mime)
                send.putExtra(Intent.EXTRA_TITLE, one.name)
                send.putExtra(Intent.EXTRA_SUBJECT, one.name)
                start(host, Intent.createChooser(send, one.name))
            } else {
                val mime = ShareCopies.mimeForMany(ready.map { it.mime })
                val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(ready.map { it.uri }))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = ClipData(ready[0].name, ready.map { it.mime }.distinct().toTypedArray(), ClipData.Item(ready[0].uri)).apply {
                    ready.drop(1).forEach { addItem(ClipData.Item(it.uri)) }
                }
                send.putExtra(Intent.EXTRA_SUBJECT, ready.joinToString(", ") { it.name })
                start(host, Intent.createChooser(send, null))
            }
        }
    }

    /**
     * Runs off the main thread: old copies go, then each of [items] is copied into a new folder
     * under the cache's share folder. A file already in the app's cache (an archive entry, an
     * edited PDF's snapshot, a report) is handed out as it is.
     */
    private fun prepare(context: Context, items: List<Item>): List<Ready> {
        cleanOld(context)
        val names = ShareCopies.distinctNames(items.map { it.name })
        val folder = File(File(context.cacheDir, ShareCopies.DIR), ShareCopies.folderName(System.currentTimeMillis(), sequence.getAndIncrement()))
        return items.mapIndexedNotNull { i, item ->
            val name = names[i]
            val mime = ShareCopies.mimeFor(mimeFromName(name), providerType(context, item.uri))
            val copied = if (ArchiveFiles.isCacheCopy(context, item.uri)) item.uri else copy(context, item.uri, folder, name)
            val uri = copied ?: shareable(context, item.uri)
            uri?.let { Ready(it, name, mime) }
        }
    }

    /**
     * [uri] copied whole into [folder] as [name], as an address of the app's own provider; null
     * (and nothing left behind) when it cannot be read or there is not enough room.
     */
    private fun copy(context: Context, uri: Uri, folder: File, name: String): Uri? {
        val file = File(folder, name)
        return try {
            val size = sizeOf(context, uri)
            val free = context.cacheDir.usableSpace
            if (!ShareCopies.fits(size, free)) {
                Log.w(LOG_TAG, "No room to copy for sharing ($size bytes, $free free): the original address goes out")
                return null
            }
            if (!folder.isDirectory && !folder.mkdirs()) error("cannot make the share folder")
            val input = (if (uri.scheme == "file") uri.path?.let { File(it).inputStream() } else context.contentResolver.openInputStream(uri))
                ?: error("no data")
            input.use { from -> file.outputStream().use { to -> from.copyTo(to) } }
            FileProvider.getUriForFile(context, ArchiveFiles.authority(context), file)
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Copy for sharing failed: the original address goes out", e)
            file.delete()
            // Only removed when empty: other files of the same share may already be in it.
            folder.delete()
            null
        }
    }

    /** The size [uri]'s provider reports, or -1 when it does not say. */
    private fun sizeOf(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") return uri.path?.let { File(it).length() } ?: -1L
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun providerType(context: Context, uri: Uri): String? =
        if (uri.scheme == "file") null else runCatching { context.contentResolver.getType(uri) }.getOrNull()

    /** Deletes the share copies older than a day ([ShareCopies.expired]). Call off the main thread. */
    fun cleanOld(context: Context) {
        runCatching {
            val root = File(context.cacheDir, ShareCopies.DIR)
            val folders = root.listFiles()?.map { it.name to it.lastModified() }.orEmpty()
            for (name in ShareCopies.expired(folders, System.currentTimeMillis())) File(root, name).deleteRecursively()
        }.onFailure { Log.w(LOG_TAG, "Old share copies could not be deleted", it) }
    }

    /**
     * A content address other apps can open: files the app listed by path go through its own
     * provider (a `file://` address would end the app on Android 7+). Null when that is not
     * possible (a path outside the provider's folders).
     */
    fun shareable(context: Context, uri: Uri): Uri? = when (uri.scheme) {
        "file" -> uri.path?.let { path ->
            runCatching { FileProvider.getUriForFile(context, ArchiveFiles.authority(context), File(path)) }.getOrNull()
        }
        else -> uri
    }

    /** The MIME type a file name's extension stands for, if Android knows it. */
    fun mimeFromName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext.isEmpty()) return null
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    /**
     * [uri] as the shared stream, also in the intent's ClipData (where Android looks for the
     * addresses a read grant covers), with that grant.
     */
    private fun attach(send: Intent, uri: Uri, label: String, mime: String) {
        send.putExtra(Intent.EXTRA_STREAM, uri)
        send.clipData = ClipData(label, arrayOf(mime), ClipData.Item(uri))
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Starts [chooser]; tells the person instead of failing when nothing can show it. */
    fun start(context: Context, chooser: Intent) {
        if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(chooser)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.share_no_app, Toast.LENGTH_SHORT).show()
        }
    }
}
