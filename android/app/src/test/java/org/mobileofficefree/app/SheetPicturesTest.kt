package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetPicturesTest {
    @Test
    fun aPictureIsReadAtAboutTheSizeItIsDrawnAt() {
        assertEquals(64, pictureSide(0))
        assertEquals(64, pictureSide(64))
        assertEquals(128, pictureSide(65))
        assertEquals(512, pictureSide(300))
        assertEquals(2048, pictureSide(1025))
        // Zoomed in, a picture is wider than the screen: no larger than this is read for it.
        assertEquals(2048, pictureSide(9000))
        for (long in 64..2048) assertTrue(pictureSide(long) in long until 2 * long)
    }
}
