package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UprightPictureTest {
    /** Where the stored picture's top left corner is seen, by the EXIF standard's table (0th row, 0th column). */
    private val seen = mapOf(
        1 to ("top" to "left"), 2 to ("top" to "right"), 3 to ("bottom" to "right"), 4 to ("bottom" to "left"),
        5 to ("top" to "left"), 6 to ("top" to "right"), 7 to ("bottom" to "right"), 8 to ("bottom" to "left"),
    )

    @Test
    fun everyCameraOrientationIsTurnedAsTheStandardSays() {
        for ((orientation, corner) in seen) {
            val turn = PictureTurn.of(orientation)
            // The corner as a point about the picture's middle, mirrored first, then turned clockwise (y down).
            var x = if (turn.mirrored) 1 else -1
            var y = -1
            repeat(turn.degrees / 90) { x = -y.also { y = x } }
            assertEquals("orientation $orientation", corner, (if (y < 0) "top" else "bottom") to (if (x < 0) "left" else "right"))
            assertEquals("orientation $orientation lies on its side", orientation >= 5, turn.sideways)
        }
        // No note, or one that means nothing.
        for (none in listOf(0, 9, -1)) assertEquals(PictureTurn.NONE, PictureTurn.of(none))
    }

    @Test
    fun aLargePhotoIsReadSmallerButNeverTooSmall() {
        assertEquals(1, sampleFor(2560, 2560))
        assertEquals(1, sampleFor(4000, 2560))
        assertEquals(2, sampleFor(8160, 2560))
        assertEquals(4, sampleFor(16320, 2560))
        for (side in 1..20_000 step 7) for (wanted in listOf(240, 1400, 2560)) {
            val sample = sampleFor(side, wanted)
            assertTrue(side <= wanted || side / sample >= wanted)
            assertTrue(side / sample < 2 * wanted + 2)
        }
    }

    @Test
    fun aPictureGoesIntoWordAtItsOwnSizeUnlessThePageHasNoRoom() {
        assertEquals(225.0, pictureWidth(300, 200), 1e-6)
        assertEquals("a photo as wide as the text", 400.0, pictureWidth(2560, 1920), 1e-6)
        assertEquals("an upright photo", 400.0, pictureWidth(1920, 2560), 1e-6)
        val screenshot = pictureWidth(1440, 3120)
        assertEquals("a long screenshot, no higher than the page", 560.0, screenshot * 3120 / 1440, 1e-6)
    }

    @Test
    fun onlyWhatThePdfEngineReadsGoesToItAsItIs() {
        fun head(vararg bytes: Int) = ByteArray(16) { bytes.getOrElse(it) { 0 }.toByte() }
        assertTrue(pdfEngineReads(head(0xFF, 0xD8, 0xFF, 0xE1)))
        assertTrue(pdfEngineReads(head(0x89, 0x50, 0x4E, 0x47)))
        assertTrue(pdfEngineReads(head(0x49, 0x49, 0x2A, 0x00)))
        assertTrue(pdfEngineReads("GIF89a".toByteArray()))
        assertTrue(pdfEngineReads(head(0, 0, 0, 12, 'j'.code, 'P'.code, 32, 32)))
        // HEIC, WebP, an SVG drawing, nothing at all.
        assertFalse(pdfEngineReads(head(0, 0, 0, 24, 'f'.code, 't'.code, 'y'.code, 'p'.code, 'h'.code, 'e'.code, 'i'.code, 'c'.code)))
        assertFalse(pdfEngineReads("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray()))
        assertFalse(pdfEngineReads("<svg xmlns".toByteArray()))
        assertFalse(pdfEngineReads(ByteArray(0)))
    }
}
