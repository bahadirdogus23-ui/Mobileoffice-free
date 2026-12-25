package org.mobileofficefree.app

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextHistoryTest {
    private val history = TextHistory()
    private var field = TextFieldValue("")
    private var clock = 0L

    /** The field as the keyboard leaves it: [text], the cursor at [at]; [after] ms since the last change. */
    private fun change(text: String, at: Int = text.length, after: Long = 100) {
        clock += after
        val next = TextFieldValue(text, TextRange(at))
        history.record(field, next, clock)
        field = next
    }

    private fun type(letters: String) = letters.forEach { c -> change(field.text + c) }

    private fun undo() = history.undo(field.text)?.also { field = it }

    private fun redo() = history.redo(field.text)?.also { field = it }

    @Test
    fun wordsTypedAreTakenBackOneByOne() {
        type("Sayın İlgili kişi")
        undo()
        assertEquals("Sayın İlgili ", field.text)
        undo()
        assertEquals("Sayın ", field.text)
        assertEquals(TextRange(6), field.selection)
        redo()
        assertEquals("Sayın İlgili ", field.text)
        undo()
        undo()
        assertEquals("", field.text)
        assertFalse(history.canUndo)
        assertNull(undo())
        while (redo() != null) Unit
        assertEquals("Sayın İlgili kişi", field.text)
    }

    @Test
    fun aPauseALineEndAndAnotherPlaceStartANewStep() {
        type("bir")
        change("biri", after = 5_000)
        undo()
        assertEquals("bir", field.text)
        type("\n")
        type("iki")
        undo()
        assertEquals("bir\n", field.text)
        undo()
        assertEquals("bir", field.text)
        // A letter at the start is not part of the word at the end.
        change("xbir", at = 1)
        undo()
        assertEquals("bir", field.text)
    }

    @Test
    fun aCorrectedWordAndRubbedOutLettersStayInTheirStep() {
        type("mrh")
        // The keyboard's correction replaces the word being typed.
        change("merhaba")
        change("merhaba ")
        undo()
        assertEquals("", field.text)
        type("abc")
        change("ab")
        change("a")
        change("")
        // Typed and rubbed out again: nothing is left to take back.
        assertFalse(history.canUndo)
    }

    @Test
    fun aDeletedPieceAndAPasteComeBackWhole() {
        field = TextFieldValue("Bir uzun metin", TextRange(4, 9))
        change("Bir metin", at = 4)
        undo()
        assertEquals("Bir uzun metin", field.text)
        assertEquals(TextRange(4, 9), field.selection)
        redo()
        val pasted = "x".repeat(500)
        change("Bir " + pasted + "metin", at = 504)
        change("Bir " + pasted + "ymetin", at = 505)
        undo()
        assertEquals("Bir " + pasted + "metin", field.text)
        undo()
        assertEquals("Bir metin", field.text)
        // Backspaces one after another are one step.
        change("Bir meti")
        change("Bir met")
        change("Bir me")
        undo()
        assertEquals("Bir metin", field.text)
    }

    @Test
    fun typingAfterAnUndoForgetsWhatWasTakenBack() {
        type("bir iki")
        undo()
        assertTrue(history.canRedo)
        type("üç")
        assertFalse(history.canRedo)
        assertEquals("bir üç", field.text)
    }

    @Test
    fun aChangedTextIsNotPutTogetherWrong() {
        type("bir")
        // The text was replaced from outside (another file): the steps do not fit it.
        assertNull(history.undo("tamamen başka"))
        assertFalse(history.canUndo)
    }

    @Test
    fun theOldestStepsGoFirst() {
        val small = TextHistory(maxSteps = 3)
        var text = TextFieldValue("")
        for (i in 1..5) {
            val next = TextFieldValue(text.text + "$i\n")
            small.record(text, next, i * 10_000L)
            text = next
        }
        var back = 0
        while (true) {
            text = small.undo(text.text) ?: break
            back++
        }
        assertEquals(3, back)
        assertEquals("1\n2\n", text.text)
    }

    @Test
    fun editingStartsAtTheLineOnScreen() {
        val text = "bir\niki\n\ndört"
        val lines = splitLines(text)
        assertEquals(listOf("bir", "iki", "", "dört"), lines.map { text.substring(offsetOfLine(lines, it.number - 1)).substringBefore('\n') })
        assertEquals(0, offsetOfLine(lines, 0))
        // A very long line shown in slices is still one line of the text.
        val long = "a".repeat(LINE_SLICE + 10) + "\nson"
        val cut = splitLines(long)
        assertEquals(3, cut.size)
        assertEquals(LINE_SLICE, offsetOfLine(cut, 1))
        assertEquals("son", long.substring(offsetOfLine(cut, 2)))
    }
}
