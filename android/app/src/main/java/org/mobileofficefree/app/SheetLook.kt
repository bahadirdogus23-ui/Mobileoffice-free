package org.mobileofficefree.app

import java.util.Locale

/**
 * How a cell's font is drawn on the phone: Office's common faces by the metric-compatible fonts
 * the app ships (Carlito for Calibri, Caladea for Cambria, Liberation Sans for Arial, Liberation
 * Serif for Times New Roman), anything else by the phone's own serif, sans-serif or fixed-width
 * font.
 */
enum class SheetFontKind { CALIBRI, CAMBRIA, ARIAL, TIMES, SANS, SERIF, MONO }

private val MONO_FACES = listOf("courier", "consolas", "mono", "lucida console", "menlo", "monaco", "fixedsys", "terminal")
private val SERIF_FACES = listOf(
    "serif", "georgia", "garamond", "book antiqua", "palatino", "century", "bookman", "baskerville", "didot",
    "bodoni", "constantia", "cambria", "times", "tinos", "caladea", "rockwell", "minion", "charter", "noto serif",
)

/** The font that draws face [name] (as a file names it); [familyClass] is the file's hint (1 serif, 3 fixed width). */
fun sheetFontKind(name: String, familyClass: Int = 0): SheetFontKind {
    val n = name.trim().lowercase(Locale.ROOT)
    return when {
        n.startsWith("calibri") || n.startsWith("carlito") -> SheetFontKind.CALIBRI
        n == "cambria" || n.startsWith("cambria ") || n.startsWith("caladea") -> SheetFontKind.CAMBRIA
        n == "arial" || (n.startsWith("arial ") && "narrow" !in n && "black" !in n) || n.startsWith("helvetica") ||
            n.startsWith("liberation sans") || n.startsWith("arimo") -> SheetFontKind.ARIAL
        n.startsWith("times") || n.startsWith("liberation serif") || n.startsWith("tinos") -> SheetFontKind.TIMES
        MONO_FACES.any { it in n } && "monotype" !in n -> SheetFontKind.MONO
        "sans" in n -> SheetFontKind.SANS
        SERIF_FACES.any { it in n } -> SheetFontKind.SERIF
        familyClass == 1 -> SheetFontKind.SERIF
        familyClass == 3 -> SheetFontKind.MONO
        else -> SheetFontKind.SANS
    }
}

/**
 * A font size in points as the grid draws it at [zoom]: the grid shows Excel's default 11 pt as
 * 14 sp, so every size keeps that proportion. Sizes the file does not give count as 11 pt.
 */
fun sheetFontSp(points: Float, zoom: Float): Float {
    val pt = if (points.isFinite() && points > 0f) points.coerceAtMost(409f) else 11f
    return pt * 14f / 11f * zoom
}

/** How far one indent level moves text from its edge, in points (about Excel's 10 pixels). */
const val INDENT_POINTS = 7.5f

/** A border line style code from the engine (see `CellLook.borderStyles`): 6 is double. */
const val BORDER_DOUBLE = 6

/** How wide border style [code] is drawn, in points (the double line's two strokes and gap together). */
fun borderWidthPoints(code: Int): Float = when (code) {
    0 -> 0f
    7 -> 0.5f
    2, 8, 10, 12, 13 -> 1.5f
    3, BORDER_DOUBLE -> 2.25f
    else -> 0.75f
}

/** The dash pattern (on, off, … in points) of border style [code]; null for a solid line. */
fun borderDashPoints(code: Int): FloatArray? = when (code) {
    4 -> floatArrayOf(2.25f, 0.75f)
    5, 7 -> floatArrayOf(0.75f, 0.75f)
    8 -> floatArrayOf(6.75f, 2.25f)
    9, 10, 13 -> floatArrayOf(6.75f, 2.25f, 2.25f, 2.25f)
    11, 12 -> floatArrayOf(6.75f, 2.25f, 2.25f, 2.25f, 2.25f, 2.25f)
    else -> null
}

/**
 * Whether a link's [target] is a web or e-mail address the phone may open (only `http`, `https`
 * and `mailto`, as the engine allows); the bridge's kind says so too, this checks again before
 * anything leaves the app.
 */
fun linkOpensOutside(target: String): Boolean {
    val t = target.trim()
    if (t.any { it.isISOControl() }) return false
    val colon = t.indexOf(':')
    if (colon <= 0) return false
    val scheme = t.substring(0, colon).lowercase(Locale.ROOT)
    val rest = t.substring(colon + 1).trim()
    return when (scheme) {
        "http", "https" -> rest.startsWith("//") && rest.length > 2
        "mailto" -> rest.isNotEmpty()
        else -> false
    }
}

/** Where the sheet at [index] of [count] goes when moved one place left or right; null at the end. */
fun sheetMoveTarget(index: Int, count: Int, left: Boolean): Int? {
    val to = if (left) index - 1 else index + 1
    return to.takeIf { index in 0 until count && it in 0 until count }
}

/** The longest name Excel takes for a sheet. */
const val SHEET_NAME_LENGTH = 31

/** Why the sheet at [index] of [names] cannot be called [name] (a string of the app), or null: the letters Excel keeps out, and another sheet's name (in any case). */
fun sheetNameProblem(name: String, names: List<String>, index: Int): Int? = when {
    name.any { it in "\\/?*[]:" } || name.startsWith('\'') || name.endsWith('\'') -> R.string.sheet_name_letters
    names.withIndex().any { (i, n) -> i != index && n.equals(name, ignoreCase = true) } -> R.string.sheet_name_taken
    else -> null
}

/** The name of a sheet added to a workbook that has the sheets [names]: the first of [named] ("Sayfa1", "Sayfa2"…) not taken. As in Excel, letter case makes no other name. */
fun nextSheetName(names: List<String>, named: (Int) -> String): String =
    generateSequence(1) { it + 1 }.map(named).first { name -> names.none { it.equals(name, ignoreCase = true) } }

/** Whether the sheet at [index] may be hidden: at least one other visible sheet stays. */
fun canHideSheet(index: Int, hidden: List<Boolean>): Boolean =
    index in hidden.indices && !hidden[index] && hidden.count { !it } > 1

/** A font size as the picker shows it: "11", "10,5" the Turkish way, "10.5" otherwise. */
fun fontSizeLabel(points: Float, turkish: Boolean): String {
    val halves = Math.round(points * 2f)
    val whole = halves / 2
    return if (halves % 2 == 0) whole.toString() else whole.toString() + (if (turkish) ",5" else ".5")
}
