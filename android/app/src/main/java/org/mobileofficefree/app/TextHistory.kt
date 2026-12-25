package org.mobileofficefree.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * What can be taken back in the plain-text editor. Each step keeps only the piece it replaced, so
 * a large file costs no more memory than what was typed in it. Letters typed (or deleted) one
 * after another make one step up to the end of the word, a line end, another place or a pause.
 */
internal class TextHistory(private val maxSteps: Int = 300, private val maxChars: Int = 2_000_000, private val pauseMs: Long = 2_000) {
    /** At [at], [removed] gave way to [added]; the selection was [before] and became [after]. */
    private class Step(val at: Int, val removed: String, val added: String, val before: TextRange, val after: TextRange, val time: Long) {
        val chars get() = removed.length + added.length
    }

    private val done = ArrayDeque<Step>()
    private val undone = ArrayDeque<Step>()

    val canUndo: Boolean get() = done.isNotEmpty()
    val canRedo: Boolean get() = undone.isNotEmpty()

    fun clear() {
        done.clear()
        undone.clear()
    }

    /** The field went from [old] to [new] at [now] (milliseconds of a steady clock). */
    fun record(old: TextFieldValue, new: TextFieldValue, now: Long) {
        val a = old.text
        val b = new.text
        if (a == b) return
        var start = 0
        val shorter = minOf(a.length, b.length)
        while (start < shorter && a[start] == b[start]) start++
        var end = 0
        while (end < shorter - start && a[a.length - 1 - end] == b[b.length - 1 - end]) end++
        val step = Step(start, a.substring(start, a.length - end), b.substring(start, b.length - end), old.selection, new.selection, now)
        undone.clear()
        val joined = done.lastOrNull()?.let { join(it, step) }
        if (joined != null) {
            done.removeLast()
            // Typed and rubbed out again: nothing to take back.
            if (joined.chars > 0) done.addLast(joined)
        } else {
            done.addLast(step)
        }
        while (done.size > maxSteps || (done.size > 1 && done.sumOf { it.chars } > maxChars)) done.removeFirst()
    }

    /** [last] and [next] as one step when the second goes on from the first, else null. */
    private fun join(last: Step, next: Step): Step? {
        if (next.time - last.time > pauseMs) return null
        val within = next.at - last.at
        return when {
            // Typing goes on (or the keyboard corrects the word just typed, inside what was added).
            last.added.isNotEmpty() && within >= 0 && within + next.removed.length == last.added.length -> {
                val newWord = next.removed.isEmpty() && last.added.last().isWhitespace() && !next.added.first().isWhitespace()
                if (newWord || '\n' in last.added || '\n' in next.added || maxOf(last.added.length, next.added.length) > WORD) {
                    null
                } else {
                    Step(last.at, last.removed, last.added.substring(0, within) + next.added, last.before, next.after, next.time)
                }
            }
            // Backspace after backspace, or delete after delete.
            last.added.isEmpty() && next.added.isEmpty() && next.removed.length == 1 && last.removed.length < WORD -> when {
                next.at + 1 == last.at -> Step(next.at, next.removed + last.removed, "", last.before, next.after, next.time)
                next.at == last.at -> Step(last.at, last.removed + next.removed, "", last.before, next.after, next.time)
                else -> null
            }
            else -> null
        }
    }

    /** [current] without the last step; null when there is none. */
    fun undo(current: String): TextFieldValue? = move(done, undone, current) { Triple(it.added, it.removed, it.before) }

    /** [current] with the step last taken back; null when there is none. */
    fun redo(current: String): TextFieldValue? = move(undone, done, current) { Triple(it.removed, it.added, it.after) }

    private fun move(from: ArrayDeque<Step>, to: ArrayDeque<Step>, current: String, parts: (Step) -> Triple<String, String, TextRange>): TextFieldValue? {
        val step = from.removeLastOrNull() ?: return null
        val (out, back, selection) = parts(step)
        // The text is not the one the steps were made on (it cannot be put right): nothing to take back.
        if (!current.startsWith(out, step.at)) {
            clear()
            return null
        }
        to.addLast(step)
        val text = current.replaceRange(step.at, step.at + out.length, back)
        return TextFieldValue(text, TextRange(selection.start.coerceIn(0, text.length), selection.end.coerceIn(0, text.length)))
    }

    private companion object {
        /** A piece longer than a word was pasted, or a sentence dictated: a step of its own. */
        const val WORD = 40
    }
}
