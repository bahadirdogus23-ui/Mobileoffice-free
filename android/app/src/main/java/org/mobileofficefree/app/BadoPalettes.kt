package org.mobileofficefree.app

import kotlin.math.floor
import kotlin.math.pow

/*
 * The colours of the Bado design language (docs/TASARIM-DILI.md), as plain ARGB numbers: no
 * Android or Compose types here, so the JVM tests check every palette's contrast
 * (BadoPaletteContrastTest). Theme.kt turns them into a Material colour scheme.
 */

/** sRGB colour arithmetic on 0xAARRGGBB numbers. */
object ColorMath {
    private fun ch(c: Long, shift: Int): Int = ((c shr shift) and 0xFF).toInt()

    fun argb(r: Int, g: Int, b: Int): Long = 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()

    /** [a] moved toward [b] by [t] (0..1), channel by channel in sRGB, rounded half up. */
    fun mix(a: Long, b: Long, t: Double): Long {
        fun one(shift: Int): Int {
            val x = ch(a, shift)
            val y = ch(b, shift)
            return floor(x + (y - x) * t + 0.5).toInt().coerceIn(0, 255)
        }
        return argb(one(16), one(8), one(0))
    }

    /** WCAG 2 relative luminance. */
    fun luminance(c: Long): Double {
        fun lin(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(ch(c, 16)) + 0.7152 * lin(ch(c, 8)) + 0.0722 * lin(ch(c, 0))
    }

    /** WCAG 2 contrast ratio, 1..21. */
    fun contrast(a: Long, b: Long): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    /** [c] darkened (toward black) or lightened (toward white) in small steps until it reaches [ratio] against every one of [on]. */
    fun ensureContrast(c: Long, on: List<Long>, ratio: Double, darken: Boolean): Long {
        var x = c
        var step = 0
        while (on.any { contrast(x, it) < ratio } && step < 40) {
            step++
            x = mix(c, if (darken) 0xFF000000L else 0xFFFFFFFFL, step / 40.0)
        }
        return x
    }
}

/** How dark the app is drawn: light, dark grey, or pure black for OLED screens ("Gece"). */
enum class Darkness { LIGHT, DARK, AMOLED }

/**
 * Every colour a screen uses, by role. Text roles (`on…`, [primary] as link and text-button colour,
 * [error]) reach WCAG AA (4.5:1) against the backgrounds they are drawn on.
 */
class BadoRoles(
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    /** The screen behind everything. */
    val background: Long,
    val onBackground: Long,
    /** Cards, list groups, menus, dialogs. */
    val card: Long,
    /** Tool bars and the bars at the screen's edges. */
    val bar: Long,
    /** Search pill, segmented track, inactive chips. */
    val surfaceVariant: Long,
    val onSurfaceVariant: Long,
    /** Raised parts on a card (the chosen segment, a menu). */
    val high: Long,
    /** The strongest neutral fill (pressed tracks, the slider's rail). */
    val highest: Long,
    val outline: Long,
    val outlineVariant: Long,
    val error: Long,
    val onError: Long,
) {
    /** Text drawn on [background]; the same on cards and bars. */
    val onSurface: Long get() = onBackground

    /** Text/background pairs that must reach 4.5:1, with names for test messages. */
    fun textPairs(): List<Triple<String, Long, Long>> {
        val grounds = listOf("background" to background, "card" to card, "bar" to bar, "surfaceVariant" to surfaceVariant, "high" to high)
        return buildList {
            for ((n, g) in grounds + ("highest" to highest)) add(Triple("onSurface/$n", onSurface, g))
            for ((n, g) in grounds) add(Triple("onSurfaceVariant/$n", onSurfaceVariant, g))
            for ((n, g) in grounds) add(Triple("primary/$n", primary, g))
            add(Triple("error/background", error, background))
            add(Triple("error/card", error, card))
            add(Triple("onPrimary/primary", onPrimary, primary))
            add(Triple("onPrimaryContainer/primaryContainer", onPrimaryContainer, primaryContainer))
            add(Triple("onSecondary/secondary", onSecondary, secondary))
            add(Triple("onSecondaryContainer/secondaryContainer", onSecondaryContainer, secondaryContainer))
            add(Triple("onTertiary/tertiary", onTertiary, tertiary))
            add(Triple("onError/error", onError, error))
            add(Triple("onSurface/primaryContainer", onSurface, primaryContainer))
            add(Triple("onSurface/secondaryContainer", onSurface, secondaryContainer))
        }
    }
}

/**
 * The ready-made palettes, each named after a Turkish place, flower or spice: a main colour for
 * what can be touched, a second one beside it, an accent, and the tint of the "paper" behind. The
 * dark variants use lighter tones of the same hues.
 */
enum class BadoPalette(
    val lightPrimary: Long,
    val lightSecondary: Long,
    val lightTertiary: Long,
    val paper: Long,
    val darkPrimary: Long,
    val darkSecondary: Long,
    val darkTertiary: Long,
) {
    /** Iznik tiles: cobalt blue and turquoise, with the tiles' coral red. */
    IZNIK(0xFF1D4E9E, 0xFF0E7C80, 0xFFB7372B, 0xFFF3F5F9, 0xFF9EBDF5, 0xFF6FD3CF, 0xFFF29A8E),
    /** Tulip: tulip red with leaf green. */
    LALE(0xFFB3203A, 0xFF2F6B45, 0xFF8A4B9C, 0xFFFAF4F3, 0xFFFF9AA6, 0xFF8FD1A6, 0xFFD9A5E6),
    /** Cappadocia: roof-tile terracotta and tuff stone, a balloon-sky blue. */
    KAPADOKYA(0xFFA2471F, 0xFF6E5A3F, 0xFF2F6C8F, 0xFFF8F2EB, 0xFFF4A882, 0xFFD8C29E, 0xFF94C6E6),
    /** Aegean: sea green and deep sea blue, a sunset orange. */
    EGE(0xFF0B6E62, 0xFF1F5C99, 0xFFA35A1B, 0xFFF0F6F5, 0xFF7DD8C8, 0xFF9CC4F2, 0xFFF1B47E),
    /** Olive: olive green and olive wood. */
    ZEYTIN(0xFF55631A, 0xFF7A5634, 0xFF3F6A6A, 0xFFF5F5EC, 0xFFC5D47F, 0xFFDDB892, 0xFF9ED0CF),
    /** Saffron: deep saffron gold and sumac red. */
    SAFRAN(0xFF955400, 0xFF8C2A47, 0xFF2E6B5E, 0xFFFBF5EA, 0xFFFFC56B, 0xFFF2A1B6, 0xFF8FD4C2),
    ;

    fun roles(darkness: Darkness): BadoRoles =
        if (darkness == Darkness.LIGHT) {
            BadoColors.light(lightPrimary, lightSecondary, lightTertiary, paper)
        } else {
            BadoColors.dark(lightPrimary, darkPrimary, darkSecondary, darkTertiary, darkness == Darkness.AMOLED)
        }

    companion object {
        val DEFAULT = IZNIK

        /** A saved name, including the looks of earlier versions (Ocean, Mint…), as a palette. */
        fun fromSaved(name: String?): BadoPalette? = entries.firstOrNull { it.name == name } ?: when (name) {
            "OCEAN", "LAVENDER", "GRAPHITE" -> IZNIK
            "MINT" -> EGE
            "CORAL", "ROSE" -> LALE
            "SUNSET" -> SAFRAN
            "FOREST" -> ZEYTIN
            else -> null
        }
    }
}

/** How the roles are made from a palette's few colours. */
object BadoColors {
    private const val WHITE = 0xFFFFFFFFL
    private const val BLACK = 0xFF000000L
    private const val INK_LIGHT = 0xFF15171CL
    private const val INK_DARK = 0xFFECEEF2L
    private const val ERROR_LIGHT = 0xFFB3261EL
    private const val ERROR_DARK = 0xFFFFB4ABL
    private const val ON_ERROR_DARK = 0xFF690005L

    private fun mix(a: Long, b: Long, t: Double) = ColorMath.mix(a, b, t)

    fun light(primary: Long, secondary: Long, tertiary: Long, paper: Long): BadoRoles {
        val ink = mix(INK_LIGHT, primary, 0.12)
        fun on(c: Long) = if (ColorMath.contrast(WHITE, c) >= 4.5) WHITE else ink
        return BadoRoles(
            primary = primary,
            onPrimary = on(primary),
            primaryContainer = mix(primary, WHITE, 0.86),
            onPrimaryContainer = mix(primary, BLACK, 0.45),
            secondary = secondary,
            onSecondary = on(secondary),
            secondaryContainer = mix(secondary, WHITE, 0.86),
            onSecondaryContainer = mix(secondary, BLACK, 0.5),
            tertiary = tertiary,
            onTertiary = on(tertiary),
            background = paper,
            onBackground = ink,
            card = mix(paper, WHITE, 0.75),
            bar = mix(mix(paper, WHITE, 0.55), primary, 0.03),
            surfaceVariant = mix(paper, ink, 0.07),
            onSurfaceVariant = mix(ink, paper, 0.30),
            high = mix(paper, WHITE, 0.92),
            highest = mix(paper, ink, 0.1),
            outline = mix(ink, paper, 0.5),
            outlineVariant = mix(ink, paper, 0.85),
            error = ERROR_LIGHT,
            onError = WHITE,
        )
    }

    /** [hue] is the light primary, which tints the dark greys a little. */
    fun dark(hue: Long, primary: Long, secondary: Long, tertiary: Long, amoled: Boolean): BadoRoles {
        val base = if (amoled) BLACK else mix(0xFF101114L, hue, 0.07)
        val ink = mix(INK_DARK, primary, 0.06)
        return BadoRoles(
            primary = primary,
            onPrimary = mix(primary, BLACK, 0.78),
            primaryContainer = mix(hue, BLACK, 0.45),
            onPrimaryContainer = mix(primary, WHITE, 0.55),
            secondary = secondary,
            onSecondary = mix(secondary, BLACK, 0.78),
            secondaryContainer = mix(secondary, BLACK, 0.7),
            onSecondaryContainer = mix(secondary, WHITE, 0.6),
            tertiary = tertiary,
            onTertiary = mix(tertiary, BLACK, 0.78),
            background = base,
            onBackground = ink,
            card = if (amoled) mix(0xFF0E0E10L, hue, 0.05) else mix(0xFF1B1C20L, hue, 0.08),
            bar = if (amoled) BLACK else mix(0xFF1A1B1FL, hue, 0.09),
            surfaceVariant = if (amoled) mix(0xFF1F2023L, hue, 0.08) else mix(0xFF2C2E33L, hue, 0.1),
            onSurfaceVariant = mix(ink, base, 0.3),
            high = if (amoled) mix(0xFF1A1A1DL, hue, 0.06) else mix(0xFF26282DL, hue, 0.09),
            highest = if (amoled) mix(0xFF2A2B2FL, hue, 0.08) else mix(0xFF36383EL, hue, 0.1),
            outline = mix(ink, base, 0.55),
            outlineVariant = mix(ink, base, 0.82),
            error = ERROR_DARK,
            onError = ON_ERROR_DARK,
        )
    }

    /**
     * A palette from one colour the person picked ("Kendi rengin"): its tones are pushed darker
     * (light) or lighter (dark) until text in them is readable, whatever was picked.
     */
    fun custom(accent: Long, darkness: Darkness): BadoRoles {
        val paper = mix(0xFFF6F6F7L, accent, 0.04)
        val lightGrounds = light(accent, accent, accent, paper).let { listOf(it.background, it.card, it.bar, it.surfaceVariant, it.high) }
        val lightPrimary = ColorMath.ensureContrast(accent, lightGrounds + WHITE, 5.0, darken = true)
        // The second colour: the same hue, darker; the accent: its complement's direction (toward the ink).
        val secondary = ColorMath.ensureContrast(mix(lightPrimary, 0xFF3A3F4AL, 0.45), lightGrounds + WHITE, 5.0, darken = true)
        val tertiary = ColorMath.ensureContrast(mix(lightPrimary, 0xFFB7372BL, 0.5), lightGrounds + WHITE, 5.0, darken = true)
        if (darkness == Darkness.LIGHT) return light(lightPrimary, secondary, tertiary, paper)
        val darkGrounds = dark(lightPrimary, accent, accent, accent, darkness == Darkness.AMOLED).let { listOf(it.background, it.card, it.bar, it.surfaceVariant, it.high) }
        val darkPrimary = ColorMath.ensureContrast(mix(accent, WHITE, 0.35), darkGrounds, 5.5, darken = false)
        val darkSecondary = ColorMath.ensureContrast(mix(darkPrimary, 0xFFC9CED8L, 0.45), darkGrounds, 5.5, darken = false)
        val darkTertiary = ColorMath.ensureContrast(mix(darkPrimary, 0xFFF29A8EL, 0.5), darkGrounds, 5.5, darken = false)
        return dark(lightPrimary, darkPrimary, darkSecondary, darkTertiary, darkness == Darkness.AMOLED)
    }
}
