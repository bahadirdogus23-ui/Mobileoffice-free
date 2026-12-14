package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareCopiesTest {
    @Test
    fun ordinaryNamesStayAsTheyAre() {
        assertEquals("Dilekçe İŞ 2026.udf", ShareCopies.safeName("Dilekçe İŞ 2026.udf"))
        assertEquals("rapor.pdf", ShareCopies.safeName("  rapor.pdf  "))
        assertEquals("no-extension", ShareCopies.safeName("no-extension"))
    }

    @Test
    fun separatorsAndControlCharactersGo() {
        val safe = ShareCopies.safeName("../a/b\\c:d*e?f\"g<h>i|j\nk.xlsx")
        for (c in FileNames.ILLEGAL_CHARS) assertFalse("$c", c in safe)
        assertFalse(safe.any { it < ' ' })
        assertFalse(safe.startsWith("."))
        assertTrue(safe.endsWith(".xlsx"))
    }

    @Test
    fun emptyOrHiddenNamesGetAFallback() {
        assertEquals(ShareCopies.FALLBACK_NAME, ShareCopies.safeName(""))
        assertEquals(ShareCopies.FALLBACK_NAME, ShareCopies.safeName("   "))
        assertEquals(ShareCopies.FALLBACK_NAME, ShareCopies.safeName(".."))
        assertEquals("pdf", ShareCopies.safeName(".pdf"))
    }

    @Test
    fun longNamesAreCutKeepingTheExtension() {
        val name = "ş".repeat(300) + ".docx"
        val safe = ShareCopies.safeName(name)
        assertTrue(safe.toByteArray(Charsets.UTF_8).size <= 200)
        assertTrue(safe.endsWith(".docx"))
        assertTrue(safe.removeSuffix(".docx").all { it == 'ş' })
        // Never half a surrogate pair.
        val emoji = ShareCopies.safeName("😀".repeat(100) + ".pdf")
        assertTrue(emoji.toByteArray(Charsets.UTF_8).size <= 200)
        assertFalse(Character.isHighSurrogate(emoji.removeSuffix(".pdf").last()))
    }

    @Test
    fun namesSharedTogetherDiffer() {
        val names = ShareCopies.distinctNames(listOf("Rapor.pdf", "rapor.PDF", "Rapor.pdf", "Notlar"))
        assertEquals(listOf("Rapor.pdf", "rapor (2).PDF", "Rapor (3).pdf", "Notlar"), names)
        assertEquals(names.size, names.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size)
    }

    @Test
    fun foldersOfOneMillisecondDiffer() {
        assertNotEquals(ShareCopies.folderName(1000L, 0), ShareCopies.folderName(1000L, 1))
        assertEquals("1000-0", ShareCopies.folderName(1000L, -5))
    }

    @Test
    fun onlyCopiesOlderThanADayGo() {
        val now = 10L * ShareCopies.KEEP_MS
        val folders = listOf(
            "fresh" to now - 1000,
            "edge" to now - ShareCopies.KEEP_MS,
            "old" to now - ShareCopies.KEEP_MS - 1,
            "future" to now + 2 * ShareCopies.KEEP_MS,
        )
        assertEquals(listOf("old", "future"), ShareCopies.expired(folders, now))
        assertTrue(ShareCopies.expired(emptyList(), now).isEmpty())
    }

    @Test
    fun singleFileTypes() {
        assertEquals("application/pdf", ShareCopies.mimeFor("application/pdf", "application/octet-stream"))
        assertEquals("image/jpeg", ShareCopies.mimeFor(null, "image/jpeg"))
        assertEquals(ShareCopies.OCTET_STREAM, ShareCopies.mimeFor(null, null))
        assertEquals(ShareCopies.OCTET_STREAM, ShareCopies.mimeFor(null, "*/*"))
        assertEquals(ShareCopies.OCTET_STREAM, ShareCopies.mimeFor("", " "))
        assertEquals("text/plain", ShareCopies.mimeFor(null, "text/plain"))
    }

    @Test
    fun severalFilesTypes() {
        assertEquals("application/pdf", ShareCopies.mimeForMany(listOf("application/pdf", "application/pdf")))
        assertEquals("image/*", ShareCopies.mimeForMany(listOf("image/png", "image/jpeg")))
        assertEquals("*/*", ShareCopies.mimeForMany(listOf("image/png", "application/pdf")))
    }

    @Test
    fun roomIsKeptFree() {
        assertTrue(ShareCopies.fits(-1, 0))
        assertTrue(ShareCopies.fits(10, 10 + ShareCopies.SPARE_BYTES))
        assertFalse(ShareCopies.fits(10, 9 + ShareCopies.SPARE_BYTES))
    }
}
