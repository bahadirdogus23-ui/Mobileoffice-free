import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadPoint
import org.mobileofficefree.engine.cadAreaIn
import org.mobileofficefree.engine.cadLengthIn
import org.mobileofficefree.engine.cadMeasure
import org.mobileofficefree.engine.pdfPaperSize
import org.mobileofficefree.engine.pdfPointMeters
import org.mobileofficefree.engine.pdfScaleFromRatio
import org.mobileofficefree.engine.pdfScaleFromReference
import org.mobileofficefree.engine.pdfScaleRatio

/** Measuring on PDF pages with a set scale (docs/PDF-OLCUM.md), as the app calls it. */
class PdfMeasureTest {
    @Test
    fun scalesFromARatioAndFromAKnownLength() {
        assertEquals(0.0254 / 72, pdfPointMeters(), 1e-18)
        // 1:100: an inch on paper (72 pt) is 2.54 m.
        val hundred = pdfScaleFromRatio(100.0)!!
        assertEquals(2.54, cadLengthIn(72.0, hundred, 1.0, CadLengthUnit.METER), 1e-12)
        assertEquals(100.0, pdfScaleRatio(hundred), 1e-9)
        assertNull(pdfScaleFromRatio(0.0))
        // A 5 m dimension drawn 200 pt long.
        val known = pdfScaleFromReference(100.0, 100.0, 300.0, 100.0, 5.0, CadLengthUnit.METER)!!
        assertEquals(0.025, known, 1e-15)
        assertNull(pdfScaleFromReference(1.0, 1.0, 1.0, 1.0, 5.0, CadLengthUnit.METER))
        // A 400 × 400 pt plot at that scale: 10 m × 10 m = 100 m² = 0.1 dönüm = 0.01 ha.
        val plot = cadMeasure(CadMeasureKind.AREA, listOf(CadPoint(0.0, 0.0, null), CadPoint(400.0, 0.0, null), CadPoint(400.0, 400.0, null), CadPoint(0.0, 400.0, null)))
        assertEquals(100.0, cadAreaIn(plot.area, known, 1.0, CadAreaUnit.SQUARE_METER), 1e-9)
        assertEquals(0.1, cadAreaIn(plot.area, known, 1.0, CadAreaUnit.DONUM), 1e-12)
        assertEquals(0.01, cadAreaIn(plot.area, known, 1.0, CadAreaUnit.HECTARE), 1e-12)
        assertEquals(40.0, cadLengthIn(plot.perimeter, known, 1.0, CadLengthUnit.METER), 1e-12)
    }

    @Test
    fun pagesKnowTheirPaper() {
        val a4 = pdfPaperSize(595.0, 842.0)
        assertEquals("A4", a4.sheet)
        assertEquals(210.0, a4.widthMm, 0.2)
        assertEquals(297.0, a4.heightMm, 0.2)
        assertNull(pdfPaperSize(612.0, 792.0).sheet)
    }
}
