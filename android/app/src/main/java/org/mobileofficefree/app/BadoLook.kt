package org.mobileofficefree.app

import android.content.Context
import android.os.Build
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp

/*
 * THE single theme definition of BadoOffice (docs/TASARIM-DILI.md). Every colour, shape, size and
 * typeface the app draws with comes from [ActiveLook]; screens never name a colour or a corner
 * radius, they read MaterialTheme and [Bado] (Theme.kt), which MobileOfficeTheme fills from here.
 *
 * To drop in another look: implement [BadoLook] (copy [DefaultBadoLook] and change its values) and
 * point [ActiveLook] at it. Nothing in the screens changes. The person's choices (palette,
 * light/dark/Gece, corner style, density, text size: ThemeSettings) are passed in, so a new look
 * honours them too. The default look's palettes are in BadoPalettes.kt (pure data, contrast-tested).
 */

/** A complete look: the tokens behind every screen. */
interface BadoLook {
    /** The interface typeface. */
    val fontFamily: FontFamily

    /** Material's type scale, times [scale] (the "Yazı boyutu" choice, 0.85…1.3). */
    fun typography(scale: Float): Typography

    /** The colour scheme for the saved [look] (a palette name, ThemeSettings.PHONE or CUSTOM), [customAccent] (ARGB) and [darkness]. */
    fun colorScheme(context: Context, look: String, customAccent: Int, darkness: Darkness): ColorScheme

    /** The Bado shape scale for a corner style. */
    fun shapes(style: CornerStyle): BadoShapes

    /** Material's shapes for the same style (dialogs, menus, fields, cards). */
    fun materialShapes(style: CornerStyle): Shapes

    /** Sizes for a density. */
    fun spacing(density: UiDensity): BadoSpacing

    /** A document family's badge colour (white letters on it must reach 4.5:1). */
    fun kindColor(kind: DocumentKind): Color

    /** The badge colour of UYAP (UDF) documents. */
    val udfColor: Color
}

/** The Bado look: Inter, the Turkish palettes, the leaf shape, comfortable/compact sizes. */
object DefaultBadoLook : BadoLook {
    override val fontFamily: FontFamily get() = InterFamily
    override fun typography(scale: Float): Typography = badoTypography(scale)
    override fun colorScheme(context: Context, look: String, customAccent: Int, darkness: Darkness): ColorScheme = badoColorScheme(context, look, customAccent, darkness)
    override fun shapes(style: CornerStyle): BadoShapes = badoShapes(style)
    override fun materialShapes(style: CornerStyle): Shapes = badoShapes(style).material(style)
    override fun spacing(density: UiDensity): BadoSpacing = badoSpacing(density)
    override fun kindColor(kind: DocumentKind): Color = when (kind) {
        DocumentKind.WORD -> Color(0xFF2B6CD4)
        DocumentKind.SHEET -> Color(0xFF1A7F45)
        DocumentKind.SLIDES -> Color(0xFFBF4E17)
        DocumentKind.PDF -> Color(0xFFD03A35)
        DocumentKind.CAD -> Color(0xFF0B7A90)
        DocumentKind.IMAGE -> Color(0xFF8E44AD)
        DocumentKind.TEXT -> Color(0xFF546E7A)
        DocumentKind.ARCHIVE -> Color(0xFF8D6E63)
        DocumentKind.INVOICE -> Color(0xFF3949AB)
        DocumentKind.OTHER -> Color(0xFF6B7280)
    }
    override val udfColor: Color = Color(0xFFB71C1C)
}

/** The look the app draws with. Point this at another [BadoLook] to change the whole app's look. */
val ActiveLook: BadoLook = DefaultBadoLook

// ---------------------------------------------------------------------------------------------
// Token types (what every look provides) and the default look's values.

/** A Material colour scheme from Bado roles. */
private fun BadoRoles.toColorScheme(dark: Boolean): ColorScheme {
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

private fun badoShapes(style: CornerStyle): BadoShapes = when (style) {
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

private fun badoSpacing(density: UiDensity) = if (density == UiDensity.COMPACT) {
    BadoSpacing(compact = true, toolMinWidth = 54.dp, toolTile = 32.dp, barPadding = 3.dp, rowPadding = 8.dp, gap = 6.dp)
} else {
    BadoSpacing(compact = false, toolMinWidth = 64.dp, toolTile = 38.dp, barPadding = 6.dp, rowPadding = 12.dp, gap = 8.dp)
}

/** Inter, the interface typeface (the same unmodified files the engines draw slides with). */
private val InterFamily = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    // No heavier cut is shipped: bold text uses the semibold cut rather than a smeared synthetic bold.
    Font(R.font.inter_semibold, FontWeight.Bold),
    Font(R.font.inter_semibold, FontWeight.ExtraBold),
    Font(R.font.inter_semibold, FontWeight.Black),
)

/** Material's type scale in Inter, times [scale] (the "Yazı boyutu" choice): headings tight, labels a touch open. */
private fun badoTypography(scale: Float): Typography {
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
private fun badoColorScheme(context: Context, look: String, customAccent: Int, darkness: Darkness): ColorScheme {
    val dark = darkness != Darkness.LIGHT
    return when (look) {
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
        ThemeSettings.CUSTOM -> BadoColors.custom(customAccent.toLong() and 0xFFFFFFFFL, darkness).toColorScheme(dark)
        else -> (BadoPalette.fromSaved(look) ?: BadoPalette.DEFAULT).roles(darkness).toColorScheme(dark)
    }
}
