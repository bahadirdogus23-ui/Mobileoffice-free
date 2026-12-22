package org.mobileofficefree.app

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.FontFamily

/**
 * The shipped stand-ins for Office's fonts (see [OfficeFonts]) as the grid draws them: one family
 * per face and style, so bold and italic come from their own files rather than being imitated.
 * Read once per process, off the UI thread ([load]); until then the grid uses the phone's fonts.
 */
class SheetFonts private constructor(private val families: Map<String, FontFamily>) {

    /** The shipped font for [kind] in bold and/or italic; null when the phone's own font draws it. */
    fun family(kind: SheetFontKind, bold: Boolean, italic: Boolean): FontFamily? {
        val base = when (kind) {
            SheetFontKind.CALIBRI -> "Carlito"
            SheetFontKind.CAMBRIA -> "Caladea"
            SheetFontKind.ARIAL -> "LiberationSans"
            SheetFontKind.TIMES -> "LiberationSerif"
            else -> return null
        }
        return families[base + variant(bold, italic)]
    }

    companion object {
        private val BASES = listOf("Carlito", "Caladea", "LiberationSans", "LiberationSerif")

        @Volatile private var loaded: SheetFonts? = null

        private fun variant(bold: Boolean, italic: Boolean): String = when {
            bold && italic -> "-BoldItalic"
            bold -> "-Bold"
            italic -> "-Italic"
            else -> "-Regular"
        }

        /** The fonts, read from the app's assets the first time. Not on the UI thread: it reads files. */
        fun load(context: Context): SheetFonts {
            loaded?.let { return it }
            synchronized(this) {
                loaded?.let { return it }
                val assets = context.applicationContext.assets
                val families = HashMap<String, FontFamily>()
                for (base in BASES) {
                    for (v in listOf("-Regular", "-Bold", "-Italic", "-BoldItalic")) {
                        val name = base + v
                        runCatching { Typeface.createFromAsset(assets, "fonts/$name.ttf") }
                            .onSuccess { families[name] = FontFamily(it) }
                            .onFailure { Diagnostics.event("Yazı tipi okunamadı: $name") }
                    }
                }
                return SheetFonts(families).also { loaded = it }
            }
        }

        /** The phone's own font closest to [kind]. */
        fun system(kind: SheetFontKind): FontFamily = when (kind) {
            SheetFontKind.CAMBRIA, SheetFontKind.TIMES, SheetFontKind.SERIF -> FontFamily.Serif
            SheetFontKind.MONO -> FontFamily.Monospace
            else -> FontFamily.SansSerif
        }
    }
}
