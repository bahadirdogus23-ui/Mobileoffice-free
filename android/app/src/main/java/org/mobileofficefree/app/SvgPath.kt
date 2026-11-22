package org.mobileofficefree.app

/**
 * SVG path data (the subset the Bado icons use: M L H V C S Q A Z, absolute and relative) read
 * into absolute drawing steps. Pure Kotlin, so the JVM tests check every icon; BadoIcons.kt
 * replays the steps into Compose's path builder.
 */
object SvgPath {
    sealed interface Op {
        data class Move(val x: Float, val y: Float) : Op
        data class Line(val x: Float, val y: Float) : Op
        data class Cubic(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val x: Float, val y: Float) : Op
        /** An elliptical arc to ([x], [y]), as SVG's `A`: [large] arc and [sweep] (clockwise on screen) flags. */
        data class Arc(val rx: Float, val ry: Float, val rotation: Float, val large: Boolean, val sweep: Boolean, val x: Float, val y: Float) : Op
        data object Close : Op
    }

    private val token = Regex("[MmLlHhVvCcSsQqAaZz]|-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")

    fun parse(d: String): List<Op> {
        val tokens = token.findAll(d).map { it.value }.toList()
        val out = ArrayList<Op>()
        var i = 0
        var cmd = 'M'
        var x = 0f
        var y = 0f
        var startX = 0f
        var startY = 0f
        var lastControl: Pair<Float, Float>? = null
        fun num(): Float = tokens.getOrNull(i++)?.toFloatOrNull() ?: throw IllegalArgumentException("number expected at token ${i - 1} in \"$d\"")
        while (i < tokens.size) {
            val t = tokens[i]
            if (t.length == 1 && t[0].isLetter()) {
                cmd = t[0]
                i++
                if (cmd == 'Z' || cmd == 'z') {
                    out += Op.Close
                    x = startX
                    y = startY
                    lastControl = null
                    continue
                }
            }
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> {
                    var nx = num()
                    var ny = num()
                    if (rel) { nx += x; ny += y }
                    x = nx; y = ny; startX = x; startY = y
                    out += Op.Move(x, y)
                    // Further pairs after a move are lines.
                    cmd = if (rel) 'l' else 'L'
                    lastControl = null
                }
                'L' -> {
                    var nx = num()
                    var ny = num()
                    if (rel) { nx += x; ny += y }
                    x = nx; y = ny
                    out += Op.Line(x, y)
                    lastControl = null
                }
                'H' -> {
                    val nx = num()
                    x = if (rel) x + nx else nx
                    out += Op.Line(x, y)
                    lastControl = null
                }
                'V' -> {
                    val ny = num()
                    y = if (rel) y + ny else ny
                    out += Op.Line(x, y)
                    lastControl = null
                }
                'C', 'S' -> {
                    val x1: Float
                    val y1: Float
                    if (cmd.uppercaseChar() == 'C') {
                        val a = num()
                        val b = num()
                        x1 = if (rel) a + x else a
                        y1 = if (rel) b + y else b
                    } else {
                        val lc = lastControl
                        x1 = if (lc != null) 2 * x - lc.first else x
                        y1 = if (lc != null) 2 * y - lc.second else y
                    }
                    var x2 = num()
                    var y2 = num()
                    var nx = num()
                    var ny = num()
                    if (rel) { x2 += x; y2 += y; nx += x; ny += y }
                    out += Op.Cubic(x1, y1, x2, y2, nx, ny)
                    lastControl = x2 to y2
                    x = nx; y = ny
                }
                'Q' -> {
                    var qx = num()
                    var qy = num()
                    var nx = num()
                    var ny = num()
                    if (rel) { qx += x; qy += y; nx += x; ny += y }
                    out += Op.Cubic(x + 2f / 3f * (qx - x), y + 2f / 3f * (qy - y), nx + 2f / 3f * (qx - nx), ny + 2f / 3f * (qy - ny), nx, ny)
                    x = nx; y = ny
                    lastControl = null
                }
                'A' -> {
                    val rx = num()
                    val ry = num()
                    val rot = num()
                    val large = num() != 0f
                    val sweep = num() != 0f
                    var nx = num()
                    var ny = num()
                    if (rel) { nx += x; ny += y }
                    out += Op.Arc(rx, ry, rot, large, sweep, nx, ny)
                    x = nx; y = ny
                    lastControl = null
                }
                else -> throw IllegalArgumentException("unsupported command '$cmd' in \"$d\"")
            }
        }
        return out
    }
}
