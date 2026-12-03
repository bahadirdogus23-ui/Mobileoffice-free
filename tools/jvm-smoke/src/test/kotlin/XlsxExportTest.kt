import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.mobileofficefree.engine.DocTable
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.TableMerge
import org.mobileofficefree.engine.XlsxMeasureRow
import org.mobileofficefree.engine.XlsxMeasureWords
import org.mobileofficefree.engine.XlsxPoint
import org.mobileofficefree.engine.measurementsXlsx
import org.mobileofficefree.engine.tableXlsx

/** Measurements and document tables exported to Excel (docs/VIZYON.md #10), as the app calls it. */
class XlsxExportTest {
    private val words = XlsxMeasureWords(
        sheet = "Ölçümler", pointsSheet = "Noktalar", no = "No", name = "Ad", kind = "Tür", page = "Sayfa",
        value = "Değer", unit = "Birim", areaM2 = "Alan m²", donum = "Dönüm", hectare = "Hektar", perimeter = "Çevre (m)",
        scale = "Ölçek", points = "Noktalar", total = "Toplam", pointNo = "Nokta", x = "X (mm)", y = "Y (mm)", z = "Z",
    )

    private fun row(no: Int, kind: String, value: Double, isLength: Boolean, area: Double? = null) = XlsxMeasureRow(
        no = no.toUInt(), name = "$kind $no", kind = kind, page = 1u, value = value, unit = "m", valueDecimals = 2u,
        isLength = isLength, areaM2 = area, perimeter = area?.let { 40.0 }, scale = "1:100", pointsText = "0 0 | 10 0",
        points = listOf(XlsxPoint(0.0, 0.0, null), XlsxPoint(10.0, 0.0, null)),
    )

    @Test
    fun measurementsReopenAsNumbersWithTotals() {
        val bytes = measurementsXlsx(words, true, 2u, 1u, listOf(row(1, "Mesafe", 5.0, true), row(2, "Alan", 100.0, false, 100.0), row(3, "Mesafe", 2.5, true)))
        SheetDocument.open("olcumler.xlsx", bytes, null).use { doc ->
            assertEquals(listOf("Ölçümler", "Noktalar"), doc.sheetNames())
            doc.setTurkish(true)
            // Header, three rows, totals: the length total skips the area.
            assertEquals(5u, doc.usedSize(0u).rows)
            assertEquals("7,50", doc.cellTexts(0u, 4u, 4u, 1u, 1u).single())
            assertEquals("100,00", doc.cellTexts(0u, 4u, 6u, 1u, 1u).single())
            assertEquals(7u, doc.usedSize(1u).rows)
        }
    }

    @Test
    fun aTableKeepsTurkishNumbersAndMerges() {
        val table = DocTable(2u, 2u, listOf("Kalem", "", "KDV", "%20"), listOf(TableMerge(0u, 0u, 1u, 2u)))
        SheetDocument.open("tablo.xlsx", tableXlsx("Tablo", table), null).use { doc ->
            doc.setTurkish(true)
            // "%20" is the number 0.2 shown as a percentage.
            assertEquals("20%", doc.cellTexts(0u, 1u, 1u, 1u, 1u).single())
            assertTrue(doc.merges(0u).isNotEmpty())
        }
    }
}
