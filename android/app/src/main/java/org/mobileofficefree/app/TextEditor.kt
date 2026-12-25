package org.mobileofficefree.app

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The plain-text editor: the whole text in one field. It opens with the cursor's line at the top
 * (the line being read stays where it was) and keeps that line in sight, also when the keyboard
 * takes the lower half of the screen: the field's own scrolling follows the cursor only when it
 * moves, so the line being written on ended up behind the keyboard.
 */
@Composable
internal fun TextEditor(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, style: TextStyle, ink: Color, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    // The keyboard comes at once.
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val scroll = remember { EditorScroll() }
    BasicTextField(
        value = value,
        onValueChange = onValue,
        textStyle = style,
        cursorBrush = SolidColor(ink),
        onTextLayout = { scroll.text = it },
        modifier = modifier
            .clipToBounds()
            .scrollable(scroll.state, Orientation.Vertical, reverseDirection = true)
            // Placed without a layer of its own: only the lines in sight are drawn, however long the text.
            .layout { field, limits ->
                val whole = field.measure(limits.copy(maxHeight = Constraints.Infinity))
                val height = limits.constrainHeight(whole.height)
                layout(whole.width, height) {
                    whole.place(0, -scroll.place(whole.height, height, value.selection, PADDING.toPx()))
                }
            }
            .padding(horizontal = 12.dp, vertical = PADDING)
            .focusRequester(focus),
    )
}

private val PADDING = 8.dp

private fun Constraints.constrainHeight(height: Int): Int = height.coerceIn(minHeight, maxHeight)

/** How far down its text the editor is, and what moves it: the finger, and the cursor. */
private class EditorScroll {
    private var at by mutableFloatStateOf(0f)
    private var most = 0f
    private var window = 0
    private var selection = TextRange.Zero
    private var words: String? = null
    private var width = 0

    /** The text as it is laid out now. */
    var text: TextLayoutResult? = null

    val state = ScrollableState { by ->
        val before = at
        at = (before + by).coerceIn(0f, most)
        at - before
    }

    /** The text, [height] px tall with [pad] above its first line, is put in a window of [shown] px: how far down it is. */
    fun place(height: Int, shown: Int, chosen: TextRange, pad: Float): Int {
        most = (height - shown).coerceAtLeast(0).toFloat()
        val laid = text
        if (laid != null && shown > 0) {
            val now = laid.layoutInput.text.text
            fun line(offset: Int): ClosedFloatingPointRange<Float> {
                val i = laid.getLineForOffset(offset.coerceIn(0, now.length))
                return laid.getLineTop(i) + pad..laid.getLineBottom(i) + pad
            }
            val follow = when {
                window == 0 -> null
                now !== words && now != words || laid.size.width != width -> chosen.end
                chosen == selection -> chosen.end.takeIf { shown < window && inSight(line(it), at, window) }
                chosen.collapsed || chosen.start == selection.start -> chosen.end
                chosen.end == selection.end -> chosen.start
                // Both ends moved ("Select all", a word): the view stays when any of it is in sight.
                line(chosen.min).start < at + shown && line(chosen.max).endInclusive > at -> null
                else -> chosen.min
            }
            at = when {
                window == 0 -> line(chosen.end).start - pad
                follow != null -> scrollShowing(line(follow), at, shown, pad)
                else -> at
            }
            window = shown
            selection = chosen
            words = now
            width = laid.size.width
        }
        at = at.coerceIn(0f, most)
        return at.roundToInt()
    }
}

/** Whether [line] can be seen (at least half of it) in a window of [window] px that is [at] px down. */
private fun inSight(line: ClosedFloatingPointRange<Float>, at: Float, window: Int): Boolean =
    ((line.start + line.endInclusive) / 2).let { it > at && it < at + window }

/**
 * Where a window of [window] px, now [at] px down, has to be to show [line] with [margin] px to
 * spare: as near as possible, [at] itself when the line is in sight already.
 */
internal fun scrollShowing(line: ClosedFloatingPointRange<Float>, at: Float, window: Int, margin: Float): Float {
    val spare = margin.coerceAtMost((window - (line.endInclusive - line.start)) / 2).coerceAtLeast(0f)
    return when {
        line.endInclusive + spare > at + window -> line.endInclusive + spare - window
        line.start - spare < at -> line.start - spare
        else -> at
    }
}
