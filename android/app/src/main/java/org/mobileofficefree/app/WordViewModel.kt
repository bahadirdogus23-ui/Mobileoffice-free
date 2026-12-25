package org.mobileofficefree.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.lifecycle.viewModelScope
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.mobileofficefree.engine.DocTable
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.SearchHit
import org.mobileofficefree.engine.WordCaret
import org.mobileofficefree.engine.WordDocument
import org.mobileofficefree.engine.WordLoss

/** The formatting where the caret is, for the editing tool bar. */
data class WordFormat(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    /** Null when the selection mixes sizes or fonts. */
    val size: Float? = null,
    val font: String? = null,
    /** The text colour as `RRGGBB`, or null for automatic or mixed. */
    val color: String? = null,
)

/**
 * Word-processing documents (DOCX, DOC, ODT, RTF, …) drawn and edited by the WordCraft engine.
 * Every edit is an engine command (`text.insert`, `format.bold`, …) run on the engine thread.
 */
class WordViewModel(app: Application) : PagedViewModel(app, DocumentKind.WORD) {
    private var doc: WordDocument? = null
    @Volatile private var source: Uri? = null
    @Volatile private var fileName: String = ""
    /**
     * Opening left out something the file holds (a damaged part, an ODT's notes, a web page's
     * style sheets…): saving over [source] would delete it, so only "Save as" is offered.
     */
    @Volatile private var incomplete = false

    var editing by mutableStateOf(false)
        private set
    var caret by mutableStateOf<WordCaret?>(null)
        private set
    var selection by mutableStateOf<List<SearchHit>>(emptyList())
        private set
    var format by mutableStateOf(WordFormat())
        private set
    var dirty by mutableStateOf(false)
        private set
    /** Where the selected picture or shape is drawn (points), for its sizing frame. */
    var objectBox by mutableStateOf<SearchHit?>(null)
        private set

    /** A picture or shape is selected (tapped): the tool bar offers sizing. */
    var objectSelected by mutableStateOf(false)
        private set

    /** The selected text (short), offered as what to find when replacing. */
    var selectedTextHint by mutableStateOf("")
        private set

    /** Grows when the caret moves other than by typing: the keyboard's field starts afresh. */
    var inputEpoch by mutableIntStateOf(0)
        private set
    /** Grows on every tap on a page: the keyboard is shown again if it was closed. */
    var keyboardAsks by mutableIntStateOf(0)
        private set

    override val hasUnsavedChanges: Boolean get() = dirty

    /**
     * Saving writes the opened file again only in formats the engine writes faithfully, and only
     * when the engine read all of it.
     */
    val savesInPlace: Boolean get() = inPlaceBlock == null && source != null

    /**
     * Why "Save" cannot write over the opened file, in one line (null when it can): not read
     * whole, a format saved as DOCX, or a temporary copy in the app's cache (an archive entry, an
     * attachment), which would be thrown away with the work in it.
     */
    val inPlaceBlock: String?
        get() {
            val app = getApplication<Application>()
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return when {
                incomplete -> app.getString(R.string.save_blocked_incomplete)
                ext !in IN_PLACE -> app.getString(R.string.save_blocked_format, ext.uppercase(Locale.ROOT), "DOCX")
                source?.let { ArchiveFiles.isCacheCopy(app, it) } == true -> app.getString(R.string.save_blocked_copy)
                else -> null
            }
        }

    /**
     * The opened file's extension ("doc", "udf"…) when WordCraft cannot write it back in that
     * format: "Save" first explains that a new .docx copy is made and the original stays as it is.
     */
    val convertsOnSave: String?
        get() = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { source != null && it !in IN_PLACE }

    /** Opening left something out: said again when "Save" makes a new copy. */
    val isIncomplete: Boolean get() = incomplete

    /** The opened file: "Save as" opens in its folder where it can. */
    val openedUri: Uri? get() = source

    /** What "Save as" offers: an opened UYAP UDF saves as UDF or as Word, the rest as Word. */
    val saveAsFormats: List<ExportFormat>
        get() = if (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) == "udf") listOf(UDF_FORMAT, DOCX_FORMAT) else listOf(DOCX_FORMAT)

    /** A save waiting for the person's answer: the file would not keep [lost] (one line each). */
    class SaveWarning(val dest: Uri, val name: String, val lost: List<String>, val then: () -> Unit) {
        val ext: String get() = name.substringAfterLast('.', "")
    }

    /** Set when a save waits for "Save anyway" (see [SaveLossDialog]). */
    var saveWarning by mutableStateOf<SaveWarning?>(null)
        private set

    /** "Save anyway": the waiting save goes ahead. */
    fun confirmSaveWarning() {
        val w = saveWarning ?: return
        saveWarning = null
        save(w.dest, w.name, w.then, confirmed = true)
    }

    /** "Cancel": nothing is written. */
    fun dismissSaveWarning() {
        saveWarning?.let { android.util.Log.i(SAVE_LOG_TAG, "Word save cancelled: ${it.name} would not keep everything") }
        saveWarning = null
    }

    /**
     * Starts editing where the person is reading: the caret goes to the line at the top of the
     * screen ([y] points down page [page]) when it is not on one of the pages [shown], so the view
     * stays there instead of going back to the start of the document.
     */
    fun startEditing(page: Int = 0, y: Float = 0f, shown: IntRange = 0..0) {
        editing = true
        val at = caret?.page?.toInt()
        if (at != null && at in shown) return
        if (page == 0 && y < TOP_OF_DOCUMENT_PT) {
            command("caret.docStart", changes = false)
        } else {
            perform(changes = false) { it.tap(page.toUInt(), 1f, y + LINE_BELOW_TOP_PT, false) }
        }
    }

    fun stopEditing() {
        editing = false
    }

    /** Caret to (`x`, `y`) points on [page], or the selection extended there. */
    fun tap(page: Int, x: Float, y: Float, extend: Boolean = false) {
        if (!extend) keyboardAsks++
        perform(changes = false) { it.tap(page.toUInt(), x, y, extend) }
    }

    /** The word at (`x`, `y`) selected. */
    fun selectWord(page: Int, x: Float, y: Float) = perform(changes = false) {
        it.tap(page.toUInt(), x, y, false)
        it.execute("select.word", "")
    }

    /** Selects from (`ax`, `ay`) on [anchorPage] to (`x`, `y`) on [page] (dragging a selection handle). */
    fun selectBetween(anchorPage: Int, ax: Float, ay: Float, page: Int, x: Float, y: Float) = perform(changes = false) {
        it.tap(anchorPage.toUInt(), ax, ay, false)
        it.tap(page.toUInt(), x, y, true)
    }

    /** The selection extended to (`x`, `y`) on [page] (dragging after a long press). */
    fun extendTo(page: Int, x: Float, y: Float) = tap(page, x, y, extend = true)

    /** Ends a selection made while reading: the caret goes back to where it started. */
    fun clearSelection() = perform(changes = false) { d ->
        d.caret()?.let { c -> d.tap(c.page, c.x, c.top + c.height / 2, false) }
    }

    /** The selected text, handed to [onText] on the main thread (for the clipboard). */
    fun copy(onText: (String) -> Unit) {
        val d = doc ?: return
        viewModelScope.launch {
            val text = withContext(engine) { runCatching { d.selectedText() }.getOrDefault("") }
            if (text.isNotEmpty()) onText(text)
        }
    }

    /** Copy, then delete the selection. */
    fun cut(onText: (String) -> Unit) {
        copy { text ->
            onText(text)
            command("text.delete")
        }
    }

    /** Clipboard text at the caret; [html] keeps its formatting when the clipboard has it. */
    fun paste(text: String, html: String?) {
        val params = JSONObject().put("text", text)
        if (html != null) params.put("html", html)
        command("edit.paste", params.toString())
    }

    /** The picture at [uri] at the caret (made ready by [documentPicture]), its own size but no larger than fits on a page. */
    fun insertPicture(uri: Uri) {
        val app = getApplication<Application>()
        val d = doc ?: return
        viewModelScope.launch {
            // Read and made smaller before the engine is asked: the pages can be used meanwhile.
            val picture = withContext(Dispatchers.IO) { runCatching { documentPicture(app, uri) } }
            if (doc !== d) return@launch
            val ready = picture.getOrNull()
            if (ready == null) {
                tell(pictureProblem(app, picture.exceptionOrNull()))
                return@launch
            }
            perform(changes = true) {
                val data = android.util.Base64.encodeToString(ready.bytes, android.util.Base64.NO_WRAP)
                it.execute("insert.picture", JSONObject().put("data", data).put("width", pictureWidth(ready.width, ready.height)).toString())
            }
        }
    }

    /**
     * The table the caret is in (its cell texts and merged areas, for "Tabloyu Excel'e aktar"),
     * read on the engine thread and handed to [onTable] on the main thread; null outside a table.
     */
    fun caretTable(onTable: (DocTable?) -> Unit) {
        val d = doc
        if (d == null) {
            onTable(null)
            return
        }
        viewModelScope.launch {
            val table = withContext(engine) { runCatching { d.tableAtCaret() }.getOrNull() }
            onTable(table)
        }
    }

    fun insertTable(rows: Int, cols: Int) = command("insert.table", JSONObject().put("rows", rows).put("cols", cols).toString())

    /** Replaces every [find] with [with]; tells how it went. */
    fun replaceAll(find: String, with: String) = perform(changes = true) { d ->
        val before = d.find(find).map { it.index }.distinct().size
        d.execute("edit.replaceAll", JSONObject().put("text", find).put("with", with).toString())
        val app = getApplication<Application>()
        tellLater(app.resources.getQuantityString(R.plurals.replaced, before, before))
    }

    fun setSize(points: Float) = command("format.size", JSONObject().put("size", points.toDouble()).toString())

    fun setFont(name: String) = command("format.font", JSONObject().put("name", name).toString())

    /** What the keyboard did: [delete] characters before the caret removed, then [text] typed. */
    fun replaceTyped(delete: Int, text: String) = perform(changes = true, moves = false) { d ->
        // Typing while a picture is selected goes after it; it must not replace the picture.
        if (text.isNotEmpty() && d.objectSelected()) d.execute("caret.right", "")
        repeat(delete) { d.execute("text.backspace", "") }
        typeInto(d, text)
    }

    /** Typed text: lines become paragraphs. */
    fun type(text: String) = perform(changes = true) { d -> typeInto(d, text) }

    private fun typeInto(d: WordDocument, text: String) {
        text.replace("\r\n", "\n").split('\n').forEachIndexed { i, line ->
            if (i > 0) d.execute("text.newParagraph", "")
            if (line.isNotEmpty()) d.execute("text.insert", JSONObject().put("text", line).toString())
        }
    }

    /** Sizes the selected picture: [scale] percent of its size, [width] points, or its [original] size. */
    fun sizePicture(scale: Int? = null, width: Double? = null, original: Boolean = false) {
        val p = JSONObject()
        scale?.let { p.put("scale", it) }
        width?.let { p.put("width", it) }
        if (original) p.put("original", true)
        command("picture.size", p.toString())
    }

    /** The text colour, `RRGGBB` or `auto`. */
    fun setColor(hex: String) = command("format.color", JSONObject().put("color", hex).toString())

    /** The highlight behind the text: a highlighter colour name, or `none`. */
    fun setHighlight(name: String) = command("format.highlight", JSONObject().put("color", name).toString())

    /** Runs engine command [id]; [changes] says whether it can change the text or its look. */
    fun command(id: String, params: String = "", changes: Boolean = true) = perform(changes, what = id) { it.execute(id, params) }

    /** [moves] says whether the caret can move other than by the keyboard's own typing. */
    private fun perform(changes: Boolean, moves: Boolean = true, what: String = "yazma", op: (WordDocument) -> Unit) {
        val d = doc ?: return
        if (moves) inputEpoch++
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    // The edit with the new layout, measured by what it was (a command, typing).
                    Measurements.time("Word: $what") { op(d) }
                    val sizes = if (changes) (0u until d.pageCount()).map { d.pageSize(it).let { s -> s.width to s.height } } else null
                    val f = runCatching { JSONObject(d.execute("format.state", "")) }.getOrNull()
                    Edited(sizes, d.caret(), d.selection(), f?.let { formatOf(it) } ?: WordFormat(), d.isDirty(), d.selectedText().take(200), d.objectSelected(), d.selectedObjectBox())
                }
            }
            result.onSuccess { e ->
                caret = e.caret
                selection = e.selection
                format = e.format
                dirty = e.dirty
                selectedTextHint = e.selected
                objectSelected = e.objectSelected
                objectBox = e.objectBox
                e.sizes?.let(::pagesEdited)
            }
        }
    }

    /** A message from the engine thread, shown on the main thread. */
    private fun tellLater(text: String) {
        viewModelScope.launch { tell(text) }
    }

    private class Edited(
        val sizes: List<Pair<Float, Float>>?,
        val caret: WordCaret?,
        val selection: List<SearchHit>,
        val format: WordFormat,
        val dirty: Boolean,
        val selected: String,
        val objectSelected: Boolean,
        val objectBox: SearchHit?,
    )

    private fun formatOf(o: JSONObject) = WordFormat(
        bold = o.optBoolean("bold"),
        italic = o.optBoolean("italic"),
        underline = o.opt("underline").let { it == true || (it is String && it != "none" && it.isNotEmpty()) },
        size = (o.opt("size") as? Number)?.toFloat(),
        font = o.opt("font") as? String,
        color = (o.opt("color") as? String)?.takeIf { it.length == 6 },
    )

    /** Writes the document over the opened file, in its own format. */
    fun saveInPlace(then: () -> Unit = {}) {
        val uri = source ?: return
        save(uri, fileName, then)
    }

    /**
     * Writes the document into the new file [dest] named [name] (its extension picks the format).
     * When that format cannot keep everything (a UDF: some lists, links, its e-signature…), nothing is
     * written until the person answers [saveWarning]; [confirmed] is that answer.
     */
    fun save(dest: Uri, name: String, then: () -> Unit = {}, confirmed: Boolean = false) {
        val d = doc ?: return
        val app = getApplication<Application>()
        android.util.Log.i(SAVE_LOG_TAG, "Word save requested: $name, over the opened file=${dest == source}, read whole=${!incomplete}")
        val opened = source
        viewModelScope.launch {
            // Never over a file the engine did not read whole: what it left out would be lost. The
            // same file may come back from "Save as" under another address than it was opened by.
            if (incomplete && opened != null && (dest == opened || withContext(Dispatchers.IO) { FileOps.sameFile(app, dest, opened) })) {
                android.util.Log.i(SAVE_LOG_TAG, "Word save refused: $name was not read whole")
                tell(app.getString(R.string.save_over_incomplete))
                return@launch
            }
            if (!confirmed) {
                val lossCheck = withContext(engine) { runCatching { d.saveLosses(name) } }
                // A check that failed is not "nothing lost": the person is warned all the same.
                val texts = lossCheck.fold(
                    onSuccess = { lost -> lost.map { app.getString(saveLossText(it)) }.distinct() },
                    onFailure = { listOf(app.getString(R.string.save_loss_unknown)) },
                )
                if (texts.isNotEmpty()) {
                    val failure = lossCheck.exceptionOrNull()
                    if (failure != null) {
                        android.util.Log.w(SAVE_LOG_TAG, "Word save of $name asks first: the loss check failed", failure)
                    } else {
                        android.util.Log.i(SAVE_LOG_TAG, "Word save of $name asks first: it would not keep ${lossCheck.getOrNull()}")
                    }
                    saveWarning = SaveWarning(dest, name, texts, then)
                    return@launch
                }
            }
            val result = slowWork.showing {
                withContext(engine) {
                    runCatching {
                        // Made whole before the file is touched: a failure here leaves it as it was.
                        Measurements.time("Word: kaydetme") { d.exportFile(name) }.use { file ->
                            val size = file.size().toLong()
                            Diagnostics.event("Word kaydedildi: ${size / 1024} KB")
                            SafeSave.write(app, dest, name, file)
                            android.util.Log.i(SAVE_LOG_TAG, "Word save written: $name, $size bytes")
                            d.markSaved()
                            newOpenedFile(dest, name, size)
                        }
                    }
                }
            }
            result.exceptionOrNull()?.let { android.util.Log.w(SAVE_LOG_TAG, "Word save failed: $name", it) }
            if (result.isSuccess) {
                dirty = false
                savedCleanly()
                result.getOrNull()?.let { (shown, size) -> continueIn(dest, shown, size) }
                then()
            }
            tell(result.fold(onSuccess = { app.getString(R.string.saved) }, onFailure = { SafeSave.failedText(app, it) }))
        }
    }

    /**
     * Runs on the engine thread after [name] was written whole into [dest]. A new file in a format
     * WordCraft writes back (its shown name keeps the extension [name] was written as) becomes the
     * opened one, so the next "Save" writes over it; returns its shown name and size, else null.
     */
    private fun newOpenedFile(dest: Uri, name: String, size: Long): Pair<String, Long>? {
        val app = getApplication<Application>()
        if (dest == source || ArchiveFiles.isCacheCopy(app, dest)) return null
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val shown = runCatching { FileInfo.of(app.contentResolver, dest).name }.getOrNull() ?: return null
        if (ext !in IN_PLACE || shown.substringAfterLast('.', "").lowercase(Locale.ROOT) != ext) return null
        source = dest
        fileName = shown
        incomplete = false
        android.util.Log.i(SAVE_LOG_TAG, "Word goes on in the new file: $shown")
        return shown to size
    }

    override fun load(uri: Uri, name: String, size: Long): List<Pair<Float, Float>> {
        val app = getApplication<Application>()
        val pass = takePassword()
        val next = app.contentResolver.wholeFile(uri, size).use { file ->
            OfficeFonts.forWord(app)
            WordDocument.openFile(name, file, pass)
        }
        doc = next
        isProtected = next.hasPassword()
        filePassword = pass.takeIf { isProtected }
        source = uri
        fileName = name
        incomplete = next.openedIncomplete()
        return (0u until next.pageCount()).map { next.pageSize(it).let { s -> s.width to s.height } }
    }

    override val canProtect: Boolean get() = canCarryPassword(fileName)

    override fun protect(pass: String) = setPassword(pass)

    override fun unprotect() = setPassword(null)

    private fun setPassword(pass: String?) = perform(changes = false, what = "parola") {
        it.setPassword(pass)
        filePassword = pass
        isProtected = it.hasPassword()
        viewModelScope.launch { changed() }
    }

    override fun recoveryFile(): Pair<String, FileBytes>? = doc?.let { "recovery.docx" to it.exportFile("recovery.docx") }

    override fun restoreFrom(name: String, file: File): List<Pair<Float, Float>> {
        OfficeFonts.forWord(getApplication<Application>())
        val next = file.wholeFile().use { WordDocument.openFile(name, it, filePassword) }
        // The recovered edits go on over the opened file: a UDF keeps its other parts and says
        // again that its e-signature would go.
        doc?.let { runCatching { next.adoptOriginal(it) } }
        doc?.close()
        doc = next
        isProtected = next.hasPassword()
        // Recovered edits are not in the file yet: saving stays to be done.
        viewModelScope.launch { dirty = true }
        return (0u until next.pageCount()).map { next.pageSize(it).let { s -> s.width to s.height } }
    }

    /** WordCraft draws real dark pages: text and shapes flip lightness, pictures keep their colours. */
    override val drawsNight = true

    override fun renderPage(index: Int, widthPx: Int, night: Boolean): Bitmap? {
        val d = doc ?: return null
        val size = d.pageSize(index.toUInt())
        val raster = d.renderPage(index.toUInt(), widthPx / size.width, night)
        // The engine's premultiplied RGBA is exactly ARGB_8888's memory layout.
        return createBitmap(raster.width.toInt(), raster.height.toInt()).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(raster.pixels))
        }
    }

    override val searchable = true

    override val canReadAloud = true

    override fun openedNotice(): String? {
        val d = doc ?: return null
        // Read here, on the engine thread, as the document opens.
        attachments = runCatching { d.attachmentNames() }.getOrDefault(emptyList())
        val app = getApplication<Application>()
        // What opening left out comes first: it decides how the document can be saved.
        val losses = runCatching { d.losses() }.getOrDefault(emptyList()).map { app.getString(lossText(it)) }
        val inPlaceFormat = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in IN_PLACE
        val lost = if (losses.isEmpty() || !inPlaceFormat) losses else losses + app.getString(R.string.save_in_place_off)
        val notes = lost + d.notes() + listOfNotNull(if (d.isSigned()) app.getString(R.string.udf_signed) else null)
        return notes.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** The files an opened e-mail carries (empty for other documents). */
    var attachments by mutableStateOf<List<String>>(emptyList())
        private set

    /** Attachment [index] written into the cache, as an address other apps (and this one) can open. */
    suspend fun attachmentFile(index: Int): Uri? = withContext(engine) {
        runCatching {
            val d = doc ?: return@runCatching null
            val name = ArchiveReader.safeName(d.attachmentNames()[index])
            val dir = java.io.File(getApplication<Application>().cacheDir, "attachments").apply { mkdirs() }
            val f = java.io.File(dir, name).apply { writeBytes(d.attachment(index.toUInt())) }
            androidx.core.content.FileProvider.getUriForFile(getApplication(), ArchiveFiles.authority(getApplication()), f)
        }.getOrNull()
    }

    override val exportFormats = WORD_FORMATS

    override fun export(ext: String, name: String): FileBytes = doc?.exportFile(name) ?: error("no document")

    override fun pageTexts(): List<String> = doc?.pageTexts().orEmpty()

    /** One page's text (for a screen reader) without collecting every page's: cheap after each edit. */
    override fun pageText(index: Int): String = doc?.pageText(index.toUInt()).orEmpty()

    override fun findText(query: String): List<FoundRect> =
        doc?.find(query).orEmpty().map { FoundRect(it.index.toInt(), it.page.toInt(), it.x, it.y, it.x + it.width, it.y + it.height) }

    override fun release() {
        doc?.close()
        doc = null
        filePassword = null
        source = null
        incomplete = false
        viewModelScope.launch {
            saveWarning = null
            editing = false
            caret = null
            selection = emptyList()
            dirty = false
        }
    }
}

/** What the person is told for each thing opening left out. */
private fun lossText(loss: WordLoss): Int = when (loss) {
    WordLoss.DAMAGED -> R.string.word_loss_damaged
    WordLoss.OTHER_FORMAT -> R.string.word_loss_other_format
    WordLoss.NOTES -> R.string.word_loss_notes
    WordLoss.COMMENTS -> R.string.word_loss_comments
    WordLoss.SHAPES -> R.string.word_loss_shapes
    WordLoss.OBJECTS -> R.string.word_loss_objects
    WordLoss.PICTURES -> R.string.word_loss_pictures
    WordLoss.FORMS -> R.string.word_loss_forms
    WordLoss.WEB_CONTENT -> R.string.word_loss_web
    WordLoss.FORMATTING -> R.string.word_loss_formatting
    WordLoss.SIGNATURE -> R.string.save_loss_signature
    WordLoss.OTHER -> R.string.word_loss_other
}

/** What the person is told, before saving, for each thing the saved file would not keep. */
private fun saveLossText(loss: WordLoss): Int = when (loss) {
    WordLoss.DAMAGED -> R.string.save_loss_damaged
    WordLoss.NOTES -> R.string.save_loss_notes
    WordLoss.COMMENTS -> R.string.save_loss_comments
    WordLoss.SHAPES -> R.string.save_loss_shapes
    WordLoss.OBJECTS -> R.string.save_loss_objects
    WordLoss.PICTURES -> R.string.save_loss_pictures
    WordLoss.FORMS -> R.string.save_loss_forms
    WordLoss.FORMATTING -> R.string.save_loss_formatting
    WordLoss.SIGNATURE -> R.string.save_loss_signature
    WordLoss.OTHER_FORMAT, WordLoss.WEB_CONTENT, WordLoss.OTHER -> R.string.save_loss_other
}

/** Pictures go in this wide and this high (points) at most: a little under what an A4 page has room for. */
private const val PICTURE_WIDTH_PT = 400.0
private const val PICTURE_HEIGHT_PT = 560.0

/** How wide (points) a picture of [width] × [height] pixels goes in: its own size, 96 pixels an inch as Word has it, unless a page has no room for that. */
internal fun pictureWidth(width: Int, height: Int): Double = minOf(width * 0.75, PICTURE_WIDTH_PT, PICTURE_HEIGHT_PT * width / height)

/** Scrolled down less than this (points), the first page counts as being at the document's start. */
private const val TOP_OF_DOCUMENT_PT = 40f

/** Editing starts on the line this far (points) below the top of the screen: the first one seen whole. */
private const val LINE_BELOW_TOP_PT = 24f

/** Formats the engine writes back without losing what it read. */
private val IN_PLACE = setOf("docx", "docm", "odt", "rtf", "md", "txt", "html", "htm", "udf")
