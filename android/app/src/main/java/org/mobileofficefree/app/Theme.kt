package org.mobileofficefree.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit

/** Light, dark, or as the phone is set. */
enum class ThemeMode(val label: Int) { SYSTEM(R.string.theme_system), LIGHT(R.string.theme_light), DARK(R.string.theme_dark) }

/** The ready-made looks: a lively accent each, on soft grouped backgrounds. */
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

/** What the person chose for the app's look, kept across launches. */
class ThemeSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("theme", Context.MODE_PRIVATE)

    var mode by mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString(MODE, null) } ?: ThemeMode.SYSTEM)
        private set
    /** A preset's name, [PHONE] (the phone's own colours, Android 12+) or [CUSTOM]. */
    var look by mutableStateOf(prefs.getString(LOOK, null) ?: ThemePreset.IZNIK.name)
        private set
    /** The accent of the custom look, ARGB. */
    var customAccent by mutableIntStateOf(prefs.getInt(CUSTOM_ACCENT, 0xFF0A84FF.toInt()))
        private set
    /** The custom look's background tint, ARGB; 0 = neutral. */
    var customTint by mutableIntStateOf(prefs.getInt(CUSTOM_TINT, 0))
        private set
    /** Corner roundness: 0 square-ish, 1 soft, 2 round. */
    var roundness by mutableIntStateOf(prefs.getInt(ROUNDNESS, 1))
        private set

    var typeSize by mutableStateOf(UiTypeSize.entries.firstOrNull { it.name == prefs.getString(TYPE_SIZE, null) } ?: UiTypeSize.STANDARD)
        private set

    var compact by mutableStateOf(prefs.getBoolean(COMPACT, false))
        private set

    private val saved = context.applicationContext.getSharedPreferences("appearance_profiles", Context.MODE_PRIVATE)
    internal var profiles by mutableStateOf(saved.all.mapNotNull { (name, value) ->
        (value as? String)?.let(AppearanceProfile::decode)?.let { name to it }
    }.toMap())
        private set

    internal fun currentProfile() = AppearanceProfile(look, mode, customAccent, customTint, roundness, compact, typeSize)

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
        prefs.edit {
            putString(LOOK, look)
            putString(MODE, mode.name)
            putInt(CUSTOM_ACCENT, customAccent)
            putInt(CUSTOM_TINT, customTint)
            putInt(ROUNDNESS, roundness)
            putBoolean(COMPACT, compact)
            putString(TYPE_SIZE, typeSize.name)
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

        @Volatile private var instance: ThemeSettings? = null
        fun get(context: Context): ThemeSettings = instance ?: synchronized(this) { instance ?: ThemeSettings(context).also { instance = it } }
    }
}

/** Lift or deepen ink just enough to remain legible on the given paper colour. */
internal fun readableInk(ink: Color, paper: Color): Color {
    val paperLight = paper.luminance()
    fun contrast(c: Color): Float {
        val light = c.luminance()
        return (maxOf(light, paperLight) + 0.05f) / (minOf(light, paperLight) + 0.05f)
    }
    if (contrast(ink) >= 4.5f) return ink
    val end = if (contrast(Color.White) > contrast(Color.Black)) Color.White else Color.Black
    var low = 0f
    var high = 1f
    repeat(8) {
        val mid = (low + high) / 2
        if (contrast(lerp(ink, end, mid)) >= 4.5f) high = mid else low = mid
    }
    return lerp(ink, end, high)
}

fun softScheme(accent: Color, dark: Boolean, tint: Color? = null): ColorScheme {
    fun paper(light: Long, night: Long, amount: Float): Color {
        val base = Color(if (dark) night else light)
        return tint?.let { lerp(base, it, amount) } ?: base
    }
    val desk = paper(0xFFF6F4EF, 0xFF15191B, 0.055f)
    val sheet = paper(0xFFFFFEFA, 0xFF202628, 0.025f)
    val raised = paper(0xFFEBE9E1, 0xFF333B3F, 0.07f)
    val text = if (dark) Color(0xFFF6F3EB) else Color(0xFF20292D)
    val primary = readableInk(accent, raised)
    val wash = lerp(sheet, accent, if (dark) 0.28f else 0.14f)
    val inkOnWash = readableInk(primary, wash)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = primary, onPrimary = readableInk(sheet, primary),
        primaryContainer = wash, onPrimaryContainer = inkOnWash, surfaceTint = primary,
        secondary = readableInk(lerp(accent, text, 0.55f), raised),
        onSecondary = if (dark) Color.Black else Color.White,
        secondaryContainer = wash, onSecondaryContainer = inkOnWash,
        tertiary = primary, onTertiary = readableInk(sheet, primary),
        tertiaryContainer = wash, onTertiaryContainer = inkOnWash,
        background = desk, onBackground = text, surface = desk, onSurface = text,
        surfaceContainerLowest = sheet, surfaceContainerLow = sheet, surfaceContainer = sheet,
        surfaceContainerHigh = paper(0xFFF1EFE9, 0xFF2A3033, 0.04f),
        surfaceContainerHighest = raised, surfaceVariant = raised,
        onSurfaceVariant = readableInk(lerp(text, desk, 0.27f), raised),
        outline = lerp(text, desk, 0.52f), outlineVariant = lerp(sheet, text, 0.17f),
    )
}

/** Rounded corners for the chosen roundness (0, 1 or 2). */
fun softShapes(roundness: Int): Shapes {
    val k = when (roundness) { 0 -> 0.5f; 2 -> 1.5f; else -> 1f }
    return Shapes(
        extraSmall = RoundedCornerShape((6 * k).dp),
        small = RoundedCornerShape((10 * k).dp),
        medium = RoundedCornerShape((14 * k).dp),
        large = RoundedCornerShape((20 * k).dp),
        extraLarge = RoundedCornerShape((28 * k).dp),
    )
}

/** Editorial titles and compact labels share the same hierarchy across the library and settings. */
private val softTypography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Medium, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, letterSpacing = (-0.5).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    )
}

enum class UiTypeSize(val label: Int, val factor: Float) {
    STANDARD(R.string.type_standard, 1f), LARGE(R.string.type_large, 1.12f), LARGER(R.string.type_larger, 1.25f),
}

/** Scale type in sp so Android's accessibility font scale still applies. Document coordinates stay in their native units. */
internal fun workspaceTypography(size: UiTypeSize): Typography {
    if (size == UiTypeSize.STANDARD) return softTypography
    fun TextStyle.scaled() = copy(fontSize = fontSize * size.factor, lineHeight = lineHeight * size.factor)
    return with(softTypography) {
        copy(
            displayLarge = displayLarge.scaled(), displayMedium = displayMedium.scaled(), displaySmall = displaySmall.scaled(),
            headlineLarge = headlineLarge.scaled(), headlineMedium = headlineMedium.scaled(), headlineSmall = headlineSmall.scaled(),
            titleLarge = titleLarge.scaled(), titleMedium = titleMedium.scaled(), titleSmall = titleSmall.scaled(),
            bodyLarge = bodyLarge.scaled(), bodyMedium = bodyMedium.scaled(), bodySmall = bodySmall.scaled(),
            labelLarge = labelLarge.scaled(), labelMedium = labelMedium.scaled(), labelSmall = labelSmall.scaled(),
        )
    }
}

@Composable
fun MobileOfficeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ThemeSettings.get(context) }
    val dark = when (settings.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = when (val look = settings.look) {
        ThemeSettings.PHONE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        } else {
            softScheme(Color(ThemePreset.IZNIK.accent), dark)
        }
        ThemeSettings.CUSTOM -> softScheme(Color(settings.customAccent), dark, settings.customTint.takeIf { it != 0 }?.let { Color(it) })
        else -> {
            val accent = Color((ThemePreset.entries.firstOrNull { it.name == look } ?: ThemePreset.IZNIK).accent)
            softScheme(accent, dark, accent)
        }
    }
    MaterialTheme(colorScheme = colors, shapes = softShapes(settings.roundness), typography = remember(settings.typeSize) { workspaceTypography(settings.typeSize) }, content = content)
}
