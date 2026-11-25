package org.mobileofficefree.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.core.view.WindowCompat

/*
 * The person's appearance choices ("Görünüm") and the theme that applies them. Every colour, shape,
 * size and typeface comes from the active look ([ActiveLook], BadoLook.kt); screens read them only
 * through MaterialTheme and [Bado] (docs/TASARIM-DILI.md).
 */

/** Light, dark, pure black (OLED, "Gece"), or as the phone is set. */
enum class ThemeMode(val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
    AMOLED(R.string.theme_amoled),
}

/** Corner style of every button, card and sheet. */
enum class CornerStyle(val label: Int) { ROUND(R.string.corners_round), MEDIUM(R.string.corners_medium), SHARP(R.string.corners_sharp) }

/** How much room controls and rows take. */
enum class UiDensity(val label: Int) { COMFORTABLE(R.string.density_comfortable), COMPACT(R.string.density_compact) }

/** How the home screen shows documents. */
enum class HomeLayout(val label: Int) { LIST(R.string.home_layout_list), GRID(R.string.home_layout_grid) }

/** The palettes' names as shown. */
val BadoPalette.label: Int
    get() = when (this) {
        BadoPalette.IZNIK -> R.string.palette_iznik
        BadoPalette.LALE -> R.string.palette_lale
        BadoPalette.KAPADOKYA -> R.string.palette_kapadokya
        BadoPalette.EGE -> R.string.palette_ege
        BadoPalette.ZEYTIN -> R.string.palette_zeytin
        BadoPalette.SAFRAN -> R.string.palette_safran
    }

/** What the person chose for the app's look ("Görünüm"), kept across launches and applied at once. */
class ThemeSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("theme", Context.MODE_PRIVATE)

    var mode by mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString(MODE, null) } ?: ThemeMode.SYSTEM)
        private set
    /** A [BadoPalette] name, [PHONE] (the phone's own colours, Android 12+) or [CUSTOM]. */
    var look by mutableStateOf<String>(
        when (val saved = prefs.getString(LOOK, null)) {
            PHONE -> PHONE
            CUSTOM -> CUSTOM
            else -> (BadoPalette.fromSaved(saved) ?: BadoPalette.DEFAULT).name
        },
    )
        private set
    /** The colour of "Kendi rengin", ARGB. */
    var customAccent by mutableIntStateOf(prefs.getInt(CUSTOM_ACCENT, 0xFF1D4E9E.toInt()))
        private set
    var corners by mutableStateOf(
        CornerStyle.entries.firstOrNull { it.name == prefs.getString(CORNERS, null) }
            // Earlier versions kept a roundness number: 0 sharp, 1 soft, 2 round.
            ?: when (prefs.getInt(ROUNDNESS, 1)) { 0 -> CornerStyle.SHARP; 2 -> CornerStyle.ROUND; else -> CornerStyle.MEDIUM },
    )
        private set
    var density by mutableStateOf(UiDensity.entries.firstOrNull { it.name == prefs.getString(DENSITY, null) } ?: UiDensity.COMFORTABLE)
        private set
    /** Names under the tool bar's symbols (screen readers say them either way). */
    var toolLabels by mutableStateOf(prefs.getBoolean(TOOL_LABELS, true))
        private set
    var homeLayout by mutableStateOf(HomeLayout.entries.firstOrNull { it.name == prefs.getString(HOME_LAYOUT, null) } ?: HomeLayout.LIST)
        private set
    /** The app's text size, times the phone's own (0.85…1.3). */
    var textScale by mutableFloatStateOf(prefs.getFloat(TEXT_SCALE, 1f).coerceIn(MIN_SCALE, MAX_SCALE))
        private set

    val palette: BadoPalette get() = BadoPalette.fromSaved(look) ?: BadoPalette.DEFAULT

    fun updateMode(m: ThemeMode) { mode = m; prefs.edit { putString(MODE, m.name) } }
    fun updateLook(l: String) { look = l; prefs.edit { putString(LOOK, l) } }
    fun updateCustomAccent(c: Int) { customAccent = c; look = CUSTOM; prefs.edit { putInt(CUSTOM_ACCENT, c).putString(LOOK, CUSTOM) } }
    fun updateCorners(c: CornerStyle) { corners = c; prefs.edit { putString(CORNERS, c.name) } }
    fun updateDensity(d: UiDensity) { density = d; prefs.edit { putString(DENSITY, d.name) } }
    fun updateToolLabels(on: Boolean) { toolLabels = on; prefs.edit { putBoolean(TOOL_LABELS, on) } }
    fun updateHomeLayout(l: HomeLayout) { homeLayout = l; prefs.edit { putString(HOME_LAYOUT, l.name) } }
    fun updateTextScale(s: Float) { textScale = s.coerceIn(MIN_SCALE, MAX_SCALE); prefs.edit { putFloat(TEXT_SCALE, textScale) } }

    /** Back to the defaults: İznik, as the phone is set, medium corners, comfortable, labels, list, 100 %. */
    fun reset() {
        prefs.edit { clear() }
        mode = ThemeMode.SYSTEM
        look = BadoPalette.DEFAULT.name
        corners = CornerStyle.MEDIUM
        density = UiDensity.COMFORTABLE
        toolLabels = true
        homeLayout = HomeLayout.LIST
        textScale = 1f
    }

    companion object {
        const val PHONE = "PHONE"
        const val CUSTOM = "CUSTOM"
        const val MIN_SCALE = 0.85f
        const val MAX_SCALE = 1.3f
        private const val MODE = "mode"
        private const val LOOK = "look"
        private const val CUSTOM_ACCENT = "custom_accent"
        private const val ROUNDNESS = "roundness"
        private const val CORNERS = "corners"
        private const val DENSITY = "density"
        private const val TOOL_LABELS = "tool_labels"
        private const val HOME_LAYOUT = "home_layout"
        private const val TEXT_SCALE = "text_scale"

        @Volatile private var instance: ThemeSettings? = null
        fun get(context: Context): ThemeSettings = instance ?: synchronized(this) { instance ?: ThemeSettings(context).also { instance = it } }
    }
}

/** Choices that are not shapes or colours. */
@Immutable
class BadoOptions(val toolLabels: Boolean, val homeGrid: Boolean, val dark: Boolean)

val LocalBadoShapes = staticCompositionLocalOf { ActiveLook.shapes(CornerStyle.MEDIUM) }
val LocalBadoSpacing = staticCompositionLocalOf { ActiveLook.spacing(UiDensity.COMFORTABLE) }
val LocalBadoOptions = staticCompositionLocalOf { BadoOptions(toolLabels = true, homeGrid = false, dark = false) }

/** The Bado tokens of the current screen. */
object Bado {
    val shapes: BadoShapes @Composable get() = LocalBadoShapes.current
    val spacing: BadoSpacing @Composable get() = LocalBadoSpacing.current
    val options: BadoOptions @Composable get() = LocalBadoOptions.current
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
fun MobileOfficeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ThemeSettings.get(context) }
    val systemDark = isSystemInDarkTheme()
    val darkness = when (settings.mode) {
        ThemeMode.SYSTEM -> if (systemDark) Darkness.DARK else Darkness.LIGHT
        ThemeMode.LIGHT -> Darkness.LIGHT
        ThemeMode.DARK -> Darkness.DARK
        ThemeMode.AMOLED -> Darkness.AMOLED
    }
    val dark = darkness != Darkness.LIGHT
    val colors = remember(settings.look, settings.customAccent, darkness) { ActiveLook.colorScheme(context, settings.look, settings.customAccent, darkness) }
    val shapes = remember(settings.corners) { ActiveLook.shapes(settings.corners) }
    val materialShapes = remember(settings.corners) { ActiveLook.materialShapes(settings.corners) }
    val spacing = remember(settings.density) { ActiveLook.spacing(settings.density) }
    val typography = remember(settings.textScale) { ActiveLook.typography(settings.textScale) }
    val options = remember(settings.toolLabels, settings.homeLayout, dark) { BadoOptions(settings.toolLabels, settings.homeLayout == HomeLayout.GRID, dark) }
    // The status and navigation bar symbols follow the app's darkness, not only the phone's.
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            context.activity()?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalBadoShapes provides shapes,
        LocalBadoSpacing provides spacing,
        LocalBadoOptions provides options,
    ) {
        MaterialTheme(colorScheme = colors, shapes = materialShapes, typography = typography, content = content)
    }
}
