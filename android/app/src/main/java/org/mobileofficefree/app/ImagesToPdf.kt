package org.mobileofficefree.app

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.picturesToPdfFile

/**
 * "Pictures to PDF": pick pictures, choose A4 pages or the pictures' own size, save the new PDF
 * and open it. Returns the action that starts it.
 */
@Composable
fun rememberImagesToPdf(onOpen: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var fitA4 by remember { mutableStateOf(true) }
    var working by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(CreateFile()) { dest ->
        val images = picked
        picked = emptyList()
        if (dest == null || images.isEmpty()) return@rememberLauncherForActivityResult
        working = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    val names = images.map { runCatching { FileInfo.of(resolver, it).name }.getOrDefault("resim") }
                    writePicturesPdf(resolver, dest, names, fitA4) { pictureForPdf(context, images[it], names[it]) }
                }.onFailure { discardEmpty(context, dest) }
            }
            working = false
            result.fold(
                onSuccess = { onOpen(dest) },
                onFailure = { Toast.makeText(context, resources.getString(R.string.save_failed, saveProblem(context, it)), Toast.LENGTH_LONG).show() },
            )
        }
    }
    var choosing by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            picked = uris
            choosing = true
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = {
                choosing = false
                picked = emptyList()
            },
            title = { Text(stringResource(R.string.images_to_pdf)) },
            text = {
                Column {
                    Text(pluralStringResource(R.plurals.images_picked, picked.size, picked.size))
                    // The pages in order: hold one and drag it to move it; ✕ takes it out.
                    Text(stringResource(R.string.pages_drag_hint), style = MaterialTheme.typography.bodySmall)
                    PageOrder(picked, onChange = { picked = it })
                    for ((a4, label) in listOf(true to R.string.images_a4, false to R.string.images_own_size)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = fitA4 == a4, role = Role.RadioButton) { fitA4 = a4 },
                        ) {
                            RadioButton(selected = fitA4 == a4, onClick = null)
                            Text(stringResource(label), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = picked.isNotEmpty(), onClick = {
                    choosing = false
                    save.launch(CreateFile.Request(resources.getString(R.string.images_pdf_name), "application/pdf"))
                }) { Text(stringResource(R.string.create)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    choosing = false
                    picked = emptyList()
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    if (working) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            text = { Text(stringResource(R.string.images_working)) },
        )
    }
    return { if (!working) pick.launch(arrayOf("image/*")) }
}

/**
 * A PDF of pictures ([names], each given by [read]), one per page, written into the new file [dest].
 * Phone photos are up to tens of megabytes each: all of them together never fit the Java heap.
 */
internal fun writePicturesPdf(resolver: ContentResolver, dest: Uri, names: List<String>, fitA4: Boolean, read: (Int) -> FileBytes) {
    val files = ArrayList<FileBytes>(names.size)
    try {
        for (i in names.indices) files += read(i)
        picturesToPdfFile(names, files, fitA4).use { pdf ->
            resolver.openOutputStream(dest, "wt")?.use(pdf::writeTo) ?: error("cannot write")
        }
    } finally {
        files.forEach { it.close() }
    }
}

/** [list] with the item at [from] moved to [to]. */
internal fun <T> moved(list: List<T>, from: Int, to: Int): List<T> {
    if (from !in list.indices) return list
    val out = list.toMutableList()
    val item = out.removeAt(from)
    out.add(to.coerceIn(0, out.size), item)
    return out
}

/** The picked pictures as a row of pages; a long press picks one up to drag it elsewhere. */
@Composable
private fun PageOrder(pages: List<Uri>, onChange: (List<Uri>) -> Unit) {
    val step = with(LocalDensity.current) { (THUMB_WIDTH + THUMB_GAP).toPx() }
    var dragging by remember { mutableStateOf<Uri?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(pages)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(THUMB_GAP),
    ) {
        current.forEachIndexed { i, uri ->
            val lifted = dragging == uri
            Box(
                Modifier
                    .zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer {
                        translationX = if (lifted) offset else 0f
                        scaleX = if (lifted) 1.06f else 1f
                        scaleY = if (lifted) 1.06f else 1f
                        shadowElevation = if (lifted) 12f else 0f
                    }
                    .pointerInput(uri) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragging = uri; offset = 0f },
                            onDragEnd = {
                                val from = current.indexOf(uri)
                                val to = from + (offset / step).roundToInt()
                                dragging = null
                                offset = 0f
                                if (from >= 0 && to != from) onChange(moved(current, from, to))
                            },
                            onDragCancel = { dragging = null; offset = 0f },
                        ) { change, amount ->
                            change.consume()
                            offset += amount.x
                        }
                    },
            ) {
                PageThumb(uri, i + 1, onRemove = { onChange(current.filterIndexed { k, _ -> k != i }) })
            }
        }
    }
}

/** One picked picture as page [number], with a button to take it out. */
@Composable
private fun PageThumb(uri: Uri, number: Int, onRemove: () -> Unit) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { runCatching { thumbnail(context, uri) }.getOrNull()?.asImageBitmap() }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(THUMB_WIDTH)) {
        Box(
            Modifier.size(THUMB_WIDTH, 112.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(number.toString(), style = MaterialTheme.typography.labelLarge)
            BadoIconButton(BadoIcons.Close, stringResource(R.string.a11y_remove), onClick = onRemove)
        }
    }
}

private val THUMB_WIDTH = 84.dp
private val THUMB_GAP = 10.dp

/** A small copy of the picture at [uri], upright as its page will be, for the page list. */
private fun thumbnail(context: Context, uri: Uri): Bitmap? = uprightPicture(THUMB_SIDE) { context.contentResolver.openInputStream(uri) }

/** The picture at [uri], called [name], as the PDF engine reads it: the file itself or, of a kind it has no reader for (HEIC, WebP…), a JPEG or PNG of it. */
internal fun pictureForPdf(context: Context, uri: Uri, name: String): FileBytes {
    val file = context.contentResolver.wholeFile(uri)
    if (pdfEngineReads(file.chunk(0UL, PICTURE_HEAD_BYTES))) return file
    file.close()
    return (documentPicture(context, uri) ?: error(context.getString(R.string.picture_unreadable_named, name))).bytes.wholeFile()
}

/** Whether a picture starting with [head] is a JPEG, PNG, GIF, BMP, TIFF or JPEG 2000, which the PDF engine reads itself. */
internal fun pdfEngineReads(head: ByteArray): Boolean = PDF_ENGINE_PICTURES.any { start -> head.size >= start.length && start.indices.all { head[it] == start[it].code.toByte() } }

private val PDF_ENGINE_PICTURES = listOf("\u00FF\u00D8", "\u0089PNG", "GIF8", "BM", "II*\u0000", "MM\u0000*", "\u0000\u0000\u0000\u000CjP", "\u00FF\u004F\u00FF\u0051")
private const val PICTURE_HEAD_BYTES = 16u

private const val THUMB_SIDE = 240
