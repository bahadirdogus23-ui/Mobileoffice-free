package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenMemoryTest {
    private val mb = 1024L * 1024L

    /** Whether the person is asked before a [size] MB file opens on a phone with [free] MB of free memory. */
    private fun asks(kind: DocumentKind, size: Long, free: Long) =
        OpenMemory.asks(kind, size * mb, availMem = free * mb, threshold = 216 * mb)

    @Test
    fun aLargePresentationOpensWithoutAQuestionWhereItFits() {
        // The reported one: 160 MB, on a phone with some gigabytes free.
        assertFalse(asks(DocumentKind.SLIDES, 160, 3000))
        assertFalse(asks(DocumentKind.SLIDES, 160, 1100))
        // On a phone that has no room for it, or one ten times as large: asked first.
        assertTrue(asks(DocumentKind.SLIDES, 160, 700))
        assertTrue(asks(DocumentKind.SLIDES, 1600, 3000))
    }

    @Test
    fun ordinaryFilesAreNeverAskedAbout() {
        for (kind in listOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.TIFF)) {
            assertFalse("$kind", asks(kind, 20, 600))
            // Not on a phone that is nearly out of memory either: it opened them so far.
            assertFalse("$kind", asks(kind, 49, 100))
        }
    }

    @Test
    fun whatNeedsNoEngineOrIsNotKnownIsNotAskedAbout() {
        // The system did not say how much is free.
        assertFalse(asks(DocumentKind.SLIDES, 1600, 0))
        assertEquals(0L, OpenMemory.estimate(DocumentKind.PDF, 5000 * mb))
        assertEquals(0L, OpenMemory.estimate(DocumentKind.SLIDES, -1))
        assertEquals(0L, OpenMemory.estimate(DocumentKind.SLIDES, 0))
    }
}
