package org.mobileofficefree.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import org.mobileofficefree.engine.FormFieldKind
import org.mobileofficefree.engine.MoException
import org.mobileofficefree.engine.PdfDocument
import org.mobileofficefree.engine.TextLook
import org.mobileofficefree.engine.TypedText
import org.mobileofficefree.engine.TextSelection
import org.mobileofficefree.engine.PdfFormField
import org.mobileofficefree.engine.SensitiveKind

/**
 * PDF viewing through Android's own PdfRenderer (PDFium inside, nothing added to the app);
 * see docs/adr/0003-pdf-goruntuleme.md. Page tools (rotate, delete, combine, extract) go through
 * the PdfCraft engine: each edit writes the whole document to a cache file that the renderer
 * then shows; the opened file is never written, the person saves to a new one.
 *
 * Password-protected files are opened by the engine and shown from a copy without the password
 * kept in the app's cache (PdfRenderer cannot open them); what the person saves keeps it.
 *
 * Whole documents never pass through the Java heap (256 MB on most phones; a 171 MB PDF did not
 * fit twice): the engine reads the file and writes its copies through file descriptors, in native
 * memory (see [openEngine] and [writeInto]).
 */
class PdfViewModel(app: Application) : PagedViewModel(app, DocumentKind.PDF) {
    private var fd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    /** The PdfCraft document, made on the first edit. Engine thread only. */
    private var editor: PdfDocument? = null
    private var source: Uri? = null
    private var editCount = 0
    /** Whether what the engine repaired on opening has been told. Engine thread only. */
    private var repairsTold = false

    var edited by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set

    /** A file waiting for its password, and whether the last one tried was wrong. */
    var locked by mutableStateOf<Uri?>(null)
        private set
    var wrongPassword by mutableStateOf(false)
        private set
    private var password: String? = null

    /** The file (as it would be saved) asks for a password. */
    var isProtected by mutableStateOf(false)
        private set
    /** The owner allows no changes with the password it was opened with. */
    var restricted by mutableStateOf(false)
        private set

    override val canEditPages: Boolean get() = !restricted
    override val hasUnsavedChanges: Boolean get() = edited
    override val printsOriginal: Boolean get() = !edited && !isProtected

    /** Tries [locked] again with [pass]. */
    fun unlock(pass: String) {
        val uri = locked ?: return
        locked = null
        password = pass
        open(uri)
    }

    fun cancelUnlock() {
        locked = null
        password = null
    }

    override fun openFailed(uri: Uri, e: Throwable): Boolean {
        if (e !is MoException.NeedsPassword && e !is MoException.WrongPassword) return false
        wrongPassword = e is MoException.WrongPassword
        locked = uri
        return true
    }

    /** Asks [pass] for opening the saved file (AES-256). */
    fun protect(pass: String) = edit {
        it.protect(pass, ByteArray(32).also(SecureRandom()::nextBytes))
        isProtected = it.isProtected()
    }

    /** The saved file opens without a password. */
    fun unprotect() = edit {
        it.unprotect()
        isProtected = it.isProtected()
    }

    fun rotatePages(pages: List<Int>, degrees: Int) = edit { it.rotate(pages.map(Int::toUInt), degrees) }

    fun deletePages(pages: List<Int>) = edit {
        it.delete(pages.map(Int::toUInt))
        added = 0 // the engine forgets what it added once pages go
    }

    /** Puts a hand-drawn signature on [page]; strokes are flat `x, y` fractions of the displayed page. */
    fun sign(page: Int, strokes: List<List<Double>>) = edit {
        it.sign(page.toUInt(), strokes)
        added++
    }

    /** Signatures, drawings and notes added that [undoAnnotation] can still take back. */
    var added by mutableIntStateOf(0)
        private set

    /** Writes pen and highlighter strokes into the PDF. */
    fun draw(strokes: List<PenStroke>) = edit { doc ->
        for (s in strokes) {
            doc.draw(s.page.toUInt(), listOf(s.flat()), s.pen)
            added++
        }
    }

    /**
     * The selected text highlighted (kind 0, yellow), underlined (1, blue) or struck through
     * (2, red), as PDF markup others' readers show and can remove; the selection then ends.
     */
    fun markSelection(kind: Int) {
        val (page, sel) = textSelection ?: return
        val (r, g, b) = when (kind) {
            1 -> Triple(0.1, 0.4, 0.9)
            2 -> Triple(0.9, 0.1, 0.1)
            else -> Triple(1.0, 0.92, 0.23)
        }
        clearSelection()
        edit {
            it.markText(page.toUInt(), sel.rects, kind.toUByte(), r, g, b)
            added++
        }
    }

    /** While pages are read for "Make searchable": (page being read, of how many); null otherwise. */
    var ocrProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /**
     * "Make searchable": every page without text (a scan) is read on the phone and its words laid
     * over it as invisible text, so the PDF can be searched and copied. Pages that already have
     * text are left alone. The change is saved like any other edit.
     */
    fun makeSearchable() {
        val s = state ?: return
        val app = getApplication<Application>()
        if (ocrProgress != null) return
        viewModelScope.launch {
            val found = ArrayList<Pair<Int, List<org.mobileofficefree.engine.OcrWord>>>()
            for (i in s.pages.indices) {
                ocrProgress = (i + 1) to s.pages.size
                val hasText = withContext(engine) { runCatching { editor().pageText(i.toUInt()).count { !it.isWhitespace() } > 20 }.getOrDefault(false) }
                if (hasText) continue
                val bmp = renderForPrint(i, 2480) ?: continue
                val words = runCatching { Ocr.recognizeWords(app, bmp) }.getOrDefault(emptyList())
                bmp.recycle()
                if (words.isNotEmpty()) found += i to words
            }
            ocrProgress = null
            if (found.isEmpty()) {
                tell(app.getString(R.string.ocr_nothing))
                return@launch
            }
            var total = 0
            edit(after = { tell(app.getString(R.string.ocr_done, found.size, total)) }) { doc ->
                for ((page, words) in found) total += doc.addOcrWords(page.toUInt(), words).toInt()
            }
        }
    }

    /** [text] typed on page [page], its top-left corner at ([x], [y]) (fractions of the page). */
    fun addText(page: Int, x: Float, y: Float, text: String, look: TextLook) = edit {
        it.addText(page.toUInt(), x.toDouble(), y.toDouble(), text, look)
        added++
    }

    /** Text selected on a page by holding and dragging: page, from, and the engine's answer. */
    var textSelection by mutableStateOf<Pair<Int, TextSelection>?>(null)
        private set
    private var selectFrom: Pair<Int, Pair<Float, Float>>? = null
    @Volatile private var selectionRequest = 0L

    /** A long press at ([x], [y]) on [page] (fractions) starts a selection there. */
    fun startSelection(page: Int, x: Float, y: Float) {
        textSelection = null
        selectFrom = page to (x to y)
        selectTo(page, x, y)
    }

    /** The selection stretched to ([x], [y]) on its page. */
    fun selectTo(page: Int, x: Float, y: Float) {
        val (p, from) = selectFrom ?: return
        if (p != page) return
        val opened = state ?: return
        val request = ++selectionRequest
        viewModelScope.launch {
            val sel = withContext(engine) {
                // Skip superseded pointer events instead of computing every queued position.
                if (request != selectionRequest) return@withContext null
                runCatching { editor().textBetween(page.toUInt(), from.first.toDouble(), from.second.toDouble(), x.toDouble(), y.toDouble()) }.getOrNull()
            }
            if (sel != null && request == selectionRequest && state === opened && selectFrom?.first == page) textSelection = page to sel
        }
    }

    /** The selection from the end that stays (([fx], [fy]) on [page]) to ([x], [y]): a handle dragged. */
    fun selectFromFixed(page: Int, fx: Float, fy: Float, x: Float, y: Float) {
        selectFrom = page to (fx to fy)
        selectTo(page, x, y)
    }

    fun clearSelection() {
        selectionRequest++
        selectFrom = null
        textSelection = null
    }

    /** A typed text picked for moving and restyling: its page and where and how it is. */
    var pickedText by mutableStateOf<Pair<Int, TypedText>?>(null)
        private set
    private var pickRequest = 0L

    /** Picks the typed text under ([x], [y]) on [page] (fractions); [onNone] when there is none. */
    fun pickTextAt(page: Int, x: Float, y: Float, onNone: () -> Unit) {
        val opened = state ?: return
        if (loading) return
        val request = ++pickRequest
        viewModelScope.launch {
            val hit = withContext(engine) {
                runCatching { editor().typedTexts(page.toUInt()) }.getOrDefault(emptyList())
                    .filter { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }
                    .minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
            }
            if (request != pickRequest || state !== opened || loading) return@launch
            pickedText = hit?.let { page to it }
            if (hit == null) onNone()
        }
    }

    fun dropPick() {
        pickRequest++
        pickedText = null
    }

    /**
     * The picked text moved by ([dx], [dy]) (fractions of the page) and/or given new [text] and
     * [look]; it stays picked (as the newest typed text on its page).
     */
    fun changePicked(dx: Double = 0.0, dy: Double = 0.0, text: String? = null, look: TextLook? = null) {
        val (page, t) = pickedText ?: return
        var moved: TypedText? = null
        edit(after = { pickedText = moved?.let { page to it } }) { doc ->
            val x = (t.left + dx).coerceIn(0.0, 0.98)
            val y = (t.top + dy).coerceIn(0.0, 0.98)
            doc.updateText(page.toUInt(), t.index, x, y, text ?: t.text, look ?: t.look)
            moved = doc.typedTexts(page.toUInt()).maxByOrNull { it.index }
        }
    }

    /**
     * The picked text moved by (`dx`, `dy`) (fractions of the page) and scaled by [scale] about
     * its centre (its letters grow with it), as its frame was dragged.
     */
    fun placePicked(dx: Double, dy: Double, scale: Double) {
        val t = pickedText?.second ?: return
        val w = t.right - t.left
        val h = t.bottom - t.top
        val look = if (scale != 1.0) TextLook((t.look.size * scale).coerceIn(4.0, 144.0), t.look.font, t.look.color) else null
        changePicked(dx = dx - (w * scale - w) / 2, dy = dy - (h * scale - h) / 2, look = look)
    }

    /** The picked text one size step larger ([dir] 1) or smaller (-1), as Office steps sizes. */
    fun resizePicked(dir: Int) {
        val t = pickedText?.second ?: return
        changePicked(look = TextLook(stepSize(t.look.size.toFloat(), dir).toDouble(), t.look.font, t.look.color))
    }

    fun deletePicked() {
        val (page, t) = pickedText ?: return
        edit(after = { pickedText = null }) { it.deleteText(page.toUInt(), t.index) }
    }

    /** Takes back the last signature, drawing or note added. */
    fun undoAnnotation() = edit {
        if (it.undoAnnotation()) added--
    }

    /** Appends every page of the PDF at [uri] (combining files); one without a readable page is refused. */
    fun appendPdf(uri: Uri) = edit { doc ->
        val app = getApplication<Application>()
        try {
            (app.contentResolver.openFileDescriptor(uri, "r") ?: error("no data")).use { doc.appendFd(it.fd, null) }
        } catch (e: MoException.NoPages) {
            val name = runCatching { FileInfo.of(app.contentResolver, uri).name }.getOrDefault("PDF")
            throw IllegalStateException(app.getString(R.string.merge_no_pages, name), e)
        }
    }

    /** Writes a new PDF of just [pages] into [dest]. */
    fun extractTo(dest: Uri, pages: List<Int>) = write(dest) { doc, fd -> doc.extractToFd(pages.map(Int::toUInt), fd) }

    /** A smaller copy (in the app's cache) waiting for the file it goes into, with the sizes before and after. */
    class Compressed(val file: File, val before: Long, val after: Long)

    var compressed by mutableStateOf<Compressed?>(null)
        private set

    /** Makes a smaller copy into [compressed] (pictures to 96 ppi [forScreen], else 150). */
    fun compress(forScreen: Boolean) {
        val app = getApplication<Application>()
        busy = true
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val doc = editor()
                    val uri = source ?: error("no document")
                    val dir = File(app.cacheDir, COMPRESS_DIR).apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, "smaller.pdf")
                    val after = try {
                        writeFd(file) { doc.compressToFd(forScreen, it) }.toLong()
                    } catch (e: Throwable) {
                        file.delete()
                        throw e
                    }
                    val before = if (edited) doc.savedSize().toLong() else FileInfo.of(app.contentResolver, uri).size
                    Compressed(file, before, after)
                }
            }
            busy = false
            result.fold(
                onSuccess = {
                    // Not worth a new file unless it is clearly smaller.
                    if (it.before > 0 && it.after > it.before * 0.95) {
                        it.file.delete()
                        tell(app.getString(R.string.compress_no_gain))
                    } else {
                        compressed = it
                    }
                },
                onFailure = { tell(editFailed(it)) },
            )
        }
    }

    /** Writes [compressed] into [dest] (null: the person cancelled). */
    fun saveCompressed(dest: Uri?) {
        val c = compressed ?: return
        compressed = null
        if (dest == null) {
            c.file.delete()
            return
        }
        val app = getApplication<Application>()
        val name = state?.fileName ?: "?"
        viewModelScope.launch {
            val result = withContext(engine) {
                try {
                    runCatching {
                        // Copied in chunks: the copy never sits whole in the Java heap.
                        val out = app.contentResolver.openOutputStream(dest, "wt") ?: error("cannot write")
                        out.use { o -> c.file.inputStream().use { it.copyTo(o, COPY_BUFFER) } }
                    }
                } finally {
                    c.file.delete()
                }
            }
            result.fold(
                onSuccess = { android.util.Log.i(SAVE_LOG_TAG, "PDF smaller copy written: $name, ${c.after} bytes, into a new file") },
                onFailure = { android.util.Log.w(SAVE_LOG_TAG, "PDF smaller copy failed: $name", it) },
            )
            tell(
                result.fold(
                    onSuccess = { app.getString(R.string.compress_saved, Formatter.formatShortFileSize(app, c.before), Formatter.formatShortFileSize(app, c.after)) },
                    onFailure = { saveFailed(it) },
                ),
            )
        }
    }

    /** The form's fields once asked for ([loadForm]); empty when the PDF has no form. */
    var formFields by mutableStateOf<List<PdfFormField>?>(null)
        private set

    fun loadForm() {
        busy = true
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val doc = editor()
                    val fields = doc.fields()
                    fields to fields.none { f -> f.kind != FormFieldKind.OTHER }
                }
            }
            busy = false
            result.fold(
                onSuccess = { (fields, none) ->
                    if (none) findPrintedFields() else formFields = fields
                },
                onFailure = { tell(editFailed(it)) },
            )
        }
    }

    /**
     * A form without fields (printed from a browser or a word processor keeps only the boxes):
     * fields are added where its boxes, lines and squares are, then offered for filling. When
     * none is found, what the file holds is told with the message.
     */
    private fun findPrintedFields() {
        val app = getApplication<Application>()
        var found = 0
        var why = ""
        val wasEdited = edited
        edit(after = {
            if (found > 0) {
                tell(app.getString(R.string.form_detected, found))
                loadForm()
            } else {
                // Nothing was added: the document is as it was.
                edited = wasEdited
                tell(app.getString(R.string.form_none) + "\n" + why)
            }
        }) { doc ->
            found = doc.detectFields().toInt()
            if (found == 0) why = doc.formDiagnosis()
        }
    }

    fun closeForm() {
        formFields = null
    }

    /** Writes what the person typed and picked into the form. */
    fun fillForm(changes: Map<String, FieldInput>) = edit { doc ->
        for ((name, input) in changes) {
            when (input) {
                is FieldInput.Text -> doc.setText(name, input.text)
                is FieldInput.Check -> doc.setCheck(name, input.on)
                is FieldInput.Choice -> doc.setChoice(name, input.value)
            }
        }
        formFields = null
    }

    /** Writes the edited document into the new file [dest]. */
    fun saveTo(dest: Uri) {
        val opened = state ?: return
        val session = documentSession
        write(dest, done = {
            // Saving an older revision must not mark later edits (or another document) clean.
            if (session == documentSession && state === opened) {
                edited = false
                savedCleanly()
            }
        }) { doc, fd -> doc.saveToFd(fd) }
    }

    private fun editor(): PdfDocument = editor ?: run {
        val uri = source ?: error("no document")
        openEngine(uri, null).also {
            editor = it
            isProtected = it.isProtected()
            restricted = it.isRestricted()
            // A file too large to check as it opened: what the engine repaired is told now,
            // before anything made from it can be saved.
            if (!repairsTold) {
                repairsTold = true
                repairNotice(it)?.let { text -> viewModelScope.launch { tell(text) } }
            }
        }
    }

    /**
     * The file at [uri] opened by the engine, which reads it itself through a file descriptor (in
     * native memory: a large PDF never sits whole in the Java heap). A file it finds no page in
     * (too damaged: no usable page tree) fails with [R.string.pdf_no_pages] instead of opening
     * empty, so nothing empty is shown or saved as if it were the person's document. The file is
     * only read. Engine thread.
     */
    private fun openEngine(uri: Uri, pass: String?): PdfDocument = try {
        val pfd = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r") ?: error("no data")
        pfd.use { PdfDocument.openFd(it.fd, pass) }
    } catch (e: MoException.NoPages) {
        android.util.Log.i(SAVE_LOG_TAG, "PDF open refused: no readable page in ${source?.lastPathSegment}")
        throw IllegalStateException(getApplication<Application>().getString(R.string.pdf_no_pages), e)
    }

    /**
     * [PdfDocument.displayCopyToFd] written to [file]: before the first copy that needs them, the
     * stand-in fonts are handed to the engine (see [OfficeFonts.forPdf]). Engine thread.
     */
    private fun writeShown(file: File, doc: PdfDocument) {
        if (doc.needsStandInFonts()) OfficeFonts.forPdf(getApplication<Application>())
        writeFd(file) { doc.displayCopyToFd(it) }
    }

    /** [file] (in the app's cache) created or emptied, and handed to [block] as a descriptor. */
    private fun <T> writeFd(file: File, block: (Int) -> T): T =
        ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
        ).use { block(it.fd) }

    /**
     * What [block] writes to a descriptor, put into the new file [dest] (never the opened one):
     * straight into it when its app hands out a descriptor, else through a cache file copied in
     * chunks. Returns the size written. Engine thread.
     */
    private fun writeInto(dest: Uri, block: (Int) -> ULong): Long {
        val app = getApplication<Application>()
        check(dest != source) { "the opened file is never written" }
        val direct = try {
            app.contentResolver.openFileDescriptor(dest, "wt")
        } catch (e: SecurityException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (direct != null) return direct.use { block(it.fd).toLong() }
        val dir = File(app.cacheDir, OUT_DIR).apply { mkdirs() }
        val tmp = File(dir, "out.pdf")
        try {
            val size = writeFd(tmp, block).toLong()
            val out = app.contentResolver.openOutputStream(dest, "wt") ?: error("cannot write")
            out.use { o -> tmp.inputStream().use { it.copyTo(o, COPY_BUFFER) } }
            return size
        } finally {
            tmp.delete()
        }
    }

    /** Why an edit failed, for the person: running out of memory is said plainly. */
    private fun editFailed(e: Throwable): String {
        val app = getApplication<Application>()
        if (e is MoException.Unredactable) {
            // Pictures a mark covers in part whose pixels the engine cannot read: nothing was blacked out.
            val n = e.message?.trim()?.toIntOrNull() ?: 1
            return app.resources.getQuantityString(R.plurals.redact_unreadable_images, n, n)
        }
        return if (e.isOutOfMemory()) app.getString(R.string.pdf_out_of_memory) else app.getString(R.string.pdf_edit_failed, e.message ?: e.javaClass.simpleName)
    }

    /** Why saving failed, for the person. */
    private fun saveFailed(e: Throwable): String {
        val app = getApplication<Application>()
        return if (e.isOutOfMemory()) app.getString(R.string.pdf_out_of_memory) else app.getString(R.string.save_failed, e.message ?: "")
    }

    /** What the engine repaired to open [doc], for the person; null for a sound file. Engine thread. */
    private fun repairNotice(doc: PdfDocument): String? {
        val notes = runCatching { doc.openNotes() }.getOrDefault(emptyList())
        if (notes.isEmpty()) return null
        return (listOf(getApplication<Application>().getString(R.string.pdf_repaired)) + notes.take(MAX_REPAIR_LINES)).joinToString("\n")
    }

    /**
     * A damaged file the engine repaired is shown repaired, and copies are saved from that repair:
     * the person is told as it opens. Files the engine did not open yet (larger than
     * [MAX_ANNOTATED_BYTES]) are checked on the first edit, search or save instead.
     */
    override fun openedNotice(): String? {
        val doc = editor
        repairsTold = doc != null
        return if (doc == null) null else repairNotice(doc)
    }

    private fun edit(after: () -> Unit = {}, op: (PdfDocument) -> Unit) {
        val app = getApplication<Application>()
        val opened = state ?: return
        if (loading) return
        val session = documentSession
        var applied = false
        busy = true
        viewModelScope.launch {
            val result = withContext(engine) {
                if (session != documentSession) return@withContext null
                runCatching {
                    val doc = editor()
                    Measurements.time("PDF: düzenleme") { op(doc) }
                    applied = true
                    // A new cache file per edit: the renderer still has the previous one open.
                    val dir = File(app.cacheDir, "pdf-edit").apply { mkdirs() }
                    val file = File(dir, "edit-${++editCount}.pdf")
                    Measurements.time("PDF: düzenleme sonrası yeniden yükleme") { writeShown(file, doc) }
                    closeRenderer()
                    dir.listFiles()?.filter { it != file }?.forEach { it.delete() }
                    openRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
                }
            }
            if (session != documentSession) return@launch
            busy = false
            if (state?.uri != opened.uri || loading) return@launch
            val completed = result ?: return@launch
            // The engine's edit is still unsaved if rebuilding its preview fails.
            if (applied) edited = true
            completed.fold(
                onSuccess = {
                    edited = true
                    // Same pages (a note, a signature, text added): each keeps its old picture until
                    // the new one is drawn, so the view does not jump or zoom elsewhere.
                    if (it == state?.pages) pagesEdited(it) else pagesChanged(it)
                    after()
                },
                onFailure = {
                    if (it.isOutOfMemory()) Diagnostics.event("PDF düzenleme: bellek yetmedi (${state?.fileName})")
                    tell(editFailed(it))
                },
            )
        }
    }

    /** Writes what [produce] writes to a descriptor into the new file [dest]. */
    private fun write(dest: Uri, done: () -> Unit = {}, produce: (PdfDocument, Int) -> ULong) {
        val app = getApplication<Application>()
        val name = state?.fileName ?: "?"
        android.util.Log.i(SAVE_LOG_TAG, "PDF save requested: $name, into a new file=${dest != source}")
        busy = true
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val doc = editor()
                    val size = Measurements.time("PDF: kaydetme") { writeInto(dest) { fd -> produce(doc, fd) } }
                    Diagnostics.event("PDF kaydedildi: ${size / 1024} KB")
                    android.util.Log.i(SAVE_LOG_TAG, "PDF save written: $name, $size bytes")
                }
            }
            result.exceptionOrNull()?.let { android.util.Log.w(SAVE_LOG_TAG, "PDF save failed: $name", it) }
            busy = false
            if (result.isSuccess) done()
            tell(result.fold(onSuccess = { app.getString(R.string.saved) }, onFailure = { saveFailed(it) }))
        }
    }

    override fun load(uri: Uri, name: String): List<Pair<Float, Float>> {
        source = uri
        isProtected = false
        restricted = false
        val app = getApplication<Application>()
        val pfd = app.contentResolver.openFileDescriptor(uri, "r") ?: error("no data")
        val pages = try {
            val sizes = openRenderer(pfd)
            showingAnnotations(uri) ?: sizes
        } catch (_: SecurityException) {
            // Encrypted: the engine opens it (asking for the password) and gives a copy to show.
            val pass = password
            password = null
            val doc = openEngine(uri, pass)
            editor = doc
            isProtected = doc.isProtected()
            restricted = doc.isRestricted()
            val dir = File(app.cacheDir, "pdf-edit").apply { mkdirs() }
            val file = File(dir, "edit-${++editCount}.pdf")
            writeShown(file, doc)
            openRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
        }
        // A heavily damaged file can open in Android's renderer with no pages: an empty viewer
        // would let the person take a copy saved from it for their document.
        if (pages.isEmpty()) {
            android.util.Log.i(SAVE_LOG_TAG, "PDF open refused: Android's renderer found no page in $name")
            error(app.getString(R.string.pdf_no_pages))
        }
        return pages
    }

    /**
     * Android's renderer draws no annotations (signatures, comments, filled form fields): when the
     * file has some, the engine draws them into a copy that is shown instead, and the same copy
     * embeds stand-ins for fonts whose letters the renderer lacks. Very large files are shown as
     * they are, to open quickly. Null when the file is shown as it is.
     */
    private fun showingAnnotations(uri: Uri): List<Pair<Float, Float>>? {
        val app = getApplication<Application>()
        val size = runCatching { app.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        if (size !in 1..MAX_ANNOTATED_BYTES) return null
        // Opened by the engine even without annotations: it tells whether the file needed repair
        // (see openedNotice), and the first edit or search then needs no second read.
        // A file the engine finds no page in fails to open (see openEngine); other engine
        // failures leave it to Android's renderer, as before.
        val doc = try {
            openEngine(uri, null)
        } catch (e: IllegalStateException) {
            if (e.cause is MoException.NoPages) throw e
            return null
        } catch (_: Throwable) {
            return null
        }
        editor = doc
        // Annotations live in /Annots arrays, written plainly or inside object streams; the file
        // is read in chunks for them, not whole.
        val mayHaveAnnotations = runCatching {
            app.contentResolver.openInputStream(uri)?.use { it.containsAnyAscii("/Annots", "/ObjStm") }
        }.getOrNull() ?: true
        // Fonts named but not embedded whose letters Android's renderer lacks (Ğ ğ İ Ş ş by glyph
        // name in old Turkish PDFs' Helvetica) are shown from a copy with stand-ins embedded.
        if (!(mayHaveAnnotations && doc.hasDrawnAnnotations()) && !doc.needsStandInFonts()) return null
        val dir = File(app.cacheDir, "pdf-edit").apply { mkdirs() }
        val file = File(dir, "edit-${++editCount}.pdf")
        writeShown(file, doc)
        closeRenderer()
        return openRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    }

    private fun openRenderer(pfd: ParcelFileDescriptor): List<Pair<Float, Float>> {
        val r = try {
            PdfRenderer(pfd)
        } catch (e: Exception) {
            pfd.close()
            throw e
        }
        fd = pfd
        renderer = r
        // PdfRenderer reports page sizes in points (1/72 inch).
        return (0 until r.pageCount).map { i ->
            val page = r.openPage(i)
            try {
                page.width.toFloat() to page.height.toFloat()
            } finally {
                page.close()
            }
        }
    }


    override fun renderPage(index: Int, widthPx: Int, night: Boolean): Bitmap? {
        val r = renderer ?: return null
        val page = r.openPage(index)
        try {
            val height = (widthPx.toLong() * page.height / page.width).toInt().coerceAtLeast(1)
            return createBitmap(widthPx, height).apply {
                // Pages without a background are transparent; paper is white.
                eraseColor(Color.WHITE)
                page.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        } finally {
            page.close()
        }
    }

    /**
     * Search and reading aloud go through the engine's text layer: every Android version, and
     * Turkish ı/İ and accents match their plain letters.
     */
    override val searchable = true

    override fun findText(query: String): List<FoundRect> {
        val sizes = state?.pages ?: return emptyList()
        return editor().findText(query, MAX_MATCHES.toUInt()).flatMapIndexed { index, hit ->
            val (w, h) = sizes.getOrNull(hit.page.toInt()) ?: return@flatMapIndexed emptyList()
            hit.rects.map { r -> FoundRect(index, hit.page.toInt(), r.left * w, r.top * h, r.right * w, r.bottom * h) }
        }
    }

    override val canReadAloud = true

    override val exportFormats = PDF_EXPORT_FORMATS

    override fun export(ext: String, name: String): ByteArray = when (ext) {
        "txt" -> pageTexts().joinToString("\n\n").toByteArray(Charsets.UTF_8)
        "zip" -> pagesAsJpegs(name.substringBeforeLast('.'))
        else -> error("cannot convert")
    }

    /** Every page drawn at [EXPORT_DPI] as a JPEG, in a ZIP (one picture per page). */
    private fun pagesAsJpegs(stem: String): ByteArray {
        val sizes = state?.pages ?: error("no document")
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            sizes.forEachIndexed { i, (w, _) ->
                val px = (w * EXPORT_DPI / 72f).toInt().coerceIn(16, MAX_EXPORT_SIDE)
                val bmp = renderPage(i, px, false) ?: return@forEachIndexed
                try {
                    zip.putNextEntry(java.util.zip.ZipEntry("%s-%03d.jpg".format(java.util.Locale.ROOT, stem, i + 1)))
                    bmp.compress(Bitmap.CompressFormat.JPEG, 88, zip)
                    zip.closeEntry()
                } finally {
                    bmp.recycle()
                }
            }
        }
        return out.toByteArray()
    }

    override fun pageText(index: Int): String = editor().pageText(index.toUInt())

    override fun pageTexts(): List<String> {
        val doc = editor()
        return (0u until doc.pageCount()).map { runCatching { doc.pageText(it) }.getOrDefault("") }
    }

    /** Black-out marks waiting to be applied. */
    var redactionMarks by mutableIntStateOf(0)
        private set

    /**
     * Pages without a text layer (scans: at most a few letters of text), found when the black-out
     * sheet opens; null until then. On these, "black out by reading the text" reads the page
     * picture on the phone instead.
     */
    var scannedPages by mutableStateOf<List<Int>?>(null)
        private set

    /** While scanned pages are read for blacking out: (page being read, of how many); null otherwise. */
    var redactOcrProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** Finds [scannedPages] (engine thread; the person's file is only read). */
    fun findScannedPages() {
        if (state == null) return
        val session = documentSession
        viewModelScope.launch {
            val pages = withContext(engine) {
                runCatching {
                    val doc = editor()
                    (0 until doc.pageCount().toInt()).filter { i ->
                        runCatching { doc.pageText(i.toUInt()).count { !it.isWhitespace() } <= SCANNED_PAGE_LETTERS }.getOrDefault(false)
                    }
                }.getOrDefault(emptyList())
            }
            if (session == documentSession) scannedPages = pages
        }
    }

    /**
     * Marks every place of [kinds] and [words] for blacking out: in the text of the pages, and,
     * with [readScans], on the [scannedPages] by reading their pictures (Turkish text recognition
     * on the phone). The marks are shown on the pages to check before anything is blacked out.
     */
    fun markRedactions(kinds: List<SensitiveKind>, words: List<String>, readScans: Boolean = false) {
        val scans = if (readScans) scannedPages.orEmpty() else emptyList()
        edit(after = { if (scans.isNotEmpty()) markOnScans(kinds, words, scans) }) { doc ->
            val found = doc.markRedactions(kinds, words).size
            redactionMarks = doc.redactionMarks().toInt()
            tell(getApplication<Application>().resources.getQuantityString(R.plurals.redact_marked, found, found))
        }
    }

    /**
     * Reads each of [pages] (page pictures as shown: turned and cropped as the page is, so the
     * word boxes are fractions of the page as shown, which the engine maps to the page itself)
     * and marks the places of [kinds] and [words] among the words read. One page picture at a time.
     */
    private fun markOnScans(kinds: List<SensitiveKind>, words: List<String>, pages: List<Int>) {
        val app = getApplication<Application>()
        if (redactOcrProgress != null) return
        val session = documentSession
        viewModelScope.launch {
            val read = ArrayList<Pair<Int, List<org.mobileofficefree.engine.OcrWord>>>()
            for ((k, page) in pages.withIndex()) {
                if (session != documentSession) break
                redactOcrProgress = (k + 1) to pages.size
                val bmp = renderForPrint(page, OCR_WIDTH_PX) ?: continue
                val found = runCatching { Ocr.recognizeWords(app, bmp) }.getOrDefault(emptyList())
                bmp.recycle()
                if (found.isNotEmpty()) read += page to found
            }
            redactOcrProgress = null
            if (session != documentSession) return@launch
            if (read.isEmpty()) {
                tell(app.getString(R.string.redact_ocr_nothing_read))
                return@launch
            }
            var marked = 0
            edit(after = { tell(app.resources.getQuantityString(R.plurals.redact_ocr_marked, marked, marked)) }) { doc ->
                for ((page, found) in read) marked += doc.markRedactionsInWords(page.toUInt(), found, kinds, words).size
                redactionMarks = doc.redactionMarks().toInt()
            }
        }
    }

    /** Drops the marks not yet applied. */
    fun clearRedactionMarks() = edit { doc ->
        doc.clearRedactionMarks()
        redactionMarks = 0
        added = 0
    }

    /** Removes what is under every mark for good (in the copy being edited). */
    fun applyRedactions() = edit { doc ->
        val n = doc.applyRedactions().toInt()
        redactionMarks = 0
        added = 0
        tell(getApplication<Application>().resources.getQuantityString(R.plurals.redact_applied, n, n))
    }

    private fun closeRenderer() {
        renderer?.close()
        renderer = null
        fd?.close()
        fd = null
    }

    override fun release() {
        closeRenderer()
        editor?.close()
        editor = null
        source = null
        val cache = getApplication<Application>().cacheDir
        File(cache, "pdf-edit").deleteRecursively()
        File(cache, COMPRESS_DIR).deleteRecursively()
        File(cache, OUT_DIR).deleteRecursively()
        val session = documentSession
        viewModelScope.launch {
            if (session != documentSession) return@launch
            edited = false
            busy = false
            added = 0
            redactionMarks = 0
            scannedPages = null
            redactOcrProgress = null
            dropPick()
            clearSelection()
            formFields = null
            compressed = null
        }
    }
}

private const val MAX_MATCHES = 2_000

/** A page with at most this many letters of text is taken for a scan (no text layer). */
private const val SCANNED_PAGE_LETTERS = 20

/** Width of the page picture read for blacking out by reading the text (about 300 ppi on A4). */
private const val OCR_WIDTH_PX = 2480
/** Pictures of pages: sharp enough to read and print, small enough to send. */
private const val EXPORT_DPI = 150f
private const val MAX_EXPORT_SIDE = 3_000

/** Files up to this size are checked for annotations to show, and for repairs, when opened. */
private const val MAX_ANNOTATED_BYTES = 40L * 1024 * 1024

/** Repair lines from the engine shown after the explanation (the rest are alike). */
private const val MAX_REPAIR_LINES = 3

/** Cache folders for a smaller copy waiting for its file, and for saves copied in chunks. */
private const val COMPRESS_DIR = "pdf-compress"
private const val OUT_DIR = "pdf-out"
private const val COPY_BUFFER = 256 * 1024

/** Whether this, or what caused it, is the Java heap running out. */
internal fun Throwable.isOutOfMemory(): Boolean {
    var e: Throwable? = this
    var depth = 0
    while (e != null && depth < 8) {
        if (e is OutOfMemoryError) return true
        e = e.cause
        depth++
    }
    return false
}

/**
 * Whether the stream holds any of the ASCII [words], read in chunks (a word split between two
 * chunks is found too) so a large file is never held whole.
 */
internal fun java.io.InputStream.containsAnyAscii(vararg words: String, chunk: Int = 64 * 1024): Boolean {
    val ws = words.map { it.toByteArray(Charsets.US_ASCII) }.filter { it.isNotEmpty() }
    if (ws.size < words.size) return true
    if (ws.isEmpty()) return false
    val keep = ws.maxOf { it.size } - 1
    val buf = ByteArray(keep + chunk.coerceAtLeast(1))
    var have = 0
    while (true) {
        val n = read(buf, have, buf.size - have)
        if (n < 0) return false
        have += n
        if (ws.any { buf.indexOfBytes(it, have) >= 0 }) return true
        // The tail that could begin a word goes to the front of the next round.
        val tail = minOf(keep, have)
        System.arraycopy(buf, have - tail, buf, 0, tail)
        have = tail
    }
}

/** Where [w] starts within the first [limit] bytes, or -1. */
private fun ByteArray.indexOfBytes(w: ByteArray, limit: Int): Int {
    var i = 0
    val last = limit - w.size
    while (i <= last) {
        if (this[i] == w[0]) {
            var k = 1
            while (k < w.size && this[i + k] == w[k]) k++
            if (k == w.size) return i
        }
        i++
    }
    return -1
}
