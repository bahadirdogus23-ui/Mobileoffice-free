package org.mobileofficefree.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.edit
import androidx.core.view.WindowCompat

/*
 * The person's appearance choices ("Görünüm") and the theme that applies them. Every colour, shape,
 * size and typeface comes from the active look ([ActiveLook], BadoLook.kt); screens read them only
 * through MaterialTheme and [Bado] (docs/TASARIM-DILI.md).
 */

/** Light, dark, pure black (AMOLED), or as the phone is set. */
enum class ThemeMode(val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
    AMOLED(R.string.theme_amoled),
}

/** The ready-made looks: a lively accent each, on soft grouped backgrounds. The first seven are Bado's own. */
enum class ThemePreset(val label: Int, val accent: Long) {
    IZNIK(R.string.theme_iznik, 0xFF235A89),
    LALE(R.string.theme_lale, 0xFFAB344E),
    KAPADOKYA(R.string.theme_kapadokya, 0xFF965239),
    EGE(R.string.theme_ege, 0xFF006D72),
    ZEYTIN(R.string.theme_zeytin, 0xFF596C38),
    SAFRAN(R.string.theme_safran, 0xFF97631A),
    GECE(R.string.theme_gece, 0xFF554B86),
    OCEAN(R.string.theme_ocean, 0xFF0A84FF),
    MINT(R.string.theme_mint, 0xFF00C7A3),
    LAVENDER(R.string.theme_lavender, 0xFF7D6BFF),
    CORAL(R.string.theme_coral, 0xFFFF6F61),
    SUNSET(R.string.theme_sunset, 0xFFFF9F0A),
    ROSE(R.string.theme_rose, 0xFFFF375F),
    FOREST(R.string.theme_forest, 0xFF34A853),
    GRAPHITE(R.string.theme_graphite, 0xFF5E6B7A),
}

/** How the home screen shows documents. */
enum class HomeLayout(val label: Int) { LIST(R.string.home_layout_list), GRID(R.string.home_layout_grid) }

/** What the person chose for the app's look ("Görünüm"), kept across launches and applied at once. */
class ThemeSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("theme", Context.MODE_PRIVATE)

    var mode by mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString(MODE, null) } ?: ThemeMode.SYSTEM)
        private set
    /** A preset's name, [PHONE] (the phone's own colours, Android 12+) or [CUSTOM]. */
    var look by mutableStateOf(savedLook(prefs.getString(LOOK, null)))
        private set
    /** The accent of the custom look, ARGB. */
    var customAccent by mutableIntStateOf(prefs.getInt(CUSTOM_ACCENT, 0xFF0A84FF.toInt()))
        private set
    /** The custom look's background tint, ARGB; 0 = neutral. */
    var customTint by mutableIntStateOf(prefs.getInt(CUSTOM_TINT, 0))
        private set
    /** Corner roundness: 0 square-ish, 1 soft, 2 round. */
    var roundness by mutableIntStateOf(savedRoundness())
        private set

    var typeSize by mutableStateOf(UiTypeSize.entries.firstOrNull { it.name == prefs.getString(TYPE_SIZE, null) } ?: UiTypeSize.STANDARD)
        private set

    /** Tighter rows and tool bars (touch targets stay at least 48 dp). */
    var compact by mutableStateOf(prefs.getBoolean(COMPACT, prefs.getString(DENSITY, null) == "COMPACT"))
        private set

    /** Names under the tool bar's symbols (screen readers say them either way). */
    var toolLabels by mutableStateOf(prefs.getBoolean(TOOL_LABELS, true))
        private set

    var homeLayout by mutableStateOf(HomeLayout.entries.firstOrNull { it.name == prefs.getString(HOME_LAYOUT, null) } ?: HomeLayout.LIST)
        private set

    private val app = context.applicationContext

    /** The saved looks ("Temalarım"): their file is read only when first shown, not at startup. */
    private val saved by lazy { app.getSharedPreferences("appearance_profiles", Context.MODE_PRIVATE) }
    private val savedProfiles by lazy {
        mutableStateOf(
            saved.all.mapNotNull { (name, value) -> (value as? String)?.let(AppearanceProfile::decode)?.let { name to it } }.toMap(),
        )
    }
    internal var profiles: Map<String, AppearanceProfile>
        get() = savedProfiles.value
        private set(value) {
            savedProfiles.value = value
        }

    internal fun currentProfile() = AppearanceProfile(look, mode, customAccent, customTint, roundness, compact, typeSize, toolLabels, homeLayout)

    internal fun saveProfile(name: String) {
        val key = name.trim()
        if (key.isEmpty() || key in profiles) return
        val profile = currentProfile()
        saved.edit { putString(key, profile.encode()) }
        profiles = profiles + (key to profile)
    }

    internal fun removeProfile(name: String) {
        saved.edit { remove(name) }
        profiles = profiles - name
    }

    internal fun applyProfile(profile: AppearanceProfile) {
        look = profile.look
        mode = profile.mode
        customAccent = profile.accent
        customTint = profile.tint
        roundness = profile.roundness
        compact = profile.compact
        typeSize = profile.typeSize
        toolLabels = profile.toolLabels
        homeLayout = profile.homeLayout
        prefs.edit {
            putString(LOOK, look)
            putString(MODE, mode.name)
            putInt(CUSTOM_ACCENT, customAccent)
            putInt(CUSTOM_TINT, customTint)
            putInt(ROUNDNESS, roundness)
            putBoolean(COMPACT, compact)
            putString(TYPE_SIZE, typeSize.name)
            putBoolean(TOOL_LABELS, toolLabels)
            putString(HOME_LAYOUT, homeLayout.name)
        }
    }

    fun updateTypeSize(size: UiTypeSize) { typeSize = size; prefs.edit { putString(TYPE_SIZE, size.name) } }
    fun updateCompact(value: Boolean) { compact = value; prefs.edit { putBoolean(COMPACT, value) } }
    fun updateMode(m: ThemeMode) { mode = m; prefs.edit { putString(MODE, m.name) } }
    fun updateLook(l: String) { look = l; prefs.edit { putString(LOOK, l) } }
    fun updateCustomAccent(c: Int) {
        customAccent = c
        if (customTint != 0) customTint = c
        look = CUSTOM
        prefs.edit { putInt(CUSTOM_ACCENT, c).putInt(CUSTOM_TINT, customTint).putString(LOOK, CUSTOM) }
    }
    fun updateCustomTint(c: Int) { customTint = c; look = CUSTOM; prefs.edit { putInt(CUSTOM_TINT, c).putString(LOOK, CUSTOM) } }
    fun updateRoundness(r: Int) { roundness = r.coerceIn(0, 2); prefs.edit { putInt(ROUNDNESS, roundness) } }
    fun updateToolLabels(on: Boolean) { toolLabels = on; prefs.edit { putBoolean(TOOL_LABELS, on) } }
    fun updateHomeLayout(l: HomeLayout) { homeLayout = l; prefs.edit { putString(HOME_LAYOUT, l.name) } }

    /** Earlier builds kept a corner style name; older ones the same 0…2 number. */
    private fun savedRoundness(): Int = when (prefs.getString(CORNERS, null)) {
        "SHARP" -> 0
        "MEDIUM" -> 1
        "ROUND" -> 2
        else -> prefs.getInt(ROUNDNESS, 1).coerceIn(0, 2)
    }

    companion object {
        const val PHONE = "PHONE"
        const val CUSTOM = "CUSTOM"
        private const val MODE = "mode"
        private const val LOOK = "look"
        private const val CUSTOM_ACCENT = "custom_accent"
        private const val CUSTOM_TINT = "custom_tint"
        private const val TYPE_SIZE = "type_size"
        private const val COMPACT = "compact"
        private const val ROUNDNESS = "roundness"
        private const val TOOL_LABELS = "tool_labels"
        private const val HOME_LAYOUT = "home_layout"
        // Keys of earlier builds, read once so a saved choice carries over.
        private const val CORNERS = "corners"
        private const val DENSITY = "density"

        /** A saved look that is no longer offered falls back to İznik. */
        internal fun savedLook(saved: String?): String =
            saved?.takeIf { s -> s == PHONE || s == CUSTOM || ThemePreset.entries.any { it.name == s } } ?: ThemePreset.IZNIK.name

        @Volatile private var instance: ThemeSettings? = null
        fun get(context: Context): ThemeSettings = instance ?: synchronized(this) { instance ?: ThemeSettings(context).also { instance = it } }
    }
}

/** Choices that are not shapes or colours. */
@Immutable
class BadoOptions(val toolLabels: Boolean, val homeGrid: Boolean, val dark: Boolean)

val LocalBadoShapes = staticCompositionLocalOf { ActiveLook.shapes(1) }
val LocalBadoSpacing = staticCompositionLocalOf { ActiveLook.spacing(compact = false) }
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
    val colors = remember(settings.look, settings.customAccent, settings.customTint, darkness) {
        ActiveLook.colorScheme(context, settings.look, settings.customAccent, settings.customTint, darkness)
    }
    val shapes = remember(settings.roundness) { ActiveLook.shapes(settings.roundness) }
    val materialShapes = remember(settings.roundness) { ActiveLook.materialShapes(settings.roundness) }
    val spacing = remember(settings.compact) { ActiveLook.spacing(settings.compact) }
    val typography = remember(settings.typeSize) { ActiveLook.typography(settings.typeSize) }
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
