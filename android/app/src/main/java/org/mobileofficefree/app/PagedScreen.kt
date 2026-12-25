package org.mobileofficefree.app

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.mobileofficefree.engine.PageRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.zIndex
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import java.io.File
import org.mobileofficefree.engine.FormFieldKind
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

private const val MAX_ZOOM = 5f

/** How long "where you left off" stays over the pages. */
internal const val RESUME_NOTE_MS = 6_000L
private val hitColor = Color(0x66FFD54F)
private val currentHitColor = Color(0x99FF9800)
private const val DOUBLE_TAP_ZOOM = 2.5f

/** The widest page picture drawn; zooming further scales it up (sharp tiles come with the zoom work in phase 1). */
private const val MAX_RENDER_WIDTH = 2400

/**
 * Dark pages for engines that cannot draw them: lightness turned over but hues kept ("smart
 * invert": 255 minus a 180° hue turn, whose channels are 2 × luma − itself), so red stays red and
 * photos are less of a negative.
 */
private val invertColors = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            1 - 2 * LUMA_R, -2 * LUMA_G, -2 * LUMA_B, 0f, 255f,
            -2 * LUMA_R, 1 - 2 * LUMA_G, -2 * LUMA_B, 0f, 255f,
            -2 * LUMA_R, -2 * LUMA_G, 1 - 2 * LUMA_B, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
private const val LUMA_R = 0.213f
private const val LUMA_G = 0.715f
private const val LUMA_B = 0.072f

/**
 * Word, PDF and presentations: pages one under another with a page counter. Pinch or double tap
 * to zoom, tap the counter to go to a page; the bottom bar has reading options, print and share.
 */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun PagedScreen(vm: PagedViewModel, state: PagedUiState, reading: ReadingSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Opens at the page it was left at the last time. (Not tied to the file's address: "Save as"
    // goes on in the new file, and the view has to stay where it is.)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = vm.startPage.coerceIn(0, state.pages.lastIndex.coerceAtLeast(0)))
    val hScroll = rememberScrollState()
    val current by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
    var showAttachments by remember { mutableStateOf(false) }
    // The page whose text is being recognised (OCR), if any.
    var ocrPage by remember { mutableStateOf<Int?>(null) }
    var zoom by remember(state.uri) { mutableFloatStateOf(1f) }
    // The zoom a gesture has added so far; it is folded into [zoom] when the fingers lift.
    var pinch by remember { mutableFloatStateOf(1f) }
    var focus by remember { mutableStateOf(Offset.Zero) }
    val lastZoom = remember(state.uri) { floatArrayOf(1f) }
    var showReading by remember { mutableStateOf(false) }
    var showGoTo by remember { mutableStateOf(false) }
    var showPages by remember { mutableStateOf(false) }
    // PDF page tools: pages picked in the Pages sheet, and where extracted pages / the edit go.
    val pdf = vm as? PdfViewModel
    val word = vm as? WordViewModel
    val slides = vm as? SlidesViewModel
    // TIFF scans: pages turned on screen, saved as PDF (searchable after OCR) or one page as a picture.
    val tiff = vm as? TiffViewModel
    var tiffPages by remember(state.uri) { mutableStateOf<List<Int>>(emptyList()) }
    var tiffPngPage by remember(state.uri) { mutableStateOf(0) }
    var showTiffOcr by remember(state.uri) { mutableStateOf(false) }
    val saveTiffPdf = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) tiff?.savePdf(uri, tiffPages) }
    val saveTiffSearchable = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) tiff?.saveSearchablePdf(uri, tiffPages) }
    val saveTiffPng = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) tiff?.savePagePng(uri, tiffPngPage) }
    val tiffStem = state.fileName.substringBeforeLast('.')
    val startTiffPdf: (List<Int>) -> Unit = { pages ->
        tiffPages = pages
        saveTiffPdf.launch(CreateFile.Request("$tiffStem.pdf", "application/pdf", near = state.uri))
    }
    val startTiffSearchable: (List<Int>) -> Unit = { pages ->
        tiffPages = pages
        saveTiffSearchable.launch(CreateFile.Request("$tiffStem-aranabilir.pdf", "application/pdf", near = state.uri))
    }
    val startTiffPng: (Int) -> Unit = { page ->
        tiffPngPage = page
        saveTiffPng.launch(CreateFile.Request("$tiffStem-s${page + 1}.png", "image/png", near = state.uri))
    }
    // Measuring with a set scale on the PDF's pages (docs/PDF-OLCUM.md).
    val pdfMeasure = pdf?.measure
    val measuring = pdfMeasure?.measuring == true
    val haptic = LocalHapticFeedback.current
    var presenting by remember(state.uri) { mutableStateOf(false) }
    // The reflowing text view, from this page (null: the pages are shown).
    var reflowFrom by remember(state.uri) { mutableStateOf<Int?>(null) }
    var selecting by remember(state.uri) { mutableStateOf(false) }
    val selected = remember(state.uri) { mutableStateListOf<Int>() }
    var extractPages by remember { mutableStateOf<List<Int>>(emptyList()) }
    var closeAfterSave by remember { mutableStateOf(false) }
    var drawSignature by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var showCompress by remember { mutableStateOf(false) }
    var showRedact by remember(state.uri) { mutableStateOf(false) }
    var drawingRedaction by remember(state.uri) { mutableStateOf(false) }
    var areaDraft by remember(state.uri) { mutableStateOf<Pair<Int, PageRect>?>(null) }
    val closeArea = {
        drawingRedaction = false
        areaDraft = null
        showRedact = true
    }
    // Annotating: the tool, strokes drawn but not yet written, the one under the finger, and
    // where a new note goes.
    var annotating by remember(state.uri) { mutableStateOf(false) }
    var tool by remember { mutableStateOf(AnnotTool.BLACK) }
    val pending = remember(state.uri) { mutableStateListOf<PenStroke>() }
    var liveStroke by remember { mutableStateOf<Pair<Int, List<Offset>>?>(null) }
    var notePlace by remember { mutableStateOf<Triple<Int, Float, Float>?>(null) }
    var editingPicked by remember { mutableStateOf(false) }
    val commitStrokes = {
        if (pending.isNotEmpty()) pdf?.draw(pending.toList())
        pending.clear()
    }
    // A drawn signature waiting for a tap on the page it goes on.
    var placing by remember(state.uri) { mutableStateOf<Signature?>(null) }
    // Slides: a new text box (the slide it goes on) and the slide a picked picture goes on.
    var newTextBoxOn by remember { mutableStateOf<Int?>(null) }
    var notesFor by remember { mutableStateOf<Int?>(null) }
    var pictureFor by remember { mutableStateOf(0) }
    val pickSlidePicture = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) slides?.addPicture(pictureFor, uri)
    }
    val extractFile = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) pdf?.extractTo(uri, extractPages) }
    val saveEdited = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val close = closeAfterSave
        closeAfterSave = false
        if (uri != null) pdf?.saveTo(uri, onSaved = { if (close) pdf.answerClose(true) })
    }
    val addPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) pdf?.appendPdf(uri) }
    val editedName = convertedName(state.fileName, "pdf").removeSuffix(".pdf") + "-duzenlendi.pdf"
    // Word: save over the opened file when its format allows, else as a new DOCX (an opened UDF
    // offers UDF or DOCX first).
    var closeAfterWordSave by remember { mutableStateOf(false) }
    var wordSaveFormat by remember { mutableStateOf(DOCX_FORMAT) }
    var pickWordFormat by remember { mutableStateOf(false) }
    val saveWordAs = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val close = closeAfterWordSave
        closeAfterWordSave = false
        val name = convertedName(state.fileName, wordSaveFormat.ext)
        if (uri != null) word?.save(uri, name, then = { if (close) vm.answerClose(true) })
    }
    val launchWordSaveAs = { format: ExportFormat ->
        wordSaveFormat = format
        saveWordAs.launch(CreateFile.Request(convertedName(state.fileName, format.ext), format.mime, near = word?.openedUri))
    }
    val startWordSaveAs = { close: Boolean ->
        closeAfterWordSave = close
        val formats = word?.saveAsFormats ?: listOf(DOCX_FORMAT)
        if (formats.size > 1) pickWordFormat = true else launchWordSaveAs(formats.first())
    }
    if (pickWordFormat) {
        SaveFormatDialog(
            formats = word?.saveAsFormats ?: listOf(DOCX_FORMAT),
            fileName = state.fileName,
            onPick = {
                pickWordFormat = false
                launchWordSaveAs(it)
            },
            onCancel = {
                pickWordFormat = false
                closeAfterWordSave = false
            },
        )
    }
    // A format that cannot keep everything (a UDF): what it leaves out, before anything is written.
    word?.saveWarning?.let { w ->
        SaveLossDialog(ext = w.ext, lost = w.lost, onSave = { word?.confirmSaveWarning() }, onCancel = { word?.dismissSaveWarning() })
    }
    // Word and slides in another format (.doc, .ppt, .odp…): "Save" first explains that a new
    // .docx/.pptx copy is made and the original stays as it is (whether to close afterwards).
    var explainCopy by remember { mutableStateOf<Boolean?>(null) }
    // "Save": over the opened file when allowed; otherwise it says why and opens "Save as".
    val startWordSave = { close: Boolean ->
        if (word?.savesInPlace == true) {
            word.saveInPlace(then = { if (close) vm.answerClose(true) })
        } else if (word?.convertsOnSave != null) {
            explainCopy = close
            android.util.Log.i(SAVE_LOG_TAG, "Word save: ${state.fileName} is saved as a new DOCX copy, asking first")
        } else {
            android.util.Log.i(SAVE_LOG_TAG, "Word save as: in-place save is off for ${state.fileName}")
            word?.inPlaceBlock?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            startWordSaveAs(close)
        }
    }
    // Slides: save over the opened PPTX, else as a new one.
    val slidesName = convertedName(state.fileName, "pptx")
    val saveSlidesAs = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val close = closeAfterWordSave
        closeAfterWordSave = false
        if (uri != null) slides?.save(uri, slidesName, then = { if (close) vm.answerClose(true) })
    }
    val startSlidesSaveAs = { close: Boolean ->
        closeAfterWordSave = close
        saveSlidesAs.launch(CreateFile.Request(slidesName, "application/vnd.openxmlformats-officedocument.presentationml.presentation", near = slides?.openedUri))
    }
    val startSlidesSave = { close: Boolean ->
        if (slides?.savesInPlace == true) {
            slides.saveInPlace(then = { if (close) vm.answerClose(true) })
        } else if (slides?.convertsOnSave != null) {
            explainCopy = close
            android.util.Log.i(SAVE_LOG_TAG, "Slides save: ${state.fileName} is saved as a new PPTX copy, asking first")
        } else {
            android.util.Log.i(SAVE_LOG_TAG, "Slides save as: in-place save is off for ${state.fileName}")
            slides?.inPlaceBlock?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
            startSlidesSaveAs(close)
        }
    }
    explainCopy?.let { close ->
        val ext = slides?.convertsOnSave ?: word?.convertsOnSave
        if (ext == null) {
            explainCopy = null
        } else {
            SaveAsCopyDialog(
                ext = ext,
                target = if (slides != null) "pptx" else "docx",
                alsoNote = (slides?.inPlaceBlock?.takeIf { slides.isIncomplete } ?: word?.inPlaceBlock?.takeIf { word.isIncomplete }),
                onSaveAs = {
                    explainCopy = null
                    if (slides != null) startSlidesSaveAs(close) else startWordSaveAs(close)
                },
                onCancel = { explainCopy = null },
            )
        }
    }
    val canOutputPdf = {
        when {
            pdf == null -> true
            pdf.busy || pending.isNotEmpty() -> false
            pdf.redactionMarks > 0 -> {
                showRedact = true
                Toast.makeText(context, R.string.redact_before_save, Toast.LENGTH_LONG).show()
                false
            }
            else -> true
        }
    }
    val startSave = {
        if (canOutputPdf()) {
            android.util.Log.i(SAVE_LOG_TAG, "PDF save as: picker for $editedName (opened: ${state.fileName})")
            saveEdited.launch(CreateFile.Request(editedName, "application/pdf"))
        } else {
            closeAfterSave = false
        }
    }
    val startPrint = {
        if (canOutputPdf()) vm.state?.let { DocumentPrinter.print(context, vm, it) }
    }
    // "Share": the file as last saved. A PDF goes out with its edits (a snapshot, see
    // PdfViewModel.prepareShare); Word and slides with unsaved edits ask first.
    var askShare by remember { mutableStateOf(false) }
    val shareSaved: () -> Unit = {
        val shown = vm.state
        val uri = word?.openedUri ?: slides?.openedUri ?: shown?.uri ?: state.uri
        Share.file(context, uri, shown?.fileName ?: state.fileName)
    }
    val startShare: () -> Unit = {
        when {
            pdf != null -> {
                if (canOutputPdf()) pdf.prepareShare { uri, name -> Share.file(context, uri, name, "application/pdf") }
            }
            word?.dirty == true || slides?.dirty == true -> {
                askShare = true
            }
            else -> shareSaved()
        }
    }
    if (askShare) {
        val inPlace = slides?.savesInPlace ?: word?.savesInPlace ?: false
        ShareUnsavedDialog(
            onSaveAndShare = if (inPlace) {
                {
                    askShare = false
                    if (slides != null) {
                        slides.saveInPlace(then = shareSaved)
                    } else {
                        word?.saveInPlace(then = shareSaved)
                    }
                    Unit
                }
            } else {
                null
            },
            blockedReason = slides?.inPlaceBlock ?: word?.inPlaceBlock,
            onShareSaved = {
                askShare = false
                shareSaved()
            },
            onCancel = { askShare = false },
        )
    }
    val saveCompressed = rememberLauncherForActivityResult(CreateFile()) { uri -> pdf?.saveCompressed(uri) }
    LaunchedEffect(pdf?.compressed) {
        if (pdf?.compressed != null) saveCompressed.launch(CreateFile.Request(editedName.replace("-duzenlendi", "-kucuk"), "application/pdf"))
    }
    var showConvert by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf<ExportFormat?>(null) }
    val createFile = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val format = converting
        if (uri != null && format != null) vm.exportTo(uri, format)
        converting = null
    }
    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.consumeNotice()
        }
    }
    var showSearch by remember(state.uri) { mutableStateOf(false) }
    // The page the find bar was opened on: the first match shown is the one from there on.
    var searchFrom by remember(state.uri) { mutableIntStateOf(0) }
    val openSearch = {
        searchFrom = list.firstVisibleItemIndex
        showSearch = true
    }
    val closeSearch = {
        showSearch = false
        vm.search("")
    }
    // Opened where it was left: said for a moment, with the way back to the start.
    var resumed by rememberSaveable { mutableStateOf(vm.startPage > 0 && vm.pendingFind == null) }
    if (resumed) {
        LaunchedEffect(Unit) {
            delay(RESUME_NOTE_MS)
            resumed = false
        }
    }
    // Opened from a search inside files: the engine's find (PDF, Word, slides) opens with the
    // words and shows the first match.
    LaunchedEffect(state.uri, vm.pendingFind) {
        val wanted = vm.takePendingFind() ?: return@LaunchedEffect
        if (vm.searchable) {
            showSearch = true
            vm.search(wanted)
        }
    }
    val hitsByPage = remember(vm.found) { vm.found.groupBy { it.page } }
    // Night mode darkens what is around the pages; the pages themselves only when asked.
    val night = reading.night
    val pagesDark = night && reading.darkPages
    val invertOnScreen = pagesDark && !vm.drawsNight

    // Back takes one step at a time: what lies over the document or is chosen in it first, the
    // document last. (The handlers further down are asked first.)
    BackHandler { vm.requestClose() }
    BackHandler(enabled = word != null && !word.editing && word.selection.isNotEmpty()) { word?.clearSelection() }
    BackHandler(enabled = pdf?.textSelection != null) { pdf?.clearSelection() }
    BackHandler(enabled = placing != null) { placing = null }
    BackHandler(enabled = word?.editing == true) { word?.stopEditing() }
    BackHandler(enabled = slides?.editing == true) { slides?.editing = false }
    BackHandler(enabled = slides?.editing == true && slides.picked != null) { slides?.dropPick() }
    BackHandler(enabled = annotating) {
        commitStrokes()
        annotating = false
    }
    BackHandler(enabled = drawingRedaction, onBack = closeArea)
    // Back first leaves setting a scale, then measuring.
    BackHandler(enabled = measuring) {
        val m = pdfMeasure
        if (m != null) {
            if (m.calibration != null) m.cancelCalibration() else m.stop()
        }
    }
    BackHandler(enabled = showSearch, onBack = closeSearch)
    // Follow the page being read aloud.
    LaunchedEffect(vm.readingPage) {
        if (vm.readingPage >= 0) list.animateScrollToItem(vm.readingPage)
    }
    // Leaving the document stops the voice.
    DisposableEffect(state.uri) { onDispose { vm.stopReading() } }
    val latest by rememberUpdatedState(state)
    LaunchedEffect(state.uri) {
        snapshotFlow { list.firstVisibleItemIndex }.debounce(500).collect { vm.reportPosition(latest, it) }
    }
    // Closed just after a page turn: that page counts too.
    DisposableEffect(state.uri) { onDispose { vm.reportPosition(latest, list.firstVisibleItemIndex) } }
    // After a zoom, scroll so the point under the fingers stays under them.
    LaunchedEffect(zoom) {
        val ratio = zoom / lastZoom[0]
        lastZoom[0] = zoom
        if (ratio == 1f) return@LaunchedEffect
        withFrameNanos { }
        hScroll.scrollTo(((hScroll.value + focus.x) * ratio - focus.x).roundToInt())
        list.scrollToItem(list.firstVisibleItemIndex, (list.firstVisibleItemScrollOffset * ratio).roundToInt())
        list.scrollBy(focus.y * (ratio - 1))
    }

    val view = LocalView.current
    DisposableEffect(reading.keepScreenOn) {
        view.keepScreenOn = reading.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    val activity = LocalActivity.current as? MainActivity
    DisposableEffect(activity, reading.volumeKeys, state.uri) {
        if (reading.volumeKeys) {
            activity?.volumeKeyHandler = { step ->
                val first = list.firstVisibleItemIndex
                // Back from the middle of a page goes to its top first.
                val target = if (step < 0 && list.firstVisibleItemScrollOffset > 0) first else first + step
                scope.launch { list.animateScrollToItem(target.coerceIn(0, state.pages.lastIndex)) }
            }
        }
        onDispose { activity?.volumeKeyHandler = null }
    }

    // A keyboard (tablet or phone): save, find, undo, print and turn pages without touching the screen.
    DisposableEffect(activity, state.uri) {
        activity?.shortcutHandler = { key ->
            val go = { target: Int -> scope.launch { list.animateScrollToItem(target.coerceIn(0, state.pages.lastIndex)) } }
            when (key) {
                Shortcut.SAVE -> when {
                    word != null && (word.editing || word.dirty) -> { startWordSave(false); true }
                    slides != null && slides.dirty -> { startSlidesSave(false); true }
                    pdf != null && vm.hasUnsavedChanges -> { startSave(); true }
                    else -> false
                }
                Shortcut.FIND -> { openSearch(); true }
                Shortcut.UNDO -> when {
                    word != null && word.editing -> { word.command("edit.undo"); true }
                    slides != null && slides.editing -> { slides.undo(); true }
                    else -> false
                }
                Shortcut.REDO -> when {
                    word != null && word.editing -> { word.command("edit.redo"); true }
                    slides != null && slides.editing -> { slides.redo(); true }
                    else -> false
                }
                Shortcut.PRINT -> { startPrint(); true }
                Shortcut.NEXT_PAGE -> { go(list.firstVisibleItemIndex + 1); true }
                Shortcut.PREVIOUS_PAGE -> { go(if (list.firstVisibleItemScrollOffset > 0) list.firstVisibleItemIndex else list.firstVisibleItemIndex - 1); true }
                Shortcut.FIRST_PAGE -> { go(0); true }
                Shortcut.LAST_PAGE -> { go(state.pages.lastIndex); true }
            }
        }
        onDispose { activity?.shortcutHandler = null }
    }

    reflowFrom?.let { from ->
        ReflowScreen(vm, state.fileName.substringBeforeLast('.'), from, reading, onClose = { reflowFrom = null })
        return
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            title = { Text(state.fileName.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = {
                    // Strokes not yet written go into the PDF first, so closing asks to save them.
                    if (drawingRedaction) {
                        closeArea()
                    } else if (measuring) {
                        pdfMeasure?.stop()
                    } else if (annotating) {
                        commitStrokes()
                        annotating = false
                    } else {
                        vm.requestClose()
                    }
                }) {
                    Icon(BadoIcons.Back, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                if (slides?.dirty == true) {
                    BadoButton(stringResource(R.string.save), onClick = { startSlidesSave(false) }, icon = BadoIcons.Save)
                }
                // After any change, also while editing (the edit bar keeps its own 💾 as well).
                if (word?.dirty == true) {
                    BadoButton(stringResource(R.string.save), onClick = { startWordSave(false) }, icon = BadoIcons.Save)
                }
                if (pdf?.edited == true) {
                    BadoButton(stringResource(R.string.save), onClick = { startSave() }, icon = BadoIcons.Save, enabled = !pdf.busy && pending.isEmpty())
                }
                if (vm.searchable) {
                    TextButton(onClick = { if (showSearch) closeSearch() else openSearch() }) { Text(stringResource(R.string.search)) }
                }
                TextButton(onClick = { showGoTo = true }) {
                    Text(
                        stringResource(R.string.page_counter, current, state.pages.size),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                // "Save as…" a new file is always within reach for documents and presentations.
                if (word != null || slides != null) {
                    var more by remember { mutableStateOf(false) }
                    Box {
                        BadoMoreButton(onClick = { more = true })
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            BadoMenuItem(stringResource(R.string.save_as), icon = BadoIcons.Save, onClick = {
                                more = false
                                if (slides != null) startSlidesSaveAs(false) else startWordSaveAs(false)
                            })
                            BadoMenuItem(stringResource(R.string.share), icon = BadoIcons.Share, onClick = {
                                more = false
                                startShare()
                            })
                        }
                    }
                }
            },
        )
        if (pdf?.busy == true || tiff?.busy == true) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (showSearch) {
            DocumentFindBar(
                query = vm.query,
                onQuery = { vm.search(it, searchFrom) },
                hint = stringResource(if (slides != null) R.string.slides_find_hint else R.string.search_in_text),
                status = when {
                    vm.query.isBlank() -> ""
                    vm.searching -> "…"
                    vm.matchCount == 0 -> stringResource(R.string.no_matches)
                    else -> stringResource(R.string.page_counter, vm.currentMatch + 1, vm.matchCount)
                },
                found = vm.matchCount > 0,
                onStep = vm::nextMatch,
            )
            if (slides != null) SlideFindExtras(slides)
        }
        pdf?.textSelection?.takeIf { it.second.text.isNotBlank() }?.let { (_, sel) ->
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(pluralStringResource(R.plurals.selected_chars, sel.text.length, sel.text.length), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 8.dp))
                    TextButton(onClick = {
                        context.getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("text", sel.text))
                        android.widget.Toast.makeText(context, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
                        pdf.clearSelection()
                    }) { Text(stringResource(R.string.copy)) }
                    BadoToolButton(stringResource(R.string.share), onClick = { shareText(context, sel.text) }, icon = BadoIcons.Share)
                    if (!pdf.restricted) {
                        BadoToolButton(stringResource(R.string.mark_highlight), onClick = { pdf.markSelection(0) }, icon = BadoIcons.Highlighter, enabled = !pdf.busy)
                        TextButton(onClick = { pdf.markSelection(1) }, enabled = !pdf.busy) { Text(stringResource(R.string.mark_underline), textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) }
                        TextButton(onClick = { pdf.markSelection(2) }, enabled = !pdf.busy) { Text(stringResource(R.string.mark_strike), textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough) }
                    }
                    TextButton(onClick = pdf::clearSelection) { Text(stringResource(R.string.close)) }
                }
            }
        }
        if (word != null && !word.editing && word.selection.isNotEmpty()) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        word.copy { text ->
                            context.getSystemService(android.content.ClipboardManager::class.java)
                                ?.setPrimaryClip(android.content.ClipData.newPlainText("text", text))
                            android.widget.Toast.makeText(context, R.string.copied, android.widget.Toast.LENGTH_SHORT).show()
                            word.clearSelection()
                        }
                    }) { Text(stringResource(R.string.copy)) }
                    TextButton(onClick = { word.copy { shareText(context, it) } }) { Text(stringResource(R.string.share)) }
                    TextButton(onClick = word::clearSelection) { Text(stringResource(R.string.close)) }
                }
            }
        }
        if (annotating && pdf != null) {
            pdf.pickedText?.let { (_, t) ->
                // A picked text: size steps, edit, delete; dragging its frame moves it.
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
                        Text(stringResource(R.string.text_drag_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.text_picked) + " " + t.text.take(18), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 8.dp))
                            BadoIconButton(BadoIcons.Minus, stringResource(R.string.a11y_text_smaller), onClick = { pdf.resizePicked(-1) }, enabled = !pdf.busy)
                            BadoIconButton(BadoIcons.Plus, stringResource(R.string.a11y_text_larger), onClick = { pdf.resizePicked(1) }, enabled = !pdf.busy)
                            BadoToolButton(stringResource(R.string.text_edit), onClick = { editingPicked = true }, icon = BadoIcons.Edit, enabled = !pdf.busy)
                            BadoToolButton(stringResource(R.string.slide_duplicate_object), onClick = pdf::duplicatePicked, icon = BadoIcons.Duplicate, enabled = !pdf.busy)
                            Box {
                                var alignMenu by remember(t) { mutableStateOf(false) }
                                BadoToolButton(stringResource(R.string.pdf_align_box), onClick = { alignMenu = true }, icon = BadoIcons.AlignCenter, enabled = !pdf.busy)
                                DropdownMenu(expanded = alignMenu, onDismissRequest = { alignMenu = false }) {
                                    for ((label, position) in listOf(R.string.align_left to 0.0, R.string.align_center to 0.5, R.string.align_right to 1.0)) {
                                        val icon = when (position) { 0.0 -> BadoIcons.AlignLeft; 1.0 -> BadoIcons.AlignRight; else -> BadoIcons.AlignCenter }
                                        BadoMenuItem(stringResource(label), onClick = {
                                            alignMenu = false
                                            pdf.alignPicked(position)
                                        }, icon = icon)
                                    }
                                }
                            }
                            BadoToolButton(stringResource(R.string.delete), onClick = pdf::deletePicked, icon = BadoIcons.Trash, enabled = !pdf.busy, destructive = true)
                            BadoButton(stringResource(R.string.done), onClick = pdf::dropPick, icon = BadoIcons.Check, kind = BadoButtonKind.PRIMARY)
                        }
                    }
                }
            }
            AnnotationBar(
                tool = tool,
                onTool = { tool = it },
                canUndo = pending.isNotEmpty() || pdf.added > 0,
                onUndo = { if (pending.isNotEmpty()) pending.removeAt(pending.lastIndex) else pdf.undoAnnotation() },
                onDone = {
                    commitStrokes()
                    annotating = false
                },
            )
        }
        placing?.let {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.signature_place), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { placing = null }) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
        if (vm.readingPage >= 0 || vm.readAloudProblem != null) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when (vm.readAloudProblem) {
                            ReadAloud.Problem.NoEngine -> stringResource(R.string.read_aloud_no_engine)
                            ReadAloud.Problem.NoVoice -> stringResource(R.string.read_aloud_no_voice)
                            null -> stringResource(R.string.read_aloud_page, vm.readingPage + 1)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        vm.stopReading()
                        vm.dismissReadAloudProblem()
                    }) { Text(stringResource(if (vm.readAloudProblem != null) R.string.close else R.string.stop)) }
                }
            }
        }
        if (measuring && pdfMeasure != null) PdfMeasurePanel(pdfMeasure, current - 1)
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds()
                .background(if (night) Color(0xFF121212) else Color(0xFF3A3A3A))
                .pointerInput(state.uri) {
                    // Two fingers zoom and move the pages with them; one finger is left to the
                    // list for scrolling.
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var pinched = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                // The zoom centre stays where the fingers first met: moving it
                                // with them while the pages are scaled shifts the picture under
                                // the fingers on every event (a tremble); the move itself is
                                // carried by scrolling below.
                                if (!pinched) focus = event.calculateCentroid(useCurrent = true)
                                pinched = true
                                pinch = (pinch * event.calculateZoom()).coerceIn(1f / zoom, MAX_ZOOM / zoom)
                                // The pages are drawn scaled by the pinch, so a finger move of
                                // `pan` on screen is `pan / pinch` of the list. Not on the event a
                                // finger lands or lifts on: the centre of the fingers jumps there
                                // without anything having moved.
                                if (event.changes.all { it.pressed == it.previousPressed }) {
                                    val pan = event.calculatePan()
                                    list.dispatchRawDelta(-pan.y / pinch)
                                    hScroll.dispatchRawDelta(-pan.x / pinch)
                                }
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                        if (pinched) {
                            zoom = (zoom * pinch).coerceIn(1f, MAX_ZOOM)
                            pinch = 1f
                        }
                    }
                }
                .pointerInput(state.uri, measuring) {
                    // While measuring, taps place points: a quick second one must not zoom.
                    if (!measuring) {
                        detectTapGestures(onDoubleTap = { at ->
                            focus = at
                            zoom = if (zoom > 1.01f) 1f else DOUBLE_TAP_ZOOM
                        })
                    }
                },
        ) {
            val widthPx = constraints.maxWidth
            // As sharp as the zoom asks, within MAX_RENDER_WIDTH and the memory one page may take.
            val tallest = remember(state) { state.pages.maxOf { (w, h) -> h / w }.coerceAtLeast(0.1f) }
            val byMemory = sqrt(vm.maxPageBytes / (4.0 * tallest)).toInt()
            val renderPx = minOf((widthPx * zoom).roundToInt(), maxOf(widthPx, MAX_RENDER_WIDTH), byMemory)
            val heightPx = constraints.maxHeight.toFloat()
            val contentWidth = maxWidth * zoom
            // Bring the current match into view, a third of the way down the screen.
            // Typing: keep the caret in view, above the keyboard (the box shrinks with it).
            LaunchedEffect(word?.caret, word?.editing) {
                val c = word?.caret ?: return@LaunchedEffect
                if (!word.editing) return@LaunchedEffect
                val page = c.page.toInt()
                val (pw, _) = state.pages.getOrNull(page) ?: return@LaunchedEffect
                val pxPerPt = widthPx * zoom / pw
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == page }
                val top = item?.let { it.offset + c.top * pxPerPt }
                if (top == null || top < 0 || top + c.height * pxPerPt > heightPx - 8) {
                    list.animateScrollToItem(page, (c.top * pxPerPt - heightPx / 3).roundToInt().coerceAtLeast(0))
                }
            }
            LaunchedEffect(vm.currentMatch, vm.found) {
                val hit = vm.found.firstOrNull { it.index == vm.currentMatch } ?: return@LaunchedEffect
                val (pw, _) = state.pages.getOrNull(hit.page) ?: return@LaunchedEffect
                val pxPerPt = widthPx * zoom / pw
                list.animateScrollToItem(hit.page, (hit.top * pxPerPt - heightPx / 3).roundToInt().coerceAtLeast(0))
                hScroll.animateScrollTo((hit.left * pxPerPt - widthPx / 3f).roundToInt().coerceAtLeast(0))
            }
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = pinch
                    scaleY = pinch
                    transformOrigin = TransformOrigin(focus.x / widthPx.coerceAtLeast(1), focus.y / heightPx.coerceAtLeast(1f))
                },
            ) {
                // With TalkBack on, each page shown also carries its text (read off the UI thread).
                val screenReader = rememberScreenReaderOn()
                LazyColumn(
                    state = list,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxHeight().horizontalScroll(hScroll).width(contentWidth),
                ) {
                    items(state.pages.size, key = { it }) { i ->
                        val (w, h) = state.pages[i]
                        val paper = when {
                            !pagesDark -> Color.White
                            invertOnScreen -> Color.Black
                            else -> Color(0xFF333333)
                        }
                        val signature = placing
                        val pageGestures = if (measuring && pdfMeasure != null) {
                            Modifier.pdfMeasureGestures(pdfMeasure, i, w, h, haptic)
                        } else if (drawingRedaction && pdf != null) {
                            Modifier.pointerInput(i, pdf.busy) {
                                if (pdf.busy) return@pointerInput
                                fun fraction(at: Offset) = Offset(
                                    (at.x / size.width).coerceIn(0f, 1f),
                                    (at.y / size.height).coerceIn(0f, 1f),
                                )
                                var start = Offset.Zero
                                detectDragGestures(
                                    orientationLock = null,
                                    onDragStart = { down, _, _ ->
                                        start = fraction(down.position)
                                        areaDraft = null
                                    },
                                    onDragEnd = {
                                        val rect = areaDraft?.second
                                        if (rect != null && ((rect.right - rect.left) * size.width < 6.dp.toPx() ||
                                                (rect.bottom - rect.top) * size.height < 6.dp.toPx())) areaDraft = null
                                    },
                                    onDragCancel = { areaDraft = null },
                                    onDrag = { change, _ ->
                                        val end = fraction(change.position)
                                        areaDraft = i to PageRect(minOf(start.x, end.x), minOf(start.y, end.y),
                                            maxOf(start.x, end.x), maxOf(start.y, end.y))
                                        change.consume()
                                    },
                                )
                            }
                        } else if (signature != null && pdf != null) {
                            Modifier.pointerInput(signature) {
                                detectTapGestures(onTap = { at ->
                                    val k = w / size.width
                                    pdf.sign(i, placeSignature(signature, Offset(at.x * k, at.y * k), w, h))
                                    placing = null
                                })
                            }
                        } else if (annotating && pdf != null) {
                            val pen = tool.pen
                            if (pen != null) {
                                Modifier.drawStrokes(tool to i, live = { liveStroke = i to it }, onStroke = { pending += PenStroke(i, it, pen) })
                            } else {
                                Modifier.pointerInput(i) {
                                    // A tap on a typed text picks it (to move or restyle); elsewhere, new text.
                                    detectTapGestures(onTap = { at ->
                                        val fx = at.x / size.width
                                        val fy = at.y / size.height
                                        pdf.pickTextAt(i, fx, fy) { notePlace = Triple(i, fx, fy) }
                                    })
                                }
                            }
                        } else if (slides?.editing == true) {
                            // Editing slides: a tap picks the object under the finger (to move,
                            // resize, delete or retype); a double tap opens its text at once.
                            Modifier.pointerInput(i) {
                                detectTapGestures(
                                    onTap = { at -> slides.pickAt(i, at.x * w / size.width, at.y * w / size.width) },
                                    onDoubleTap = { at -> slides.tapText(i, at.x * w / size.width, at.y * w / size.width) },
                                )
                            }
                        } else if (word?.editing == true) {
                            // Editing: a tap puts the caret there; a long press selects the word and
                            // dragging on from it extends the selection.
                            Modifier
                                .pointerInput(i) {
                                    detectTapGestures(onTap = { at -> word.tap(i, at.x * w / size.width, at.y * w / size.width) })
                                }
                                .pointerInput(i) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { at -> word.selectWord(i, at.x * w / size.width, at.y * w / size.width) },
                                    ) { change, _ ->
                                        change.consume()
                                        word.extendTo(i, change.position.x * w / size.width, change.position.y * w / size.width)
                                    }
                                }
                        } else if (word != null) {
                            // Reading a document: hold and drag to select text, to copy or share it.
                            Modifier.pointerInput(i) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { at -> word.selectWord(i, at.x * w / size.width, at.y * w / size.width) },
                                ) { change, _ ->
                                    change.consume()
                                    word.extendTo(i, change.position.x * w / size.width, change.position.y * w / size.width)
                                }
                            }
                        } else if (pdf != null) {
                            // Reading a PDF: hold and drag to select text, as in any Android app.
                            Modifier.pointerInput(i) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { at -> pdf.startSelection(i, at.x / size.width, at.y / size.height) },
                                ) { change, _ ->
                                    change.consume()
                                    pdf.selectTo(i, change.position.x / size.width, change.position.y / size.height)
                                }
                            }
                        } else {
                            Modifier
                        }
                        // Named even before it is drawn, so a screen reader says which page this is.
                        val pageLabel = stringResource(if (slides != null) R.string.a11y_slide_of else R.string.a11y_page_of, i + 1, state.pages.size)
                        // For a screen reader: the page's text, so TalkBack reads it out and moves
                        // through it by word or paragraph. Nothing is loaded while TalkBack is off.
                        val pageText: String? = if (screenReader) {
                            val version = vm.textVersion
                            val edits = vm.textEdits
                            // The edit count this page's text was last read at. After an edit the
                            // old text stays until typing pauses; only then is the page read again
                            // (each keystroke restarts the wait), so reading never competes with typing.
                            val readAt = remember(i, version) { intArrayOf(edits) }
                            val loaded by produceState<String?>(null, i, version, edits) {
                                value = vm.accessiblePageText(i, version, edits, afterEdit = edits != readAt[0])
                                readAt[0] = edits
                            }
                            val noText = stringResource(R.string.a11y_page_no_text)
                            loaded?.let { "$pageLabel. " + it.ifEmpty { noText } }
                        } else {
                            null
                        }
                        Box(
                            // The page with the measuring magnifier is drawn over its neighbours.
                            Modifier.zIndex(if (measuring && pdfMeasure?.aim?.page == i) 1f else 0f)
                                .fillMaxWidth().aspectRatio(w / h).background(paper).semantics {
                                if (pageText != null) {
                                    this.text = AnnotatedString(pageText)
                                } else {
                                    contentDescription = pageLabel
                                }
                            }.then(pageGestures),
                        ) {
                            DisposableEffect(i) { onDispose { vm.pageHidden(i) } }
                            val bmp = vm.page(i, renderPx, pagesDark)
                            if (bmp != null) {
                                Image(
                                    bmp.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.FillWidth,
                                    colorFilter = if (invertOnScreen) invertColors else null,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            areaDraft?.takeIf { drawingRedaction && it.first == i }?.let { (_, rect) ->
                                val edge = MaterialTheme.colorScheme.error
                                Canvas(Modifier.fillMaxSize()) {
                                    val at = Offset(rect.left * size.width, rect.top * size.height)
                                    val box = Size((rect.right - rect.left) * size.width, (rect.bottom - rect.top) * size.height)
                                    drawRect(edge.copy(alpha = 0.25f), at, box)
                                    drawRect(edge, at, box, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                                }
                            }
                            if (word != null) WordCaretOverlay(word, i, w, showCaret = word.editing)
                            // A picked picture: its corners size it, keeping its shape.
                            word?.objectBox?.takeIf { word.editing && it.page.toInt() == i }?.let { box ->
                                val look = remember(box, bmp) {
                                    bmp?.let { croppedLook(it, box.x / w, box.y / h, (box.x + box.width) / w, (box.y + box.height) / h) }
                                }
                                ObjectFrame(
                                    key = box,
                                    l = box.x / w,
                                    t = box.y / h,
                                    r = (box.x + box.width) / w,
                                    b = (box.y + box.height) / h,
                                    look = look,
                                    cover = paper,
                                    canRotate = false,
                                    canMove = false,
                                    onDone = { _, _, scale, _ -> word.sizePicture(width = (box.width * scale).toDouble()) },
                                )
                            }
                            pdf?.textSelection?.takeIf { it.first == i }?.let { (_, sel) ->
                                val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                                Canvas(Modifier.fillMaxSize()) {
                                    for (r in sel.rects) {
                                        drawRect(tint, Offset(r.left * size.width, r.top * size.height), Size((r.right - r.left) * size.width, (r.bottom - r.top) * size.height))
                                    }
                                }
                                PdfSelectionHandles(pdf, i, sel.rects)
                            }
                            slides?.picked?.takeIf { slides.editing && it.first == i && slides.tableSheet }?.let {
                                // The "Tablo" sheet is open: touches on the table select cells.
                                TableSelectionOverlay(slides, w)
                            }
                            slides?.picked?.takeIf { slides.editing && it.first == i && !slides.tableSheet }?.let { (_, o) ->
                                // Until the object's own look is drawn, a piece of the page follows the fingers.
                                val quick = remember(o, bmp) {
                                    bmp?.let { croppedLook(it, o.x / w, o.y / h, (o.x + o.width) / w, (o.y + o.height) / h) }
                                }
                                ObjectFrame(
                                    key = o,
                                    l = o.x / w,
                                    t = o.y / h,
                                    r = (o.x + o.width) / w,
                                    b = (o.y + o.height) / h,
                                    rotation = o.rotation,
                                    look = slides.pickedLook ?: quick,
                                    cover = if (slides.pickedLook == null) paper else null,
                                    onBox = { cx, cy, bw, bh -> slides.setPickedBox((cx * w).toDouble(), (cy * h).toDouble(), (bw * w).toDouble(), (bh * h).toDouble()) },
                                    reflows = o.kind == org.mobileofficefree.engine.SlideObjectKind.TEXT,
                                    onDone = { dx, dy, scale, turn -> slides.placePicked((dx * w).toDouble(), (dy * h).toDouble(), scale.toDouble(), turn.toDouble()) },
                                )
                                // The tapped cell of a picked table, framed so it is plain which text Edit text opens.
                                slides.pickedCell?.takeIf { it.id == o.id }?.let { cell ->
                                    val cellColor = MaterialTheme.colorScheme.tertiary
                                    Canvas(Modifier.fillMaxSize()) {
                                        val k = size.width / w
                                        drawRect(cellColor, Offset(cell.x * k, cell.y * k), Size(cell.width * k, cell.height * k), style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx()))
                                    }
                                }
                            }
                            pdf?.pickedText?.takeIf { annotating && it.first == i }?.let { (_, t) ->
                                val look = remember(t, bmp) {
                                    bmp?.let { croppedLook(it, t.left.toFloat(), t.top.toFloat(), t.right.toFloat(), t.bottom.toFloat()) }
                                }
                                ObjectFrame(
                                    key = t,
                                    l = t.left.toFloat(),
                                    t = t.top.toFloat(),
                                    r = t.right.toFloat(),
                                    b = t.bottom.toFloat(),
                                    look = look,
                                    cover = paper,
                                    canRotate = false,
                                    onDone = { dx, dy, scale, _ -> pdf.placePicked(dx.toDouble(), dy.toDouble(), scale.toDouble()) },
                                )
                            }
                            if (annotating) {
                                val shown = pending.filter { it.page == i }.map { it.points to it.pen } +
                                    listOfNotNull(liveStroke?.takeIf { it.first == i }?.let { live -> tool.pen?.let { live.second to it } })
                                if (shown.isNotEmpty()) PendingStrokes(shown, w)
                            }
                            hitsByPage[i]?.let { hits ->
                                val current = vm.currentMatch
                                Canvas(Modifier.fillMaxSize()) {
                                    val k = size.width / w
                                    for (h in hits) {
                                        drawRect(
                                            if (h.index == current) currentHitColor else hitColor,
                                            topLeft = Offset(h.left * k, h.top * k),
                                            size = Size((h.right - h.left) * k, (h.bottom - h.top) * k),
                                        )
                                    }
                                }
                            }
                            if (measuring && pdfMeasure != null) {
                                val image = remember(bmp) { bmp?.asImageBitmap() }
                                PdfMeasureOverlay(pdfMeasure, i, w, image)
                            }
                        }
                    }
                }
            }
            // Not while something is drawn, placed or typed on the pages: a finger near the edge is meant for that.
            if (!annotating && !measuring && !drawingRedaction && placing == null && word?.editing != true && slides?.editing != true) {
                PageScroller(list, state.pages.size)
            }
            if (resumed && !showSearch) {
                ResumeNote(
                    where = stringResource(R.string.resume_note, stringResource(R.string.page_counter, vm.startPage + 1, state.pages.size)),
                    onStart = {
                        resumed = false
                        scope.launch { list.scrollToItem(0) }
                    },
                )
            }
        }
        if (drawingRedaction && pdf != null) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp)) {
                    Text(stringResource(R.string.redact_draw_hint), style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        BadoButton(stringResource(R.string.cancel), onClick = closeArea, kind = BadoButtonKind.QUIET, enabled = !pdf.busy)
                        BadoButton(
                            stringResource(R.string.redact_mark_area),
                            onClick = { areaDraft?.let { (page, rect) -> pdf.markRedactionArea(page, rect, closeArea) } },
                            icon = BadoIcons.Redact,
                            kind = BadoButtonKind.PRIMARY,
                            enabled = areaDraft != null && !pdf.busy,
                        )
                    }
                }
            }
        } else if (measuring && pdfMeasure != null) {
            PdfMeasureBar(pdfMeasure)
        } else if (word?.editing == true) {
            WordEditBar(word, onSave = { startWordSave(false) })
        } else if (slides?.editing == true) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding()) {
                    Text(
                        stringResource(R.string.slide_edit_hint),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                    if (slides.tableSheet) {
                        SlideTableSheet(slides)
                    } else if (slides.picked != null) {
                        SlideObjectBar(slides)
                    } else Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val at = current - 1
                        BadoIconButton(BadoIcons.Undo, stringResource(R.string.undo), onClick = slides::undo, enabled = slides.canUndo)
                        BadoIconButton(BadoIcons.Redo, stringResource(R.string.redo), onClick = slides::redo, enabled = slides.canRedo)
                        BadoToolButton(stringResource(R.string.slide_notes), onClick = { notesFor = at }, icon = BadoIcons.Note)
                        BadoToolButton(stringResource(R.string.slide_add_text), onClick = { newTextBoxOn = at }, icon = BadoIcons.Text)
                        BadoToolButton(stringResource(R.string.slide_add_picture), onClick = {
                            pictureFor = at
                            pickSlidePicture.launch(arrayOf("image/*"))
                        }, icon = BadoIcons.Image)
                        Box {
                            var shapeMenu by remember { mutableStateOf(false) }
                            BadoToolButton(stringResource(R.string.slide_add_shape), onClick = { shapeMenu = true }, icon = BadoIcons.Shapes)
                            DropdownMenu(expanded = shapeMenu, onDismissRequest = { shapeMenu = false }) {
                                for ((glyph, preset, label) in SLIDE_SHAPES) {
                                    DropdownMenuItem(text = { Text("$glyph  " + stringResource(label)) }, onClick = {
                                        shapeMenu = false
                                        slides.addShape(at, preset)
                                    })
                                }
                            }
                        }
                        BadoToolButton(stringResource(R.string.slide_new), onClick = { slides.newSlide(at) }, icon = BadoIcons.Plus)
                        BadoToolButton(stringResource(R.string.slide_duplicate), onClick = { slides.duplicateSlide(at) }, icon = BadoIcons.Duplicate)
                        BadoIconButton(BadoIcons.ArrowUp, stringResource(R.string.a11y_move_up), onClick = { slides.moveSlide(at, at - 1) }, enabled = at > 0)
                        BadoIconButton(BadoIcons.ArrowDown, stringResource(R.string.a11y_move_down), onClick = { slides.moveSlide(at, at + 1) }, enabled = at < state.pages.lastIndex)
                        BadoToolButton(stringResource(R.string.delete), onClick = { slides.deleteSlide(at) }, icon = BadoIcons.Trash, enabled = state.pages.size > 1, destructive = true)
                        BadoToolButton(stringResource(R.string.save), onClick = { startSlidesSave(false) }, icon = BadoIcons.Save, enabled = slides.dirty)
                        BadoButton(stringResource(R.string.done), onClick = {
                            slides.dropPick()
                            slides.editing = false
                        }, icon = BadoIcons.Check, kind = BadoButtonKind.PRIMARY, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
        } else SoftToolbar {
            run {
                if (word != null) ToolItem("✎", stringResource(R.string.edit), onClick = {
                    // The caret goes to what is on screen, so the view stays where the person reads.
                    val first = list.firstVisibleItemIndex
                    val onScreen = list.layoutInfo.visibleItemsInfo
                    val height = onScreen.firstOrNull { it.index == first }?.size ?: 0
                    val pageHeight = state.pages.getOrNull(first)?.second ?: 0f
                    val y = if (height > 0) list.firstVisibleItemScrollOffset * pageHeight / height else 0f
                    word.startEditing(first, y, first..(onScreen.lastOrNull()?.index ?: first))
                })
                if (word != null && word.attachments.isNotEmpty()) ToolItem("📎", stringResource(R.string.attachments), onClick = { showAttachments = true })
                if (slides != null) ToolItem("▶", stringResource(R.string.present), onClick = { presenting = true })
                if (slides != null) ToolItem("✎", stringResource(R.string.edit), onClick = { slides.editing = true })
                ToolItem(BadoIcons.Reading, stringResource(R.string.reading), onClick = { showReading = true })
                ToolItem(BadoIcons.Pages, stringResource(R.string.pages), onClick = { showPages = true })
                if (pdf != null) {
                    ToolItem(BadoIcons.Draw, stringResource(R.string.annotate), enabled = !pdf.busy && !pdf.restricted && !annotating, selected = annotating, onClick = { annotating = true })
                    // Measuring writes nothing into the PDF, so it is offered for restricted files too.
                    ToolItem(BadoIcons.Ruler, stringResource(R.string.pdf_measure), enabled = !pdf.busy, onClick = {
                        commitStrokes()
                        annotating = false
                        placing = null
                        pdf.dropPick()
                        pdf.clearSelection()
                        pdf.measure.start()
                    })
                    ToolItem("✍", stringResource(R.string.sign), enabled = !pdf.busy && !pdf.restricted, onClick = { drawSignature = true })
                    ToolItem("🔒", stringResource(R.string.password), enabled = !pdf.busy && !pdf.restricted, onClick = { showPassword = true })
                    ToolItem("▬", stringResource(R.string.redact), enabled = !pdf.busy && !pdf.restricted, onClick = { showRedact = true })
                    ToolItem("⇲", stringResource(R.string.compress), enabled = !pdf.busy && pending.isEmpty(), onClick = { if (canOutputPdf()) showCompress = true })
                    ToolItem("☑", stringResource(R.string.form_fill), enabled = !pdf.busy, onClick = pdf::loadForm)
                    ToolItem(BadoIcons.Scan, stringResource(R.string.ocr), enabled = !pdf.busy, onClick = { ocrPage = current - 1 })
                    ToolItem(BadoIcons.SearchText, stringResource(R.string.ocr_searchable), enabled = !pdf.busy && pdf.ocrProgress == null && !pdf.restricted, onClick = pdf::makeSearchable)
                }
                if (tiff != null) {
                    ToolItem(BadoIcons.Rotate, stringResource(R.string.tiff_rotate_page), enabled = !tiff.busy, onClick = { tiff.rotate(listOf(current - 1), 1) })
                    ToolItem(BadoIcons.Save, stringResource(R.string.tiff_save_pdf), enabled = !tiff.busy, onClick = { startTiffPdf(emptyList()) })
                    ToolItem(BadoIcons.Scan, stringResource(R.string.tiff_ocr), enabled = !tiff.busy, onClick = { showTiffOcr = true })
                    ToolItem(BadoIcons.Image, stringResource(R.string.tiff_save_page), enabled = !tiff.busy, onClick = { startTiffPng(current - 1) })
                }
                if (vm.exportFormats.isNotEmpty()) {
                    ToolItem("⇄", stringResource(R.string.convert), enabled = pdf?.busy != true && pending.isEmpty(), onClick = { if (canOutputPdf()) showConvert = true })
                }
                ToolItem("⎙", stringResource(R.string.print), enabled = pdf?.busy != true && pending.isEmpty(), onClick = { startPrint() })
                ToolItem("⇪", stringResource(R.string.share), enabled = pdf?.busy != true && pending.isEmpty(), onClick = startShare)
            }
        }
    }

    if (showAttachments && word != null) {
        // An e-mail's attachments: each opened in the app that suits it (this one included) or shared.
        AlertDialog(
            onDismissRequest = { showAttachments = false },
            title = { Text(stringResource(R.string.attachments)) },
            text = {
                Column {
                    word.attachments.forEachIndexed { i, name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name, maxLines = 2, modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                scope.launch {
                                    val uri = word.attachmentFile(i) ?: return@launch
                                    val type = context.contentResolver.getType(uri) ?: "*/*"
                                    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    runCatching { context.startActivity(Intent.createChooser(view, name)) }
                                }
                            }) { Text(stringResource(R.string.attachment_open)) }
                            TextButton(onClick = {
                                scope.launch {
                                    val uri = word.attachmentFile(i) ?: return@launch
                                    Share.file(context, uri, name)
                                }
                            }) { Text(stringResource(R.string.share)) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAttachments = false }) { Text(stringResource(R.string.close)) } },
        )
    }
    if (measuring && pdfMeasure != null) {
        PdfMeasureSheets(pdfMeasure, state.fileName, current - 1, state.pages.getOrNull(current - 1), onShow = { p ->
            scope.launch { list.animateScrollToItem(p.coerceIn(0, state.pages.lastIndex)) }
            Unit
        })
    }
    ocrPage?.let { page ->
        // The page drawn at about 300 dpi for an A4 page, the size Tesseract reads best.
        OcrDialog("${state.fileName.substringBeforeLast('.')}-s${page + 1}", source = { vm.renderForPrint(page, 2480) }, onDone = { ocrPage = null })
    }

    pdf?.formFields?.takeIf { fields -> fields.any { it.kind != FormFieldKind.OTHER } }?.let { fields ->
        FormSheet(fields, onDismiss = pdf::closeForm, onApply = { changes ->
            if (changes.isEmpty()) pdf.closeForm() else pdf.fillForm(changes)
        })
    }

    if (editingPicked) {
        pdf?.pickedText?.let { (_, t) ->
            TextStampDialog(
                initialText = t.text,
                initialLook = t.look,
                onDismiss = { editingPicked = false },
            ) { text, look ->
                editingPicked = false
                pdf.changePicked(text = text, look = look)
            }
        } ?: run { editingPicked = false }
    }

    notePlace?.let { (page, x, y) ->
        TextStampDialog(onDismiss = { notePlace = null }) { text, look ->
            notePlace = null
            commitStrokes()
            pdf?.addText(page, x, y, text, look)
        }
    }

    if (showRedact && pdf != null) {
        RedactSheet(
            marks = pdf.redactionMarks,
            busy = pdf.busy,
            onDismiss = { showRedact = false },
            onMark = pdf::markRedactions,
            onDrawArea = {
                commitStrokes()
                annotating = false
                placing = null
                pdf.dropPick()
                pdf.clearSelection()
                showRedact = false
                drawingRedaction = true
            },
            onApply = { pdf.applyRedactions { showRedact = false } },
            onClear = pdf::clearRedactionMarks,
        )
    }

    if (showTiffOcr && tiff != null) {
        ModalBottomSheet(onDismissRequest = { showTiffOcr = false }) {
            SheetRows {
                Text(
                    stringResource(R.string.tiff_ocr),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.tiff_ocr_this_page)) },
                    supportingContent = { Text(stringResource(R.string.tiff_ocr_this_page_hint)) },
                    modifier = Modifier.clickable {
                        showTiffOcr = false
                        ocrPage = current - 1
                    },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.tiff_ocr_pdf)) },
                    supportingContent = { Text(stringResource(R.string.tiff_ocr_pdf_hint)) },
                    modifier = Modifier.clickable {
                        showTiffOcr = false
                        startTiffSearchable(emptyList())
                    },
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    tiff?.ocrProgress?.let { (at, of) ->
        AlertDialog(onDismissRequest = {}, confirmButton = {
            TextButton(onClick = tiff::cancelOcr) { Text(stringResource(R.string.cancel)) }
        }, text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.CircularProgressIndicator()
                Text(stringResource(R.string.ocr_progress, at, of))
            }
        })
    }

    pdf?.ocrProgress?.let { (at, of) ->
        AlertDialog(onDismissRequest = {}, confirmButton = {
            TextButton(onClick = pdf::cancelOcr) { Text(stringResource(R.string.cancel)) }
        }, text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.CircularProgressIndicator()
                Text(stringResource(R.string.ocr_progress, at, of))
            }
        })
    }

    if (showCompress && pdf != null) {
        ModalBottomSheet(onDismissRequest = { showCompress = false }) {
            SheetRows {
                Text(
                    stringResource(R.string.compress_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                for ((forScreen, title, hint) in listOf(
                    Triple(false, R.string.compress_standard, R.string.compress_standard_hint),
                    Triple(true, R.string.compress_screen, R.string.compress_screen_hint),
                )) {
                    ListItem(
                        headlineContent = { Text(stringResource(title)) },
                        supportingContent = { Text(stringResource(hint)) },
                        modifier = Modifier.clickable {
                            showCompress = false
                            pdf.compress(forScreen)
                        },
                    )
                }
                Text(
                    stringResource(R.string.compress_note),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showPassword && pdf != null) {
        if (pdf.isProtected) {
            AlertDialog(
                onDismissRequest = { showPassword = false },
                title = { Text(stringResource(R.string.unprotect_title)) },
                text = { Text(stringResource(R.string.unprotect_body)) },
                confirmButton = {
                    TextButton(onClick = {
                        showPassword = false
                        pdf.unprotect()
                    }) { Text(stringResource(R.string.unprotect)) }
                },
                dismissButton = { TextButton(onClick = { showPassword = false }) { Text(stringResource(R.string.cancel)) } },
            )
        } else {
            PasswordDialog(
                title = stringResource(R.string.protect_title),
                message = stringResource(R.string.protect_body),
                problem = null,
                confirm = stringResource(R.string.protect),
                onDismiss = { showPassword = false },
                onConfirm = {
                    showPassword = false
                    pdf.protect(it)
                },
            )
        }
    }

    if (drawSignature) {
        SignaturePad(SavedSignatures(File(context.filesDir, "signatures.txt")), onDismiss = { drawSignature = false }) {
            drawSignature = false
            placing = it
        }
    }

    // After a slide is added, copied, moved or deleted, show it.
    LaunchedEffect(slides?.goTo) {
        val target = slides?.goTo ?: return@LaunchedEffect
        slides.goTo = null
        list.animateScrollToItem(target.coerceIn(0, state.pages.lastIndex.coerceAtLeast(0)))
    }
    notesFor?.let { at ->
        var text by remember(at) { mutableStateOf<String?>(null) }
        LaunchedEffect(at) { text = slides?.notes(at).orEmpty() }
        AlertDialog(
            onDismissRequest = { notesFor = null },
            title = { Text(stringResource(R.string.slide_notes_title, at + 1)) },
            text = {
                OutlinedTextField(
                    value = text.orEmpty(),
                    onValueChange = { text = it },
                    enabled = text != null,
                    minLines = 5,
                    placeholder = { Text(stringResource(R.string.slide_notes_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    notesFor = null
                    text?.let { slides?.setNotes(at, it) }
                }, enabled = text != null) { Text(stringResource(R.string.apply)) }
            },
            dismissButton = { TextButton(onClick = { notesFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    newTextBoxOn?.let { at ->
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newTextBoxOn = null },
            title = { Text(stringResource(R.string.slide_add_text)) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 2, modifier = Modifier.fillMaxWidth().takesKeyboard()) },
            confirmButton = {
                TextButton(onClick = {
                    newTextBoxOn = null
                    slides?.addTextBox(at, text)
                }, enabled = text.isNotBlank()) { Text(stringResource(R.string.apply)) }
            },
            dismissButton = { TextButton(onClick = { newTextBoxOn = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    slides?.editingText?.let { (_, shape) ->
        var text by remember(shape) { mutableStateOf(shape.text) }
        AlertDialog(
            onDismissRequest = slides::cancelText,
            title = { Text(stringResource(R.string.slide_text)) },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth().takesKeyboard()) },
            confirmButton = { TextButton(onClick = { slides.setText(text) }) { Text(stringResource(R.string.apply)) } },
            dismissButton = { TextButton(onClick = slides::cancelText) { Text(stringResource(R.string.cancel)) } },
        )
    }


    vm.recoveryOffer?.let { copy ->
        val time = remember(copy) { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(copy.savedAt)) }
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.recovery_title)) },
            text = { Text(stringResource(R.string.recovery_text, time)) },
            confirmButton = { TextButton(onClick = vm::restoreRecovery) { Text(stringResource(R.string.recovery_restore)) } },
            dismissButton = { TextButton(onClick = vm::discardRecovery) { Text(stringResource(R.string.recovery_discard)) } },
        )
    }

    if (presenting && slides != null) {
        PresentScreen(slides, state, start = current - 1, onClose = { presenting = false })
    }

    if (showReading) {
        ModalBottomSheet(onDismissRequest = { showReading = false }) {
            SheetRows {
                Text(
                    stringResource(R.string.reading),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                if (vm.canReadAloud) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.reflow)) },
                        supportingContent = { Text(stringResource(R.string.reflow_hint)) },
                        modifier = Modifier.clickable {
                            showReading = false
                            reflowFrom = current - 1
                        },
                    )
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.read_aloud)) },
                        supportingContent = { Text(stringResource(R.string.read_aloud_hint)) },
                        modifier = Modifier.clickable {
                            showReading = false
                            vm.startReading(current - 1)
                        },
                    )
                }
                SettingRow(stringResource(R.string.night_mode), stringResource(R.string.night_mode_hint), reading.night, reading::updateNight)
                if (reading.night) SettingRow(stringResource(R.string.dark_pages), stringResource(R.string.dark_pages_hint), reading.darkPages, reading::updateDarkPages)
                SettingRow(stringResource(R.string.keep_screen_on), null, reading.keepScreenOn, reading::updateKeepScreenOn)
                SettingRow(stringResource(R.string.volume_keys), stringResource(R.string.volume_keys_hint), reading.volumeKeys, reading::updateVolumeKeys)
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showConvert) {
        ModalBottomSheet(onDismissRequest = { showConvert = false }) {
            SheetRows {
                Text(
                    stringResource(R.string.convert_to),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                for (format in vm.exportFormats) {
                    ListItem(
                        headlineContent = { Text(format.label) },
                        supportingContent = { Text(convertedName(state.fileName, format.ext)) },
                        modifier = Modifier.clickable {
                            showConvert = false
                            converting = format
                            createFile.launch(CreateFile.Request(convertedName(state.fileName, format.ext), format.mime))
                        },
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showPages) {
        ModalBottomSheet(onDismissRequest = { showPages = false }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.pages), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (vm.canEditPages || tiff != null) {
                    TextButton(onClick = {
                        selecting = !selecting
                        selected.clear()
                    }) { Text(stringResource(if (selecting) R.string.done else R.string.select)) }
                }
                if (!selecting) {
                    TextButton(onClick = {
                        showPages = false
                        showGoTo = true
                    }) { Text(stringResource(R.string.go_to_page)) }
                } else if (selected.size < state.pages.size) {
                    TextButton(onClick = {
                        selected.clear()
                        selected.addAll(state.pages.indices)
                    }) { Text(stringResource(R.string.select_all)) }
                }
            }
            if (selecting && pdf != null) {
                val picked = selected.sorted()
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    BadoToolButton(stringResource(R.string.rotate_left), onClick = { pdf.rotatePages(picked, -90) }, icon = BadoIcons.RotateLeft, enabled = picked.isNotEmpty())
                    BadoToolButton(stringResource(R.string.rotate_right), onClick = { pdf.rotatePages(picked, 90) }, icon = BadoIcons.Rotate, enabled = picked.isNotEmpty())
                    TextButton(onClick = {
                        pdf.deletePages(picked)
                        selected.clear()
                    }, enabled = picked.isNotEmpty() && picked.size < state.pages.size) { Text(stringResource(R.string.delete)) }
                    TextButton(onClick = {
                        if (pdf.redactionMarks > 0) showPages = false
                        if (canOutputPdf()) {
                            extractPages = picked
                            extractFile.launch(CreateFile.Request(editedName.replace("-duzenlendi", "-sayfalar"), "application/pdf"))
                        }
                    }, enabled = picked.isNotEmpty() && !pdf.busy && pending.isEmpty()) { Text(stringResource(R.string.extract)) }
                    TextButton(onClick = { addPdf.launch(arrayOf("application/pdf")) }) { Text(stringResource(R.string.add_pdf)) }
                }
                Text(
                    pluralStringResource(R.plurals.pages_selected, picked.size, picked.size),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            if (selecting && tiff != null) {
                val picked = selected.sorted()
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    BadoToolButton(stringResource(R.string.rotate_left), onClick = { tiff.rotate(picked, -1) }, icon = BadoIcons.RotateLeft, enabled = picked.isNotEmpty() && !tiff.busy)
                    BadoToolButton(stringResource(R.string.rotate_right), onClick = { tiff.rotate(picked, 1) }, icon = BadoIcons.Rotate, enabled = picked.isNotEmpty() && !tiff.busy)
                    BadoToolButton(stringResource(R.string.tiff_save_pdf), onClick = { startTiffPdf(picked) }, icon = BadoIcons.Save, enabled = picked.isNotEmpty() && !tiff.busy)
                    BadoToolButton(stringResource(R.string.tiff_ocr_pdf), onClick = { startTiffSearchable(picked) }, icon = BadoIcons.SearchText, enabled = picked.isNotEmpty() && !tiff.busy)
                    BadoToolButton(stringResource(R.string.tiff_save_page), onClick = { picked.firstOrNull()?.let { startTiffPng(it) } }, icon = BadoIcons.Image, enabled = picked.size == 1 && !tiff.busy)
                }
                Text(
                    pluralStringResource(R.plurals.pages_selected, picked.size, picked.size),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (current - 1).coerceAtLeast(0))
            LazyVerticalGrid(
                columns = GridCells.Adaptive(96.dp),
                state = grid,
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.pages.size, key = { it }) { i ->
                    val (w, h) = state.pages[i]
                    // Read out as "selected": the ticked pages while choosing, otherwise the page on screen.
                    val marked = if (selecting) i in selected else i + 1 == current
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable {
                            if (selecting) {
                                if (i in selected) selected.remove(i) else selected.add(i)
                            } else {
                                showPages = false
                                scope.launch { list.scrollToItem(i) }
                            }
                        }.semantics { this.selected = marked },
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(w / h)
                                .background(if (invertOnScreen) Color.Black else Color.White)
                                .border(
                                    if (i in selected) 4.dp else if (!selecting && i + 1 == current) 3.dp else 1.dp,
                                    when {
                                        i in selected -> MaterialTheme.colorScheme.tertiary
                                        !selecting && i + 1 == current -> MaterialTheme.colorScheme.primary
                                        else -> Color(0x33000000)
                                    },
                                ),
                        ) {
                            vm.thumbnail(i)?.let { bmp ->
                                Image(
                                    bmp.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.FillWidth,
                                    colorFilter = if (invertOnScreen) invertColors else null,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }

    SavedFileOffer(vm.savedFile, vm::dismissSaved)

    if (vm.askClose) {
        // Word and slides: "Save" over the opened file when allowed. A PDF is never saved over
        // (docs/KAYIP-DENETIMI.md): only "Save as" a new file.
        val inPlace = when {
            slides != null -> slides.savesInPlace
            word != null -> word.savesInPlace
            else -> false
        }
        UnsavedChangesDialog(
            onSave = {
                vm.answerClose(null)
                if (slides != null) startSlidesSave(true) else startWordSave(true)
                Unit
            }.takeIf { inPlace },
            blockedReason = when {
                slides != null -> slides.inPlaceBlock
                word != null -> word.inPlaceBlock
                else -> stringResource(R.string.save_blocked_pdf)
            },
            onSaveAs = {
                vm.answerClose(null)
                when {
                    slides != null -> startSlidesSaveAs(true)
                    word != null -> startWordSaveAs(true)
                    else -> {
                        closeAfterSave = pdf?.redactionMarks == 0
                        startSave()
                    }
                }
            },
            onDiscard = { vm.answerClose(true) },
            onStay = { vm.answerClose(null) },
        )
    }

    if (showGoTo) {
        var text by remember { mutableStateOf("") }
        val target = text.toIntOrNull()?.takeIf { it in 1..state.pages.size }
        val go = {
            if (target != null) {
                showGoTo = false
                scope.launch { list.scrollToItem(target - 1) }
            }
        }
        AlertDialog(
            onDismissRequest = { showGoTo = false },
            title = { Text(stringResource(R.string.go_to_page)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(6) },
                    label = { Text(stringResource(R.string.page_number_range, state.pages.size)) },
                    singleLine = true,
                    isError = text.isNotEmpty() && target == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { go() }),
                    modifier = Modifier.takesKeyboard(),
                )
            },
            confirmButton = { TextButton(enabled = target != null, onClick = go) { Text(stringResource(R.string.go)) } },
            dismissButton = { TextButton(onClick = { showGoTo = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Over the foot of a document opened where it was left: which page that is, and the way back to the first. */
@Composable
internal fun BoxScope.ResumeNote(where: String, onStart: () -> Unit) {
    Row(
        Modifier.align(Alignment.BottomCenter).padding(12.dp).clip(Bado.shapes.control)
            .background(MaterialTheme.colorScheme.inverseSurface)
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(where, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface)
        TextButton(onClick = onStart) { Text(stringResource(R.string.resume_to_start), color = MaterialTheme.colorScheme.inversePrimary) }
    }
}

@Composable
private fun SettingRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (hint != null) { { Text(hint) } } else null,
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

/** Shapes the slide editor adds: a symbol, PowerPoint's name for it and what to call it. */
private val SLIDE_SHAPES = listOf(
    Triple("▭", "rect", R.string.shape_rect),
    Triple("▢", "roundRect", R.string.shape_round_rect),
    Triple("●", "ellipse", R.string.shape_ellipse),
    Triple("▲", "triangle", R.string.shape_triangle),
    Triple("➜", "rightArrow", R.string.shape_arrow),
    Triple("★", "star5", R.string.shape_star),
    Triple("♥", "heart", R.string.shape_heart),
    Triple("❝", "wedgeRoundRectCallout", R.string.shape_callout),
)
