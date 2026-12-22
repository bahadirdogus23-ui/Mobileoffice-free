package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetChromeTest {
    private val threshold = 48f

    /** The bars after [moves] (finger movements, pixels) from [start]. */
    private fun after(start: SheetChrome, vararg moves: Float, pinned: Boolean = false): SheetChrome =
        moves.fold(start) { chrome, dy -> chrome.panned(dy, threshold, pinned) }

    @Test
    fun barsSlideAwayOnlyOnceTheSheetIsPannedPastTheThreshold() {
        val start = SheetChrome()
        assertTrue(start.barsShown(pinned = false))
        // Finger up 30 px: the sheet reads on, but not far enough yet.
        val little = after(start, -30f)
        assertTrue(little.barsShown(pinned = false))
        val far = after(start, -30f, -30f)
        assertTrue(far.scrolledAway)
        assertFalse(far.barsShown(pinned = false))
    }

    @Test
    fun aTurnOfDirectionStartsTheCountAgain() {
        // 40 px on, 10 back, 40 on: never 48 px in one direction.
        val chrome = after(SheetChrome(), -40f, 10f, -40f)
        assertFalse(chrome.scrolledAway)
        assertEquals(40f, chrome.travel, 0f)
    }

    @Test
    fun panningBackOrATapBringsTheBarsAgain() {
        val away = after(SheetChrome(), -60f)
        assertTrue(away.scrolledAway)
        // Reading on further keeps them away.
        assertTrue(after(away, -500f).scrolledAway)
        assertFalse(after(away, 30f, 30f).scrolledAway)
        assertTrue(away.tapped().barsShown(pinned = false))
    }

    @Test
    fun pinnedBarsStayAndForgetThePanning() {
        val away = after(SheetChrome(), -60f)
        // Typing in a cell: the bars are drawn whatever the panning did…
        assertTrue(away.barsShown(pinned = true))
        // …and panning while typing never hides them, and clears what was gathered.
        val typing = after(SheetChrome(), -500f, pinned = true)
        assertFalse(typing.scrolledAway)
        assertEquals(0f, typing.travel, 0f)
        assertEquals(SheetChrome(), away.panned(-10f, threshold, pinned = true))
    }

    @Test
    fun fullScreenShowsOnlyTheGridUntilBackOrTheToggle() {
        val full = SheetChrome().withFullScreen(true)
        assertFalse(full.barsShown(pinned = false))
        assertFalse(full.barsShown(pinned = true))
        // Panning and tapping do not leave full screen.
        assertTrue(after(full, -60f, 200f).fullScreen)
        assertTrue(full.tapped().fullScreen)
        // Back leaves it first; with it off, Back belongs to the screen (closing).
        val back = full.back()
        assertEquals(SheetChrome(), back)
        assertNull(SheetChrome().back())
        assertNull(after(SheetChrome(), -60f).back())
    }

    @Test
    fun theNameBoxTakesCellsRangesAndSheets() {
        assertEquals(CellTarget(null, 11, 1, 11, 1), parseCellTarget("B12"))
        assertEquals(CellTarget(null, 11, 1, 11, 1), parseCellTarget(" \$b\$12 "))
        // Either corner first.
        assertEquals(CellTarget(null, 0, 0, 4, 2), parseCellTarget("C5:A1"))
        assertTrue(parseCellTarget("A1:C5")!!.isRange)
        assertEquals(CellTarget("Sayfa2", 2, 1, 2, 1), parseCellTarget("Sayfa2!B3"))
        assertEquals(CellTarget("Gelir 'gider'", 0, 0, 1, 1), parseCellTarget("'Gelir ''gider'''!A1:B2"))
        // The last cell of a sheet, and Turkish letters' case is not the phone's business.
        assertEquals(CellTarget(null, 1_048_575, 16_383, 1_048_575, 16_383), parseCellTarget("xfd1048576"))
        assertEquals(CellTarget(null, 0, 8, 0, 8), parseCellTarget("i1"))
    }

    @Test
    fun theNameBoxRefusesWhatIsNotACell() {
        for (text in listOf("", "B", "12", "B0", "XFE1", "A1048577", "A1:B2:C3", "!A1", "A1 B2", "TOPLA(A1)")) {
            assertNull(text, parseCellTarget(text))
        }
    }

    private fun stats(count: Long, numeric: Long, sum: Double = 0.0) =
        SelectionStats(count, numeric, sum, if (numeric > 0) sum / numeric else null, 0.0, 0.0)

    @Test
    fun theStatusRowShowsWhatExcelsDoes() {
        // One filled cell: nothing; two: the figures.
        assertFalse(stats(1, 1, 5.0).worthShowing())
        assertTrue(stats(2, 0).worthShowing())
        // Texts only: the count; numbers: the sum on a phone, average, count and sum when wide.
        assertEquals(listOf(StatKind.COUNT), stats(3, 0).shortKinds(wide = true))
        assertEquals(listOf(StatKind.SUM), stats(3, 2, 7.0).shortKinds(wide = false))
        assertEquals(listOf(StatKind.AVERAGE, StatKind.COUNT, StatKind.SUM), stats(3, 2, 7.0).shortKinds(wide = true))
        assertEquals(listOf(StatKind.COUNT, StatKind.NUMERIC), stats(3, 0).allKinds())
        assertEquals(6, stats(3, 2, 7.0).allKinds().size)
        assertEquals(3.5, stats(3, 2, 7.0).figure(StatKind.AVERAGE), 0.0)
        assertEquals(3.0, stats(3, 2, 7.0).figure(StatKind.COUNT), 0.0)
    }

    @Test
    fun figuresAreWrittenTheWayFormulasAreTyped() {
        assertEquals("1.250,5", statNumber(1250.5, turkish = true))
        assertEquals("1,250.5", statNumber(1250.5, turkish = false))
        assertEquals("-3", statNumber(-3.0, turkish = true))
        // Floating-point noise is not shown.
        assertEquals("0.3", statNumber(0.1 + 0.2, turkish = false))
        assertEquals("0", statNumber(-1e-12 * 0, turkish = false))
        assertEquals("1E20", statNumber(1e20, turkish = false))
        assertEquals("1.234.567", statNumber(1234567.0, turkish = true))
    }
}
