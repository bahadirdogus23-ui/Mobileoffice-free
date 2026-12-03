import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.mobileofficefree.engine.blankDocument
import org.mobileofficefree.engine.documentText
import org.mobileofficefree.engine.searchFold
import org.mobileofficefree.engine.searchMatches
import org.mobileofficefree.engine.searchTerms
import org.mobileofficefree.engine.searchSnippet
import org.mobileofficefree.engine.templateDocument
import org.mobileofficefree.engine.turkishLowercase

class SearchTest {
    @Test
    fun turkishFoldingMatchesWithoutAccents() {
        assertEquals("istanbul ılıca", turkishLowercase("İSTANBUL ILICA"))
        assertEquals("sirket", searchFold("ŞİRKET"))
        assertEquals(searchFold("sirket"), searchFold("Şirket"))
        val s = assertNotNull(searchSnippet("Merkez Şirketi İzmir'de", "sirketi", 40u))
        assertEquals("Şirketi", s.matched)
        assertEquals("Merkez ", s.before)
        assertEquals(" İzmir'de", s.after)
        assertFalse(s.exact)
        assertTrue(assertNotNull(searchSnippet("ŞİRKET", "şirket", 10u)).exact)
        assertNull(searchSnippet("Ankara", "izmir", 10u))
    }

    @Test
    fun everyWordInAnyOrder() {
        assertEquals(listOf("ankara", "sirket"), searchTerms("ankara şirket"))
        assertEquals(listOf("ankara subesi"), searchTerms("\"Ankara Şubesi\""))
        val m = assertNotNull(searchMatches("Şirketin Ankara şubesi", "ankara şirket", 40u, 3u))
        assertEquals(1u, m.rank)
        assertEquals(2u, m.count)
        assertEquals("Şirket", m.find)
        assertEquals(listOf("Şirket", "Ankara"), m.passages.single().parts.filter { it.highlight }.map { it.text })
        assertNull(searchMatches("Şirketin Ankara şubesi", "\"ankara şirket\"", 40u, 3u))
    }

    @Test
    fun documentsGiveTheirWords() {
        val text = documentText("Dilekçe.docx", templateDocument("dilekce"), 100_000u)
        assertTrue(text.contains("arz ederim"), text)
        // A blank file and a broken one: an answer or an exception, never a crash.
        documentText("Yeni.pptx", blankDocument("pptx"), 1000u)
        runCatching { documentText("bozuk.pdf", ByteArray(64) { 7 }, 1000u) }
    }
}
