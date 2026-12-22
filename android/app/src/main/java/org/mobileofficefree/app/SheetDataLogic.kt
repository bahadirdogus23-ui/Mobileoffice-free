package org.mobileofficefree.app

import java.util.Locale

/*
 * The plain logic behind the spreadsheet's data tools (SheetDataSheets.kt): what each dialog's
 * choices become as GridCraft command parameters, and how what the engine reports is read.
 * No Android here, so it is tested on the JVM (SheetDataLogicTest).
 */

/** One level of the sort dialog: a column of the sheet (0-based) and its order. */
internal data class SortLevel(val col: Int, val descending: Boolean = false)

/** The cells a sort works on: [first row, first column, last row, last column], 0-based. */
internal data class SheetBlock(val top: Int, val left: Int, val bottom: Int, val right: Int) {
    val a1: String get() = if (top == bottom && left == right) cellName(top, left) else cellName(top, left) + ":" + cellName(bottom, right)
    val rows: Int get() = bottom - top + 1
    val columns: IntRange get() = left..right

    fun intersects(other: SheetBlock): Boolean = top <= other.bottom && bottom >= other.top && left <= other.right && right >= other.left

    companion object {
        /** From the engine's [first row, first column, last row, last column]. */
        fun of(bounds: List<Int>): SheetBlock? = if (bounds.size == 4) SheetBlock(bounds[0], bounds[1], bounds[2], bounds[3]) else null

        /** "B2:D9", "C3" or "Sayfa1!A1:B2" (the sheet name is dropped); null for anything else. */
        fun parse(a1: String): SheetBlock? {
            val t = parseCellTarget(a1) ?: return null
            return SheetBlock(t.row, t.col, t.endRow, t.endCol)
        }
    }
}

/**
 * What a sort works on, as Excel picks it: the selected block when more than one cell is
 * selected, else the table around the selected cell ([region], the engine's current region).
 */
internal fun sortBlock(selection: SheetBlock, region: SheetBlock): SheetBlock =
    if (selection.top != selection.bottom || selection.left != selection.right) selection else region

/** Whether a number is typed or shown here (Turkish or English separators, a percent sign). */
internal fun looksNumeric(text: String): Boolean {
    val t = text.trim().removeSuffix("%").removePrefix("%").replace(" ", "")
    return t.isNotEmpty() && Regex("""[-+]?[0-9.,]*[0-9][0-9.,]*(E[-+]?[0-9]+)?""", RegexOption.IGNORE_CASE).matches(t)
}

/**
 * Excel's guess that a block's first row holds headings: every cell in it has text that is not a
 * number, and the row under it holds at least one number or blank.
 */
internal fun looksLikeHeader(first: List<String?>, second: List<String?>): Boolean {
    if (first.isEmpty() || first.any { it.isNullOrBlank() || looksNumeric(it) }) return false
    if (second.isEmpty()) return false
    return second.any { it.isNullOrBlank() || looksNumeric(it) }
}

/** The columns a sort can use, keys first-to-last, without repeating a column; at most 32 (the engine's 64 levels, two per Turkish key). */
internal fun usableLevels(levels: List<SortLevel>, block: SheetBlock): List<SortLevel> =
    levels.filter { it.col in block.columns }.distinctBy { it.col }.take(32)

/** The choices a column filter offers besides ticking values. */
internal enum class FilterOp(val op: String?) {
    EQUALS("="),
    NOT_EQUALS("<>"),
    CONTAINS("contains"),
    NOT_CONTAINS("notContains"),
    BEGINS("beginsWith"),
    ENDS("endsWith"),
    GREATER(">"),
    GREATER_EQ(">="),
    LESS("<"),
    LESS_EQ("<="),
    BETWEEN(null),
    TOP(null),
    BOTTOM(null),
    ABOVE_AVERAGE(null),
    BELOW_AVERAGE(null),
    ;

    val needsValue: Boolean get() = op != null || this == BETWEEN
    val needsSecond: Boolean get() = this == BETWEEN
    val needsCount: Boolean get() = this == TOP || this == BOTTOM
}

/**
 * GridCraft's `data.filterBy` parameters (without `column`) for a condition, as JSON; null while
 * a value it needs is missing. Values go as typed: the bridge reads Turkish numbers and dates.
 */
internal fun filterRuleJson(op: FilterOp, value: String, value2: String = "", count: Int = 10, percent: Boolean = false): String? {
    val v = value.trim()
    val v2 = value2.trim()
    if (op.needsValue && v.isEmpty()) return null
    if (op.needsSecond && v2.isEmpty()) return null
    return when (op) {
        FilterOp.BETWEEN -> jsonText(mapOf("custom" to mapOf("op" to ">=", "value" to v, "op2" to "<=", "value2" to v2, "and" to true)))
        FilterOp.TOP, FilterOp.BOTTOM -> if (count < 1) null else jsonText(mapOf("top" to mapOf("count" to count, "bottom" to (op == FilterOp.BOTTOM), "percent" to percent)))
        FilterOp.ABOVE_AVERAGE -> jsonText(mapOf("aboveAverage" to true))
        FilterOp.BELOW_AVERAGE -> jsonText(mapOf("aboveAverage" to false))
        else -> jsonText(mapOf("custom" to mapOf("op" to op.op, "value" to v)))
    }
}

/** Paste Special's choices (GridCraft's `edit.pasteSpecial` `what`). */
internal enum class PasteWhat(val what: String) {
    ALL("all"),
    VALUES("values"),
    FORMULAS("formulas"),
    FORMATS("formats"),
    VALUES_AND_NUMBER_FORMATS("valuesAndNumberFormats"),
    ALL_EXCEPT_BORDERS("allExceptBorders"),
    COLUMN_WIDTHS("columnWidths"),
}

internal fun pasteSpecialJson(what: PasteWhat, transpose: Boolean, skipBlanks: Boolean = false): String =
    jsonText(mapOf("what" to what.what, "transpose" to transpose, "skipBlanks" to skipBlanks))

/** The Series dialog's choices (GridCraft's `edit.fillSeries`). */
internal data class SeriesForm(
    /** "columns" (down) or "rows" (across). */
    val direction: String = "columns",
    /** "linear", "growth" or "date" (the engine's series kinds). */
    val type: String = "linear",
    val step: String = "1",
    val stop: String = "",
    /** "day", "weekday", "month" or "year", for dates. */
    val unit: String = "day",
)

/** Most cells a series grown from one cell to its stop value may take. */
internal const val SERIES_MAX_CELLS = 10_000

/**
 * The cells a series fills: the selection; from one selected cell with a stop value, the cells
 * after it down (or across) as far as the stop needs, as Excel's Series does (the engine stops
 * at the stop value). Null when one cell is selected and no stop is given.
 */
internal fun seriesBlock(selection: SheetBlock, form: SeriesForm): SheetBlock? {
    val single = selection.top == selection.bottom && selection.left == selection.right
    if (!single) return selection
    if (form.stop.isBlank()) return null
    return if (form.direction == "rows") {
        selection.copy(right = minOf(selection.left + SERIES_MAX_CELLS - 1, 16_383))
    } else {
        selection.copy(bottom = minOf(selection.top + SERIES_MAX_CELLS - 1, 1_048_575))
    }
}

/**
 * `edit.fillSeries` parameters for [range], with [step] and [stop] already read as numbers
 * (null when the stop is left empty); null when the step is no number.
 */
internal fun fillSeriesJson(range: String, form: SeriesForm, step: Double?, stop: Double?): String? {
    if (step == null || step.isNaN() || step.isInfinite()) return null
    val p = linkedMapOf<String, Any?>("range" to range, "direction" to form.direction, "type" to form.type, "step" to step)
    if (stop != null && !stop.isNaN() && !stop.isInfinite()) p["stop"] = stop
    if (form.type == "date") p["dateUnit"] = form.unit
    return jsonText(p)
}

/** A data validation rule as its dialog edits it; names are GridCraft's `data.validation` ones. */
internal data class ValidationForm(
    /** "any", "whole", "decimal", "list", "date", "time", "textLength" or "custom". */
    val kind: String = "whole",
    val operator: String = "between",
    val formula1: String = "",
    val formula2: String = "",
    val ignoreBlank: Boolean = true,
    val inputTitle: String = "",
    val inputMessage: String = "",
    /** "stop", "warning" or "information". */
    val errorStyle: String = "stop",
    val errorTitle: String = "",
    val errorMessage: String = "",
) {
    /** Whether the rule compares with limits (a number, date, time or text length). */
    val compares: Boolean get() = kind in COMPARING
    val needsSecond: Boolean get() = compares && operator in setOf("between", "notBetween")

    /** Whether everything the rule needs is filled in. */
    val complete: Boolean get() = when {
        kind == "any" -> true
        kind == "list" -> listSource(formula1).isNotEmpty()
        kind == "custom" -> formula1.isNotBlank()
        else -> formula1.isNotBlank() && (!needsSecond || formula2.isNotBlank())
    }

    companion object {
        val KINDS = listOf("whole", "decimal", "list", "date", "time", "textLength", "custom", "any")
        val OPERATORS = listOf("between", "notBetween", "equal", "notEqual", "greater", "less", "greaterOrEqual", "lessOrEqual")
        private val COMPARING = setOf("whole", "decimal", "date", "time", "textLength")
    }
}

/**
 * A list rule's source as typed: a reference or name ("=A1:A5") as it is, else the choices
 * separated by `;` (Turkish Excel) or, without one, by `,`, joined with commas as files store them.
 */
internal fun listSource(text: String): String {
    val t = text.trim()
    if (t.startsWith("=")) return if (t.length > 1) t else ""
    val parts = if (';' in t) t.split(';') else t.split(',')
    return parts.map { it.trim().replace("\"", "") }.filter { it.isNotEmpty() }.joinToString(",")
}

/**
 * `data.validation` parameters for [form] on [range]. [engineValue] turns a typed limit into the
 * engine's form (the bridge's `engineValue`: Turkish numbers, dates as serial numbers).
 */
internal fun validationJson(range: String, form: ValidationForm, engineValue: (String) -> String): String {
    val p = linkedMapOf<String, Any?>("range" to range, "type" to form.kind)
    when {
        form.kind == "list" -> {
            val source = listSource(form.formula1)
            p["formula1"] = if (source.startsWith("=")) engineValue(source) else source
            p["dropdown"] = true
        }
        form.kind == "custom" -> p["formula1"] = engineValue(if (form.formula1.trim().startsWith("=")) form.formula1 else "=" + form.formula1.trim())
        form.compares -> {
            p["operator"] = form.operator
            p["formula1"] = engineValue(form.formula1)
            if (form.needsSecond) p["formula2"] = engineValue(form.formula2)
        }
    }
    p["ignoreBlank"] = form.ignoreBlank
    p["inputTitle"] = form.inputTitle.trim()
    p["inputMessage"] = form.inputMessage.trim()
    p["errorStyle"] = form.errorStyle
    p["errorTitle"] = form.errorTitle.trim()
    p["errorMessage"] = form.errorMessage.trim()
    return jsonText(p)
}

/** A conditional formatting rule as the rules list shows it: its place, kind and where it applies. */
internal data class CfRuleInfo(
    val index: Int,
    /** The engine's rule kind ("CellIs", "ColorScale"…). */
    val kind: String,
    val ranges: List<String>,
    /** For a comparison, the engine's operator ("Greater", "Between"…). */
    val operator: String? = null,
    /** The values or text it looks for, as stored. */
    val values: List<String> = emptyList(),
) {
    fun touches(block: SheetBlock): Boolean = ranges.any { r -> SheetBlock.parse(r)?.intersects(block) == true }
}

/** The kinds the rule form makes, with what `home.conditionalFormat` calls them. */
internal enum class CfKind(val type: String, val operator: String? = null) {
    GREATER("cellIs", "greater"),
    LESS("cellIs", "less"),
    BETWEEN("cellIs", "between"),
    EQUAL("cellIs", "equal"),
    CONTAINS("containsText"),
    DUPLICATE("duplicate"),
    UNIQUE("unique"),
    TOP("top10"),
    BOTTOM("top10"),
    ABOVE_AVERAGE("aboveAverage"),
    BELOW_AVERAGE("aboveAverage"),
    BLANKS("blanks"),
    ERRORS("errors"),
    COLOR_SCALE("colorScale"),
    DATA_BAR("dataBar"),
    ;

    val needsValue: Boolean get() = operator != null || this == CONTAINS
    val needsSecond: Boolean get() = this == BETWEEN
    val needsCount: Boolean get() = this == TOP || this == BOTTOM
    val styled: Boolean get() = this != COLOR_SCALE && this != DATA_BAR

    companion object {
        /** The form's kind for a rule read from the sheet, to edit it; null when the form has none. */
        fun of(rule: CfRuleInfo): CfKind? = when (rule.kind) {
            "CellIs" -> when (rule.operator) {
                "Greater", "GreaterOrEqual" -> GREATER
                "Less", "LessOrEqual" -> LESS
                "Between" -> BETWEEN
                "Equal" -> EQUAL
                else -> null
            }
            "ContainsText" -> CONTAINS
            "Duplicate" -> DUPLICATE
            "Unique" -> UNIQUE
            "Top10" -> if (rule.values.firstOrNull() == "bottom") BOTTOM else TOP
            "AboveAverage" -> if (rule.values.firstOrNull() == "below") BELOW_AVERAGE else ABOVE_AVERAGE
            "Blanks" -> BLANKS
            "Errors" -> ERRORS
            "ColorScale" -> COLOR_SCALE
            "DataBar" -> DATA_BAR
            else -> null
        }
    }
}

/** The looks a highlighting rule can give (GridCraft's presets). */
internal val CF_PRESETS = listOf("lightRedFillDarkRedText", "yellowFillDarkYellowText", "greenFillDarkGreenText", "lightRedFill", "redText", "redBorder")

/**
 * `home.conditionalFormat`'s `rule` for the form's choices as JSON; null while a value it needs is
 * missing. [value] and [value2] are in the engine's form already (see `engineValue`).
 */
internal fun cfRuleJson(kind: CfKind, value: String, value2: String = "", count: Int = 10, preset: String = CF_PRESETS[0]): String? {
    if (kind.needsValue && value.isBlank()) return null
    if (kind.needsSecond && value2.isBlank()) return null
    if (kind.needsCount && count < 1) return null
    val r = linkedMapOf<String, Any?>("type" to kind.type)
    kind.operator?.let { r["operator"] = it }
    when (kind) {
        CfKind.CONTAINS -> r["text"] = value.trim()
        CfKind.TOP, CfKind.BOTTOM -> {
            r["rank"] = count
            r["bottom"] = kind == CfKind.BOTTOM
        }
        CfKind.ABOVE_AVERAGE, CfKind.BELOW_AVERAGE -> r["below"] = kind == CfKind.BELOW_AVERAGE
        CfKind.COLOR_SCALE -> r["colors"] = listOf("#F8696B", "#FFEB84", "#63BE7B")
        CfKind.DATA_BAR -> r["color"] = "#638EC6"
        else -> if (kind.operator != null) {
            r["value"] = value.trim()
            if (kind.needsSecond) r["value2"] = value2.trim()
        }
    }
    if (kind.styled) r["preset"] = preset
    return jsonText(r)
}

/**
 * After a rule at [index] was deleted and its new version added (the engine puts new rules
 * first): the `home.manageRules` `moveDown` indexes that bring it back to its place.
 */
internal fun cfMoveBack(index: Int): List<Int> = (0 until index.coerceAtLeast(0)).toList()

/** A defined name as the names list shows it. */
internal data class DefinedName(val name: String, val refersTo: String, val scope: String, val value: String)

/**
 * Whether [name] can be a defined name, as Excel allows: starts with a letter, `_` or `\`, then
 * letters, digits, `.` and `_`; no spaces; not a cell address ("A1", "XFD100") or R1C1 form; at
 * most 255 characters. Turkish letters are letters.
 */
internal fun validDefinedName(name: String): Boolean {
    if (name.isEmpty() || name.length > 255) return false
    val first = name[0]
    if (!(first.isLetter() || first == '_' || first == '\\')) return false
    if (name.drop(1).any { !(it.isLetterOrDigit() || it == '.' || it == '_' || it == '\\') }) return false
    val upper = name.uppercase(Locale.ROOT)
    if (upper == "R" || upper == "C") return false
    if (Regex("""[A-Z]{1,3}[0-9]+""").matches(upper)) {
        val letters = upper.takeWhile { it.isLetter() }
        val col = letters.fold(0) { n, ch -> n * 26 + (ch - 'A' + 1) }
        val row = upper.drop(letters.length).toLongOrNull() ?: 0
        if (col <= 16_384 && row in 1..1_048_576) return false
    }
    if (Regex("""R[0-9]*C[0-9]*""").matches(upper)) return false
    return true
}

/** Where a name points when it is one cell or block ("=Sayfa1!$A$1:$B$5"); null for a constant or formula. */
internal fun nameTarget(refersTo: String): CellTarget? {
    val t = refersTo.trim().removePrefix("=")
    if (t.isEmpty() || ',' in t || '(' in t) return null
    return parseCellTarget(t)
}

/** The errors a cell can show, each with its own explanation. */
internal enum class FormulaError { DIV0, NA, NAME, REF, VALUE, NUM, NULL, SPILL, CALC, CIRC, OTHER }

/** The kind of the error the engine names ("#DIV/0!"), null for no error. */
internal fun formulaError(code: String?): FormulaError? = when (code?.trim()?.uppercase(Locale.ROOT)) {
    null, "" -> null
    "#DIV/0!" -> FormulaError.DIV0
    "#N/A" -> FormulaError.NA
    "#NAME?" -> FormulaError.NAME
    "#REF!" -> FormulaError.REF
    "#VALUE!" -> FormulaError.VALUE
    "#NUM!" -> FormulaError.NUM
    "#NULL!" -> FormulaError.NULL
    "#SPILL!" -> FormulaError.SPILL
    "#CALC!" -> FormulaError.CALC
    "#CIRC!" -> FormulaError.CIRC
    else -> if (code.trim().startsWith("#")) FormulaError.OTHER else null
}

/** How Turkish Excel names an error the engine names ("#N/A" → "#YOK"), as the grid shows it. */
internal fun turkishErrorName(code: String): String = when (code.trim().uppercase(Locale.ROOT)) {
    "#DIV/0!" -> "#SAYI/0!"
    "#N/A" -> "#YOK"
    "#NAME?" -> "#AD?"
    "#REF!" -> "#BAŞV!"
    "#VALUE!" -> "#DEĞER!"
    "#NUM!" -> "#SAYI!"
    "#NULL!" -> "#BOŞ!"
    "#SPILL!" -> "#TAŞMA!"
    else -> code
}

/** [value] as JSON text: maps (keys in order), lists, strings, numbers, booleans and null. */
internal fun jsonText(value: Any?): String = StringBuilder().also { appendJson(it, value) }.toString()

private fun appendJson(out: StringBuilder, value: Any?) {
    when (value) {
        null -> out.append("null")
        is String -> appendJsonString(out, value)
        is Boolean -> out.append(value)
        is Int, is Long, is Short, is Byte -> out.append(value)
        is Double -> out.append(if (value.isNaN() || value.isInfinite()) "null" else if (value == Math.rint(value) && kotlin.math.abs(value) < 1e15) value.toLong().toString() else value.toString())
        is Float -> appendJson(out, value.toDouble())
        is Map<*, *> -> {
            out.append('{')
            var first = true
            for ((k, v) in value) {
                if (!first) out.append(',')
                first = false
                appendJsonString(out, k.toString())
                out.append(':')
                appendJson(out, v)
            }
            out.append('}')
        }
        is Iterable<*> -> {
            out.append('[')
            var first = true
            for (v in value) {
                if (!first) out.append(',')
                first = false
                appendJson(out, v)
            }
            out.append(']')
        }
        else -> appendJsonString(out, value.toString())
    }
}

private fun appendJsonString(out: StringBuilder, s: String) {
    out.append('"')
    for (c in s) {
        when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c < ' ') out.append(String.format(Locale.ROOT, "\\u%04x", c.code)) else out.append(c)
        }
    }
    out.append('"')
}
