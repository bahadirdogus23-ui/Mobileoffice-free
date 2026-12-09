package org.mobileofficefree.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.math.BigDecimal
import java.math.RoundingMode

/** One rate of the hakediş template, with its stored key and its default in percent. */
enum class HakedisRate(val key: String, val defaultPercent: Double) {
    VAT("vat", 20.0),
    WITHHOLDING("withholding", 40.0),
    INCOME_TAX("income_tax", 5.0),
    GUARANTEE("guarantee", 5.0),
}

/** Reading and showing a percent typed in a settings field. Pure, so it is unit tested. */
object RatePercent {
    private val NUMBER = Regex("""\d{1,3}(\.\d{0,4})?|\.\d{1,4}""")

    /**
     * The percent in [text], from 0 to 100 with at most four decimals: "20", "2,5" (Turkish
     * decimal comma), "4.5", "%5" or "5 %". Null when it is not such a number.
     */
    fun parse(text: String): Double? {
        val t = text.trim().removePrefix("%").removeSuffix("%").trim().replace(',', '.')
        if (!NUMBER.matches(t)) return null
        val v = t.toDoubleOrNull() ?: return null
        return if (v in 0.0..100.0) v else null
    }

    /** A percent the Turkish way, without needless decimals: 20.0 → "20", 2.5 → "2,5". */
    fun format(percent: Double): String {
        val plain = BigDecimal.valueOf(percent).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return plain.replace('.', ',')
    }
}

/**
 * Settings → Hakediş rates: the rates a new hakediş file starts with, in percent. Kept only on the
 * phone; files already made keep their own rates (each is a yellow cell there).
 */
class HakedisSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("hakedis", Context.MODE_PRIVATE)
    var percents by mutableStateOf(HakedisRate.entries.associateWith { read(it) })
        private set

    private fun read(rate: HakedisRate): Double =
        prefs.getString(rate.key, null)?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 } ?: rate.defaultPercent

    fun update(rate: HakedisRate, percent: Double) {
        if (percent !in 0.0..100.0) return
        percents = percents + (rate to percent)
        prefs.edit { putString(rate.key, percent.toString()) }
    }

    /** Back to 20 / 40 / 5 / 5. */
    fun reset() {
        percents = HakedisRate.entries.associateWith { it.defaultPercent }
        prefs.edit { HakedisRate.entries.forEach { remove(it.key) } }
    }

    /** The rates as the engine takes them: fractions from 0 to 1. */
    fun engineRates(): org.mobileofficefree.engine.HakedisRates {
        fun f(rate: HakedisRate) = (percents[rate] ?: rate.defaultPercent) / 100.0
        return org.mobileofficefree.engine.HakedisRates(
            vat = f(HakedisRate.VAT),
            withholding = f(HakedisRate.WITHHOLDING),
            incomeTax = f(HakedisRate.INCOME_TAX),
            guarantee = f(HakedisRate.GUARANTEE),
        )
    }

    companion object {
        @Volatile private var instance: HakedisSettings? = null
        fun get(context: Context): HakedisSettings = instance ?: synchronized(this) { instance ?: HakedisSettings(context).also { instance = it } }
    }
}
