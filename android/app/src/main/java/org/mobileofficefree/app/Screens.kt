package org.mobileofficefree.app

import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.material3.Surface
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import org.mobileofficefree.engine.FunctionDoc
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.OutlinedButton
import org.json.JSONObject
import org.mobileofficefree.engine.CellLook
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Spreadsheet types the picker offers (the engine also sniffs content, so a wrong type still opens). */
internal val SPREADSHEET_TYPES = arrayOf(
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "application/vnd.ms-excel.sheet.macroenabled.12",
    "application/vnd.ms-excel",
    "application/vnd.ms-excel.sheet.binary.macroenabled.12",
    "application/vnd.oasis.opendocument.spreadsheet",
    "text/csv",
    "text/comma-separated-values",
    "text/tab-separated-values",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetScreen(vm: SheetViewModel, state: SheetUiState) {
    val saveAsPicker = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) vm.saveTo(uri) else vm.saveCancelled() }
    // "Save as" suggests the same name as an .xlsx, in the opened file's folder where the picker can.
    val saveAs = remember(saveAsPicker) {
        { name: String ->
            val mime = if (name.endsWith(".xlsm", ignoreCase = true)) SPREADSHEET_TYPES[1] else SPREADSHEET_TYPES[0]
            saveAsPicker.launch(CreateFile.Request(name, mime, near = vm.openedUri))
        }
    }
    // An .xls, .csv, .ods…: "Save" first says that a new .xlsx copy is made and the original stays.
    var explainCopy by remember { mutableStateOf(false) }
    val save: () -> Unit = {
        when {
            vm.canSaveInPlace -> vm.saveInPlace()
            vm.convertsOnSave != null -> { explainCopy = true }
            else -> {
                vm.explainSaveAs()
                saveAs(saveName(state.fileName))
            }
        }
    }
    vm.convertsOnSave?.takeIf { explainCopy }?.let { ext ->
        SaveAsCopyDialog(
            ext = ext,
            target = "xlsx",
            alsoNote = vm.inPlaceBlock?.takeIf { vm.isIncomplete },
            onSaveAs = {
                explainCopy = false
                saveAs(saveName(state.fileName))
            },
            onCancel = { explainCopy = false },
        )
    }
    // "Share": the workbook's file as last saved; with unsaved edits the person chooses first.
    val context = androidx.compose.ui.platform.LocalContext.current
    var askShare by remember { mutableStateOf(false) }
    val shareSaved: () -> Unit = {
        val uri = vm.openedUri
        if (uri == null) {
            android.widget.Toast.makeText(context, R.string.share_save_first, android.widget.Toast.LENGTH_LONG).show()
        } else {
            Share.file(context, uri, state.fileName)
        }
    }
    val startShare: () -> Unit = {
        if (vm.hasUnsaved) {
            askShare = true
        } else {
            shareSaved()
        }
    }
    if (askShare) {
        ShareUnsavedDialog(
            onSaveAndShare = if (vm.canSaveInPlace) {
                {
                    askShare = false
                    vm.saveInPlace(then = shareSaved)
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
    var pdfSetup by remember { mutableStateOf(PdfSetup()) }
    var finding by remember { mutableStateOf(false) }
    // Opened from a search inside files: find opens with the words and goes to the first cell.
    var findPrefill by remember { mutableStateOf("") }
    LaunchedEffect(vm.pendingFind) {
        val wanted = vm.takePendingFind() ?: return@LaunchedEffect
        findPrefill = wanted
        finding = true
        vm.find(wanted)
    }
    val closeFind: () -> Unit = {
        finding = false
        findPrefill = ""
        vm.endFind()
    }
    var showPdf by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    if (showPassword) FilePasswordDialog(vm.isProtected, onDismiss = { showPassword = false }, onProtect = vm::setPassword, onUnprotect = { vm.setPassword(null) })
    val activity = androidx.activity.compose.LocalActivity.current as? MainActivity
    var sheetMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var unhiding by remember { mutableStateOf(false) }
    var tabColoring by remember { mutableStateOf(false) }
    // A web or e-mail address the person asked to open: shown first, opened only on "Open".
    var confirmLink by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val savePdf = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) vm.exportPdfTo(uri, pdfSetup) }
    val saveTurkishCsv = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) vm.saveTurkishCsvTo(uri) }
    // The formula bar's text, kept here so that a tap on a cell can go into a formula being typed.
    var formula by remember(state.sheet, state.selectedRow, state.selectedCol) {
        mutableStateOf(TextFieldValue(state.editText, TextRange(state.editText.length)))
    }
    var formulaFocused by remember { mutableStateOf(false) }
    // Typing straight into the selected cell (a second tap on it, F2, or a key typed on the
    // sheet); ends with Enter or another cell.
    var cellEditing by remember(state.sheet) { mutableStateOf(false) }
    // The cell's text arrives from the engine a moment after it is selected: shown then, unless
    // the person has already begun typing (a key pressed right after an arrow keeps what it typed).
    LaunchedEffect(state.editText) {
        if (!cellEditing && !formulaFocused) formula = TextFieldValue(state.editText, TextRange(state.editText.length))
    }
    var lastReference by remember(state.sheet, state.selectedRow, state.selectedCol) { mutableStateOf<TextRange?>(null) }
    var showFormulas by remember { mutableStateOf(false) }
    if (showFormulas) {
        FormulaHelpSheet(vm.functionDocs, onDismiss = { showFormulas = false }) { name ->
            showFormulas = false
            val base = if (formula.text.isEmpty()) TextFieldValue("=", TextRange(1)) else formula
            formula = typeAt(base, "$name(")
        }
    }

    // What is typed in a cell or in the formula bar is in the workbook only once it is entered.
    // Whatever would leave the cell with it (Save, sharing, closing, another cell or sheet) enters
    // it first, and goes on only when it could be entered.
    val focusManager = LocalFocusManager.current
    val enterTyped: (() -> Unit) -> Unit = { then ->
        val typed = formula.text.takeIf { (cellEditing || formulaFocused) && it != state.editText }
        cellEditing = false
        focusManager.clearFocus()
        if (typed != null) vm.commitCell(typed, then) else then()
    }
    // A keyboard: Ctrl+S saves, Ctrl+F finds, Ctrl+Z/Y undo and redo, Ctrl+P makes the PDF.
    val leaveCell by rememberUpdatedState(enterTyped)
    androidx.compose.runtime.DisposableEffect(activity, state.fileName) {
        activity?.shortcutHandler = { key ->
            when (key) {
                Shortcut.SAVE -> {
                    leaveCell { save() }
                    true
                }
                Shortcut.FIND -> { leaveCell { finding = true }; true }
                Shortcut.UNDO -> { vm.undo(); true }
                Shortcut.REDO -> { vm.redo(); true }
                Shortcut.PRINT -> { leaveCell { showPdf = true }; true }
                else -> false
            }
        }
        onDispose { activity?.shortcutHandler = null }
    }
    // A formula with a mistake, or a value the cell's rule refuses, comes back to be put right.
    val refused = vm.refusedInput
    LaunchedEffect(refused, state.sheet, state.selectedRow, state.selectedCol) {
        when {
            refused == null -> Unit
            state.sheet != refused.sheet -> vm.forgetRefusedInput()
            // Enter has moved on already: back to that cell first (this runs again once there).
            state.selectedRow != refused.row || state.selectedCol != refused.col -> vm.selectCell(refused.row, refused.col)
            else -> {
                formula = TextFieldValue(refused.text, TextRange(refused.text.length))
                if (!formulaFocused) cellEditing = true
                vm.forgetRefusedInput()
            }
        }
    }

    // The bars around the grid: full screen (the person's choice, kept), or slid away while the
    // sheet is panned on and back with a tap or by panning back. Typing, find and a screen reader
    // keep them in view.
    val viewPrefs = remember(context) { SheetViewPrefs(context) }
    var chrome by remember { mutableStateOf(SheetChrome(fullScreen = viewPrefs.fullScreen)) }
    val screenReader = rememberScreenReaderOn()
    val pinned = formulaFocused || cellEditing || finding || screenReader
    // Read through derived values: panning changes [chrome] many times a second, the screen is
    // drawn again only when a bar comes or goes.
    val barsShown by remember(pinned) { derivedStateOf { chrome.barsShown(pinned) } }
    val fullScreen by remember { derivedStateOf { chrome.fullScreen } }
    val panThreshold = with(LocalDensity.current) { 56.dp.toPx() }
    val imeShown = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // Typing with the keyboard up: the tools and the sheet tabs make room for the cells.
    val typing = imeShown && (formulaFocused || cellEditing || finding)
    // After a tap the bars come back and the grid gets smaller: the tapped cell is kept in view
    // until the sheet is panned again.
    var followSelection by remember { mutableStateOf(false) }
    val setFullScreen: (Boolean) -> Unit = { on ->
        if (on && formulaFocused && !cellEditing) {
            // The formula bar goes with the other bars: what was typed is entered, as on leaving the cell.
            if (formula.text != state.editText) vm.commitCell(formula.text)
            focusManager.clearFocus()
            formulaFocused = false
        }
        viewPrefs.updateFullScreen(on)
        chrome = chrome.withFullScreen(on)
    }
    // Full screen hides the status and navigation bars as well; a swipe from an edge shows them for a moment.
    val window = activity?.window
    val view = LocalView.current
    DisposableEffect(fullScreen, window) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val behaviour = controller?.systemBarsBehavior
        if (fullScreen && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            // Leaving full screen, or the spreadsheet: the bars come back for every other screen.
            if (fullScreen && controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars())
                if (behaviour != null) controller.systemBarsBehavior = behaviour
            }
        }
    }
    // The tool group shown (Format, Insert…), kept while the strip slides away and back.
    var toolTab by rememberSaveable { mutableIntStateOf(0) }
    var goTo by remember { mutableStateOf(false) }
    // The formula bar on several lines, while the person asks for it (a long formula).
    var formulaLines by remember(state.sheet, state.selectedRow, state.selectedCol) { mutableStateOf(false) }
    vm.filterValues?.let { values -> FilterSheet(vm, values) }
    vm.sortTarget?.let { SortDialog(vm, it) }
    vm.validationDialog?.let { ValidationDialog(vm, it) }
    vm.cfRules?.let { CfRulesDialog(vm, it) }
    vm.names?.let { NamesDialog(vm, it) }

    // A row number or column letter held: its menu, where the finger was.
    var headerMenu by remember(state.sheet) { mutableStateOf<Pair<Boolean, Offset>?>(null) }
    val clipboard = remember(context) { context.getSystemService(android.content.ClipboardManager::class.java) }
    // A hardware keyboard on the sheet (and a screen reader's actions): Excel's keys.
    val gridKey: (GridAction) -> Boolean = gridKey@{ action ->
        val s = vm.sheetState ?: return@gridKey false
        val hiddenRow = { r: Int -> s.rows.size(r) <= 0f }
        val hiddenCol = { c: Int -> s.columns.size(c) <= 0f }
        when (action) {
            is GridAction.Move -> when {
                action.jump -> vm.jumpSelection(action.dr, action.dc, action.extend)
                action.extend -> {
                    val b = selectionBounds(s)
                    val (r, c) = extendEnd(s.selectedRow, s.selectedCol, s.endRow, s.endCol, b, action.dr, action.dc, hiddenRow, hiddenCol)
                    vm.extendSelection(r, c)
                }
                else -> {
                    val (r, c) = moveCell(s.selectedRow, s.selectedCol, action.dr, action.dc, s.merges, hiddenRow, hiddenCol)
                    vm.selectCell(r, c)
                }
            }
            is GridAction.Next -> {
                val (r, c) = moveCell(s.selectedRow, s.selectedCol, action.dr, action.dc, s.merges, hiddenRow, hiddenCol)
                vm.selectCell(r, c)
            }
            is GridAction.Home -> {
                val r = if (action.sheetStart) s.frozenRows else if (action.extend) s.endRow else s.selectedRow
                if (action.extend) vm.extendSelection(r, s.frozenCols) else vm.selectCell(r, s.frozenCols)
            }
            is GridAction.End -> {
                val r = (s.usedRows - 1).coerceAtLeast(0)
                val c = (s.usedCols - 1).coerceAtLeast(0)
                if (action.extend) vm.extendSelection(r, c) else vm.selectCell(r, c)
            }
            is GridAction.Page -> return@gridKey false
            is GridAction.Type -> {
                formula = TextFieldValue(action.text, TextRange(action.text.length))
                cellEditing = true
            }
            is GridAction.SelectLine -> if (action.row) vm.selectLine(s.selectedRow, null) else vm.selectLine(null, s.selectedCol)
            GridAction.Edit -> {
                formula = TextFieldValue(s.editText, TextRange(s.editText.length))
                cellEditing = true
            }
            GridAction.EditEmpty -> {
                formula = TextFieldValue("")
                cellEditing = true
            }
            GridAction.Clear -> vm.clearSelection()
            GridAction.Cancel -> when {
                vm.pickedChart != null -> vm.pickChart(null)
                vm.painting -> vm.cancelPainting()
                s.endRow != s.selectedRow || s.endCol != s.selectedCol -> vm.selectCell(s.selectedRow, s.selectedCol)
                else -> return@gridKey false
            }
            GridAction.Copy -> vm.copySelection(cut = false) { clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("cells", it)) }
            GridAction.Cut -> vm.copySelection(cut = true) { clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("cells", it)) }
            GridAction.Paste -> vm.paste(clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString())
            GridAction.Undo -> vm.undo()
            GridAction.Redo -> vm.redo()
            GridAction.SelectAll -> vm.selectAll()
            GridAction.Find -> enterTyped { finding = true }
            GridAction.Save -> enterTyped(save)
            GridAction.Bold -> vm.format("home.bold", JSONObject().put("on", vm.cellLook(s.sheet, s.selectedRow, s.selectedCol)?.bold != true))
            GridAction.Italic -> vm.format("home.italic", JSONObject().put("on", vm.cellLook(s.sheet, s.selectedRow, s.selectedCol)?.italic != true))
            GridAction.Underline -> vm.format("home.underline", JSONObject().put("on", vm.cellLook(s.sheet, s.selectedRow, s.selectedCol)?.underline != true))
        }
        true
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // A tablet, or a phone on its side: the formula bar sits in the top bar beside the name.
        val wide = maxWidth >= 600.dp
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .imePadding(),
        ) {
            // Below the status bar (or, full screen, the camera cut-out), with the bars or without.
            Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars.union(WindowInsets.displayCutout)))
            if (vm.slowWork.on) LinearProgressIndicator(Modifier.fillMaxWidth())
            val formulaRow: @Composable (Modifier) -> Unit = { m ->
                FormulaRow(
                    state = state,
                    value = formula,
                    onValue = { formula = it },
                    focused = formulaFocused,
                    onFocus = { formulaFocused = it },
                    lines = formulaLines,
                    onLines = { formulaLines = it },
                    onGoTo = { enterTyped { goTo = true } },
                    onAllFormulas = { showFormulas = true },
                    onCommit = vm::commitCell,
                    onChoice = { vm.commitCell(it) },
                    turkish = vm.turkish,
                    modifier = m,
                )
            }
            AnimatedVisibility(
                visible = barsShown,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    SheetTopBar(
                        title = state.fileName,
                        onBack = { enterTyped(vm::requestClose) },
                        formula = if (wide) formulaRow else null,
                    ) {
                        // After any change "Save" is here. When it cannot write over the opened file it
                        // says why and opens "Save as": another format (.xls, .csv…) in a short dialog
                        // first, not read whole or a cache copy in a snackbar, a new workbook straight away.
                        if (vm.hasUnsaved) {
                            BadoButton(stringResource(R.string.save), onClick = { enterTyped(save) }, icon = BadoIcons.Save)
                        }
                        BadoIconButton(BadoIcons.Search, stringResource(R.string.a11y_find), onClick = { if (finding) closeFind() else enterTyped { finding = true } }, selected = finding)
                        // PDF, "Save as" and the view choices sit behind ⋮: with large text (and Turkish's
                        // longer words) they used to take the whole bar and squeeze the file name out of sight.
                        var more by remember { mutableStateOf(false) }
                        Box {
                            BadoMoreButton(onClick = { more = true })
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                BadoMenuItem(stringResource(R.string.save_as), icon = BadoIcons.Save, onClick = {
                                    more = false
                                    enterTyped { saveAs(saveName(state.fileName)) }
                                })
                                if (vm.canProtect) {
                                    BadoMenuItem(stringResource(if (vm.isProtected) R.string.password_remove else R.string.password_put), icon = BadoIcons.Lock, onClick = {
                                        more = false
                                        enterTyped { showPassword = true }
                                    })
                                }
                                // The shown sheet for Turkish Excel (";" between fields, decimal comma); the workbook stays as it is.
                                BadoMenuItem(stringResource(R.string.save_turkish_csv), icon = BadoIcons.Download, onClick = {
                                    more = false
                                    enterTyped { saveTurkishCsv.launch(CreateFile.Request(convertedName(state.fileName, "csv"), "text/csv", near = vm.openedUri)) }
                                })
                                BadoMenuItem("PDF", icon = BadoIcons.Download, onClick = {
                                    more = false
                                    enterTyped { showPdf = true }
                                })
                                BadoMenuItem(stringResource(R.string.share), icon = BadoIcons.Share, onClick = {
                                    more = false
                                    enterTyped(startShare)
                                })
                                HorizontalDivider()
                                BadoMenuItem(stringResource(R.string.sheet_go_to), icon = BadoIcons.Select, onClick = {
                                    more = false
                                    enterTyped { goTo = true }
                                })
                                BadoMenuItem(stringResource(R.string.sheet_tool_strip), icon = BadoIcons.Edit, checked = viewPrefs.tools, onClick = {
                                    more = false
                                    viewPrefs.updateTools(!viewPrefs.tools)
                                })
                                BadoMenuItem(stringResource(R.string.sheet_full_screen), icon = BadoIcons.Fit, onClick = {
                                    more = false
                                    setFullScreen(true)
                                })
                                // What opening said (a sheet cut, what saving would lose), to read again.
                                if (vm.fileNotes.isNotEmpty() || vm.inPlaceBlock != null) {
                                    BadoMenuItem(stringResource(R.string.sheet_file_notes), icon = BadoIcons.Info, onClick = {
                                        more = false
                                        vm.showFileNotes()
                                    })
                                }
                            }
                        }
                    }
                    if (!wide) formulaRow(Modifier.fillMaxWidth())
                    if (formulaFocused) {
                        FormulaAssist(value = formula, onValue = { formula = it }, docs = vm.functionDocs, turkish = vm.turkish)
                    }
                    if (finding) {
                        FindBar(vm, initial = findPrefill, onClose = closeFind)
                    } else if (viewPrefs.tools && !typing) {
                        SheetToolBar(vm, vm.cellLook(state.sheet, state.selectedRow, state.selectedCol), tab = toolTab, onTab = { toolTab = it })
                    }
                    HorizontalDivider()
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                SheetGrid(
                    sheet = state.sheet,
                    usedRows = state.usedRows,
                    usedCols = state.usedCols,
                    selectedRow = state.selectedRow,
                    selectedCol = state.selectedCol,
                    endRow = state.endRow,
                    endCol = state.endCol,
                    cellText = vm::cellText,
                    cellLook = vm::cellLook,
                    onViewport = vm::noteViewport,
                    columnAxis = state.columns,
                    rowAxis = state.rows,
                    frozenRows = state.frozenRows,
                    frozenCols = state.frozenCols,
                    merges = state.merges,
                    reveal = vm.reveal,
                    charts = remember(state.pictures, state.charts) { state.pictures + state.charts },
                    chartImage = { box, long -> if (box.isChart) vm.chartPicture(state.sheet, box.index.toInt()) else vm.sheetPicture(state.sheet, box.index.toInt(), long) },
                    noteCells = remember(state.notes) { state.notes.map { it.row.toLong() * 16384 + it.col.toLong() }.toSet() },
                    onResize = vm::resizeLine,
                    wholeLine = state.wholeLine,
                    onChartTap = {
                        chrome = chrome.tapped()
                        vm.pickChart(it)
                    },
                    pickedChart = vm.pickedChart,
                    formulaRefs = if (formulaFocused || cellEditing) remember(formula.text) { formulaReferences(formula.text) } else emptyList(),
                    onSelect = { row, col ->
                        chrome = chrome.tapped()
                        followSelection = true
                        if (vm.placeChart(row, col)) {
                            // The tap put the picked chart there.
                        } else if (!cellEditing && !formulaFocused && vm.paintAt(row, col)) {
                            // The format painter gave the tapped cells the picked-up look.
                            vm.selectCell(row, col)
                        } else if ((formulaFocused || cellEditing) && formula.text.startsWith("=")) {
                            // A tap inside a quoted formula must neither insert an address nor leave
                            // the editor and attempt to save an unfinished string or sheet name.
                            if (pointing(formula)) {
                                val (v, r) = insertReference(formula, cellName(row, col), lastReference)
                                formula = v
                                lastReference = r
                            }
                        } else {
                            // Leaving a cell keeps what was typed in it, or for it in the formula bar, as Excel does.
                            if ((cellEditing || formulaFocused) && formula.text != state.editText) vm.commitCell(formula.text)
                            cellEditing = false
                            vm.selectCell(row, col)
                        }
                    },
                    onExtend = vm::extendSelection,
                    onLine = { row, col ->
                        chrome = chrome.tapped()
                        enterTyped { vm.selectLine(row, col) }
                    },
                    onEditCell = {
                        chrome = chrome.tapped()
                        followSelection = true
                        cellEditing = true
                    },
                    cellEditor = if (cellEditing) {
                        { m ->
                            CellEditor(
                                value = formula,
                                onValue = { formula = it },
                                onFocus = { formulaFocused = it },
                                onTab = { back ->
                                    vm.commitCell(formula.text)
                                    cellEditing = false
                                    // Tab moves right, past a merged cell; Shift+Tab left.
                                    val merged = state.merges.firstOrNull { it[0] == state.selectedRow && it[1] == state.selectedCol }
                                    val beside = if (back) (state.selectedCol - 1).coerceAtLeast(0) else (merged?.get(3) ?: state.selectedCol) + 1
                                    val next = state.merges.firstOrNull { state.selectedRow in it[0]..it[2] && beside in it[1]..it[3] }
                                    vm.selectCell(next?.get(0) ?: state.selectedRow, next?.get(1) ?: beside)
                                },
                                onDone = {
                                    vm.commitCell(formula.text)
                                    cellEditing = false
                                    // Enter moves down, as in Excel.
                                    // Below a merged cell is the row after the whole merged range.
                                    val merged = state.merges.firstOrNull { it[0] == state.selectedRow && it[1] == state.selectedCol }
                                    val below = (merged?.get(2) ?: state.selectedRow) + 1
                                    val next = state.merges.firstOrNull { below in it[0]..it[2] && state.selectedCol in it[1]..it[3] }
                                    vm.selectCell(next?.get(0) ?: below, next?.get(1) ?: state.selectedCol)
                                },
                                modifier = m,
                            )
                        }
                    } else {
                        null
                    },
                    keepSelectionInView = formulaFocused || cellEditing || followSelection,
                    onPan = { dy ->
                        if (followSelection) followSelection = false
                        val next = chrome.panned(dy, panThreshold, pinned)
                        if (next != chrome) chrome = next
                    },
                    zoom = state.zoom,
                    onZoom = vm::setZoom,
                    onSelectAll = {
                        chrome = chrome.tapped()
                        vm.selectAll()
                    },
                    onLineExtend = vm::extendLines,
                    onHeaderMenu = { rows, at -> headerMenu = rows to at },
                    onRange = vm::selectRange,
                    onFill = if (vm.painting) null else vm::autoFill,
                    handles = !cellEditing && !formulaFocused && vm.pickedChart == null,
                    onKey = gridKey,
                    keyFocus = !cellEditing && !formulaFocused && !finding,
                    modifier = Modifier.fillMaxSize(),
                )
                headerMenu?.let { (rows, at) ->
                    SheetHeaderMenu(vm, rows = rows, at = at, onDismiss = { headerMenu = null })
                }
                // The selected cell has a link: one tap goes there (a place in the workbook) or asks
                // to open the address (web or e-mail); nothing opens without it.
                val link = state.links.firstOrNull { it.row.toInt() == state.selectedRow && it.col.toInt() == state.selectedCol }
                if (link != null && !cellEditing && !formulaFocused) {
                    BadoButton(
                        stringResource(R.string.link_open),
                        onClick = {
                            when {
                                link.kind.toInt() == 0 -> vm.followLink(link.target)
                                link.kind.toInt() == 1 && linkOpensOutside(link.target) -> confirmLink = link.target.trim()
                                else -> vm.linkNotOpened(noApp = false)
                            }
                        },
                        icon = BadoIcons.OpenWith,
                        modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                    )
                }
                // Full screen: the one way back besides Back, over the grid's corner.
                if (fullScreen) {
                    BadoIconButton(
                        BadoIcons.Fit,
                        stringResource(R.string.sheet_full_screen_exit),
                        onClick = { setFullScreen(false) },
                        tonal = true,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                    )
                }
            }
            // The sheets, what the selection adds up to and the sheet menu, in one slim row.
            AnimatedVisibility(
                visible = barsShown && !typing,
                enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val tabs = rememberLazyListState()
                        LaunchedEffect(state.sheet, state.sheetNames.size) {
                            val info = tabs.layoutInfo
                            val seen = info.visibleItemsInfo.firstOrNull { it.index == state.sheet }
                            if (seen == null || seen.offset < info.viewportStartOffset || seen.offset + seen.size > info.viewportEndOffset) {
                                tabs.animateScrollToItem(state.sheet.coerceIn(0, (state.sheetNames.size - 1).coerceAtLeast(0)))
                            }
                        }
                        LazyRow(
                            state = tabs,
                            modifier = Modifier.weight(1f).selectableGroup(),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            itemsIndexed(state.sheetNames) { i, name ->
                                SheetTab(
                                    name,
                                    selected = i == state.sheet,
                                    hidden = state.hiddenSheets.getOrElse(i) { false },
                                    tabColor = state.tabColors.getOrElse(i) { 0 },
                                    onClick = { enterTyped { vm.selectSheet(i) } },
                                )
                            }
                        }
                        vm.selectionStats?.takeIf { it.worthShowing() }?.let { stats ->
                            SelectionSummary(stats, wide = wide, turkish = vm.turkish)
                        }
                        Box {
                            TextButton(onClick = { sheetMenu = true }) { Text(stringResource(R.string.sheet_menu)) }
                            DropdownMenu(expanded = sheetMenu, onDismissRequest = { sheetMenu = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.sheet_add)) }, onClick = {
                                    sheetMenu = false
                                    vm.addSheet()
                                })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.freeze_at_cell, cellName(state.selectedRow, state.selectedCol))) },
                                    enabled = state.selectedRow > 0 || state.selectedCol > 0,
                                    onClick = {
                                        sheetMenu = false
                                        vm.freezeAtSelection()
                                    },
                                )
                                for ((label, id) in listOf(
                                    R.string.freeze_top_row to "view.freezeTopRow",
                                    R.string.freeze_first_col to "view.freezeFirstColumn",
                                    R.string.unfreeze to "view.unfreezePanes",
                                )) {
                                    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                        sheetMenu = false
                                        vm.freeze(id)
                                    })
                                }
                                DropdownMenuItem(text = { Text(stringResource(R.string.sheet_rename)) }, onClick = {
                                    sheetMenu = false
                                    renaming = state.sheetNames.getOrElse(state.sheet) { "" }
                                })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.sheet_move_left)) },
                                    enabled = sheetMoveTarget(state.sheet, state.sheetNames.size, left = true) != null,
                                    onClick = {
                                        sheetMenu = false
                                        vm.moveSheet(left = true)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.sheet_move_right)) },
                                    enabled = sheetMoveTarget(state.sheet, state.sheetNames.size, left = false) != null,
                                    onClick = {
                                        sheetMenu = false
                                        vm.moveSheet(left = false)
                                    },
                                )
                                DropdownMenuItem(text = { Text(stringResource(R.string.sheet_duplicate)) }, onClick = {
                                    sheetMenu = false
                                    vm.duplicateSheet()
                                })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.sheet_hide)) },
                                    enabled = canHideSheet(state.sheet, state.hiddenSheets),
                                    onClick = {
                                        sheetMenu = false
                                        vm.hideSheet()
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.sheet_unhide)) },
                                    enabled = state.hiddenSheets.any { it },
                                    onClick = {
                                        sheetMenu = false
                                        unhiding = true
                                    },
                                )
                                DropdownMenuItem(text = { Text(stringResource(R.string.sheet_tab_color)) }, onClick = {
                                    sheetMenu = false
                                    tabColoring = true
                                })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.sheet_delete)) },
                                    enabled = state.sheetNames.size > 1,
                                    onClick = {
                                        sheetMenu = false
                                        confirmDelete = true
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (goTo) {
        GoToDialog(
            current = rangeName(state),
            sheet = state.sheet,
            sheetNames = state.sheetNames,
            onDismiss = { goTo = false },
            onNames = {
                goTo = false
                vm.openNames()
            },
            onGo = { sheet, target ->
                goTo = false
                chrome = chrome.tapped()
                followSelection = true
                vm.goToCell(sheet, target.row, target.col)
                if (target.isRange && sheet == state.sheet) vm.extendSelection(target.endRow, target.endCol)
            },
        )
    }

    if (vm.pickedChart != null && !vm.movingChart) ChartMenu(vm)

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

    // Back takes one step at a time: the find bar, a cell being typed in (what was typed is
    // entered), a picked chart or the format painter, full screen, and the workbook last.
    BackHandler {
        when {
            finding -> closeFind()
            cellEditing || (formulaFocused && formula.text != state.editText) -> enterTyped {}
            vm.pickedChart != null -> vm.pickChart(null)
            vm.painting -> vm.cancelPainting()
            chrome.back() != null -> setFullScreen(false)
            else -> vm.requestClose()
        }
    }
    SavedFileOffer(vm.savedFile, vm::dismissSaved)
    if (vm.askClose) {
        UnsavedChangesDialog(
            onSave = if (vm.canSaveInPlace) vm::saveInPlaceAndClose else null,
            blockedReason = vm.inPlaceBlock,
            onSaveAs = {
                vm.answerClose(true)
                saveAs(saveName(state.fileName))
            },
            onDiscard = { vm.answerClose(false) },
            onStay = { vm.answerClose(null) },
        )
    }

    renaming?.let { old ->
        NameDialog(
            title = stringResource(R.string.sheet_rename),
            name = old,
            onDismiss = { renaming = null },
            onName = vm::renameSheet,
            longest = SHEET_NAME_LENGTH,
            problem = { sheetNameProblem(it, state.sheetNames, state.sheet) },
        )
    }
    if (unhiding) {
        AlertDialog(
            onDismissRequest = { unhiding = false },
            title = { Text(stringResource(R.string.sheet_unhide_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.sheetNames.forEachIndexed { i, name ->
                        if (state.hiddenSheets.getOrElse(i) { false }) {
                            ListItem(
                                headlineContent = { Text(name) },
                                modifier = Modifier.clickable(role = Role.Button) {
                                    unhiding = false
                                    vm.unhideSheet(i)
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { unhiding = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (tabColoring) {
        AlertDialog(
            onDismissRequest = { tabColoring = false },
            title = { Text(stringResource(R.string.sheet_tab_color)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (line in TAB_COLORS.chunked(5)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            for (hex in line) {
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex)))
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                        .clickable(role = Role.Button) {
                                            tabColoring = false
                                            vm.setTabColor(hex)
                                        }
                                        .described(stringResource(R.string.a11y_color_n, TAB_COLORS.indexOf(hex) + 1)),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    tabColoring = false
                    vm.setTabColor("none")
                }) { Text(stringResource(R.string.sheet_tab_color_none)) }
            },
            dismissButton = { TextButton(onClick = { tabColoring = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    confirmLink?.let { address ->
        AlertDialog(
            onDismissRequest = { confirmLink = null },
            title = { Text(stringResource(R.string.link_open_confirm_title)) },
            text = { Text(stringResource(R.string.link_open_confirm_body, address)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmLink = null
                    // Only http, https and mailto get here; the phone's browser or mail app opens it.
                    if (linkOpensOutside(address)) {
                        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(address))
                        try {
                            context.startActivity(intent)
                        } catch (e: android.content.ActivityNotFoundException) {
                            vm.linkNotOpened(noApp = true)
                        }
                    }
                }) { Text(stringResource(R.string.link_open_go)) }
            },
            dismissButton = { TextButton(onClick = { confirmLink = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.sheet_delete)) },
            text = { Text(stringResource(R.string.sheet_delete_body, state.sheetNames.getOrElse(state.sheet) { "" })) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteSheet()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (showPdf) {
        PdfSetupSheet(
            vm = vm,
            setup = pdfSetup,
            sheetName = state.sheetNames.getOrElse(state.sheet) { "" },
            onChange = { pdfSetup = it },
            onDismiss = { showPdf = false },
            onSave = {
                showPdf = false
                savePdf.launch(CreateFile.Request(convertedName(state.fileName, "pdf"), "application/pdf"))
            },
        )
    }
}

/** Formatting and rows/columns for the selected cell, all through GridCraft commands. */
@Composable
private fun SheetToolBar(vm: SheetViewModel, look: CellLook?, tab: Int, onTab: (Int) -> Unit) {
    var formatSheet by remember { mutableStateOf(false) }
    if (formatSheet) CellFormatSheet(vm, look, onDismiss = { formatSheet = false })
    var fillMenu by remember { mutableStateOf(false) }
    var borderMenu by remember { mutableStateOf(false) }
    // The border line and colour last picked (GridCraft's home.borders `style` and `color`).
    var borderStyle by rememberSaveable { mutableStateOf("thin") }
    var borderColor by rememberSaveable { mutableStateOf("auto") }
    // The tools in groups, as Office's phone app shows them, now in one strip: the group's name
    // (a menu of the five) stays at the start, undo, redo and the group's tools scroll beside it.
    val groups = listOf(R.string.sheet_tab_format, R.string.sheet_tab_insert, R.string.sheet_tab_edit, R.string.sheet_tab_data, R.string.sheet_tab_lines)
    Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            var groupMenu by remember { mutableStateOf(false) }
            val group = stringResource(groups[tab.coerceIn(0, groups.lastIndex)])
            BadoToolButton(
                group,
                onClick = { groupMenu = true },
                icon = BadoIcons.ChevronDown,
                selected = true,
                modifier = Modifier.described(stringResource(R.string.sheet_tool_group, group)),
            )
            DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                for ((i, label) in groups.withIndex()) {
                    BadoMenuItem(stringResource(label), checked = tab == i, onClick = {
                        groupMenu = false
                        onTab(i)
                    })
                }
            }
        }
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BadoIconButton(BadoIcons.Undo, stringResource(R.string.undo), onClick = vm::undo)
            BadoIconButton(BadoIcons.Redo, stringResource(R.string.redo), onClick = vm::redo)
            Box(Modifier.padding(horizontal = 4.dp).size(width = 1.dp, height = 28.dp).background(MaterialTheme.colorScheme.outlineVariant))
            when (tab) {
                0 -> {
                    // Each tool is a sign over its name, as in Word's bar, so what it does is plain.
                    Tool(stringResource(R.string.glyph_bold), R.string.tool_bold, on = look?.bold == true, weight = FontWeight.Bold) { vm.format("home.bold", JSONObject().put("on", look?.bold != true)) }
                    Tool(stringResource(R.string.glyph_italic), R.string.tool_italic, on = look?.italic == true, style = FontStyle.Italic) { vm.format("home.italic", JSONObject().put("on", look?.italic != true)) }
                    Tool(stringResource(R.string.glyph_underline), R.string.tool_underline, on = look?.underline == true, decoration = TextDecoration.Underline) { vm.format("home.underline", JSONObject().put("on", look?.underline != true)) }
                    Tool("ab", R.string.tool_strike, on = look?.strike == true, glyphSize = 16, decoration = TextDecoration.LineThrough) { vm.format("home.strikethrough", JSONObject().put("on", look?.strike != true)) }
                    // The font and its size, as the file names them, each from a short list.
                    Box {
                        var faceMenu by remember { mutableStateOf(false) }
                        val face = look?.fontName?.takeIf { it.isNotBlank() } ?: "Calibri"
                        TextButton(
                            onClick = { faceMenu = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.described(stringResource(R.string.a11y_font_face_now, face)),
                        ) { Text(face, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp)) }
                        DropdownMenu(expanded = faceMenu, onDismissRequest = { faceMenu = false }) {
                            for (name in FONT_FACES) {
                                BadoMenuItem(name, checked = name.equals(face, ignoreCase = true), onClick = {
                                    faceMenu = false
                                    vm.format("home.fontName", JSONObject().put("name", name))
                                })
                            }
                        }
                    }
                    Box {
                        var sizeMenu by remember { mutableStateOf(false) }
                        val sizeText = fontSizeLabel(look?.fontSize ?: 11f, vm.turkish)
                        TextButton(
                            onClick = { sizeMenu = true },
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            modifier = Modifier.described(stringResource(R.string.a11y_font_size_now, sizeText)),
                        ) { Text(sizeText) }
                        DropdownMenu(expanded = sizeMenu, onDismissRequest = { sizeMenu = false }) {
                            for (pt in FONT_SIZES) {
                                BadoMenuItem(pt.toString(), checked = look?.fontSize == pt.toFloat(), onClick = {
                                    sizeMenu = false
                                    vm.format("home.fontSize", JSONObject().put("size", pt))
                                })
                            }
                        }
                    }
                    Box {
                        Tool("🎨", R.string.tool_fill, glyphSize = 18) { fillMenu = true }
                        DropdownMenu(expanded = fillMenu, onDismissRequest = { fillMenu = false }) {
                            for ((label, color) in FILLS) {
                                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                    fillMenu = false
                                    vm.format("home.fillColor", JSONObject().put("color", color))
                                })
                            }
                        }
                    }
                    Box {
                        Tool("⊡", R.string.tool_borders) { borderMenu = true }
                        DropdownMenu(expanded = borderMenu, onDismissRequest = { borderMenu = false }) {
                            for ((label, preset) in BORDERS) {
                                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                    borderMenu = false
                                    vm.format("home.borders", JSONObject().put("preset", preset).put("style", borderStyle).put("color", borderColor))
                                })
                            }
                            // The line and colour the borders above are drawn with; picking one keeps the menu open.
                            HorizontalDivider()
                            Text(
                                stringResource(R.string.border_line_style),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                            for ((label, style) in BORDER_STYLES) {
                                BadoMenuItem(stringResource(label), checked = borderStyle == style, onClick = { borderStyle = style })
                            }
                            HorizontalDivider()
                            Text(
                                stringResource(R.string.border_line_color),
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((i, hex) in BORDER_COLORS.withIndex()) {
                                    val picked = borderColor == hex
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape)
                                            .background(if (hex == "auto") Color.Black else Color(android.graphics.Color.parseColor(hex)))
                                            .border(if (picked) 3.dp else 1.dp, if (picked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                                            .selectable(selected = picked, role = Role.RadioButton) { borderColor = hex }
                                            .described(if (hex == "auto") stringResource(R.string.border_color_automatic) else stringResource(R.string.a11y_color_n, i)),
                                    )
                                }
                            }
                        }
                    }
                    // Merge: the selected cells become one, or a merged cell is split again.
                    val merged = vm.selectionIsMerged()
                    Tool(if (merged) "⊟" else "⊞", if (merged) R.string.tool_unmerge else R.string.tool_merge, on = merged) {
                        vm.format(if (merged) "home.unmergeCells" else "home.mergeCenter")
                    }
                    Tool("⇤", R.string.tool_left, on = look?.align?.toInt() == 1) { vm.format("home.alignLeft") }
                    Tool("≡", R.string.tool_center, on = look?.align?.toInt() == 2) { vm.format("home.alignCenter") }
                    Tool("⇥", R.string.tool_right, on = look?.align?.toInt() == 3) { vm.format("home.alignRight") }
                    Tool("←≡", R.string.tool_indent_less, glyphSize = 15) { vm.format("home.decreaseIndent") }
                    Tool("≡→", R.string.tool_indent_more, glyphSize = 15) { vm.format("home.increaseIndent") }
                    Tool("₺", R.string.tool_currency) { vm.format("home.accounting", JSONObject().put("symbol", "₺")) }
                    Tool("%", R.string.tool_percent) { vm.format("home.percent") }
                    Tool(",0→", R.string.tool_more_decimals, glyphSize = 15) { vm.format("home.increaseDecimal") }
                    Tool("←,0", R.string.tool_fewer_decimals, glyphSize = 15) { vm.format("home.decreaseDecimal") }
                    Box {
                        var cfMenu by remember { mutableStateOf(false) }
                        var overDialog by remember { mutableStateOf(false) }
                        Tool("◧", R.string.tool_conditional) { cfMenu = true }
                        DropdownMenu(expanded = cfMenu, onDismissRequest = { cfMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_color_scale)) }, onClick = {
                                cfMenu = false
                                vm.conditionalFormat(JSONObject().put("type", "colorScale").put("colors", org.json.JSONArray(listOf("#F8696B", "#FFEB84", "#63BE7B"))))
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_data_bars)) }, onClick = {
                                cfMenu = false
                                vm.conditionalFormat(JSONObject().put("type", "dataBar").put("color", "#638EC6"))
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_icons)) }, onClick = {
                                cfMenu = false
                                vm.conditionalFormat(JSONObject().put("type", "iconSet").put("set", "3Arrows"))
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_greater)) }, onClick = {
                                cfMenu = false
                                overDialog = true
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_duplicates)) }, onClick = {
                                cfMenu = false
                                vm.conditionalFormat(JSONObject().put("type", "duplicate").put("preset", "lightRedFillDarkRedText"))
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_rules_manage)) }, onClick = {
                                cfMenu = false
                                vm.openCfRules()
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.cf_clear)) }, onClick = {
                                cfMenu = false
                                vm.clearConditionalFormats()
                            })
                        }
                        if (overDialog) {
                            var value by remember { mutableStateOf("") }
                            val apply = {
                                overDialog = false
                                // Turkish decimal comma typed: the engine reads a point.
                                val v = if (vm.turkish) value.trim().replace(".", "").replace(',', '.') else value.trim()
                                vm.conditionalFormat(JSONObject().put("type", "cellIs").put("operator", "greaterThan").put("value", v).put("preset", "lightRedFillDarkRedText"))
                            }
                            AlertDialog(
                                onDismissRequest = { overDialog = false },
                                title = { Text(stringResource(R.string.cf_greater)) },
                                text = {
                                    OutlinedTextField(
                                        value = value, onValueChange = { value = it }, singleLine = true,
                                        label = { Text(stringResource(R.string.cf_value)) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                                        keyboardActions = KeyboardActions(onDone = { if (value.isNotBlank()) apply() }),
                                        modifier = Modifier.takesKeyboard(),
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = apply, enabled = value.isNotBlank()) { Text(stringResource(R.string.apply)) }
                                },
                                dismissButton = { TextButton(onClick = { overDialog = false }) { Text(stringResource(R.string.cancel)) } },
                            )
                        }
                    }
                    // Excel's Format Painter: pick up the selection's look, then tap where it goes.
                    Tool("🖌", R.string.tool_format_painter, on = vm.painting, glyphSize = 18) { if (vm.painting) vm.cancelPainting() else vm.pickFormat() }
                    Tool("Aa", R.string.tool_format_more, glyphSize = 16) { formatSheet = true }
                }
                1 -> {
                    // Insert: a table over the selection, a chart, a note, a drop-down list.
                    Box {
                        var tableMenu by remember { mutableStateOf(false) }
                        BadoToolButton(stringResource(R.string.insert_table_sheet), onClick = { tableMenu = true }, icon = BadoIcons.Table)
                        DropdownMenu(expanded = tableMenu, onDismissRequest = { tableMenu = false }) {
                            Text(stringResource(R.string.table_style_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
                            for ((style, color) in TABLE_STYLES) {
                                DropdownMenuItem(
                                    text = { Box(Modifier.size(64.dp, 18.dp).background(color, RoundedCornerShape(4.dp))) },
                                    onClick = {
                                        tableMenu = false
                                        vm.format("home.formatAsTable", JSONObject().put("style", style).put("header", true))
                                    },
                                )
                            }
                        }
                    }
                    Box {
                        var chartMenu by remember { mutableStateOf(false) }
                        BadoToolButton(stringResource(R.string.chart_insert), onClick = { chartMenu = true }, icon = BadoIcons.Chart)
                        DropdownMenu(expanded = chartMenu, onDismissRequest = { chartMenu = false }) {
                            for ((type, label) in listOf("column" to R.string.chart_column, "bar" to R.string.chart_bar, "line" to R.string.chart_line, "pie" to R.string.chart_pie, "area" to R.string.chart_area)) {
                                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                    chartMenu = false
                                    vm.insertChart(type)
                                })
                            }
                        }
                    }
                    Box {
                        var noteDialog by remember { mutableStateOf(false) }
                        BadoToolButton(stringResource(R.string.sheet_note), onClick = { noteDialog = true }, icon = BadoIcons.Note)
                        if (noteDialog) {
                            val existing = vm.sheetState?.let { st -> st.notes.firstOrNull { it.row.toInt() == st.selectedRow && it.col.toInt() == st.selectedCol }?.text }.orEmpty()
                            var text by remember { mutableStateOf(existing) }
                            AlertDialog(
                                onDismissRequest = { noteDialog = false },
                                title = { Text(stringResource(R.string.sheet_note)) },
                                text = { OutlinedTextField(value = text, onValueChange = { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth().takesKeyboard()) },
                                confirmButton = {
                                    TextButton(onClick = {
                                        noteDialog = false
                                        vm.setNote(text)
                                    }) { Text(stringResource(if (text.isBlank() && existing.isNotEmpty()) R.string.delete else R.string.apply)) }
                                },
                                dismissButton = { TextButton(onClick = { noteDialog = false }) { Text(stringResource(R.string.cancel)) } },
                            )
                        }
                    }
                    Box {
                        var linkDialog by remember { mutableStateOf(false) }
                        BadoToolButton(stringResource(R.string.link_insert), onClick = { linkDialog = true }, icon = BadoIcons.Attach)
                        if (linkDialog) {
                            val existing = vm.selectedLink()
                            var target by remember { mutableStateOf(existing?.target.orEmpty()) }
                            var shown by remember { mutableStateOf("") }
                            AlertDialog(
                                onDismissRequest = { linkDialog = false },
                                title = { Text(stringResource(R.string.link_insert)) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = target,
                                            onValueChange = { target = it },
                                            singleLine = true,
                                            label = { Text(stringResource(R.string.link_address)) },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                                            modifier = Modifier.fillMaxWidth().takesKeyboard(),
                                        )
                                        OutlinedTextField(
                                            value = shown,
                                            onValueChange = { shown = it },
                                            singleLine = true,
                                            label = { Text(stringResource(R.string.link_text)) },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        if (existing != null) {
                                            TextButton(onClick = {
                                                linkDialog = false
                                                vm.removeLink()
                                            }) { Text(stringResource(R.string.link_remove)) }
                                        }
                                    }
                                },
                                confirmButton = {
                                    TextButton(enabled = target.isNotBlank(), onClick = {
                                        linkDialog = false
                                        vm.saveLink(target, shown)
                                    }) { Text(stringResource(R.string.apply)) }
                                },
                                dismissButton = { TextButton(onClick = { linkDialog = false }) { Text(stringResource(R.string.cancel)) } },
                            )
                        }
                    }
                    Box {
                        var listDialog by remember { mutableStateOf(false) }
                        BadoToolButton(stringResource(R.string.dropdown_list), onClick = { listDialog = true }, icon = BadoIcons.List)
                        if (listDialog) {
                            var items by remember { mutableStateOf(vm.sheetState?.choices?.joinToString(", ").orEmpty()) }
                            AlertDialog(
                                onDismissRequest = { listDialog = false },
                                title = { Text(stringResource(R.string.dropdown_list)) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(stringResource(R.string.dropdown_hint), style = MaterialTheme.typography.bodySmall)
                                        OutlinedTextField(value = items, onValueChange = { items = it }, modifier = Modifier.fillMaxWidth().takesKeyboard())
                                        TextButton(onClick = {
                                            listDialog = false
                                            vm.format("data.validation", JSONObject().put("clear", true))
                                        }) { Text(stringResource(R.string.dropdown_remove)) }
                                    }
                                },
                                confirmButton = {
                                    TextButton(enabled = items.isNotBlank(), onClick = {
                                        listDialog = false
                                        // Excel's list: the choices in quotes, separated by commas.
                                        val list = items.split(',').map { it.trim().replace("\"", "") }.filter { it.isNotEmpty() }.joinToString(",")
                                        vm.format("data.validation", JSONObject().put("type", "list").put("formula1", "\"$list\"").put("dropdown", true))
                                    }) { Text(stringResource(R.string.apply)) }
                                },
                                dismissButton = { TextButton(onClick = { listDialog = false }) { Text(stringResource(R.string.cancel)) } },
                            )
                        }
                    }
                }
                2 -> {
                    val clipboardContext = androidx.compose.ui.platform.LocalContext.current
                    val clipboard = remember { clipboardContext.getSystemService(android.content.ClipboardManager::class.java) }
                    BadoToolButton(stringResource(R.string.copy), onClick = {
                        vm.copySelection(cut = false) { clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("cells", it)) }
                    }, icon = BadoIcons.Duplicate)
                    BadoToolButton(stringResource(R.string.cut), onClick = {
                        vm.copySelection(cut = true) { clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("cells", it)) }
                    }, icon = BadoIcons.Cut)
                    BadoToolButton(stringResource(R.string.paste), onClick = {
                        vm.paste(clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(clipboardContext)?.toString())
                    }, icon = BadoIcons.Paste)
                    var pasteSpecial by remember { mutableStateOf(false) }
                    TextButton(onClick = { if (vm.pasteSpecialReady()) pasteSpecial = true }) { Text(stringResource(R.string.paste_special)) }
                    if (pasteSpecial) PasteSpecialDialog(vm, onDismiss = { pasteSpecial = false })
                    TextButton(onClick = vm::clearSelection) { Text(stringResource(R.string.sheet_clear)) }
                    TextButton(onClick = vm::fillDown) { Text(stringResource(R.string.sheet_fill_down)) }
                    var series by remember { mutableStateOf(false) }
                    TextButton(onClick = { series = true }) { Text(stringResource(R.string.series_title)) }
                    if (series) SeriesDialog(vm, onDismiss = { series = false })
                }
                3 -> {
                    Box {
                        var sumMenu by remember { mutableStateOf(false) }
                        TextButton(onClick = { sumMenu = true }) { Text("Σ " + stringResource(R.string.autosum)) }
                        DropdownMenu(expanded = sumMenu, onDismissRequest = { sumMenu = false }) {
                            for ((fn, label) in listOf("SUM" to R.string.autosum_sum, "AVERAGE" to R.string.autosum_average, "COUNT" to R.string.autosum_count, "MAX" to R.string.autosum_max, "MIN" to R.string.autosum_min)) {
                                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
                                    sumMenu = false
                                    vm.autoSum(fn)
                                })
                            }
                        }
                    }
                    BadoToolButton("A→Z", onClick = { vm.sort(true) }, icon = BadoIcons.Sort)
                    BadoToolButton("Z→A", onClick = { vm.sort(false) }, icon = BadoIcons.Sort)
                    TextButton(onClick = vm::openSort) { Text(stringResource(R.string.sort_custom)) }
                    BadoToolButton(stringResource(R.string.filter), onClick = vm::openFilter, icon = BadoIcons.Filter, selected = vm.hasFilter)
                    TextButton(onClick = vm::openValidation) { Text(stringResource(R.string.validation_title)) }
                    TextButton(onClick = { vm.format("data.removeDuplicates") }) { Text(stringResource(R.string.remove_duplicates)) }
                }
                else -> {
                    TextButton(onClick = { vm.lines(rows = true, insert = true) }) { Text(stringResource(R.string.row_insert)) }
                    TextButton(onClick = { vm.lines(rows = true, insert = false) }) { Text(stringResource(R.string.row_delete)) }
                    TextButton(onClick = { vm.lines(rows = false, insert = true) }) { Text(stringResource(R.string.col_insert)) }
                    TextButton(onClick = { vm.lines(rows = false, insert = false) }) { Text(stringResource(R.string.col_delete)) }
                    TextButton(onClick = { vm.hideLines(rows = true) }) { Text(stringResource(R.string.row_hide)) }
                    TextButton(onClick = { vm.hideLines(rows = false) }) { Text(stringResource(R.string.col_hide)) }
                    TextButton(onClick = vm::unhideAll) { Text(stringResource(R.string.unhide_all)) }
                    TextButton(onClick = vm::autofitColumns) { Text(stringResource(R.string.col_autofit)) }
                }
            }
        }
    }
}

/** Fonts offered: Office's common ones (the first four are drawn by shipped look-alikes). */
private val FONT_FACES = listOf("Calibri", "Cambria", "Arial", "Times New Roman", "Verdana", "Georgia", "Courier New")

/** Font sizes offered, in points. */
private val FONT_SIZES = listOf(8, 9, 10, 11, 12, 14, 16, 18, 20, 24, 28, 36, 48, 72)

/** Border lines offered (GridCraft's home.borders `style`). */
private val BORDER_STYLES = listOf(
    R.string.border_style_thin to "thin",
    R.string.border_style_medium to "medium",
    R.string.border_style_thick to "thick",
    R.string.border_style_dashed to "dashed",
    R.string.border_style_dotted to "dotted",
    R.string.border_style_double to "double",
)

/** Border colours offered: automatic (black), then a few of Office's standard colours. */
private val BORDER_COLORS = listOf("auto", "#C00000", "#0070C0", "#00B050", "#7F7F7F")

/** Tab colours offered: Office's standard colours. */
private val TAB_COLORS = listOf("#C00000", "#FF0000", "#FFC000", "#FFFF00", "#92D050", "#00B050", "#00B0F0", "#0070C0", "#002060", "#7030A0")

/** Text directions offered: a label, GridCraft's home.orientation `angle`, and the rotation it gives. */
private val TEXT_DIRECTIONS: List<Triple<Int, Any, Int>> = listOf(
    Triple(R.string.text_dir_horizontal, 0, 0),
    Triple(R.string.text_dir_up_45, 45, 45),
    Triple(R.string.text_dir_down_45, -45, -45),
    Triple(R.string.text_dir_up, 90, 90),
    Triple(R.string.text_dir_down, -90, -90),
    Triple(R.string.text_dir_vertical, "vertical", 255),
)

/** Border presets offered (GridCraft's home.borders). */
private val BORDERS = listOf(
    R.string.border_all to "all",
    R.string.border_outside to "outside",
    R.string.border_thick_outside to "thickOutside",
    R.string.border_bottom to "bottom",
    R.string.border_none to "none",
)

/** Fill colours offered: none, and the light shades people mark rows with. */
private val FILLS = listOf(
    R.string.fill_none to "none",
    R.string.fill_yellow to "#FFF2CC",
    R.string.fill_green to "#E2EFDA",
    R.string.fill_blue to "#DDEBF7",
    R.string.fill_red to "#FCE4D6",
    R.string.fill_grey to "#EDEDED",
)

/**
 * The spreadsheet's top bar, 48 dp high: back, the file's name and [actions] (Save, find, ⋮). With
 * [formula] (a wide screen) the formula bar takes the room beside the name, in the same row.
 */
@Composable
private fun SheetTopBar(
    title: String,
    onBack: () -> Unit,
    formula: (@Composable (Modifier) -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BadoIconButton(BadoIcons.Back, stringResource(R.string.back), onClick = onBack)
            val name = Modifier.padding(horizontal = 6.dp).semantics { heading() }
            if (formula == null) {
                Text(title, name.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(title, name.widthIn(max = 200.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                formula(Modifier.weight(1f))
            }
            actions()
        }
    }
}

/**
 * The formula bar in one 48 dp row: the name box (the selected cell; a tap opens "Go to"), ƒx (every
 * function), the cell's value or formula on one line (on several when [lines]), and, when the cell
 * has them, its drop-down list (Excel's ▾) and its note.
 */
@Composable
private fun FormulaRow(
    state: SheetUiState,
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    focused: Boolean,
    onFocus: (Boolean) -> Unit,
    lines: Boolean,
    onLines: (Boolean) -> Unit,
    onGoTo: () -> Unit,
    onAllFormulas: () -> Unit,
    onCommit: (String) -> Unit,
    onChoice: (String) -> Unit,
    turkish: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .widthIn(min = 52.dp, max = 112.dp)
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onGoTo)
                .described(stringResource(R.string.sheet_go_to_title))
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(rangeName(state), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val allFormulas = stringResource(R.string.all_formulas)
        TextButton(onClick = onAllFormulas, contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.described(allFormulas)) {
            Text("ƒx", fontStyle = FontStyle.Italic, fontWeight = FontWeight.Bold)
        }
        CompactFormulaField(
            value = value,
            onValue = onValue,
            focused = focused,
            onFocus = onFocus,
            lines = lines,
            onCommit = onCommit,
            modifier = Modifier.weight(1f),
        )
        // The selected cell's drop-down list, as Excel's ▾ button opens it.
        if (state.choices.isNotEmpty()) {
            Box {
                var open by remember { mutableStateOf(false) }
                BadoIconButton(BadoIcons.ChevronDown, stringResource(R.string.a11y_cell_choices), onClick = { open = true })
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    for (choice in state.choices.take(100)) {
                        BadoMenuItem(choice, checked = choice == state.editText, onClick = {
                            open = false
                            onChoice(choice)
                        })
                    }
                }
            }
        }
        // What an error in the cell means, and the cell's input message (Data Validation).
        state.cellError?.let { CellErrorButton(it, turkish) }
        InputMessageButton(state.inputTitle, state.inputMessage)
        // The selected cell's note, as Excel shows it on hover: a tap shows it whole.
        state.notes.firstOrNull { it.row.toInt() == state.selectedRow && it.col.toInt() == state.selectedCol }?.let { note ->
            val text = (if (note.author.isNotBlank()) note.author + ": " else "") + note.text
            Box {
                var open by remember { mutableStateOf(false) }
                BadoIconButton(BadoIcons.Note, stringResource(R.string.a11y_cell_note, text), onClick = { open = true }, tonal = true)
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.widthIn(max = 320.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
        // While typing: one line, or several for a long formula.
        if (focused) {
            BadoIconButton(
                if (lines) BadoIcons.ChevronUp else BadoIcons.Wrap,
                stringResource(if (lines) R.string.a11y_formula_one_line else R.string.a11y_formula_lines),
                onClick = { onLines(!lines) },
                selected = lines,
            )
        }
    }
}

/**
 * The formula bar's field: 40 dp high (the text field it replaces was 56). Enter (and the
 * keyboard's Done) enters the value; with [lines] the text wraps over up to five lines and
 * Alt+Enter starts a new line in the cell, as in Excel.
 */
@Composable
private fun CompactFormulaField(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    focused: Boolean,
    onFocus: (Boolean) -> Unit,
    lines: Boolean,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val hint = stringResource(R.string.formula_hint)
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = !lines,
        maxLines = if (lines) 5 else 1,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onCommit(value.text) }),
        modifier = modifier
            .onPreviewKeyEvent { e ->
                // A keyboard's Enter enters the value, also while the field shows several lines.
                if ((e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isAltPressed && !e.isShiftPressed) {
                    if (e.type == KeyEventType.KeyDown) onCommit(value.text)
                    true
                } else {
                    false
                }
            }
            .onFocusChanged { onFocus(it.isFocused) }
            .described(stringResource(R.string.a11y_formula_bar)),
        decorationBox = { inner ->
            Box(
                Modifier
                    .heightIn(min = 40.dp)
                    .clip(shape)
                    .background(colors.surfaceContainerLow)
                    .border(if (focused) 2.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.text.isEmpty()) {
                    Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/**
 * Under the formula bar while it is typed in: what the function around the cursor takes, names that
 * fit what is typed (with what the first one does), else the keys a formula needs.
 */
@Composable
private fun FormulaAssist(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, docs: List<FunctionDoc>, turkish: Boolean) {
    val names = remember(docs) { docs.map { it.name } }
    val offered = suggestions(value, names)
    val shownDoc = (offered.firstOrNull() ?: functionAtCursor(value))?.let { n -> docFor(n, docs) { it.name } }
    Column(Modifier.fillMaxWidth()) {
        if (shownDoc != null) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                Text(shownDoc.signature, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (shownDoc.description.isNotEmpty()) {
                    Text(shownDoc.description, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else if (pointing(value)) {
            Text(
                stringResource(R.string.formula_point_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (offered.isNotEmpty()) {
                for (name in offered) {
                    AssistChip(onClick = { onValue(applySuggestion(value, name)) }, label = { Text(name) })
                }
            } else {
                val separator = if (turkish) ";" else ","
                for (key in listOf("=", "+", "-", "*", "/", "(", ")", separator, ":", "$", "%", "&", "\"\"")) {
                    AssistChip(onClick = { onValue(typeAt(value, key)) }, label = { Text(key, fontFamily = FontFamily.Monospace) })
                }
            }
        }
    }
}

/** A sheet's tab in the bottom row: a soft tile when it is the one shown. */
@Composable
private fun SheetTab(name: String, selected: Boolean, hidden: Boolean, tabColor: Int, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // A hidden sheet (Excel shows it only under "Unhide"): its tab is pale, in italics, with a crossed eye.
    val hiddenLabel = stringResource(R.string.sheet_hidden_tab, name)
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(Bado.shapes.control)
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .then(if (hidden) Modifier.described(hiddenLabel) else Modifier)
            // The tab's own colour (Excel's Tab Color), as a band along its foot.
            .then(
                if (tabColor != 0) {
                    Modifier.drawBehind {
                        val band = 3.dp.toPx()
                        drawRect(Color(tabColor), topLeft = Offset(0f, size.height - band), size = Size(size.width, band))
                    }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hidden) {
            BadoIcon(BadoIcons.EyeOff, null, size = 16.dp, tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
        }
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else null,
            fontStyle = if (hidden) FontStyle.Italic else null,
            color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant.copy(alpha = if (hidden) 0.7f else 1f),
            maxLines = 1,
        )
    }
}

/** A figure of the selection with its name ("Toplam: 1.250,5"). */
@Composable
private fun statLabel(kind: StatKind, figure: String): String = stringResource(
    when (kind) {
        StatKind.AVERAGE -> R.string.sheet_stat_average
        StatKind.COUNT -> R.string.sheet_stat_count
        StatKind.NUMERIC -> R.string.sheet_stat_numeric
        StatKind.MIN -> R.string.sheet_stat_min
        StatKind.MAX -> R.string.sheet_stat_max
        StatKind.SUM -> R.string.sheet_stat_sum
    },
    figure,
)

/**
 * What the selected cells add up to, as Excel's status bar shows it: the sum (on a wide screen
 * average, count and sum); a tap lists every figure, and a tap on one copies it.
 */
@Composable
private fun SelectionSummary(stats: SelectionStats, wide: Boolean, turkish: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    val short = stats.shortKinds(wide).map { statLabel(it, statNumber(stats.figure(it), turkish)) }
    val all = stats.allKinds().map { it to statNumber(stats.figure(it), turkish) }
    val allLabels = all.map { (kind, figure) -> statLabel(kind, figure) }
    val described = stringResource(R.string.a11y_selection_summary, allLabels.joinToString(", "))
    val copied = stringResource(R.string.copied)
    Box {
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .widthIn(max = if (wide) 360.dp else 168.dp)
                .clip(Bado.shapes.control)
                .clickable(role = Role.Button) { open = true }
                .described(described)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(short.joinToString("   "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                stringResource(R.string.sheet_stats_copy_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            all.forEachIndexed { i, (_, figure) ->
                BadoMenuItem(allLabels[i], onClick = {
                    open = false
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        ?.setPrimaryClip(android.content.ClipData.newPlainText("figure", figure))
                    // Android 13 and later say "Copied" themselves.
                    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
                        android.widget.Toast.makeText(context, copied, android.widget.Toast.LENGTH_SHORT).show()
                    }
                })
            }
        }
    }
}

/** Excel's "Go to" (the name box): a cell, a range or a place on another sheet. */
@Composable
private fun GoToDialog(current: String, sheet: Int, sheetNames: List<String>, onDismiss: () -> Unit, onNames: () -> Unit, onGo: (sheet: Int, target: CellTarget) -> Unit) {
    var text by remember { mutableStateOf(allSelected(current)) }
    val target = parseCellTarget(text.text)
    // A sheet named in the address must be one of the workbook's (Excel ignores case).
    val index = when {
        target == null -> -1
        target.sheetName == null -> sheet
        else -> sheetNames.indexOfFirst { it.equals(target.sheetName, ignoreCase = true) }
    }
    val valid = target != null && index >= 0
    val go: () -> Unit = {
        if (target != null && index >= 0) onGo(index, target)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sheet_go_to_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    isError = text.text.isNotBlank() && !valid,
                    supportingText = { Text(stringResource(if (text.text.isNotBlank() && !valid) R.string.sheet_go_to_invalid else R.string.sheet_go_to_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, keyboardType = KeyboardType.Ascii),
                    keyboardActions = KeyboardActions(onGo = { go() }),
                    modifier = Modifier.fillMaxWidth().takesKeyboard(),
                )
                // Defined names: name the selection, or go to one.
                TextButton(onClick = onNames) { Text(stringResource(R.string.names_open)) }
            }
        },
        confirmButton = { TextButton(onClick = go, enabled = valid) { Text(stringResource(R.string.sheet_go)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Every function, searchable and grouped by category; a tap puts it in the formula. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormulaHelpSheet(docs: List<FunctionDoc>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val folded = query.trim().searchFold()
    val shown = remember(docs, folded) {
        if (folded.isEmpty()) docs else docs.filter { it.name.searchFold().contains(folded) || it.description.searchFold().contains(folded) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.all_formulas), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.formula_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
            items(shown, key = { it.name }) { d ->
                ListItem(
                    overlineContent = if (d.category.isNotEmpty()) ({ Text(d.category) }) else null,
                    headlineContent = { Text(d.signature, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) },
                    supportingContent = if (d.description.isNotEmpty()) ({ Text(d.description) }) else null,
                    trailingContent = { TextButton(onClick = { onPick(d.name) }) { Text(stringResource(R.string.formula_insert)) } },
                    modifier = Modifier.clickable { onPick(d.name) },
                )
                HorizontalDivider()
            }
        }
    }
}

/** Saving always writes XLSX, so CSV/XLS imports get a .xlsx name. */
private fun saveName(fileName: String): String {
    val stem = fileName.substringBeforeLast('.', fileName)
    return if (SheetViewModel.writesInPlace(fileName)) fileName else "$stem.xlsx"
}

/** Page Setup for a spreadsheet PDF: which sheets or range, paper, orientation, margins, scaling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfSetupSheet(vm: SheetViewModel, setup: PdfSetup, sheetName: String, onChange: (PdfSetup) -> Unit, onDismiss: () -> Unit, onSave: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.pdf_setup), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            // What the PDF will look like, redrawn a moment after each change.
            var preview by remember { mutableStateOf<PdfPreview?>(null) }
            var drawing by remember { mutableStateOf(true) }
            val thumbPx = with(androidx.compose.ui.platform.LocalDensity.current) { 120.dp.roundToPx() }
            LaunchedEffect(setup) {
                drawing = true
                kotlinx.coroutines.delay(350)
                preview = vm.previewPdf(setup, thumbPx * 2)
                drawing = false
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).height(170.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                preview?.images?.forEach { img ->
                    Image(
                        img.asImageBitmap(),
                        contentDescription = null,
                        modifier = Modifier.width(120.dp).fillMaxHeight()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            .background(Color.White),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            val shownPreview = preview
            Text(
                when {
                    drawing && shownPreview == null -> stringResource(R.string.pdf_preview_drawing)
                    shownPreview == null -> ""
                    else -> pluralStringResource(R.plurals.pdf_preview_pages, shownPreview.pages, shownPreview.pages)
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
            )
            Choice(stringResource(R.string.pdf_what)) {
                Chip(stringResource(R.string.pdf_all_sheets), setup.allSheets) { onChange(setup.copy(allSheets = true)) }
                Chip(stringResource(R.string.pdf_this_sheet, sheetName), !setup.allSheets) { onChange(setup.copy(allSheets = false)) }
            }
            if (!setup.allSheets) {
                OutlinedTextField(
                    value = setup.range,
                    onValueChange = { onChange(setup.copy(range = it.uppercase(Locale.ROOT))) },
                    label = { Text(stringResource(R.string.pdf_print_area)) },
                    placeholder = { Text("A1:F40") },
                    supportingText = { Text(stringResource(R.string.pdf_print_area_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Choice(stringResource(R.string.pdf_orientation)) {
                Chip(stringResource(R.string.pdf_portrait), !setup.landscape) { onChange(setup.copy(landscape = false)) }
                Chip(stringResource(R.string.pdf_landscape), setup.landscape) { onChange(setup.copy(landscape = true)) }
            }
            Choice(stringResource(R.string.pdf_paper)) {
                for (p in listOf("A4", "A3", "A5", "Letter")) Chip(p, setup.paper == p) { onChange(setup.copy(paper = p)) }
            }
            Choice(stringResource(R.string.pdf_margins)) {
                Chip(stringResource(R.string.pdf_margins_normal), setup.margins == "normal") { onChange(setup.copy(margins = "normal")) }
                Chip(stringResource(R.string.pdf_margins_wide), setup.margins == "wide") { onChange(setup.copy(margins = "wide")) }
                Chip(stringResource(R.string.pdf_margins_narrow), setup.margins == "narrow") { onChange(setup.copy(margins = "narrow")) }
            }
            Choice(stringResource(R.string.pdf_scaling)) {
                Chip(stringResource(R.string.pdf_fit_none), setup.fit == "none") { onChange(setup.copy(fit = "none")) }
                Chip(stringResource(R.string.pdf_fit_columns), setup.fit == "columns") { onChange(setup.copy(fit = "columns")) }
                Chip(stringResource(R.string.pdf_fit_page), setup.fit == "page") { onChange(setup.copy(fit = "page")) }
            }
            SetupSwitch(stringResource(R.string.pdf_repeat_header), setup.repeatHeader) { onChange(setup.copy(repeatHeader = it)) }
            SetupSwitch(stringResource(R.string.pdf_page_numbers), setup.pageNumbers) { onChange(setup.copy(pageNumbers = it)) }
            SetupSwitch(stringResource(R.string.pdf_gridlines), setup.gridlines) { onChange(setup.copy(gridlines = it)) }
            SetupSwitch(stringResource(R.string.pdf_headings), setup.headings) { onChange(setup.copy(headings = it)) }
            SetupSwitch(stringResource(R.string.pdf_center_h), setup.centerH) { onChange(setup.copy(centerH = it)) }
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(stringResource(R.string.pdf_save))
            }
        }
    }
}

@Composable
private fun SetupSwitch(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        trailingContent = { Switch(on, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = on, role = Role.Switch, onValueChange = onChange),
    )
}

@Composable
private fun Choice(title: String, chips: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

/**
 * The field laid over a cell being typed in: opens the keyboard at once, Enter finishes and
 * Alt+Enter starts a new line. Long text wraps, so all of it and the cursor can be reached.
 */
@Composable
private fun CellEditor(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    onFocus: (Boolean) -> Unit,
    onTab: (back: Boolean) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value = value,
        onValueChange = onValue,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.Black),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier
            .onPreviewKeyEvent { e ->
                if ((e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isAltPressed && !e.isShiftPressed) {
                    if (e.type == KeyEventType.KeyDown) onDone()
                    true
                } else if (e.key == Key.Tab) {
                    // A field of several lines would take it as a character.
                    if (e.type == KeyEventType.KeyDown) onTab(e.isShiftPressed)
                    true
                } else {
                    false
                }
            }
            .shadow(6.dp, RoundedCornerShape(4.dp))
            .background(Color.White, RoundedCornerShape(4.dp))
            .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .focusRequester(focus)
            .onFocusChanged { onFocus(it.isFocused) },
    )
}

/** Number formats offered: label and Excel format code. */
private val NUMBER_FORMATS = listOf(
    R.string.nf_general to "General",
    R.string.nf_number to "#,##0.00",
    R.string.nf_currency to "#,##0.00 \"₺\"",
    R.string.nf_percent to "0%",
    R.string.nf_date to "dd.mm.yyyy",
    R.string.nf_time to "hh:mm",
    R.string.nf_text to "@",
)

/** Table styles offered, with a colour that shows each one. */
private val TABLE_STYLES = listOf(
    "TableStyleMedium2" to Color(0xFF4472C4),
    "TableStyleMedium4" to Color(0xFF70AD47),
    "TableStyleMedium3" to Color(0xFFED7D31),
    "TableStyleMedium7" to Color(0xFFFFC000),
    "TableStyleLight9" to Color(0xFF5B9BD5),
    "TableStyleMedium1" to Color(0xFF404040),
)

private val FONT_COLORS = listOf("#000000", "#C00000", "#FF0000", "#ED7D31", "#00B050", "#0070C0", "#7030A0", "#808080")

/** Everything about how the selected cells look and read, in one sheet. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CellFormatSheet(vm: SheetViewModel, look: CellLook?, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.cell_format_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.number_format), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, code) in NUMBER_FORMATS) {
                    AssistChip(onClick = { vm.format("home.numberFormat", JSONObject().put("code", code)) }, label = { Text(stringResource(label)) })
                }
            }
            Text(stringResource(R.string.font_size_label), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                BadoIconButton(BadoIcons.Minus, stringResource(R.string.a11y_text_smaller), onClick = { vm.format("home.decreaseFontSize") }, tonal = true)
                BadoIconButton(BadoIcons.Plus, stringResource(R.string.a11y_text_larger), onClick = { vm.format("home.increaseFontSize") }, tonal = true)
                for (size in listOf(10, 11, 12, 14, 16, 20)) {
                    TextButton(onClick = { vm.format("home.fontSize", JSONObject().put("size", size)) }, contentPadding = PaddingValues(6.dp)) { Text(size.toString()) }
                }
            }
            Text(stringResource(R.string.font_color), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (hex in FONT_COLORS) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(Color(android.graphics.Color.parseColor(hex)))
                            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable(role = Role.Button) { vm.format("home.fontColor", JSONObject().put("color", hex)) }
                            .described(stringResource(R.string.a11y_color_n, FONT_COLORS.indexOf(hex) + 1)),
                    )
                }
            }
            Text(stringResource(R.string.text_direction), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, angle, rotation) in TEXT_DIRECTIONS) {
                    FilterChip(
                        selected = (look?.rotation?.toInt() ?: 0) == rotation,
                        onClick = { vm.format("home.orientation", JSONObject().put("angle", angle)) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.wrap_text)) },
                trailingContent = { Switch(checked = look?.wrap == true, onCheckedChange = null) },
                modifier = Modifier.toggleable(value = look?.wrap == true, role = Role.Switch) { vm.format("home.wrapText", JSONObject().put("on", it)) },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { vm.format("home.mergeCenter") }) { Text(stringResource(R.string.merge_center)) }
                OutlinedButton(onClick = { vm.format("home.unmergeCells") }) { Text(stringResource(R.string.unmerge)) }
                OutlinedButton(onClick = { vm.format("home.autofitColumnWidth") }) { Text(stringResource(R.string.autofit)) }
            }
            Text(stringResource(R.string.format_as_table), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(R.string.table_style_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((style, color) in TABLE_STYLES) {
                    // A tiny table: a coloured header over banded rows.
                    Column(
                        Modifier.size(44.dp, 40.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button) {
                                vm.format("home.formatAsTable", JSONObject().put("style", style))
                                onDismiss()
                            }
                            .described(stringResource(R.string.a11y_table_style_n, TABLE_STYLES.indexOfFirst { it.first == style } + 1)),
                    ) {
                        Box(Modifier.fillMaxWidth().weight(1f).background(color))
                        Box(Modifier.fillMaxWidth().weight(1f).background(color.copy(alpha = 0.25f)))
                        Box(Modifier.fillMaxWidth().weight(1f).background(Color.White))
                        Box(Modifier.fillMaxWidth().weight(1f).background(color.copy(alpha = 0.25f)))
                    }
                }
            }
        }
    }
}

/** Excel's column filter: tick the values whose rows stay in view. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterSheet(vm: SheetViewModel, values: List<org.mobileofficefree.engine.SheetFilterValue>) {
    val ticked = remember(values) { mutableStateMapOf<String, Boolean>().apply { values.forEach { put(it.value, it.selected) } } }
    var query by remember { mutableStateOf("") }
    var condition by remember(values) { mutableStateOf(false) }
    val shown = values.filter { filterLabelMatches(it.label, query) }
    ModalBottomSheet(onDismissRequest = vm::closeFilter) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.filter_title, columnName(vm.filterColumn)), style = MaterialTheme.typography.titleLarge)
            FilterModeChips(condition) { condition = it }
            if (condition) {
                FilterConditionPane(vm)
            } else {
                if (values.isEmpty()) {
                    Text(stringResource(R.string.filter_nothing), modifier = Modifier.padding(vertical = 16.dp))
                } else {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text(stringResource(R.string.search)) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                    Row {
                        TextButton(onClick = { shown.forEach { ticked[it.value] = true } }) { Text(stringResource(R.string.filter_all)) }
                        TextButton(onClick = { shown.forEach { ticked[it.value] = false } }) { Text(stringResource(R.string.filter_none)) }
                    }
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(shown, key = { it.value }) { v ->
                            TickRow(v.label.ifEmpty { stringResource(R.string.filter_blanks) }, ticked[v.value] == true, onTick = { ticked[v.value] = it }, trailing = "${v.count}")
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (vm.hasFilter) OutlinedButton(onClick = vm::removeFilter) { Text(stringResource(R.string.filter_remove)) }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = { vm.applyFilter(values.filter { ticked[it.value] == true }.map { it.value }) },
                        enabled = values.isNotEmpty() && ticked.values.any { it },
                    ) { Text(stringResource(R.string.apply)) }
                }
            }
        }
    }
}

/** Find and replace in the sheet or the workbook; without "match case" ignoring case the Turkish way. */
@Composable
private fun FindBar(vm: SheetViewModel, initial: String, onClose: () -> Unit) {
    var query by remember(initial) { mutableStateOf(initial) }
    var with by remember { mutableStateOf("") }
    var replacing by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // Opened with words in it (from a search inside files), the cell found matters, not the keyboard.
        if (initial.isEmpty()) runCatching { focus.requestFocus() }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    keyboard?.hide()
                    vm.find(query)
                }),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            Text(
                when {
                    vm.findHits.isNotEmpty() -> stringResource(R.string.page_counter, vm.findIndex + 1, vm.findHits.size)
                    vm.foundNothing -> stringResource(R.string.no_matches)
                    else -> ""
                },
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
            BadoIconButton(BadoIcons.ChevronUp, stringResource(R.string.a11y_previous_match), onClick = { if (vm.findHits.isEmpty()) vm.find(query) else vm.nextHit(-1) }, enabled = query.isNotBlank())
            BadoIconButton(BadoIcons.ChevronDown, stringResource(R.string.a11y_next_match), onClick = { if (vm.findHits.isEmpty()) vm.find(query) else vm.nextHit(1) }, enabled = query.isNotBlank())
            BadoIconButton(BadoIcons.Close, stringResource(R.string.close), onClick = onClose)
        }
        FindOptionsRow(vm, onChanged = vm::endFind)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (replacing) {
                OutlinedTextField(
                    value = with,
                    onValueChange = { with = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.replace_with)) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.replaceAll(query, with) }, enabled = query.isNotBlank()) { Text(stringResource(R.string.replace_all)) }
            } else {
                TextButton(onClick = { replacing = true }) { Text(stringResource(R.string.replace)) }
            }
        }
    }
    LaunchedEffect(query) {
        // A new word is looked for afresh.
        vm.endFind()
    }
}

/** What a tapped chart offers: move it, change its type or title, delete it. */
@Composable
private fun ChartMenu(vm: SheetViewModel) {
    var title by remember { mutableStateOf("") }
    val moveHint = stringResource(R.string.chart_move_hint)
    AlertDialog(
        onDismissRequest = { vm.pickChart(null) },
        title = { Text(stringResource(R.string.chart_menu_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    vm.movingChart = true
                    vm.hint(moveHint)
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.chart_move)) }
                Text(stringResource(R.string.chart_type), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((type, label) in listOf("column" to R.string.chart_column, "bar" to R.string.chart_bar, "line" to R.string.chart_line, "pie" to R.string.chart_pie, "area" to R.string.chart_area)) {
                        AssistChip(onClick = { vm.changeChart(JSONObject().put("type", type)) }, label = { Text(stringResource(label)) })
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.chart_title)) },
                    trailingIcon = {
                        TextButton(onClick = { vm.changeChart(JSONObject().put("title", title.trim())) }, enabled = title.isNotBlank()) { Text(stringResource(R.string.apply)) }
                    },
                )
                TextButton(onClick = { vm.changeChart(JSONObject(), delete = true) }) {
                    Text(stringResource(R.string.chart_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.pickChart(null) }) { Text(stringResource(R.string.close)) } },
    )
}
