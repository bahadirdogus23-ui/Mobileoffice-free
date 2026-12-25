package org.mobileofficefree.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import org.mobileofficefree.engine.FileBytes

/** Logcat tag of the originals kept before saving (kept, write failed, put back). */
internal const val BACKUP_LOG_TAG = "BadoBackup"

/** A write over a file failed after its original was kept in [backup] (the app's own storage). */
class BackedUpSaveFailed(val backup: File, cause: Throwable) : IOException(cause.message ?: cause.javaClass.simpleName, cause)

/**
 * Every save that writes a whole file goes through here (AGENTS.md invariant 4). "wt" truncates
 * the file before the new bytes arrive, so a cloud drive or SD card that fails or fills up
 * partway leaves the person's file cut short. So, before each write over a file that already
 * holds something, its current bytes are copied into the app's private storage ([OriginalBackups]);
 * if the write then fails, the failure says so and the person is offered to put the original
 * back, save it elsewhere or share it.
 *
 * Kept before every write, not only the first of a session: the copy is then exactly what the
 * failed write destroyed (an earlier save's result, not the file as it was hours ago), reading a
 * document once costs about what saving it does, and opening still never writes.
 * Does I/O: call off the main thread (an engine thread or Dispatchers.IO).
 */
object SafeSave {
    /** Writes [bytes] as the whole file at [dest] (named [name]), keeping its original first. */
    fun write(context: Context, dest: Uri, name: String, bytes: ByteArray) {
        writeStream(context, dest, name) { it.write(bytes) }
    }

    /** Writes [file], which is not in the Java heap (see [FileBytes]), as the whole file at [dest]. */
    fun write(context: Context, dest: Uri, name: String, file: FileBytes) {
        writeStream(context, dest, name, file::writeTo)
    }

    /** Writes what [block] puts into the stream as the whole file at [dest], keeping its original first. */
    fun writeStream(context: Context, dest: Uri, name: String, block: (OutputStream) -> Unit) {
        guarded(context, dest, name) { opened ->
            // "wt": the whole file is replaced; without truncating, some providers keep an old tail.
            val out = context.contentResolver.openOutputStream(dest, "wt") ?: error("cannot write")
            opened()
            out.use(block)
        }
    }

    /**
     * Runs [write], which replaces the whole file at [dest] (named [name]) in its own way (a file
     * descriptor opened with "wt", say), with the original kept first. [write] calls the function
     * it is given right after opening [dest] for writing: a failure after that may have cut the
     * file short, so the original is offered back; one before it left the file as it was.
     */
    fun <T> guarded(context: Context, dest: Uri, name: String, write: (opened: () -> Unit) -> T): T {
        val store = OriginalBackups.store(context)
        val key = OriginalBackups.key(dest)
        // No original kept (a new file, the phone's storage full) is no reason not to save:
        // the write goes on as it did before there were backups.
        val backup = try {
            store.keep(key, name, System.currentTimeMillis()) { context.contentResolver.openInputStream(dest) }
        } catch (e: Exception) {
            Log.i(BACKUP_LOG_TAG, "no original kept for $name: ${e.javaClass.simpleName}")
            null
        }
        if (backup != null) Log.i(BACKUP_LOG_TAG, "original kept: $name, ${backup.file.length()} bytes")
        var touched = false
        // Android may end the app while it writes: the next start then offers the original.
        if (backup != null) store.markWriting(key, dest.toString())
        val result = try {
            write { touched = true }
        } catch (e: Throwable) {
            if (backup == null) throw e
            if (!touched) {
                store.notWritten(key)
                throw e
            }
            store.markFailed(key)
            Log.w(BACKUP_LOG_TAG, "write failed over $name; its original is kept", e)
            OriginalBackups.offer(dest, name, backup.file)
            if (e is Exception) throw BackedUpSaveFailed(backup.file, e)
            throw e
        }
        store.clearFailed(key)
        return result
    }

    /**
     * "Could not save: …" for [e], in the person's language, saying so when the original was kept
     * (the dialog offering it back is shown by the app's root screen).
     */
    fun failedText(context: Context, e: Throwable): String {
        val reason = context.getString(R.string.save_failed, saveProblem(context, e))
        return if (e is BackedUpSaveFailed) reason + "\n" + context.getString(R.string.save_failed_backup_kept) else reason
    }
}

/**
 * A write over [dest] (named [name]) failed; [backup] holds the file as it was before. [ended]: the
 * app itself was ended in the middle of it, so the document is not open any more.
 */
class FailedSave(val dest: Uri, val name: String, val backup: File, val ended: Boolean = false)

/** The originals [SafeSave] keeps, and the offer shown after a write over one failed. */
object OriginalBackups {
    /** The app's private folder for them (never shared storage); see [BackupStore]. */
    internal fun store(context: Context) = BackupStore(File(context.applicationContext.filesDir, "backup"))

    /** The folder name for the file at [uri], as [RecoveryStore] keys its copies. */
    internal fun key(uri: Uri): String =
        MessageDigest.getInstance("SHA-1").digest(uri.toString().toByteArray()).joinToString("") { "%02x".format(it) }

    /** The failed save whose original is offered back (AppRoot shows it); null when none. */
    var offered by mutableStateOf<FailedSave?>(null)
        private set

    /** Offers the original of a failed write; posted to the main thread, where the screen reads it. */
    fun offer(dest: Uri, name: String, backup: File) = offer(FailedSave(dest, name, backup))

    fun offer(failed: FailedSave) {
        Handler(Looper.getMainLooper()).post { offered = failed }
    }

    /**
     * Offers back the original of a file the app was ended in the middle of writing (memory ran out,
     * the battery did): that file is most likely cut short. Off the main thread, as the app starts;
     * only the first call looks, before this process can have a write of its own under way.
     */
    fun offerInterrupted(context: Context) {
        if (!lookedForInterrupted.compareAndSet(false, true)) return
        val (dest, original) = store(context).takeInterrupted() ?: return
        Log.w(BACKUP_LOG_TAG, "the app ended while writing ${original.file.name}; its original is kept")
        offer(FailedSave(Uri.parse(dest), original.file.name, original.file, ended = true))
    }

    private val lookedForInterrupted = java.util.concurrent.atomic.AtomicBoolean()

    /** The person closed the offer (the original stays kept for a while). Main thread. */
    fun dismiss() {
        offered = null
    }

    /**
     * Writes the kept original back over the file it came from ("wt", the whole file). The copy is
     * not removed: if this write fails too, it is still there. Off the main thread.
     */
    fun restore(context: Context, failed: FailedSave) {
        val out = context.contentResolver.openOutputStream(failed.dest, "wt") ?: error("cannot write")
        out.use { o -> failed.backup.inputStream().use { it.copyTo(o) } }
        store(context).clearFailed(key(failed.dest))
        Log.i(BACKUP_LOG_TAG, "original put back: ${failed.name}")
    }

    /**
     * Writes the kept original into [dest], a file the person picked (picking the damaged file
     * itself only puts the original back). Off the main thread.
     */
    fun saveCopy(context: Context, failed: FailedSave, dest: Uri) {
        val out = context.contentResolver.openOutputStream(dest, "wt") ?: error("cannot write")
        out.use { o -> failed.backup.inputStream().use { it.copyTo(o) } }
        Log.i(BACKUP_LOG_TAG, "original saved elsewhere: ${failed.name}")
    }
}
