package org.mobileofficefree.app

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull

/** Logcat tag of the recovery copies (written, offered, restored, discarded, cleared); the emulator smoke test prints these lines. */
internal const val RECOVERY_LOG_TAG = "BadoRecovery"

/**
 * Auto-recovery, as Office keeps it: unsaved edits are copied every so often into the app's own
 * private folder (never over the person's file), so a crash or a killed app loses at most a few
 * seconds of work; opening the file again offers the copy back.
 */
class RecoveryStore(context: Context) {
    private val app: Context = context.applicationContext ?: context

    /**
     * Made on first use, not with the store: every document screen's model holds a store and all
     * of them are made with the first frame, on the main thread, where the disk is not touched.
     */
    private val dir by lazy { File(app.filesDir, "recovery").apply { mkdirs() } }

    /**
     * A kept copy: its document name (the format to open it as), bytes on disk and when it was made.
     * [key] is the [newKey] of a new document that has no file yet (null for a copy of a file).
     */
    class Copy(val name: String, val file: File, val savedAt: Long, val key: Uri? = null)

    private fun key(uri: Uri): String =
        MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }

    /** Keeps [bytes] (a document named [name]) as the recovery copy of the file at [uri]. */
    fun write(uri: Uri, name: String, bytes: ByteArray) {
        val k = key(uri)
        // The name first, so a copy in place is always findable even if the app is killed
        // between the two moves; each is written beside, then moved over, never left half written.
        val nameTmp = File(dir, "$k.name.tmp")
        nameTmp.writeText(name)
        replaceRecoveryCopy(nameTmp, File(dir, "$k.name"))
        // A new document without a file: its key is kept beside it, so the home screen can list it.
        if (isNew(uri)) {
            val keyTmp = File(dir, "$k.new.tmp")
            keyTmp.writeText(uri.toString())
            replaceRecoveryCopy(keyTmp, File(dir, "$k.new"))
        }
        val tmp = File(dir, "$k.tmp")
        tmp.writeBytes(bytes)
        replaceRecoveryCopy(tmp, File(dir, "$k.bin"))
        Log.i(RECOVERY_LOG_TAG, "copy written: ${logName(uri)}, ${bytes.size} bytes")
    }

    /** The recovery copy of the file at [uri], if one was left behind. */
    fun find(uri: Uri): Copy? {
        val k = key(uri)
        val bin = File(dir, "$k.bin")
        if (!bin.isFile || bin.length() == 0L) return null
        val name = runCatching { File(dir, "$k.name").readText() }.getOrNull() ?: return null
        Log.i(RECOVERY_LOG_TAG, "copy found, offered: ${logName(uri)}, ${bin.length()} bytes")
        return Copy(name, bin, bin.lastModified())
    }

    /**
     * The copies of new documents that never got a file ([newKey]), newest first: offered on the
     * home screen, since there is no file whose opening could offer them. Reads files: not on the
     * main thread.
     */
    fun unsavedNew(): List<Copy> {
        val markers = dir.listFiles { f -> f.name.endsWith(".new") }.orEmpty()
        return markers.mapNotNull { marker ->
            val k = marker.name.removeSuffix(".new")
            val bin = File(dir, "$k.bin")
            if (!bin.isFile || bin.length() == 0L) return@mapNotNull null
            val name = runCatching { File(dir, "$k.name").readText() }.getOrNull() ?: return@mapNotNull null
            val uri = runCatching { Uri.parse(marker.readText()) }.getOrNull()
                ?.takeIf { isNew(it) && key(it) == k } ?: return@mapNotNull null
            Copy(name, bin, bin.lastModified(), uri)
        }.sortedByDescending { it.savedAt }
    }

    /** Forgets the copy (the file was saved, or the changes were thrown away on purpose). */
    fun clear(uri: Uri) {
        val k = key(uri)
        val had = File(dir, "$k.bin").isFile
        listOf("bin", "name", "tmp", "name.tmp", "new", "new.tmp").forEach { File(dir, "$k.$it").delete() }
        if (had) Log.i(RECOVERY_LOG_TAG, "copy cleared: ${logName(uri)}")
    }

    /**
     * The file at [old] was renamed (or got a new address, [new]) from the home list: its copy, if
     * any, follows it and is offered under [name] (the format it opens as may follow the new extension).
     */
    fun move(old: Uri, new: Uri, name: String) {
        val from = key(old)
        val bin = File(dir, "$from.bin")
        if (!bin.isFile) return
        val to = key(new)
        if (from != to) {
            if (!bin.renameTo(File(dir, "$to.bin"))) return
            File(dir, "$from.name").delete()
            File(dir, "$from.tmp").delete()
            // The copy now belongs to a file: no longer an unsaved new document's.
            File(dir, "$from.new").delete()
        }
        File(dir, "$to.name").writeText(name)
        Log.i(RECOVERY_LOG_TAG, "copy moved: ${logName(old)} -> ${logName(new)}")
    }

    /** Notes in the log that [what] happened to the copy of the file at [uri] ("copy restored"…). */
    fun note(uri: Uri, what: String) {
        Log.i(RECOVERY_LOG_TAG, "$what: ${logName(uri)}")
    }

    /**
     * The file's name for the log: the last segment of [uri] (the file name for the app's own and
     * most file URIs); for a new document its whole key ("bado-new:…").
     */
    private fun logName(uri: Uri): String =
        if (isNew(uri)) uri.toString() else uri.lastPathSegment?.substringAfterLast('/') ?: "?"

    companion object {
        /** The scheme of [newKey]s: never a real address, so it cannot meet a file's key. */
        private const val NEW_SCHEME = "bado-new"

        /**
         * A key for the copies of a new document that has no file yet (a new blank workbook): its
         * copies are kept under it until the first "Save as" or until the person discards them.
         */
        fun newKey(): Uri = Uri.parse("$NEW_SCHEME:${System.currentTimeMillis()}")

        /** Whether [uri] is a [newKey] rather than a file's address. */
        fun isNew(uri: Uri): Boolean = uri.scheme == NEW_SCHEME
    }
}

/** Report failed replacement instead of treating an old or missing copy as newly saved. */
internal fun replaceRecoveryCopy(temporary: File, destination: File) {
    if (!temporary.renameTo(destination)) {
        throw IOException("Could not replace the recovery copy")
    }
}

/** How often unsaved edits are copied for recovery. */
const val RECOVERY_EVERY_MS = 30_000L

/** How soon after the first unsaved edit the first copy is made, and how often the loop looks. */
const val RECOVERY_FIRST_MS = 5_000L

/**
 * The open documents' "copy now" hooks: when the app goes to the background (where Android may
 * end it, or the person swipes it away), every document with unsaved edits is copied at once.
 */
object RecoveryHub {
    /** Each hook starts its document's copy and returns the job doing it. */
    private val hooks = java.util.concurrent.CopyOnWriteArraySet<() -> Job>()

    fun register(hook: () -> Job) {
        hooks.add(hook)
    }

    fun unregister(hook: () -> Job) {
        hooks.remove(hook)
    }

    /** Called when the app leaves the screen. */
    fun copyAll() {
        hooks.forEach { runCatching { it() } }
    }

    /**
     * Copies every document with unsaved edits and waits (at most [timeoutMs]) until the copies
     * are written: before something that may get the app killed. Whether all finished in time.
     */
    suspend fun copyAllAndWait(timeoutMs: Long): Boolean {
        val jobs = hooks.mapNotNull { runCatching { it() }.getOrNull() }
        return withTimeoutOrNull(timeoutMs) { jobs.joinAll() } != null
    }
}
