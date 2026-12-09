import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import org.mobileofficefree.engine.HakedisRates
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.defaultHakedisRates
import org.mobileofficefree.engine.documentTemplates
import org.mobileofficefree.engine.documentText
import org.mobileofficefree.engine.templateCategories
import org.mobileofficefree.engine.templateDocument
import org.mobileofficefree.engine.templateDocumentWithRates

class TemplatesTest {
    @Test
    fun galleryIsGroupedAndDescribed() {
        val categories = templateCategories()
        assertEquals(listOf("dilekce", "tutanak", "is", "sozlesme", "genel"), categories)
        val all = documentTemplates()
        assertTrue(all.all { it.category in categories && it.descriptionTr.isNotEmpty() && it.descriptionEn.isNotEmpty() })
        assertTrue(all.any { it.id == "hakedis" && it.ext == "xlsx" && it.category == "is" })
    }

    @Test
    fun templatesOpenAndCalculate() {
        val text = documentText("İstifa.docx", templateDocument("istifa_dilekcesi"), 100_000u)
        assertTrue(text.contains("Gereğini arz ederim.") && text.contains("[Ad Soyad]"), text)
        SheetDocument.open("Hakediş.xlsx", templateDocument("hakedis"), null).use { doc ->
            doc.setTurkish(true)
            // B36: the amount payable for the sample line.
            assertEquals("102.000,00 ₺", doc.cellTexts(0u, 35u, 1u, 1u, 1u).single())
            doc.setInput(22u, 1u, "%10")
            assertEquals("=B31-B35", doc.editText(0u, 35u, 1u))
            // 110.000 − (4.000 + 5.000 + 5.000)
            assertEquals("96.000,00 ₺", doc.cellTexts(0u, 35u, 1u, 1u, 1u).single())
        }
    }

    @Test
    fun hakedisStartsWithTheRatesGiven() {
        assertEquals(HakedisRates(0.2, 0.4, 0.05, 0.05), defaultHakedisRates())
        val rates = HakedisRates(vat = 0.2, withholding = 0.7, incomeTax = 0.03, guarantee = 0.1)
        SheetDocument.open("Hakediş.xlsx", templateDocumentWithRates("hakedis", rates), null).use { doc ->
            doc.setTurkish(true)
            assertEquals("%70", doc.cellTexts(0u, 23u, 1u, 1u, 1u).single())
            // 120.000 − (14.000 + 3.000 + 10.000)
            assertEquals("93.000,00 ₺", doc.cellTexts(0u, 35u, 1u, 1u, 1u).single())
        }
        assertFailsWith<MoException> { templateDocumentWithRates("hakedis", rates.copy(vat = 1.5)) }
    }
}
