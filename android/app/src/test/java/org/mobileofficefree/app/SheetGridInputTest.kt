package org.mobileofficefree.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SheetGridInputTest {
    private val none = { _: Int -> false }

    @Test
    fun theNearestHandleWithinReachIsTaken() {
        // Start at (10, 10), end at (100, 100), fill at (90, 90).
        fun hit(x: Float, y: Float, fill: Boolean = true) =
            hitGridHandle(x, y, 10f, 10f, 100f, 100f, if (fill) 90f else null, if (fill) 90f else null, radius = 20f, fillRadius = 12f)
        assertEquals(GridHandle.START, hit(15f, 12f))
        assertEquals(GridHandle.END, hit(104f, 101f))
        assertEquals(GridHandle.FILL, hit(91f, 89f))
        // Between the fill square and the end knob: whichever is nearer.
        assertEquals(GridHandle.END, hit(97f, 97f))
        assertEquals(GridHandle.FILL, hit(93f, 93f))
        // Without a fill handle the end knob takes it.
        assertEquals(GridHandle.END, hit(91f, 89f, fill = false))
        assertNull(hit(50f, 50f))
    }

    @Test
    fun aDraggedCornerTurnsAboutTheOppositeOne() {
        val b = intArrayOf(2, 1, 5, 3)
        assertArrayEquals(intArrayOf(5, 3, 0, 0), handleDragRange(GridHandle.START, b, 0, 0))
        assertArrayEquals(intArrayOf(2, 1, 9, 4), handleDragRange(GridHandle.END, b, 9, 4))
        // Past the anchor: the range turns over, still from the anchor.
        assertArrayEquals(intArrayOf(2, 1, 0, 0), handleDragRange(GridHandle.END, b, 0, 0))
    }

    @Test
    fun theFillHandleFillsAlongTheAxisTheFingerWentFurther() {
        val src = intArrayOf(2, 1, 3, 2) // B3:C4
        assertNull(fillTarget(src, 3, 2))
        assertArrayEquals(intArrayOf(2, 1, 9, 2), fillTarget(src, 9, 3))
        assertArrayEquals(intArrayOf(2, 1, 3, 6), fillTarget(src, 4, 6))
        assertArrayEquals(intArrayOf(0, 1, 3, 2), fillTarget(src, 0, 2))
        assertArrayEquals(intArrayOf(2, 0, 3, 2), fillTarget(src, 3, 0))
        // A tie goes down, as rows are filled most.
        assertArrayEquals(intArrayOf(2, 1, 5, 2), fillTarget(src, 5, 4))
        assertEquals("B3:C10", a1Range(fillTarget(src, 9, 1)!!))
        assertEquals("A1", a1Range(intArrayOf(0, 0, 0, 0)))
    }

    @Test
    fun keysMeanWhatTheyMeanInExcel() {
        assertEquals(GridAction.Move(1, 0, extend = false, jump = false), gridKeyAction(GridKey.DOWN, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.Move(0, -1, extend = true, jump = false), gridKeyAction(GridKey.LEFT, ctrl = false, shift = true, alt = false, codePoint = 0))
        assertEquals(GridAction.Move(-1, 0, extend = true, jump = true), gridKeyAction(GridKey.UP, ctrl = true, shift = true, alt = false, codePoint = 0))
        assertEquals(GridAction.Next(0, 1), gridKeyAction(GridKey.TAB, ctrl = false, shift = false, alt = false, codePoint = 9))
        assertEquals(GridAction.Next(0, -1), gridKeyAction(GridKey.TAB, ctrl = false, shift = true, alt = false, codePoint = 9))
        assertEquals(GridAction.Next(1, 0), gridKeyAction(GridKey.ENTER, ctrl = false, shift = false, alt = false, codePoint = 13))
        assertEquals(GridAction.Next(-1, 0), gridKeyAction(GridKey.ENTER, ctrl = false, shift = true, alt = false, codePoint = 13))
        assertEquals(GridAction.Edit, gridKeyAction(GridKey.F2, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.Clear, gridKeyAction(GridKey.DELETE, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.EditEmpty, gridKeyAction(GridKey.BACKSPACE, ctrl = false, shift = false, alt = false, codePoint = 8))
        assertEquals(GridAction.Page(down = true, extend = false), gridKeyAction(GridKey.PAGE_DOWN, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.Home(sheetStart = false, extend = false), gridKeyAction(GridKey.HOME, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.Home(sheetStart = true, extend = true), gridKeyAction(GridKey.HOME, ctrl = true, shift = true, alt = false, codePoint = 0))
        assertEquals(GridAction.End(extend = false), gridKeyAction(GridKey.END, ctrl = true, shift = false, alt = false, codePoint = 0))
        assertNull(gridKeyAction(GridKey.END, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.SelectLine(row = true), gridKeyAction(GridKey.SPACE, ctrl = false, shift = true, alt = false, codePoint = ' '.code))
        assertEquals(GridAction.SelectLine(row = false), gridKeyAction(GridKey.SPACE, ctrl = true, shift = false, alt = false, codePoint = 0))
        assertEquals(GridAction.Type(" "), gridKeyAction(GridKey.SPACE, ctrl = false, shift = false, alt = false, codePoint = ' '.code))
    }

    @Test
    fun ctrlShortcutsAndTyping() {
        fun ctrl(key: GridKey, shift: Boolean = false) = gridKeyAction(key, ctrl = true, shift = shift, alt = false, codePoint = 0)
        assertEquals(GridAction.Copy, ctrl(GridKey.C))
        assertEquals(GridAction.Cut, ctrl(GridKey.X))
        assertEquals(GridAction.Paste, ctrl(GridKey.V))
        assertEquals(GridAction.Undo, ctrl(GridKey.Z))
        assertEquals(GridAction.Redo, ctrl(GridKey.Z, shift = true))
        assertEquals(GridAction.Redo, ctrl(GridKey.Y))
        assertEquals(GridAction.SelectAll, ctrl(GridKey.A))
        assertEquals(GridAction.Find, ctrl(GridKey.F))
        assertEquals(GridAction.Save, ctrl(GridKey.S))
        assertEquals(GridAction.Bold, ctrl(GridKey.B))
        assertEquals(GridAction.Italic, ctrl(GridKey.I))
        assertEquals(GridAction.Underline, ctrl(GridKey.U))
        assertNull(gridKeyAction(GridKey.OTHER, ctrl = true, shift = false, alt = false, codePoint = 'q'.code))
        // Letters, Turkish ones, digits and signs type into the cell; AltGr's @ too.
        assertEquals(GridAction.Type("ş"), gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = false, codePoint = 'ş'.code))
        assertEquals(GridAction.Type("İ"), gridKeyAction(GridKey.I, ctrl = false, shift = true, alt = false, codePoint = 'İ'.code))
        assertEquals(GridAction.Type("="), gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = false, codePoint = '='.code))
        assertEquals(GridAction.Type("@"), gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = true, codePoint = '@'.code))
        assertEquals(GridAction.Type("@"), gridKeyAction(GridKey.OTHER, ctrl = true, shift = false, alt = true, codePoint = '@'.code))
        assertEquals(GridAction.Type("😀"), gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = false, codePoint = 0x1F600))
        // Keys without a character, and control characters, do nothing.
        assertNull(gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = false, codePoint = 0))
        assertNull(gridKeyAction(GridKey.OTHER, ctrl = false, shift = false, alt = false, codePoint = 27))
        assertFalse(isTypedCharacter(0x7F))
        assertTrue(isTypedCharacter('ğ'.code))
    }

    @Test
    fun arrowsPassHiddenLinesAndMergedCells() {
        val hiddenRows = setOf(3, 4)
        val hiddenRow = { r: Int -> r in hiddenRows }
        assertEquals(5 to 0, moveCell(2, 0, 1, 0, emptyList(), hiddenRow, none))
        assertEquals(2 to 0, moveCell(5, 0, -1, 0, emptyList(), hiddenRow, none))
        // At the sheet's edge it stays.
        assertEquals(0 to 0, moveCell(0, 0, -1, 0, emptyList(), none, none))
        assertEquals(0 to 0, moveCell(0, 0, 0, -1, emptyList(), none, none))
        assertEquals(LAST_ROW to 0, moveCell(LAST_ROW, 0, 1, 0, emptyList(), none, none))
        // B2:D3 merged: entered at its first cell, left from its far edge.
        val merged = listOf(intArrayOf(1, 1, 2, 3))
        assertEquals(1 to 1, moveCell(1, 0, 0, 1, merged, none, none))
        assertEquals(1 to 4, moveCell(1, 1, 0, 1, merged, none, none))
        assertEquals(3 to 1, moveCell(1, 1, 1, 0, merged, none, none))
        assertEquals(0 to 1, moveCell(1, 1, -1, 0, merged, none, none))
        // A page at a time.
        assertEquals(20 to 0, moveCell(0, 0, 20, 0, emptyList(), none, none))
        assertEquals(0 to 0, moveCell(5, 0, -20, 0, emptyList(), none, none))
    }

    @Test
    fun stepsStayPutWhenOnlyHiddenLinesLieAhead() {
        // Rows 8, 9 and 10 (the last) hidden: down from 7 goes nowhere.
        assertEquals(7, stepLine(7, 1, 10) { it >= 8 })
        assertEquals(7, stepLine(7, 5, 10) { it >= 8 })
        assertEquals(3, stepLine(3, 0, 10) { false })
    }

    @Test
    fun shiftArrowsMoveTheEdgeTheAnchorDoesNotHold() {
        // Anchor B2, selection B2:B4: Shift+Down grows it, Shift+Up shrinks it.
        val b = intArrayOf(1, 1, 3, 1)
        assertEquals(4 to 1, extendEnd(1, 1, 3, 1, b, 1, 0, none, none))
        assertEquals(2 to 1, extendEnd(1, 1, 3, 1, b, -1, 0, none, none))
        // Anchor at the bottom (B4, selection B2:B4): Shift+Up moves the top edge.
        assertEquals(0 to 1, extendEnd(3, 1, 1, 1, b, -1, 0, none, none))
        // Sideways keeps the rows.
        assertEquals(3 to 2, extendEnd(1, 1, 3, 1, b, 0, 1, none, none))
        // Over hidden rows.
        assertEquals(6 to 1, extendEnd(1, 1, 3, 1, b, 1, 0, { it == 4 || it == 5 }, none))
        // A merged cell in the way: the edge moves from the grown selection's edge.
        val grown = selectionBox(1, 1, 1, 1, listOf(intArrayOf(1, 1, 2, 2)), wholeLine = false)
        assertArrayEquals(intArrayOf(1, 1, 2, 2), grown)
        assertEquals(3 to 1, extendEnd(1, 1, 1, 1, grown, 1, 0, none, none))
    }

    @Test
    fun selectionsGrowOverMergedCellsButNotWholeLines() {
        val merges = listOf(intArrayOf(2, 2, 4, 4), intArrayOf(4, 0, 5, 1))
        assertArrayEquals(intArrayOf(0, 0, 5, 4), selectionBox(0, 0, 2, 2, merges, wholeLine = false))
        assertArrayEquals(intArrayOf(0, 0, 2, 2), selectionBox(2, 2, 0, 0, merges, wholeLine = true))
    }

    @Test
    fun unhideReachesTheHiddenLinesBesideTheChosenOnes() {
        val hidden = setOf(3, 4, 9)
        assertEquals(2..4, unhideSpan(2, 2, 100) { it in hidden })
        assertEquals(3..5, unhideSpan(5, 5, 100) { it in hidden })
        assertEquals(2..9, unhideSpan(2, 8, 100) { it in hidden })
        assertEquals(0..0, unhideSpan(0, 0, 100) { it in hidden })
        // Hidden to the end of the sheet.
        assertEquals(7..10, unhideSpan(7, 7, 10) { it >= 8 })
    }

    @Test
    fun pagesAndZoom() {
        assertEquals(9, pageRows(500f, 50f))
        assertEquals(1, pageRows(30f, 50f))
        assertEquals(1, pageRows(500f, 0f))
        assertEquals(1f, zoomScale(100), 0.001f)
        assertEquals(1.5f, zoomScale(150), 0.001f)
        // The grid zooms between 40 % and 300 %; the file may say 10 % or 400 %.
        assertEquals(MIN_GRID_SCALE, zoomScale(10), 0.001f)
        assertEquals(MAX_GRID_SCALE, zoomScale(400), 0.001f)
        assertEquals(125, zoomPercent(1.25f))
        assertEquals(40, zoomPercent(0.4f))
        assertFalse(zoomChanged(100, 1.01f))
        assertTrue(zoomChanged(100, 1.2f))
    }

    @Test
    fun lineSizesInExcelsUnits() {
        // Excel's default column: 64 pixels, 8.43 characters; default row: 20 pixels, 15 points.
        assertEquals(8.43, widthChars(64f), 0.01)
        assertEquals(0.5, widthChars(6f), 0.001)
        assertEquals(0.0, widthChars(0f), 0.0)
        assertEquals(15.0, heightPoints(20f), 0.001)
        assertEquals("8,43", sizeText(widthChars(64f), turkish = true))
        assertEquals("15", sizeText(15.0, turkish = false))
        assertEquals("409,5", sizeText(409.5, turkish = true))
        assertEquals(12.5, parseLineSize("12,5", rows = true)!!, 0.0)
        assertEquals(12.5, parseLineSize(" 12.5 ", rows = false)!!, 0.0)
        assertEquals(409.5, parseLineSize("409,5", rows = true)!!, 0.0)
        assertNull(parseLineSize("410", rows = true))
        assertNull(parseLineSize("256", rows = false))
        assertNull(parseLineSize("-1", rows = false))
        assertNull(parseLineSize("abc", rows = false))
        assertNull(parseLineSize("", rows = false))
    }

    @Test
    fun theFieldOverACellStaysOnScreen() {
        // The cells lie between 100 and 1000. Room to spare: the field is right over its cell.
        assertEquals(300, editorStart(300, 200, 100, 1000))
        // A cell running off the right edge: the field moves left until its end shows.
        assertEquals(600, editorStart(900, 400, 100, 1000))
        // As wide as the room: it starts at the row numbers wherever the sheet is panned.
        assertEquals(100, editorStart(300, 900, 100, 1000))
        assertEquals(100, editorStart(-2500, 900, 100, 1000))
        // Panned far to the right of the cell, or far to its left: still in sight.
        assertEquals(100, editorStart(-2500, 200, 100, 1000))
        assertEquals(800, editorStart(5000, 200, 100, 1000))
        // No room at all (a tiny window): from the start, never before it.
        assertEquals(100, editorStart(300, 1200, 100, 1000))
    }
}
