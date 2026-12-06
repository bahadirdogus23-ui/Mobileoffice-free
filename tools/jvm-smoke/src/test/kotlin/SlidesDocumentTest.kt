import java.io.File
import java.util.zip.ZipInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.SlideBorders
import org.mobileofficefree.engine.SlideCellFormat
import org.mobileofficefree.engine.SlideCellRange
import org.mobileofficefree.engine.SlideTableEdit
import org.mobileofficefree.engine.SlideObjectKind
import org.mobileofficefree.engine.SlidesDocument

class SlidesDocumentTest {
    @Test
    fun notAPresentationIsAnOpenError() {
        assertFailsWith<MoException.Open> { SlidesDocument.open("sunum değil".toByteArray()) }
    }

    /** "Tablo stili": PowerPoint's 74 built-in styles with theme previews; the chosen one is saved by Office's GUID with its definition. */
    @Test
    fun aTableStyleIsOfferedAppliedAndSaved() {
        val pptx = File("../../rust/mo-deck/testdata/grouped-text.pptx").readBytes()
        SlidesDocument.open(pptx).use { doc ->
            val table = doc.objects(0u).first { it.kind == SlideObjectKind.TABLE }
            val styles = doc.tableStyles(0u, table.id)
            assertEquals(74, styles.size)
            val m3 = styles.first { it.id == "medium2-accent3" }
            assertEquals(0x9BBB59u, m3.color)
            assertEquals("Medium Style 2 - Accent 3", m3.name)
            assertEquals((m3.previewRows * m3.previewCols).toInt(), m3.preview.size)
            // The preview's header row is the accent itself.
            assertEquals(0xFF9BBB59u, m3.preview[1].fill)
            assertEquals(setOf("none", "grid", "themed1", "themed2", "light1", "light2", "light3", "medium1", "medium2", "medium3", "medium4", "dark1", "dark2"), styles.map { it.family }.toSet())
            doc.setTableStyle(0u, table.id, "light3-accent5")
            assertEquals("light3-accent5", doc.tableInfo(0u, table.id).style)
            assertFailsWith<MoException> { doc.setTableStyle(0u, table.id, "yok") }
            val bytes = doc.save("x.pptx")
            assertTrue("{BDBED569-4797-4DF1-A0F4-6AAB3CD982D8}" in entry(bytes, "ppt/slides/slide1.xml"))
            assertTrue("Light Style 3 - Accent 5" in entry(bytes, "ppt/tableStyles.xml"))
            SlidesDocument.open(bytes).use { assertEquals("light3-accent5", it.tableInfo(0u, table.id).style) }
        }
    }

    /** The "Tablo" sheet: options, rows and columns, merges and cell formatting on a selection, undone and saved. */
    @Test
    fun aTableIsEditedThroughItsSelection() {
        val pptx = File("../../rust/mo-deck/testdata/grouped-text.pptx").readBytes()
        SlidesDocument.open(pptx).use { doc ->
            val id = doc.objects(0u).first { it.kind == SlideObjectKind.TABLE }.id
            val opts = doc.tableInfo(0u, id).options
            assertTrue(opts.headerRow && opts.bandedRows)
            doc.setTableOptions(0u, id, opts.copy(totalRow = true, firstColumn = true))
            assertTrue(doc.tableInfo(0u, id).options.totalRow)

            var sel = doc.editTable(0u, id, SlideCellRange(1u, 1u, 1u, 1u), SlideTableEdit.INSERT_ROW_BELOW)
            assertEquals(SlideCellRange(2u, 1u, 2u, 1u), sel)
            sel = doc.editTable(0u, id, sel, SlideTableEdit.INSERT_COLUMN_RIGHT)
            val info = doc.tableInfo(0u, id)
            assertEquals(3u to 3u, info.rows to info.cols)
            doc.editTable(0u, id, SlideCellRange(0u, 0u, 1u, 1u), SlideTableEdit.MERGE)
            assertEquals(2u, doc.cellState(0u, id, 0u, 0u).rowSpan)
            assertFailsWith<MoException> { doc.editTable(0u, id, SlideCellRange(0u, 0u, 2u, 2u), SlideTableEdit.DELETE_ROWS) }

            val corner = SlideCellRange(2u, 2u, 2u, 2u)
            doc.formatCells(0u, id, corner, SlideCellFormat.Fill(0xFF0000u))
            doc.formatCells(0u, id, corner, SlideCellFormat.Borders(SlideBorders.OUTER, 0x0000FFu, 2.0))
            doc.formatCells(0u, id, corner, SlideCellFormat.AlignH(1u))
            doc.formatCells(0u, id, corner, SlideCellFormat.AlignV(1u))
            doc.formatCells(0u, id, corner, SlideCellFormat.Bold(true))
            val st = doc.cellState(0u, id, 2u, 2u)
            assertEquals(0xFF0000u, st.fill)
            assertTrue(st.bold && st.alignH.toInt() == 1 && st.alignV.toInt() == 1)
            val slide = entry(doc.save("x.pptx"), "ppt/slides/slide1.xml")
            assertTrue("gridSpan=\"2\" rowSpan=\"2\"" in slide, slide)
            assertTrue("FF0000" in slide && "0000FF" in slide && "anchor=\"ctr\"" in slide, slide)

            while (doc.canUndo()) doc.undo()
            val back = doc.tableInfo(0u, id)
            assertEquals(2u to 2u, back.rows to back.cols)
            assertTrue(doc.redo())
        }
    }

    /** "Bul" in slides: Turkish folding, shapes, groups, table cells and notes; "Tümünü değiştir" as one undo step. */
    @Test
    fun findInSlidesFoldsTurkishAndReplacesAll() {
        val pptx = File("../../rust/mo-deck/testdata/grouped-text.pptx").readBytes()
        SlidesDocument.open(pptx).use { doc ->
            val title = doc.findText("BASLIK", 100u).single()
            assertEquals("Başlık", title.matched)
            assertEquals(0u to 6u, title.start to title.end)
            assertEquals(-1, title.row)
            val cell = doc.findText("hucresi", 100u).single()
            assertEquals(0 to 0, cell.row to cell.col)
            doc.setNotes(0u, "Şirketin notu")
            val note = doc.findText("sirketin", 100u).single()
            assertTrue(note.notes)
            assertEquals(2u, doc.replaceAll("madde", "öğe"))
            assertEquals(2, doc.findText("öge", 100u).size)
            assertEquals(0u, doc.replaceAll("yokyok", "x"))
            assertTrue(doc.undo())
            assertEquals(2, doc.findText("madde", 100u).size)
        }
    }

    private fun entry(zip: ByteArray, name: String): String {
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: error("no $name")
                if (e.name == name) return z.readBytes().decodeToString()
            }
        }
    }
}
