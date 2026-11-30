import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadDocument
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadPoint
import org.mobileofficefree.engine.CadSnapModes
import org.mobileofficefree.engine.cadAreaIn
import org.mobileofficefree.engine.cadInsunitsMeters
import org.mobileofficefree.engine.cadLengthIn
import org.mobileofficefree.engine.cadMeasure

class CadDocumentTest {
    @Test
    fun dxfRendersAView() {
        val dxf = File("../../rust/mo-cad/tests/data/apartment.dxf").readBytes()
        CadDocument.open("apartment.dxf", dxf).use { doc ->
            assertEquals("Model", doc.spaceNames().first())
            assertTrue(doc.layers().isNotEmpty())
            val e = doc.extents(0u)
            val scale = 300.0 / (e.maxX - e.minX)
            val r = doc.render(0u, (e.minX + e.maxX) / 2, (e.minY + e.maxY) / 2, scale, 300u, 200u, false)
            assertEquals(300u * 200u * 4u, r.pixels.size.toUInt())
            val drawn = r.pixels.toList().chunked(4).count { (it[0].toInt() and 0xff) < 250 }
            assertTrue(drawn > 500, "drawn pixels: $drawn")
        }
    }

    /** A line from (0, 0) to (100, 0), a circle of radius 10 at (50, 40) and a closed 40×30 polyline at (200, 0); in mm. */
    private val sample = ("0\nSECTION\n2\nHEADER\n9\n\$INSUNITS\n70\n4\n0\nENDSEC\n0\nSECTION\n2\nENTITIES\n" +
        "0\nLINE\n8\n0\n10\n0\n20\n0\n30\n0\n11\n100\n21\n0\n31\n0\n" +
        "0\nCIRCLE\n8\n0\n10\n50\n20\n40\n30\n0\n40\n10\n" +
        "0\nLWPOLYLINE\n8\n0\n90\n4\n70\n1\n10\n200\n20\n0\n10\n240\n20\n0\n10\n240\n20\n30\n10\n200\n20\n30\n" +
        "0\nENDSEC\n0\nEOF\n").toByteArray()

    private val all = CadSnapModes(endpoint = true, midpoint = true, center = true, intersection = true, nearest = true, vertex = true)

    @Test
    fun measuringSnapsPicksAndConverts() {
        CadDocument.open("olcum.dxf", sample).use { doc ->
            assertEquals(4L, doc.insunits())
            assertEquals(0.001, cadInsunitsMeters(doc.insunits()))
            doc.prepareSnaps(0u)
            val end = assertNotNull(doc.measureSnap(0u, 98.5, 1.0, 5.0, all))
            assertEquals(Triple(100.0, 0.0, "Endpoint"), Triple(end.x, end.y, end.kind))
            val corner = assertNotNull(doc.measureSnap(0u, 239.0, 29.0, 3.0, all))
            assertEquals("Vertex", corner.kind)
            assertNull(doc.measureSnap(0u, 98.5, 1.0, 5.0, all.copy(endpoint = false, nearest = false, midpoint = false)))
            val circle = assertNotNull(doc.pickShape(0u, 60.2, 40.0, 1.0))
            assertEquals("Circle" to 10.0, circle.kind to circle.radius)
            val plot = assertNotNull(doc.pickShape(0u, 220.0, 0.3, 1.0))
            assertTrue(plot.closed && plot.editable && plot.points.size == 4)
            assertEquals(1200.0, plot.area, 1e-9)
        }
        val area = cadMeasure(CadMeasureKind.AREA, listOf(CadPoint(0.0, 0.0, null), CadPoint(40_000.0, 0.0, null), CadPoint(40_000.0, 25_000.0, null), CadPoint(0.0, 25_000.0, null)))
        assertTrue(area.ready)
        // 40 m × 25 m drawn in mm: 1000 m² = 1 dönüm = 0.1 ha.
        assertEquals(1.0, cadAreaIn(area.area, 0.001, 1.0, CadAreaUnit.DONUM), 1e-9)
        assertEquals(0.1, cadAreaIn(area.area, 0.001, 1.0, CadAreaUnit.HECTARE), 1e-9)
        assertEquals(130.0, cadLengthIn(area.perimeter, 0.001, 1.0, CadLengthUnit.METER), 1e-9)
        val angle = cadMeasure(CadMeasureKind.ANGLE, listOf(CadPoint(1.0, 0.0, null), CadPoint(0.0, 0.0, null), CadPoint(0.0, 1.0, null)))
        assertEquals(90.0, angle.angleDegrees, 1e-12)
        assertEquals(3u, angle.maxPoints)
    }
}
