package org.mobileofficefree.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.DocTable
import org.mobileofficefree.engine.FileBytes
import org.mobileofficefree.engine.SlideCellFormat
import org.mobileofficefree.engine.SlideCellRange
import org.mobileofficefree.engine.SlideCellState
import org.mobileofficefree.engine.SlideFindHit
import org.mobileofficefree.engine.SlideObject
import org.mobileofficefree.engine.SlideObjectKind
import org.mobileofficefree.engine.SlideTableEdit
import org.mobileofficefree.engine.SlideTableInfo
import org.mobileofficefree.engine.SlideTableOptions
import org.mobileofficefree.engine.SlideTableStyle
import org.mobileofficefree.engine.SlideText
import org.mobileofficefree.engine.SlidesDocument
import org.mobileofficefree.engine.keepSlidePictures

/** Presentations (PPTX, PPSX, POTX) drawn by the DeckCraft renderer, one slide per page. */
class SlidesViewModel(app: Application) : PagedViewModel(app, DocumentKind.SLIDES) {
    private var doc: SlidesDocument? = null
    @Volatile private var source: Uri? = null
    @Volatile private var fileName = ""
    /**
     * Opening left out something the file holds (a slide, master or picture DeckCraft could not
     * read): saving over [source] would delete it, so only "Save as" is offered.
     */
    @Volatile private var incomplete = false

    /** Editing: a tap on a slide opens the text under it; the bar adds, copies and deletes slides. */
    var editing by mutableStateOf(false)
    var dirty by mutableStateOf(false)
        private set
    /** The text being edited: its slide and shape. */
    var editingText by mutableStateOf<Pair<Int, SlideText>?>(null)
        private set

    override val hasUnsavedChanges: Boolean get() = dirty

    /** Saving writes the opened file again for the formats DeckCraft writes. */
    val savesInPlace: Boolean get() = inPlaceBlock == null && source != null

    /**
     * Why "Save" cannot write over the opened file, in one line (null when it can): not read
     * whole, a .ppt/.odp saved as PPTX, or a temporary copy in the app's cache.
     */
    val inPlaceBlock: String?
        get() {
            val app = getApplication<Application>()
            return when {
                incomplete -> app.getString(R.string.save_blocked_incomplete)
                !isPowerPoint(fileName) -> app.getString(R.string.save_blocked_format, fileName.substringAfterLast('.', "").uppercase(Locale.ROOT), "PPTX")
                source?.let { ArchiveFiles.isCacheCopy(app, it) } == true -> app.getString(R.string.save_blocked_copy)
                else -> null
            }
        }

    /**
     * The opened file's extension ("ppt", "odp") when DeckCraft cannot write it back in that
     * format: "Save" first explains that a new .pptx copy is made and the original stays as it is.
     */
    val convertsOnSave: String?
        get() = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT).takeIf { source != null && !isPowerPoint(fileName) }

    /** Opening left something out: said again when "Save" makes a new copy. */
    val isIncomplete: Boolean get() = incomplete

    /** The opened file: "Save as" opens in its folder where it can. */
    val openedUri: Uri? get() = source

    private fun isPowerPoint(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("pptx", "ppsx", "potx")

    /** The text shape at (`x`, `y`) points on [slide], front-most first, offered for editing. */
    fun tapText(slide: Int, x: Float, y: Float, objectId: UInt? = null) {
        val d = doc ?: return
        viewModelScope.launch {
            val hit = withContext(engine) {
                slideTextAt(runCatching { d.textShapes(slide.toUInt()) }.getOrDefault(emptyList()), x, y, objectId)
            }
            editingText = hit?.let { slide to it }
            if (hit == null) tell(getApplication<Application>().getString(R.string.slide_no_text_here))
        }
    }

    /** The object picked on a slide (to move, resize, delete or retype), and where it was tapped. */
    var picked by mutableStateOf<Pair<Int, SlideObject>?>(null)
        private set
    private var pickedAt = 0f to 0f

    /** Picks the object at (`x`, `y`) points on [slide]: the smallest box under the finger. */
    fun pickAt(slide: Int, x: Float, y: Float) {
        val d = doc ?: return
        viewModelScope.launch {
            val hit = withContext(engine) {
                runCatching { d.objects(slide.toUInt()) }.getOrDefault(emptyList())
                    .filter { x >= it.x && x <= it.x + it.width && y >= it.y && y <= it.y + it.height }
                    .minByOrNull { it.width * it.height }
            }
            pickedAt = x to y
            if (hit?.id != picked?.second?.id || hit?.kind != SlideObjectKind.TABLE) closeTableSheet()
            picked = hit?.let { slide to it }
            pickedLook = null
            // In a table: the cell under the finger is framed too (its text is what Edit text opens).
            pickedCell = if (hit?.kind == SlideObjectKind.TABLE) withContext(engine) {
                runCatching { d.textShapes(slide.toUInt()) }.getOrDefault(emptyList())
                    .firstOrNull { it.id == hit.id && it.row >= 0 && x >= it.x && x <= it.x + it.width && y >= it.y && y <= it.y + it.height }
            } else null
            pickedBold = hit != null && withContext(engine) { runCatching { d.textIsBold(slide.toUInt(), hit.id) }.getOrDefault(false) }
            if (hit != null) refreshLook(slide, hit)
        }
    }

    /** The table cell tapped in a picked table (its box in points), framed on the slide. */
    var pickedCell by mutableStateOf<org.mobileofficefree.engine.SlideText?>(null)
        private set

    /** The picked object on its own and the slide behind it, for dragging it (see [ObjectFrame]). */
    var pickedLook by mutableStateOf<ObjectLook?>(null)
        private set

    /**
     * Draws the slide with and without object [o] and keeps the difference as [pickedLook]. Until
     * it is ready the screen uses a piece of the page; a look made for the object where it was
     * before (an older move) is never shown.
     */
    private fun refreshLook(slide: Int, o: SlideObject) {
        val d = doc ?: return
        val id = o.id
        pickedLook = null
        viewModelScope.launch {
            val look = withContext(engine) {
                runCatching {
                    val scale = LOOK_WIDTH_PX / d.slideSize().width
                    Measurements.time("Sunu: nesne görüntüsü (sürükleme için)") {
                        val full = d.renderSlide(slide.toUInt(), scale).toBitmap()
                        val without = d.renderSlideWithout(slide.toUInt(), id, scale).toBitmap()
                        objectSnapshot(full, without).also { full.recycle() }
                    }
                }.getOrNull()
            }
            if (picked?.second == o) pickedLook = look
        }
    }

    private fun org.mobileofficefree.engine.Raster.toBitmap(): Bitmap =
        createBitmap(width.toInt(), height.toInt()).apply { copyPixelsFromBuffer(ByteBuffer.wrap(pixels)) }

    fun dropPick() {
        closeTableSheet()
        picked = null
        pickedLook = null
        pickedCell = null
    }

    /** Whether the picked object has text to retype. */
    val pickedHasText: Boolean
        get() = picked?.second?.kind.let { it == SlideObjectKind.TEXT || it == SlideObjectKind.TABLE }

    /** Opens the text of the picked object (for a table, the cell that was tapped). */
    fun editPickedText() {
        val (slide, o) = picked ?: return
        val (x, y) = pickedAt
        // Tapped before a move: aim at the same spot of the object where it is now.
        tapText(slide, x.coerceIn(o.x, o.x + o.width), y.coerceIn(o.y, o.y + o.height), o.id)
    }

    /**
     * Moves the picked object by (`dx`, `dy`) points, scales it by [scale] about its centre and
     * turns it [turn] degrees clockwise.
     */
    fun placePicked(dx: Double, dy: Double, scale: Double = 1.0, turn: Double = 0.0) {
        val (slide, o) = picked ?: return
        pickedAt = (pickedAt.first + dx.toFloat()) to (pickedAt.second + dy.toFloat())
        change(slide) {
            it.placeObject(slide.toUInt(), o.id, dx, dy, scale, turn)
            val now = it.objects(slide.toUInt()).firstOrNull { n -> n.id == o.id }
            viewModelScope.launch {
                picked = now?.let { n -> slide to n }
                if (now != null) refreshLook(slide, now)
            }
            null
        }
    }

    /** A new text box reading [text] in the middle of [slide], picked so it can be moved at once. */
    fun addTextBox(slide: Int, text: String) {
        change(slide) {
            val id = it.addTextBox(slide.toUInt(), text)
            pickLater(it, slide, id)
            slide
        }
    }

    /**
     * The picture at [uri] in the middle of [slide], picked. Photos over 2560 pixels are made
     * smaller, and pictures other than PNG and JPEG (HEIC, WebP…) are stored as JPEG.
     */
    fun addPicture(slide: Int, uri: Uri) {
        val app = getApplication<Application>()
        change(slide) {
            val bytes = app.contentResolver.openInputStream(uri)?.use { s -> s.readBytes() } ?: error("no data")
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error(app.getString(R.string.slide_picture_unreadable))
            val png = bytes.size > 4 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
            val jpeg = bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
            val big = maxOf(bounds.outWidth, bounds.outHeight) > MAX_PICTURE_PX
            val (data, w, h) = if ((png || jpeg) && !big) {
                Triple(bytes, bounds.outWidth, bounds.outHeight)
            } else {
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PICTURE_PX) sample *= 2
                val decoded = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                    ?: error(app.getString(R.string.slide_picture_unreadable))
                val k = minOf(1f, MAX_PICTURE_PX.toFloat() / maxOf(decoded.width, decoded.height))
                val scaled = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(decoded, (decoded.width * k).toInt().coerceAtLeast(1), (decoded.height * k).toInt().coerceAtLeast(1), true) else decoded
                val out = java.io.ByteArrayOutputStream()
                // A PNG keeps its transparency; anything else becomes a JPEG.
                scaled.compress(if (png) android.graphics.Bitmap.CompressFormat.PNG else android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
                Triple(out.toByteArray(), scaled.width, scaled.height)
            }
            val id = it.addPicture(slide.toUInt(), data, w.toUInt(), h.toUInt())
            pickLater(it, slide, id)
            slide
        }
    }

    /** Runs on the engine thread: picks object [id] of [slide] once the change shows. */
    private fun pickLater(d: SlidesDocument, slide: Int, id: UInt) {
        val o = d.objects(slide.toUInt()).firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            pickedAt = (o.x + o.width / 2) to (o.y + o.height / 2)
            picked = slide to o
            refreshLook(slide, o)
        }
    }

    /** Whether the picked object's text starts bold (for the bold button). */
    var pickedBold by mutableStateOf(false)
        private set

    /** A new shape (PowerPoint's name, e.g. "ellipse") in the middle of [slide], picked. */
    fun addShape(slide: Int, preset: String) {
        change(slide) {
            val id = it.addShape(slide.toUInt(), preset, SHAPE_BLUE)
            pickLater(it, slide, id)
            slide
        }
    }

    /** A copy of the picked object, picked in its place. */
    fun duplicatePicked() {
        val (slide, o) = picked ?: return
        change(slide) {
            val id = it.duplicateObject(slide.toUInt(), o.id)
            pickLater(it, slide, id)
            null
        }
    }

    /** The picked object moved to slide [to] (same place, on top), picked there and shown. */
    fun movePickedTo(to: Int) {
        val (slide, o) = picked ?: return
        if (to == slide) return
        picked = null
        pickedLook = null
        change {
            val id = it.moveObjectToSlide(slide.toUInt(), o.id, to.toUInt())
            pickLater(it, to, id)
            to
        }
    }

    /** The picked object brought in front of the others ([front]) or sent behind them. */
    fun arrangePicked(front: Boolean) = restyle { d, slide, id -> d.arrangeObject(slide, id, front) }

    /** Changes the look of the picked object's text or box. */
    fun stylePicked(style: org.mobileofficefree.engine.SlideStyle) = restyle { d, slide, id -> d.styleObject(slide, id, style) }

    // The "Tablo" sheet: the picked table's style, options, rows and columns and the look of
    // the selected cells. Every change is an engine command (mo-deck), one undo step each.

    /** Whether the "Tablo" sheet is open for the picked table (cells are then selected on the slide). */
    var tableSheet by mutableStateOf(false)
        private set
    /** The picked table's size, style and options. */
    var tableInfo by mutableStateOf<SlideTableInfo?>(null)
        private set
    /** The built-in styles with previews in the slide's theme and the table's options. */
    var tableStyles by mutableStateOf<List<SlideTableStyle>>(emptyList())
        private set
    /** The table's cells and where they are on the slide (points), for selecting them. */
    var tableCells by mutableStateOf<List<SlideText>>(emptyList())
        private set
    /** The selected cells; actions in the sheet apply to them. */
    var tableRange by mutableStateOf<SlideCellRange?>(null)
        private set
    /** How the selection's first cell looks (bold, alignment, merged…). */
    var cellState by mutableStateOf<SlideCellState?>(null)
        private set
    /** Where a drag selection started. */
    private var rangeAnchor = 0 to 0

    /** Opens the "Tablo" sheet for the picked table, the tapped cell selected. */
    fun openTableSheet() {
        val (slide, o) = picked ?: return
        if (o.kind != SlideObjectKind.TABLE) return
        val cell = pickedCell
        val r = if (cell != null && cell.row >= 0) range(cell.row, cell.col, cell.row, cell.col) else range(0, 0, 0, 0)
        tableRange = r
        rangeAnchor = r.firstRow.toInt() to r.firstCol.toInt()
        tableSheet = true
        refreshTable(slide, o.id, styles = true)
    }

    /**
     * The picked table's cell texts and merged areas (for "Tabloyu Excel'e aktar"), read on the
     * engine thread and handed to [onTable] on the main thread; null when no table is picked.
     */
    fun pickedTableCells(onTable: (DocTable?) -> Unit) {
        val p = picked
        val d = doc
        if (p == null || d == null || p.second.kind != SlideObjectKind.TABLE) {
            onTable(null)
            return
        }
        val (slide, o) = p
        viewModelScope.launch {
            val table = withContext(engine) { runCatching { d.tableCells(slide.toUInt(), o.id) }.getOrNull() }
            onTable(table)
        }
    }

    fun closeTableSheet() {
        tableSheet = false
        tableInfo = null
        tableCells = emptyList()
        tableStyles = emptyList()
        tableRange = null
        cellState = null
    }

    private fun range(r0: Int, c0: Int, r1: Int, c1: Int) =
        SlideCellRange(minOf(r0, r1).toUInt(), minOf(c0, c1).toUInt(), maxOf(r0, r1).toUInt(), maxOf(c0, c1).toUInt())

    /** The table cell (row, column) at (`x`, `y`) points on the slide, or null outside the table. */
    fun cellAt(x: Float, y: Float): Pair<Int, Int>? =
        tableCells.firstOrNull { x >= it.x && x <= it.x + it.width && y >= it.y && y <= it.y + it.height }?.let { it.row to it.col }

    /** Selects one cell (a tap, or the start of a drag). */
    fun selectCell(row: Int, col: Int) {
        rangeAnchor = row to col
        setRange(range(row, col, row, col))
    }

    /** Stretches the selection from where it started to (`row`, `col`) (a drag). */
    fun extendSelection(row: Int, col: Int) {
        val r = range(rangeAnchor.first, rangeAnchor.second, row, col)
        if (r != tableRange) setRange(r)
    }

    /** Moves a one-cell selection by (`dr`, `dc`), for screen readers and keyboards. */
    fun moveSelection(dr: Int, dc: Int) {
        val info = tableInfo ?: return
        val cur = tableRange ?: return
        val r = (cur.firstRow.toInt() + dr).coerceIn(0, info.rows.toInt() - 1)
        val c = (cur.firstCol.toInt() + dc).coerceIn(0, info.cols.toInt() - 1)
        selectCell(r, c)
    }

    /** Selects the whole table, or the selection's whole rows ([rows]) or columns. */
    fun selectWhole(rows: Boolean?) {
        val info = tableInfo ?: return
        val cur = tableRange ?: return
        val lastRow = info.rows.toInt() - 1
        val lastCol = info.cols.toInt() - 1
        val r = when (rows) {
            null -> range(0, 0, lastRow, lastCol)
            true -> range(cur.firstRow.toInt(), 0, cur.lastRow.toInt(), lastCol)
            false -> range(0, cur.firstCol.toInt(), lastRow, cur.lastCol.toInt())
        }
        setRange(r)
        rangeAnchor = r.firstRow.toInt() to r.firstCol.toInt()
    }

    private fun setRange(r: SlideCellRange) {
        tableRange = r
        val (slide, o) = picked ?: return
        val d = doc ?: return
        viewModelScope.launch {
            val st = withContext(engine) { runCatching { d.cellState(slide.toUInt(), o.id, r.firstRow, r.firstCol) }.getOrNull() }
            if (tableRange == r) cellState = st
        }
    }

    /** Reads the table again after a change (on the main thread; the engine work on its thread). */
    private fun refreshTable(slide: Int, id: UInt, styles: Boolean) {
        val d = doc ?: return
        viewModelScope.launch {
            val fresh = withContext(engine) {
                runCatching {
                    val info = d.tableInfo(slide.toUInt(), id)
                    val cells = d.textShapes(slide.toUInt()).filter { it.id == id && it.row >= 0 }
                    val list = if (styles) d.tableStyles(slide.toUInt(), id) else null
                    Triple(info, cells, list)
                }.getOrNull()
            }
            if (fresh == null) {
                closeTableSheet()
                return@launch
            }
            val (info, cells, list) = fresh
            tableInfo = info
            tableCells = cells
            if (list != null) tableStyles = list
            // The selection stays inside the table as it is now.
            val r = tableRange ?: range(0, 0, 0, 0)
            val maxR = info.rows.toInt() - 1
            val maxC = info.cols.toInt() - 1
            setRange(range(minOf(r.firstRow.toInt(), maxR), minOf(r.firstCol.toInt(), maxC), minOf(r.lastRow.toInt(), maxR), minOf(r.lastCol.toInt(), maxC)))
        }
    }

    /**
     * Runs a table command on the engine thread; it may return the cells to select after it.
     * [styles] reads the style previews again (they follow the table's options).
     */
    private fun tableChange(styles: Boolean = false, op: (SlidesDocument, UInt, UInt, SlideCellRange) -> SlideCellRange?) {
        val (slide, o) = picked ?: return
        val sel = tableRange ?: range(0, 0, 0, 0)
        change(slide) {
            val next = op(it, slide.toUInt(), o.id, sel)
            val now = it.objects(slide.toUInt()).firstOrNull { n -> n.id == o.id }
            viewModelScope.launch {
                if (next != null) {
                    tableRange = next
                    rangeAnchor = next.firstRow.toInt() to next.firstCol.toInt()
                }
                if (now != null) {
                    picked = slide to now
                    refreshLook(slide, now)
                }
                refreshTable(slide, o.id, styles)
            }
            null
        }
    }

    /** Gives the picked table the built-in style [id] (its options stay). */
    fun tableStylePicked(id: String) = tableChange(styles = false) { d, slide, o, _ -> d.setTableStyle(slide, o, id); null }

    /** Turns the parts of the table's style on or off (header row, total row, bands…). */
    fun setTableOptions(options: SlideTableOptions) = tableChange(styles = true) { d, slide, o, _ -> d.setTableOptions(slide, o, options); null }

    /** Inserts or deletes rows or columns, merges or splits cells, or evens them out at the selection. */
    fun editTable(edit: SlideTableEdit) = tableChange { d, slide, o, sel -> d.editTable(slide, o, sel, edit) }

    /** Changes the look of the selected cells. */
    fun formatCells(format: SlideCellFormat) = tableChange { d, slide, o, sel -> d.formatCells(slide, o, sel, format); null }

    /** Undo and redo while the sheet is open: the table stays picked. */
    fun tableUndo() = tableChange(styles = true) { d, _, _, _ -> d.undo(); null }

    fun tableRedo() = tableChange(styles = true) { d, _, _, _ -> d.redo(); null }

    private fun restyle(op: (SlidesDocument, UInt, UInt) -> Unit) {
        val (slide, o) = picked ?: return
        change(slide) {
            op(it, slide.toUInt(), o.id)
            val bold = it.textIsBold(slide.toUInt(), o.id)
            pickLater(it, slide, o.id)
            viewModelScope.launch { pickedBold = bold }
            null
        }
    }

    /**
     * The picked object given the box centred on (`cx`, `cy`), `w`×`h` points (pulled from a
     * side): text flows anew in it, a picture or shape stretches.
     */
    fun setPickedBox(cx: Double, cy: Double, w: Double, h: Double) {
        val (slide, o) = picked ?: return
        change(slide) {
            it.setObjectBox(slide.toUInt(), o.id, cx - w / 2, cy - h / 2, w, h)
            val now = it.objects(slide.toUInt()).firstOrNull { n -> n.id == o.id }
            viewModelScope.launch {
                picked = now?.let { n -> slide to n }
                if (now != null) refreshLook(slide, now)
            }
            null
        }
    }

    fun deletePicked() {
        val (slide, o) = picked ?: return
        closeTableSheet()
        picked = null
        change(slide) {
            it.deleteObject(slide.toUInt(), o.id)
            null
        }
    }

    fun cancelText() {
        editingText = null
    }

    fun setText(text: String) {
        val (slide, shape) = editingText ?: return
        editingText = null
        change(slide) {
            if (shape.row >= 0) it.setCellText(slide.toUInt(), shape.id, shape.row.toUInt(), shape.col.toUInt(), text) else it.setText(slide.toUInt(), shape.id, text)
            null
        }
    }

    /** A slide to scroll to after an edit (the new or moved one), consumed by the screen. */
    var goTo by mutableStateOf<Int?>(null)

    fun newSlide(after: Int) = change { it.newSlide(after.toUInt()).toInt() }

    fun duplicateSlide(slide: Int) = change { it.duplicateSlide(slide.toUInt()).toInt() }

    fun deleteSlide(slide: Int) = change {
        it.deleteSlide(slide.toUInt())
        (slide - 1).coerceAtLeast(0)
    }

    fun moveSlide(from: Int, to: Int) = change {
        it.moveSlide(from.toUInt(), to.toUInt())
        to
    }

    /** Whether a change can be taken back, or made again. */
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    /** Takes back the last change (the picked object is let go: it may be gone). */
    fun undo() {
        closeTableSheet()
        picked = null
        pickedLook = null
        change { it.undo(); null }
    }

    fun redo() {
        closeTableSheet()
        picked = null
        pickedLook = null
        change { it.redo(); null }
    }

    /** Runs [op] on the engine thread (it may name a slide to show) and shows the slides as they are now. */
    private fun change(only: Int? = null, op: (SlidesDocument) -> Int?) {
        val d = doc ?: return
        // An edit may move or change the table: its tapped cell is no longer framed.
        pickedCell = null
        val app = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val show = Measurements.time("Sunu: düzenleme") { op(d) }
                    val size = d.slideSize()
                    Triple(List(d.slideCount().toInt()) { size.width to size.height }, show, d.canUndo() to d.canRedo())
                }
            }
            result.fold(
                onSuccess = { (pages, show, history) ->
                    canUndo = history.first
                    canRedo = history.second
                    dirty = true
                    pagesEdited(pages, only)
                    if (show != null) goTo = show
                    // The find bar's matches follow the edited text.
                    if (query.isNotBlank()) search(query)
                },
                onFailure = { tell(app.getString(R.string.pdf_edit_failed, it.message ?: "")) },
            )
        }
    }

    fun saveInPlace(then: () -> Unit = {}) {
        source?.let { save(it, fileName, then) }
    }

    /** Writes the presentation into [dest] named [name] (PPTX, PPSX or POTX by its extension). */
    fun save(dest: Uri, name: String, then: () -> Unit = {}) {
        val d = doc ?: return
        val app = getApplication<Application>()
        android.util.Log.i(SAVE_LOG_TAG, "Slides save requested: $name, over the opened file=${dest == source}, read whole=${!incomplete}")
        val opened = source
        viewModelScope.launch {
            // Never over a file DeckCraft did not read whole: what it left out would be lost. The
            // same file may come back from "Save as" under another address than it was opened by.
            if (incomplete && opened != null && (dest == opened || withContext(Dispatchers.IO) { FileOps.sameFile(app, dest, opened) })) {
                android.util.Log.i(SAVE_LOG_TAG, "Slides save refused: $name was not read whole")
                tell(app.getString(R.string.save_over_incomplete))
                return@launch
            }
            val result = slowWork.showing {
                withContext(engine) {
                    runCatching {
                        // Made whole before the file is touched: a failure here leaves it as it was.
                        Measurements.time("Sunu: kaydetme") { d.saveFile(name) }.use { file ->
                            val size = file.size().toLong()
                            Diagnostics.event("Sunu kaydedildi: ${size / 1024} KB")
                            SafeSave.write(app, dest, name, file)
                            android.util.Log.i(SAVE_LOG_TAG, "Slides save written: $name, $size bytes")
                            newOpenedFile(dest, name, size)
                        }
                    }
                }
            }
            result.exceptionOrNull()?.let { android.util.Log.w(SAVE_LOG_TAG, "Slides save failed: $name", it) }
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
     * Runs on the engine thread after [name] was written whole into [dest]. A new PPTX/PPSX/POTX
     * (its shown name keeps the extension [name] was written as) becomes the opened file, so the
     * next "Save" writes over it; returns its shown name and size, else null.
     */
    private fun newOpenedFile(dest: Uri, name: String, size: Long): Pair<String, Long>? {
        val app = getApplication<Application>()
        if (dest == source || ArchiveFiles.isCacheCopy(app, dest)) return null
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val shown = runCatching { FileInfo.of(app.contentResolver, dest).name }.getOrNull() ?: return null
        if (!isPowerPoint(name) || shown.substringAfterLast('.', "").lowercase(Locale.ROOT) != ext) return null
        source = dest
        fileName = shown
        incomplete = false
        android.util.Log.i(SAVE_LOG_TAG, "Slides go on in the new file: $shown")
        return shown to size
    }

    /** What the engine could not keep when it read the file (an .odp's styles, a .ppt's pictures…). */
    override fun openedNotice(): String? {
        val d = doc ?: return null
        val app = getApplication<Application>()
        // A .ppt or .odp is always saved as a new PPTX, so its conversion needs no warning here.
        val lost = if (incomplete && isPowerPoint(fileName)) listOf(app.getString(R.string.slides_incomplete), app.getString(R.string.save_in_place_off)) else emptyList()
        return (lost + d.warnings()).takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    override val canProtect: Boolean get() = canCarryPassword(fileName)

    override fun protect(pass: String) = setPassword(pass)

    override fun unprotect() = setPassword(null)

    private fun setPassword(pass: String?) {
        val d = doc ?: return
        viewModelScope.launch {
            withContext(engine) {
                d.setPassword(pass)
                filePassword = pass
            }
            isProtected = pass != null
            dirty = true
            changed()
        }
    }

    override fun recoveryFile(): Pair<String, FileBytes>? = doc?.let { "recovery.pptx" to it.saveFile("recovery.pptx") }

    override fun restoreFrom(name: String, file: File): List<Pair<Float, Float>> {
        OfficeFonts.forSlides(getApplication<Application>())
        val next = file.wholeFile().use { SlidesDocument.openFile(it, filePassword) }
        doc?.close()
        doc = next
        isProtected = next.hasPassword()
        viewModelScope.launch {
            dirty = true
            picked = null
            pickedLook = null
        }
        val size = next.slideSize()
        return List(next.slideCount().toInt()) { size.width to size.height }
    }

    override fun load(uri: Uri, name: String, size: Long): List<Pair<Float, Float>> {
        val app = getApplication<Application>()
        val pass = takePassword()
        // The engine keeps the slides' pictures decoded, on top of the pages this class keeps.
        keepSlidePictures(cacheBudget.toULong())
        val next = app.contentResolver.wholeFile(uri, size).use { file ->
            OfficeFonts.forSlides(app)
            SlidesDocument.openFile(file, pass)
        }
        doc = next
        isProtected = next.hasPassword()
        filePassword = pass.takeIf { isProtected }
        source = uri
        fileName = name
        incomplete = next.openedIncomplete()
        val slide = next.slideSize()
        return List(next.slideCount().toInt()) { slide.width to slide.height }
    }

    override fun renderPage(index: Int, widthPx: Int, night: Boolean): Bitmap? {
        val d = doc ?: return null
        val raster = d.renderSlide(index.toUInt(), widthPx / d.slideSize().width)
        // The renderer's premultiplied RGBA is exactly ARGB_8888's memory layout.
        return createBitmap(raster.width.toInt(), raster.height.toInt()).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(raster.pixels))
        }
    }

    /** The slide's texts in reading order: top to bottom, then left to right (a table row by row). */
    override fun pageText(index: Int): String =
        doc?.textShapes(index.toUInt()).orEmpty()
            .sortedWith(compareBy({ it.y }, { it.x }))
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    /** Makes [slide]'s speaker notes read [text]. */
    fun setNotes(slide: Int, text: String) = change(slide) {
        it.setNotes(slide.toUInt(), text)
        null
    }

    /** The speaker notes of [slide] (empty when it has none). Runs on the engine thread. */
    suspend fun notes(slide: Int): String =
        withContext(engine) { runCatching { doc?.notes(slide.toUInt()) }.getOrNull().orEmpty() }

    // Find ("Bul"): the engine's find over every slide's shapes, table cells, groups and speaker
    // notes, with the Turkish folding of the search inside files (docs/ICERIK-ARAMA.md). The
    // screen's search bar shows the count and steps through the matches; each match frames its
    // shape (or cell) on its slide.

    override val searchable = true

    /** The matches of the last find, in the order [findText] numbered them. */
    @Volatile private var slideHits: List<SlideFindHit> = emptyList()

    /** Match [index] of the last find (its slide, shape, place in the text and a snippet), or null. */
    fun slideHit(index: Int): SlideFindHit? = slideHits.getOrNull(index)

    override fun findText(query: String): List<FoundRect> {
        val d = doc ?: return emptyList()
        val hits = d.findText(query, MAX_FIND.toUInt())
        slideHits = hits
        val size = d.slideSize()
        return hits.mapIndexed { index, h ->
            val slide = h.slide.toInt()
            if (h.notes) {
                // In the speaker notes: nothing to frame; the slide is shown (its bottom edge).
                FoundRect(index, slide, 0f, size.height, 0f, size.height)
            } else {
                FoundRect(index, slide, h.x, h.y, h.x + h.width, h.y + h.height)
            }
        }
    }

    /**
     * Every place find finds [find] made to read [with] ("Tümünü değiştir"), as one undo step;
     * the text around keeps its formatting. Says how many places changed and finds again.
     */
    fun replaceAll(find: String, with: String) {
        if (find.isBlank()) return
        val app = getApplication<Application>()
        change {
            val n = it.replaceAll(find, with).toInt()
            viewModelScope.launch { tell(app.resources.getQuantityString(R.plurals.replaced, n, n)) }
            null
        }
    }

    override val exportFormats = listOf(PDF_FORMAT)

    override fun export(ext: String, name: String): FileBytes = doc?.exportPdfFile() ?: error("no document")

    override fun release() {
        doc?.close()
        doc = null
        filePassword = null
        source = null
        incomplete = false
        viewModelScope.launch {
            editing = false
            dirty = false
            editingText = null
            picked = null
            pickedLook = null
            canUndo = false
            canRedo = false
        }
    }
}

/** Pictures added to slides are made at most this many pixels on their long side. */
private const val MAX_PICTURE_PX = 2560

/** New shapes' colour (Office blue), changed with Fill afterwards. */
private const val SHAPE_BLUE = 0x4472C4u

/** Find in slides stops after this many matches. */
private const val MAX_FIND = 2_000

/** How wide (pixels) a slide is drawn to cut a picked object out of it. */
private const val LOOK_WIDTH_PX = 1080f
