package org.mobileofficefree.app

import java.util.Locale
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadMeasured

/*
 * Measuring on PDF pages with a set scale (docs/PDF-OLCUM.md), the part without a screen: a
 * page's scale, the per-file list kept in the app's own storage (never in the PDF), the result
 * lines (areas in m², dönüm and hectare at once) and the CSV columns. Measurements are the
 * drawing viewer's [Measurement]s (CadMeasure.kt) with [Measurement.space] holding the page
 * index and points in page points (1/72 inch, x right, y down from the page's top left).
 * No Android types here, so it is checked on the JVM.
 */

/** The measuring tools a PDF page offers, in the order the chips show them. */
val PdfMeasureKinds = listOf(CadMeasureKind.DISTANCE, CadMeasureKind.CHAIN, CadMeasureKind.AREA, CadMeasureKind.ANGLE)

/** The drawing ratios offered for a plan's scale (1:50 … 1:1000). */
val PdfScaleRatios = listOf(50.0, 100.0, 200.0, 500.0, 1000.0)

/** The length units a known length can be typed in. */
val PdfLengthUnits = listOf(CadLengthUnit.MILLIMETER, CadLengthUnit.CENTIMETER, CadLengthUnit.METER, CadLengthUnit.KILOMETER)

/**
 * A page's scale: metres on the ground per PDF point. [ratio] is set when it was chosen as a
 * drawing ratio (the 100 of 1:100); [refLength] and [refUnit] when it came from two points on a
 * known length.
 */
data class PdfScale(
    val metersPerPoint: Double,
    val ratio: Double? = null,
    val refLength: Double? = null,
    val refUnit: CadLengthUnit? = null,
)

/** The scales of one document: one for every page without its own ([default]), and per page. */
data class PdfScales(val default: PdfScale? = null, val pages: Map<Int, PdfScale> = emptyMap()) {
    /** The scale measurements on [page] use; null when none is set. */
    fun of(page: Int): PdfScale? = pages[page] ?: default

    /** Whether [page] has a scale of its own (not the document's). */
    fun ownOf(page: Int): Boolean = page in pages

    /** [scale] for [page] alone, or (page null) for every page: the document's, replacing the pages' own. */
    fun with(page: Int?, scale: PdfScale?): PdfScales = when {
        page == null -> PdfScales(scale, emptyMap())
        scale == null -> copy(pages = pages - page)
        else -> copy(pages = pages + (page to scale))
    }
}

/** A typed number: "12,5" or "12.5", positive and finite; null otherwise. */
fun parsePositive(text: String): Double? =
    text.trim().replace(" ", "").replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

/** A typed ratio: "1:250", "1/250" or "250"; null when it is not a positive number. */
fun parseRatio(text: String): Double? {
    val t = text.trim().replace(" ", "")
    val denominator = when {
        t.startsWith("1:") -> t.substring(2)
        t.startsWith("1/") -> t.substring(2)
        else -> t
    }
    return parsePositive(denominator)
}

/** A number without needless decimals for a scale label: 100 → "100", 87.5 → "87,5". */
private fun plain(v: Double, locale: Locale): String =
    if (v == kotlin.math.round(v) &&kotlin.math.abs(v) < 1e12) String.format(Locale.ROOT, "%.0f", v) else String.format(locale, "%.2f", v).trimEnd('0').trimEnd(',', '.')

/**
 * How a scale reads: "1:100" for a chosen ratio, "≈1:87 · 5 m" for one set from a known length
 * ([ratioOf] gives the ratio a scale amounts to on paper: the bridge's `pdfScaleRatio`).
 */
fun pdfScaleLabel(s: PdfScale, locale: Locale, ratioOf: (Double) -> Double): String {
    s.ratio?.let { return "1:" + plain(it, locale) }
    val r = ratioOf(s.metersPerPoint)
    val ref = s.refLength?.let { len -> " · " + plain(len, locale) + (s.refUnit?.let { " " + MeasureFormat.lengthSymbol(it) } ?: "") }.orEmpty()
    return "≈1:" + (if (r.isFinite()) plain(kotlin.math.round(r), locale) else "?") + ref
}

/**
 * The format measurements on a page are shown in: lengths in [units], the page's [scale] as the
 * sheet unit (metres per point). Without a scale, [paperMeters] (one point on paper) is used, so
 * a length reads as it is on the paper.
 */
fun pdfMeasureFormat(scale: PdfScale?, units: MeasureUnits, paperMeters: Double, locale: Locale): MeasureFormat =
    MeasureFormat(units.copy(drawingMeters = scale?.metersPerPoint ?: paperMeters, scale = 1.0), null, locale)

/**
 * The results of [m] on a PDF page as label–value pairs, the main one first: a distance or a
 * chain is its length (page ΔX/ΔY say nothing on a plan), an area is shown in m², dönüm and
 * hectare at once with its perimeter, an angle both ways round.
 */
fun pdfResultLines(m: Measurement, r: CadMeasured, f: MeasureFormat, w: MeasureWords): List<Pair<String, String>> {
    if (!r.ready) return emptyList()
    fun inArea(unit: CadAreaUnit) = MeasureFormat(f.units.copy(area = unit), f.fileMeters, f.locale).area(r.area).toString()
    return when (m.kind) {
        CadMeasureKind.DISTANCE, CadMeasureKind.CHAIN -> listOf(w.length to f.length(r.length).toString())
        CadMeasureKind.AREA -> listOf(
            w.area to inArea(CadAreaUnit.SQUARE_METER),
            "" to inArea(CadAreaUnit.DONUM),
            "" to inArea(CadAreaUnit.HECTARE),
            w.perimeter to f.length(r.perimeter).toString(),
        )
        else -> resultLines(m, r, f, w)
    }
}

/** A point as the CSV writes it on a PDF page: its place on the paper in millimetres from the top left. */
fun pdfPointText(f: MeasureFormat, p: MeasurePoint, pointMm: Double): String =
    f.number(p.x * pointMm, 1) + " " + f.number(p.y * pointMm, 1)

/**
 * The per-file measurements of a PDF: the drawing viewer's measurement lines ([MeasureFile],
 * with its own first line) and one `scale` line per scale, kept in the app's storage so the PDF
 * itself is never written. Numbers use [Double.toString] (always a dot).
 */
object PdfMeasureFile {
    const val HEADER = "bado-pdf-olcum 1"

    data class Saved(val items: List<Measurement>, val units: MeasureUnits, val scales: PdfScales)

    fun write(s: Saved): String = buildString {
        append(MeasureFile.write(MeasureFile.Saved(s.items, s.units, AllSnaps), HEADER))
        s.scales.default?.let { append(line("*", it)) }
        for ((page, scale) in s.scales.pages.toSortedMap()) append(line(page.toString(), scale))
    }

    private fun line(page: String, s: PdfScale) =
        "scale\t$page\t${s.metersPerPoint}\t${s.ratio?.toString() ?: "-"}\t${s.refLength?.toString() ?: "-"}\t${s.refUnit?.name ?: "-"}\n"

    /** What [text] holds; null for another kind of file. Lines that cannot be read are skipped. */
    fun read(text: String): Saved? {
        val base = MeasureFile.read(text, HEADER) ?: return null
        var scales = PdfScales()
        for (l in text.split('\n')) {
            val f = l.split('\t')
            if (f[0] != "scale") continue
            runCatching {
                val meters = f[2].toDouble().takeIf { it.isFinite() && it > 0 } ?: return@runCatching
                val s = PdfScale(
                    metersPerPoint = meters,
                    ratio = f[3].takeIf { it != "-" }?.toDouble(),
                    refLength = f[4].takeIf { it != "-" }?.toDouble(),
                    refUnit = f[5].trim().takeIf { it != "-" }?.let { CadLengthUnit.valueOf(it) },
                )
                scales = scales.with(if (f[1] == "*") null else f[1].toInt(), s).let { next ->
                    // A default read after page scales must not drop them.
                    if (f[1] == "*") next.copy(pages = scales.pages) else next
                }
            }
        }
        return Saved(base.items, base.units, scales)
    }
}
