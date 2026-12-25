package org.mobileofficefree.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One kept original as [backupsToPrune] sees it. */
internal data class BackupEntry(val key: String, val size: Long, val madeAt: Long, val failed: Boolean)

/**
 * Which kept originals go: those older than [keepMs] (a write that failed over them: [failedKeepMs]),
 * then, newest first, those past [maxCount] or past [maxBytes] in all. Originals kept for a failed
 * write are never dropped for room: they may be the only whole copy of the person's file.
 */
internal fun backupsToPrune(
    entries: List<BackupEntry>,
    now: Long,
    keepMs: Long = BackupStore.KEEP_MS,
    failedKeepMs: Long = BackupStore.FAILED_KEEP_MS,
    maxCount: Int = BackupStore.MAX_COUNT,
    maxBytes: Long = BackupStore.MAX_TOTAL_BYTES,
): Set<String> {
    val out = HashSet<String>()
    val kept = ArrayList<BackupEntry>()
    for (e in entries) {
        val age = now - e.madeAt
        when {
            e.failed && age > failedKeepMs -> out += e.key
            e.failed -> Unit
            age > keepMs -> out += e.key
            else -> kept += e
        }
    }
    var count = entries.count { it.failed && it.key !in out }
    var bytes = entries.filter { it.failed && it.key !in out }.sumOf { it.size }
    for (e in kept.sortedByDescending { it.madeAt }) {
        if (count + 1 > maxCount || bytes + e.size > maxBytes) {
            out += e.key
        } else {
            count++
            bytes += e.size
        }
    }
    return out
}

/**
 * Copies [input] into [output], at most [limit] bytes. Returns the number copied, or -1 when
 * [input] holds more than [limit] (what was copied is then incomplete and must be thrown away).
 */
internal fun copyAtMost(input: InputStream, output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) return total
        total += n
        if (total > limit) return -1
        output.write(buffer, 0, n)
    }
}

/**
 * The originals kept before a file is written over (see [SafeSave]), in the app's own private
 * folder [dir], never in shared storage: `<key>/<file name>` per file (the name is what sharing
 * or "Save elsewhere" offers), and `<key>.failed` while a write over that file has failed (the
 * kept original is then the whole file as it was, and is not replaced by what the failed write
 * left behind). No Android types, so it is tested on the JVM.
 */
internal class BackupStore(
    private val dir: File,
    /** The largest original kept at all; null: half the room there is, as the file itself may grow. */
    private val maxOneBytes: Long? = null,
    /** An original larger than this goes as soon as the write over it has worked. */
    private val maxStayingBytes: Long = MAX_STAYING_BYTES,
) {
    /** A kept original: the file holding it and when it was made. */
    class Backup(val key: String, val file: File, val madeAt: Long)

    private fun folder(key: String) = File(dir, key)

    private fun failedMarker(key: String) = File(dir, "$key.failed")

    /** There while a write over the file of [key] is under way; it holds the file's address. */
    private fun writingMarker(key: String) = File(dir, "$key.writing")

    /** The original kept under [key], if any. */
    fun current(key: String): Backup? {
        val file = folder(key).listFiles()?.firstOrNull { it.isFile && it.length() > 0 } ?: return null
        return Backup(key, file, file.lastModified())
    }

    /** Whether a write over the file of [key] failed (or never ended) and was not followed by one that worked. */
    fun failed(key: String): Boolean = failedMarker(key).isFile || writingMarker(key).isFile

    /**
     * Keeps what [open] reads (the file about to be written over, named [name]) under [key], and
     * returns it. Null when there is nothing to keep (no such file yet, or empty) or it cannot be
     * kept (larger than the limit, the phone's storage nearly full). One larger than
     * [maxStayingBytes] is kept only until the write has worked ([clearFailed]). While a failed
     * write is marked, the original kept before it stays and is returned instead.
     */
    fun keep(key: String, name: String, now: Long, open: () -> InputStream?): Backup? {
        if (failed(key)) current(key)?.let { return it }
        prune(now, except = key)
        dir.mkdirs()
        val tmp = File(dir, "$key.tmp")
        val copied = try {
            open()?.use { input -> tmp.outputStream().use { copyAtMost(input, it, maxOneBytes ?: (dir.usableSpace / 2)) } } ?: 0L
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        if (copied <= 0) {
            tmp.delete()
            return null
        }
        val folder = folder(key)
        folder.deleteRecursively()
        if (!folder.mkdirs()) {
            tmp.delete()
            throw IOException("cannot make the backup folder")
        }
        val target = File(folder, safeFileName(name))
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw IOException("cannot keep the backup")
        }
        target.setLastModified(now)
        return Backup(key, target, now)
    }

    /** A write over the file of [key], at the address [dest], begins: that empties it until it is written whole. */
    fun markWriting(key: String, dest: String) {
        runCatching { writingMarker(key).writeText(dest) }
    }

    /** The write [markWriting] announced did not get as far as touching the file. */
    fun notWritten(key: String) {
        writingMarker(key).delete()
    }

    /** A write over the file of [key] failed: its kept original stays as it is until one works. */
    fun markFailed(key: String) {
        runCatching { failedMarker(key).writeText("failed") }
        writingMarker(key).delete()
    }

    /**
     * A write over the file of [key] worked (or the original was put back): the marks go. The copy
     * stays a while, except a large one: the storage is the person's.
     */
    fun clearFailed(key: String) {
        failedMarker(key).delete()
        writingMarker(key).delete()
        if ((current(key)?.file?.length() ?: 0L) > maxStayingBytes) folder(key).deleteRecursively()
    }

    /**
     * A file whose write never ended, because the app did: its address and its kept original (the
     * latest, when there are several). From here on it counts as a write that failed, so it is told once.
     */
    fun takeInterrupted(): Pair<String, Backup>? {
        val cut = dir.listFiles { f -> f.name.endsWith(".writing") }.orEmpty().mapNotNull { marker ->
            val key = marker.name.removeSuffix(".writing")
            val dest = runCatching { marker.readText() }.getOrDefault("")
            markFailed(key)
            current(key)?.takeIf { dest.isNotEmpty() }?.let { dest to it }
        }
        return cut.maxByOrNull { it.second.madeAt }
    }

    /** Drops what [backupsToPrune] says, except [except] (about to be replaced anyway). */
    fun prune(now: Long, except: String? = null) {
        val entries = dir.listFiles()?.filter { it.isDirectory && it.name != except }?.map { folder ->
            val file = folder.listFiles()?.firstOrNull { it.isFile }
            BackupEntry(folder.name, file?.length() ?: 0L, file?.lastModified() ?: 0L, failed(folder.name))
        }.orEmpty()
        for (key in backupsToPrune(entries, now)) {
            folder(key).deleteRecursively()
            failedMarker(key).delete()
            writingMarker(key).delete()
        }
    }

    companion object {
        /** Originals up to this size stay a while after a write that worked (the storage is the person's). */
        const val MAX_STAYING_BYTES = 100L * 1024 * 1024

        /** All kept originals together (those of failed writes aside). */
        const val MAX_TOTAL_BYTES = 300L * 1024 * 1024

        const val MAX_COUNT = 20

        private const val MAX_NAME = 120
        private const val MAX_EXT = 10

        /** How long an original is kept after a write that worked: long enough to notice a wrong save. */
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000

        /** How long an original is kept after a write that failed. */
        const val FAILED_KEEP_MS = 30L * 24 * 60 * 60 * 1000

        /** [name] as a file name in the app's folder: no folder separators, never empty or hidden. */
        fun safeFileName(name: String): String {
            val cleaned = name.replace('/', '_').replace('\\', '_').replace('\u0000', '_').trim().trimStart('.')
            val whole = cleaned.ifEmpty { "original" }
            if (whole.length <= MAX_NAME) return whole
            // Too long for some file systems: shortened, keeping the extension (the type to open it as).
            val ext = whole.substringAfterLast('.', "").take(MAX_EXT)
            return if (ext.isEmpty()) whole.take(MAX_NAME) else whole.take(MAX_NAME - ext.length - 1) + "." + ext
        }
    }
}
