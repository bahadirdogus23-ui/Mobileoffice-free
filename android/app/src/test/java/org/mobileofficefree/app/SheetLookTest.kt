package org.mobileofficefree.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetLookTest {
    @Test
    fun officeFacesGoToTheShippedLookAlikesAndTheRestToThePhonesFonts() {
        assertEquals(SheetFontKind.CALIBRI, sheetFontKind("Calibri"))
        assertEquals(SheetFontKind.CALIBRI, sheetFontKind(" calibri light "))
        assertEquals(SheetFontKind.CAMBRIA, sheetFontKind("Cambria"))
        assertEquals(SheetFontKind.ARIAL, sheetFontKind("ARIAL"))
        assertEquals(SheetFontKind.ARIAL, sheetFontKind("Helvetica Neue"))
        assertEquals(SheetFontKind.SANS, sheetFontKind("Arial Narrow"))
        assertEquals(SheetFontKind.TIMES, sheetFontKind("Times New Roman"))
        assertEquals(SheetFontKind.MONO, sheetFontKind("Courier New"))
        assertEquals(SheetFontKind.MONO, sheetFontKind("Consolas"))
        assertEquals(SheetFontKind.SERIF, sheetFontKind("Georgia"))
        assertEquals(SheetFontKind.SERIF, sheetFontKind("Noto Serif"))
        assertEquals(SheetFontKind.SANS, sheetFontKind("Noto Sans"))
        assertEquals(SheetFontKind.SANS, sheetFontKind("Verdana"))
        assertEquals(SheetFontKind.SANS, sheetFontKind("Monotype Corsiva"))
        // An unknown face follows the file's family class.
        assertEquals(SheetFontKind.SERIF, sheetFontKind("Gizli Yazı", familyClass = 1))
        assertEquals(SheetFontKind.MONO, sheetFontKind("Daktilo", familyClass = 3))
        assertEquals(SheetFontKind.SANS, sheetFontKind(""))
        // Turkish dotted/dotless i does not change the match (Locale.ROOT).
        assertEquals(SheetFontKind.CALIBRI, sheetFontKind("CALIBRI"))
        assertEquals(SheetFontKind.TIMES, sheetFontKind("TIMES"))
    }

    @Test
    fun fontSizesKeepExcelsProportionsAndFollowTheZoom() {
        assertEquals(14f, sheetFontSp(11f, 1f), 0.001f)
        assertEquals(28f, sheetFontSp(22f, 1f), 0.001f)
        assertEquals(7f, sheetFontSp(11f, 0.5f), 0.001f)
        assertEquals(14f, sheetFontSp(0f, 1f), 0.001f)
        assertEquals(14f, sheetFontSp(Float.NaN, 1f), 0.001f)
        assertEquals(409f * 14f / 11f, sheetFontSp(5000f, 1f), 0.01f)
    }

    @Test
    fun borderStylesHaveTheirWidthsAndDashes() {
        assertEquals(0f, borderWidthPoints(0), 0f)
        assertEquals(0.75f, borderWidthPoints(1), 0f)
        assertEquals(1.5f, borderWidthPoints(2), 0f)
        assertEquals(2.25f, borderWidthPoints(3), 0f)
        assertEquals(2.25f, borderWidthPoints(BORDER_DOUBLE), 0f)
        assertNull(borderDashPoints(1))
        assertNull(borderDashPoints(3))
        assertNull(borderDashPoints(BORDER_DOUBLE))
        assertArrayEquals(floatArrayOf(2.25f, 0.75f), borderDashPoints(4), 0f)
        assertArrayEquals(floatArrayOf(0.75f, 0.75f), borderDashPoints(5), 0f)
        assertEquals(6, borderDashPoints(11)?.size)
    }

    @Test
    fun onlyWebAndMailAddressesLeaveTheApp() {
        assertTrue(linkOpensOutside("https://example.org/fiyat"))
        assertTrue(linkOpensOutside(" HTTP://example.org "))
        assertTrue(linkOpensOutside("mailto:muhasebe@example.org"))
        assertFalse(linkOpensOutside("https:"))
        assertFalse(linkOpensOutside("mailto:"))
        assertFalse(linkOpensOutside("javascript:alert(1)"))
        assertFalse(linkOpensOutside("file:///sdcard/x"))
        assertFalse(linkOpensOutside("intent://x#Intent;end"))
        assertFalse(linkOpensOutside("Sayfa2!A1"))
        assertFalse(linkOpensOutside("Rapor.xlsx"))
        assertFalse(linkOpensOutside("https://example.org/\nx"))
    }

    @Test
    fun sheetsMoveWithinTheWorkbookAndOneStaysVisible() {
        assertEquals(0, sheetMoveTarget(1, 3, left = true))
        assertEquals(2, sheetMoveTarget(1, 3, left = false))
        assertNull(sheetMoveTarget(0, 3, left = true))
        assertNull(sheetMoveTarget(2, 3, left = false))
        assertNull(sheetMoveTarget(5, 3, left = true))
        assertTrue(canHideSheet(0, listOf(false, false)))
        assertFalse(canHideSheet(0, listOf(false, true)))
        assertFalse(canHideSheet(1, listOf(false, true)))
        assertFalse(canHideSheet(3, listOf(false, false)))
    }

    @Test
    fun fontSizesReadTheTurkishWay() {
        assertEquals("11", fontSizeLabel(11f, turkish = true))
        assertEquals("10,5", fontSizeLabel(10.5f, turkish = true))
        assertEquals("10.5", fontSizeLabel(10.5f, turkish = false))
    }

    @Test
    fun aNewSheetTakesTheFirstFreeName() {
        val named = { n: Int -> "Sayfa$n" }
        assertEquals("Sayfa2", nextSheetName(listOf("Sayfa1"), named))
        assertEquals("Sayfa1", nextSheetName(listOf("Sheet1", "Özet"), named))
        // One in between was deleted; Excel takes "SAYFA1" for the same name.
        assertEquals("Sayfa2", nextSheetName(listOf("SAYFA1", "Sayfa3"), named))
        assertEquals("Sayfa4", nextSheetName(listOf("Sayfa3", "Sayfa1", "Sayfa2"), named))
    }

    @Test
    fun aSheetNameExcelWouldNotTakeIsExplained() {
        val names = listOf("Sayfa1", "Özet")
        assertNull(sheetNameProblem("Metraj", names, 0))
        // The sheet's own name in another case is no clash; another sheet's is.
        assertNull(sheetNameProblem("SAYFA1", names, 0))
        assertEquals(R.string.sheet_name_taken, sheetNameProblem("özet", names, 0))
        for (bad in listOf("2025/2026", "a\\b", "ne?", "[x]", "a:b", "*", "'a", "a'")) {
            assertEquals(bad, R.string.sheet_name_letters, sheetNameProblem(bad, names, 0))
        }
    }
}
