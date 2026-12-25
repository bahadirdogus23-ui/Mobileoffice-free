package org.mobileofficefree.app

import java.util.Locale
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadMeasured
import org.mobileofficefree.engine.CadPoint
import org.mobileofficefree.engine.CadSnapModes
import org.mobileofficefree.engine.XlsxMeasureRow
import org.mobileofficefree.engine.XlsxPoint
import org.mobileofficefree.engine.cadAreaIn
import org.mobileofficefree.engine.cadLengthIn
import org.mobileofficefree.engine.cadMeasure

/*
 * CAD measuring, the part without a screen (docs/CAD-OLCUM.md): what a measurement is, its
 * units, the per-file list kept in the app's own storage (never in the drawing), undo/redo and
 * the CSV and Excel exports. No Android types here, so it is checked on the JVM like the bindings.
 */

/** A measured point in drawing units, what it snapped to ("" if free) and its elevation if known. */
data class MeasurePoint(val x: Double, val y: Double, val z: Double? = null, val snap: String = "") {
    fun cad() = CadPoint(x, y, z)
}

/** The longest name a measurement keeps. */
internal const val MEASURE_NAME_LENGTH = 80

/** One measurement on the drawing. [space] is the model/layout tab it was taken on. */
data class Measurement(
    val id: Long,
    val kind: CadMeasureKind,
    val points: List<MeasurePoint>,
    val name: String,
    val space: Int = 0,
    val hidden: Boolean = false,
    /** A tapped object's exact area and perimeter (arcs included); cleared once a corner is moved. */
    val fixedArea: Double? = null,
    val fixedPerimeter: Double? = null,
    /** [points] only draw a tapped object's outline (curved sides): they cannot be moved. */
    val outlineOnly: Boolean = false,
    /** The person finished it (a chain or an area takes points until then). */
    val done: Boolean = false,
) {
    /** The results, from the engine bridge's measuring geometry (no document; any thread). */
    fun measured(): CadMeasured {
        val m = measuringMath(null) { cadMeasure(kind, points.map { it.cad() }) } ?: unmeasured(kind)
        return if (fixedArea != null) m.copy(area = fixedArea, perimeter = fixedPerimeter ?: m.perimeter, ready = true) else m
    }

    /** Whether no more points can be added. */
    val complete: Boolean
        get() = done || maxPoints(kind)?.let { points.size >= it } == true

    val editable: Boolean get() = !outlineOnly
}

/**
 * Runs a call into the bridge's stateless measuring arithmetic (no document and no
 * engine thread, cheap enough to run while drawing, so AGENTS.md lets it run on the UI thread).
 * A panic there must not take the screen down: it gives [fallback] instead.
 */
internal inline fun <T> measuringMath(fallback: T, block: () -> T): T = runCatching(block).getOrDefault(fallback)

/** No result for [kind] (what a measurement shows when the measuring geometry failed). */
private fun unmeasured(kind: CadMeasureKind) = CadMeasured(
    ready = false,
    length = 0.0,
    area = 0.0,
    perimeter = 0.0,
    angleDegrees = 0.0,
    radius = 0.0,
    dx = 0.0,
    dy = 0.0,
    dz = null,
    slopePercent = 0.0,
    slopeDegrees = 0.0,
    minPoints = minPoints(kind).toUInt(),
    maxPoints = (maxPoints(kind) ?: 0).toUInt(),
)

/** Points after which a measurement of [kind] is complete; null when the person decides. */
fun maxPoints(kind: CadMeasureKind): Int? = when (kind) {
    CadMeasureKind.COORDINATE -> 1
    CadMeasureKind.DISTANCE, CadMeasureKind.RADIUS, CadMeasureKind.SLOPE, CadMeasureKind.DELTA -> 2
    CadMeasureKind.ANGLE -> 3
    CadMeasureKind.CHAIN, CadMeasureKind.AREA -> null
}

/** Points needed for a result. */
fun minPoints(kind: CadMeasureKind): Int = when (kind) {
    CadMeasureKind.COORDINATE -> 1
    CadMeasureKind.AREA, CadMeasureKind.ANGLE -> 3
    else -> 2
}

/**
 * How results are shown. [drawingMeters] overrides what the drawing's INSUNITS says (null: the
 * file's, metres when it says nothing); [scale] multiplies every length (a drawing at 1:100 in
 * paper units: 100).
 */
data class MeasureUnits(
    val drawingMeters: Double? = null,
    val length: CadLengthUnit = CadLengthUnit.METER,
    val area: CadAreaUnit = CadAreaUnit.SQUARE_METER,
    val decimals: Int = 2,
    val scale: Double = 1.0,
)

/** The snaps the person turned on ("Yakalama"); all on at first. */
val AllSnaps = CadSnapModes(endpoint = true, midpoint = true, center = true, intersection = true, nearest = true, vertex = true)

/** One measured value ready to show: number text and unit text (e.g. "12,35" and "m"). */
data class Shown(val number: String, val unit: String) {
    override fun toString() = if (unit.isEmpty()) number else "$number $unit"
}

/** Number formatting and unit conversion for one drawing. [locale] decides the decimal comma. */
class MeasureFormat(val units: MeasureUnits, val fileMeters: Double?, val locale: Locale) {
    /** Metres per drawing unit actually used. */
    val meters: Double = units.drawingMeters ?: fileMeters ?: 1.0

    fun number(v: Double, decimals: Int = units.decimals): String =
        if (v.isNaN()) "—" else if (v.isInfinite()) "∞" else String.format(locale, "%,.${decimals.coerceIn(0, 8)}f", v)

    fun length(v: Double) = Shown(number(measuringMath(Double.NaN) { cadLengthIn(v, meters, units.scale, units.length) }), lengthSymbol(units.length))
    fun area(v: Double) = Shown(number(measuringMath(Double.NaN) { cadAreaIn(v, meters, units.scale, units.area) }), areaSymbol(units.area))
    fun degrees(v: Double) = Shown(number(v), "°")
    /** A coordinate as the drawing gives it (not converted: it is a position, not a length). */
    fun coordinate(v: Double) = number(v, maxOf(units.decimals, 3))

    companion object {
        fun lengthSymbol(u: CadLengthUnit) = when (u) {
            CadLengthUnit.MILLIMETER -> "mm"
            CadLengthUnit.CENTIMETER -> "cm"
            CadLengthUnit.METER -> "m"
            CadLengthUnit.KILOMETER -> "km"
        }
        /** Area unit symbols; "dönüm" and "ha" are spelled out as surveyors write them. */
        fun areaSymbol(u: CadAreaUnit) = when (u) {
            CadAreaUnit.SQUARE_METER -> "m²"
            CadAreaUnit.DONUM -> "dönüm"
            CadAreaUnit.HECTARE -> "ha"
        }
    }
}

/**
 * The measurements of one drawing with undo and redo: every change replaces the list, and the
 * list before it goes on the undo stack (at most [MAX_UNDO]).
 */
class MeasureHistory(initial: List<Measurement> = emptyList()) {
    var items: List<Measurement> = initial
        private set
    private val undo = ArrayDeque<List<Measurement>>()
    private val redo = ArrayDeque<List<Measurement>>()

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun change(next: List<Measurement>) {
        if (next == items) return
        undo.addLast(items)
        while (undo.size > MAX_UNDO) undo.removeFirst()
        redo.clear()
        items = next
    }

    /** Replaces the list without an undo step (a point following the finger between its first and last move). */
    fun replaceQuietly(next: List<Measurement>) {
        items = next
    }

    /** Marks the current list as the state before a gesture whose steps use [replaceQuietly]. */
    fun checkpoint() {
        undo.addLast(items)
        while (undo.size > MAX_UNDO) undo.removeFirst()
        redo.clear()
    }

    /** Drops a [checkpoint] that led to no change. */
    fun dropCheckpoint() {
        if (undo.lastOrNull() == items) undo.removeLast()
    }

    fun undo(): Boolean {
        val prev = undo.removeLastOrNull() ?: return false
        redo.addLast(items)
        items = prev
        return true
    }

    fun redo(): Boolean {
        val next = redo.removeLastOrNull() ?: return false
        undo.addLast(items)
        items = next
        return true
    }

    companion object {
        const val MAX_UNDO = 100
    }
}

/**
 * The per-file measurements file: a small line-based text kept in the app's storage, so it never
 * touches the drawing. Numbers are written with [Double.toString] (always a dot) and read back the
 * same way, whatever the phone's language.
 */
object MeasureFile {
    private const val HEADER = "bado-cad-olcum 1"

    data class Saved(val items: List<Measurement>, val units: MeasureUnits, val snaps: CadSnapModes)

    /** [header] names the kind of file (the PDF viewer keeps its own: [PdfMeasureFile]). */
    fun write(s: Saved, header: String = HEADER): String = buildString {
        append(header).append('\n')
        val u = s.units
        append("units\t").append(u.drawingMeters?.toString() ?: "-").append('\t').append(u.length.name).append('\t').append(u.area.name)
            .append('\t').append(u.decimals).append('\t').append(u.scale).append('\n')
        val sn = s.snaps
        append("snaps\t").append(listOf(sn.endpoint, sn.midpoint, sn.center, sn.intersection, sn.nearest, sn.vertex).joinToString("") { if (it) "1" else "0" }).append('\n')
        for (m in s.items) {
            append("m\t").append(m.id).append('\t').append(m.kind.name).append('\t').append(m.space).append('\t')
                .append(flags(m)).append('\t').append(m.fixedArea?.toString() ?: "-").append('\t').append(m.fixedPerimeter?.toString() ?: "-")
                .append('\t').append(escape(m.name)).append('\t')
                .append(m.points.joinToString(";") { p -> "${p.x},${p.y},${p.z?.toString() ?: "-"},${p.snap}" })
                .append('\n')
        }
    }

    private fun flags(m: Measurement) = buildString {
        if (m.hidden) append('h')
        if (m.outlineOnly) append('o')
        if (m.done) append('d')
        if (isEmpty()) append('-')
    }

    /** The measurements in [text]; what cannot be read is skipped (an older or damaged file loses only those lines). */
    fun read(text: String, header: String = HEADER): Saved? {
        val lines = text.split('\n')
        if (lines.firstOrNull()?.trim() != header) return null
        var units = MeasureUnits()
        var snaps = AllSnaps
        val items = ArrayList<Measurement>()
        for (line in lines.drop(1)) {
            val f = line.split('\t')
            runCatching {
                when (f[0]) {
                    "units" -> units = MeasureUnits(
                        drawingMeters = f[1].takeIf { it != "-" }?.toDouble(),
                        length = CadLengthUnit.valueOf(f[2]),
                        area = CadAreaUnit.valueOf(f[3]),
                        decimals = f[4].toInt().coerceIn(0, 8),
                        scale = f[5].toDouble().takeIf { it.isFinite() && it > 0 } ?: 1.0,
                    )
                    "snaps" -> {
                        val b = f[1].map { it == '1' }
                        snaps = CadSnapModes(b[0], b[1], b[2], b[3], b[4], b[5])
                    }
                    "m" -> {
                        val points = f[8].split(';').filter { it.isNotEmpty() }.map { p ->
                            val v = p.split(',', limit = 4)
                            MeasurePoint(v[0].toDouble(), v[1].toDouble(), v[2].takeIf { it != "-" }?.toDouble(), v.getOrElse(3) { "" })
                        }
                        items += Measurement(
                            id = f[1].toLong(),
                            kind = CadMeasureKind.valueOf(f[2]),
                            space = f[3].toInt(),
                            hidden = 'h' in f[4],
                            outlineOnly = 'o' in f[4],
                            done = 'd' in f[4],
                            fixedArea = f[5].takeIf { it != "-" }?.toDouble(),
                            fixedPerimeter = f[6].takeIf { it != "-" }?.toDouble(),
                            name = unescape(f[7]),
                            points = points,
                        )
                    }
                }
            }
        }
        return Saved(items, units, snaps)
    }

    fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "")

    fun unescape(s: String): String {
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                out.append(
                    when (s[i + 1]) {
                        't' -> '\t'
                        'n' -> '\n'
                        else -> s[i + 1]
                    },
                )
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }
}

/** The words a CSV export and the copied text use (Turkish or English, from resources). */
class MeasureWords(
    val kinds: Map<CadMeasureKind, String>,
    val header: List<String>,
    val length: String,
    val area: String,
    val perimeter: String,
    val angle: String,
    /** The angle the other way round (360° minus it). */
    val reflex: String,
    val radius: String,
    val diameter: String,
    val slope: String,
)

/** The results of [m] as label–value pairs, the main one first (what the card, the list and the export show). */
fun resultLines(m: Measurement, r: CadMeasured, f: MeasureFormat, w: MeasureWords): List<Pair<String, String>> {
    if (!r.ready) return emptyList()
    val last = m.points.lastOrNull()
    return when (m.kind) {
        CadMeasureKind.DISTANCE -> listOf(w.length to f.length(r.length).toString(), "ΔX" to f.length(r.dx).toString(), "ΔY" to f.length(r.dy).toString()) +
            listOfNotNull(r.dz?.let { "ΔZ" to f.length(it).toString() })
        CadMeasureKind.CHAIN -> listOf(w.length to f.length(r.length).toString())
        CadMeasureKind.AREA -> listOf(w.area to f.area(r.area).toString(), w.perimeter to f.length(r.perimeter).toString())
        CadMeasureKind.ANGLE -> listOf(w.angle to f.degrees(r.angleDegrees).toString(), w.reflex to f.degrees(360 - r.angleDegrees).toString())
        CadMeasureKind.RADIUS -> listOf(w.radius to f.length(r.radius).toString(), w.diameter to f.length(2 * r.radius).toString())
        CadMeasureKind.COORDINATE -> last?.let { p ->
            listOfNotNull(
                "X" to f.coordinate(p.x),
                "Y" to f.coordinate(p.y),
                p.z?.takeIf { it != 0.0 }?.let { "Z" to f.coordinate(it) },
            )
        }.orEmpty()
        CadMeasureKind.SLOPE -> listOf(
            w.slope to (if (r.slopePercent.isInfinite()) "∞" else "%" + f.number(r.slopePercent)),
            w.angle to f.degrees(r.slopeDegrees).toString(),
            w.length to f.length(r.length).toString(),
        )
        CadMeasureKind.DELTA -> listOf("ΔX" to f.length(r.dx).toString(), "ΔY" to f.length(r.dy).toString()) +
            listOfNotNull(r.dz?.let { "ΔZ" to f.length(it).toString() }) + listOf(w.length to f.length(r.length).toString())
    }
}

/**
 * The measurements as CSV for a spreadsheet: `;` between fields (what a Turkish or European
 * Excel expects with decimal commas), every field quoted, a byte-order mark so Excel reads the
 * Turkish letters, one row per measurement with its points in drawing coordinates.
 */
fun measurementsCsv(items: List<Measurement>, f: MeasureFormat, w: MeasureWords): String =
    measurementsCsv(items, w, { f }, ::resultLines)

/** The label–value result lines of a measurement in its format ([resultLines] for drawings, [pdfResultLines] for PDF pages). */
typealias ResultLinesOf = (Measurement, CadMeasured, MeasureFormat, MeasureWords) -> List<Pair<String, String>>

/** A point as the CSV's points column writes it: the drawing's coordinates. */
fun drawingPointText(f: MeasureFormat, p: MeasurePoint): String =
    listOfNotNull(f.coordinate(p.x), f.coordinate(p.y), p.z?.let { f.coordinate(it) }).joinToString(" ")

/**
 * The CSV of [measurementsCsv] with each measurement in its own format ([formatOf]: a PDF page's
 * scale), its results from [linesOf] and its points written by [pointText]; [extra] adds columns
 * after the standard ones (their names end [MeasureWords.header]).
 */
fun measurementsCsv(
    items: List<Measurement>,
    w: MeasureWords,
    formatOf: (Measurement) -> MeasureFormat,
    linesOf: ResultLinesOf,
    pointText: (MeasureFormat, MeasurePoint) -> String = ::drawingPointText,
    extra: (Measurement) -> List<String> = { emptyList() },
): String = buildString {
    append('\uFEFF')
    append(w.header.joinToString(";") { csvField(it) }).append("\r\n")
    for (m in items) {
        val f = formatOf(m)
        val lines = linesOf(m, m.measured(), f, w)
        val main = lines.getOrNull(0)
        val second = lines.getOrNull(1)
        val points = m.points.joinToString(" | ") { p -> pointText(f, p) }
        val row = listOf(
            m.name,
            w.kinds[m.kind] ?: m.kind.name,
            main?.second ?: "",
            second?.let { "${it.first} ${it.second}".trim() } ?: "",
            lines.drop(2).joinToString("; ") { "${it.first} ${it.second}".trim() },
            points,
        ) + extra(m)
        append(row.joinToString(";") { csvField(it) }).append("\r\n")
    }
}

/** The measurements as plain text to copy: "Name — Kind: main result (others)" per line. */
fun measurementsText(items: List<Measurement>, f: MeasureFormat, w: MeasureWords): String =
    measurementsText(items, w, { f }, ::resultLines)

/** [measurementsText] with each measurement in its own format and its results from [linesOf]. */
fun measurementsText(items: List<Measurement>, w: MeasureWords, formatOf: (Measurement) -> MeasureFormat, linesOf: ResultLinesOf): String =
    items.joinToString("\n") { m ->
        val lines = linesOf(m, m.measured(), formatOf(m), w)
        val rest = lines.drop(1).joinToString(", ") { "${it.first} ${it.second}".trim() }
        "${m.name} — ${w.kinds[m.kind] ?: m.kind.name}: " + lines.firstOrNull()?.let { "${it.first} ${it.second}".trim() }.orEmpty() +
            (if (rest.isNotEmpty()) " ($rest)" else "")
    }

private fun csvField(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

/** The world rectangle around [points] ([minX, minY, maxX, maxY]), or null when there are none. */
fun measureBounds(points: List<MeasurePoint>): DoubleArray? {
    if (points.isEmpty()) return null
    return doubleArrayOf(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
}

/** The default name of the [n]th measurement of [kind] ("Mesafe 3"). */
fun defaultMeasureName(kindLabel: String, n: Int) = "$kindLabel $n"

/** A point as the Excel export's "Noktalar" sheet holds it: the drawing's coordinates. */
fun drawingXlsxPoint(f: MeasureFormat, p: MeasurePoint): XlsxPoint = XlsxPoint(p.x, p.y, p.z)

/**
 * The measurements as rows for the Excel export (the bridge's `measurementsXlsx`): real numbers
 * in [formatOf]'s units, no text. The main value is a length, an area (in the chosen area unit),
 * an angle or a slope; areas also give square metres (dönüm and hectare follow from them) and
 * their perimeter. [page] fills the PDF page column, [scale] the scale column.
 */
fun measurementXlsxRows(
    items: List<Measurement>,
    w: MeasureWords,
    formatOf: (Measurement) -> MeasureFormat,
    pointText: (MeasureFormat, MeasurePoint) -> String = ::drawingPointText,
    point: (MeasureFormat, MeasurePoint) -> XlsxPoint = ::drawingXlsxPoint,
    page: (Measurement) -> Int? = { null },
    scale: (Measurement) -> String = { "" },
): List<XlsxMeasureRow> = items.mapIndexed { i, m ->
    val f = formatOf(m)
    val r = m.measured()
    val u = f.units
    fun len(v: Double) = cadLengthIn(v, f.meters, u.scale, u.length)
    fun area(v: Double, unit: CadAreaUnit) = cadAreaIn(v, f.meters, u.scale, unit)
    val lengthUnit = MeasureFormat.lengthSymbol(u.length)
    var value: Double? = null
    var unit = ""
    var isLength = false
    var areaM2: Double? = null
    var perimeter: Double? = null
    if (r.ready) {
        when (m.kind) {
            CadMeasureKind.DISTANCE, CadMeasureKind.CHAIN -> {
                value = len(r.length)
                unit = lengthUnit
                isLength = true
            }
            CadMeasureKind.AREA -> {
                value = area(r.area, u.area)
                unit = MeasureFormat.areaSymbol(u.area)
                areaM2 = area(r.area, CadAreaUnit.SQUARE_METER)
                perimeter = len(r.perimeter)
            }
            CadMeasureKind.ANGLE -> {
                value = r.angleDegrees
                unit = "°"
            }
            CadMeasureKind.RADIUS -> {
                value = len(r.radius)
                unit = lengthUnit
            }
            CadMeasureKind.SLOPE -> {
                value = r.slopePercent.takeIf { it.isFinite() }
                unit = "%"
            }
            CadMeasureKind.DELTA -> {
                value = len(r.length)
                unit = lengthUnit
            }
            CadMeasureKind.COORDINATE -> Unit
        }
    }
    XlsxMeasureRow(
        no = (i + 1).toUInt(),
        name = m.name,
        kind = w.kinds[m.kind] ?: m.kind.name,
        page = page(m)?.toUInt(),
        value = value?.takeIf { it.isFinite() },
        unit = unit,
        valueDecimals = u.decimals.coerceIn(0, 8).toUInt(),
        isLength = isLength,
        areaM2 = areaM2?.takeIf { it.isFinite() },
        perimeter = perimeter?.takeIf { it.isFinite() },
        scale = scale(m),
        pointsText = m.points.joinToString(" | ") { p -> pointText(f, p) },
        points = m.points.map { p -> point(f, p) },
    )
}
