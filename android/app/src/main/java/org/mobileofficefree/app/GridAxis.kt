package org.mobileofficefree.app

/**
 * Positions along one axis of a sheet (columns or rows): [default] for every line except the
 * ones in [lines] (ascending), which are [sizes] long. Sizes are in the grid's unit; 0 is a
 * hidden line. Lookups are O(log n) in the number of odd-sized lines, so a sheet of a million
 * rows costs only what its odd rows cost.
 */
class GridAxis(lines: IntArray, sizes: FloatArray, private val default: Float) {
    private val lines: IntArray
    private val sizes: FloatArray

    /** extra[k]: how much longer than the default the odd lines before lines[k] are together. */
    private val extra: DoubleArray

    init {
        require(lines.size == sizes.size) { "lines and sizes differ in length" }
        // Sorted, one entry per line (a later entry wins), as the engine hands them over.
        val sorted = lines.indices.all { it == 0 || lines[it - 1] < lines[it] }
        if (sorted) {
            this.lines = lines
            this.sizes = sizes
        } else {
            val byLine = java.util.TreeMap<Int, Float>()
            for (i in lines.indices) byLine[lines[i]] = sizes[i]
            this.lines = byLine.keys.toIntArray()
            this.sizes = byLine.values.toFloatArray()
        }
        extra = DoubleArray(this.lines.size + 1)
        for (k in this.lines.indices) extra[k + 1] = extra[k] + (this.sizes[k] - default)
    }

    /** Every line [default] long. */
    constructor(default: Float) : this(IntArray(0), FloatArray(0), default)

    /** The index in [lines] of line [i], or -(insertion point) - 1. */
    private fun find(i: Int): Int = java.util.Arrays.binarySearch(lines, i)

    /** How many odd lines come before line [i]. */
    private fun before(i: Int): Int = find(i).let { if (it >= 0) it else -it - 1 }

    fun size(i: Int): Float = find(i).let { if (it >= 0) sizes[it] else default }

    /** The same axis with line [i] made [size] long (a column or row being dragged wider). */
    fun with(i: Int, size: Float): GridAxis {
        val k = find(i)
        if (k >= 0) {
            val s = sizes.copyOf()
            s[k] = size
            return GridAxis(lines, s, default)
        }
        val at = -k - 1
        val l = IntArray(lines.size + 1)
        val s = FloatArray(sizes.size + 1)
        lines.copyInto(l, 0, 0, at)
        sizes.copyInto(s, 0, 0, at)
        l[at] = i
        s[at] = size
        lines.copyInto(l, at + 1, at)
        sizes.copyInto(s, at + 1, at)
        return GridAxis(l, s, default)
    }

    private fun startExact(i: Int): Double = i.toDouble() * default + extra[before(i)]

    /** Where line [i] starts. */
    fun start(i: Int): Float = startExact(i).toFloat()

    /** The line at position [pos] (≥ 0): the last one starting at or before it, so never a hidden one. */
    fun at(pos: Float): Int {
        val p = pos.toDouble()
        val step = default.coerceAtLeast(0.01f).toDouble()
        // The last odd line starting at or before pos (starts never decrease along the axis).
        var lo = 0
        var hi = lines.size - 1
        var k = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].toDouble() * default + extra[mid] <= p) {
                k = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (k < 0) {
            // Before the first odd line: default lines from 0.
            val i = (p / step).toLong().coerceAtLeast(0L)
            val limit = if (lines.isEmpty()) Int.MAX_VALUE.toLong() else lines[0] - 1L
            return minOf(i, limit).coerceAtLeast(0L).toInt()
        }
        val end = (lines[k] + 1.0) * default + extra[k + 1]
        if (p < end) return lines[k]
        // Default lines after it, up to the next odd line.
        val i = lines[k] + 1L + ((p - end) / step).toLong()
        val limit = if (k + 1 < lines.size) lines[k + 1] - 1L else Int.MAX_VALUE.toLong()
        return minOf(i, limit).toInt()
    }
}
