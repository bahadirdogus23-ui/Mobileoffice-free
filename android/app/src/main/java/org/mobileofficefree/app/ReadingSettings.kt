package org.mobileofficefree.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit

/** The "Okuma" (reading) choices, shared by every paged viewer and kept across launches. */
class ReadingSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reading", Context.MODE_PRIVATE)

    var night by mutableStateOf(prefs.getBoolean(NIGHT, false))
        private set
    /** In night mode, pages are drawn dark too (off by default: documents keep their colours). */
    var darkPages by mutableStateOf(prefs.getBoolean(DARK_PAGES, false))
        private set
    var keepScreenOn by mutableStateOf(prefs.getBoolean(KEEP_ON, false))
        private set
    var volumeKeys by mutableStateOf(prefs.getBoolean(VOLUME_KEYS, false))
        private set
    /** Text size of the reflowing text view, in sp. */
    var textSize by mutableFloatStateOf(prefs.getFloat(TEXT_SIZE, 18f))
        private set

    /** Plain-text files: the letters' size (sp), and whether long lines wrap. */
    var plainTextSize by mutableFloatStateOf(prefs.getFloat(PLAIN_SIZE, 14f))
        private set
    var plainTextWrap by mutableStateOf(prefs.getBoolean(PLAIN_WRAP, true))
        private set

    fun updatePlainTextSize(sp: Float) {
        plainTextSize = sp.coerceIn(PLAIN_SIZES)
        prefs.edit { putFloat(PLAIN_SIZE, plainTextSize) }
    }

    fun updatePlainTextWrap(on: Boolean) {
        plainTextWrap = on
        prefs.edit { putBoolean(PLAIN_WRAP, on) }
    }

    fun updateTextSize(sp: Float) {
        textSize = sp.coerceIn(12f, 40f)
        prefs.edit { putFloat(TEXT_SIZE, textSize) }
    }

    fun updateNight(on: Boolean) {
        night = on
        prefs.edit { putBoolean(NIGHT, on) }
    }

    fun updateDarkPages(on: Boolean) {
        darkPages = on
        prefs.edit { putBoolean(DARK_PAGES, on) }
    }

    fun updateKeepScreenOn(on: Boolean) {
        keepScreenOn = on
        prefs.edit { putBoolean(KEEP_ON, on) }
    }

    fun updateVolumeKeys(on: Boolean) {
        volumeKeys = on
        prefs.edit { putBoolean(VOLUME_KEYS, on) }
    }

    companion object {
        val PLAIN_SIZES = 8f..32f
        private const val NIGHT = "night"
        private const val KEEP_ON = "keep_screen_on"
        private const val DARK_PAGES = "dark_pages"
        private const val VOLUME_KEYS = "volume_keys"
        private const val TEXT_SIZE = "text_size"
        private const val PLAIN_SIZE = "plain_text_size"
        private const val PLAIN_WRAP = "plain_text_wrap"
    }
}
