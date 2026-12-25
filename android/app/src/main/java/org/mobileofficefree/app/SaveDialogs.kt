package org.mobileofficefree.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * The one "unsaved changes" question every editor asks before leaving (closing the file, or the
 * text editor's "Done"). It offers exactly: "Save" over the opened file ([onSave]; left out when
 * that is not allowed, with [blockedReason] saying why in one line), "Save as…" a new file,
 * "Exit without saving", and "Keep editing" (also a tap outside or Back), which stays.
 */
@Composable
internal fun UnsavedChangesDialog(
    onSave: (() -> Unit)?,
    blockedReason: String?,
    onSaveAs: () -> Unit,
    onDiscard: () -> Unit,
    onStay: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(stringResource(R.string.unsaved_title)) },
        text = {
            Column {
                Text(stringResource(R.string.unsaved_body))
                if (onSave == null && blockedReason != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(blockedReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        // One column of buttons, the safest first: four side by side do not fit a phone, and a
        // wrapped row made the old "Cancel / Don't save / Save as" hard to tell apart.
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onSave != null) {
                    Button(onClick = onSave) { Text(stringResource(R.string.save)) }
                    OutlinedButton(onClick = onSaveAs) { Text(stringResource(R.string.save_as)) }
                } else {
                    Button(onClick = onSaveAs) { Text(stringResource(R.string.save_as)) }
                }
                TextButton(onClick = onDiscard) {
                    Text(stringResource(R.string.leave_discard), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = onStay) { Text(stringResource(R.string.leave_stay)) }
            }
        },
    )
}

/**
 * "Save" on a file the engine cannot write back in its own format (an .xls, .csv, .ods, .doc,
 * .ppt…): before the system's "Save as" opens, says in plain words that a new [target] copy is
 * made and that the opened file stays as it is. Offers "Save as (.[target])" and "Cancel" (also a
 * tap outside or Back). [alsoNote] is a second reason, such as a file not read whole.
 */
@Composable
internal fun SaveAsCopyDialog(
    ext: String,
    target: String,
    alsoNote: String?,
    onSaveAs: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.save_copy_title)) },
        text = {
            Column {
                Text(stringResource(R.string.save_copy_body, formatName(ext), ".$target"))
                if (alsoNote != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(alsoNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { Button(onClick = onSaveAs) { Text(stringResource(R.string.save_copy_confirm, ".$target")) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.save_copy_cancel)) } },
    )
}

/**
 * "Save as" for a document that can be written in more than one format (a UYAP UDF: as UDF or as
 * Word): which one. Each choice shows the name the new file is offered under ([fileName] with
 * that extension). Cancel (also a tap outside or Back) saves nothing.
 */
@Composable
internal fun SaveFormatDialog(
    formats: List<ExportFormat>,
    fileName: String,
    onPick: (ExportFormat) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.save_format_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                formats.forEachIndexed { i, format ->
                    val label = "${format.label}: ${convertedName(fileName, format.ext)}"
                    if (i == 0) {
                        Button(onClick = { onPick(format) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    } else {
                        OutlinedButton(onClick = { onPick(format) }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Before a file is written in a format that cannot keep everything the document holds (a UDF:
 * some lists, links, comments, its e-signature…): says what the saved file will not have ([lost],
 * one line each), and offers "Save anyway" and "Cancel" (also a tap outside or Back). AGENTS.md
 * invariant 4: what is not kept is shown before it is lost.
 */
@Composable
internal fun SaveLossDialog(
    ext: String,
    lost: List<String>,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.save_loss_title, ext.uppercase(Locale.ROOT))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.save_loss_body, ext.uppercase(Locale.ROOT)))
                for (line in lost) Text("• $line", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = onSave) { Text(stringResource(R.string.save_loss_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * After a write over the file [name] failed partway (see [SafeSave]): the file may be cut short,
 * and the app kept the original. Offers putting it back ([onRestore]), saving it elsewhere
 * ([onSaveElsewhere]), sharing it ([onShare]) and closing ([onClose], also a tap outside or Back;
 * the original stays kept for a while).
 */
@Composable
internal fun BackupOfferDialog(
    name: String,
    appEnded: Boolean,
    onRestore: () -> Unit,
    onSaveElsewhere: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.backup_title)) },
        text = { Text(stringResource(if (appEnded) R.string.backup_body_app_ended else R.string.backup_body, name)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(onClick = onRestore) { Text(stringResource(R.string.backup_restore)) }
                OutlinedButton(onClick = onSaveElsewhere) { Text(stringResource(R.string.backup_save_elsewhere)) }
                TextButton(onClick = onShare) { Text(stringResource(R.string.share)) }
                TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
            }
        },
    )
}

/** What a file with extension [ext] is called for the person: "old Excel (.xls)", "CSV (.csv)"… */
@Composable
private fun formatName(ext: String): String {
    val dotted = "." + ext.lowercase(Locale.ROOT)
    return when (ext.lowercase(Locale.ROOT)) {
        "xls", "xlt" -> stringResource(R.string.format_old_excel, dotted)
        "xlsb" -> stringResource(R.string.format_binary_excel, dotted)
        "doc", "dot" -> stringResource(R.string.format_old_word, dotted)
        "ppt", "pps", "pot" -> stringResource(R.string.format_old_powerpoint, dotted)
        "ods", "odp", "odt", "fods" -> stringResource(R.string.format_opendocument, dotted)
        "csv", "tsv", "txt" -> stringResource(R.string.format_delimited, dotted)
        else -> dotted
    }
}

/**
 * "Share" while the open document has unsaved changes: what goes out is the file as last saved,
 * so the person chooses first. "Save and share" ([onSaveAndShare]: saves over the opened file the
 * usual way, then shares it; left out when the file cannot be saved over, with [blockedReason]
 * saying why), "Share last saved" ([onShareSaved]) and "Cancel" (also a tap outside or Back).
 */
@Composable
internal fun ShareUnsavedDialog(
    onSaveAndShare: (() -> Unit)?,
    blockedReason: String?,
    onShareSaved: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.share_unsaved_title)) },
        text = {
            Column {
                Text(stringResource(R.string.share_unsaved_body))
                if (onSaveAndShare == null && blockedReason != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(blockedReason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onSaveAndShare != null) {
                    Button(onClick = onSaveAndShare) { Text(stringResource(R.string.share_save_and_share)) }
                    OutlinedButton(onClick = onShareSaved) { Text(stringResource(R.string.share_last_saved)) }
                } else {
                    Button(onClick = onShareSaved) { Text(stringResource(R.string.share_last_saved)) }
                }
                TextButton(onClick = onCancel) { Text(stringResource(R.string.share_cancel)) }
            }
        },
    )
}
