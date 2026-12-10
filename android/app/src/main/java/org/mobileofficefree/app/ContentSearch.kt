package org.mobileofficefree.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.mobileofficefree.engine.SearchPassage

/**
 * Searching inside files (VIZYON #7, docs/ICERIK-ARAMA.md): each document's words are read once
 * with the engine that opens it (`documentTextFd`) and kept in the app's own folder, with their
 * Turkish search form (`searchFold`), by the file's address, size and date; a changed file gets a
 * new entry and is read again. Later searches only read that kept text. Nothing leaves the phone;
 * the person's files are only read, never written.
 */
object ContentSearch {
    /** Files larger than this are not read for searching (bytes), nor more text than [MAX_CHARS]. */
    const val MAX_FILE = 40L * 1024 * 1024
    /** The background preparation leaves larger files for a search the person starts. */
    private const val BACKGROUND_MAX_FILE = 15L * 1024 * 1024
    private const val MAX_CHARS = 2_000_000
    /** Characters of text shown on each side of a match. */
    private const val SNIPPET_CONTEXT = 48

    /** One file the search may read: its address, name, size and date (for the kept text). */
    class Doc(val uri: Uri, val name: String, val size: Long, val date: Long)

    /** The most passages shown for one file (the first one always, the others when expanded). */
    private const val MAX_PASSAGES = 3

    /**
     * A file where every word was found: [count] times in all, [passages] of the text around them
     * (best first, the words highlighted), [rank] 0 for the exact phrase, 1 for all words close
     * together, 2 for the rest; [find] is what the opened document looks for first.
     */
    class Hit(
        val uri: Uri,
        val name: String,
        val passages: List<SearchPassage>,
        val count: Int,
        val rank: Int,
        val exact: Boolean,
        val find: String,
    )

    /**
     * [skipped]: files that could not be read; [tooLarge]: the names of files over [MAX_FILE],
     * not read at all; [examined] of [total] were looked at before the search stopped.
     */
    data class Result(val hits: List<Hit>, val skipped: Int, val tooLarge: List<String>, val examined: Int, val total: Int)

    /** Engine work runs on one thread of its own, never on the screen's, one file at a time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val reader = Dispatchers.IO.limitedParallelism(1)

    /** Files the background preparation could not read in this run of the app: not tried again until a search asks. */
    private val failed: MutableSet<String> = Collections.synchronizedSet(HashSet())

    private const val PREFS = "content_search"
    private const val KEY_BACKGROUND = "background"

    /** Whether the index is prepared in the background while the home screen is shown (Settings). */
    fun background(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_BACKGROUND, true)

    fun setBackground(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY_BACKGROUND, on) }
    }

    private fun dir(context: Context) = File(context.filesDir, "search-index").apply { mkdirs() }

    private fun key(d: Doc): String =
        MessageDigest.getInstance("SHA-1").digest("${d.uri}|${d.size}|${d.date}".toByteArray()).joinToString("") { "%02x".format(it) }

    private class Entry(val text: String, val folded: String)

    /** The words of [d] (read now with the engine, or kept), or null when it cannot be read. Call on [reader]. */
    private fun entryOf(context: Context, d: Doc): Entry? {
        val base = key(d)
        val folder = dir(context)
        val text = cachedSearchText(File(folder, "$base.txt")) { read(context, d) } ?: return null
        val folded = cachedSearchText(File(folder, "$base.fold")) {
            try {
                org.mobileofficefree.engine.searchFold(text)
            } catch (_: Exception) {
                null
            }
        } ?: return null
        return Entry(text, folded)
    }

    /** The search form of [d]'s words: the kept one when there is one, else read now. Call on [reader]. */
    private fun foldedOf(context: Context, d: Doc): String? {
        val kept = File(dir(context), "${key(d)}.fold")
        if (kept.length() > 0) {
            try {
                return kept.readText()
            } catch (_: IOException) {
                // Made again below.
            }
        }
        return entryOf(context, d)?.folded
    }

    /** The file's words, read through a descriptor so its bytes stay out of the Java heap. Opening never writes. */
    private fun read(context: Context, d: Doc): String? {
        val started = SystemClock.elapsedRealtime()
        return try {
            context.contentResolver.openFileDescriptor(d.uri, "r")?.use { pfd ->
                if (pfd.statSize > MAX_FILE) null
                else org.mobileofficefree.engine.documentTextFd(d.name, pfd.fd, MAX_CHARS.toUInt())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            Measurements.sample("İçerik arama: dosya okuma", SystemClock.elapsedRealtime() - started)
        }
    }

    private sealed interface Outcome {
        object Unreadable : Outcome
        object Missing : Outcome
        class Found(val hit: Hit) : Outcome
    }

    /**
     * The files among [docs] whose words contain every word of [query] in any order, a "quoted
     * phrase" as written (Turkish case, accents and ı/i folded: "sirket" finds "Şirket"), at
     * most [limit]: the exact phrase first, then all words close together, then the rest, and
     * within each those with the query's own letters first; [progress] hears how many were
     * looked at.
     */
    suspend fun search(context: Context, docs: List<Doc>, query: String, limit: Int = 100, progress: (Int, Int) -> Unit): Result {
        val q = query.trim()
        val terms = withContext(reader) { runCatching { org.mobileofficefree.engine.searchTerms(q) }.getOrDefault(emptyList()) }
        if (terms.sumOf { it.trim().length } < 2) return Result(emptyList(), 0, emptyList(), 0, docs.size)
        val hits = ArrayList<Hit>()
        val tooLarge = ArrayList<String>()
        var skipped = 0
        var examined = 0
        for ((i, d) in docs.withIndex()) {
            progress(i + 1, docs.size)
            yield()
            examined++
            if (d.size > MAX_FILE) {
                tooLarge += d.name
                continue
            }
            val outcome = withContext<Outcome>(reader) {
                // Only the search form is read for every file; the words themselves only for a match.
                val folded = foldedOf(context, d) ?: return@withContext Outcome.Unreadable
                // Each word of a quoted phrase on its own: an index kept by an older version may still
                // have line breaks between words. The engine then checks the phrase itself.
                if (!terms.all { t -> t.split(' ').all { folded.contains(it) } }) return@withContext Outcome.Missing
                val text = entryOf(context, d)?.text ?: return@withContext Outcome.Unreadable
                val m = runCatching { org.mobileofficefree.engine.searchMatches(text, q, SNIPPET_CONTEXT.toUInt(), MAX_PASSAGES.toUInt()) }.getOrNull()
                    ?: return@withContext Outcome.Missing
                Outcome.Found(Hit(d.uri, d.name, m.passages, m.count.toInt(), m.rank.toInt(), m.exact, m.find))
            }
            when (outcome) {
                Outcome.Unreadable -> skipped++
                Outcome.Missing -> Unit
                is Outcome.Found -> hits += outcome.hit
            }
            if (hits.size >= limit) break
        }
        // Stable: within each group the files keep the list's order.
        return Result(hits.sortedWith(compareBy<Hit>({ it.rank }, { if (it.exact) 0 else 1 })), skipped, tooLarge, examined, docs.size)
    }

    /**
     * Reads the words of every file among [docs] not yet kept (one at a time, on the engine
     * thread, with a pause between files), so later searches are quick. Files over
     * [BACKGROUND_MAX_FILE] are left for a search the person starts. When it got through the
     * whole list, entries of files no longer in it are dropped. [progress] hears files done of
     * those to read.
     */
    suspend fun prepare(context: Context, docs: List<Doc>, progress: (Int, Int) -> Unit) {
        val folder = withContext(reader) { dir(context) }
        val todo = withContext(reader) {
            docs.filter { d ->
                val base = key(d)
                d.size <= BACKGROUND_MAX_FILE && base !in failed && File(folder, "$base.fold").length() == 0L
            }
        }
        // The engines' library is loaded (if it is not yet) at normal priority, before the reads
        // drop to background priority: loading holds the system's linker, which other threads may wait for.
        if (todo.isNotEmpty()) withContext(reader) { runCatching { org.mobileofficefree.engine.searchFold("") } }
        for ((i, d) in todo.withIndex()) {
            progress(i, todo.size)
            yield()
            withContext(reader) {
                // At background priority while it reads (the thread is a shared worker, so its
                // priority is put back after): the screen's own threads come first for the CPU.
                val tid = android.os.Process.myTid()
                val before = runCatching { android.os.Process.getThreadPriority(tid) }.getOrNull()
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                val read = try {
                    entryOf(context, d)
                } finally {
                    if (before != null) runCatching { android.os.Process.setThreadPriority(before) }
                }
                if (read == null) failed += key(d)
            }
            // Leave the phone room for the person: the index is not urgent.
            delay(150)
        }
        progress(todo.size, todo.size)
        withContext(reader) { prune(folder, docs) }
    }

    /** Drops kept text of files not among [docs] (deleted, or changed since: a new entry was made). */
    private fun prune(folder: File, docs: List<Doc>) {
        val keep = docs.mapTo(HashSet()) { key(it) }
        folder.listFiles()?.forEach { f ->
            if (f.name.substringBefore('.') !in keep) f.delete()
        }
    }

    /** How many bytes the kept text takes in the app's folder. Call off the main thread. */
    fun size(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Forgets the kept text of every file (Settings, or to save space). */
    suspend fun clear(context: Context) {
        withContext(reader) {
            dir(context).deleteRecursively()
            failed.clear()
        }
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
