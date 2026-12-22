package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class GridAxisTest {
    // Columns A–D: 48, 100, hidden, 20 points; then 48 each.
    private val axis = GridAxis(intArrayOf(1, 2, 3), floatArrayOf(100f, 0f, 20f), 48f)

    @Test
    fun positionsFollowTheSizes() {
        assertEquals(0f, axis.start(0))
        assertEquals(148f, axis.start(2))
        assertEquals(148f, axis.start(3))
        assertEquals(168f, axis.start(4))
        assertEquals(168f + 96f, axis.start(6))
        assertEquals(48f, axis.size(10))
        assertEquals(0f, axis.size(2))
    }

    @Test
    fun findsTheLineAtAPosition() {
        assertEquals(0, axis.at(10f))
        assertEquals(1, axis.at(60f))
        assertEquals(3, axis.at(148f))
        assertEquals(3, axis.at(150f))
        assertEquals(4, axis.at(170f))
        assertEquals(6, axis.at(168f + 96f + 1f))
    }

    @Test
    fun oneLineCanBeResized() {
        val wider = axis.with(1, 150f)
        assertEquals(150f, wider.size(1))
        assertEquals(48f + 150f, wider.start(2))
        // Past the odd lines: the lines between take the default size.
        val far = axis.with(6, 10f)
        assertEquals(48f, far.size(5))
        assertEquals(10f, far.size(6))
        assertEquals(168f + 48f * 2 + 10f, far.start(7))
        // A line before the others.
        val first = axis.with(0, 30f)
        assertEquals(30f + 100f, first.start(2))
        // The original is unchanged.
        assertEquals(100f, axis.size(1))
        assertEquals(48f, axis.size(0))
    }

    @Test
    fun aMillionDefaultRowsCostNothing() {
        val rows = GridAxis(intArrayOf(999_999), floatArrayOf(0f), 20f)
        assertEquals(20f * 500_000, rows.start(500_000))
        assertEquals(500_000, rows.at(20f * 500_000 + 1f))
        assertEquals(1_000_000, rows.at(20f * 999_999))
    }

    @Test
    fun unsortedLinesAreSorted() {
        val a = GridAxis(intArrayOf(3, 1, 2), floatArrayOf(20f, 100f, 0f), 48f)
        for (i in 0..8) assertEquals(axis.start(i), a.start(i))
    }

    @Test
    fun matchesTheDenseAxisItReplaces() {
        val random = Random(7)
        repeat(200) {
            val default = listOf(15f, 20f, 48f, 64f)[random.nextInt(4)]
            val n = random.nextInt(0, 300)
            // Dense sizes as the bridge used to hand them over: hidden, default and odd lines.
            val dense = FloatArray(n) {
                when (random.nextInt(4)) {
                    0 -> 0f
                    1 -> random.nextInt(1, 200).toFloat()
                    else -> default
                }
            }
            val odd = dense.indices.filter { dense[it] != default }
            val sparse = GridAxis(odd.toIntArray(), FloatArray(odd.size) { dense[odd[it]] }, default)
            val old = DenseAxis(dense, default)
            for (i in 0..n + 20) {
                assertEquals(old.size(i), sparse.size(i))
                assertEquals(old.start(i), sparse.start(i), 0.01f)
            }
            val end = old.start(n + 20)
            for (j in 0..400) {
                val pos = if (j < 200) random.nextFloat() * end else old.start(random.nextInt(0, n + 20))
                assertEquals("pos $pos", old.at(pos), sparse.at(pos))
            }
            if (n > 0) {
                val i = random.nextInt(0, n + 10)
                val s = random.nextInt(0, 120).toFloat()
                val a = old.with(i, s)
                val b = sparse.with(i, s)
                for (k in 0..n + 20) assertEquals(a.start(k), b.start(k), 0.01f)
            }
        }
    }

    /** The axis before WP5: one size per line for the first lines, the default after them. */
    private class DenseAxis(private val sizes: FloatArray, private val default: Float) {
        private val start = FloatArray(sizes.size + 1).also { s ->
            for (i in sizes.indices) s[i + 1] = s[i] + sizes[i]
        }

        fun size(i: Int): Float = if (i < sizes.size) sizes[i] else default

        fun with(i: Int, size: Float): DenseAxis {
            val n = maxOf(sizes.size, i + 1)
            val out = FloatArray(n) { if (it < sizes.size) sizes[it] else default }
            out[i] = size
            return DenseAxis(out, default)
        }

        fun start(i: Int): Float = if (i <= sizes.size) start[i] else start[sizes.size] + (i - sizes.size) * default

        fun at(pos: Float): Int {
            val end = start[sizes.size]
            if (pos >= end) return sizes.size + ((pos - end) / default.coerceAtLeast(0.01f)).toInt()
            var lo = 0
            var hi = sizes.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (start[mid] <= pos) lo = mid else hi = mid - 1
            }
            while (lo < sizes.size - 1 && sizes[lo] == 0f) lo++
            return lo
        }
    }
}
