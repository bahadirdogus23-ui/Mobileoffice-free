package org.mobileofficefree.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.MoException

/** Logcat tag of the Word and slide saves (requested, refused, written, failed); the emulator smoke test prints these lines. */
internal const val SAVE_LOG_TAG = "BadoSave"

/** One rectangle of search match [index] on page [page], in page points. */
data class FoundRect(val index: Int, val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

data class PagedUiState(
    val uri: Uri,
    val fileName: String,
    /** Page sizes in points. */
    val pages: List<Pair<Float, Float>>,
    /** Counts edits, so pages are drawn again after one even when their sizes stay the same. */
    val edits: Int = 0,
)

/**
 * A document shown as pages one under another (Word, PDF). Subclasses open the file and draw one
 * page; this class keeps the bitmap cache, the reading progress and the single engine thread.
 */
abstract class PagedViewModel(app: Application, private val kind: DocumentKind) : AndroidViewModel(app) {

    /** Engines and PdfRenderer are not thread-safe: every call to them runs on this thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    protected val engine: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val recents = RecentFiles(app)

    /** Stable across edits, different even when the same URI is closed and reopened. */
    @Volatile protected var documentSession = 0L
        private set

    var state by mutableStateOf<PagedUiState?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /**
     * Rendered pages by index. After a zoom or a night-mode change a page keeps showing its old
     * picture until the new one is ready, so nothing flashes white. Bitmaps leave memory via [cache].
     */
    private val shown = mutableStateMapOf<Int, Bitmap>()
    /** Pages in [shown] drawn for the current width and colours. */
    private val fresh = HashSet<Int>()
    /**
     * Pages asked for and not drawn yet; one that leaves the screen meanwhile is taken out again
     * ([pageHidden]). Read on [engine] too, just before a page is drawn.
     */
    private val pending: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var renderWidth = 0
    /** Bumped whenever what a page should look like changes; renders for an older one are dropped. */
    @Volatile private var generation = 0

    private var renderNight = false
    /** When the open document was ready, until its first page is drawn (for [Diagnostics]). */
    @Volatile private var firstPageFrom = 0L

    /** Pages can be rotated, deleted, combined… (the PDF viewer). */
    open val canEditPages: Boolean = false

    /** Edits not yet written to a file; closing asks first. */
    open val hasUnsavedChanges: Boolean get() = false

    var askClose by mutableStateOf(false)
        private set

    protected open val canRequestClose: Boolean get() = true

    /** The page the document opens at, from 0: where it was left the last time (see [RecentFiles]). Set before [state]. */
    var startPage = 0
        private set

    /** A new file just written from this document, offered to be opened or shared ([SavedFileOffer]). */
    var savedFile by mutableStateOf<SavedFile?>(null)
        private set

    protected fun offerSaved(file: SavedFile) {
        savedFile = file
    }

    fun dismissSaved() {
        savedFile = null
    }

    /** Back or the arrow: closes, asking first when there are unsaved edits. */
    fun requestClose() {
        if (!canRequestClose) return
        if (hasUnsavedChanges) askClose = true else close()
    }

    /** The answer to "save the changes?": true closes (discarding), null stays. */
    fun answerClose(discard: Boolean?) {
        askClose = false
        if (discard == true) {
            // Thrown away on purpose: no copy to offer next time.
            state?.uri?.let(recovery::clear)
            close()
        }
    }

    // Auto-recovery: unsaved edits are copied every so often (see RecoveryStore).
    private val recovery = RecoveryStore(app)

    /** A recovery copy left behind for the opened file: offered back once it opens. */
    var recoveryOffer by mutableStateOf<RecoveryStore.Copy?>(null)
        private set

    /** The document as a file for recovery: its name (whose extension says the format) and content; null when it cannot be. */
    protected open fun recoveryFile(): Pair<String, FileBytes>? = null

    /** Opens the recovery copy [file] (a document named [name]) in place of the open one; returns its pages. */
    protected open fun restoreFrom(name: String, file: File): List<Pair<Float, Float>> = error("cannot recover")

    /** When the unsaved edits are copied. */
    private val pace = RecoveryPace()

    /** Counts the changes to the document: another number means changes the last recovery copy does not hold. */
    private var changes = 0L

    /** The document changed in a way its pages do not show (a password). Call on the main thread. */
    protected fun changed() {
        changes++
    }

    private suspend fun copyForRecovery() {
        val uri = state?.uri ?: return
        val session = documentSession
        if (loading || !hasUnsavedChanges || pace.holds(changes)) return
        // Counted on this thread after the engine made them: the copy may hold later ones, never fewer.
        val held = changes
        fun wanted() = !loading && session == documentSession && hasUnsavedChanges
        val started = SystemClock.elapsedRealtime()
        val made = withContext(engine) {
            // A load, save or close may have completed while this job waited for the engine.
            if (!wanted()) return@withContext null
            runCatching {
                Measurements.time("${kind.label()}: kurtarma kopyası") {
                    val (name, file) = recoveryFile() ?: return@time false
                    file.use { if (wanted()) recovery.write(uri, name, it) }
                    true
                }
            }.onFailure { android.util.Log.w(RECOVERY_LOG_TAG, "copy failed", it) }.getOrDefault(false)
        }
        if (session != documentSession) return
        // Saved, or its changes thrown away, while the copy was being written: none to offer.
        if (!hasUnsavedChanges) recovery.clear(uri) else if (made != null) pace.tried(held, made, SystemClock.elapsedRealtime(), SystemClock.elapsedRealtime() - started)
    }

    private val copyNow: () -> kotlinx.coroutines.Job = { viewModelScope.launch { copyForRecovery() } }

    init {
        RecoveryHub.register(copyNow)
        viewModelScope.launch {
            while (true) {
                delay(RECOVERY_FIRST_MS)
                if (!hasUnsavedChanges) pace.reset() else if (pace.due(changes, SystemClock.elapsedRealtime())) copyForRecovery()
            }
        }
    }


    /** Takes the recovery copy back: the document as it was when last copied. */
    fun restoreRecovery() {
        val copy = recoveryOffer ?: return
        val uri = state?.uri
        recoveryOffer = null
        viewModelScope.launch {
            val result = withContext(engine) { runCatching { restoreFrom(copy.name, copy.file) } }
            if (uri != null && result.exceptionOrNull()?.let { asksPassword(uri, it) } == true) {
                // Its password was put on after the file was opened, and the app ended before the save.
                lockedCopy = copy
                return@launch
            }
            val pages = result.getOrNull()
            uri?.let { recovery.note(it, if (pages != null) "copy restored" else "copy could not be restored") }
            if (pages != null) pagesChanged(pages) else tell(getApplication<Application>().getString(R.string.recovery_failed))
        }
    }

    /** Throws the recovery copy away (the person chose the file as it is). */
    fun discardRecovery() {
        recoveryOffer = null
        state?.uri?.let {
            recovery.note(it, "copy discarded")
            recovery.clear(it)
        }
    }

    /** After a save: the recovery copy is not needed any more. Call on the main thread. */
    protected fun savedCleanly() {
        state?.uri?.let(recovery::clear)
    }

    /**
     * After "Save as" wrote the whole document into the new file [uri] named [name] (in a format
     * the next "Save" writes over): the session goes on in it, as in Office. Call on the main thread.
     */
    protected fun continueIn(uri: Uri, name: String, size: Long) {
        state = state?.copy(uri = uri, fileName = name)
        viewModelScope.launch(Dispatchers.IO) { recents.remember(uri, name, kind, size) }
    }

    /** After an edit changed the pages: show the new ones. Call on the main thread. */
    protected fun pagesChanged(pages: List<Pair<Float, Float>>) {
        changes++
        state = state?.copy(pages = pages)
        clearPages()
        clearSearch()
    }

    /**
     * After a small edit (typing): the new page sizes; every page is drawn again but keeps its old
     * picture until the new one is ready, so the screen does not flash. Call on the main thread.
     */
    protected fun pagesEdited(pages: List<Pair<Float, Float>>, only: Int? = null) {
        val s = state ?: return
        changes++
        state = s.copy(pages = pages, edits = s.edits + 1)
        // Read only while TalkBack is on; then the page text follows once typing pauses.
        textEdits++
        if (only != null && pages == s.pages) {
            // One page changed (an object moved on a slide): only it is drawn again.
            fresh.remove(only)
            thumbCache.remove(only)
            thumbs.remove(only)
            return
        }
        invalidate()
        clearThumbnails()
        shown.keys.filter { it >= pages.size }.forEach { shown.remove(it) }
    }

    protected fun tell(text: String) {
        notice = text
    }

    /** Whether [renderPage] draws night pages itself (true) or the screen should invert its colours. */
    open val drawsNight: Boolean = false

    /** Whether printing sends the file itself (a PDF) rather than pages drawn by [renderPage]. */
    open val printsOriginal: Boolean = false
    /** Memory for page pictures. Since Android 8 bitmaps live outside the Java heap, so this follows the phone's RAM. */
    protected val cacheBudget: Int = cacheBytes(app)

    /**
     * The largest one page picture may be: a sixth of [cacheBudget], so the pages on screen always
     * fit together. (When they did not, they pushed each other out and the screen flickered.)
     */
    val maxPageBytes: Long get() = cacheBudget / 6L

    private val cache = object : LruCache<Int, Bitmap>(cacheBudget) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int, old: Bitmap, new: Bitmap?) {
            if (evicted) {
                shown.remove(key)
                fresh.remove(key)
            }
        }
    }

    /** Whether [findText] can search this kind of document (on this Android version). */
    open val searchable: Boolean = false

    /** Every place [query] appears, at most a couple of thousand matches. Runs on [engine]. */
    protected open fun findText(query: String): List<FoundRect> = emptyList()

    var query by mutableStateOf("")
        private set
    var found by mutableStateOf<List<FoundRect>>(emptyList())
        private set
    var matchCount by mutableIntStateOf(0)
        private set
    var currentMatch by mutableIntStateOf(0)
        private set
    var searching by mutableStateOf(false)
        private set
    private var searchJob: Job? = null

    /**
     * Searches as the person types, a moment after they stop. The first place found on page [from]
     * (the one being read) or after it is shown first, else the document's first.
     */
    fun search(text: String, from: Int = 0) {
        query = text
        searchJob?.cancel()
        if (text.isBlank()) {
            clearSearch(keepQuery = true)
            return
        }
        searchJob = viewModelScope.launch {
            delay(300)
            searching = true
            val hits = withContext(engine) { runCatching { findText(text.trim()) }.getOrDefault(emptyList()) }
            found = hits
            matchCount = (hits.maxOfOrNull { it.index } ?: -1) + 1
            currentMatch = hits.firstOrNull { it.page >= from }?.index ?: 0
            searching = false
        }
    }

    /**
     * Words to look for once the document is shown: it was opened from a search inside files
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

    fun nextMatch(step: Int) {
        if (matchCount == 0) return
        currentMatch = Math.floorMod(currentMatch + step, matchCount)
    }

    private fun clearSearch(keepQuery: Boolean = false) {
        searchJob?.cancel()
        if (!keepQuery) query = ""
        found = emptyList()
        matchCount = 0
        currentMatch = 0
        searching = false
    }

    /** What this document can be converted to ("Dönüştür"); empty hides the button. */
    open val exportFormats: List<ExportFormat> = emptyList()

    /** The document in format [ext]. Runs on [engine]. */
    protected open fun export(ext: String, name: String): FileBytes = error("cannot convert")

    /** A large file being written: the screen shows a moving line while [SlowWork.on]. */
    val slowWork = SlowWork(viewModelScope)

    /** One-off messages for the person (saved, failed). */
    var notice by mutableStateOf<String?>(null)
        private set

    fun consumeNotice() {
        notice = null
    }

    /** Writes the document converted to [format] into the new file [uri]; the original is not touched. */
    fun exportTo(uri: Uri, format: ExportFormat) {
        val app = getApplication<Application>()
        val name = state?.fileName ?: return
        viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            val result = slowWork.showing {
                withContext(engine) {
                    runCatching {
                        export(format.ext, convertedName(name, format.ext)).use { file ->
                            // "wt" truncates: without it some providers leave an old file's tail behind.
                            app.contentResolver.openOutputStream(uri, "wt")?.use(file::writeTo) ?: error("cannot write")
                        }
                    }
                }
            }
            if (result.isSuccess) Diagnostics.record("${kind.name} → ${format.ext}", started)
            result.fold(
                onSuccess = { offerSaved(SavedFile.at(app, uri, convertedName(name, format.ext), format.mime)) },
                onFailure = { notice = app.getString(R.string.save_failed, saveProblem(app, it)) },
            )
        }
    }

    /** Whether [pageTexts] gives text to read aloud. */
    open val canReadAloud: Boolean = false

    /** The text starting on each page. Runs on [engine]. */
    protected open fun pageTexts(): List<String> = emptyList()

    /**
     * The text on page [index] alone, for a screen reader; null when this engine only gives every
     * page's text at once ([pageTexts]). Runs on [engine].
     */
    protected open fun pageText(index: Int): String? = null

    /**
     * Grows whenever the pages themselves change (another document, pages moved, deleted or
     * rebuilt): page texts read for a screen reader before it are stale, and read again at once.
     */
    var textVersion by mutableIntStateOf(0)
        private set

    /**
     * Grows with every small edit (each keystroke): page texts read before it are stale too, but
     * a screen reader reads them again only once typing pauses ([accessiblePageText] `afterEdit`).
     */
    var textEdits by mutableIntStateOf(0)
        private set

    /** Page texts for a screen reader, most recently used last; touched only on [engine]. */
    private val accessibleTexts = object : java.util.LinkedHashMap<Int, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>?): Boolean = size > ACCESSIBLE_PAGES
    }
    /** The [textVersion] and [textEdits] [accessibleTexts] were read at. */
    private var accessibleVersion = -1
    private var accessibleEdits = -1

    /**
     * Page [index]'s text for a screen reader (cut to [ACCESSIBLE_CHARS]), read on [engine] and
     * kept for a few pages; "" when the page has none. [version] and [edits] are the [textVersion]
     * and [textEdits] it is asked at: texts kept from before either are dropped. [afterEdit] (the
     * page's text was already read before the latest edit) first waits [ACCESSIBLE_SETTLE_MS], so
     * a caller cancelled by the next keystroke reads nothing while the person types.
     * Asked only while TalkBack is on.
     */
    suspend fun accessiblePageText(index: Int, version: Int, edits: Int, afterEdit: Boolean): String {
        if (afterEdit) delay(ACCESSIBLE_SETTLE_MS)
        return readAccessiblePageText(index, version, edits)
    }

    private suspend fun readAccessiblePageText(index: Int, version: Int, edits: Int): String = withContext(engine) {
        if (accessibleVersion != version || accessibleEdits != edits) {
            accessibleTexts.clear()
            accessibleVersion = version
            accessibleEdits = edits
        }
        accessibleTexts[index]?.let { return@withContext it }
        fun clip(t: String) = t.trim().let { if (it.length > ACCESSIBLE_CHARS) it.take(ACCESSIBLE_CHARS) + "…" else it }
        // A page the engine cannot read counts as one without text (not as "ask for all pages").
        val one = runCatching { pageText(index) }.getOrDefault("")
        if (one != null) {
            clip(one).also { accessibleTexts[index] = it }
        } else {
            // An engine that gives every page's text at once: keep the pages around this one too.
            val all = runCatching { pageTexts() }.getOrDefault(emptyList())
            val near = (index - ACCESSIBLE_PAGES / 2).coerceAtLeast(0)..(index + ACCESSIBLE_PAGES / 2 - 1)
            for (p in near) all.getOrNull(p)?.let { accessibleTexts[p] = clip(it) }
            accessibleTexts[index] ?: ""
        }
    }

    /** The page being read aloud, or -1 when not reading. */
    var readingPage by mutableIntStateOf(-1)
        private set
    var readAloudProblem by mutableStateOf<ReadAloud.Problem?>(null)
        private set
    private var voice: ReadAloud? = null

    /** The document's text page by page, for the reflowing text view (empty while it loads). */
    suspend fun textPages(): List<String> = withContext(engine) { runCatching { pageTexts() }.getOrDefault(emptyList()) }

    fun startReading(fromPage: Int) {
        readAloudProblem = null
        readingPage = fromPage
        val v = voice ?: ReadAloud(
            getApplication<Application>(),
            onPage = { readingPage = it },
            onDone = { readingPage = -1 },
            onProblem = {
                readAloudProblem = it
                readingPage = -1
            },
        ).also { voice = it }
        viewModelScope.launch {
            val texts = withContext(engine) { runCatching { pageTexts() }.getOrDefault(emptyList()) }
            if (readingPage >= 0) v.speak(texts, fromPage)
        }
    }

    fun stopReading() {
        voice?.stop()
        readingPage = -1
    }

    fun dismissReadAloudProblem() {
        readAloudProblem = null
    }

    /** Something to tell the person once the document is open (an unverified e-signature…). Runs on [engine]. */
    protected open fun openedNotice(): String? = null

    /** The file [info] was opened (after [load]); for what is kept per file. Runs on [engine]; must not throw. */
    protected open fun loaded(info: FileInfo) {}

    /** Opens [uri] (named [name], [size] bytes; -1: not known) and returns its page sizes in points. Runs on [engine]. */
    protected abstract fun load(uri: Uri, name: String, size: Long): List<Pair<Float, Float>>

    /** Draws page [index] [widthPx] pixels wide, dark for [night] (only asked when [drawsNight]). Runs on [engine]. */
    protected abstract fun renderPage(index: Int, widthPx: Int, night: Boolean): Bitmap?

    /** Releases the open document. Runs on [engine]. */
    protected abstract fun release()

    fun open(uri: Uri) = open(uri, anyway = false)

    /** A document held back because opening it probably needs more memory than is free; the person decides. */
    var memoryWarning by mutableStateOf<MemoryWarning?>(null)
        private set

    /** "Open anyway": the unsaved edits of the other documents are copied for recovery first. */
    fun openAnyway() {
        val uri = memoryWarning?.uri ?: return
        memoryWarning = null
        loading = true
        val find = pendingFind
        val session = documentSession
        viewModelScope.launch {
            RecoveryHub.copyAllAndWait(OpenMemory.RECOVERY_WAIT_MS)
            // Given up meanwhile ("Cancel").
            if (session != documentSession) return@launch
            open(uri, anyway = true)
            find?.let(::requestFind)
        }
    }

    /** "Cancel": not opened. */
    fun cancelMemoryWarning() {
        memoryWarning = null
    }

    private fun open(uri: Uri, anyway: Boolean) {
        val session = ++documentSession
        pendingFind = null
        memoryWarning = null
        pace.reset()
        val resolver = getApplication<Application>().contentResolver
        loading = true
        val started = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val result = withContext(engine) {
                if (session != documentSession) return@withContext null
                runCatching {
                    release()
                    val info = FileInfo.of(resolver, uri)
                    if (!anyway) OpenMemory.check(getApplication(), uri, kind, info)
                    val pages = load(uri, info.typedName, info.size)
                    loaded(info)
                    Diagnostics.record("${kind.name} ${info.typedName.substringAfterLast('.')} açma (${pages.size} sayfa, ${sizeLabel(info.size)})", started)
                    firstPageFrom = SystemClock.elapsedRealtime()
                    val left = recents.pageOf(uri).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                    recents.remember(uri, info.name, kind, info.size)
                    Triple(PagedUiState(uri, info.name, pages), openedNotice(), left)
                }
            }
            if (session != documentSession) return@launch
            val completed = result ?: return@launch
            loading = false
            clearPages()
            clearSearch()
            completed.fold(
                onSuccess = { (opened, note, left) ->
                    startPage = left
                    state = opened
                    notice = note
                    recoveryOffer = recovery.find(uri)
                },
                onFailure = {
                    when {
                        it is NeedsMemory -> memoryWarning = it.warning
                        !asksPassword(uri, it) -> error = openProblem(getApplication(), it)
                    }
                },
            )
        }
    }

    // --- Files with a password (PDF, Word, PowerPoint) ----------------------------------------

    /** A file waiting for its password, and whether the last one tried was wrong. */
    var locked by mutableStateOf<Uri?>(null)
        private set
    var wrongPassword by mutableStateOf(false)
        private set

    /** What [unlock] was given, for the next [load]. */
    @Volatile private var password: String? = null

    /** The password to try, once: a later [open] of another file does not get it. */
    protected fun takePassword(): String? = password.also { password = null }

    /**
     * The password the document asks for as it would be saved now (the one it opened with, or the
     * one [protect] set), so a recovery copy, which the engine saves locked the same way, can be
     * opened again. Memory only, never written anywhere. Engine thread only.
     */
    protected var filePassword: String? = null

    /** The file (as it would be saved) asks for a password. */
    var isProtected by mutableStateOf(false)
        protected set

    /** Whether a password can be put on the file, or taken off it. */
    open val canProtect: Boolean get() = false

    /** Asks [pass] for opening the saved file. */
    open fun protect(pass: String) = Unit

    /** The saved file opens without a password. */
    open fun unprotect() = Unit

    /** The recovery copy the password is asked for, when it is not for the file itself. */
    private var lockedCopy: RecoveryStore.Copy? = null

    /** Tries [locked] again with [pass]. */
    fun unlock(pass: String) {
        val uri = locked ?: return
        locked = null
        lockedCopy?.let {
            lockedCopy = null
            recoveryOffer = it
            viewModelScope.launch(engine) { filePassword = pass }
            restoreRecovery()
            return
        }
        password = pass
        // Words from a search inside files still wait for the unlocked document.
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

    /** A failed [open] that a password answers; true when it is asked for. */
    private fun asksPassword(uri: Uri, e: Throwable): Boolean {
        if (e !is MoException.NeedsPassword && e !is MoException.WrongPassword) return false
        wrongPassword = e is MoException.WrongPassword
        locked = uri
        return true
    }

    /** "Cancel" while the document opens: what the engine is still reading is let go once it is read. */
    fun cancelOpen() {
        if (loading) close()
    }

    fun close() {
        documentSession++
        loading = false
        savedFile = null
        pace.reset()
        stopReading()
        state = null
        clearSearch()
        clearPages()
        viewModelScope.launch(engine) { release() }
    }

    fun consumeError() {
        error = null
    }

    /**
     * Remembers the page [opened] is read at, from 0: it opens there the next time, and the home
     * screen shows how far that is.
     */
    fun reportPosition(opened: PagedUiState, firstVisible: Int) {
        val pct = ((firstVisible + 1) * 100) / opened.pages.size.coerceAtLeast(1)
        positions.launch { runCatching { recents.setPosition(opened.uri, firstVisible, pct) } }
    }

    /** Page [index] left the screen: if the engine has not come to drawing it yet, it is not drawn. */
    fun pageHidden(index: Int) {
        pending.remove(index)
    }

    /**
     * The picture for page [index]: drawn [widthPx] wide (dark for [night], if this engine draws
     * night pages) if ready, else an older picture of it, or null, while the new one is drawn.
     */
    fun page(index: Int, widthPx: Int, night: Boolean): Bitmap? {
        if (widthPx <= 0) return null
        val dark = night && drawsNight
        if (widthPx != renderWidth || dark != renderNight) {
            renderWidth = widthPx
            renderNight = dark
            invalidate()
        }
        if (index in fresh) return shown[index]
        if (pending.add(index)) {
            val gen = generation
            viewModelScope.launch {
                var skipped = false
                val bmp = withContext(engine) {
                    // Scrolled past, or wanted at another size by now, while the engine was busy with
                    // other pages: a long document flung through shows the page it stops at at once.
                    if (gen != generation || index !in pending) {
                        skipped = true
                        return@withContext null
                    }
                    runCatching { Measurements.time("${kind.label()}: sayfa çizimi (${widthBucket(widthPx)})") { renderPage(index, widthPx, dark) } }.getOrNull()
                }
                // A skipped page may have been asked for again meanwhile: that request stands.
                if (skipped || gen != generation) return@launch
                pending.remove(index)
                if (bmp != null) {
                    if (firstPageFrom != 0L) {
                        Diagnostics.record("${kind.name} ilk sayfa ${bmp.width}px", firstPageFrom)
                        firstPageFrom = 0L
                    }
                    cache.put(index, bmp)
                    shown[index] = bmp
                    fresh += index
                }
            }
        }
        return shown[index]
    }

    /** Page [index] drawn [widthPx] wide in normal colours, for printing; the caller owns the bitmap. */
    suspend fun renderForPrint(index: Int, widthPx: Int): Bitmap? = withContext(engine) { renderPage(index, widthPx, false) }

    /** Small page pictures for the "Pages" panel, kept apart from the full-size ones. */
    private val thumbs = mutableStateMapOf<Int, Bitmap>()
    private val thumbsPending = HashSet<Int>()
    private val thumbCache = object : LruCache<Int, Bitmap>(THUMB_CACHE_BYTES) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int, old: Bitmap, new: Bitmap?) {
            if (evicted) thumbs.remove(key)
        }
    }

    /** Page [index] [THUMB_WIDTH] pixels wide if drawn; otherwise starts drawing it and returns null. */
    fun thumbnail(index: Int): Bitmap? {
        thumbs[index]?.let { return it }
        if (thumbsPending.add(index)) {
            val doc = state?.uri
            viewModelScope.launch {
                val bmp = withContext(engine) { runCatching { Measurements.time("${kind.label()}: küçük resim") { renderPage(index, THUMB_WIDTH, false) } }.getOrNull() }
                thumbsPending.remove(index)
                if (bmp != null && doc == state?.uri) {
                    thumbCache.put(index, bmp)
                    thumbs[index] = bmp
                }
            }
        }
        return null
    }

    private fun clearThumbnails() {
        thumbCache.evictAll()
        thumbs.clear()
        thumbsPending.clear()
    }

    /** Marks every page out of date; their old pictures stay until the new ones arrive. */
    private fun invalidate() {
        generation++
        fresh.clear()
        pending.clear()
    }

    private fun clearPages() {
        textVersion++
        invalidate()
        clearThumbnails()
        cache.evictAll()
        shown.clear()
    }

    override fun onCleared() {
        RecoveryHub.unregister(copyNow)
        voice?.shutdown()
        // The engine thread may be busy; release on it so a render in progress finishes first.
        // viewModelScope is already cancelled here, so this runs in a scope of its own.
        CoroutineScope(engine).launch { release() }
    }

    /** Picture widths grouped for the measurements: about a phone's width, zoomed, very zoomed. */
    private fun widthBucket(px: Int): String = when {
        px <= 1200 -> "≤1200 px"
        px <= 2400 -> "≤2400 px"
        else -> ">2400 px"
    }

    private companion object {
        /** Reading positions are written one at a time, and to the end even as the screen closes. */
        @OptIn(ExperimentalCoroutinesApi::class)
        val positions = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        const val THUMB_WIDTH = 240
        const val THUMB_CACHE_BYTES = 24 shl 20
        /** Pages whose text a screen reader keeps at hand. */
        const val ACCESSIBLE_PAGES = 24
        /** A page's text for a screen reader is cut here (a dense page has ~4000 characters). */
        const val ACCESSIBLE_CHARS = 12_000
        /** After an edit, a page's text is read again only once typing has paused this long. */
        const val ACCESSIBLE_SETTLE_MS = 700L
    }
}

/**
 * Memory for pictures to draw again (pages, slides, the photos on a sheet): a 24th of the phone's
 * RAM, between 48 and 256 MB. On an 11 GB phone a twelfth (384 MB) pushed the app to 470 MB while
 * scrolling a long PDF, more than reading needs.
 */
internal fun cacheBytes(app: Application): Int {
    val am = app.getSystemService(android.app.ActivityManager::class.java)
    val ram = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem
    return (ram / 24).coerceIn(48L shl 20, 256L shl 20).toInt()
}

internal fun sizeLabel(bytes: Long) = if (bytes < 0) "?" else "%.1f MB".format(java.util.Locale.ROOT, bytes / (1024.0 * 1024.0))
