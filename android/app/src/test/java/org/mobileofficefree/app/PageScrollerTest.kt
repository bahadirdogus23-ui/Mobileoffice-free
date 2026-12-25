package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Test

class PageScrollerTest {
    @Test
    fun theHandleGoesFromTheFirstPageToTheLast() {
        assertEquals(0, pageAt(0f, 74))
        assertEquals(73, pageAt(1f, 74))
        assertEquals(37, pageAt(0.5f, 74))
        // Dragged past either end, and a document of one page.
        assertEquals(0, pageAt(-0.2f, 74))
        assertEquals(73, pageAt(1.3f, 74))
        assertEquals(0, pageAt(0.7f, 1))
        assertEquals(0, pageAt(0.7f, 0))
    }

    @Test
    fun theHandleStandsWhereThePagesAre() {
        assertEquals(0f, scrolledFraction(0, 0, 1000, 11), 1e-6f)
        assertEquals(0.05f, scrolledFraction(0, 500, 1000, 11), 1e-6f)
        assertEquals(0.5f, scrolledFraction(5, 0, 1000, 11), 1e-6f)
        // The last page cannot go to the top of the screen, nor past the end.
        assertEquals(1f, scrolledFraction(10, 300, 1000, 11), 1e-6f)
        assertEquals(0f, scrolledFraction(0, 100, 0, 11), 1e-6f)
        assertEquals(0f, scrolledFraction(0, 0, 1000, 1), 1e-6f)
        // Let go where it stands, the page is the one it said.
        for (page in 0 until 74) assertEquals(page, pageAt(scrolledFraction(page, 0, 900, 74), 74))
    }
}
