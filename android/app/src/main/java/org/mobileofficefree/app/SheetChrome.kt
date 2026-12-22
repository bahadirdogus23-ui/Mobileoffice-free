package org.mobileofficefree.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/*
 * The spreadsheet screen's bars around the grid: when they are in view, and what the slim bottom
 * row says about the selection. Plain logic, tested on the JVM (SheetChromeTest).
 */

/**
 * Which of the spreadsheet screen's bars are in view. [fullScreen]: only the grid (the person's
 * choice, kept in [SheetViewPrefs]). [scrolledAway]: the bars slid away while the sheet was panned
 * on; panning back or a tap brings them again. [travel] is the pan gathered towards the next
 * change, in pixels: positive while reading on down the sheet, negative while going back.
 */
internal data class SheetChrome(
    val fullScreen: Boolean = false,
    val scrolledAway: Boolean = false,
    val travel: Float = 0f,
) {
    /**
     * Whether the bars are drawn. [pinned]: they must stay (a cell or the formula being typed in,
     * find open, a screen reader on), whatever the panning did.
     */
    fun barsShown(pinned: Boolean): Boolean = !fullScreen && (pinned || !scrolledAway)

    /**
     * The finger moved the sheet by [fingerDy] pixels (negative: up, so the sheet reads on down).
     * Past [threshold] in one direction the bars slide away, or come back.
     */
    fun panned(fingerDy: Float, threshold: Float, pinned: Boolean): SheetChrome {
        if (fullScreen || pinned) return settled()
        val step = -fingerDy
        if (step == 0f || threshold <= 0f) return this
        // A turn of direction starts the count again.
        val gathered = (if (travel == 0f || (travel > 0f) == (step > 0f)) travel + step else step).coerceIn(-threshold, threshold)
        return when {
            !scrolledAway && gathered >= threshold -> copy(scrolledAway = true, travel = 0f)
            scrolledAway && gathered <= -threshold -> copy(scrolledAway = false, travel = 0f)
            else -> copy(travel = gathered)
        }
    }

    /** A tap on the sheet: the bars come back (full screen stays). */
    fun tapped(): SheetChrome = settled()

    /** Full screen turned on or off; the bars are in view again when it ends. */
    fun withFullScreen(on: Boolean): SheetChrome = SheetChrome(fullScreen = on)

    /** Back: leaves full screen when on (the new state), else null (Back is the screen's). */
    fun back(): SheetChrome? = if (fullScreen) withFullScreen(false) else null

    private fun settled(): SheetChrome = if (scrolledAway || travel != 0f) copy(scrolledAway = false, travel = 0f) else this
}

/** The spreadsheet screen's own choices, kept across launches: the tool strip and full screen. */
internal class SheetViewPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** The tool strip under the formula bar is shown. */
    var tools by mutableStateOf(prefs.getBoolean(TOOLS, true))
        private set

    /** Spreadsheets open full screen (only the grid, no system bars). */
    var fullScreen by mutableStateOf(prefs.getBoolean(FULL_SCREEN, false))
        private set

    fun updateTools(on: Boolean) {
        tools = on
        prefs.edit { putBoolean(TOOLS, on) }
    }

    fun updateFullScreen(on: Boolean) {
        fullScreen = on
        prefs.edit { putBoolean(FULL_SCREEN, on) }
    }

    companion object {
        const val NAME = "sheet_view"
        private const val TOOLS = "tools"
        private const val FULL_SCREEN = "full_screen"
    }
}

/** A place typed into "Go to": [sheetName] (null: the shown sheet) and a cell or range, 0-based. */
internal data class CellTarget(val sheetName: String?, val row: Int, val col: Int, val endRow: Int, val endCol: Int) {
    val isRange: Boolean get() = row != endRow || col != endCol
}

private val CELL = Regex("""\$?([A-Za-z]{1,3})\$?([0-9]{1,7})""")

/**
 * A cell ("B12", "$B$12"), a range ("A1:C5", either corner first) or either on a named sheet
 * ("Sayfa2!B3", "'Gelir gider'!A1:B2"), as the name box takes it; null when it is none of these
 * or lies outside Excel's 1 048 576 rows and 16 384 columns (XFD).
 */
internal fun parseCellTarget(text: String): CellTarget? {
    var rest = text.trim()
    if (rest.isEmpty()) return null
    var sheet: String? = null
    val bang = rest.lastIndexOf('!')
    if (bang >= 0) {
        val name = rest.substring(0, bang).trim()
        rest = rest.substring(bang + 1).trim()
        sheet = if (name.length >= 2 && name.startsWith("'") && name.endsWith("'")) name.substring(1, name.length - 1).replace("''", "'") else name
        if (sheet.isEmpty()) return null
    }
    val parts = rest.split(':')
    if (parts.size > 2) return null
    val cells = parts.map { part -> cellIndex(part.trim()) ?: return null }
    val a = cells.first()
    val b = cells.last()
    return CellTarget(sheet, minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
}

/** "B12" → (11, 1); null outside the sheet. */
private fun cellIndex(text: String): Pair<Int, Int>? {
    val m = CELL.matchEntire(text) ?: return null
    val col = m.groupValues[1].uppercase(Locale.ROOT).fold(0) { n, ch -> n * 26 + (ch - 'A' + 1) } - 1
    val row = m.groupValues[2].toInt() - 1
    if (row !in 0 until 1_048_576 || col !in 0 until 16_384) return null
    return row to col
}

/** What the engine's `selection.stats` says about the selected cells (hidden rows left out). */
internal data class SelectionStats(
    /** Cells that are not empty (Excel's "Count"). */
    val count: Long,
    /** Cells holding a number ("Numerical Count"). */
    val numeric: Long,
    val sum: Double,
    val average: Double?,
    val min: Double,
    val max: Double,
)

/** The figures the status row can show, in Excel's order. */
internal enum class StatKind { AVERAGE, COUNT, NUMERIC, MIN, MAX, SUM }

/** Whether the bottom row says anything: Excel shows the figures once two cells hold something. */
internal fun SelectionStats.worthShowing(): Boolean = count >= 2

/**
 * The figures shown in the slim bottom row: the sum (or, without numbers, the count) on a phone;
 * with [wide] room, average, count and sum as Excel's status bar has them.
 */
internal fun SelectionStats.shortKinds(wide: Boolean): List<StatKind> = when {
    numeric == 0L -> listOf(StatKind.COUNT)
    wide -> listOf(StatKind.AVERAGE, StatKind.COUNT, StatKind.SUM)
    else -> listOf(StatKind.SUM)
}

/** Every figure, for the summary's menu: the numbers' ones only when there are numbers. */
internal fun SelectionStats.allKinds(): List<StatKind> =
    if (numeric == 0L) listOf(StatKind.COUNT, StatKind.NUMERIC) else StatKind.entries.toList()

/** The figure for [kind]. */
internal fun SelectionStats.figure(kind: StatKind): Double = when (kind) {
    StatKind.AVERAGE -> average ?: 0.0
    StatKind.COUNT -> count.toDouble()
    StatKind.NUMERIC -> numeric.toDouble()
    StatKind.MIN -> min
    StatKind.MAX -> max
    StatKind.SUM -> sum
}

/**
 * A figure for the status row: grouped, up to ten decimals, no trailing zeros, the Turkish way
 * ("1.250,5") when formulas are typed the Turkish way; very large or tiny numbers in E notation.
 */
internal fun statNumber(value: Double, turkish: Boolean): String {
    if (value.isNaN() || value.isInfinite()) return value.toString()
    val symbols = DecimalFormatSymbols.getInstance(if (turkish) Locale.forLanguageTag("tr-TR") else Locale.US)
    val a = abs(value)
    val pattern = if (a >= 1e15 || (a != 0.0 && a < 1e-9)) "0.#####E0" else "#,##0.##########"
    val format = DecimalFormat(pattern, symbols).apply { roundingMode = RoundingMode.HALF_UP }
    val out = format.format(value)
    // -0 after rounding a tiny negative number reads as 0.
    return if (out == "-0") "0" else out
}
