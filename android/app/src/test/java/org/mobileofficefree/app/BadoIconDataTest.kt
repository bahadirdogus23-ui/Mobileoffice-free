package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Bado icons: every path reads, stays on the 24-unit grid with its margin, names are unique. */
class BadoIconDataTest {
    @Test
    fun everyIconReadsAndStaysOnTheGrid() {
        val problems = mutableListOf<String>()
        for (spec in BadoIconData.all) {
            assertTrue("${spec.name} draws nothing", spec.strokes.isNotEmpty() || spec.fills.isNotEmpty())
            for (d in listOf(spec.strokes, spec.fills).filter { it.isNotEmpty() }) {
                val ops = runCatching { SvgPath.parse(d) }.getOrElse { problems += "${spec.name}: ${it.message}"; continue }
                if (ops.firstOrNull() !is SvgPath.Op.Move) problems += "${spec.name}: does not start with a move"
                for (op in ops) {
                    val points = when (op) {
                        is SvgPath.Op.Move -> listOf(op.x to op.y)
                        is SvgPath.Op.Line -> listOf(op.x to op.y)
                        is SvgPath.Op.Cubic -> listOf(op.x to op.y)
                        is SvgPath.Op.Arc -> listOf(op.x to op.y)
                        SvgPath.Op.Close -> emptyList()
                    }
                    for ((x, y) in points) {
                        // End points inside 1.5..22.5: with the 1.8 stroke, nothing touches the edge.
                        if (x !in 1.5f..22.5f || y !in 1.5f..22.5f) problems += "${spec.name}: point ($x, $y) off the grid"
                    }
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun namesAreUnique() {
        val names = BadoIconData.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun relativeCommandsBecomeAbsolute() {
        val ops = SvgPath.parse("M4 5h2v3l1 1a2 2 0 0 1 2 2z")
        assertEquals(
            listOf(
                SvgPath.Op.Move(4f, 5f), SvgPath.Op.Line(6f, 5f), SvgPath.Op.Line(6f, 8f), SvgPath.Op.Line(7f, 9f),
                SvgPath.Op.Arc(2f, 2f, 0f, large = false, sweep = true, x = 9f, y = 11f), SvgPath.Op.Close,
            ),
            ops,
        )
    }

    @Test
    fun smoothCurvesMirrorTheLastControl() {
        val ops = SvgPath.parse("M2 12C4 8 8 8 10 12S16 16 18 12")
        assertEquals(SvgPath.Op.Cubic(12f, 16f, 16f, 16f, 18f, 12f), ops[2])
    }
}
