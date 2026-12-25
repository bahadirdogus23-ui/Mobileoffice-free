package org.mobileofficefree.app

import java.util.Locale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation

/** The files whose formats can carry a password (as Office puts it on them), by their names. */
internal fun canCarryPassword(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("docx", "docm", "xlsx", "xlsm", "pptx", "pptm", "ppsx")

/**
 * Asks for a password; [problem] (a wrong password…) is shown in the error colour. One being put
 * on a file is asked for [twice]: a slip of the finger would lock the person out of it.
 */
@Composable
fun PasswordDialog(
    title: String,
    message: String?,
    problem: String?,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    twice: Boolean = false,
) {
    var text by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val ready = text.isNotEmpty() && (!twice || again == text)
    val confirmed = { if (ready) onConfirm(text) }
    val hidden = if (visible) VisualTransformation.None else PasswordVisualTransformation()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                message?.let { Text(it) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.password)) },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = problem?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                    visualTransformation = hidden,
                    trailingIcon = {
                        TextButton(onClick = { visible = !visible }) {
                            Text(stringResource(if (visible) R.string.hide else R.string.show))
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (twice) ImeAction.Next else ImeAction.Done),
                    keyboardActions = if (twice) KeyboardActions.Default else KeyboardActions(onDone = { confirmed() }),
                    modifier = Modifier.takesKeyboard(),
                )
                if (twice) {
                    // Said once as much has been typed as the first time: not at every letter.
                    val differs = again.isNotEmpty() && again != text && (again.length >= text.length || !text.startsWith(again))
                    OutlinedTextField(
                        value = again,
                        onValueChange = { again = it },
                        label = { Text(stringResource(R.string.password_again)) },
                        singleLine = true,
                        isError = differs,
                        supportingText = if (differs) { { Text(stringResource(R.string.passwords_differ)) } } else null,
                        visualTransformation = hidden,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirmed() }),
                    )
                }
            }
        },
        confirmButton = { TextButton(enabled = ready, onClick = { confirmed() }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** "Password" of an open document: puts one on the file it will be saved to, or takes it off ([isProtected]). */
@Composable
internal fun FilePasswordDialog(isProtected: Boolean, onDismiss: () -> Unit, onProtect: (String) -> Unit, onUnprotect: () -> Unit) {
    if (isProtected) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.unprotect_title)) },
            text = { Text(stringResource(R.string.unprotect_body)) },
            confirmButton = {
                TextButton(onClick = {
                    onDismiss()
                    onUnprotect()
                }) { Text(stringResource(R.string.unprotect)) }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        )
    } else {
        PasswordDialog(
            title = stringResource(R.string.protect_title),
            message = stringResource(R.string.protect_body),
            problem = null,
            confirm = stringResource(R.string.protect),
            onDismiss = onDismiss,
            onConfirm = {
                onDismiss()
                onProtect(it)
            },
            twice = true,
        )
    }
}

/** A file that asks for its password before it opens; [name]: which one, when known. */
@Composable
internal fun UnlockDialog(name: String?, wrong: Boolean, onDismiss: () -> Unit, onPassword: (String) -> Unit) = PasswordDialog(
    title = stringResource(R.string.locked_title),
    message = if (name == null) stringResource(R.string.locked_body) else stringResource(R.string.locked_body_named, name),
    problem = if (wrong) stringResource(R.string.wrong_password) else null,
    confirm = stringResource(R.string.unlock_open),
    onDismiss = onDismiss,
    onConfirm = onPassword,
)
