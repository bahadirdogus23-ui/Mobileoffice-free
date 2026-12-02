import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.WordDocument
import org.mobileofficefree.engine.WordLoss

class WordDocumentTest {
    @Test
    fun rendersAPageAsPremultipliedRgba() {
        val md = "# Dilekçe\n\nİstanbul Şişli Belediyesi'ne; ğüşıöç ĞÜŞİÖÇ.\n".toByteArray()
        WordDocument.open("dilekce.md", md, null).use { doc ->
            assertEquals(1u, doc.pageCount())
            val size = doc.pageSize(0u)
            val r = doc.renderPage(0u, 0.5f, false)
            assertEquals(Math.ceil(size.width * 0.5).toUInt(), r.width)
            assertEquals((r.width * r.height * 4u).toInt(), r.pixels.size)
            val dark = r.pixels.toList().chunked(4).count { (it[0].toInt() and 0xff) < 128 }
            assertTrue(dark > 50, "text drawn: $dark dark pixels")
            assertFailsWith<MoException.NotFound> { doc.renderPage(3u, 1f, false) }
            val hits = doc.find("ISTANBUL")
            assertTrue(hits.isNotEmpty() && hits.all { it.page == 0u && it.width > 0f }, "$hits")
            // One page's text for a screen reader: the same as that page's entry of pageTexts.
            assertEquals(doc.pageTexts()[0], doc.pageText(0u))
            assertTrue(doc.pageText(0u).contains("Şişli"), doc.pageText(0u))
            assertFailsWith<MoException.NotFound> { doc.pageText(3u) }
        }
    }

    @Test
    fun editsThroughCommands() {
        WordDocument.open("a.md", "Merhaba.\n".toByteArray(), null).use { doc ->
            val hit = doc.find("Merhaba").first()
            doc.tap(hit.page, hit.x + 0.5f, hit.y + hit.height / 2, false)
            doc.execute("text.insert", """{"text":"İyi günler, "}""")
            assertEquals(true, doc.isDirty())
            assertEquals(1, doc.find("iyi gunler").size)
            assertEquals(true, doc.caret() != null)
            doc.markSaved()
            assertEquals(false, doc.isDirty())
            assertFailsWith<MoException.Command> { doc.execute("no.such", "") }
        }
    }

    @Test
    fun tellsWhatOpeningLeftOut() {
        // Read whole: saving over the file is allowed.
        WordDocument.open("a.md", "Merhaba.\n".toByteArray(), null).use { doc ->
            assertTrue(doc.losses().isEmpty())
            assertTrue(!doc.openedIncomplete())
        }
        // An RTF footnote is not read: saving over the file would delete it.
        val rtf = "{\\rtf1\\ansi Metin{\\footnote\\pard Dipnot}\\par}".toByteArray()
        WordDocument.open("a.rtf", rtf, null).use { doc ->
            assertEquals(listOf(WordLoss.NOTES), doc.losses())
            assertTrue(doc.openedIncomplete())
        }
        // A web page's style sheet is dropped.
        WordDocument.open("a.html", "<style>p{}</style><p>x</p>".toByteArray(), null).use { doc ->
            assertEquals(listOf(WordLoss.WEB_CONTENT), doc.losses())
        }
    }

    /** A UYAP UDF: content.xml in a ZIP, offsets into the CDATA text; signed when [signed]. */
    private fun udf(signed: Boolean): ByteArray {
        val xml = """<?xml version="1.0" encoding="UTF-8" ?><template format_id="1.8"><content><![CDATA[T.C.
Karar
]]></content><properties><pageFormat mediaSizeName="1" leftMargin="42.5" rightMargin="42.5" topMargin="42.5" bottomMargin="42.5" paperOrientation="1"/></properties><elements resolver="hvl-default"><paragraph Alignment="1"><content startOffset="0" length="5" bold="true"/></paragraph><paragraph><content startOffset="5" length="6"/></paragraph></elements><styles><style name="hvl-default" family="Times New Roman" size="12"/></styles></template>"""
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("content.xml"))
            z.write(xml.toByteArray())
            z.closeEntry()
            if (signed) {
                z.putNextEntry(java.util.zip.ZipEntry("sign.sgn"))
                z.write("imza".toByteArray())
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun entries(bytes: ByteArray): List<String> =
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z -> generateSequence { z.nextEntry?.name }.toList() }

    @Test
    fun savesAnEditedUdfAsUdf() {
        WordDocument.open("karar.udf", udf(false), null).use { doc ->
            assertTrue(doc.losses().isEmpty())
            doc.execute("caret.docStart", "")
            doc.execute("text.insert", """{"text":"İşçi ğüşıöç "}""")
            assertTrue(doc.saveLosses("karar.udf").isEmpty())
            val saved = doc.export("karar.udf")
            assertEquals(listOf("content.xml"), entries(saved))
            WordDocument.open("karar.udf", saved, null).use { back ->
                assertTrue(back.pageText(0u).contains("İşçi ğüşıöç T.C."), back.pageText(0u))
                assertEquals(1, back.find("isci gusioc").size)
                // A second save writes the same file.
                assertTrue(back.export("karar.udf").contentEquals(saved))
            }
        }
        // A signed UDF: the signature would not match the new text, so it is named before saving.
        WordDocument.open("imzali.udf", udf(true), null).use { doc ->
            assertTrue(doc.isSigned())
            assertEquals(listOf(WordLoss.SIGNATURE), doc.saveLosses("imzali.udf"))
            assertTrue(doc.saveLosses("imzali.docx").isEmpty())
            assertEquals(listOf("content.xml"), entries(doc.export("imzali.udf")))
            // A recovered copy (DOCX) goes on over the UDF it came from.
            WordDocument.open("recovery.docx", doc.export("recovery.docx"), null).use { rec ->
                rec.adoptOriginal(doc)
                assertEquals(listOf(WordLoss.SIGNATURE), rec.saveLosses("imzali.udf"))
            }
        }
    }
}
