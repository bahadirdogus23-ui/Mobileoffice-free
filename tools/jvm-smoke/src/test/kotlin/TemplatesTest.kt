import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.documentTemplates
import org.mobileofficefree.engine.documentText
import org.mobileofficefree.engine.templateCategories
import org.mobileofficefree.engine.templateDocument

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
}
