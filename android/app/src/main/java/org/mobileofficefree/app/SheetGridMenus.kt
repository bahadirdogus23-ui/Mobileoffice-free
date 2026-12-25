package org.mobileofficefree.app

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/**
 * The menu of a held row number ([rows]) or column letter, opened at [at] in the grid: insert,
 * delete, hide and show the chosen lines, their height or width, and fitting them to their
 * contents. Every choice is a GridCraft command through the view model.
 */
@Composable
internal fun SheetHeaderMenu(vm: SheetViewModel, rows: Boolean, at: Offset, onDismiss: () -> Unit) {
    var sizing by remember { mutableStateOf(false) }
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
        DropdownMenu(expanded = !sizing, onDismissRequest = onDismiss) {
            if (rows) {
                MenuAction(R.string.header_insert_rows, onDismiss) { vm.lines(rows = true, insert = true) }
                MenuAction(R.string.header_delete_rows, onDismiss) { vm.lines(rows = true, insert = false) }
                HorizontalDivider()
                MenuAction(R.string.header_hide_rows, onDismiss) { vm.hideLines(rows = true) }
                MenuAction(R.string.header_unhide_rows, onDismiss) { vm.unhideLines(rows = true) }
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.header_row_height)) }, onClick = { sizing = true })
                MenuAction(R.string.header_autofit_rows, onDismiss) { vm.autofitRows() }
            } else {
                MenuAction(R.string.header_insert_cols, onDismiss) { vm.lines(rows = false, insert = true) }
                MenuAction(R.string.header_delete_cols, onDismiss) { vm.lines(rows = false, insert = false) }
                HorizontalDivider()
                MenuAction(R.string.header_hide_cols, onDismiss) { vm.hideLines(rows = false) }
                MenuAction(R.string.header_unhide_cols, onDismiss) { vm.unhideLines(rows = false) }
                HorizontalDivider()
                DropdownMenuItem(text = { Text(stringResource(R.string.header_col_width)) }, onClick = { sizing = true })
                MenuAction(R.string.header_autofit_cols, onDismiss) { vm.autofitColumns() }
            }
        }
    }
    if (sizing) LineSizeDialog(vm, rows, onDismiss)
}

/** A menu line that closes the menu and does [action]. */
@Composable
private fun MenuAction(label: Int, onDismiss: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
        onDismiss()
        action()
    })
}

/**
 * Excel's Row Height (points) or Column Width (characters) for the chosen lines, starting from
 * the first one's size.
 */
@Composable
private fun LineSizeDialog(vm: SheetViewModel, rows: Boolean, onDismiss: () -> Unit) {
    val turkish = vm.turkish
    var text by remember {
        val s = vm.sheetState
        val now = if (s == null) {
            0.0
        } else {
            val b = selectionBounds(s)
            if (rows) heightPoints(s.rows.size(b[0])) else widthChars(s.columns.size(b[1]))
        }
        mutableStateOf(allSelected(sizeText(now, turkish)))
    }
    val value = parseLineSize(text.text, rows)
    val apply = {
        if (value != null) {
            onDismiss()
            vm.setLineSize(rows, value)
        }
    }
    val limit = sizeText(if (rows) 409.5 else 255.0, turkish)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (rows) R.string.header_row_height else R.string.header_col_width)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(if (rows) R.string.line_size_points else R.string.line_size_chars)) },
                singleLine = true,
                isError = value == null,
                supportingText = if (value == null) {
                    { Text(stringResource(R.string.line_size_invalid, limit)) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { apply() }),
                modifier = Modifier.takesKeyboard(),
            )
        },
        confirmButton = {
            TextButton(onClick = apply, enabled = value != null) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
