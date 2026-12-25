package org.mobileofficefree.app

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.activity.compose.LocalActivity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val hitColor = Color(0x66FFD54F)
private val currentHitColor = Color(0xFFFF9800)

/** Plain text with line numbers: search (Turkish-letter insensitive), text size, wrapping, night colours. */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun TextScreen(vm: TextViewModel, state: TextUiState, reading: ReadingSettings) {
    val context = LocalContext.current
    // Opens at the line it was left at the last time, in the size it was read in.
    val list = key(state.uri) { rememberLazyListState(initialFirstVisibleItemIndex = vm.startLine.coerceIn(0, state.lines.lastIndex.coerceAtLeast(0))) }
    val scope = rememberCoroutineScope()
    val fontSize = reading.plainTextSize
    val wrap = reading.plainTextWrap
    var searching by remember(state.uri) { mutableStateOf(false) }
    // The line the find bar was opened on: the first place shown is the one from there on.
    var searchFrom by remember(state.uri) { mutableIntStateOf(0) }
    val openSearch = {
        searchFrom = list.firstVisibleItemIndex
        searching = true
    }
    val closeSearch = {
        searching = false
        vm.search("")
    }
    val night = reading.night
    val paper = if (night) Color(0xFF1B1B1B) else Color.White
    val ink = if (night) Color(0xFFE0E0E0) else Color(0xFF1B1B1B)
    val gutterInk = if (night) Color(0xFF8A8A8A) else Color(0xFF9E9E9E)
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = fontSize.sp, color = ink)
    val digits = state.lineCount.toString().length
    val matchesByLine = remember(vm.matches) { vm.matches.withIndex().groupBy({ it.value.line }, { it.index to it.value }) }

    var showConvert by remember { mutableStateOf(false) }
    var pageSetupFor by remember { mutableStateOf<ExportFormat?>(null) }
    var pageSetup by remember { mutableStateOf(TextPageSetup()) }
    // A conversion or a re-encoded copy waits for the person to pick where it goes.
    var target by remember { mutableStateOf<Any?>(null) }
    val createFile = rememberLauncherForActivityResult(CreateFile()) { uri ->
        when (val t = target) {
            is ExportFormat -> if (uri != null) vm.exportTo(uri, t, pageSetup)
            is TextEncoding -> if (uri != null) vm.saveAs(uri, t) else vm.saveAsCancelled()
        }
        target = null
    }
    // "Save as…": a new text file in the file's own encoding (other encodings are under Convert).
    val startSaveAs = {
        target = vm.saveAsEncoding()
        createFile.launch(CreateFile.Request(state.fileName, "text/plain"))
    }
    // "Save": over the file when allowed; otherwise it says why and opens "Save as".
    val startSave = {
        if (vm.inPlaceBlock == null) {
            vm.save()
        } else {
            vm.explainSaveAs()
            startSaveAs()
        }
    }
    // "Share": the file as last saved; with unsaved typing the person chooses first.
    var askShare by remember { mutableStateOf(false) }
    val shareSaved: () -> Unit = {
        val shown = vm.state ?: state
        Share.file(context, shown.uri, shown.fileName)
    }
    val startShare: () -> Unit = {
        if (vm.dirty) {
            askShare = true
        } else {
            shareSaved()
        }
    }
    if (askShare) {
        ShareUnsavedDialog(
            onSaveAndShare = if (vm.inPlaceBlock == null) {
                {
                    askShare = false
                    vm.save(onSaved = shareSaved)
                }
            } else {
                null
            },
            blockedReason = vm.inPlaceBlock,
            onShareSaved = {
                askShare = false
                shareSaved()
            },
            onCancel = { askShare = false },
        )
    }
    // Back takes one step at a time: the find bar, then the editor, then the file.
    BackHandler { vm.requestClose() }
    BackHandler(enabled = vm.editing) { vm.finishEditing() }
    BackHandler(enabled = searching && !vm.editing, onBack = closeSearch)
    val latest by rememberUpdatedState(state)
    LaunchedEffect(state.uri) {
        snapshotFlow { list.firstVisibleItemIndex }.debounce(500).collect { vm.reportPosition(latest, it) }
    }
    DisposableEffect(state.uri) { onDispose { vm.reportPosition(latest, list.firstVisibleItemIndex) } }
    var resumed by remember(state.uri) { mutableStateOf(vm.startLine > 0 && vm.pendingFind == null) }
    if (resumed) {
        LaunchedEffect(Unit) {
            delay(RESUME_NOTE_MS)
            resumed = false
        }
    }
    val view = LocalView.current
    DisposableEffect(reading.keepScreenOn) {
        view.keepScreenOn = reading.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    // The volume keys and a keyboard work here as in the other viewers.
    val activity = LocalActivity.current as? MainActivity
    val turn: (Int) -> Unit = { step ->
        val page = list.layoutInfo.viewportSize.height * 0.9f
        scope.launch { list.animateScrollBy(step * page) }
    }
    DisposableEffect(activity, reading.volumeKeys, state.uri, vm.editing) {
        if (reading.volumeKeys && !vm.editing) activity?.volumeKeyHandler = turn
        onDispose { activity?.volumeKeyHandler = null }
    }
    val save by rememberUpdatedState(startSave)
    DisposableEffect(activity, state.uri) {
        activity?.shortcutHandler = { key ->
            when (key) {
                Shortcut.SAVE -> if (vm.dirty && !vm.busy) { save(); true } else false
                Shortcut.FIND -> if (!vm.editing) { openSearch(); true } else false
                Shortcut.UNDO -> if (vm.editing) { vm.undo(); true } else false
                Shortcut.REDO -> if (vm.editing) { vm.redo(); true } else false
                Shortcut.PRINT -> false
                // While editing, these keys move the cursor in the field.
                else -> if (vm.editing) {
                    false
                } else {
                    when (key) {
                        Shortcut.NEXT_PAGE -> turn(1)
                        Shortcut.PREVIOUS_PAGE -> turn(-1)
                        Shortcut.FIRST_PAGE -> scope.launch { list.scrollToItem(0) }
                        else -> scope.launch { list.scrollToItem(latest.lines.lastIndex.coerceAtLeast(0)) }
                    }
                    true
                }
            }
        }
        onDispose { activity?.shortcutHandler = null }
    }
    LaunchedEffect(vm.notice) {
        vm.notice?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.consumeNotice()
        }
    }

    // Bring the current hit into view.
    // Opened from a search inside files: the search bar opens with the words and shows the first match.
    LaunchedEffect(state.uri, vm.pendingFind) {
        val wanted = vm.takePendingFind() ?: return@LaunchedEffect
        if (!vm.editing) {
            searching = true
            vm.search(wanted)
        }
    }
    LaunchedEffect(vm.currentMatch, vm.matches) {
        vm.matches.getOrNull(vm.currentMatch)?.let { list.scrollToItem((it.line - 2).coerceAtLeast(0)) }
    }

    // Above the keyboard: without it the lower half of the text, and the cursor, stayed behind the keyboard.
    Column(Modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            title = {
                Column {
                    Text(state.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        pluralStringResource(R.plurals.text_info, state.lineCount, state.encoding.label, state.lineCount),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = vm::requestClose) {
                    Icon(BadoIcons.Back, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                if (vm.editing) {
                    TextButton(onClick = startSave, enabled = vm.dirty && !vm.busy) { Text(stringResource(R.string.save)) }
                    TextButton(onClick = vm::finishEditing) { Text(stringResource(R.string.done)) }
                } else if (state.editable) {
                    TextButton(onClick = { vm.startEditing(list.firstVisibleItemIndex) }) { Text(stringResource(R.string.edit)) }
                }
                // "Save as…" a new file is always within reach. A− / A+ sit behind ⋮ too: with large
                // text (and Turkish's longer words) they took the bar and squeezed the file name out.
                var more by remember { mutableStateOf(false) }
                Box {
                    BadoMoreButton(onClick = { more = true })
                    DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                        BadoMenuItem(stringResource(R.string.save_as), icon = BadoIcons.Save, enabled = !vm.busy, onClick = {
                            more = false
                            startSaveAs()
                        })
                        if (!vm.editing) {
                            // The menu stays open so the size can be stepped several times.
                            BadoMenuItem(
                                stringResource(R.string.a11y_text_smaller),
                                icon = BadoIcons.Minus,
                                enabled = fontSize > ReadingSettings.PLAIN_SIZES.start,
                                onClick = { reading.updatePlainTextSize(fontSize - 2f) },
                            )
                            BadoMenuItem(
                                stringResource(R.string.a11y_text_larger),
                                icon = BadoIcons.Plus,
                                enabled = fontSize < ReadingSettings.PLAIN_SIZES.endInclusive,
                                onClick = { reading.updatePlainTextSize(fontSize + 2f) },
                            )
                        }
                    }
                }
            },
        )
        if (state.truncated) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.text_truncated, TextViewModel.MAX_BYTES / (1024 * 1024)),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.repaired != null && !vm.editing) {
            Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.text_garbled), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::applyRepair) { Text(stringResource(R.string.text_repair)) }
                }
            }
        }
        if (searching && !vm.editing) {
            DocumentFindBar(
                query = vm.query,
                onQuery = { vm.search(it, searchFrom) },
                hint = stringResource(R.string.search_in_text),
                status = when {
                    vm.query.isEmpty() -> ""
                    vm.matches.isEmpty() -> stringResource(R.string.no_matches)
                    else -> stringResource(R.string.page_counter, vm.currentMatch + 1, vm.matches.size)
                },
                found = vm.matches.isNotEmpty(),
                onStep = vm::nextMatch,
            )
        }
        val gutterWidth = with(LocalDensity.current) {
            rememberTextMeasurer().measure("0".repeat(digits), style).size.width.toDp() + 12.dp
        }
        val charWidth = with(LocalDensity.current) { rememberTextMeasurer().measure("0", style).size.width.toDp() }
        val longest = remember(state) { state.lines.maxOfOrNull { it.text.length } ?: 0 }
        val hScroll = rememberScrollState()
        if (vm.editing) {
            // The whole text in one field; line numbers come back after "Done".
            TextEditor(vm.draft, vm::updateDraft, style, ink, Modifier.weight(1f).fillMaxWidth().background(paper))
        } else Box(Modifier.weight(1f).fillMaxWidth().background(paper)) {
            SelectionContainer {
                LazyColumn(
                    state = list,
                    modifier = if (wrap) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier.fillMaxHeight().horizontalScroll(hScroll).width(gutterWidth + charWidth * (longest + 2))
                    },
                ) {
                    items(state.lines.size) { i ->
                        val line = state.lines[i]
                        Row(Modifier.fillMaxWidth().padding(end = 8.dp)) {
                            Text(
                                if (line.continued) "" else line.number.toString(),
                                style = style.copy(color = gutterInk),
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(gutterWidth).padding(end = 8.dp),
                            )
                            Text(highlight(line.text, matchesByLine[i], vm.currentMatch), style = style, softWrap = wrap)
                        }
                    }
                }
            }
            if (resumed && !searching) {
                ResumeNote(
                    where = stringResource(R.string.resume_note_line, state.lines.getOrNull(vm.startLine)?.number ?: 1),
                    onStart = {
                        resumed = false
                        scope.launch { list.scrollToItem(0) }
                    },
                )
            }
        }
        SoftToolbar {
            run {
                if (!vm.editing) {
                    ToolItem("⌕", stringResource(R.string.search), onClick = { if (searching) closeSearch() else openSearch() })
                    ToolItem("↩", stringResource(if (wrap) R.string.wrap_off else R.string.wrap_on), onClick = { reading.updatePlainTextWrap(!wrap) })
                } else {
                    ToolItem(BadoIcons.Undo, stringResource(R.string.undo), enabled = vm.canUndo, onClick = vm::undo)
                    ToolItem(BadoIcons.Redo, stringResource(R.string.redo), enabled = vm.canRedo, onClick = vm::redo)
                }
                ToolItem(if (night) "☀" else "☾", stringResource(if (night) R.string.day_short else R.string.night_short), onClick = { reading.updateNight(!night) })
                ToolItem("⇄", stringResource(R.string.convert), onClick = { showConvert = true })
                ToolItem("⇪", stringResource(R.string.share), enabled = !vm.busy, onClick = startShare)
            }
        }
    }

    if (showConvert) {
        ModalBottomSheet(onDismissRequest = { showConvert = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.convert_to),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                for (format in TEXT_FORMATS) {
                    ListItem(
                        headlineContent = { Text(format.label) },
                        supportingContent = { Text(convertedName(state.fileName, format.ext)) },
                        modifier = Modifier.clickable {
                            showConvert = false
                            if (format.hasPages()) {
                                pageSetupFor = format
                            } else {
                                target = format
                                createFile.launch(CreateFile.Request(convertedName(state.fileName, format.ext), format.mime))
                            }
                        },
                    )
                }
                HorizontalDivider()
                Text(
                    stringResource(R.string.text_save_encoding),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                for (enc in TextEncoding.entries) {
                    ListItem(
                        headlineContent = { Text(enc.label) },
                        supportingContent = if (enc.matches(state.encoding)) { { Text(stringResource(R.string.text_current_encoding)) } } else null,
                        modifier = Modifier.clickable {
                            showConvert = false
                            target = enc
                            createFile.launch(CreateFile.Request(state.fileName, "text/plain"))
                        },
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    pageSetupFor?.let { format ->
        TextPageSetupSheet(
            setup = pageSetup,
            onChange = { pageSetup = it },
            onDismiss = { pageSetupFor = null },
            onContinue = {
                pageSetupFor = null
                target = format
                createFile.launch(CreateFile.Request(convertedName(state.fileName, format.ext), format.mime))
            },
            title = format.label,
        )
    }

    SavedFileOffer(vm.savedFile, vm::dismissSaved)

    vm.pendingLeave?.let {
        val blocked = vm.inPlaceBlock
        UnsavedChangesDialog(
            onSave = { vm.answerLeave(true) }.takeIf { blocked == null },
            blockedReason = blocked,
            onSaveAs = {
                vm.leaveBySaveAs()
                startSaveAs()
            },
            onDiscard = { vm.answerLeave(false) },
            onStay = { vm.answerLeave(null) },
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
}

private fun highlight(text: String, hits: List<Pair<Int, TextMatch>>?, current: Int): AnnotatedString {
    if (hits.isNullOrEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        for ((index, m) in hits) {
            addStyle(SpanStyle(background = if (index == current) currentHitColor else hitColor), m.start, m.end)
        }
    }
}

/** Paper, orientation, margins, font and size for text becoming a PDF or a document. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextPageSetupSheet(setup: TextPageSetup, onChange: (TextPageSetup) -> Unit, onDismiss: () -> Unit, onContinue: () -> Unit, title: String) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.page_setup_for, title), style = MaterialTheme.typography.titleLarge)
            SetupRow(stringResource(R.string.pdf_paper)) {
                for (p in Paper.entries) SetupChip(p.label, setup.paper == p) { onChange(setup.copy(paper = p)) }
            }
            SetupRow(stringResource(R.string.pdf_orientation)) {
                SetupChip(stringResource(R.string.pdf_portrait), !setup.landscape) { onChange(setup.copy(landscape = false)) }
                SetupChip(stringResource(R.string.pdf_landscape), setup.landscape) { onChange(setup.copy(landscape = true)) }
            }
            SetupRow(stringResource(R.string.pdf_margins)) {
                SetupChip(stringResource(R.string.pdf_margins_narrow), setup.marginPt == 36f) { onChange(setup.copy(marginPt = 36f)) }
                SetupChip(stringResource(R.string.pdf_margins_normal), setup.marginPt == 72f) { onChange(setup.copy(marginPt = 72f)) }
                SetupChip(stringResource(R.string.pdf_margins_wide), setup.marginPt == 108f) { onChange(setup.copy(marginPt = 108f)) }
            }
            SetupRow(stringResource(R.string.text_font)) {
                SetupChip(stringResource(R.string.text_font_sans), setup.font == TextFont.SANS) { onChange(setup.copy(font = TextFont.SANS)) }
                SetupChip(stringResource(R.string.text_font_serif), setup.font == TextFont.SERIF) { onChange(setup.copy(font = TextFont.SERIF)) }
                SetupChip(stringResource(R.string.text_font_mono), setup.font == TextFont.MONO) { onChange(setup.copy(font = TextFont.MONO)) }
            }
            SetupRow(stringResource(R.string.text_size)) {
                for (size in listOf(9f, 10f, 11f, 12f, 14f, 16f)) {
                    SetupChip("${size.toInt()} pt", setup.sizePt == size) { onChange(setup.copy(sizePt = size)) }
                }
            }
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Text(stringResource(R.string.continue_to_save))
            }
        }
    }
}

@Composable
private fun SetupRow(title: String, chips: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
private fun SetupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}
