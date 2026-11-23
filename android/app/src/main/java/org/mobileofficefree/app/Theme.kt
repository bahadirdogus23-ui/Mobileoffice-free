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
 * The Bado design language in code (docs/TASARIM-DILI.md): the person's appearance choices, the
 * colour scheme made from a Bado palette, the shape scale, density and Inter typography. Screens
 * read them through MaterialTheme and [Bado].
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

/** A Material colour scheme from Bado roles. */
fun BadoRoles.toColorScheme(dark: Boolean): ColorScheme {
    fun c(v: Long) = Color(v)
    val errorContainer = if (dark) ColorMath.mix(error, 0xFF000000L, 0.7) else ColorMath.mix(error, 0xFFFFFFFFL, 0.86)
    val onErrorContainer = if (dark) ColorMath.mix(error, 0xFFFFFFFFL, 0.6) else ColorMath.mix(error, 0xFF000000L, 0.45)
    val tertiaryContainer = if (dark) ColorMath.mix(tertiary, 0xFF000000L, 0.7) else ColorMath.mix(tertiary, 0xFFFFFFFFL, 0.86)
    val onTertiaryContainer = if (dark) ColorMath.mix(tertiary, 0xFFFFFFFFL, 0.6) else ColorMath.mix(tertiary, 0xFF000000L, 0.5)
    return if (!dark) {
        lightColorScheme(
            primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer), onPrimaryContainer = c(onPrimaryContainer),
            inversePrimary = c(ColorMath.mix(primary, 0xFFFFFFFFL, 0.55)),
            secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer), onSecondaryContainer = c(onSecondaryContainer),
            tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer), onTertiaryContainer = c(onTertiaryContainer),
            background = c(background), onBackground = c(onBackground), surface = c(background), onSurface = c(onSurface),
            surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant), surfaceTint = c(primary),
            inverseSurface = c(onSurface), inverseOnSurface = c(background),
            error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
            outline = c(outline), outlineVariant = c(outlineVariant),
            surfaceBright = c(high), surfaceDim = c(highest),
            surfaceContainerLowest = c(card), surfaceContainerLow = c(card), surfaceContainer = c(bar),
            surfaceContainerHigh = c(high), surfaceContainerHighest = c(highest),
        )
    } else {
        darkColorScheme(
            primary = c(primary), onPrimary = c(onPrimary), primaryContainer = c(primaryContainer), onPrimaryContainer = c(onPrimaryContainer),
            inversePrimary = c(ColorMath.mix(primary, 0xFF000000L, 0.45)),
            secondary = c(secondary), onSecondary = c(onSecondary), secondaryContainer = c(secondaryContainer), onSecondaryContainer = c(onSecondaryContainer),
            tertiary = c(tertiary), onTertiary = c(onTertiary), tertiaryContainer = c(tertiaryContainer), onTertiaryContainer = c(onTertiaryContainer),
            background = c(background), onBackground = c(onBackground), surface = c(background), onSurface = c(onSurface),
            surfaceVariant = c(surfaceVariant), onSurfaceVariant = c(onSurfaceVariant), surfaceTint = c(primary),
            inverseSurface = c(onSurface), inverseOnSurface = c(background),
            error = c(error), onError = c(onError), errorContainer = c(errorContainer), onErrorContainer = c(onErrorContainer),
            outline = c(outline), outlineVariant = c(outlineVariant),
            surfaceBright = c(highest), surfaceDim = c(background),
            surfaceContainerLowest = c(background), surfaceContainerLow = c(card), surfaceContainer = c(bar),
            surfaceContainerHigh = c(high), surfaceContainerHighest = c(highest),
        )
    }
}

/** The shape scale of one corner style. [leaf] is Bado's own mark: two opposite corners rounder, as a tulip leaf. */
@Immutable
class BadoShapes(
    /** Buttons, chips and segments. */
    val control: Shape,
    /** A tool's symbol tile and small tiles. */
    val tool: Shape,
    /** Cards, list groups, menus. */
    val card: Shape,
    /** Dialogs and sheets. */
    val sheet: Shape,
    /** Badges, swatches, small marks. */
    val small: Shape,
    /** The chosen tool, the new-document button, settings tiles. */
    val leaf: Shape,
    /** Card corner radius, for shapes made of separately rounded parts (grouped list rows). */
    val cardRadius: Dp,
)

fun badoShapes(style: CornerStyle): BadoShapes = when (style) {
    CornerStyle.ROUND -> BadoShapes(
        control = CircleShape,
        tool = RoundedCornerShape(16.dp),
        card = RoundedCornerShape(24.dp),
        sheet = RoundedCornerShape(30.dp),
        small = RoundedCornerShape(10.dp),
        leaf = RoundedCornerShape(topStart = 18.dp, topEnd = 6.dp, bottomEnd = 18.dp, bottomStart = 6.dp),
        cardRadius = 24.dp,
    )
    CornerStyle.MEDIUM -> BadoShapes(
        control = RoundedCornerShape(12.dp),
        tool = RoundedCornerShape(12.dp),
        card = RoundedCornerShape(18.dp),
        sheet = RoundedCornerShape(24.dp),
        small = RoundedCornerShape(7.dp),
        leaf = RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomEnd = 14.dp, bottomStart = 4.dp),
        cardRadius = 18.dp,
    )
    CornerStyle.SHARP -> BadoShapes(
        control = RoundedCornerShape(3.dp),
        tool = RoundedCornerShape(3.dp),
        card = RoundedCornerShape(4.dp),
        sheet = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(2.dp),
        leaf = RoundedCornerShape(topStart = 8.dp, topEnd = 1.dp, bottomEnd = 8.dp, bottomStart = 1.dp),
        cardRadius = 4.dp,
    )
}

/** Material's shapes for the same style, so dialogs, menus, cards and fields follow it. */
private fun BadoShapes.material(style: CornerStyle): Shapes {
    val sheetRadius = when (style) { CornerStyle.ROUND -> 30.dp; CornerStyle.MEDIUM -> 24.dp; CornerStyle.SHARP -> 6.dp }
    // Material's shapes must be corner-based: made again from the same radii.
    return when (style) {
        CornerStyle.ROUND -> Shapes(extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(cardRadius), extraLarge = RoundedCornerShape(sheetRadius))
        CornerStyle.MEDIUM -> Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp), large = RoundedCornerShape(cardRadius), extraLarge = RoundedCornerShape(sheetRadius))
        CornerStyle.SHARP -> Shapes(extraSmall = RoundedCornerShape(2.dp), small = RoundedCornerShape(3.dp), medium = RoundedCornerShape(4.dp), large = RoundedCornerShape(cardRadius), extraLarge = RoundedCornerShape(sheetRadius))
    }
}

/** Sizes that change with the density. Touch targets stay at least 48 dp in both. */
@Immutable
class BadoSpacing(
    val compact: Boolean,
    /** A tool bar item's least width. */
    val toolMinWidth: Dp,
    /** The tile behind a tool's symbol. */
    val toolTile: Dp,
    /** Vertical padding of a tool bar. */
    val barPadding: Dp,
    /** Vertical padding of a list row. */
    val rowPadding: Dp,
    /** Space between controls in a row. */
    val gap: Dp,
)

fun badoSpacing(density: UiDensity) = if (density == UiDensity.COMPACT) {
    BadoSpacing(compact = true, toolMinWidth = 54.dp, toolTile = 32.dp, barPadding = 3.dp, rowPadding = 8.dp, gap = 6.dp)
} else {
    BadoSpacing(compact = false, toolMinWidth = 64.dp, toolTile = 38.dp, barPadding = 6.dp, rowPadding = 12.dp, gap = 8.dp)
}

/** Choices that are not shapes or colours. */
@Immutable
class BadoOptions(val toolLabels: Boolean, val homeGrid: Boolean, val dark: Boolean)

val LocalBadoShapes = staticCompositionLocalOf { badoShapes(CornerStyle.MEDIUM) }
val LocalBadoSpacing = staticCompositionLocalOf { badoSpacing(UiDensity.COMFORTABLE) }
val LocalBadoOptions = staticCompositionLocalOf { BadoOptions(toolLabels = true, homeGrid = false, dark = false) }

/** The Bado tokens of the current screen. */
object Bado {
    val shapes: BadoShapes @Composable get() = LocalBadoShapes.current
    val spacing: BadoSpacing @Composable get() = LocalBadoSpacing.current
    val options: BadoOptions @Composable get() = LocalBadoOptions.current
}

/** Inter, the interface typeface (the same unmodified files the engines draw slides with). */
val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    // No heavier cut is shipped: bold text uses the semibold cut rather than a smeared synthetic bold.
    Font(R.font.inter_semibold, FontWeight.Bold),
    Font(R.font.inter_semibold, FontWeight.ExtraBold),
    Font(R.font.inter_semibold, FontWeight.Black),
)

/** Material's type scale in Inter, times [scale] (the "Yazı boyutu" choice): headings tight, labels a touch open. */
fun badoTypography(scale: Float): Typography {
    val t = Typography()
    fun TextStyle.bado(weight: FontWeight? = null, tracking: Float? = null): TextStyle = copy(
        fontFamily = InterFamily,
        fontWeight = weight ?: fontWeight,
        fontSize = if (fontSize.isSpecified) fontSize * scale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * scale else lineHeight,
        letterSpacing = tracking?.sp ?: letterSpacing,
    )
    return Typography(
        displayLarge = t.displayLarge.bado(FontWeight.SemiBold, -1f),
        displayMedium = t.displayMedium.bado(FontWeight.SemiBold, -0.8f),
        displaySmall = t.displaySmall.bado(FontWeight.SemiBold, -0.6f),
        headlineLarge = t.headlineLarge.bado(FontWeight.SemiBold, -0.6f),
        headlineMedium = t.headlineMedium.bado(FontWeight.SemiBold, -0.5f),
        headlineSmall = t.headlineSmall.bado(FontWeight.SemiBold, -0.3f),
        titleLarge = t.titleLarge.bado(FontWeight.SemiBold, -0.2f),
        titleMedium = t.titleMedium.bado(FontWeight.SemiBold, -0.1f),
        titleSmall = t.titleSmall.bado(FontWeight.SemiBold, 0f),
        bodyLarge = t.bodyLarge.bado(tracking = 0f),
        bodyMedium = t.bodyMedium.bado(tracking = 0f),
        bodySmall = t.bodySmall.bado(tracking = 0.1f),
        labelLarge = t.labelLarge.bado(FontWeight.Medium, 0.1f),
        labelMedium = t.labelMedium.bado(FontWeight.Medium, 0.2f),
        labelSmall = t.labelSmall.bado(FontWeight.Medium, 0.25f).copy(fontSize = 11.sp * scale, lineHeight = 14.sp * scale),
    )
}

/** The colour scheme for the choices and the darkness. */
fun badoColorScheme(context: Context, settings: ThemeSettings, darkness: Darkness): ColorScheme {
    val dark = darkness != Darkness.LIGHT
    return when (settings.look) {
        ThemeSettings.PHONE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val s = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (darkness == Darkness.AMOLED) {
                s.copy(background = Color.Black, surface = Color.Black, surfaceContainer = Color.Black, surfaceContainerLowest = Color.Black)
            } else {
                s
            }
        } else {
            BadoPalette.DEFAULT.roles(darkness).toColorScheme(dark)
        }
        ThemeSettings.CUSTOM -> BadoColors.custom(settings.customAccent.toLong() and 0xFFFFFFFFL, darkness).toColorScheme(dark)
        else -> settings.palette.roles(darkness).toColorScheme(dark)
    }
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
    val colors = remember(settings.look, settings.customAccent, darkness) { badoColorScheme(context, settings, darkness) }
    val shapes = remember(settings.corners) { badoShapes(settings.corners) }
    val materialShapes = remember(settings.corners) { shapes.material(settings.corners) }
    val spacing = remember(settings.density) { badoSpacing(settings.density) }
    val typography = remember(settings.textScale) { badoTypography(settings.textScale) }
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
