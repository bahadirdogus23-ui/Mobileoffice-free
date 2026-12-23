package org.mobileofficefree.app

import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * How the spreadsheet grid answers fingers on its handles and a hardware keyboard: plain logic,
 * tested on the JVM (SheetGridInputTest). The grid draws and measures; this decides.
 */

/** Excel's last row and column (0-based). */
internal const val LAST_ROW = 1_048_575
internal const val LAST_COL = 16_383

/** The handles drawn on a selection: its two corners (round) and the fill handle (square). */
internal enum class GridHandle { START, END, FILL }

/**
 * The handle under ([x], [y]), if any: the nearest whose centre is within reach. The round corner
 * handles answer within [radius] of ([sx], [sy]) and ([ex], [ey]); the fill square within
 * [fillRadius] of ([fx], [fy]). Null [fx] leaves the fill handle out.
 */
internal fun hitGridHandle(
    x: Float,
    y: Float,
    sx: Float,
    sy: Float,
    ex: Float,
    ey: Float,
    fx: Float?,
    fy: Float?,
    radius: Float,
    fillRadius: Float,
): GridHandle? {
    fun d2(ax: Float, ay: Float) = (x - ax) * (x - ax) + (y - ay) * (y - ay)
    var best: GridHandle? = null
    var bestD = Float.MAX_VALUE
    fun consider(h: GridHandle, ax: Float, ay: Float, reach: Float) {
        val d = d2(ax, ay)
        if (d <= reach * reach && d < bestD) {
            best = h
            bestD = d
        }
    }
    consider(GridHandle.START, sx, sy, radius)
    consider(GridHandle.END, ex, ey, radius)
    if (fx != null && fy != null) consider(GridHandle.FILL, fx, fy, fillRadius)
    return best
}

/**
 * The selection while corner [handle] of [bounds] ([first row, first column, last row, last
 * column]) is dragged to cell ([row], [col]): [anchor row, anchor column, end row, end column].
 * The opposite corner stays put and becomes the anchor.
 */
internal fun handleDragRange(handle: GridHandle, bounds: IntArray, row: Int, col: Int): IntArray = when (handle) {
    GridHandle.START -> intArrayOf(bounds[2], bounds[3], row, col)
    else -> intArrayOf(bounds[0], bounds[1], row, col)
}

/**
 * Where a fill-handle drag from [source] ([first row, first column, last row, last column]) to
 * cell ([row], [col]) fills: the source stretched along one axis, down, up, right or left,
 * whichever the finger went further outside it, as Excel's handle does. Null while the finger is
 * still inside the source (nothing to fill).
 */
internal fun fillTarget(source: IntArray, row: Int, col: Int): IntArray? {
    val (r0, c0, r1, c1) = source
    val dr = when {
        row > r1 -> row - r1
        row < r0 -> r0 - row
        else -> 0
    }
    val dc = when {
        col > c1 -> col - c1
        col < c0 -> c0 - col
        else -> 0
    }
    if (dr == 0 && dc == 0) return null
    return if (dr >= dc) {
        intArrayOf(minOf(r0, row).coerceAtLeast(0), c0, maxOf(r1, row).coerceAtMost(LAST_ROW), c1)
    } else {
        intArrayOf(r0, minOf(c0, col).coerceAtLeast(0), r1, maxOf(c1, col).coerceAtMost(LAST_COL))
    }
}

/** A range as A1 text: "B3" or "B3:D9". */
internal fun a1Range(b: IntArray): String =
    if (b[0] == b[2] && b[1] == b[3]) cellName(b[0], b[1]) else cellName(b[0], b[1]) + ":" + cellName(b[2], b[3])

/** Keys the grid answers, by meaning; the screen maps its key codes to these. */
internal enum class GridKey {
    UP, DOWN, LEFT, RIGHT, TAB, ENTER, F2, DELETE, BACKSPACE, ESCAPE, PAGE_UP, PAGE_DOWN, HOME, END, SPACE,
    A, B, C, F, I, S, U, V, X, Y, Z,
    /** Any other key: only its character counts (typing in the cell). */
    OTHER,
}

/** What a key on the grid does. */
internal sealed interface GridAction {
    /** Arrows: one step ([extend]: the far corner moves, Shift); [jump]: to the edge of the data (Ctrl). */
    data class Move(val dr: Int, val dc: Int, val extend: Boolean, val jump: Boolean) : GridAction
    /** Page Up/Down: a screenful of rows. */
    data class Page(val down: Boolean, val extend: Boolean) : GridAction
    /** Home: the row's first column; with [sheetStart] (Ctrl+Home) the sheet's first cell under the frozen panes. */
    data class Home(val sheetStart: Boolean, val extend: Boolean) : GridAction
    /** Ctrl+End: the last cell of the used area. */
    data class End(val extend: Boolean) : GridAction
    /** Tab, Shift+Tab, Enter, Shift+Enter: the selection becomes the next cell. */
    data class Next(val dr: Int, val dc: Int) : GridAction
    /** A printable character: typing starts in the selected cell with it. */
    data class Type(val text: String) : GridAction
    /** Shift+Space (a row) or Ctrl+Space (a column): the whole line. */
    data class SelectLine(val row: Boolean) : GridAction
    data object Edit : GridAction
    data object Clear : GridAction
    /** Backspace: the cell is typed in afresh, empty. */
    data object EditEmpty : GridAction
    data object Cancel : GridAction
    data object Copy : GridAction
    data object Cut : GridAction
    data object Paste : GridAction
    data object Undo : GridAction
    data object Redo : GridAction
    data object SelectAll : GridAction
    data object Find : GridAction
    data object Save : GridAction
    data object Bold : GridAction
    data object Italic : GridAction
    data object Underline : GridAction
}

/** Whether code point [cp] is a character typed into a cell (not a control or a key without one). */
internal fun isTypedCharacter(cp: Int): Boolean =
    cp >= 0x20 && cp != 0x7F && Character.isValidCodePoint(cp) && !Character.isISOControl(cp) &&
        Character.getType(cp) != Character.PRIVATE_USE.toInt() && Character.getType(cp) != Character.UNASSIGNED.toInt()

/**
 * What [key] does on the grid, with Ctrl, Shift and Alt as held; [codePoint] is the character the
 * key types (0 for none). Null: the grid leaves the key alone (the screen or the system takes it).
 * AltGr (Alt, or Ctrl and Alt together) still types: the Turkish Q keyboard types @ with it.
 */
internal fun gridKeyAction(key: GridKey, ctrl: Boolean, shift: Boolean, alt: Boolean, codePoint: Int): GridAction? {
    when (key) {
        GridKey.UP -> return GridAction.Move(-1, 0, shift, ctrl)
        GridKey.DOWN -> return GridAction.Move(1, 0, shift, ctrl)
        GridKey.LEFT -> return GridAction.Move(0, -1, shift, ctrl)
        GridKey.RIGHT -> return GridAction.Move(0, 1, shift, ctrl)
        GridKey.TAB -> return if (ctrl || alt) null else GridAction.Next(0, if (shift) -1 else 1)
        GridKey.ENTER -> return if (ctrl || alt) null else GridAction.Next(if (shift) -1 else 1, 0)
        GridKey.PAGE_UP -> return if (ctrl || alt) null else GridAction.Page(down = false, extend = shift)
        GridKey.PAGE_DOWN -> return if (ctrl || alt) null else GridAction.Page(down = true, extend = shift)
        GridKey.HOME -> return GridAction.Home(sheetStart = ctrl, extend = shift)
        GridKey.END -> return if (ctrl) GridAction.End(extend = shift) else null
        GridKey.F2 -> return GridAction.Edit
        GridKey.DELETE -> return GridAction.Clear
        GridKey.BACKSPACE -> return if (ctrl || alt) null else GridAction.EditEmpty
        GridKey.ESCAPE -> return GridAction.Cancel
        GridKey.SPACE -> when {
            ctrl && !alt -> return GridAction.SelectLine(row = false)
            shift && !alt -> return GridAction.SelectLine(row = true)
        }
        else -> Unit
    }
    if (ctrl && !alt) {
        return when (key) {
            GridKey.A -> GridAction.SelectAll
            GridKey.B -> GridAction.Bold
            GridKey.C -> GridAction.Copy
            GridKey.F -> GridAction.Find
            GridKey.I -> GridAction.Italic
            GridKey.S -> GridAction.Save
            GridKey.U -> GridAction.Underline
            GridKey.V -> GridAction.Paste
            GridKey.X -> GridAction.Cut
            GridKey.Y -> GridAction.Redo
            GridKey.Z -> if (shift) GridAction.Redo else GridAction.Undo
            else -> null
        }
    }
    return if (isTypedCharacter(codePoint)) GridAction.Type(String(Character.toChars(codePoint))) else null
}

/**
 * One step of [d] lines (negative: back) from line [from], over hidden lines as Excel steps:
 * hidden ones are passed by. Stays at [from] when only hidden lines lie that way.
 */
internal fun stepLine(from: Int, d: Int, last: Int, hidden: (Int) -> Boolean): Int {
    if (d == 0) return from
    var t = (from + d).coerceIn(0, last)
    val dir = if (d > 0) 1 else -1
    while (hidden(t)) {
        val n = t + dir
        if (n < 0 || n > last) {
            // Hidden all the way to the edge: back towards [from] to the nearest shown line.
            var b = t
            while (b != from && hidden(b)) b -= dir
            return b
        }
        t = n
    }
    return t
}

/**
 * The cell an arrow (or Tab, Enter, Page Up/Down) moves the selection to from cell ([row],
 * [col]): a merged cell is left from its far edge and entered at its first cell; hidden rows and
 * columns are passed by.
 */
internal fun moveCell(
    row: Int,
    col: Int,
    dr: Int,
    dc: Int,
    merges: List<IntArray>,
    hiddenRow: (Int) -> Boolean,
    hiddenCol: (Int) -> Boolean,
): Pair<Int, Int> {
    val m = merges.firstOrNull { row in it[0]..it[2] && col in it[1]..it[3] }
    val fromRow = if (m == null) row else if (dr > 0) m[2] else if (dr < 0) m[0] else row
    val fromCol = if (m == null) col else if (dc > 0) m[3] else if (dc < 0) m[1] else col
    val r = stepLine(fromRow, dr, LAST_ROW, hiddenRow)
    val c = stepLine(fromCol, dc, LAST_COL, hiddenCol)
    val into = merges.firstOrNull { r in it[0]..it[2] && c in it[1]..it[3] }
    return if (into != null) into[0] to into[1] else r to c
}

/**
 * The far corner after Shift+arrow: the edge of [bounds] (the selection grown over merged cells)
 * that the anchor ([anchorRow], [anchorCol]) does not hold moves by ([dr], [dc]).
 * [end] is the current far corner, kept on the axis that does not move.
 */
internal fun extendEnd(
    anchorRow: Int,
    anchorCol: Int,
    endRow: Int,
    endCol: Int,
    bounds: IntArray,
    dr: Int,
    dc: Int,
    hiddenRow: (Int) -> Boolean,
    hiddenCol: (Int) -> Boolean,
): Pair<Int, Int> {
    val r = if (dr == 0) endRow else stepLine(if (anchorRow == bounds[0]) bounds[2] else bounds[0], dr, LAST_ROW, hiddenRow)
    val c = if (dc == 0) endCol else stepLine(if (anchorCol == bounds[1]) bounds[3] else bounds[1], dc, LAST_COL, hiddenCol)
    return r to c
}

/** Rows a Page Up or Down moves: the rows in view less one, at least one. */
internal fun pageRows(viewHeight: Float, rowHeight: Float): Int =
    if (rowHeight <= 0f) 1 else (viewHeight / rowHeight).toInt().minus(1).coerceAtLeast(1)

/**
 * The lines Unhide works on for the selected lines [first]..[last]: those, and the hidden lines
 * right beside them (a hidden row is hard to select; holding the row next to it is enough).
 */
internal fun unhideSpan(first: Int, last: Int, max: Int, hidden: (Int) -> Boolean): IntRange {
    var a = first
    var b = last
    while (a > 0 && hidden(a - 1)) a--
    while (b < max && hidden(b + 1)) b++
    return a..b
}

/** A file's zoom (percent) as the grid's scale; the grid zooms between 40 % and 300 %. */
internal fun zoomScale(percent: Int): Float = (percent.coerceIn(10, 400) / 100f).coerceIn(MIN_GRID_SCALE, MAX_GRID_SCALE)

/** The grid's scale as the zoom kept in the file (percent, 10–400). */
internal fun zoomPercent(scale: Float): Int = (scale * 100f).roundToInt().coerceIn(10, 400)

/** Whether a zoom worth writing to the file differs from [saved] (a nudge of a percent is not). */
internal fun zoomChanged(saved: Int, scale: Float): Boolean = abs(zoomPercent(scale) - saved) >= 2

internal const val MIN_GRID_SCALE = 0.4f
internal const val MAX_GRID_SCALE = 3f

/** A column width in GridCraft's unit (Excel's pixels) as Excel's characters. */
internal fun widthChars(px: Float): Double = when {
    px <= 0f -> 0.0
    px < 12f -> px / 12.0
    else -> (px - 5.0) / 7.0
}

/** A row height in GridCraft's unit (Excel's pixels) as points. */
internal fun heightPoints(px: Float): Double = px * 0.75

/** A size shown in the width and height dialog: at most two decimals, the Turkish way when [turkish]. */
internal fun sizeText(value: Double, turkish: Boolean): String {
    val t = ((value * 100).roundToInt() / 100.0).toString().removeSuffix(".0")
    return if (turkish) t.replace('.', ',') else t
}

/**
 * A size typed into the width (characters, 0–255) or height (points, 0–409.5) dialog: a comma or
 * a point before the decimals. Null when it is not a number or out of range.
 */
internal fun parseLineSize(text: String, rows: Boolean): Double? {
    val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
    if (v.isNaN()) return null
    return v.takeIf { it >= 0.0 && it <= if (rows) 409.5 else 255.0 }
}

/**
 * The selection from ([row], [col]) to ([endRow], [endCol]) as [first row, first column, last
 * row, last column], grown to take in every merged range it touches as Excel's is (not for a
 * [wholeLine] chosen by its header).
 */
internal fun selectionBox(row: Int, col: Int, endRow: Int, endCol: Int, merges: List<IntArray>, wholeLine: Boolean): IntArray {
    var r0 = minOf(row, endRow)
    var r1 = maxOf(row, endRow)
    var c0 = minOf(col, endCol)
    var c1 = maxOf(col, endCol)
    var grown = !wholeLine
    while (grown) {
        grown = false
        for (m in merges) {
            if (m[0] <= r1 && m[2] >= r0 && m[1] <= c1 && m[3] >= c0 && (m[0] < r0 || m[2] > r1 || m[1] < c0 || m[3] > c1)) {
                r0 = minOf(r0, m[0]); r1 = maxOf(r1, m[2]); c0 = minOf(c0, m[1]); c1 = maxOf(c1, m[3])
                grown = true
            }
        }
    }
    return intArrayOf(r0, c0, r1, c1)
}

/**
 * Where the field typed in over a cell begins along one axis: at the cell ([cell]), moved just
 * enough that all [size] pixels of it lie between [from] and [to]. A cell panned out of view, or
 * one larger than the screen, still leaves the whole field, and so the cursor, in sight.
 */
internal fun editorStart(cell: Int, size: Int, from: Int, to: Int): Int = minOf(cell, to - size).coerceAtLeast(from)
