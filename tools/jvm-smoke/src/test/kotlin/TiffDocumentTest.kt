import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.TiffDocument

class TiffDocumentTest {
    /** Two little-endian pages of 16×8 uncompressed one-bit pixels at 200 dpi, the left half black. */
    private fun twoPages(): ByteArray {
        val out = ByteBuffer.allocate(1024).order(ByteOrder.LITTLE_ENDIAN)
        out.put("II".toByteArray()).putShort(42).putInt(0)
        var link = 4
        repeat(2) {
            val strip = out.position()
            repeat(8) { out.put(0x00).put(0xFF.toByte()) }
            val res = out.position()
            out.putInt(200).putInt(1)
            val ifd = out.position()
            out.putInt(link, ifd)
            val entries = listOf(
                Triple(256, 3, 16), Triple(257, 3, 8), Triple(258, 3, 1), Triple(259, 3, 1), Triple(262, 3, 1),
                Triple(273, 4, strip), Triple(277, 3, 1), Triple(278, 3, 8), Triple(279, 4, 16),
                Triple(282, 5, res), Triple(283, 5, res),
            )
            out.putShort(entries.size.toShort())
            for ((tag, type, value) in entries) {
                out.putShort(tag.toShort()).putShort(type.toShort()).putInt(1)
                if (type == 3) out.putShort(value.toShort()).putShort(0) else out.putInt(value)
            }
            link = out.position()
            out.putInt(0)
        }
        return out.array().copyOf(out.position())
    }

    @Test
    fun aTiffIsDrawnAndBecomesAPdf() {
        TiffDocument.open(twoPages()).use { doc ->
            assertEquals(2u, doc.pageCount())
            val info = doc.pageInfo(1u)
            assertEquals(16u, info.widthPx)
            assertEquals(200.0, info.dpiX)
            assertTrue(info.bilevel)
            val r = doc.renderPage(0u, 32u, 0u)
            assertEquals(32u to 16u, r.width to r.height)
            assertTrue(doc.pagePng(0u, 0u).copyOf(4).contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
            val pdf = doc.toPdf("tarama", listOf(1u, 0u), listOf(1u), emptyList())
            assertEquals("%PDF", String(pdf.copyOf(4), Charsets.US_ASCII))
        }
        assertFailsWith<MoException> { TiffDocument.open("not a tiff".toByteArray()) }
    }
}
