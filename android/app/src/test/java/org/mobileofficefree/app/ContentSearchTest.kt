package org.mobileofficefree.app

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContentSearchTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun failedFileIsRetriedAndLegacyEmptyIndexDoesNotHideItsWords() {
        val kept = File(folder.root, "entry")
        assertNull(cachedSearchText(kept) { null })
        assertFalse(kept.exists())
        kept.createNewFile()
        assertEquals("İznik'te", cachedSearchText(kept) { "İznik'te" })
        assertEquals("İznik'te", cachedSearchText(kept) { error("valid cache was ignored") })
    }

    @Test
    fun successfulExtractionWithNoWordsIsNotReadAgain() {
        val kept = File(folder.root, "empty")
        assertEquals("", cachedSearchText(kept) { "" })
        assertTrue(cachedSearchText(kept) { error("repeated extraction") }!!.isBlank())
    }

    @Test
    fun aStreamWithUnknownSizeIsOnlyReadUpToTheProbeByte() {
        val source = ByteArray(150_000) { it.toByte() }
        for (limit in listOf(0, 16, 65_537, source.size, source.size + 1)) {
            val stream = ByteArrayInputStream(source)
            val read = stream.readNBytesUpTo(limit)
            assertArrayEquals(source.copyOf(minOf(limit, source.size)), read)
            assertEquals(source.size - read.size, stream.available())
        }
    }
}
