package org.mobileofficefree.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test
    fun savedLooksRestoreEveryChoice() {
        for (look in ThemePreset.entries.map { it.name } + listOf(ThemeSettings.PHONE, ThemeSettings.CUSTOM)) {
            for (mode in ThemeMode.entries) {
                val profile = AppearanceProfile(look, mode, 0xFF006D72.toInt(), 0xFFF5EEBC.toInt(), 2, true, UiTypeSize.LARGE)
                assertEquals(profile, AppearanceProfile.decode(profile.encode()))
                val full = profile.copy(toolLabels = false, homeLayout = HomeLayout.GRID)
                assertEquals(full, AppearanceProfile.decode(full.encode()))
            }
        }
    }

    @Test
    fun profilesSavedBeforeToolNamesAndLayoutStillLoad() {
        val old = AppearanceProfile.decode("EGE|DARK|1|0|1|false|LARGE")
        assertEquals(AppearanceProfile("EGE", ThemeMode.DARK, 1, 0, 1, false, UiTypeSize.LARGE, true, HomeLayout.LIST), old)
        assertNull(AppearanceProfile.decode("EGE|DARK|1|0|1|false|LARGE|maybe|LIST"))
        assertNull(AppearanceProfile.decode("EGE|DARK|1|0|1|false|LARGE|true"))
    }

    @Test
    fun lookNoLongerOfferedFallsBackToIznik() {
        assertEquals(ThemePreset.IZNIK.name, ThemeSettings.savedLook("NOPE"))
        assertEquals(ThemePreset.IZNIK.name, ThemeSettings.savedLook(null))
        assertEquals(ThemePreset.SAFRAN.name, ThemeSettings.savedLook("SAFRAN"))
        assertEquals(ThemeSettings.CUSTOM, ThemeSettings.savedLook(ThemeSettings.CUSTOM))
    }

    @Test
    fun unreadableProfileDoesNotBreakOtherSavedLooks() {
        for (badRecord in listOf("", "MINT|LIGHT|1|2|9|true|STANDARD", "CUSTOM|AUTO|1|0|0|false|LARGER", "EGE|DARK|red|0|1|false|LARGER")) {
            assertNull(AppearanceProfile.decode(badRecord))
        }
    }

    @Test
    fun largerInterfaceTypeScalesLabelsAndLineHeightTogether() {
        val regular = workspaceTypography(UiTypeSize.STANDARD)
        val larger = workspaceTypography(UiTypeSize.LARGER)
        assertEquals(regular.labelSmall.fontSize * 1.25f, larger.labelSmall.fontSize)
        assertEquals(regular.bodyMedium.lineHeight * 1.25f, larger.bodyMedium.lineHeight)
    }

    @Test
    fun presetAndExtremeCustomColoursKeepTextLegible() {
        fun checkPair(text: Color, background: Color) {
            val a = text.luminance()
            val b = background.luminance()
            val ratio = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
            assertTrue("Contrast $ratio for $text on $background", ratio >= 4.5f)
        }
        val accents = ThemePreset.entries.map { Color(it.accent) } + listOf(Color.White, Color.Black, Color.Yellow)
        for (accent in accents) {
            for ((dark, black) in listOf(false to false, true to false, true to true)) {
                val scheme = softScheme(accent, dark, accent, black)
                checkPair(scheme.onPrimary, scheme.primary)
                checkPair(scheme.primary, scheme.surfaceContainerLow)
                checkPair(scheme.onPrimaryContainer, scheme.primaryContainer)
                checkPair(scheme.onSurfaceVariant, scheme.surfaceContainerHighest)
                checkPair(scheme.onSurface, scheme.surface)
                checkPair(scheme.onSurface, scheme.surfaceContainerLow)
                checkPair(scheme.onSurfaceVariant, scheme.surface)
            }
        }
    }
}
