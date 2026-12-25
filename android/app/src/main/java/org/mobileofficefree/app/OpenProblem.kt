package org.mobileofficefree.app

import android.content.Context
import java.io.EOFException
import java.io.FileNotFoundException
import java.util.zip.ZipException
import org.mobileofficefree.engine.MoException

/**
 * Why a file could not be opened, in the person's words. The engines say it in English and for
 * programmers ("invalid Zip archive: Could not find EOCD"): that goes to the log, and with it into
 * a report, instead of onto the screen.
 */
internal fun openProblem(context: Context, e: Throwable): String {
    android.util.Log.w("BadoOpen", "open failed", e)
    // Without the file's name or place, which a report never carries.
    val said = if (e is MoException || e is ZipException) ": " + e.message.orEmpty().replace(QUOTED, "…").take(200) else ""
    Diagnostics.event("open failed: ${e.javaClass.simpleName}$said")
    return openProblemOf(e)?.let(context::getString) ?: e.message ?: e.javaClass.simpleName
}

/** A name an engine puts in its message ("'Teklif.xlsx' is …"). */
private val QUOTED = Regex("'[^']*'|\"[^\"]*\"|/[^ :]+")

/** The app's own words for [e] (a string), or null when there are none and its message has to do. */
internal fun openProblemOf(e: Throwable): Int? {
    val said = e.message.orEmpty()
    fun says(vararg words: String) = words.any { said.contains(it, ignoreCase = true) }
    return when {
        e is OutOfMemoryError || e is MoException.TooLarge -> R.string.open_problem_memory
        e is SecurityException || says("EACCES", "Permission denied", "Permission Denial") -> R.string.open_problem_denied
        // "no data": the app that keeps the file gave nothing for its address.
        e is FileNotFoundException || said == "no data" || says("ENOENT", "No such file") -> R.string.open_problem_gone
        // An old .xls: its lock is one the engine has no key for ("… uses RC4 encryption …").
        e is MoException.Open && says("encrypt") -> R.string.open_problem_encryption
        e is MoException.NeedsPassword || e is MoException.WrongPassword || says("password") -> R.string.open_problem_password
        e is ZipException || e is EOFException || e is MoException.Open -> R.string.open_problem_damaged
        else -> null
    }
}

/**
 * Why a file could not be written, in the person's words: "Failed to allocate a 159787824 byte
 * allocation…" and "ENOSPC" tell them nothing. The message itself goes to the log.
 */
internal fun saveProblem(context: Context, e: Throwable): String {
    android.util.Log.w("BadoSave", "write failed", e)
    return saveProblemOf(e)?.let(context::getString) ?: e.message ?: e.javaClass.simpleName
}

/** The app's own words for [e] (a string), or null when there are none and its message has to do. */
internal fun saveProblemOf(e: Throwable): Int? {
    if (e.isOutOfMemory()) return R.string.save_problem_memory
    val said = generateSequence(e) { it.cause }.take(8).joinToString(" ") { it.message.orEmpty() }
    fun says(vararg words: String) = words.any { said.contains(it, ignoreCase = true) }
    return when {
        says("ENOSPC", "No space left", "EDQUOT", "quota exceeded") -> R.string.save_problem_no_space
        e is SecurityException || says("EACCES", "EPERM", "EROFS", "Permission denied", "Permission Denial", "Read-only") -> R.string.save_problem_denied
        says("ENOENT", "No such file") -> R.string.open_problem_gone
        else -> null
    }
}
