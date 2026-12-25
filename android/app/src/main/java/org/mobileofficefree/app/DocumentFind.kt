package org.mobileofficefree.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The find bar of Word, PDF, slides and plain text: the words, which match of how many ([status])
 * and the arrows to the previous and next one. Opened empty it takes the keyboard at once; the
 * keyboard's "Search" key puts the keyboard away, so the place found can be read. Back closes the
 * bar first, not the document (the screens' BackHandler).
 */
@Composable
internal fun DocumentFindBar(query: String, onQuery: (String) -> Unit, hint: String, status: String, found: Boolean, onStep: (Int) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // Opened with words in it (from a search inside files), the place found matters, not the keyboard.
        if (query.isEmpty()) runCatching { focus.requestFocus() }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text(hint) },
            singleLine = true,
            trailingIcon = if (query.isEmpty()) {
                null
            } else {
                {
                    BadoIconButton(BadoIcons.Close, stringResource(R.string.a11y_clear_search), onClick = {
                        onQuery("")
                        runCatching { focus.requestFocus() }
                    })
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier.weight(1f).focusRequester(focus),
        )
        Text(
            status,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 56.dp).padding(horizontal = 4.dp),
        )
        BadoIconButton(BadoIcons.ChevronUp, stringResource(R.string.a11y_previous_match), onClick = { onStep(-1) }, enabled = found)
        BadoIconButton(BadoIcons.ChevronDown, stringResource(R.string.a11y_next_match), onClick = { onStep(1) }, enabled = found)
    }
}
