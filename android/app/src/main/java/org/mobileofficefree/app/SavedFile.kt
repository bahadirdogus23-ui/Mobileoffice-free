package org.mobileofficefree.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A new file the app has just written where the person chose (a conversion, extracted pages, a
 * smaller copy): offered to be opened or shared at once, instead of being looked for again.
 * [note] adds a line (the sizes before and after).
 */
data class SavedFile(val uri: Uri, val name: String, val mime: String?, val note: String? = null) {
    /** Whether the app can show it itself. */
    val opens: Boolean get() = DocumentKind.of(name, mime) != DocumentKind.OTHER

    companion object {
        /** The file at [uri] by the name it was saved under (the system's save screen lets it be changed), else [suggested]. */
        suspend fun at(context: Context, uri: Uri, suggested: String, mime: String?, note: String? = null): SavedFile {
            val name = withContext(Dispatchers.IO) { runCatching { FileInfo.of(context.contentResolver, uri).name }.getOrDefault(suggested) }
            return SavedFile(uri, name, mime, note)
        }
    }
}

/**
 * Opens [uri] in this app over the screen shown, as "Open with" from another app would: a screen
 * of its own, so the open document stays as it is underneath and Back returns to it. (Handed to
 * the screen already shown, the new file would open behind the document it lies under.)
 */
fun openOverThis(context: Context, uri: Uri, mime: String?) {
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime)
        .setClass(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    runCatching { context.startActivity(view) }
}

/** "Saved: Rapor.pdf" with "Open" and "Share"; nothing while [saved] is null. */
@Composable
fun SavedFileOffer(saved: SavedFile?, onDone: () -> Unit) {
    if (saved == null) return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.saved)) },
        text = {
            Column {
                Text(saved.name, style = MaterialTheme.typography.bodyLarge)
                if (saved.note != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(saved.note, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Row {
                BadoButton(stringResource(R.string.share), onClick = {
                    onDone()
                    Share.file(context, saved.uri, saved.name, saved.mime)
                }, kind = BadoButtonKind.QUIET)
                if (saved.opens) {
                    BadoButton(stringResource(R.string.open_short), onClick = {
                        onDone()
                        openOverThis(context, saved.uri, saved.mime)
                    }, kind = BadoButtonKind.QUIET)
                }
            }
        },
        dismissButton = { BadoButton(stringResource(R.string.close), onClick = onDone, kind = BadoButtonKind.QUIET) },
    )
}
