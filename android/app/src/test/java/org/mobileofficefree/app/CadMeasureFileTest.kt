package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind

class CadMeasureFileTest {
    private val items = listOf(
        Measurement(1, CadMeasureKind.DISTANCE, listOf(MeasurePoint(500000.125, 4400000.5, 12.0, "Endpoint"), MeasurePoint(500010.0, 4400000.5)), "Mesafe 1", done = true),
        Measurement(
            2, CadMeasureKind.AREA, listOf(MeasurePoint(0.0, 0.0), MeasurePoint(1.0, 0.0), MeasurePoint(1.0, 1.0)), "Parsel\t\"12\"\nada", space = 1,
            hidden = true, fixedArea = 0.5, fixedPerimeter = 3.41, outlineOnly = true, done = true,
        ),
    )

    @Test
    fun measurementsRoundTripWithUnitsAndSnaps() {
        val units = MeasureUnits(drawingMeters = 0.001, length = CadLengthUnit.CENTIMETER, area = CadAreaUnit.DONUM, decimals = 3, scale = 100.0)
        val snaps = AllSnaps.copy(nearest = false, vertex = false)
        val text = MeasureFile.write(MeasureFile.Saved(items, units, snaps))
        val back = MeasureFile.read(text)!!
        assertEquals(items, back.items)
        assertEquals(units, back.units)
        assertEquals(snaps, back.snaps)
    }

    @Test
    fun damagedLinesAreSkippedAndForeignFilesRefused() {
        val text = MeasureFile.write(MeasureFile.Saved(items, MeasureUnits(), AllSnaps)).replace("m\t2\tAREA\t1", "m\tx\tAREA\t1")
        assertEquals(listOf(items[0]), MeasureFile.read(text)!!.items)
        assertNull(MeasureFile.read("0\nSECTION\n"))
    }

    @Test
    fun historyUndoesAndRedoes() {
        val h = MeasureHistory()
        h.change(items.take(1))
        h.change(items)
        assertTrue(h.undo())
        assertEquals(items.take(1), h.items)
        assertTrue(h.redo())
        assertEquals(items, h.items)
        // A drag: checkpoint, quiet steps, then one undo step back to before it.
        h.checkpoint()
        h.replaceQuietly(items.take(1))
        h.replaceQuietly(emptyList())
        assertTrue(h.undo())
        assertEquals(items, h.items)
        // A drag that changed nothing leaves no undo step.
        val steps = generateSequence { if (h.undo()) Unit else null }.count()
        assertEquals(2, steps)
        h.checkpoint()
        h.dropCheckpoint()
        assertFalse(h.canUndo)
    }

    @Test
    fun completenessFollowsTheKind() {
        assertTrue(items[0].complete)
        val chain = Measurement(3, CadMeasureKind.CHAIN, List(5) { MeasurePoint(it.toDouble(), 0.0) }, "Zincir 1")
        assertFalse(chain.complete)
        assertTrue(chain.copy(done = true).complete)
        assertTrue(Measurement(4, CadMeasureKind.ANGLE, List(3) { MeasurePoint(0.0, 0.0) }, "Açı 1").complete)
    }
}
