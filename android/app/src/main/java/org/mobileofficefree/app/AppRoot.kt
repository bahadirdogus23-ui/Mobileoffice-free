package org.mobileofficefree.app

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Routes between the home screen and the open document, and shows one-shot messages. */
@Composable
fun AppRoot(home: HomeViewModel, sheet: SheetViewModel, word: WordViewModel, pdf: PdfViewModel, slides: SlidesViewModel, cad: CadViewModel, tiff: TiffViewModel, image: ImageViewModel, text: TextViewModel, archive: ArchiveViewModel, invoice: InvoiceViewModel, openRequest: Uri?, onOpenHandled: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val reading = remember { ReadingSettings(context) }
    var notice by remember { mutableStateOf<String?>(null) }
    var cadNotesSeen by remember(cad.state?.uri) { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    // A crash report from the last run, offered once for sharing.
    // Read off the main thread: file access must not hold up the first frames.
    var crashReport by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { Diagnostics.takeCrashReport(context) }?.let { crashReport = it }
    }
    // Originals kept before saves (SafeSave) go once old, also when nothing is saved for a while.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { OriginalBackups.offerInterrupted(context) }
            runCatching { OriginalBackups.store(context).prune(System.currentTimeMillis()) }
        }
    }
    // The kept update offer, old downloads and the daily update check (off the main thread; ADR-0007).
    LaunchedEffect(Unit) { UpdateController.start(context) }

    val scope = rememberCoroutineScope()
    // "Edit" on the home list: the file whose screen opens straight in its editing mode.
    var editRequest by remember { mutableStateOf<Uri?>(null) }
    // The name of the file being opened, said while the person waits for it.
    var openingName by remember { mutableStateOf<String?>(null) }
    // [find]: words to look for once the document is shown (opened from a search inside files).
    val openDocument: (Uri, Boolean, String?) -> Unit = { uri, edit, find ->
        scope.launch {
            val resolver = context.contentResolver
            // The provider is asked off the main thread: a slow one (a cloud drive, a large
            // archive) must not freeze the screen while it answers.
            val (found, unreadable) = withContext(Dispatchers.IO) {
                val read = runCatching { FileInfo.of(resolver, uri) }
                // A file that cannot be read is not an unsupported type: say what went wrong.
                val problem = if (read.getOrNull()?.kind == DocumentKind.OTHER) {
                    runCatching { resolver.openInputStream(uri)?.close() ?: error("no data") }.exceptionOrNull()
                } else {
                    null
                }
                read to problem
            }
            val info = found.getOrNull()
            if (unreadable != null) notice = resources.getString(R.string.open_failed, openProblem(context, unreadable))
            found.exceptionOrNull()?.let { notice = resources.getString(R.string.open_failed, openProblem(context, it)) }
            if (info == null || unreadable != null) return@launch
            // Set in the same main-thread step as open(), which marks its screen as loading:
            // the effect below waits for the screen and then starts editing.
            editRequest = if (edit && info.kind in setOf(DocumentKind.WORD, DocumentKind.SLIDES, DocumentKind.TEXT)) uri else null
            openingName = info.name
            when (info.kind) {
                DocumentKind.WORD -> word.open(uri)
                DocumentKind.SHEET -> sheet.open(uri)
                DocumentKind.PDF -> pdf.open(uri)
                DocumentKind.CAD -> cad.open(uri)
                DocumentKind.TIFF -> tiff.open(uri)
                DocumentKind.IMAGE -> image.open(uri)
                DocumentKind.TEXT -> text.open(uri)
                DocumentKind.ARCHIVE -> archive.open(uri)
                DocumentKind.INVOICE -> invoice.open(uri)
                // PPTX/PPSX/POTX natively; legacy .ppt and .odp are imported (saved as .pptx).
                DocumentKind.SLIDES -> slides.open(uri)
                else -> notice = resources.getString(R.string.unsupported_file)
            }
            // After open(), which forgets an earlier request: the screen takes it once shown.
            if (!find.isNullOrBlank()) {
                when (info.kind) {
                    DocumentKind.WORD -> word.requestFind(find)
                    DocumentKind.PDF -> pdf.requestFind(find)
                    DocumentKind.SLIDES -> slides.requestFind(find)
                    DocumentKind.SHEET -> sheet.requestFind(find)
                    DocumentKind.TEXT -> text.requestFind(find)
                    else -> Unit
                }
            }
        }
    }
    val openAny: (Uri) -> Unit = { openDocument(it, false, null) }
    val anyLoading = word.loading || slides.loading || text.loading
    val waitsForAnswer = editRequest.let { it != null && it in listOf(word.locked, slides.locked, word.memoryWarning?.uri, slides.memoryWarning?.uri) }
    LaunchedEffect(editRequest, anyLoading, waitsForAnswer, word.state?.uri, slides.state?.uri, text.state?.uri) {
        val wanted = editRequest ?: return@LaunchedEffect
        if (anyLoading) return@LaunchedEffect
        // Waiting for its password, or for "Open anyway": edited once it opens.
        if (waitsForAnswer) return@LaunchedEffect
        // Opened (or failed to open: then nothing matches and the request is dropped).
        when (wanted) {
            word.state?.uri -> if (!word.editing) word.startEditing(word.startPage, shown = word.startPage..word.startPage)
            slides.state?.uri -> slides.editing = true
            text.state?.uri -> if (!text.editing) text.startEditing()
        }
        editRequest = null
    }

    // A document brought here by another app (WhatsApp, mail, Files) or by "Open" after a save:
    // closing it goes back to where the person came from ([WayBack]), not to this app's home screen.
    var broughtHere by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openRequest) {
        openRequest?.let {
            broughtHere = true
            openAny(it)
            onOpenHandled()
        }
    }
    /** A problem the person sees: kept for the report, the screen pictured, "Report" offered. */
    suspend fun showProblem(text: String) {
        val shot = Diagnostics.problem(context, text)
        val action = snackbar.showSnackbar(text, actionLabel = resources.getString(R.string.report_action), duration = SnackbarDuration.Long)
        if (action == SnackbarResult.ActionPerformed) Diagnostics.emailReport(context, text, listOfNotNull(shot))
    }

    LaunchedEffect(sheet.message) {
        sheet.message?.let {
            snackbar.showSnackbar(it)
            sheet.consumeMessage()
        }
    }
    // "Saved" after "Save" on the way out: the document's own screen is gone by then.
    val say: (String) -> Unit = { Toast.makeText(context.applicationContext, it, Toast.LENGTH_LONG).show() }
    for (paged in listOf(word, pdf, slides, tiff)) {
        LaunchedEffect(paged, paged.notice, paged.state == null) {
            val late = paged.notice
            if (late != null && paged.state == null) {
                say(late)
                paged.consumeNotice()
            }
        }
    }
    LaunchedEffect(text.notice, text.state == null) {
        val late = text.notice
        if (late != null && text.state == null) {
            say(late)
            text.consumeNotice()
        }
    }
    for (paged in listOf(word, pdf, slides, tiff)) {
        LaunchedEffect(paged, paged.error) {
            paged.error?.let {
                showProblem(resources.getString(R.string.open_failed, it))
                paged.consumeError()
            }
        }
    }
    LaunchedEffect(cad.error) {
        cad.error?.let {
            showProblem(resources.getString(R.string.open_failed, it))
            cad.consumeError()
        }
    }
    LaunchedEffect(image.error) {
        image.error?.let {
            showProblem(resources.getString(R.string.open_failed, it))
            image.consumeError()
        }
    }
    LaunchedEffect(invoice.error) {
        invoice.error?.let {
            showProblem(resources.getString(R.string.open_failed, it))
            invoice.consumeError()
        }
    }
    LaunchedEffect(archive.error) {
        archive.error?.let {
            showProblem(resources.getString(R.string.open_failed, it))
            archive.consumeError()
        }
    }
    LaunchedEffect(text.error) {
        text.error?.let {
            showProblem(resources.getString(R.string.open_failed, it))
            text.consumeError()
        }
    }
    LaunchedEffect(notice) {
        notice?.let {
            // Opening failures are problems (pictured, with a "Report" action); other notices not.
            if (it.startsWith(resources.getString(R.string.open_failed, "").trim()) || it == resources.getString(R.string.unsupported_file)) {
                showProblem(it)
            } else {
                snackbar.showSnackbar(it)
            }
            notice = null
        }
    }

    // No insets here: each screen's top bar keeps clear of the status bar and its bottom bar (or
    // padding) of the navigation bar. Adding them here as well left empty bands at the top and bottom.
    Scaffold(contentWindowInsets = WindowInsets(0, 0, 0, 0), snackbarHost = { SnackbarHost(snackbar, Modifier.navigationBarsPadding()) }) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val sheetScreen = sheet.screen
            val wordState = word.state
            val pdfState = pdf.state
            val slidesState = slides.state
            val tiffState = tiff.state
            val cadState = cad.state
            val imageState = image.state
            val textState = text.state
            val archiveState = archive.state
            val invoiceState = invoice.state
            val opening = word.loading || pdf.loading || slides.loading || tiff.loading || cad.loading || image.loading || text.loading || archive.loading || invoice.loading || sheetScreen == Screen.Loading
            val showing = wordState != null || pdfState != null || slidesState != null || tiffState != null || cadState != null ||
                imageState != null || textState != null || archiveState != null || invoiceState != null || sheetScreen is Screen.Sheet
            // Only a document that was on show counts as closed: one that did not open leaves the home
            // screen with the reason. (Not kept past the app's own end: then nothing is open to close.)
            var seen by remember { mutableStateOf(false) }
            val way = if (seen && !showing && !opening && broughtHere) activity?.wayBack ?: WayBack.HOME else WayBack.HOME
            val leaving = way != WayBack.HOME
            LaunchedEffect(showing, opening, leaving) {
                when {
                    showing -> seen = true
                    leaving -> {
                        // Said on the way out: this screen's snackbar goes with it.
                        sheet.message?.let { say(it) }
                        activity?.goBack(way)
                    }
                    !opening -> seen = false
                }
            }
            // What is on screen, for the measurements (stutters and events are kept with it).
            Measurements.screen = when {
                // A document being opened was counted as the home screen (no document state yet).
                opening -> "Belge açılıyor"
                wordState != null -> if (word.editing) "Word (düzenleme)" else "Word"
                pdfState != null -> "PDF"
                slidesState != null -> if (slides.editing) "Sunu (düzenleme)" else "Sunu"
                tiffState != null -> "TIFF"
                cadState != null -> "CAD"
                imageState != null -> "Resim"
                textState != null -> "Metin"
                invoiceState != null -> "e-Fatura"
                sheetScreen is Screen.Sheet -> "Excel"
                archiveState != null -> "Arşiv"
                // Its own name: building and showing the report was counted as the home screen's stutters.
                showDiagnostics -> "Ölçümler"
                else -> HOME_SCREEN
            }
            when {
                opening -> Loading(openingName, onCancel = {
                    for (paged in listOf(word, pdf, slides, tiff)) paged.cancelOpen()
                    sheet.cancelOpen()
                    cad.cancelLoading()
                    text.cancelOpen()
                    if (image.loading) image.close()
                    if (archive.loading) archive.close()
                    if (invoice.loading) invoice.close()
                    editRequest = null
                })
                // The last frame before the screen under this one shows: no home screen, no scan.
                leaving -> Unit
                wordState != null -> PagedScreen(word, wordState, reading)
                pdfState != null -> PagedScreen(pdf, pdfState, reading)
                slidesState != null -> PagedScreen(slides, slidesState, reading)
                tiffState != null -> PagedScreen(tiff, tiffState, reading)
                cadState != null -> CadScreen(cad, cadState)
                imageState != null -> ImageScreen(image, imageState)
                textState != null -> TextScreen(text, textState, reading)
                invoiceState != null -> InvoiceScreen(invoice, invoiceState)
                sheetScreen is Screen.Sheet -> SheetScreen(sheet, sheetScreen.state)
                // Below the viewers: closing a file opened from the archive comes back to its list.
                archiveState != null -> ArchiveScreen(archive, archiveState, onOpen = openAny)
                showDiagnostics -> DiagnosticsScreen(onBack = { showDiagnostics = false })
                else -> HomeScreen(
                    home = home,
                    // What is opened from here on closes back to this list.
                    onOpen = {
                        broughtHere = false
                        openAny(it)
                    },
                    onOpenAt = { uri, find ->
                        broughtHere = false
                        openDocument(uri, false, find)
                    },
                    onEdit = {
                        broughtHere = false
                        openDocument(it, true, null)
                    },
                    onNewSheet = {
                        broughtHere = false
                        openingName = null
                        sheet.newBlank()
                    },
                    onOpenUnsaved = {
                        broughtHere = false
                        openingName = null
                        sheet.openUnsaved(it)
                    },
                    onDiagnostics = { showDiagnostics = true },
                    engineVersion = sheet.engineVersion,
                    onNeedEngineVersion = sheet::loadEngineVersion,
                    reading = reading,
                )
            }
        }
    }

    cad.state?.notes?.takeIf { it.isNotEmpty() && !cadNotesSeen }?.let { notes ->
        AlertDialog(
            onDismissRequest = { cadNotesSeen = true },
            confirmButton = { TextButton(onClick = { cadNotesSeen = true }) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.import_notes)) },
            text = { Text(notes.take(5).joinToString("\n\n")) },
        )
    }
    cad.memoryWarning?.let { MemoryDialog(it, onOpen = cad::openAnyway, onCancel = cad::cancelOpen) }
    for (paged in listOf(word, slides, tiff)) {
        paged.memoryWarning?.let { MemoryDialog(it, onOpen = paged::openAnyway, onCancel = paged::cancelMemoryWarning) }
    }
    sheet.memoryWarning?.let { MemoryDialog(it, onOpen = sheet::openAnyway, onCancel = sheet::cancelMemoryWarning) }
    for (paged in listOf(pdf, word, slides)) {
        if (paged.locked != null) UnlockDialog(openingName, paged.wrongPassword, paged::cancelUnlock, paged::unlock)
    }
    if (sheet.locked != null) UnlockDialog(openingName, sheet.wrongPassword, sheet::cancelUnlock, sheet::unlock)
    crashReport?.let { report ->
        val crashSummary = stringResource(R.string.report_summary_crash)
        AlertDialog(
            onDismissRequest = { crashReport = null },
            title = { Text(stringResource(R.string.crash_title)) },
            text = { Text(stringResource(R.string.crash_body)) },
            confirmButton = {
                TextButton(onClick = {
                    crashReport = null
                    Diagnostics.emailReport(context, "$crashSummary\n\n$report")
                }) { Text(stringResource(R.string.report_email)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        crashReport = null
                        shareText(context, report)
                    }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = { crashReport = null }) { Text(stringResource(R.string.close)) }
                }
            },
        )
    }
    // A save that failed partway over a file whose original SafeSave kept: offered back.
    val backupElsewhere = rememberLauncherForActivityResult(CreateFile()) { dest ->
        val failed = OriginalBackups.offered
        if (dest != null && failed != null) {
            scope.launch {
                val written = withContext(Dispatchers.IO) { runCatching { OriginalBackups.saveCopy(context, failed, dest) } }
                notice = written.fold(
                    onSuccess = { resources.getString(R.string.saved) },
                    onFailure = { resources.getString(R.string.save_failed, saveProblem(context, it)) },
                )
                if (written.isSuccess) OriginalBackups.dismiss()
            }
        }
    }
    OriginalBackups.offered?.let { failed ->
        BackupOfferDialog(
            name = failed.name,
            appEnded = failed.ended,
            onRestore = {
                OriginalBackups.dismiss()
                scope.launch {
                    val restored = withContext(Dispatchers.IO) { runCatching { OriginalBackups.restore(context, failed) } }
                    notice = restored.fold(
                        onSuccess = { resources.getString(R.string.backup_restored) },
                        onFailure = { resources.getString(R.string.backup_restore_failed, saveProblem(context, it).trimEnd('.')) },
                    )
                    // Still not back: the offer stays.
                    if (restored.isFailure) OriginalBackups.offer(failed)
                }
            },
            onSaveElsewhere = {
                backupElsewhere.launch(CreateFile.Request(failed.name, Share.mimeFromName(failed.name) ?: "application/octet-stream", near = failed.dest))
            },
            onShare = {
                val shared = runCatching { FileProvider.getUriForFile(context, ArchiveFiles.authority(context), failed.backup) }.getOrNull()
                if (shared == null) {
                    notice = resources.getString(R.string.share_failed)
                } else {
                    Share.file(context, shared, failed.name)
                }
            },
            onClose = { OriginalBackups.dismiss() },
        )
    }
    if (sheet.importNotes.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = sheet::dismissImportNotes,
            confirmButton = { TextButton(onClick = sheet::dismissImportNotes) { Text(stringResource(R.string.ok)) } },
            title = { Text(stringResource(R.string.import_notes)) },
            text = { Text(sheet.importNotes.take(5).joinToString("\n\n")) },
        )
    }
}

/** A file whose opening probably needs more memory than is free: opened only if the person says so. */
@Composable
private fun MemoryDialog(warning: MemoryWarning, onOpen: () -> Unit, onCancel: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.memory_title)) },
        text = {
            Column {
                Text(stringResource(R.string.memory_body, warning.fileName, CadMemory.label(warning.estimate, locale), CadMemory.label(warning.available, locale)))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.memory_recovery))
            }
        },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.memory_open_anyway)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A document being opened: its [name], and (once it takes a while) "Cancel"; Back cancels too, instead of leaving the app. */
@Composable
private fun Loading(name: String?, onCancel: () -> Unit) {
    BackHandler(onBack = onCancel)
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_OPEN_MS)
        slow = true
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.loading))
        if (name != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Its room is kept from the start, so nothing jumps when it comes.
        Spacer(Modifier.height(12.dp))
        Box(Modifier.height(48.dp)) {
            if (slow) TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
        }
    }
}

/** Opening that takes longer than this offers "Cancel". */
private const val SLOW_OPEN_MS = 1_200L
