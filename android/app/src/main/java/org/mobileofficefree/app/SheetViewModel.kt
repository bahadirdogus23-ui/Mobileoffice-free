package org.mobileofficefree.app

import org.mobileofficefree.engine.MoException
import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import org.json.JSONObject
import java.util.Locale
import org.mobileofficefree.engine.CellLook
import org.mobileofficefree.engine.FunctionDoc
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.SheetDocument
import org.mobileofficefree.engine.SheetLoss
import org.mobileofficefree.engine.nativeVersion

/** Everything the spreadsheet screen shows, apart from the cell texts (see [SheetViewModel.cellText]). */
/** The "PDF" sheet's choices; margins are GridCraft's presets (normal, wide, narrow). */
data class PdfSetup(
    val allSheets: Boolean = true,
    val range: String = "",
    val landscape: Boolean = false,
    val paper: String = "A4",
    val margins: String = "normal",
    /** "none" (as the sheet says), "columns" (all columns one page wide) or "page" (each sheet on one page). */
    val fit: String = "columns",
    val gridlines: Boolean = false,
    /** Row 1 printed again at the top of every page. */
    val repeatHeader: Boolean = false,
    /** Row numbers and column letters printed. */
    val headings: Boolean = false,
    val centerH: Boolean = false,
    val pageNumbers: Boolean = true,
)

/** The first pages of a spreadsheet PDF, drawn small, and how many pages it has. */
class PdfPreview(val pages: Int, val images: List<android.graphics.Bitmap>)

data class SheetUiState(
    val fileName: String,
    val sheetNames: List<String>,
    val sheet: Int,
    /** Used area of the current sheet, counted from A1. */
    val usedRows: Int,
    val usedCols: Int,
    val selectedRow: Int = 0,
    val selectedCol: Int = 0,
    /** The far corner of the selected range (the selected cell itself when one cell is chosen). */
    val endRow: Int = selectedRow,
    val endCol: Int = selectedCol,
    /** A whole row or column was chosen by its header: merged cells do not widen it, as in Excel. */
    val wholeLine: Boolean = false,
    /** What the formula bar shows for the selected cell. */
    val editText: String = "",
    /** Column widths and row heights (points) as the file has them. */
    val columns: GridAxis = GridAxis(48f),
    val rows: GridAxis = GridAxis(15f),
    /** Rows at the top and columns at the left that stay in view (Excel's frozen panes). */
    val frozenRows: Int = 0,
    val frozenCols: Int = 0,
    /** The sheet's zoom kept in the file (percent): the grid opens at it. */
    val zoom: Int = 100,
    /** Merged ranges: [first row, first column, last row, last column]. */
    val merges: List<IntArray> = emptyList(),
    /** The selected cell's drop-down choices (Data Validation › List), if it has them. */
    val choices: List<String> = emptyList(),
    /** Where this sheet's pictures sit. */
    val pictures: List<org.mobileofficefree.engine.SheetChartBox> = emptyList(),
    /** Where this sheet's charts sit. */
    val charts: List<org.mobileofficefree.engine.SheetChartBox> = emptyList(),
    /** Notes and comments on this sheet's cells. */
    val notes: List<org.mobileofficefree.engine.SheetNote> = emptyList(),
    /** Which sheets are hidden, in tab order (their tabs are marked). */
    val hiddenSheets: List<Boolean> = emptyList(),
    /** Each sheet's tab colour as 0xAARRGGBB, in tab order; 0 for none. */
    val tabColors: List<Int> = emptyList(),
    /** The hyperlinks of this sheet's cells. */
    val links: List<org.mobileofficefree.engine.SheetLink> = emptyList(),
    /** The selected cell's validation input message (Data Validation › Input Message), if any. */
    val inputTitle: String = "",
    val inputMessage: String = "",
    /** The error the selected cell shows, as the engine names it ("#DIV/0!"); null for none. */
    val cellError: String? = null,
)

/** The sort dialog's subject: the cells ([block]) and the texts of their first two rows. */
internal class SortTarget(val block: SheetBlock, val firstRow: List<String>, val secondRow: List<String>)

/** The validation dialog's subject: the selected cells and the rule of the first one (null: none). */
internal class ValidationTarget(val range: String, val rule: org.mobileofficefree.engine.SheetValidationRule?)

/**
 * What one edit changed ([changes]) and what was read again for it on the engine thread: the
 * whole state when sheets changed ([full]), otherwise only the parts that changed (null: keep).
 */
private class EditRefresh(
    /** The engine generation of the edit (see SheetViewModel.engineGen). */
    val gen: Long,
    val changes: org.mobileofficefree.engine.SheetChanges,
    val full: SheetUiState?,
    val used: org.mobileofficefree.engine.SheetSize? = null,
    val columns: GridAxis? = null,
    val rows: GridAxis? = null,
    val frozenRows: Int? = null,
    val frozenCols: Int? = null,
    val zoom: Int? = null,
    val merges: List<IntArray>? = null,
    val notes: List<org.mobileofficefree.engine.SheetNote>? = null,
    val charts: List<org.mobileofficefree.engine.SheetChartBox>? = null,
    val pictures: List<org.mobileofficefree.engine.SheetChartBox>? = null,
    val links: List<org.mobileofficefree.engine.SheetLink>? = null,
    val details: CellDetails? = null,
) {
    /** [state] with the parts read again; the selected cell's details only when [sameCell]. */
    fun applyTo(state: SheetUiState, sameCell: Boolean): SheetUiState {
        val d = details?.takeIf { sameCell }
        return state.copy(
            usedRows = used?.rows?.toInt() ?: state.usedRows,
            usedCols = used?.cols?.toInt() ?: state.usedCols,
            columns = columns ?: state.columns,
            rows = rows ?: state.rows,
            frozenRows = frozenRows ?: state.frozenRows,
            frozenCols = frozenCols ?: state.frozenCols,
            zoom = zoom ?: state.zoom,
            merges = merges ?: state.merges,
            notes = notes ?: state.notes,
            charts = charts ?: state.charts,
            pictures = pictures ?: state.pictures,
            links = links ?: state.links,
            editText = d?.editText ?: state.editText,
            choices = d?.choices ?: state.choices,
            inputTitle = d?.inputTitle ?: state.inputTitle,
            inputMessage = d?.inputMessage ?: state.inputMessage,
            cellError = if (d != null) d.cellError else state.cellError,
        )
    }
}

/** Column and row axes from the engine's sizes: the defaults and the lines that differ. */
private fun axesOf(s: org.mobileofficefree.engine.SheetSizes): Pair<GridAxis, GridAxis> =
    GridAxis(s.colLines.map { it.toInt() }.toIntArray(), s.colSizes.toFloatArray(), s.defaultCol) to
        GridAxis(s.rowLines.map { it.toInt() }.toIntArray(), s.rowSizes.toFloatArray(), s.defaultRow)

/** What the formula bar shows about one cell, read together on the engine thread. */
private class CellDetails(
    val editText: String,
    val choices: List<String>,
    val inputTitle: String,
    val inputMessage: String,
    val cellError: String?,
)

sealed interface Screen {
    data object Home : Screen
    data object Loading : Screen
    data class Sheet(val state: SheetUiState) : Screen
}

class SheetViewModel(app: Application) : AndroidViewModel(app) {

    /** Engines are not thread-safe per document: every engine call runs on this one thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val engine: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private var doc: SheetDocument? = null
    /** Incremented when an edit is requested, including edits still waiting for the engine. */
    private var editRevision = 0L
    @Volatile private var sheetSelectionRequest = 0L

    var screen by mutableStateOf<Screen>(Screen.Home)
        private set

    /** A one-shot message for the snackbar (null when there is none). */
    var message by mutableStateOf<String?>(null)
        private set

    /** Import warnings to show once after opening. */
    var importNotes by mutableStateOf<List<String>>(emptyList())
        private set

    /** Cell texts, fetched from the engine in blocks of [BLOCK_ROWS]×[BLOCK_COLS] as the grid scrolls. */
    private val blocks = mutableStateMapOf<Long, List<String>>()
    /** How the cells of each block look (bold, colours, alignment), fetched with the texts. */
    private val looks = mutableStateMapOf<Long, List<CellLook>>()
    private val pending = HashSet<Long>()
    /** Where each loaded or requested block is, so that an edit can find the ones it changed. */
    private val blockAt = HashMap<Long, Triple<Int, Int, Int>>()
    /**
     * Counts the edits on the engine thread: a block read before the edit that changed it (its
     * [dirtyAt] generation), or before [floorGen], is out of date when it arrives and is read again.
     */
    @Volatile private var engineGen = 0L
    private val dirtyAt = HashMap<Long, Long>()
    private var floorGen = 0L
    /** The scrolled cells the grid drew last ([first row, first column, last row, last column]). */
    private val viewport = intArrayOf(0, 0, BLOCK_ROWS - 1, BLOCK_COLS - 1)

    /** Formulas are typed the Turkish way; function names offered while typing one. */
    var turkish by mutableStateOf(false)
        private set
    /** Every spreadsheet function, for hints and the formula help page. */
    var functionDocs by mutableStateOf<List<FunctionDoc>>(emptyList())
        private set

    /** The opened file, saved over by "Save" when it is an .xlsx or .xlsm. */
    @Volatile private var source: Uri? = null

    /**
     * A new workbook's recovery key ([RecoveryStore.newKey]) while it has no file: its copies are
     * kept under it, and the home screen offers them back after a crash. Null once it has a file.
     */
    @Volatile private var newKey: Uri? = null

    /** Where this workbook's recovery copies are kept: the opened file, or a new workbook's key. */
    private fun recoveryKey(): Uri? = source ?: newKey

    /** The opened file (null for a new workbook): "Save as" opens in its folder where it can. */
    val openedUri: Uri? get() = source
    /**
     * The opened file holds something the workbook does not (a sheet or its shared strings cut
     * part-way, a sheet or part not read, anything in `losses()`): saving over [source] would
     * delete it, so only "Save as" to another file is offered.
     */
    @Volatile private var truncated = false
    /** Rows or texts were cut on opening (a narrower case of [truncated], for the messages). */
    @Volatile private var rowsCut = false
    var canSaveInPlace by mutableStateOf(false)
        private set
    /** Opening left something out ([truncated]): said again when "Save" makes a new copy. */
    val isIncomplete: Boolean get() = truncated
    /**
     * Why "Save" cannot write over the opened file, in one line for the person (null when it can,
     * or when there is no file yet: a new workbook). "Save" then goes to "Save as".
     */
    var inPlaceBlock by mutableStateOf<String?>(null)
        private set
    /**
     * The opened file's extension ("xls", "csv", "ods"…) when the workbook cannot be written back
     * in that format: "Save" first explains that a new .xlsx copy is made and the original stays
     * as it is (null for an .xlsx/.xlsm and for a new workbook).
     */
    var convertsOnSave by mutableStateOf<String?>(null)
        private set
    var hasUnsaved by mutableStateOf(false)
        private set

    /**
     * The engines' version, read the first time a screen shows it ([loadEngineVersion]). Reading it
     * loads the native library (tens of MB), so it is done on the engine thread, never while the
     * home screen draws its first frames.
     */
    var engineVersion by mutableStateOf("…")
        private set
    private var engineVersionAsked = false

    /** Reads [engineVersion] once, off the main thread. Call from the main thread. */
    fun loadEngineVersion() {
        if (engineVersionAsked) return
        engineVersionAsked = true
        viewModelScope.launch {
            engineVersion = withContext(engine) { runCatching { nativeVersion() }.getOrDefault("?") }
        }
    }

    fun consumeMessage() {
        message = null
    }

    fun dismissImportNotes() {
        importNotes = emptyList()
    }

    /**
     * What opening said (a sheet cut, parts not read, what saving would lose), kept while the
     * workbook is open: after its dialog is closed it can be read again from the ⋮ menu.
     */
    var fileNotes by mutableStateOf<List<String>>(emptyList())
        private set

    /** Shows [fileNotes] again, with why "Save" cannot write over the file (if it cannot). */
    fun showFileNotes() {
        importNotes = (fileNotes + listOfNotNull(inPlaceBlock)).distinct()
    }

    /**
     * Count, sum, average… of the selected cells for the bottom row, from the engine's
     * `selection.stats` (null for one cell, or until the engine has answered).
     */
    internal var selectionStats by mutableStateOf<SelectionStats?>(null)
        private set
    private var statsJob: kotlinx.coroutines.Job? = null

    /** The notes and figures of the workbook being left (another opens, or none). */
    private fun forgetWorkbookNotes() {
        forgetDataTools()
        savedFile = null
        fileNotes = emptyList()
        statsJob?.cancel()
        selectionStats = null
    }

    /** Reads [selectionStats] for the selection as it is now, a moment after it stops changing. */
    private fun refreshSelectionStats() {
        statsJob?.cancel()
        val current = (screen as? Screen.Sheet)?.state
        val owner = doc
        if (current == null || owner == null) {
            selectionStats = null
            return
        }
        val b = selectionBounds(current)
        if (b[0] == b[2] && b[1] == b[3]) {
            selectionStats = null
            return
        }
        val range = formatRange(current)
        val sheet = current.sheet
        statsJob = viewModelScope.launch {
            // Dragging a selection changes it many times a second: only where it stops is read.
            kotlinx.coroutines.delay(STATS_DELAY_MS)
            val stats = withContext(engine) {
                if (doc !== owner || owner.activeSheet().toInt() != sheet) return@withContext null
                runCatching {
                    // The engine's own selection (no undo step, nothing changed in the workbook).
                    owner.execute("selection.set", JSONObject().put("range", range).toString())
                    val o = JSONObject(owner.execute("selection.stats", "{}"))
                    SelectionStats(
                        count = o.optLong("count"),
                        numeric = o.optLong("numeric"),
                        sum = o.optDouble("sum", 0.0),
                        average = if (o.isNull("average")) null else o.optDouble("average"),
                        min = o.optDouble("min", 0.0),
                        max = o.optDouble("max", 0.0),
                    )
                }.getOrNull()
            }
            val now = (screen as? Screen.Sheet)?.state
            if (doc === owner && now != null && now.sheet == sheet && formatRange(now) == range) selectionStats = stats
        }
    }

    /** Edits since the workbook was opened or last saved; closing asks first while true. */
    private var unsaved = false
        set(value) {
            field = value
            hasUnsaved = value
        }
    private var closeAfterSave = false
    var askClose by mutableStateOf(false)
        private set

    // Auto-recovery: unsaved edits are copied every so often (see RecoveryStore).
    private val recovery = RecoveryStore(getApplication())

    /** A recovery copy left behind for the opened workbook: offered back once it opens. */
    var recoveryOffer by mutableStateOf<RecoveryStore.Copy?>(null)
        private set

    /** When the unsaved edits are copied. */
    private val pace = RecoveryPace()

    private suspend fun copyForRecovery() {
        // A new workbook has no file: its copies go under its own key (see [newKey]).
        val uri = recoveryKey() ?: return
        val d = doc ?: return
        if (!unsaved || pace.holds(editRevision)) return
        // Edits up to this revision are already queued on the engine thread, ahead of the copy.
        val revision = editRevision
        fun wanted() = unsaved && recoveryKey() == uri && doc === d
        val started = SystemClock.elapsedRealtime()
        val made = withContext(engine) {
            if (!wanted()) return@withContext null
            runCatching {
                Measurements.time("Excel: kurtarma kopyası") {
                    d.saveFile("recovery.xlsx").use { if (wanted()) recovery.write(uri, "recovery.xlsx", it) }
                    true
                }
            }.onFailure { android.util.Log.w(RECOVERY_LOG_TAG, "copy failed", it) }.getOrDefault(false)
        }
        // Saved, or its changes thrown away, while the copy was being written: none to offer.
        if (made == true && !unsaved) recovery.clear(uri)
        if (made != null && wanted()) pace.tried(revision, made, SystemClock.elapsedRealtime(), SystemClock.elapsedRealtime() - started)
    }

    private val copyNow: () -> kotlinx.coroutines.Job = { viewModelScope.launch { copyForRecovery() } }

    init {
        RecoveryHub.register(copyNow)
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(RECOVERY_FIRST_MS)
                if (!unsaved) pace.reset() else if (pace.due(editRevision, SystemClock.elapsedRealtime())) copyForRecovery()
            }
        }
    }

    /** Takes the recovery copy back: the workbook as it was when last copied. */
    fun restoreRecovery() {
        val copy = recoveryOffer ?: return
        val current = (screen as? Screen.Sheet)?.state ?: return
        val uri = source
        recoveryOffer = null
        viewModelScope.launch {
            val result = withContext(engine) { runCatching { openCopy(copy, filePassword) } }
            if (asksPassword(result.exceptionOrNull(), uri)) {
                // Its password was put on after the file was opened, and the app ended before the save.
                lockedCopy = copy
                return@launch
            }
            val state = result.getOrNull()
            uri?.let { recovery.note(it, if (state != null) "copy restored" else "copy could not be restored") }
            if (state != null) {
                screen = Screen.Sheet(state.copy(fileName = current.fileName))
                // Recovered edits are not in the file yet.
                unsaved = true
            } else {
                message = text(R.string.recovery_failed)
            }
        }
    }

    /** Throws the recovery copy away (the person chose the file as it is). */
    fun discardRecovery() {
        recoveryOffer = null
        source?.let {
            recovery.note(it, "copy discarded")
            recovery.clear(it)
        }
    }

    /**
     * Opens the recovery [copy] of a new workbook that was never saved (the home screen's card):
     * as a new workbook again, with no file and its edits unsaved, so "Save" asks where to save it.
     * Its copies stay under the same key until the first "Save as" or until it is thrown away.
     */
    fun openUnsaved(copy: RecoveryStore.Copy) = openUnsaved(copy, null)

    private fun openUnsaved(copy: RecoveryStore.Copy, pass: String?) {
        val key = copy.key ?: return
        val session = ++openSession
        pendingFind = null
        closeAfterSave = false
        pace.reset()
        unsaved = false
        recoveryOffer = null
        forgetWorkbookNotes()
        screen = Screen.Loading
        viewModelScope.launch {
            val result = withContext(engine) { runCatching { openCopy(copy, pass) } }
            if (session != openSession) return@launch
            if (asksPassword(result.exceptionOrNull(), Uri.fromFile(copy.file))) {
                lockedCopy = copy
                screen = Screen.Home
                return@launch
            }
            val state = result.getOrNull()
            recovery.note(key, if (state != null) "copy restored" else "copy could not be restored")
            if (state == null) {
                screen = Screen.Home
                message = text(R.string.recovery_failed)
                return@launch
            }
            source = null
            newKey = key
            truncated = false
            rowsCut = false
            canSaveInPlace = false
            inPlaceBlock = null
            convertsOnSave = null
            screen = Screen.Sheet(state.copy(fileName = text(R.string.new_workbook_name)))
            // Recovered edits are in no file yet.
            unsaved = true
        }
    }

    /** Back or the arrow: closes, asking first when there are unsaved edits. */
    fun requestClose() {
        if (unsaved) askClose = true else close()
    }

    /** The answer to "save the changes?": [saveFirst] true means a "Save as" is starting, false discards, null stays. */
    fun answerClose(saveFirst: Boolean?) {
        askClose = false
        when (saveFirst) {
            true -> closeAfterSave = true
            false -> {
                // Thrown away on purpose: no copy to offer next time (a new workbook's included).
                recoveryKey()?.let(recovery::clear)
                close()
            }
            null -> Unit
        }
    }

    /** "Save" in the unsaved-changes question: writes over the opened file, then closes. */
    fun saveInPlaceAndClose() {
        askClose = false
        if (!canSaveInPlace) return
        closeAfterSave = true
        saveInPlace()
    }

    /** "Save" when it cannot write over the opened file: says why (a snackbar) before "Save as" opens. */
    fun explainSaveAs() {
        inPlaceBlock?.let { message = it }
    }

    /** "Save as" was cancelled: stay open. */
    fun saveCancelled() {
        closeAfterSave = false
    }

    /**
     * Words to look for once the workbook is shown: it was opened from a search inside files
     * (docs/ICERIK-ARAMA.md). The screen takes them with [takePendingFind]; [open] forgets them.
     */
    var pendingFind by mutableStateOf<String?>(null)
        private set

    fun requestFind(text: String) {
        pendingFind = text.trim().ifEmpty { null }
    }

    fun takePendingFind(): String? {
        val text = pendingFind
        pendingFind = null
        return text
    }

    /** Counts the workbooks asked for: one given up while it opened ([cancelOpen]) never comes on screen. */
    @Volatile private var openSession = 0

    /** "Cancel" while a workbook opens: the screen is free at once, the engine lets go of it when it has read it. */
    fun cancelOpen() {
        if (screen != Screen.Loading) return
        openSession++
        screen = Screen.Home
        // On the engine's one thread this comes after the reading given up, and before anything opened next.
        viewModelScope.launch(engine) {
            doc?.close()
            doc = null
        }
    }

    // --- Workbooks with a password ------------------------------------------------------------

    /** A file waiting for its password, and whether the last one tried was wrong. */
    var locked by mutableStateOf<Uri?>(null)
        private set
    var wrongPassword by mutableStateOf(false)
        private set

    /** What [unlock] was given, for the next [open]. */
    @Volatile private var password: String? = null

    /**
     * The password the workbook asks for as it would be saved now, to open its recovery copies
     * (the engine saves them locked the same way). Memory only. Engine thread only.
     */
    private var filePassword: String? = null

    /** The file (as it would be saved) asks for a password. */
    var isProtected by mutableStateOf(false)
        private set

    /** Whether a password can be put on the file, or taken off it. */
    val canProtect: Boolean get() = source == null || convertsOnSave == null

    /** The recovery copy the password is asked for, when it is not for the file itself. */
    private var lockedCopy: RecoveryStore.Copy? = null

    /** A failure to open that a password answers; true when it is asked for. */
    private fun asksPassword(e: Throwable?, uri: Uri?): Boolean {
        if (uri == null || (e !is MoException.NeedsPassword && e !is MoException.WrongPassword)) return false
        wrongPassword = e is MoException.WrongPassword
        locked = uri
        return true
    }

    /** Opens the recovery [copy], locked with [pass] when the workbook had a password. Engine thread. */
    private fun openCopy(copy: RecoveryStore.Copy, pass: String?): SheetUiState {
        val opened = copy.file.wholeFile().use { SheetDocument.openFile(copy.name, it, pass) }
        val state = replaceDocument(opened)
        isProtected = opened.hasPassword()
        filePassword = pass.takeIf { isProtected }
        return state
    }

    /** Tries [locked] again with [pass]. */
    fun unlock(pass: String) {
        val uri = locked ?: return
        locked = null
        lockedCopy?.let { copy ->
            lockedCopy = null
            if (copy.key != null) {
                openUnsaved(copy, pass)
            } else {
                recoveryOffer = copy
                viewModelScope.launch(engine) { filePassword = pass }
                restoreRecovery()
            }
            return
        }
        password = pass
        // Words from a search inside files still wait for the unlocked workbook.
        val find = pendingFind
        open(uri)
        find?.let(::requestFind)
    }

    /** Not opened. A recovery copy stays where it is, to be offered the next time. */
    fun cancelUnlock() {
        locked = null
        lockedCopy = null
        password = null
    }

    /** Asks [pass] for opening the saved file; null: it opens without one. A change to save. */
    fun setPassword(pass: String?) {
        val d = doc ?: return
        viewModelScope.launch {
            withContext(engine) {
                d.setPassword(pass)
                filePassword = pass
            }
            if (doc !== d) return@launch
            isProtected = pass != null
            unsaved = true
            editRevision++
        }
    }

    fun open(uri: Uri) = open(uri, anyway = false)

    /** A workbook held back because opening it probably needs more memory than is free; the person decides. */
    var memoryWarning by mutableStateOf<MemoryWarning?>(null)
        private set

    /** "Open anyway": the unsaved edits of the other documents are copied for recovery first. */
    fun openAnyway() {
        val uri = memoryWarning?.uri ?: return
        memoryWarning = null
        screen = Screen.Loading
        val find = pendingFind
        val session = openSession
        viewModelScope.launch {
            RecoveryHub.copyAllAndWait(OpenMemory.RECOVERY_WAIT_MS)
            // Given up meanwhile ("Cancel").
            if (session != openSession) return@launch
            open(uri, anyway = true)
            find?.let(::requestFind)
        }
    }

    /** "Cancel": not opened. */
    fun cancelMemoryWarning() {
        memoryWarning = null
    }

    private fun open(uri: Uri, anyway: Boolean) {
        val session = ++openSession
        pendingFind = null
        memoryWarning = null
        closeAfterSave = false
        pace.reset()
        unsaved = false
        newKey = null
        forgetWorkbookNotes()
        val resolver = getApplication<Application>().contentResolver
        screen = Screen.Loading
        val started = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val info = FileInfo.of(resolver, uri)
                    // The engine picks its reader (and later its writer) from the extension.
                    val name = info.typedName
                    if (!anyway) OpenMemory.check(getApplication(), uri, DocumentKind.SHEET, info)
                    val pass = password.also { password = null }
                    val opened = resolver.wholeFile(uri, info.size).use { SheetDocument.openFile(name, it, pass) }
                    if (session != openSession) {
                        opened.close()
                        error("given up")
                    }
                    val state = replaceDocument(opened)
                    isProtected = opened.hasPassword()
                    filePassword = pass.takeIf { isProtected }
                    source = uri
                    truncated = doc?.openedIncomplete() == true
                    rowsCut = doc?.truncatedSheets().orEmpty().isNotEmpty() || doc?.sharedStringsKept() != null
                    // GridCraft writes .xlsx and .xlsm back whole (an .xlsm keeps its VBA project);
                    // anything it reads but cannot keep is in `losses()` and so in [truncated].
                    val xlsx = writesInPlace(name)
                    // A copy in the app's cache (an archive entry, an attachment) is thrown away
                    // later: saving "in place" there would lose the work.
                    val cacheCopy = ArchiveFiles.isCacheCopy(getApplication(), uri)
                    canSaveInPlace = xlsx && !truncated && !cacheCopy
                    convertsOnSave = if (xlsx) null else name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    inPlaceBlock = when {
                        truncated -> text(R.string.save_blocked_incomplete)
                        !xlsx -> text(R.string.save_blocked_format, name.substringAfterLast('.', "").uppercase(Locale.ROOT), "XLSX")
                        cacheCopy -> text(R.string.save_blocked_copy)
                        else -> null
                    }
                    Diagnostics.record("SHEET ${name.substringAfterLast('.')} açma (${sizeLabel(info.size)})", started)
                    RecentFiles(getApplication()).remember(uri, info.name, DocumentKind.SHEET, info.size)
                    state to name
                }
            }
            if (session != openSession) return@launch
            result.fold(
                onSuccess = { (state, name) ->
                    screen = Screen.Sheet(state.copy(fileName = name))
                    importNotes = withContext(engine) {
                        val d = doc
                        // A cut sheet comes first, in the person's language: it decides how to save.
                        val cuts = d?.truncatedSheets().orEmpty().map { text(R.string.sheet_truncated, it.sheet, it.lastRow.toInt()) }
                        val strings = d?.sharedStringsKept()?.let { listOf(text(R.string.strings_truncated, it.toLong())) }.orEmpty()
                        val unread = d?.unreadSheets().orEmpty().map { text(R.string.sheet_unread, it) }
                        val parts = d?.skippedParts().orEmpty().takeIf { it.isNotEmpty() }?.let { listOf(text(R.string.parts_skipped, it.joinToString(", "))) }.orEmpty()
                        val kept = d?.losses().orEmpty().map { text(sheetLossText(it)) }
                        val lost = if (kept.isEmpty() || !writesInPlace(name)) kept else kept + text(R.string.save_in_place_off)
                        cuts + strings + unread + parts + lost + d?.warnings().orEmpty()
                    }
                    fileNotes = importNotes
                    recoveryOffer = recovery.find(uri)
                },
                onFailure = {
                    screen = Screen.Home
                    when {
                        it is NeedsMemory -> memoryWarning = it.warning
                        !asksPassword(it, uri) -> message = text(R.string.open_failed, openProblem(getApplication(), it))
                    }
                },
            )
        }
    }

    fun newBlank() {
        val session = ++openSession
        closeAfterSave = false
        unsaved = false
        forgetWorkbookNotes()
        screen = Screen.Loading
        val started = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val name = text(R.string.new_workbook_name)
            source = null
            // No file to key its recovery copies by: a key of its own (copies are made only once edited).
            newKey = RecoveryStore.newKey()
            truncated = false
            rowsCut = false
            canSaveInPlace = false
            inPlaceBlock = null
            convertsOnSave = null
            val state = withContext(engine) {
                filePassword = null
                replaceDocument(SheetDocument.blankNamed(text(R.string.new_sheet_name, 1)))
            }
            isProtected = false
            if (session != openSession) return@launch
            screen = Screen.Sheet(state.copy(fileName = name))
        }
    }

    fun close() {
        pace.reset()
        unsaved = false
        isProtected = false
        // A copy still kept under it (if any) stays on the home screen's card.
        newKey = null
        closeAfterSave = false
        val old = doc
        doc = null
        copiedText = null
        copiedFrom = null
        blocks.clear()
        forgetCharts()
        forgetPictures()
        looks.clear()
        blockAt.clear()
        forgetWorkbookNotes()
        screen = Screen.Home
        viewModelScope.launch(engine) {
            old?.close()
            filePassword = null
        }
    }

    fun selectSheet(index: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val request = ++sheetSelectionRequest
        viewModelScope.launch {
            val state = withContext(engine) {
                if (doc !== owner || request != sheetSelectionRequest) return@withContext null
                val d = owner
                d.setActiveSheet(index.toUInt())
                stateFor(d, current.fileName, index, 0, 0)
            } ?: return@launch
            if (doc !== owner || request != sheetSelectionRequest || screen !is Screen.Sheet) return@launch
            blocks.clear()
            forgetCharts()
            forgetPictures()
            looks.clear()
            blockAt.clear()
            pending.clear()
            screen = Screen.Sheet(state)
            refreshSelectionStats()
        }
    }

    fun selectCell(row: Int, col: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        screen = Screen.Sheet(current.copy(selectedRow = row, selectedCol = col, endRow = row, endCol = col, choices = emptyList(), wholeLine = false, inputTitle = "", inputMessage = "", cellError = null))
        refreshSelectionStats()
        viewModelScope.launch {
            val details = withContext(engine) {
                if (doc !== owner) return@withContext null
                cellDetails(owner, current.sheet, row, col)
            } ?: return@launch
            val now = (screen as? Screen.Sheet)?.state ?: return@launch
            if (doc === owner && now.sheet == current.sheet && now.selectedRow == row && now.selectedCol == col) {
                screen = Screen.Sheet(
                    now.copy(
                        editText = details.editText,
                        choices = details.choices,
                        inputTitle = details.inputTitle,
                        inputMessage = details.inputMessage,
                        cellError = details.cellError,
                    ),
                )
            }
        }
    }

    /** Stretches the selection from the selected cell to (`row`, `col`). */
    fun extendSelection(row: Int, col: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (current.endRow == row && current.endCol == col) return
        screen = Screen.Sheet(current.copy(endRow = row, endCol = col))
        refreshSelectionStats()
    }

    /** Whether the selection is exactly one merged cell (so Merge would split it). */
    fun selectionIsMerged(): Boolean {
        val s = (screen as? Screen.Sheet)?.state ?: return false
        val b = selectionBounds(s)
        return s.merges.any { it[0] == b[0] && it[1] == b[1] && it[2] == b[2] && it[3] == b[3] }
    }

    /** Selects a whole row ([row]) or column ([col]) across the used area. */
    fun selectLine(row: Int?, col: Int?) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val lastRow = (current.usedRows - 1).coerceAtLeast(0)
        val lastCol = (current.usedCols - 1).coerceAtLeast(0)
        when {
            row != null -> {
                selectCell(row, 0)
                extendSelection(row, lastCol)
            }
            col != null -> {
                selectCell(0, col)
                extendSelection(lastRow, col)
            }
        }
        (screen as? Screen.Sheet)?.state?.let { screen = Screen.Sheet(it.copy(wholeLine = true)) }
        refreshSelectionStats()
    }

    /** Enters [input] (a value or =formula) in the selected cell through GridCraft's `cell.set`. */
    fun commitCell(input: String) = commitCell(input, then = {})

    /**
     * What was typed in a cell and could not be entered (a formula with a mistake, a value its
     * validation rule refuses): given back to the editor, so it can be put right instead of typed again.
     */
    class RefusedInput(val sheet: Int, val row: Int, val col: Int, val text: String)

    var refusedInput by mutableStateOf<RefusedInput?>(null)
        private set

    fun forgetRefusedInput() {
        refusedInput = null
    }

    /**
     * Enters [input] in the selected cell; [then] runs once it is in the workbook (saving, closing,
     * another sheet: whatever would leave the cell). When it cannot be entered, [then] does not
     * run, the reason is said and the text goes back to the editor ([refusedInput]).
     */
    fun commitCell(input: String, then: () -> Unit) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val row = current.selectedRow.toUInt()
        val col = current.selectedCol.toUInt()
        if (input.isEmpty()) {
            edit(then = then) { d -> d.setInput(row, col, input) }
            return
        }
        val giveBack = { refusedInput = RefusedInput(current.sheet, current.selectedRow, current.selectedCol, input) }
        viewModelScope.launch {
            // The cell's validation rule (Data Validation): Stop refuses the value, as in Excel;
            // a warning or a note enters it and says why it does not fit.
            val refusal = withContext(engine) {
                if (doc !== owner) null else runCatching { owner.validateInput(row, col, input) }.getOrNull()
            }
            if (doc !== owner) return@launch
            if (refusal != null) {
                val why = refusal.message.ifBlank { text(R.string.validation_default_error) }
                message = text(if (refusal.stop) R.string.validation_refused else R.string.validation_warned, why)
                if (refusal.stop) {
                    giveBack()
                    return@launch
                }
            }
            val refused: (Throwable) -> Unit = {
                // The engine says why in English only; in Turkish the plain fact, and the text to put right.
                val formula = input.startsWith("=")
                message = when {
                    formula && turkish -> text(R.string.formula_refused)
                    else -> text(R.string.cell_update_failed, it.message ?: "")
                }
                giveBack()
            }
            edit(then = then, refused = refused) { d -> d.setInput(row, col, input) }
        }
    }

    /**
     * Runs GridCraft command [id] on the selected cell (its `range`, unless [params] names the
     * rows or columns), then shows the result.
     */
    fun format(id: String, params: JSONObject = JSONObject()) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (!params.has("rows") && !params.has("cols")) params.put("range", formatRange(current))
        edit { d -> d.execute(id, params.toString()) }
    }

    /** The text last copied from the sheet: a paste of the same text uses the engine's own copy (formulas and formats kept). */
    private var copiedText: String? = null
    private var copiedFrom: SheetDocument? = null

    /** Copies ([cut] false) or cuts the selection; [onText] gets it as tab-separated text for the phone's clipboard. */
    fun copySelection(cut: Boolean, onText: (String) -> Unit) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val range = formatRange(current)
        val run: (SheetDocument) -> Unit = { d ->
            val copied = JSONObject(d.execute(if (cut) "edit.cut" else "edit.copy", JSONObject().put("range", range).toString())).optString("text")
            viewModelScope.launch {
                if (doc !== d) return@launch
                copiedText = copied
                copiedFrom = d
                // An empty copied cell must replace an older phone clipboard too.
                onText(copied)
            }
        }
        if (cut) {
            edit(op = run)
        } else {
            val d = doc ?: return
            viewModelScope.launch {
                val result = withContext(engine) { runCatching { if (doc === d) run(d) } }
                if (doc === d) result.onFailure { message = text(R.string.cell_update_failed, it.message ?: "") }
            }
        }
    }

    /**
     * Pastes at the selected cell: what was copied here (with its formulas and formats), or
     * [clipboard] (text from another app, tab-separated cells and lines) when that is newer.
     */
    fun paste(clipboard: String?) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val p = JSONObject().put("at", cellName(current.selectedRow, current.selectedCol))
        when (sheetPasteSource(clipboard, copiedText, copiedFrom === doc)) {
            SheetPasteSource.NONE -> return
            SheetPasteSource.TEXT -> p.put("text", clipboard)
            SheetPasteSource.INTERNAL -> Unit
        }
        edit { d -> d.execute("edit.paste", p.toString()) }
    }

    /** Excel's AutoSum in the selected cell: [function] (SUM, AVERAGE, COUNT, MAX, MIN) of the numbers above or beside it. */
    fun autoSum(function: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val at = cellName(current.selectedRow, current.selectedCol)
        edit { d -> d.execute("formulas.autoSum", JSONObject().put("function", function).put("range", at).toString()) }
    }

    /**
     * A chart of [type] (column, bar, line, pie, area) made from the selected cells (or, with
     * one cell selected, the table around it), placed to the right of them.
     */
    fun insertChart(type: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val b = selectionBounds(current)
        val single = b[0] == b[2] && b[1] == b[3]
        // Beside the data: right of the selection, or of the whole used area for one cell.
        val col = if (single) maxOf(current.usedCols, b[3] + 1) else b[3] + 1
        // One cell picked: the sheet's used area is the data (a one-cell range would chart that cell alone).
        val range = if (single && current.usedRows > 0 && current.usedCols > 0) "A1:" + cellName(current.usedRows - 1, current.usedCols - 1) else formatRange(current)
        val p = JSONObject().put("type", type).put("range", range).put("at", cellName(if (single) 0 else b[0], col))
        edit { d -> d.execute("insert.chart", p.toString()) }
    }

    /** The chart tapped on the sheet (its index), whose menu is open; null when none. */
    var pickedChart by mutableStateOf<Int?>(null)
    /** True while the next cell tapped is where the picked chart goes. */
    var movingChart by mutableStateOf(false)

    /** Shows [text] in the bar at the bottom (a hint for the next step). */
    fun hint(text: String) {
        message = text
    }

    fun pickChart(index: Int?) {
        pickedChart = index
        movingChart = false
    }

    /** Changes the picked chart with GridCraft's chart.set [params] (type, title…), or deletes it ([delete]). */
    fun changeChart(params: JSONObject, delete: Boolean = false) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val index = pickedChart ?: return
        if (delete) {
            params.put("delete", true)
            pickedChart = null
        }
        edit { d -> d.changeChart(current.sheet.toUInt(), index.toUInt(), params.toString()) }
    }

    /** Puts the picked chart's top-left corner at cell ([row], [col]). Returns true when a move was waiting. */
    fun placeChart(row: Int, col: Int): Boolean {
        if (!movingChart || pickedChart == null) return false
        movingChart = false
        // Moved charts go last in the sheet's list: the menu is closed rather than following it.
        changeChart(JSONObject().put("at", cellName(row, col)).put("dx", 0).put("dy", 0))
        pickedChart = null
        return true
    }

    /** Adds a conditional format [rule] (GridCraft's rule JSON) to the selection. */
    fun conditionalFormat(rule: JSONObject) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val range = formatRange(current)
        edit { d -> d.execute("home.conditionalFormat", JSONObject().put("range", range).put("rule", rule).toString()) }
    }

    /** Removes the conditional formats from the selection. */
    fun clearConditionalFormats() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("home.clearRules", JSONObject().put("range", formatRange(current)).toString()) }
    }

    /** Charts drawn so far, by (sheet, chart index); emptied when the data may have changed. */
    private val chartPictures = mutableStateMapOf<Pair<Int, Int>, android.graphics.Bitmap>()
    private val chartsAsked = mutableSetOf<Pair<Int, Int>>()

    /** Chart [index] of [sheet] as a picture, or null while it is being drawn (then asked for). */
    fun chartPicture(sheet: Int, index: Int): android.graphics.Bitmap? {
        val key = sheet to index
        chartPictures[key]?.let { return it }
        if (!chartsAsked.add(key)) return null
        val d = doc ?: return null
        viewModelScope.launch {
            val bmp = withContext(engine) { runCatching { Measurements.time("Excel: grafik çizimi") { drawChart(d.renderChart(sheet.toUInt(), index.toUInt(), CHART_SCALE)) } }.getOrNull() }
            if (bmp != null) chartPictures[key] = bmp
        }
        return null
    }

    /** Pictures decoded so far, by (sheet, picture index). */
    private val sheetPictures = mutableStateMapOf<Pair<Int, Int>, android.graphics.Bitmap>()
    private val picturesAsked = mutableSetOf<Pair<Int, Int>>()

    /** Picture [index] of [sheet] decoded (at most 2048 pixels on its long side), or null while it is. */
    fun sheetPicture(sheet: Int, index: Int): android.graphics.Bitmap? {
        val key = sheet to index
        sheetPictures[key]?.let { return it }
        if (!picturesAsked.add(key)) return null
        val d = doc ?: return null
        viewModelScope.launch {
            val bmp = withContext(engine) {
                runCatching {
                    val bytes = d.pictureBytes(sheet.toUInt(), index.toUInt())
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2048) sample *= 2
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                }.getOrNull()
            }
            if (bmp != null) sheetPictures[key] = bmp
        }
        return null
    }

    /** Pictures to be decoded again (another document, or sheets added or removed). */
    private fun forgetPictures() {
        sheetPictures.clear()
        picturesAsked.clear()
    }

    /** Charts to be drawn again (after an edit, the data under them may differ). */
    private fun forgetCharts() {
        chartPictures.clear()
        chartsAsked.clear()
    }

    /** The sheet as shown now, when one is. */
    val sheetState: SheetUiState? get() = (screen as? Screen.Sheet)?.state

    /** Gives the selected cell the note [text] (replacing one it has); an empty text removes it. */
    fun setNote(text: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val at = cellName(current.selectedRow, current.selectedCol)
        val had = current.notes.any { it.row.toInt() == current.selectedRow && it.col.toInt() == current.selectedCol }
        // Signed with the name from Settings › My details (none rather than a placeholder).
        val author = Profile.get(getApplication()).name
        edit { d ->
            if (had) d.execute("review.deleteComment", JSONObject().put("cell", at).toString())
            if (text.isNotBlank()) d.execute("review.newNote", JSONObject().put("cell", at).put("text", text.trim()).put("author", author).toString())
        }
    }

    /** Empties the selected cells (their formats stay). */
    fun clearSelection() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("edit.clearContents", JSONObject().put("range", formatRange(current)).toString()) }
    }

    /** Copies the selection's first row down through the rest of it, as Excel's Fill Down. */
    fun fillDown() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("edit.fillDown", JSONObject().put("range", formatRange(current)).toString()) }
    }

    /**
     * Column [col] (when ≥ 0) or row [row] made [size] wide or tall (dragged by its header's
     * edge), in the grid's unit: Excel's pixels, as GridCraft gives and takes sizes.
     */
    fun resizeLine(col: Int, row: Int, size: Float) {
        val px = size
        val p = if (col >= 0) {
            JSONObject().put("cols", "${columnName(col)}:${columnName(col)}").put("width", px.toDouble())
        } else {
            JSONObject().put("rows", "${row + 1}:${row + 1}").put("height", px.toDouble())
        }
        edit { d -> d.execute(if (col >= 0) "home.columnWidth" else "home.rowHeight", p.toString()) }
    }

    /** Hides the selected rows ([rows]) or columns. */
    fun hideLines(rows: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val p = JSONObject().put(if (rows) "rows" else "cols", selectedLineRange(current, rows))
        edit { d -> d.execute(if (rows) "home.hideRows" else "home.hideColumns", p.toString()) }
    }

    /** Shows every hidden row and column of the sheet again. */
    fun unhideAll() = edit { d ->
        d.execute("home.unhideRows", JSONObject().put("rows", "1:1048576").toString())
        d.execute("home.unhideColumns", JSONObject().put("cols", "A:XFD").toString())
    }

    /** The selected columns as wide as their contents. */
    fun autofitColumns() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("home.autofitColumnWidth", JSONObject().put("cols", selectedLineRange(current, false)).toString()) }
    }

    /** Inserts ([insert]) or deletes a whole row ([rows]) or column at the selection. */
    fun lines(rows: Boolean, insert: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val id = (if (insert) "home.insert" else "home.delete") + (if (rows) "Rows" else "Columns")
        val range = selectedLineRange(current, rows)
        edit { d -> d.execute(id, JSONObject().put(if (rows) "rows" else "cols", range).toString()) }
    }

    /** Shows the hidden rows ([rows]) or columns among the selected ones and right beside them. */
    fun unhideLines(rows: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val b = selectionBounds(current)
        val axis = if (rows) current.rows else current.columns
        val span = if (rows) {
            unhideSpan(b[0], b[2], LAST_ROW) { axis.size(it) <= 0f }
        } else {
            unhideSpan(b[1], b[3], LAST_COL) { axis.size(it) <= 0f }
        }
        val p = if (rows) {
            JSONObject().put("rows", "${span.first + 1}:${span.last + 1}")
        } else {
            JSONObject().put("cols", "${columnName(span.first)}:${columnName(span.last)}")
        }
        edit { d -> d.execute(if (rows) "home.unhideRows" else "home.unhideColumns", p.toString()) }
    }

    /** The selected rows as tall as their contents. */
    fun autofitRows() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("home.autofitRowHeight", JSONObject().put("rows", selectedLineRange(current, true)).toString()) }
    }

    /** The selected rows [value] points tall ([rows]), or the selected columns [value] characters wide. */
    fun setLineSize(rows: Boolean, value: Double) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val p = if (rows) {
            JSONObject().put("rows", selectedLineRange(current, true)).put("points", value)
        } else {
            JSONObject().put("cols", selectedLineRange(current, false)).put("chars", value)
        }
        edit { d -> d.execute(if (rows) "home.rowHeight" else "home.columnWidth", p.toString()) }
    }

    /** The corner above the row numbers: every used cell, as Excel's Select All covers the sheet. */
    fun selectAll() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        selectCell(0, 0)
        extendSelection((current.usedRows - 1).coerceAtLeast(0), (current.usedCols - 1).coerceAtLeast(0))
        (screen as? Screen.Sheet)?.state?.let { screen = Screen.Sheet(it.copy(wholeLine = true)) }
        refreshSelectionStats()
    }

    /** Whole rows ([row]) or columns ([col]) chosen by a header, stretched to that line. */
    fun extendLines(row: Int?, col: Int?) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        when {
            row != null -> extendSelection(row, current.endCol)
            col != null -> extendSelection(current.endRow, col)
        }
    }

    /** The range from ([anchorRow], [anchorCol]) to ([endRow], [endCol]): a selection handle dragged. */
    fun selectRange(anchorRow: Int, anchorCol: Int, endRow: Int, endCol: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (current.selectedRow != anchorRow || current.selectedCol != anchorCol) selectCell(anchorRow, anchorCol)
        extendSelection(endRow, endCol)
    }

    /**
     * The fill handle let go over [target] ([first row, first column, last row, last column]):
     * GridCraft's `edit.autoFill` continues the selection into it (series, dates, Turkish month
     * and day names), and the filled range stays selected.
     */
    fun autoFill(target: IntArray) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val source = a1Range(selectionBounds(current))
        val into = a1Range(target)
        selectCell(target[0], target[1])
        extendSelection(target[2], target[3])
        edit { d -> d.execute("edit.autoFill", JSONObject().put("source", source).put("target", into).toString()) }
    }

    @Volatile private var jumpRequest = 0L

    /**
     * Ctrl+arrow (with [extend], Ctrl+Shift+arrow): to the edge of the data that way, found by
     * GridCraft's `selection.move` as Excel finds it. Stretching searches the selected cell's
     * column (or row) from the selection's far edge, as Excel does.
     */
    fun jumpSelection(dr: Int, dc: Int, extend: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val request = ++jumpRequest
        val fromRow = if (extend && dr != 0) current.endRow else current.selectedRow
        val fromCol = if (extend && dc != 0) current.endCol else current.selectedCol
        viewModelScope.launch {
            val to = withContext(engine) {
                if (doc !== owner || owner.activeSheet().toInt() != current.sheet) return@withContext null
                runCatching {
                    // The engine's own selection (no undo step, nothing changed in the workbook).
                    owner.execute("selection.set", JSONObject().put("range", cellName(fromRow, fromCol)).toString())
                    val o = JSONObject(owner.execute("selection.move", JSONObject().put("dr", dr).put("dc", dc).put("jump", true).toString()))
                    parseCellTarget(o.optString("active"))
                }.getOrNull()
            } ?: return@launch
            val now = (screen as? Screen.Sheet)?.state ?: return@launch
            val unchanged = now.sheet == current.sheet && now.selectedRow == current.selectedRow && now.selectedCol == current.selectedCol &&
                now.endRow == current.endRow && now.endCol == current.endCol
            if (doc !== owner || request != jumpRequest || !unchanged) return@launch
            if (extend) {
                extendSelection(if (dr != 0) to.row else now.endRow, if (dc != 0) to.col else now.endCol)
            } else {
                selectCell(to.row, to.col)
            }
        }
    }

    /**
     * The person zoomed the shown sheet to [percent]: kept in the workbook through GridCraft's
     * `view.zoom`, saved with the file when it is next saved. A view change, not an edit: it does
     * not by itself ask to save.
     */
    fun setZoom(percent: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        if (current.zoom == percent) return
        screen = Screen.Sheet(current.copy(zoom = percent))
        viewModelScope.launch(engine) {
            if (doc === owner && owner.activeSheet().toInt() == current.sheet) {
                runCatching { owner.execute("view.zoom", JSONObject().put("percent", percent).toString()) }
            }
        }
    }

    /** Sorts the table around the selected cell (its current region) by the selected column. */
    fun sort(ascending: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val none = text(R.string.sort_nothing)
        edit { d ->
            if (!d.sortColumn(current.selectedRow.toUInt(), current.selectedCol.toUInt(), ascending)) viewModelScope.launch { message = none }
        }
    }

    /** Find: the cells found, which one is shown, and a counter the grid scrolls on. */
    var findHits by mutableStateOf<List<org.mobileofficefree.engine.SheetCellHit>>(emptyList())
        private set
    var findIndex by mutableStateOf(-1)
        private set
    var reveal by mutableStateOf(0)
        private set

    /** How Find and Replace look (case, whole cell, formulas, every sheet). */
    var findOptions by mutableStateOf(org.mobileofficefree.engine.SheetFindOptions(matchCase = false, wholeCell = false, formulas = false, workbook = true))

    /** The last search found no cell (said beside the field; nothing was shown before). */
    var foundNothing by mutableStateOf(false)
        private set

    fun find(query: String) {
        val d = doc ?: return
        val options = findOptions
        viewModelScope.launch {
            val hits = withContext(engine) { runCatching { d.findCellsWith(query, options) }.getOrDefault(emptyList()) }
            findHits = hits
            findIndex = -1
            foundNothing = hits.isEmpty()
            if (hits.isNotEmpty()) showHit(0)
        }
    }

    /** Shows the next ([step] 1) or previous (-1) cell found. */
    fun nextHit(step: Int) {
        if (findHits.isEmpty()) return
        showHit(((findIndex + step) % findHits.size + findHits.size) % findHits.size)
    }

    private fun showHit(i: Int) {
        val hit = findHits[i]
        findIndex = i
        goToCell(hit.sheet.toInt(), hit.row.toInt(), hit.col.toInt())
    }

    /** Selects cell (`row`, `col`) of [sheet] and scrolls it into view. */
    fun goToCell(sheet: Int, row: Int, col: Int) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (current.sheet == sheet) {
            selectCell(row, col)
            reveal++
            return
        }
        viewModelScope.launch {
            val state = withContext(engine) {
                val d = doc ?: return@withContext null
                d.setActiveSheet(sheet.toUInt())
                stateFor(d, current.fileName, sheet, row, col)
            } ?: return@launch
            blocks.clear()
            forgetCharts()
            forgetPictures()
            looks.clear()
            blockAt.clear()
            pending.clear()
            screen = Screen.Sheet(state)
            refreshSelectionStats()
            reveal++
        }
    }

    fun endFind() {
        findHits = emptyList()
        findIndex = -1
        foundNothing = false
    }

    /** Replaces [find] with [with] in every typed cell and tells how many changed. */
    fun replaceAll(find: String, with: String) {
        val options = findOptions
        edit { d ->
            val n = d.replaceAllWith(find, with, options).toInt()
            val text = getApplication<Application>().resources.getQuantityString(R.plurals.replaced, n, n)
            viewModelScope.launch {
                message = text
                findHits = emptyList()
                findIndex = -1
            }
        }
    }

    /** The selected column's values for the filter sheet, or null while closed. */
    var filterValues by mutableStateOf<List<org.mobileofficefree.engine.SheetFilterValue>?>(null)
        private set
    var filterColumn by mutableStateOf(0)
        private set
    var hasFilter by mutableStateOf(false)
        private set

    /** Opens the filter sheet for the selected column. */
    fun openFilter() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val d = doc ?: return
        viewModelScope.launch {
            val (values, on) = withContext(engine) {
                runCatching { d.filterValues(current.selectedCol.toUInt()) }.getOrNull() to runCatching { d.hasFilter() }.getOrDefault(false)
            }
            hasFilter = on
            filterColumn = current.selectedCol
            filterValues = values.orEmpty()
        }
    }

    fun closeFilter() {
        filterValues = null
    }

    /** Shows only the rows whose filtered column holds one of [values] ("" for blanks). */
    fun applyFilter(values: List<String>) {
        val col = filterColumn
        filterValues = null
        edit { d ->
            d.filterColumn(col.toUInt(), values)
            val on = d.hasFilter()
            viewModelScope.launch { hasFilter = on }
        }
    }

    /** Shows only the rows whose filtered column meets a condition ([ruleJson]: see [filterRuleJson]). */
    fun applyFilterRule(ruleJson: String) {
        val col = filterColumn
        filterValues = null
        edit { d ->
            d.filterRule(col.toUInt(), ruleJson)
            val on = d.hasFilter()
            viewModelScope.launch { hasFilter = on }
        }
    }

    fun removeFilter() {
        filterValues = null
        edit { d ->
            d.removeFilter()
            viewModelScope.launch { hasFilter = false }
        }
    }

    // ---------------------------------------------------------------- data tools (SheetDataSheets.kt)

    /** The sort dialog's subject while it is open: the cells and the texts of their first two rows. */
    internal var sortTarget by mutableStateOf<SortTarget?>(null)
        private set

    /** Opens the sort dialog for the selected block, or the table around the selected cell. */
    fun openSort() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val b = selectionBounds(current)
        val selection = SheetBlock(b[0], b[1], b[2], b[3])
        viewModelScope.launch {
            val target = withContext(engine) {
                if (doc !== owner) return@withContext null
                runCatching {
                    val region = SheetBlock.of(owner.currentRegion(current.selectedRow.toUInt(), current.selectedCol.toUInt()).map { it.toInt() }) ?: selection
                    val block = sortBlock(selection, region)
                    val width = (block.right - block.left + 1).coerceAtMost(200)
                    val rows = owner.cellTexts(current.sheet.toUInt(), block.top.toUInt(), block.left.toUInt(), minOf(2, block.rows).toUInt(), width.toUInt())
                    SortTarget(block, rows.take(width), rows.drop(width).take(width))
                }.getOrNull()
            } ?: return@launch
            if (doc !== owner) return@launch
            if (target.block.rows < 2) {
                message = text(R.string.sort_nothing)
                return@launch
            }
            sortTarget = target
        }
    }

    fun closeSort() {
        sortTarget = null
    }

    /** Sorts the dialog's cells by [levels]; [header] keeps their first row on top. */
    internal fun applySort(levels: List<SortLevel>, header: Boolean) {
        val target = sortTarget ?: return
        sortTarget = null
        val keys = usableLevels(levels, target.block).map { org.mobileofficefree.engine.SheetSortKey(it.col.toUInt(), it.descending) }
        if (keys.isEmpty()) return
        edit { d -> d.sortRange(target.block.a1, header, keys) }
    }

    /** Whether Paste Special has something: cells copied from this workbook. */
    private val canPasteSpecial: Boolean get() = copiedText != null && copiedFrom != null && copiedFrom === doc

    /** True when Paste Special can open; otherwise says to copy cells of this workbook first. */
    fun pasteSpecialReady(): Boolean {
        if (!canPasteSpecial) message = text(R.string.paste_special_copy_first)
        return canPasteSpecial
    }

    /** Pastes what was copied in this workbook into the selection, as [paramsJson] says (see [pasteSpecialJson]). */
    fun pasteSpecial(paramsJson: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (!canPasteSpecial) return
        val range = formatRange(current)
        edit { d ->
            // The engine pastes at its own selection: the cells chosen here (no undo step).
            d.execute("selection.set", JSONObject().put("range", range).toString())
            d.execute("edit.pasteSpecial", paramsJson)
        }
    }

    /** True after the format painter picked up the selection's look: the next cell tapped gets it. */
    var painting by mutableStateOf(false)
        private set

    /** Excel's Format Painter: picks up how the selection looks. */
    fun pickFormat() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val range = formatRange(current)
        viewModelScope.launch {
            val picked = withContext(engine) {
                if (doc !== owner) return@withContext false
                runCatching {
                    owner.execute("selection.set", JSONObject().put("range", range).toString())
                    owner.execute("edit.formatPainter", "{}")
                }.isSuccess
            }
            if (picked && doc === owner) {
                painting = true
                message = text(R.string.painter_hint)
            }
        }
    }

    fun cancelPainting() {
        painting = false
    }

    /** Gives cell (`row`, `col`) (and the cells after it, as large as the source) the picked-up look. Returns true when one was waiting. */
    fun paintAt(row: Int, col: Int): Boolean {
        if (!painting) return false
        painting = false
        val at = cellName(row, col)
        edit { d -> d.execute("edit.formatPainter", JSONObject().put("apply", at).toString()) }
        return true
    }

    /** Excel's Series: fills the selection (or, from one cell, up to the stop value) with a series. */
    internal fun fillSeries(form: SeriesForm) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val b = selectionBounds(current)
        val block = seriesBlock(SheetBlock(b[0], b[1], b[2], b[3]), form)
        if (block == null) {
            message = text(R.string.series_need_stop)
            return
        }
        val badStep = text(R.string.series_bad_step)
        edit { d ->
            val step = d.engineValue(form.step).toDoubleOrNull()
            val stop = form.stop.takeIf { it.isNotBlank() }?.let { d.engineValue(it).toDoubleOrNull() ?: error(badStep) }
            d.execute("edit.fillSeries", fillSeriesJson(block.a1, form, step, stop) ?: error(badStep))
        }
    }

    /** The selected cell's validation rule while its dialog is open (null: the cell has none yet). */
    internal var validationDialog by mutableStateOf<ValidationTarget?>(null)
        private set

    fun openValidation() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        val range = formatRange(current)
        viewModelScope.launch {
            val rule = withContext(engine) {
                if (doc !== owner) return@withContext null
                runCatching { owner.validationAt(current.selectedRow.toUInt(), current.selectedCol.toUInt()) }.getOrNull()
            }
            if (doc !== owner) return@launch
            validationDialog = ValidationTarget(range, rule)
        }
    }

    fun closeValidation() {
        validationDialog = null
    }

    /** Gives the selected cells the rule [form] (replacing any they have). */
    internal fun applyValidation(form: ValidationForm) {
        val dialog = validationDialog ?: return
        validationDialog = null
        edit { d -> d.execute("data.validation", validationJson(dialog.range, form) { d.engineValue(it) }) }
    }

    /** Takes the validation rule off the selected cells. */
    fun clearValidation() {
        val dialog = validationDialog ?: return
        validationDialog = null
        edit { d -> d.execute("data.validation", JSONObject().put("range", dialog.range).put("clear", true).toString()) }
    }

    /** The shown sheet's conditional formatting rules while their list is open. */
    internal var cfRules by mutableStateOf<List<CfRuleInfo>?>(null)
        private set

    fun openCfRules() {
        val owner = doc ?: return
        viewModelScope.launch {
            val rules = withContext(engine) { if (doc === owner) readCfRules(owner) else null } ?: return@launch
            if (doc === owner) cfRules = rules
        }
    }

    fun closeCfRules() {
        cfRules = null
    }

    /** Runs on the engine thread: the active sheet's rules from `home.manageRules` (a read). */
    private fun readCfRules(d: SheetDocument): List<CfRuleInfo> = runCatching {
        val list = JSONObject(d.execute("home.manageRules", "{}")).optJSONArray("rules") ?: return@runCatching emptyList()
        (0 until list.length()).mapNotNull { i -> list.optJSONObject(i)?.let { cfRuleInfo(i, it) } }
    }.getOrDefault(emptyList())

    /** One rule of `home.manageRules`' list: its ranges and the engine's rule ({"CellIs": {...}}). */
    private fun cfRuleInfo(index: Int, o: JSONObject): CfRuleInfo? {
        val ranges = o.optJSONArray("ranges")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val rule = o.optJSONObject("rule") ?: return null
        val kind = rule.keys().asSequence().firstOrNull() ?: return null
        val body = rule.optJSONObject(kind) ?: JSONObject()
        val values = when (kind) {
            "CellIs" -> listOfNotNull(body.optString("a").takeIf { it.isNotEmpty() }, body.optString("b").takeIf { it.isNotEmpty() && !body.isNull("b") })
            "ContainsText", "NotContainsText", "BeginsWith", "EndsWith" -> listOf(body.optString("text"))
            "Expression" -> listOf("=" + body.optString("formula"))
            "Top10" -> listOf(if (body.optBoolean("bottom")) "bottom" else "top", body.optInt("rank", 10).toString())
            "AboveAverage" -> listOf(if (body.optBoolean("below")) "below" else "above")
            else -> emptyList()
        }
        return CfRuleInfo(index, kind, ranges, operator = body.optString("op").takeIf { kind == "CellIs" && it.isNotEmpty() }, values = values)
    }

    /** Runs [op] on the rules, then reads the list again. */
    private fun cfEdit(op: (SheetDocument) -> Unit) = edit { d ->
        op(d)
        val rules = readCfRules(d)
        viewModelScope.launch { if (doc === d && cfRules != null) cfRules = rules }
    }

    fun deleteCfRule(index: Int) = cfEdit { d -> d.execute("home.manageRules", JSONObject().put("delete", index).toString()) }

    /** Moves rule [index] up the list (it then goes before the one above it), or down. */
    fun moveCfRule(index: Int, up: Boolean) = cfEdit { d -> d.execute("home.manageRules", JSONObject().put(if (up) "moveUp" else "moveDown", index).toString()) }

    /**
     * Adds a rule of [kind] on the selection, or, with [replacing], puts it in that rule's place
     * on that rule's cells. Typed values are read the person's way (see `engineValue`).
     */
    internal fun saveCfRule(kind: CfKind, value: String, value2: String, count: Int, preset: String, replacing: CfRuleInfo?) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val range = replacing?.ranges?.joinToString(",") ?: formatRange(current)
        cfEdit { d ->
            val compare = kind.operator != null
            val rule = cfRuleJson(
                kind,
                if (compare) d.engineValue(value) else value,
                if (compare && value2.isNotBlank()) d.engineValue(value2) else value2,
                count,
                preset,
            ) ?: return@cfEdit
            if (replacing != null) d.execute("home.manageRules", JSONObject().put("delete", replacing.index).toString())
            d.execute("home.conditionalFormat", JSONObject().put("range", range).put("rule", JSONObject(rule)).toString())
            // New rules go first; the edited one goes back to its place.
            if (replacing != null) for (k in cfMoveBack(replacing.index)) d.execute("home.manageRules", JSONObject().put("moveDown", k).toString())
        }
    }

    /** The workbook's defined names while their list is open. */
    internal var names by mutableStateOf<List<DefinedName>?>(null)
        private set

    fun openNames() {
        val owner = doc ?: return
        viewModelScope.launch {
            val list = withContext(engine) { if (doc === owner) readNames(owner) else null } ?: return@launch
            if (doc === owner) names = list
        }
    }

    fun closeNames() {
        names = null
    }

    /** Runs on the engine thread: `formulas.nameManager` (a read). */
    private fun readNames(d: SheetDocument): List<DefinedName> = runCatching {
        val a = org.json.JSONArray(d.execute("formulas.nameManager", "{}"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val value = o.opt("value")
            DefinedName(
                name = o.optString("name"),
                refersTo = o.optString("refersTo"),
                scope = o.optString("scope", "Workbook"),
                value = when (value) {
                    null, JSONObject.NULL -> ""
                    is JSONObject, is org.json.JSONArray -> ""
                    else -> value.toString()
                },
            )
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
    }.getOrDefault(emptyList())

    /** Names the selection [name] (for the shown sheet only with [sheetOnly]). */
    fun defineName(name: String, sheetOnly: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val range = formatRange(current)
        val scope = if (sheetOnly) current.sheetNames.getOrNull(current.sheet) else null
        edit { d ->
            d.execute("selection.set", JSONObject().put("range", range).toString())
            val p = JSONObject().put("name", name)
            if (scope != null) p.put("scope", scope)
            d.execute("formulas.defineName", p.toString())
            val list = readNames(d)
            viewModelScope.launch { if (doc === d) names = list }
        }
    }

    internal fun deleteName(name: DefinedName) = edit { d ->
        d.execute("formulas.deleteName", JSONObject().put("name", name.name).put("scope", name.scope).toString())
        val list = readNames(d)
        viewModelScope.launch { if (doc === d && names != null) names = list }
    }

    /** Selects the cells [name] points to (on its sheet). False when it points to no cells. */
    internal fun goToName(name: DefinedName): Boolean {
        val current = (screen as? Screen.Sheet)?.state ?: return false
        val target = nameTarget(name.refersTo) ?: return false
        val sheet = target.sheetName?.let { n -> current.sheetNames.indexOfFirst { it.equals(n, ignoreCase = true) } } ?: current.sheet
        if (sheet < 0) return false
        goToCell(sheet, target.row, target.col)
        if (target.isRange && sheet == current.sheet) extendSelection(target.endRow, target.endCol)
        return true
    }

    /**
     * Writes the shown sheet as CSV for Turkish Excel (`;` between fields, decimal comma) into the
     * new file [uri]; the workbook stays as it is, and so does where "Save" writes.
     */
    fun saveTurkishCsvTo(uri: Uri) {
        val app = getApplication<Application>()
        val owner = doc ?: return
        val opened = source
        val name = sheetState?.fileName.orEmpty()
        viewModelScope.launch {
            // A CSV holds one sheet's values: never over the workbook it came from.
            if (opened != null && (uri == opened || withContext(Dispatchers.IO) { FileOps.sameFile(app, uri, opened) })) {
                message = text(R.string.csv_not_over_workbook)
                return@launch
            }
            val result = withContext(engine) {
                if (doc !== owner) return@withContext null
                runCatching {
                    owner.saveTurkishCsvFile().use { SafeSave.write(app, uri, displayName(app.contentResolver, uri), it) }
                }
            } ?: return@launch
            result.fold(
                onSuccess = { savedFile = SavedFile.at(app, uri, convertedName(name, "csv"), "text/csv", note = text(R.string.saved_turkish_csv)) },
                onFailure = { message = SafeSave.failedText(app, it) },
            )
        }
    }

    /** The data tools' dialogs and the format painter end with the workbook. */
    private fun forgetDataTools() {
        sortTarget = null
        painting = false
        validationDialog = null
        cfRules = null
        names = null
    }

    /** Adds a sheet and shows it: "Sayfa2" after "Sayfa1", as Excel names it in the person's language. */
    fun addSheet() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val name = nextSheetName(current.sheetNames) { text(R.string.new_sheet_name, it) }
        sheetEdit { d -> d.execute("home.insertSheet", JSONObject().put("name", name).toString()) }
    }

    fun renameSheet(name: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        sheetEdit { d -> d.execute("sheet.rename", JSONObject().put("sheet", current.sheet).put("name", name).toString()) }
    }

    /** Deletes the shown sheet (a workbook keeps at least one). */
    fun deleteSheet() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (current.sheetNames.size < 2) return
        sheetEdit { d -> d.execute("home.deleteSheet", JSONObject().put("sheet", current.sheet).toString()) }
    }

    /** Moves the shown sheet one place left or right (GridCraft's `sheet.move`). */
    fun moveSheet(left: Boolean) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val to = sheetMoveTarget(current.sheet, current.sheetNames.size, left) ?: return
        sheetEdit { d -> d.execute("sheet.move", JSONObject().put("sheet", current.sheet).put("to", to).toString()) }
    }

    /** Puts a copy of the shown sheet after it and shows the copy (`sheet.move` with `copy`). */
    fun duplicateSheet() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        sheetEdit { d -> d.execute("sheet.move", JSONObject().put("sheet", current.sheet).put("to", current.sheet + 1).put("copy", true).toString()) }
    }

    /** Hides the shown sheet (a workbook keeps one visible sheet); the next visible one is shown. */
    fun hideSheet() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        if (!canHideSheet(current.sheet, current.hiddenSheets)) return
        sheetEdit { d -> d.execute("sheet.hide", JSONObject().put("sheet", current.sheet).toString()) }
    }

    /** Shows hidden sheet [index] again, and goes to it. */
    fun unhideSheet(index: Int) = sheetEdit { d -> d.execute("sheet.unhide", JSONObject().put("sheet", index).toString()) }

    /** Colours the shown sheet's tab ([hex] "#RRGGBB", or "none" for no colour). */
    fun setTabColor(hex: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        edit { d -> d.execute("sheet.tabColor", JSONObject().put("sheet", current.sheet).put("color", hex).toString()) }
    }

    /** The selected cell's hyperlink, if it has one. */
    fun selectedLink(): org.mobileofficefree.engine.SheetLink? {
        val s = (screen as? Screen.Sheet)?.state ?: return null
        return s.links.firstOrNull { it.row.toInt() == s.selectedRow && it.col.toInt() == s.selectedCol }
    }

    /** Links the selected cell to [target] (GridCraft's `insert.link`), showing [text] when given. */
    fun saveLink(target: String, text: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val params = JSONObject()
            .put("sheet", current.sheet)
            .put("cell", cellName(current.selectedRow, current.selectedCol))
            .put("target", target.trim())
        if (text.isNotBlank()) params.put("text", text)
        edit { d -> d.execute("insert.link", params.toString()) }
    }

    /** Takes the selected cell's link away; its text stays. */
    fun removeLink() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val params = JSONObject().put("sheet", current.sheet).put("cell", cellName(current.selectedRow, current.selectedCol)).put("remove", true)
        edit { d -> d.execute("insert.link", params.toString()) }
    }

    /**
     * Goes to the place in this workbook that [target] names (GridCraft's `edit.goTo`), selecting
     * it; says so when it leads nowhere. Web and e-mail addresses are opened by the screen, only
     * after the person agrees.
     */
    fun followLink(target: String) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        viewModelScope.launch {
            val result = withContext(engine) {
                if (doc !== owner) return@withContext null
                runCatching { owner.followLink(target) }
            } ?: return@launch
            if (doc !== owner) return@launch
            result.fold(
                onSuccess = { place ->
                    val sheet = place.sheet.toInt()
                    goToCell(sheet, place.row.toInt(), place.col.toInt())
                    val wide = place.endRow != place.row || place.endCol != place.col
                    if (wide && sheet == current.sheet) extendSelection(place.endRow.toInt(), place.endCol.toInt())
                },
                onFailure = { message = text(R.string.link_goes_nowhere) },
            )
        }
    }

    /** Says that a link was not opened, and why. */
    fun linkNotOpened(noApp: Boolean) {
        message = text(if (noApp) R.string.link_no_app else R.string.link_not_opened)
    }

    /** Like [edit], for changes that add, remove or rename sheets: shows the engine's active sheet afterwards. */
    private fun sheetEdit(op: (SheetDocument) -> Unit) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        editRevision++
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val d = doc ?: error("no document")
                    op(d)
                    val gen = ++engineGen
                    val sheet = d.activeSheet().toInt()
                    stateFor(d, current.fileName, sheet, 0, 0) to gen
                }
            }
            result.fold(
                onSuccess = { (state, gen) ->
                    unsaved = true
                    // Blocks read before this edit are out of date wherever they arrive.
                    floorGen = gen
                    dirtyAt.clear()
                    blocks.clear()
                    forgetCharts()
                    forgetPictures()
                    looks.clear()
                    blockAt.clear()
                    pending.clear()
                    screen = Screen.Sheet(state)
                    refreshSelectionStats()
                },
                onFailure = { message = text(R.string.cell_update_failed, it.message ?: "") },
            )
        }
    }

    /** Freezes the top row, the first column, or neither ([id]: view.freezeTopRow, view.freezeFirstColumn, view.unfreezePanes). */
    fun freeze(id: String) = edit { d -> d.execute(id, "{}") }

    /** Freezes the rows above and the columns left of the selected cell, as Excel's Freeze Panes. */
    fun freezeAtSelection() {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val at = cellName(current.selectedRow, current.selectedCol)
        edit { d -> d.execute("view.freezePanes", JSONObject().put("cell", at).toString()) }
    }

    fun undo() = edit { d -> d.execute("edit.undo", "{}") }

    fun redo() = edit { d -> d.execute("edit.redo", "{}") }

    /**
     * Runs [op] on the engine thread, then reads again only what it changed (the engine's
     * [SheetDocument.changes]); the old cells stay until the new ones arrive. [then] runs after an
     * edit that was made; [refused] answers one that was not (without it, the reason is shown).
     */
    private fun edit(then: () -> Unit = {}, refused: ((Throwable) -> Unit)? = null, op: (SheetDocument) -> Unit) {
        val current = (screen as? Screen.Sheet)?.state ?: return
        val owner = doc ?: return
        editRevision++
        viewModelScope.launch {
            val result = withContext(engine) {
                if (doc !== owner) return@withContext null
                runCatching {
                    val d = owner
                    Measurements.time("Excel: düzenleme") { op(d) }
                    val gen = ++engineGen
                    Measurements.time("Excel: ekran durumu (düzenleme sonrası)") { refreshAfter(d, current, gen) }
                }
            }
            if (doc !== owner || screen !is Screen.Sheet) return@launch
            val completed = result ?: return@launch
            completed.fold(
                onSuccess = { r ->
                    unsaved = true
                    // The selection may have moved while the engine worked (Enter in a cell).
                    val now = (screen as? Screen.Sheet)?.state
                    if (now?.sheet == current.sheet) {
                        // What was read is about the cell selected when the edit began.
                        val same = now.selectedRow == current.selectedRow && now.selectedCol == current.selectedCol
                        val full = r.full
                        screen = Screen.Sheet(
                            if (full == null) {
                                // As after a full read: a header's whole-line choice ends with the edit.
                                r.applyTo(now, same).copy(wholeLine = false)
                            } else {
                                full.copy(
                                    selectedRow = now.selectedRow,
                                    selectedCol = now.selectedCol,
                                    endRow = now.endRow,
                                    endCol = now.endCol,
                                    editText = if (same) full.editText else now.editText,
                                    choices = if (same) full.choices else now.choices,
                                    inputTitle = if (same) full.inputTitle else now.inputTitle,
                                    inputMessage = if (same) full.inputMessage else now.inputMessage,
                                    cellError = if (same) full.cellError else now.cellError,
                                )
                            },
                        )
                        // Only the loaded blocks holding a changed cell are read again (see refreshBlocks).
                        refreshBlocks(current.sheet, r.changes, r.gen, full != null)
                    } else {
                        // Another sheet is shown now: its blocks were read after the edit.
                        floorGen = maxOf(floorGen, r.gen)
                    }
                    val c = r.changes
                    if (r.full != null || c.cells || c.allCells || c.otherSheets || c.charts) forgetCharts()
                    if (r.full != null || c.pictures) forgetPictures()
                    refreshSelectionStats()
                    then()
                },
                onFailure = { if (refused != null) refused(it) else message = text(R.string.cell_update_failed, it.message ?: "") },
            )
        }
    }

    /**
     * Runs on the engine thread after an edit of generation [gen]: what changed for the sheet
     * shown in [current], and the parts of the state that changed, read again. Sheets added,
     * removed or renamed read everything again.
     */
    private fun refreshAfter(d: SheetDocument, current: SheetUiState, gen: Long): EditRefresh {
        val sheet = current.sheet.toUInt()
        val c = d.changes(sheet)
        if (c.sheets) {
            val full = stateFor(d, current.fileName, current.sheet, current.selectedRow, current.selectedCol)
            return EditRefresh(gen, c, full.copy(endRow = current.endRow, endCol = current.endCol))
        }
        val sizes = if (c.sizes || c.view) d.sizes(sheet) else null
        val axes = if (c.sizes && sizes != null) axesOf(sizes) else null
        return EditRefresh(
            gen = gen,
            changes = c,
            full = null,
            used = if (c.cells || c.allCells) d.usedSize(sheet) else null,
            columns = axes?.first,
            rows = axes?.second,
            frozenRows = if (c.view) sizes?.frozenRows?.toInt() else null,
            frozenCols = if (c.view) sizes?.frozenCols?.toInt() else null,
            zoom = if (c.view) sizes?.zoom?.toInt() else null,
            merges = if (c.merges) d.merges(sheet).map { it.toInt() }.chunked(4).map { it.toIntArray() } else null,
            notes = if (c.notes) runCatching { d.notes(sheet) }.getOrDefault(emptyList()) else null,
            charts = if (c.charts) runCatching { d.charts(sheet) }.getOrDefault(emptyList()) else null,
            pictures = if (c.pictures) runCatching { d.pictures(sheet) }.getOrDefault(emptyList()) else null,
            links = if (c.links) runCatching { d.links(sheet) }.getOrDefault(emptyList()) else null,
            // Cheap, and its validation rule or a name it uses may have changed: always read.
            details = cellDetails(d, current.sheet, current.selectedRow, current.selectedCol),
        )
    }

    /** Writes over the opened .xlsx or .xlsm; [then] runs once it is written. */
    fun saveInPlace(then: () -> Unit = {}) {
        source?.let { saveTo(it, then) }
    }

    /** Writes the workbook into [uri]; [then] runs once the file is written whole. */
    fun saveTo(uri: Uri, then: () -> Unit = {}) {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        val owner = doc ?: return
        val opened = source
        val wasTruncated = rowsCut
        val revision = editRevision
        val shouldClose = closeAfterSave
        viewModelScope.launch {
            // Never over the file a sheet was cut from: the rows after the cut would be lost. The
            // same file may come back from "Save as" under another address than it was opened by.
            if (truncated && opened != null && (uri == opened || withContext(Dispatchers.IO) { FileOps.sameFile(app, uri, opened) })) {
                closeAfterSave = false
                message = text(if (rowsCut) R.string.save_over_truncated else R.string.save_over_incomplete)
                return@launch
            }
            val result = slowWork.showing {
                withContext(engine) {
                    if (doc !== owner) return@withContext null
                    runCatching {
                        val d = owner
                        val name = displayName(resolver, uri)
                        // Made whole before the file is touched: a failure here leaves it as it was.
                        Measurements.time("Excel: kaydetme") { d.saveFile(name) }.use { file ->
                            val size = file.size().toLong()
                            Diagnostics.event("Excel kaydedildi: ${size / 1024} KB")
                            // The whole file ("wt"), its original kept first (see SafeSave).
                            SafeSave.write(app, uri, name, file)
                            // A new .xlsx/.xlsm holds the whole workbook as it is now: the session goes on
                            // in it (as Office does after "Save as"), so the next "Save" writes over it.
                            val continues = uri != source && writesInPlace(name) && !ArchiveFiles.isCacheCopy(getApplication(), uri)
                            if (continues) RecentFiles(getApplication()).remember(uri, name, DocumentKind.SHEET, size)
                            name.takeIf { continues }
                        }
                    }
                }
            }
            if (doc !== owner) return@launch
            val completed = result ?: return@launch
            message = completed.fold(
                onSuccess = { text(if (wasTruncated) R.string.saved_truncated else R.string.saved) },
                onFailure = { SafeSave.failedText(app, it) },
            )
            // The opened file's copy, or a new workbook's (its key ends with the first "Save as").
            val key = recoveryKey()
            if (completed.isSuccess && revision == editRevision) key?.let(recovery::clear)
            completed.getOrNull()?.let { name ->
                // A new workbook edited while it was being saved: the copy of those edits follows
                // it into its file (offered when the file opens), no longer a new workbook's.
                if (key != null && RecoveryStore.isNew(key) && revision != editRevision) {
                    runCatching { recovery.move(key, uri, "recovery.xlsx") }
                }
                continueIn(uri, name)
            }
            if (completed.isSuccess && revision == editRevision) {
                unsaved = false
                if (shouldClose && screen is Screen.Sheet) close()
            }
            closeAfterSave = false
            if (completed.isSuccess) then()
        }
    }

    /**
     * After "Save as" wrote the new file [uri] named [name]: it becomes the opened file. What it
     * holds is exactly the workbook, so nothing it could lose is left out ([truncated] ends).
     */
    private fun continueIn(uri: Uri, name: String) {
        source = uri
        // A new workbook has its file now: its copies are kept by the file's address from here on.
        newKey = null
        truncated = false
        rowsCut = false
        canSaveInPlace = true
        inPlaceBlock = null
        convertsOnSave = null
        (screen as? Screen.Sheet)?.let { screen = Screen.Sheet(it.state.copy(fileName = name)) }
    }

    /**
     * Writes the workbook as a PDF into the new file [uri]. [setup] goes into the Page Setup of a
     * copy of the workbook through GridCraft's own commands: the workbook itself is not changed,
     * so saving afterwards writes what it would have written before.
     */
    fun exportPdfTo(uri: Uri, setup: PdfSetup) {
        val resolver = getApplication<Application>().contentResolver
        val current = (screen as? Screen.Sheet)?.state ?: return
        viewModelScope.launch {
            val result = slowWork.showing {
                withContext(engine) {
                    runCatching {
                        val d = doc ?: error("no document")
                        pdfWith(d, setup, current).use { file ->
                            resolver.openOutputStream(uri, "wt")?.use(file::writeTo) ?: error("cannot write")
                        }
                    }
                }
            }
            result.fold(
                onSuccess = { savedFile = SavedFile.at(getApplication(), uri, convertedName(current.fileName, "pdf"), "application/pdf") },
                onFailure = { message = text(R.string.save_failed, saveProblem(getApplication(), it)) },
            )
        }
    }

    /** A large file being written: the screen shows a moving line while [SlowWork.on]. */
    val slowWork = SlowWork(viewModelScope)

    /** The PDF or CSV just written, offered to be opened or shared ([SavedFileOffer]). */
    var savedFile by mutableStateOf<SavedFile?>(null)
        private set

    fun dismissSaved() {
        savedFile = null
    }

    /** Runs on the engine thread: the PDF of a copy of the workbook with [setup] in its sheets' Page Setup. */
    private fun pdfWith(d: SheetDocument, setup: PdfSetup, current: SheetUiState): FileBytes {
        val sheets = if (setup.allSheets) current.sheetNames.indices.toList() else listOf(current.sheet)
        val footer = "&C" + getApplication<Application>().getString(R.string.page_word) + " &P / &N"
        val page = JSONObject()
            .put("orientation", if (setup.landscape) "landscape" else "portrait")
            .put("paper", setup.paper)
            .put("gridlines", setup.gridlines)
            .put("headings", setup.headings)
            .put("centerH", setup.centerH)
            .put("titleRows", if (setup.repeatHeader) "1:1" else "")
        when (setup.fit) {
            "columns" -> page.put("fitWidth", 1).put("fitHeight", 0)
            "page" -> page.put("fitToPage", true)
            else -> page.put("fitToPage", false)
        }
        if (setup.pageNumbers) page.put("footer", footer)
        val margins = JSONObject().put("preset", setup.margins).toString()
        // "This sheet" is the active one; the copy takes the active sheet with it.
        d.setActiveSheet(current.sheet.toUInt())
        val range = setup.range.trim().takeIf { it.isNotEmpty() && !setup.allSheets }
        return d.exportPdfWithFile(sheets.map { it.toUInt() }, page.toString(), margins, setup.allSheets, range, setup.fit == "page")
    }

    /** The PDF [setup] makes, its first pages drawn [widthPx] wide, for the Page Setup sheet. */
    suspend fun previewPdf(setup: PdfSetup, widthPx: Int): PdfPreview? {
        val current = (screen as? Screen.Sheet)?.state ?: return null
        val cache = java.io.File(getApplication<Application>().cacheDir, "sheet-preview.pdf")
        return withContext(engine) {
            runCatching {
                val d = doc ?: error("no document")
                pdfWith(d, setup, current).use { file -> cache.outputStream().use(file::writeTo) }
                android.os.ParcelFileDescriptor.open(cache, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    android.graphics.pdf.PdfRenderer(fd).use { r ->
                        val images = (0 until minOf(r.pageCount, 4)).map { i ->
                            r.openPage(i).use { pg ->
                                val h = (widthPx.toFloat() * pg.height / pg.width).toInt().coerceAtLeast(1)
                                android.graphics.Bitmap.createBitmap(widthPx, h, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                                    b.eraseColor(android.graphics.Color.WHITE)
                                    pg.render(b, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                }
                            }
                        }
                        PdfPreview(r.pageCount, images)
                    }
                }
            }.getOrNull()
        }
    }

    /** The grid drew these scrolled cells (main thread): blocks near them are read again first after an edit. */
    fun noteViewport(firstRow: Int, firstCol: Int, lastRow: Int, lastCol: Int) {
        viewport[0] = firstRow
        viewport[1] = firstCol
        viewport[2] = lastRow
        viewport[3] = lastCol
    }

    /** Whether block ([br], [bc]) is on screen or one block away from it (frozen rows and columns included). */
    private fun nearViewport(br: Int, bc: Int): Boolean {
        val s = (screen as? Screen.Sheet)?.state
        val rowsNear = br in (viewport[0] / BLOCK_ROWS - 1)..(viewport[2] / BLOCK_ROWS + 1) || br * BLOCK_ROWS < (s?.frozenRows ?: 0)
        val colsNear = bc in (viewport[1] / BLOCK_COLS - 1)..(viewport[3] / BLOCK_COLS + 1) || bc * BLOCK_COLS < (s?.frozenCols ?: 0)
        return rowsNear && colsNear
    }

    /** Forgets a loaded block: it is read again when the grid next draws it. */
    private fun dropBlock(key: Long) {
        blocks.remove(key)
        looks.remove(key)
        blockAt.remove(key)
    }

    /**
     * After an edit of [sheet] (generation [gen]): the loaded blocks it changed ([c]) are read
     * again when on screen or near it, and forgotten otherwise, so that a formula result far
     * away is right when scrolled to. Blocks it did not change stay as they are.
     */
    private fun refreshBlocks(sheet: Int, c: org.mobileofficefree.engine.SheetChanges, gen: Long, everything: Boolean) {
        val all = everything || c.sheets || c.allCells
        if (!all && !c.cells) return
        val areas = c.areas.map { it.toInt() }.chunked(4).filter { it.size == 4 }
        for ((key, at) in blockAt.toMap()) {
            val (s, br, bc) = at
            val top = br * BLOCK_ROWS
            val left = bc * BLOCK_COLS
            val changed = all || s != sheet || areas.any { a ->
                a[0] < top + BLOCK_ROWS && a[2] >= top && a[1] < left + BLOCK_COLS && a[3] >= left
            }
            if (!changed) continue
            dirtyAt[key] = gen
            if (s == sheet && nearViewport(br, bc)) requestBlock(s, br, bc, key) else dropBlock(key)
        }
    }

    /** Keeps at most [MAX_BLOCKS] blocks: the ones farthest from the screen go first. */
    private fun trimBlocks() {
        if (blocks.size <= MAX_BLOCKS) return
        val midRow = (viewport[0] + viewport[2]) / 2 / BLOCK_ROWS
        val midCol = (viewport[1] + viewport[3]) / 2 / BLOCK_COLS
        val far = blocks.keys.mapNotNull { key -> blockAt[key]?.let { key to it } }
            .filter { (_, at) -> !nearViewport(at.second, at.third) }
            .sortedByDescending { (_, at) -> abs(at.second - midRow) + abs(at.third - midCol) }
        for ((key, _) in far.take(blocks.size - MAX_BLOCKS / 2)) {
            if (key !in pending) dropBlock(key)
        }
    }

    /** The text of a cell if its block is loaded; otherwise asks for the block and returns null. */
    fun cellText(sheet: Int, row: Int, col: Int): String? {
        val br = row / BLOCK_ROWS
        val bc = col / BLOCK_COLS
        val key = blockKey(sheet, br, bc)
        val block = blocks[key]
        if (block == null) {
            requestBlock(sheet, br, bc, key)
            return null
        }
        return block[(row - br * BLOCK_ROWS) * BLOCK_COLS + (col - bc * BLOCK_COLS)]
    }

    /** How a cell looks, if its block is loaded (see [cellText]). */
    fun cellLook(sheet: Int, row: Int, col: Int): CellLook? {
        val br = row / BLOCK_ROWS
        val bc = col / BLOCK_COLS
        return looks[blockKey(sheet, br, bc)]?.getOrNull((row - br * BLOCK_ROWS) * BLOCK_COLS + (col - bc * BLOCK_COLS))
    }

    private fun requestBlock(sheet: Int, br: Int, bc: Int, key: Long) {
        if (!pending.add(key)) return
        blockAt[key] = Triple(sheet, br, bc)
        viewModelScope.launch {
            val got = withContext(engine) {
                runCatching {
                    val d = doc ?: return@runCatching null
                    val gen = engineGen
                    val (r, c) = (br * BLOCK_ROWS).toUInt() to (bc * BLOCK_COLS).toUInt()
                    Measurements.time("Excel: hücre bloğu yükleme") {
                        Triple(
                            d.cellTexts(sheet.toUInt(), r, c, BLOCK_ROWS.toUInt(), BLOCK_COLS.toUInt()),
                            d.cellLooks(sheet.toUInt(), r, c, BLOCK_ROWS.toUInt(), BLOCK_COLS.toUInt()),
                            gen,
                        )
                    }
                }.getOrNull()
            }
            pending.remove(key)
            if (got == null) return@launch
            val (texts, cellLooks, gen) = got
            if (gen < floorGen || gen < (dirtyAt[key] ?: 0L)) {
                // Read before an edit that changed it: again, if it is still wanted.
                if (blocks.containsKey(key) || nearViewport(br, bc)) requestBlock(sheet, br, bc, key) else blockAt.remove(key)
                return@launch
            }
            dirtyAt.remove(key)
            blocks[key] = texts
            looks[key] = cellLooks
            trimBlocks()
        }
    }

    /** Runs on the engine thread. */
    private fun replaceDocument(next: SheetDocument): SheetUiState {
        doc?.close()
        doc = next
        copiedText = null
        copiedFrom = null
        // Numbers and formulas the Turkish way when the phone speaks Turkish ("1.250,5", =TOPLA(…;…)).
        next.setTurkish(Locale.getDefault().language == "tr")
        turkish = Locale.getDefault().language == "tr"
        functionDocs = next.functionDocs()
        hasFilter = next.hasFilter()
        blocks.clear()
        forgetCharts()
        forgetPictures()
        looks.clear()
        blockAt.clear()
        pending.clear()
        val sheet = next.activeSheet().toInt()
        return stateFor(next, "", sheet, 0, 0).copy(editText = next.editText(sheet.toUInt(), 0u, 0u))
    }

    /** Runs on the engine thread. */
    private fun stateFor(d: SheetDocument, fileName: String, sheet: Int, row: Int, col: Int): SheetUiState {
        // Everything is read below: the next edit's changes are counted from here.
        d.changes(sheet.toUInt())
        val tabs = d.sheetInfos()
        val size = d.usedSize(sheet.toUInt())
        val sizes = d.sizes(sheet.toUInt())
        val (columns, rows) = axesOf(sizes)
        return SheetUiState(
            fileName = fileName,
            sheetNames = tabs.map { it.name },
            sheet = sheet,
            usedRows = size.rows.toInt(),
            usedCols = size.cols.toInt(),
            selectedRow = row,
            selectedCol = col,
            editText = d.editText(sheet.toUInt(), row.toUInt(), col.toUInt()),
            columns = columns,
            rows = rows,
            frozenRows = sizes.frozenRows.toInt(),
            frozenCols = sizes.frozenCols.toInt(),
            zoom = sizes.zoom.toInt(),
            merges = d.merges(sheet.toUInt()).map { it.toInt() }.chunked(4).map { it.toIntArray() },
            notes = runCatching { d.notes(sheet.toUInt()) }.getOrDefault(emptyList()),
            charts = runCatching { d.charts(sheet.toUInt()) }.getOrDefault(emptyList()),
            pictures = runCatching { d.pictures(sheet.toUInt()) }.getOrDefault(emptyList()),
            hiddenSheets = tabs.map { it.hidden },
            tabColors = tabs.map { it.tabColor.toInt() },
            links = runCatching { d.links(sheet.toUInt()) }.getOrDefault(emptyList()),
        ).let { state ->
            val details = cellDetails(d, sheet, row, col)
            state.copy(choices = details.choices, inputTitle = details.inputTitle, inputMessage = details.inputMessage, cellError = details.cellError)
        }
    }

    /** Runs on the engine thread: what the formula bar shows about cell (`row`, `col`) of the active [sheet]. */
    private fun cellDetails(d: SheetDocument, sheet: Int, row: Int, col: Int): CellDetails {
        val rule = runCatching { d.validationAt(row.toUInt(), col.toUInt()) }.getOrNull()
        return CellDetails(
            editText = d.editText(sheet.toUInt(), row.toUInt(), col.toUInt()),
            choices = runCatching { d.listChoices(row.toUInt(), col.toUInt()) }.getOrDefault(emptyList()),
            inputTitle = rule?.inputTitle.orEmpty(),
            inputMessage = rule?.inputMessage.orEmpty(),
            cellError = runCatching { d.cellError(sheet.toUInt(), row.toUInt(), col.toUInt()) }.getOrNull(),
        )
    }

    private fun text(id: Int, vararg args: Any): String = getApplication<Application>().getString(id, *args)

    override fun onCleared() {
        RecoveryHub.unregister(copyNow)
        val old = doc
        doc = null
        old?.close()
    }

    companion object {
        /** How long a selection must stay put before its figures are read (ms). */
        private const val STATS_DELAY_MS = 180L
        const val BLOCK_ROWS = 64
        const val BLOCK_COLS = 16
        /** Loaded blocks kept at most (64×16 cells each); far ones are read again when scrolled back to. */
        private const val MAX_BLOCKS = 160

        private fun blockKey(sheet: Int, br: Int, bc: Int): Long =
            (sheet.toLong() shl 48) or (br.toLong() shl 20) or bc.toLong()

        /** Formats GridCraft writes back without losing what it read (see `losses()`). */
        fun writesInPlace(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("xlsx", "xlsm")

        fun displayName(resolver: ContentResolver, uri: Uri): String =
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "document.xlsx"
    }
}

/** Column letters for a 0-based index: 0 → A, 25 → Z, 26 → AA. */
fun columnName(col: Int): String {
    val sb = StringBuilder()
    var n = col + 1
    while (n > 0) {
        val rem = (n - 1) % 26
        sb.append('A' + rem)
        n = (n - 1) / 26
    }
    return sb.reverse().toString()
}

fun cellName(row: Int, col: Int): String = columnName(col) + (row + 1)

/** The selection as A1 text: one cell ("B3") or a range ("B3:D9"). */
/**
 * The selection as [first row, first column, last row, last column], grown to take in every
 * merged range it touches, as Excel's is: what formatting applies to.
 */
fun selectionBounds(s: SheetUiState): IntArray {
    var r0 = minOf(s.selectedRow, s.endRow)
    var r1 = maxOf(s.selectedRow, s.endRow)
    var c0 = minOf(s.selectedCol, s.endCol)
    var c1 = maxOf(s.selectedCol, s.endCol)
    var grown = !s.wholeLine
    while (grown) {
        grown = false
        for (m in s.merges) {
            val touches = m[0] <= r1 && m[2] >= r0 && m[1] <= c1 && m[3] >= c0
            if (touches && (m[0] < r0 || m[2] > r1 || m[1] < c0 || m[3] > c1)) {
                r0 = minOf(r0, m[0]); r1 = maxOf(r1, m[2]); c0 = minOf(c0, m[1]); c1 = maxOf(c1, m[3])
                grown = true
            }
        }
    }
    return intArrayOf(r0, c0, r1, c1)
}

/** The range formatting applies to ("B2", "A1:D4"): the selection with the merged ranges it touches. */
fun formatRange(s: SheetUiState): String {
    val (r0, c0, r1, c1) = selectionBounds(s)
    return if (r0 == r1 && c0 == c1) cellName(r0, c0) else cellName(r0, c0) + ":" + cellName(r1, c1)
}

/** Selected rows ("2:5") or columns ("B:D"), including merged cells unless a header was selected. */
fun selectedLineRange(s: SheetUiState, rows: Boolean): String {
    val (r0, c0, r1, c1) = selectionBounds(s)
    return if (rows) "${r0 + 1}:${r1 + 1}" else "${columnName(c0)}:${columnName(c1)}"
}

fun rangeName(s: SheetUiState): String {
    val r0 = minOf(s.selectedRow, s.endRow)
    val r1 = maxOf(s.selectedRow, s.endRow)
    val c0 = minOf(s.selectedCol, s.endCol)
    val c1 = maxOf(s.selectedCol, s.endCol)
    return if (r0 == r1 && c0 == c1) cellName(r0, c0) else cellName(r0, c0) + ":" + cellName(r1, c1)
}

/** How many pixels per grid unit charts are drawn at (sharp when zoomed in a little). */
private const val CHART_SCALE = 2f

/** A drawn chart as a bitmap: its shapes, then its words written in the phone's own type. */
private fun drawChart(p: org.mobileofficefree.engine.SheetChartPicture): android.graphics.Bitmap {
    val w = p.width.toInt()
    val h = p.height.toInt()
    // Opaque straight RGBA is ARGB_8888's memory layout.
    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(p.pixels))
    val canvas = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    for (t in p.texts) {
        paint.color = t.color.toInt()
        paint.textSize = t.size
        paint.typeface = if (t.bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        paint.textAlign = when (t.align.toInt()) {
            1 -> android.graphics.Paint.Align.CENTER
            2 -> android.graphics.Paint.Align.RIGHT
            else -> android.graphics.Paint.Align.LEFT
        }
        val fm = paint.fontMetrics
        // The baseline that puts the text's top, middle or bottom at y.
        val dy = when (t.valign.toInt()) {
            0 -> -fm.ascent
            1 -> -(fm.ascent + fm.descent) / 2
            else -> -fm.descent
        }
        canvas.save()
        canvas.rotate(Math.toDegrees(t.rotation.toDouble()).toFloat(), t.x, t.y)
        canvas.drawText(t.text, t.x, t.y + dy, paint)
        canvas.restore()
    }
    return bmp
}

/** What the person is told for each thing saving the opened XLSX back would not keep. */
private fun sheetLossText(loss: SheetLoss): Int = when (loss) {
    SheetLoss.LINKS -> R.string.sheet_loss_links
    SheetLoss.CONDITIONAL_FORMATS -> R.string.sheet_loss_conditional_formats
    SheetLoss.PIVOT_TABLES -> R.string.sheet_loss_pivot_tables
    SheetLoss.SLICERS -> R.string.sheet_loss_slicers
    SheetLoss.DRAWINGS -> R.string.sheet_loss_drawings
    SheetLoss.MACROS -> R.string.sheet_loss_macros
    SheetLoss.FORMULAS -> R.string.sheet_loss_formulas
    SheetLoss.FILTERS -> R.string.sheet_loss_filters
    SheetLoss.CELL_VALUES -> R.string.sheet_loss_cell_values
    SheetLoss.OTHER -> R.string.sheet_loss_other
}
