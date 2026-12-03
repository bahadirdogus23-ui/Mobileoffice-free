package org.mobileofficefree.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Saving a workbook made from measurements or a document's table (docs/VIZYON.md #10): the
 * system's save screen, the file written whole with "wt", then an offer to open it in the app's
 * own spreadsheet viewer. The workbook itself is built by the engine bridge (`measurementsXlsx`,
 * `tableXlsx`), never by hand here.
 */
object XlsxExport {
    const val MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    /** Writes [bytes] over [uri] ("wt" truncates: some providers would keep an old file's tail). */
    suspend fun write(context: Context, uri: Uri, bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null }.getOrDefault(false)
    }

    /** Opens [uri] in this app (its spreadsheet viewer), as "Open with" from another app would. */
    fun openHere(context: Context, uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, MIME)
            .setClass(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { context.startActivity(view) }
    }

    /** "Rapor.docx" and "tablo" → "Rapor-tablo.xlsx". */
    fun fileName(documentName: String, what: String): String = documentName.substringBeforeLast('.') + "-" + what + ".xlsx"
}

/**
 * Remembers an "Excel'e aktar" action: calling the returned function with a file name opens the
 * system's save screen; once a place is chosen, [build] makes the workbook (it runs in a
 * coroutine: it must move engine work to the right thread itself) and the file is written. A
 * dialog then offers to open it in the app's spreadsheet viewer. [build] returning null (or
 * failing) shows that saving failed.
 */
@Composable
fun rememberXlsxSaver(build: suspend () -> ByteArray?): (String) -> Unit {
    val context = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val currentBuild by rememberUpdatedState(build)
    var saved by remember { mutableStateOf<Uri?>(null) }
    val launcher = rememberLauncherForActivityResult(CreateFile()) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = runCatching { currentBuild() }.getOrNull()
                val ok = bytes != null && XlsxExport.write(context, uri, bytes)
                if (ok) {
                    saved = uri
                } else {
                    Toast.makeText(context, res.getString(R.string.save_failed, "Excel"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    saved?.let { uri ->
        AlertDialog(
            onDismissRequest = { saved = null },
            title = { Text(stringResource(R.string.xlsx_saved_title)) },
            text = { Text(stringResource(R.string.xlsx_saved_body)) },
            confirmButton = {
                BadoButton(stringResource(R.string.xlsx_open_here), onClick = {
                    saved = null
                    XlsxExport.openHere(context, uri)
                }, kind = BadoButtonKind.QUIET)
            },
            dismissButton = { BadoButton(stringResource(R.string.close), onClick = { saved = null }, kind = BadoButtonKind.QUIET) },
        )
    }
    return { name: String -> launcher.launch(CreateFile.Request(name, XlsxExport.MIME)) }
}
