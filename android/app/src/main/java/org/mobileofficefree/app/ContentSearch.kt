package org.mobileofficefree.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Searching inside files: each document's words are read once with the engine that opens it and
 * kept in the app's own folder (by its address, size and date), so later searches only read that
 * text. Nothing leaves the phone; the person's files are only read.
 */
object ContentSearch {
    /** Files larger than this are not read for searching (bytes), nor more text than [MAX_CHARS]. */
    private const val MAX_FILE = 40 * 1024 * 1024
    private const val MAX_CHARS = 2_000_000

    /** One file the search may read: its address, name, size and date (for the kept text). */
    class Doc(val uri: Uri, val name: String, val size: Long, val date: Long)

    /** A file where the words were found, with a little of the text around them. */
    class Hit(val uri: Uri, val name: String, val snippet: String)

    data class Result(val hits: List<Hit>, val skipped: Int, val examined: Int, val total: Int)

    /** Engine work runs on one thread of its own, never on the screen's. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val reader = Dispatchers.IO.limitedParallelism(1)

    private fun dir(context: Context) = File(context.filesDir, "search-index").apply { mkdirs() }

    private fun key(d: Doc): String =
        MessageDigest.getInstance("SHA-1").digest("${d.uri}|${d.size}|${d.date}".toByteArray()).joinToString("") { "%02x".format(it) }

    /** The words of [d], from the kept text or read now (null when it cannot be read). */
    private suspend fun textOf(context: Context, d: Doc): String? = withContext(reader) {
        val kept = File(dir(context), key(d) + ".txt")
        if (d.size > MAX_FILE) return@withContext null
        cachedSearchText(kept) {
            val started = SystemClock.elapsedRealtime()
            try {
                val bytes = context.contentResolver.openInputStream(d.uri)?.use { it.readNBytesUpTo(MAX_FILE + 1) }
                if (bytes == null || bytes.size > MAX_FILE) null
                else org.mobileofficefree.engine.documentText(d.name, bytes, MAX_CHARS.toUInt())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                Measurements.sample("İçerik arama: dosya okuma", SystemClock.elapsedRealtime() - started)
            }
        }
    }

    /**
     * The files among [docs] whose words contain [query] (case, accents and Turkish ı/i folded),
     * at most [limit]; [progress] hears how many were looked at.
     */
    suspend fun search(context: Context, docs: List<Doc>, query: String, limit: Int = 100, progress: (Int, Int) -> Unit): Result {
        val needle = query.trim().searchFold()
        if (needle.length < 2) return Result(emptyList(), 0, 0, docs.size)
        val hits = ArrayList<Hit>()
        var skipped = 0
        var examined = 0
        for ((i, d) in docs.withIndex()) {
            progress(i + 1, docs.size)
            yield()
            val text = textOf(context, d)
            examined++
            if (text == null) {
                skipped++
                continue
            }
            // Folding up to MAX_CHARS of text is real work: never on the screen's thread.
            val snippet = withContext(Dispatchers.Default) {
                val folded = text.searchFold()
                val at = folded.indexOf(needle)
                if (at < 0) return@withContext null
                // Folding keeps lengths for Turkish text, so the place maps back to the original.
                val from = (at - 40).coerceAtLeast(0)
                val to = (at + needle.length + 60).coerceAtMost(text.length)
                (if (from > 0) "…" else "") + text.substring(from, to).replace('\n', ' ').trim() + (if (to < text.length) "…" else "")
            } ?: continue
            hits += Hit(d.uri, d.name, snippet)
            if (hits.size >= limit) break
        }
        return Result(hits, skipped, examined, docs.size)
    }

    /** Forgets the kept text of every file (Settings, or to save space). */
    fun clear(context: Context) {
        dir(context).deleteRecursively()
    }
}

/** Legacy empty cache files could mean a failed read. Retry them. Only replace a cache file after
 * the complete extraction has been written, so the next search can retry an interrupted read. */
internal fun cachedSearchText(kept: File, read: () -> String?): String? {
    if (kept.length() > 0) {
        try {
            return kept.readText()
        } catch (_: IOException) {
            // A missing cache entry is recoverable from the document.
        }
    }
    val text = read() ?: return null
    try {
        val temp = File.createTempFile("index-", ".tmp", kept.parentFile)
        try {
            // A blank line has no searchable words and distinguishes a successful empty extraction.
            temp.writeText(text.ifEmpty { "\n" })
            Files.move(temp.toPath(), kept.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    } catch (_: IOException) {
        // The search can still use the extracted text when the cache cannot be written.
    }
    return text
}
