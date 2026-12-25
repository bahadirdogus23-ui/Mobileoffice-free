package org.mobileofficefree.app

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The pictures placed on a workbook's sheets, read as the grid draws them and at about the size it
 * draws them, within [budget] bytes; those drawn longest ago go first. A sheet of site photos holds
 * more than a phone has memory for: 60 photos of 12 megapixels took 3 GB when all were read, whole,
 * as the sheet opened. For the UI thread; [read] gives the file of picture (sheet, index) and is
 * called for one at a time.
 */
internal class SheetPictures(private val scope: CoroutineScope, budget: Int, private val read: suspend (sheet: Int, index: Int) -> ByteArray?) {
    /** What the grid draws. Read while it draws, so the sheet is drawn again once a picture is ready. */
    private val ready = mutableStateMapOf<Pair<Int, Int>, Bitmap>()

    /** The size each was last read for, also when that failed: a picture Android cannot read is asked for once. */
    private val readFor = HashMap<Pair<Int, Int>, Int>()

    private val kept = object : LruCache<Pair<Int, Int>, Bitmap>(budget) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.byteCount

        override fun entryRemoved(evicted: Boolean, key: Pair<Int, Int>, oldValue: Bitmap, newValue: Bitmap?) {
            if (!evicted) return
            ready.remove(key)
            readFor.remove(key)
        }
    }

    /** Asked for and not read yet, with the size, the one asked for last at the end. */
    private val waiting = LinkedHashMap<Pair<Int, Int>, Int>()
    private var work: Job? = null

    /** Rises when everything is forgotten: a picture still being read then is not shown. */
    private var generation = 0

    /** Picture [index] of [sheet], which is being drawn [long] pixels long; null, or a coarser one, while it is read. */
    fun picture(sheet: Int, index: Int, long: Int): Bitmap? {
        val key = sheet to index
        kept.get(key) // Counts as used now.
        val side = pictureSide(long)
        if ((readFor[key] ?: 0) < side) want(key, side)
        return ready[key]
    }

    /** Lets go of all of them (another document or sheet, or the pictures changed). */
    fun clear() {
        generation++
        waiting.clear()
        kept.evictAll()
        ready.clear()
        readFor.clear()
    }

    private fun want(key: Pair<Int, Int>, side: Int) {
        waiting.remove(key)
        waiting[key] = side
        // Flung past: asked for again if it comes back.
        if (waiting.size > MOST_WAITING) waiting.remove(waiting.keys.first())
        if (work?.isActive == true) return
        work = scope.launch {
            while (isActive && waiting.isNotEmpty()) {
                // The last one first: it is on the screen now.
                val next = waiting.keys.last()
                val wanted = waiting.remove(next) ?: continue
                val now = generation
                val bitmap = runCatching { read(next.first, next.second)?.let { bytes -> withContext(Dispatchers.Default) { storedPicture(wanted) { bytes.inputStream() } } } }.getOrNull()
                if (now != generation) continue
                readFor[next] = wanted
                if (bitmap != null) {
                    ready[next] = bitmap
                    kept.put(next, bitmap)
                }
            }
        }
    }

    private companion object {
        const val MOST_WAITING = 40
    }
}

/** The size a picture drawn [long] pixels long is read at: the next power of two (64 to 2048), so that a pinch does not read it again at every step. */
internal fun pictureSide(long: Int): Int = (Integer.highestOneBit((long - 1).coerceAtLeast(1)) * 2).coerceIn(64, 2048)
