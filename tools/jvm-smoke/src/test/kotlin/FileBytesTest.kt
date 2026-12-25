import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.SlidesDocument

/** Whole files go to the engines and come back in chunks: none of them has to fit the Java heap (ADR-0010). */
class FileBytesTest {
    private fun fileOf(bytes: ByteArray, chunk: Int = 4096) = FileBytes(bytes.size.toULong()).also { f ->
        bytes.asIterable().chunked(chunk).forEach { f.append(it.toByteArray()) }
    }

    private fun FileBytes.all(chunk: UInt = 5000u): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val part = chunk(out.size().toULong(), chunk)
            if (part.isEmpty()) return out.toByteArray()
            out.write(part)
        }
    }

    @Test
    fun aFileComesBackAsItWentIn() {
        val bytes = ByteArray(20_000) { (it * 31).toByte() }
        fileOf(bytes).use { file ->
            assertEquals(20_000u, file.size())
            assertContentEquals(bytes, file.all())
        }
    }

    @Test
    fun aPresentationOpensAndIsSavedInChunks() {
        val pptx = File("../../rust/mo-deck/testdata/grouped-text.pptx").readBytes()
        val saved = fileOf(pptx).use { file ->
            SlidesDocument.openFile(file).use { doc ->
                assertEquals(0u, file.size(), "the engine lets go of the file")
                doc.setNotes(0u, "Büyük dosya")
                assertTrue(doc.exportPdfFile().use { it.chunk(0u, 5u) }.decodeToString() == "%PDF-")
                doc.saveFile("a.pptx").use { it.all() }
            }
        }
        SlidesDocument.open(saved).use { assertEquals("Büyük dosya", it.notes(0u)) }
    }

    @Test
    fun aLockedWorkbookAsksForItsPassword() {
        val locked = SheetDocument.blankNamed("Sayfa1").use { doc ->
            doc.setInput(0u, 0u, "Gizli")
            doc.setPassword("İ7")
            doc.saveFile("a.xlsx").use { it.all() }
        }
        assertFailsWith<MoException.NeedsPassword> { fileOf(locked).use { SheetDocument.openFile("a.xlsx", it, null) } }
        fileOf(locked).use { SheetDocument.openFile("a.xlsx", it, "İ7") }.use { assertEquals("Gizli", it.editText(0u, 0u, 0u)) }
    }
}
