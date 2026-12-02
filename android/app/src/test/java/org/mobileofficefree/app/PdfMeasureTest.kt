package org.mobileofficefree.app

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind

class PdfMeasureTest {
    private val turkish = Locale.forLanguageTag("tr-TR")

    @Test
    fun scalesArePerPageWithADocumentDefault() {
        val hundred = PdfScale(0.0254 / 72 * 100, ratio = 100.0)
        val known = PdfScale(0.025, refLength = 5.0, refUnit = CadLengthUnit.METER)
        var s = PdfScales().with(null, hundred)
        assertEquals(hundred, s.of(0))
        assertEquals(hundred, s.of(7))
        s = s.with(3, known)
        assertEquals(known, s.of(3))
        assertEquals(hundred, s.of(2))
        // A new scale for every page replaces the pages' own.
        s = s.with(null, known)
        assertEquals(emptyMap<Int, PdfScale>(), s.pages)
        assertEquals(known, s.of(3))
        // Removing a page's own scale falls back to the document's.
        s = s.with(1, hundred).with(1, null)
        assertEquals(known, s.of(1))
        assertNull(PdfScales().of(0))
    }

    @Test
    fun typedNumbersAndRatiosAreRead() {
        assertEquals(12.5, parsePositive("12,5")!!, 0.0)
        assertEquals(12.5, parsePositive(" 12.5 ")!!, 0.0)
        assertNull(parsePositive("0"))
        assertNull(parsePositive("-3"))
        assertNull(parsePositive("beş"))
        assertEquals(250.0, parseRatio("1:250")!!, 0.0)
        assertEquals(250.0, parseRatio("1/250")!!, 0.0)
        assertEquals(250.0, parseRatio("250")!!, 0.0)
        assertEquals(2500.0, parseRatio("1 : 2500")!!, 0.0)
        assertNull(parseRatio("1:"))
        assertNull(parseRatio("1:0"))
    }

    @Test
    fun scaleLabelsReadAsRatios() {
        assertEquals("1:100", pdfScaleLabel(PdfScale(1.0, ratio = 100.0), turkish) { error("not needed") })
        assertEquals("1:1000", pdfScaleLabel(PdfScale(1.0, ratio = 1000.0), Locale.ROOT) { error("not needed") })
        val known = PdfScale(0.03, refLength = 2.5, refUnit = CadLengthUnit.METER)
        assertEquals("≈1:87 · 2,5 m", pdfScaleLabel(known, turkish) { 86.6 })
        assertEquals("≈1:87 · 2.5 m", pdfScaleLabel(known, Locale.ENGLISH) { 86.6 })
    }

    @Test
    fun measurementsAndScalesRoundTrip() {
        val items = listOf(
            Measurement(1, CadMeasureKind.AREA, listOf(MeasurePoint(10.0, 10.0), MeasurePoint(210.5, 10.0), MeasurePoint(210.5, 110.25)), "Parsel 1", space = 2, done = true),
            Measurement(2, CadMeasureKind.ANGLE, listOf(MeasurePoint(0.0, 0.0), MeasurePoint(1.0, 0.0), MeasurePoint(1.0, 1.0)), "Açı\t1", hidden = true),
        )
        val units = MeasureUnits(length = CadLengthUnit.CENTIMETER, area = CadAreaUnit.SQUARE_METER, decimals = 3)
        val scales = PdfScales(
            default = PdfScale(0.0254 / 72 * 500, ratio = 500.0),
            pages = mapOf(2 to PdfScale(0.0123, refLength = 12.0, refUnit = CadLengthUnit.MILLIMETER), 0 to PdfScale(0.5)),
        )
        val text = PdfMeasureFile.write(PdfMeasureFile.Saved(items, units, scales))
        val back = PdfMeasureFile.read(text)!!
        assertEquals(items, back.items)
        assertEquals(units, back.units)
        assertEquals(scales, back.scales)
        // Not a PDF measurements file (a drawing's, or anything else): refused.
        assertNull(PdfMeasureFile.read(MeasureFile.write(MeasureFile.Saved(items, units, AllSnaps))))
        assertNull(PdfMeasureFile.read("%PDF-1.7"))
        // A damaged scale line is skipped, the rest kept.
        val damaged = PdfMeasureFile.read(text.replace("scale\t2\t", "scale\tiki\t"))!!
        assertEquals(scales.copy(pages = mapOf(0 to PdfScale(0.5))), damaged.scales)
    }
}
