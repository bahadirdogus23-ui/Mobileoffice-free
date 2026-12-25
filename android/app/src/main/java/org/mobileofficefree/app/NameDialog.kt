package org.mobileofficefree.app

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.flow.first

/**
 * For the field a dialog is opened to type in: it has the keyboard at once. Used inside the
 * dialog's content, whose window has to be there, and in front, before Android gives it one
 * (asked for from outside, the keyboard did not come and the field had to be tapped first).
 */
@Composable
internal fun Modifier.takesKeyboard(): Modifier {
    val focus = remember { FocusRequester() }
    val window = LocalWindowInfo.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        snapshotFlow { window.isWindowFocused }.first { it }
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    return focusRequester(focus)
}

/** [text] with all of it selected, so typing replaces it and an arrow key or a tap goes into it. */
internal fun allSelected(text: String) = TextFieldValue(text, TextRange(0, text.length))

/**
 * Asks for a name (a sheet's, a measurement's, the person's own): the one it has now is selected,
 * and the keyboard's "Done" confirms. [problem] says why a name cannot be taken (a string of the
 * app), null when it can.
 */
@Composable
internal fun NameDialog(
    title: String,
    name: String,
    onDismiss: () -> Unit,
    onName: (String) -> Unit,
    label: String? = null,
    confirm: String = stringResource(R.string.ok),
    longest: Int = 200,
    mayBeEmpty: Boolean = false,
    problem: (String) -> Int? = { null },
) {
    var value by remember { mutableStateOf(allSelected(name)) }
    val typed = value.text.trim()
    val why = if (typed == name) null else problem(typed)
    val ready = why == null && (mayBeEmpty || typed.isNotEmpty())
    val done = {
        if (ready) {
            onDismiss()
            if (typed != name) onName(typed)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { if (it.text.length <= longest || it.text.length < value.text.length) value = it },
                label = label?.let { { Text(it) } },
                singleLine = true,
                isError = why != null,
                supportingText = why?.let { { Text(stringResource(it)) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier.takesKeyboard(),
            )
        },
        confirmButton = { TextButton(enabled = ready, onClick = done) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
