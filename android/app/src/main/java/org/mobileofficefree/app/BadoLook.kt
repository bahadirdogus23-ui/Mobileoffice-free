package org.mobileofficefree.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * THE single theme definition of BadoOffice (docs/TASARIM-DILI.md). Every colour, shape, size and
 * typeface the app draws with comes from [ActiveLook]; screens never name a colour or a corner
 * radius, they read MaterialTheme and [Bado] (Theme.kt), which MobileOfficeTheme fills from here.
 *
 * To drop in another look: implement [BadoLook] and point [ActiveLook] at it. Nothing in the
 * screens changes. The person's choices (theme, light/dark/black, roundness, spacing, text size:
 * ThemeSettings) are passed in, so a new look honours them too.
 */

/** How dark the app is drawn: light, dark grey, or pure black for OLED screens. */
enum class Darkness { LIGHT, DARK, AMOLED }

/** A complete look: the tokens behind every screen. */
interface BadoLook {
    /** The interface typeface (the serif of library titles is set in [typography]). */
    val fontFamily: FontFamily

    /** Material's type scale for the "Arayüz yazı boyutu" choice. */
    fun typography(size: UiTypeSize): Typography

    /** The colour scheme for the saved [look] (a ThemePreset name, ThemeSettings.PHONE or CUSTOM), the custom accent and tint (ARGB, tint 0 = none) and [darkness]. */
    fun colorScheme(context: Context, look: String, customAccent: Int, customTint: Int, darkness: Darkness): ColorScheme

    /** The Bado shape scale for a roundness (0 sharp, 1 soft, 2 round). */
    fun shapes(roundness: Int): BadoShapes

    /** Material's shapes for the same roundness (dialogs, menus, fields, cards). */
    fun materialShapes(roundness: Int): Shapes

    /** Sizes for roomy or compact spacing. */
    fun spacing(compact: Boolean): BadoSpacing

    /** A document family's badge colour (its letters are drawn with [readableInk]). */
    fun kindColor(kind: DocumentKind): Color

    /** The badge colour of UYAP (UDF) documents. */
    val udfColor: Color
}

/**
 * The Bado desk look: warm paper backgrounds tinted by the theme's accent, an editorial serif for
 * library titles, soft corners, and the Turkish themes (İznik, Lale, Kapadokya, Ege, Zeytin,
 * Safran, Gece) next to the classic accents.
 */
object DeskLook : BadoLook {
    override val fontFamily: FontFamily get() = FontFamily.Default
    override fun typography(size: UiTypeSize): Typography = workspaceTypography(size)
    override fun colorScheme(context: Context, look: String, customAccent: Int, customTint: Int, darkness: Darkness): ColorScheme =
        deskColorScheme(context, look, customAccent, customTint, darkness)
    override fun shapes(roundness: Int): BadoShapes = deskShapes(roundness)
    override fun materialShapes(roundness: Int): Shapes = softShapes(roundness)
    override fun spacing(compact: Boolean): BadoSpacing = deskSpacing(compact)
    override fun kindColor(kind: DocumentKind): Color = when (kind) {
        DocumentKind.WORD -> Color(0xFF2B6CD4)
        DocumentKind.SHEET -> Color(0xFF1A7F45)
        DocumentKind.SLIDES -> Color(0xFFBF4E17)
        DocumentKind.PDF -> Color(0xFFD03A35)
        DocumentKind.CAD -> Color(0xFF0B7A90)
        DocumentKind.TIFF -> Color(0xFFC2185B)
        DocumentKind.IMAGE -> Color(0xFF8E44AD)
        DocumentKind.TEXT -> Color(0xFF546E7A)
        DocumentKind.ARCHIVE -> Color(0xFF8D6E63)
        DocumentKind.INVOICE -> Color(0xFF3949AB)
        DocumentKind.OTHER -> Color(0xFF6B7280)
    }
    override val udfColor: Color = Color(0xFFB71C1C)
}

/** The look the app draws with. Point this at another [BadoLook] to change the whole app's look. */
val ActiveLook: BadoLook = DeskLook

// ---------------------------------------------------------------------------------------------
// Token types (what every look provides).

/** The shape scale of one roundness. [leaf] is Bado's own mark: two opposite corners rounder, as a tulip leaf. */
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

/** Sizes that change with the spacing choice. Touch targets stay at least 48 dp in both. */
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

// ---------------------------------------------------------------------------------------------
// The desk look's values.

private fun roundFactor(roundness: Int): Float = when (roundness) { 0 -> 0.5f; 2 -> 1.5f; else -> 1f }

/** Rounded corners for the chosen roundness (0, 1 or 2): Material's scale, 6/10/14/20/28 dp when soft. */
fun softShapes(roundness: Int): Shapes {
    val k = roundFactor(roundness)
    return Shapes(
        extraSmall = RoundedCornerShape((6 * k).dp),
        small = RoundedCornerShape((10 * k).dp),
        medium = RoundedCornerShape((14 * k).dp),
        large = RoundedCornerShape((20 * k).dp),
        extraLarge = RoundedCornerShape((28 * k).dp),
    )
}

/** The Bado shapes on the same scale as [softShapes]. */
private fun deskShapes(roundness: Int): BadoShapes {
    val k = roundFactor(roundness)
    return BadoShapes(
        control = RoundedCornerShape((12 * k).dp),
        tool = RoundedCornerShape((12 * k).dp),
        card = RoundedCornerShape((20 * k).dp),
        sheet = RoundedCornerShape((28 * k).dp),
        small = RoundedCornerShape((6 * k).dp),
        leaf = RoundedCornerShape(topStart = (16 * k).dp, topEnd = (5 * k).dp, bottomEnd = (16 * k).dp, bottomStart = (5 * k).dp),
        cardRadius = (20 * k).dp,
    )
}

private fun deskSpacing(compact: Boolean) = if (compact) {
    BadoSpacing(compact = true, toolMinWidth = 54.dp, toolTile = 32.dp, barPadding = 3.dp, rowPadding = 8.dp, gap = 6.dp)
} else {
    BadoSpacing(compact = false, toolMinWidth = 64.dp, toolTile = 38.dp, barPadding = 6.dp, rowPadding = 12.dp, gap = 8.dp)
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

/**
 * A colour scheme from one accent: warm paper ("desk") under white-ish sheets, both tinted by
 * [tint]; every text role lifted with [readableInk] to at least 4.5:1. [black] draws the dark
 * scheme on pure black for OLED screens.
 */
fun softScheme(accent: Color, dark: Boolean, tint: Color? = null, black: Boolean = false): ColorScheme {
    fun paper(light: Long, night: Long, amount: Float): Color {
        val base = Color(if (dark) night else light)
        return tint?.let { lerp(base, it, amount) } ?: base
    }
    val desk = if (dark && black) Color.Black else paper(0xFFF6F4EF, 0xFF15191B, 0.055f)
    val sheet = if (dark && black) paper(0xFF000000, 0xFF101315, 0.03f) else paper(0xFFFFFEFA, 0xFF202628, 0.025f)
    val raised = paper(0xFFEBE9E1, if (black) 0xFF262C2F else 0xFF333B3F, 0.07f)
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
        surfaceContainerHigh = paper(0xFFF1EFE9, if (black) 0xFF1B2023 else 0xFF2A3033, 0.04f),
        surfaceContainerHighest = raised, surfaceVariant = raised,
        onSurfaceVariant = readableInk(lerp(text, desk, 0.27f), raised),
        outline = lerp(text, desk, 0.52f), outlineVariant = lerp(sheet, text, 0.17f),
    )
}

/** The colour scheme for the saved choices and the darkness. */
private fun deskColorScheme(context: Context, look: String, customAccent: Int, customTint: Int, darkness: Darkness): ColorScheme {
    val dark = darkness != Darkness.LIGHT
    val black = darkness == Darkness.AMOLED
    return when (look) {
        ThemeSettings.PHONE -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val s = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (black) s.copy(background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black) else s
        } else {
            val accent = Color(ThemePreset.IZNIK.accent)
            softScheme(accent, dark, accent, black)
        }
        ThemeSettings.CUSTOM -> softScheme(Color(customAccent), dark, customTint.takeIf { it != 0 }?.let { Color(it) }, black)
        else -> {
            val accent = Color((ThemePreset.entries.firstOrNull { it.name == look } ?: ThemePreset.IZNIK).accent)
            softScheme(accent, dark, accent, black)
        }
    }
}

/** Editorial titles and compact labels share the same hierarchy across the library and settings. */
private val softTypography = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Medium, fontFamily = FontFamily.Serif, letterSpacing = (-0.5).sp),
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
