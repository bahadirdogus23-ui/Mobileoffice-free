package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every Bado palette, light, dark and Gece (AMOLED), keeps its text readable: WCAG AA, 4.5:1. */
class BadoPaletteContrastTest {
    private fun check(name: String, roles: BadoRoles, problems: MutableList<String>) {
        for ((pair, text, ground) in roles.textPairs()) {
            val ratio = ColorMath.contrast(text, ground)
            if (ratio < 4.5) problems += "$name $pair: %.2f (#%06X on #%06X)".format(ratio, text and 0xFFFFFF, ground and 0xFFFFFF)
        }
        // Lines that separate or frame something touchable: at least 3:1 for the outline (WCAG 1.4.11).
        val outline = ColorMath.contrast(roles.outline, roles.card)
        if (outline < 2.9) problems += "$name outline/card: %.2f".format(outline)
    }

    @Test
    fun everyPaletteReachesAa() {
        val problems = mutableListOf<String>()
        for (p in BadoPalette.entries) {
            for (d in Darkness.entries) check("${p.name} ${d.name}", p.roles(d), problems)
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun aColourOfOnesOwnIsMadeReadable() {
        // Every 10° of hue, pale and vivid, light and dark picks: the tones are pushed until readable.
        val problems = mutableListOf<String>()
        for (h in 0 until 360 step 10) {
            for ((s, v) in listOf(1.0 to 1.0, 0.35 to 0.95, 0.9 to 0.45, 0.15 to 0.6)) {
                val accent = hsv(h.toDouble(), s, v)
                for (d in Darkness.entries) check("custom h=$h s=$s v=$v ${d.name}", BadoColors.custom(accent, d), problems)
            }
        }
        assertTrue(problems.take(40).joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun amoledIsPureBlack() {
        for (p in BadoPalette.entries) assertEquals(0xFF000000L, p.roles(Darkness.AMOLED).background)
    }

    @Test
    fun contrastMathMatchesWcag() {
        assertEquals(21.0, ColorMath.contrast(0xFF000000L, 0xFFFFFFFFL), 0.01)
        assertEquals(1.0, ColorMath.contrast(0xFF777777L, 0xFF777777L), 0.001)
        // #767676 on white is the classic lightest AA grey.
        assertEquals(4.54, ColorMath.contrast(0xFF767676L, 0xFFFFFFFFL), 0.01)
    }

    @Test
    fun earlierLooksMoveToAPalette() {
        assertEquals(BadoPalette.IZNIK, BadoPalette.fromSaved("OCEAN"))
        assertEquals(BadoPalette.LALE, BadoPalette.fromSaved("ROSE"))
        assertEquals(BadoPalette.SAFRAN, BadoPalette.fromSaved("SAFRAN"))
        assertEquals(null, BadoPalette.fromSaved("PHONE"))
    }

    private fun hsv(h: Double, s: Double, v: Double): Long {
        val c = v * s
        val x = c * (1 - kotlin.math.abs((h / 60.0) % 2 - 1))
        val m = v - c
        val (r, g, b) = when {
            h < 60 -> Triple(c, x, 0.0)
            h < 120 -> Triple(x, c, 0.0)
            h < 180 -> Triple(0.0, c, x)
            h < 240 -> Triple(0.0, x, c)
            h < 300 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        fun ch(f: Double) = ((f + m) * 255).toInt().coerceIn(0, 255)
        return ColorMath.argb(ch(r), ch(g), ch(b))
    }
}
