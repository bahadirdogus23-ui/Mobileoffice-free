package org.mobileofficefree.app

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.TextPage
import org.mobileofficefree.engine.WordDocument
import org.mobileofficefree.engine.decodeTextFile
import org.mobileofficefree.engine.encodeTextFile

/** One line on screen: a whole line of the file, or a slice of a very long one. */
data class TextLine(val number: Int, val text: String, val continued: Boolean)

data class TextUiState(
    val uri: Uri,
    val fileName: String,
    val lines: List<TextLine>,
    /** The same lines in [searchFold] form, for searching. */
    val folded: List<String>,
    val lineCount: Int,
    /** The encoding the file is in; saving in place writes it back the same way. */
    val encoding: FileEncoding,
    /** Only the first [TextViewModel.MAX_BYTES] were read. */
    val truncated: Boolean,
    /** The whole text with "\n" line ends, as the editor shows it. */
    val text: String,
    /** The file had Windows line ends ("\r\n"); saving puts them back. */
    val crlf: Boolean,
    /** The text with garbled Turkish letters put right, when it looks garbled (see [repairTurkish]). */
    val repaired: String? = null,
) {
    /** Small enough for the on-screen editor, and read whole. */
    val editable: Boolean get() = !truncated && text.length <= TextViewModel.MAX_EDIT_CHARS
}

/** What to do once the person has answered "save the changes?". */
enum class PendingLeave { StopEditing, Close }

/** A search hit: display line and the range inside it. */
data class TextMatch(val line: Int, val start: Int, val end: Int)

/** Plain text, logs, JSON, XML, subtitles: shown as lines, with Turkish-aware encoding detection and search. */
class TextViewModel(app: Application) : AndroidViewModel(app) {
    private val recents = RecentFiles(app)

    var state by mutableStateOf<TextUiState?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var query by mutableStateOf("")
        private set
    var matches by mutableStateOf<List<TextMatch>>(emptyList())
        private set
    var currentMatch by mutableIntStateOf(0)
        private set
    private var searchJob: Job? = null

    /**
     * Words to look for once the text is shown: it was opened from a search inside files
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

    private var opening: Job? = null

    /** The line the file opens at, from 0: where it was left the last time (see [RecentFiles]). Set before [state]. */
    var startLine = 0
        private set

    /** Remembers the line [opened] is read at, from 0: it opens there the next time. */
    fun reportPosition(opened: TextUiState, firstVisible: Int) {
        val pct = ((firstVisible + 1) * 100) / opened.lines.size.coerceAtLeast(1)
        positions.launch { runCatching { recents.setPosition(opened.uri, firstVisible, pct) } }
    }

    /** "Cancel" while the file opens. */
    fun cancelOpen() {
        if (loading) close()
    }

    fun open(uri: Uri) {
        opening?.cancel()
        pendingFind = null
        val resolver = getApplication<Application>().contentResolver
        loading = true
        opening = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val info = FileInfo.of(resolver, uri)
                    val stream = resolver.openInputStream(uri) ?: error("no data")
                    val bytes = stream.use { it.readNBytesUpTo(MAX_BYTES + 1) }
                    val truncated = bytes.size > MAX_BYTES
                    // The shared Turkish-aware decoder (BOM, BOM-less UTF-16, UTF-8, else the
                    // legacy code page: Windows-1254 for Turkish, Windows-1251 for Russian…).
                    val decoded = decodeTextFile(if (truncated) bytes.copyOf(MAX_BYTES) else bytes, !truncated)
                    val raw = decoded.text
                    val crlf = "\r\n" in raw
                    // Saving writes one kind of line end throughout: a file that mixes CRLF with bare
                    // LF, or has old-Mac bare CR, would not come back byte for byte, so it is only
                    // saved as a copy (the same rule as bytes the encoding cannot round-trip).
                    val lf = raw.replace("\r\n", "")
                    val sameEnds = '\r' !in lf && (!crlf || '\n' !in lf)
                    val encoding = FileEncoding(decoded.encoding, decoded.bom, decoded.exact && sameEnds)
                    val left = recents.pageOf(uri)
                    recents.remember(uri, info.name, DocumentKind.TEXT, info.size)
                    val opened = stateFor(uri, info.name, raw.replace("\r\n", "\n"), encoding, truncated, crlf = crlf)
                    // A copy left behind is offered only where the editor can take it back; it is
                    // kept (not offered) while the file is too large to edit.
                    Triple(opened, if (opened.editable) recovery.find(uri) else null, left)
                }
            }
            loading = false
            query = ""
            matches = emptyList()
            lastCopyAt = 0L
            copiedText = null
            result.fold(
                onSuccess = { (opened, copy, left) ->
                    startLine = left.coerceIn(0, opened.lines.lastIndex.coerceAtLeast(0))
                    state = opened
                    recoveryOffer = copy
                },
                onFailure = { error = openProblem(getApplication(), it) },
            )
        }
    }

    // --- Auto-recovery (see RecoveryStore) ----------------------------------------------------

    private val recovery = RecoveryStore(app)

    /** Recovery copies are written, read and cleared one at a time, in the order asked. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val recoveryIo = Dispatchers.IO.limitedParallelism(1)

    /** A recovery copy left behind for the opened file: offered back once it opens. */
    var recoveryOffer by mutableStateOf<RecoveryStore.Copy?>(null)
        private set

    /** When the last recovery copy was made (0: none since the last save or open). */
    private var lastCopyAt = 0L

    /** The draft text the last recovery copy holds (null: none since the last save or open). */
    private var copiedText: String? = null

    /** The draft text the recovery loop saw on its last look: the same one again means typing paused. */
    private var seenText: String? = null

    /** Copies the unsaved draft, as UTF-8, into the app's private recovery folder (never over the file). */
    private suspend fun copyForRecovery() {
        val s = state ?: return
        if (!dirty) return
        val text = draft.text
        val copied = withContext(recoveryIo) {
            runCatching {
                Measurements.time("Metin: kurtarma kopyası") {
                    recovery.write(s.uri, "recovery.txt", text.toByteArray(Charsets.UTF_8))
                }
                true
            }.getOrDefault(false)
        }
        // Saved, closed or another file opened meanwhile: the copy is not this session's.
        if (!copied || state?.uri != s.uri) return
        if (!dirty) {
            // Saved (or thrown away) while the copy was being written: it is not needed any more.
            clearCopyAfterSave(s.uri)
            return
        }
        lastCopyAt = System.currentTimeMillis()
        copiedText = text
    }

    private val copyNow: () -> Job = { viewModelScope.launch { copyForRecovery() } }

    init {
        RecoveryHub.register(copyNow)
        viewModelScope.launch {
            // The first copy soon after the first edit, then one every RECOVERY_EVERY_MS while the
            // person keeps typing, and one as soon as the typing pauses (as the other editors do).
            while (true) {
                delay(RECOVERY_FIRST_MS)
                val now = if (editing) draft.text else null
                val paused = now != null && now == seenText
                seenText = now
                if (!dirty) {
                    lastCopyAt = 0L
                    copiedText = null
                    continue
                }
                val pausedAfterCopy = paused && now != copiedText
                if (lastCopyAt == 0L || pausedAfterCopy || System.currentTimeMillis() - lastCopyAt >= RECOVERY_EVERY_MS) copyForRecovery()
            }
        }
    }

    /** Takes the recovery copy back into the editor: the text as it was when last copied. Nothing is written. */
    fun restoreRecovery() {
        val copy = recoveryOffer ?: return
        val s = state ?: return
        recoveryOffer = null
        viewModelScope.launch {
            val text = withContext(recoveryIo) { runCatching { copy.file.readBytes().toString(Charsets.UTF_8) }.getOrNull() }
            if (state !== s) return@launch
            if (text == null || !s.editable) {
                recovery.note(s.uri, "copy could not be restored")
                notice = getApplication<Application>().getString(R.string.recovery_failed)
                return@launch
            }
            recovery.note(s.uri, "copy restored")
            beginWith(TextFieldValue(text))
            editing = true
            // Nothing in it that the file lacks: no copy to offer again.
            if (text == s.text) clearCopyAfterSave(s.uri)
        }
    }

    /** Throws the recovery copy away (the person chose the file as it is). */
    fun discardRecovery() {
        recoveryOffer = null
        state?.uri?.let {
            recovery.note(it, "copy discarded")
            clearCopyAfterSave(it)
        }
    }

    /** The edits are in a file now (or thrown away on purpose): no copy to offer next time. Main thread. */
    private fun clearCopyAfterSave(uri: Uri) {
        lastCopyAt = 0L
        copiedText = null
        viewModelScope.launch(recoveryIo) { runCatching { recovery.clear(uri) } }
    }

    override fun onCleared() {
        RecoveryHub.unregister(copyNow)
    }

    private fun stateFor(uri: Uri, name: String, text: String, encoding: FileEncoding, truncated: Boolean, crlf: Boolean): TextUiState {
        val lines = splitLines(text)
        val repaired = if (!truncated && text.length <= MAX_EDIT_CHARS) repairTurkish(text) else null
        return TextUiState(uri, name, lines, lines.map { it.text.searchFold() }, lines.lastOrNull()?.number ?: 0, encoding, truncated, text, crlf, repaired)
    }

    // --- Editing ------------------------------------------------------------------------------

    var editing by mutableStateOf(false)
        private set
    var draft by mutableStateOf(TextFieldValue(""))
        private set
    var pendingLeave by mutableStateOf<PendingLeave?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    /** Changes not yet saved. */
    val dirty: Boolean get() = editing && draft.text != state?.text

    /** Opens the editor with the cursor at the start of [line] (an index into the lines shown): the one being read. */
    fun startEditing(line: Int = 0) {
        val s = state ?: return
        if (!s.editable) return
        beginWith(TextFieldValue(s.text, TextRange(offsetOfLine(s.lines, line).coerceIn(0, s.text.length))))
        editing = true
    }

    private val history = TextHistory()

    /** Whether the editor has a change to take back, or one taken back to bring again. */
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    /** The editor starts on [value]: what was typed before it cannot be taken back any more. */
    private fun beginWith(value: TextFieldValue) {
        history.clear()
        draft = value
        historyMoved()
    }

    private fun historyMoved() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    fun undo() {
        if (!editing) return
        history.undo(draft.text)?.let { draft = it }
        historyMoved()
    }

    fun redo() {
        if (!editing) return
        history.redo(draft.text)?.let { draft = it }
        historyMoved()
    }

    /** Opens the editor on the repaired text; nothing is written until the person saves. */
    fun applyRepair() {
        val s = state ?: return
        val fixed = s.repaired ?: return
        beginWith(TextFieldValue(fixed))
        editing = true
        notice = getApplication<Application>().getString(R.string.text_repaired)
    }

    fun updateDraft(value: TextFieldValue) {
        if (value.text != draft.text) {
            history.record(draft, value, SystemClock.elapsedRealtime())
            historyMoved()
        }
        draft = value
    }

    /** "Done": leaves the editor, asking first when there are unsaved changes. */
    fun finishEditing() {
        if (dirty) pendingLeave = PendingLeave.StopEditing else editing = false
    }

    /** Back or the arrow: closes the file, asking first when there are unsaved changes. */
    fun requestClose() {
        if (dirty) pendingLeave = PendingLeave.Close else close()
    }

    /**
     * Why "Save" cannot write over the opened file, in one line (null when it can): a copy in the
     * app's cache (an archive entry), or bytes that would not be written back the same.
     */
    val inPlaceBlock: String?
        get() {
            val s = state ?: return null
            val app = getApplication<Application>()
            return when {
                ArchiveFiles.isCacheCopy(app, s.uri) -> app.getString(R.string.save_blocked_copy)
                !s.encoding.exact -> app.getString(R.string.text_blocked_inexact, s.encoding.label)
                else -> null
            }
        }

    /** The encoding "Save as" writes in: the file's own when the app has it, else UTF-8. */
    fun saveAsEncoding(): TextEncoding {
        val s = state ?: return TextEncoding.UTF8
        return TextEncoding.entries.firstOrNull { it.matches(s.encoding) } ?: TextEncoding.UTF8
    }

    /** "Save" when it cannot write over the file: says why (a toast) before "Save as" opens. */
    fun explainSaveAs() {
        inPlaceBlock?.let { notice = it }
    }

    /** What to do once a "Save as" chosen in the unsaved-changes question is written. */
    private var afterSaveAs: PendingLeave? = null

    /** "Save as" in the unsaved-changes question: the leave waits for the new file to be written. */
    fun leaveBySaveAs() {
        afterSaveAs = pendingLeave
        pendingLeave = null
    }

    /** The system's "Save as" was cancelled: stay. */
    fun saveAsCancelled() {
        afterSaveAs = null
    }

    /** The answer to "save the changes?": save, discard, or (null) stay. */
    fun answerLeave(save: Boolean?) {
        val leave = pendingLeave ?: return
        pendingLeave = null
        when (save) {
            null -> Unit
            true -> save(then = leave)
            false -> {
                // Thrown away on purpose: no copy to offer next time.
                state?.uri?.let(::clearCopyAfterSave)
                editing = false
                if (leave == PendingLeave.Close) close()
            }
        }
    }

    /**
     * Writes the draft over the file it came from, in its own encoding, byte order mark and line
     * ends ("wt": the whole file is replaced), so other programs (Notepad, old Turkish software
     * reading Windows-1254) read it as before. A letter that encoding cannot store stops the save
     * with a note pointing to "Save with another encoding" (UTF-8); a file whose bytes would not
     * come back the same is not written over at all. Files unpacked from an archive live in the
     * cache only, so they are not saved in place.
     */
    fun save(then: PendingLeave? = null, onSaved: () -> Unit = {}) {
        val s = state ?: return
        val app = getApplication<Application>()
        android.util.Log.i(LOG_TAG, "save requested (${s.encoding}, crlf=${s.crlf}, dirty=$dirty)")
        if (ArchiveFiles.isCacheCopy(app, s.uri)) {
            android.util.Log.i(LOG_TAG, "save refused: a cache copy (${s.uri})")
            notice = app.getString(R.string.text_save_in_archive)
            return
        }
        if (!s.encoding.exact) {
            notice = app.getString(R.string.text_save_inexact, s.encoding.label)
            android.util.Log.i(LOG_TAG, "save refused: not exact (${s.encoding})")
            return
        }
        val text = draft.text
        busy = true
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    android.util.Log.i(LOG_TAG, "save: encoding ${text.length} chars")
                    val bytes = encodeInPlace(withLineEnds(text, s.crlf), s.encoding)
                    android.util.Log.i(LOG_TAG, "save: writing ${bytes.size} bytes to ${s.uri}")
                    // The whole file ("wt"), its original kept first (see SafeSave).
                    SafeSave.write(app, s.uri, s.fileName, bytes)
                    android.util.Log.i(LOG_TAG, "save: written")
                    stateFor(s.uri, s.fileName, text, s.encoding, truncated = false, crlf = s.crlf)
                }
            }
            busy = false
            result.fold(
                onSuccess = {
                    android.util.Log.i(LOG_TAG, "save written")
                    state = it
                    // Typing goes on while saving: the copy goes only when the file holds the draft.
                    if (draft.text == text) clearCopyAfterSave(it.uri)
                    notice = app.getString(R.string.saved)
                    when (then) {
                        PendingLeave.Close -> close()
                        PendingLeave.StopEditing -> editing = false
                        null -> Unit
                    }
                    onSaved()
                },
                onFailure = {
                    notice = saveProblem(it)
                    android.util.Log.w(LOG_TAG, "save failed (${s.encoding})", it)
                },
            )
        }
    }

    /** Writes the current text (the draft while editing) into the new file [uri] in [encoding]. */
    fun saveAs(uri: Uri, encoding: TextEncoding) {
        val s = state ?: return
        val app = getApplication<Application>()
        val text = if (editing) draft.text else s.text
        val then = afterSaveAs
        afterSaveAs = null
        busy = true
        viewModelScope.launch {
            // A file shown cut short is never written over with the cut text, whatever address
            // "Save as" returns for it.
            val overCut = s.truncated && withContext(Dispatchers.IO) { FileOps.sameFile(app, uri, s.uri) }
            if (overCut) {
                busy = false
                notice = app.getString(R.string.save_over_incomplete)
                return@launch
            }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = encoding.encode(withLineEnds(text, s.crlf))
                    val name = runCatching { FileInfo.of(app.contentResolver, uri).name }.getOrDefault(s.fileName)
                    SafeSave.write(app, uri, name, bytes)
                }
            }
            busy = false
            notice = result.fold(onSuccess = { app.getString(R.string.saved) }, onFailure = ::saveProblem)
            // The edits are safe in the new file: the opened one's copy goes, unless typing went on.
            if (result.isSuccess && state === s && (!editing || draft.text == text)) clearCopyAfterSave(s.uri)
            // Leaving only once the text is safely in the new file (a failure stays, with the reason).
            if (result.isSuccess && state === s) {
                when (then) {
                    PendingLeave.Close -> close()
                    PendingLeave.StopEditing -> editing = false
                    null -> Unit
                }
            }
        }
    }

    /**
     * Converts the current text to [format] (PDF, DOCX, HTML…) with the WordCraft engine, which
     * reads each line as a paragraph laid out on [setup]'s pages, and writes it into the new file [uri].
     */
    fun exportTo(uri: Uri, format: ExportFormat, setup: TextPageSetup) {
        val s = state ?: return
        val app = getApplication<Application>()
        val text = if (editing) draft.text else s.text
        busy = true
        viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            val result = withContext(converter) {
                runCatching {
                    val page = TextPage(setup.paper.widthPt, setup.paper.heightPt, setup.landscape, setup.marginPt, setup.font.family, setup.sizePt)
                    val bytes = WordDocument.fromText(text.toByteArray(), page).use { it.export(convertedName(s.fileName, format.ext)) }
                    app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("cannot write")
                }
            }
            busy = false
            if (result.isSuccess) Diagnostics.record("TEXT → ${format.ext}", started)
            result.fold(
                onSuccess = { savedFile = SavedFile.at(app, uri, convertedName(s.fileName, format.ext), format.mime) },
                onFailure = { notice = saveProblem(it) },
            )
        }
    }

    /** [text] in the file's own encoding (native encoder); a letter it lacks is [UnencodableText]. */
    private fun encodeInPlace(text: String, encoding: FileEncoding): ByteArray =
        try {
            encodeTextFile(text, encoding.name, encoding.bom)
        } catch (e: MoException.Unencodable) {
            throw UnencodableText(encoding.label, e.message)
        }

    private fun saveProblem(e: Throwable): String {
        val app = getApplication<Application>()
        return when (e) {
            is UnencodableText -> app.getString(R.string.text_unencodable, e.char ?: "?", e.encoding)
            else -> SafeSave.failedText(app, e)
        }
    }

    fun consumeNotice() {
        notice = null
    }

    /** The converted copy just written, offered to be opened or shared ([SavedFileOffer]). */
    var savedFile by mutableStateOf<SavedFile?>(null)
        private set

    fun dismissSaved() {
        savedFile = null
    }

    fun close() {
        opening?.cancel()
        loading = false
        savedFile = null
        editing = false
        recoveryOffer = null
        lastCopyAt = 0L
        copiedText = null
        pendingLeave = null
        afterSaveAs = null
        state = null
        query = ""
        matches = emptyList()
    }

    fun consumeError() {
        error = null
    }

    /** Finds [text]; the first place on line [from] (the one being read) or after it is shown first, else the first of all. */
    fun search(text: String, from: Int = 0) {
        query = text
        searchJob?.cancel()
        val s = state ?: return
        val needle = text.searchFold()
        if (needle.isEmpty()) {
            matches = emptyList()
            return
        }
        searchJob = viewModelScope.launch {
            matches = withContext(Dispatchers.Default) {
                val out = ArrayList<TextMatch>()
                for ((i, line) in s.folded.withIndex()) {
                    var at = line.indexOf(needle)
                    while (at >= 0 && out.size < MAX_MATCHES) {
                        out += TextMatch(i, at, at + needle.length)
                        at = line.indexOf(needle, at + needle.length)
                    }
                    if (out.size >= MAX_MATCHES) break
                }
                out
            }
            currentMatch = matches.indexOfFirst { it.line >= from }.coerceAtLeast(0)
        }
    }

    fun nextMatch(step: Int) {
        if (matches.isEmpty()) return
        currentMatch = Math.floorMod(currentMatch + step, matches.size)
    }

    /** One engine document at a time for conversions (engine calls stay on one thread). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val converter = Dispatchers.IO.limitedParallelism(1)

    companion object {
        /** Reading positions are written one at a time, and to the end even as the screen closes. */
        @OptIn(ExperimentalCoroutinesApi::class)
        private val positions = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** Bigger files show their beginning; a phone screen cannot page through more anyway. */
        const val MAX_BYTES = 16 * 1024 * 1024
        /** The on-screen editor stays responsive up to about this many characters. */
        const val MAX_EDIT_CHARS = 300_000
        private const val MAX_MATCHES = 10_000
        /** Logcat tag for save refusals and failures (the emulator smoke test prints these lines). */
        private const val LOG_TAG = "BadoText"
    }
}

/** Very long lines (minified JSON) are cut into slices of this many characters, so each fits a list row. */
internal const val LINE_SLICE = 2_000

/** Where line [index] of [lines] (as [splitLines] cut them) starts in the text. */
internal fun offsetOfLine(lines: List<TextLine>, index: Int): Int {
    var at = 0
    for (i in 0 until index.coerceIn(0, lines.size)) {
        at += lines[i].text.length
        // A slice of a very long line goes straight on in the next one.
        if (lines.getOrNull(i + 1)?.continued != true) at++
    }
    return at
}

internal fun splitLines(text: String): List<TextLine> {
    val out = ArrayList<TextLine>()
    var number = 0
    for (raw in text.split('\n')) {
        number++
        val line = raw.removeSuffix("\r")
        if (line.length <= LINE_SLICE) {
            out += TextLine(number, line, false)
        } else {
            for (start in line.indices step LINE_SLICE) {
                out += TextLine(number, line.substring(start, minOf(start + LINE_SLICE, line.length)), start > 0)
            }
        }
    }
    // A final newline does not start another line.
    if (out.size > 1 && out.last().text.isEmpty() && !out.last().continued) out.removeAt(out.lastIndex)
    return out
}
