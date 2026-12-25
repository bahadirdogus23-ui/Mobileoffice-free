package org.mobileofficefree.app

import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.abs
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.horizontalScrollAxisRange
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.scrollBy
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.mobileofficefree.engine.CellLook
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import kotlin.math.min
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import androidx.compose.foundation.focusable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key as pressedKey
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Excel's sheet size; the grid never scrolls past it. */
private const val MAX_ROWS = 1_048_576
private const val MAX_COLS = 16_384
/** At most this many cells get a node of their own for a screen reader (the sheet zoomed far out). */
private const val MAX_SPOKEN_CELLS = 300

/** The scrolled rows and columns on screen (frozen ones apart), for the screen reader's cell nodes. */
private data class VisibleCells(val firstRow: Int, val lastRow: Int, val firstCol: Int, val lastCol: Int)

/**
 * A virtualised spreadsheet grid drawn on one Canvas: only visible cells are measured and drawn,
 * and their texts come from [cellText], which loads them from the engine block by block.
 * Pan with one finger, zoom with two, tap to select.
 */
@Composable
internal fun SheetGrid(
    sheet: Int,
    usedRows: Int,
    usedCols: Int,
    selectedRow: Int,
    selectedCol: Int,
    cellText: (sheet: Int, row: Int, col: Int) -> String?,
    cellLook: (sheet: Int, row: Int, col: Int) -> CellLook?,
    columnAxis: GridAxis,
    rowAxis: GridAxis,
    onSelect: (row: Int, col: Int) -> Unit,
    modifier: Modifier = Modifier,
    frozenRows: Int = 0,
    frozenCols: Int = 0,
    /** Merged ranges: [first row, first column, last row, last column]. */
    merges: List<IntArray> = emptyList(),
    /** The far corner of the selected range (the selected cell when one is chosen). */
    endRow: Int = selectedRow,
    endCol: Int = selectedCol,
    /** A long press and drag stretches the selection to this cell. */
    onExtend: (row: Int, col: Int) -> Unit = { _, _ -> },
    /** A tap on a row number or a column letter: the whole row or column. */
    onLine: (row: Int?, col: Int?) -> Unit = { _, _ -> },
    /** A tap on the cell that is already selected: type in it. */
    onEditCell: () -> Unit = {},
    /** Shown over the selected cell while it is typed in. */
    cellEditor: (@Composable (Modifier) -> Unit)? = null,
    /** Grows when the selected cell must be scrolled into view (a search result). */
    reveal: Int = 0,
    /** The sheet's pictures and charts, in the order they lie over each other. */
    charts: List<org.mobileofficefree.engine.SheetChartBox> = emptyList(),
    /** One of [charts] as a picture, asked for as it is drawn so many pixels long; null while it is being made. */
    chartImage: (org.mobileofficefree.engine.SheetChartBox, Int) -> android.graphics.Bitmap? = { _, _ -> null },
    /** Cells with a note or comment, as row × 16384 + column: marked with Excel's red corner. */
    noteCells: Set<Long> = emptySet(),
    /** A column ([col] ≥ 0) or row dragged to a new size (the axes' unit) from its header's edge. */
    onResize: (col: Int, row: Int, points: Float) -> Unit = { _, _, _ -> },
    /** A tap on chart [index] (the sheet's chart index; pictures do not count). */
    onChartTap: (index: Int) -> Unit = {},
    /** The chart index shown as picked (framed), if any. */
    pickedChart: Int? = null,
    /** A whole row or column chosen by its header: merged cells do not widen the selection. */
    wholeLine: Boolean = false,
    /** The ranges a formula being typed refers to ([first row, first column, last row, last column]), framed in colour as Excel does. */
    formulaRefs: List<IntArray> = emptyList(),
    /**
     * Keeps the selected cell in view when the grid gets smaller (the keyboard coming up while a
     * cell or the formula is typed in, bars coming back).
     */
    keepSelectionInView: Boolean = false,
    /** The finger moved the sheet up or down by this many pixels (one finger, no zoom): the screen's bars slide away or back. */
    onPan: (dy: Float) -> Unit = {},
    /** The sheet's zoom kept in the file (percent): the grid opens at it. */
    zoom: Int = 100,
    /** Two fingers zoomed the sheet and let go: the new zoom (percent), to keep in the file. */
    onZoom: (percent: Int) -> Unit = {},
    /** A tap on the corner above the row numbers: the whole sheet. */
    onSelectAll: () -> Unit = {},
    /** A held row number (column letter) dragged along its header: the chosen lines stretch to this one. */
    onLineExtend: (row: Int?, col: Int?) -> Unit = { _, _ -> },
    /** A row number ([rows]) or column letter held without moving: its menu, at [at] in the grid. */
    onHeaderMenu: (rows: Boolean, at: Offset) -> Unit = { _, _ -> },
    /** A corner handle dragged: the selection from (anchorRow, anchorCol) to (endRow, endCol). */
    onRange: (anchorRow: Int, anchorCol: Int, endRow: Int, endCol: Int) -> Unit = { _, _, _, _ -> },
    /** The fill handle let go: fill this range ([first row, first column, last row, last column]) from the selection; null: no fill handle. */
    onFill: ((IntArray) -> Unit)? = null,
    /** The selection's corner handles (and the fill handle) are drawn and can be dragged. */
    handles: Boolean = false,
    /** A key on a hardware keyboard, or a screen reader's action on the grid: true when it was used. */
    onKey: (GridAction) -> Boolean = { false },
    /** The grid takes a hardware keyboard's keys (nothing else is being typed in). */
    keyFocus: Boolean = false,
    /** The scrolled cells drawn (frozen ones apart), each time the grid is drawn: what to read again first after an edit. */
    onViewport: (firstRow: Int, firstCol: Int, lastRow: Int, lastCol: Int) -> Unit = { _, _, _, _ -> },
) {
    // A column or row being dragged wider or narrower: (is a column, its index, its size in points).
    var resizing by remember(sheet) { mutableStateOf<Triple<Boolean, Int, Float>?>(null) }
    val baseCols by rememberUpdatedState(columnAxis)
    val baseRows by rememberUpdatedState(rowAxis)
    val resized by rememberUpdatedState(onResize)
    @Suppress("NAME_SHADOWING")
    val columnAxis = resizing?.takeIf { it.first }?.let { columnAxis.with(it.second, it.third) } ?: columnAxis
    @Suppress("NAME_SHADOWING")
    val rowAxis = resizing?.takeIf { !it.first }?.let { rowAxis.with(it.second, it.third) } ?: rowAxis
    val density = LocalDensity.current
    // Pixels per point at zoom 1: the file's sizes, a little larger than on paper for fingers.
    val unit = with(density) { 1.7.dp.toPx() }
    val measurer = rememberTextMeasurer(cacheSize = 512)
    // Office's fonts by the shipped stand-ins, once they are read (the phone's fonts until then).
    val appContext = LocalContext.current.applicationContext
    val fonts by produceState<SheetFonts?>(null, appContext) {
        value = withContext(Dispatchers.IO) { runCatching { SheetFonts.load(appContext) }.getOrNull() }
    }
    // Each cell look's text style, made once per look, zoom and font set: the drawing loop below
    // runs every frame, and the looks of loaded blocks stay the same objects until they change.
    val styles = remember(fonts) { java.util.IdentityHashMap<CellLook, TextStyle>() }
    val stylesZoom = remember(fonts) { floatArrayOf(Float.NaN) }
    // Room to scroll a little past the data, as spreadsheets do.
    val rows = min(MAX_ROWS, max(max(usedRows + 50, max(selectedRow, endRow) + 51), 100))
    val cols = min(MAX_COLS, max(max(usedCols + 10, max(selectedCol, endCol) + 11), 26))
    // Row numbers as wide as the longest one needs (it was a fixed 48 dp, for seven digits), and
    // slimmer column letters: more of the sheet on a phone. Taps on them still select a line.
    val rowDigits = rows.toString().length
    val rowHeader = remember(rowDigits, density) {
        val digits = measurer.measure("0".repeat(rowDigits), TextStyle(fontSize = 12.sp)).size.width.toFloat()
        max(with(density) { 32.dp.toPx() }, digits + with(density) { 12.dp.toPx() })
    }
    val colHeader = with(density) { 24.dp.toPx() }
    val colors = MaterialTheme.colorScheme
    val select by rememberUpdatedState(onSelect)
    val screenReader = rememberScreenReaderOn()

    var scale by remember(sheet) { mutableFloatStateOf(zoomScale(zoom)) }
    // Two fingers changed the zoom: once they rest, the new zoom goes to the file (not a nudge,
    // not a zoom the file already has, nothing that the person did not do).
    var zoomedByHand by remember(sheet) { mutableStateOf(false) }
    val savedZoom by rememberUpdatedState(zoom)
    val zoomed by rememberUpdatedState(onZoom)
    LaunchedEffect(sheet) {
        snapshotFlow { scale }.collectLatest { now ->
            delay(ZOOM_SETTLE_MS)
            if (zoomedByHand && zoomChanged(savedZoom, now)) zoomed(zoomPercent(now))
            zoomedByHand = false
        }
    }
    // How far the unfrozen part has scrolled, in pixels.
    var offsetX by remember(sheet) { mutableFloatStateOf(0f) }
    var offsetY by remember(sheet) { mutableFloatStateOf(0f) }

    val rowsNow by rememberUpdatedState(rows)
    val colsNow by rememberUpdatedState(cols)
    val fr = frozenRows.coerceIn(0, rows - 1)
    val fc = frozenCols.coerceIn(0, cols - 1)

    // The selection and merges as they are now: the gesture handlers below outlive recompositions,
    // so they must not keep the values from when they started.
    val selNow by rememberUpdatedState(intArrayOf(selectedRow, selectedCol, endRow, endCol))
    val mergesNow by rememberUpdatedState(merges)
    /** The merged range covering (`r`, `c`), if any: [first row, first column, last row, last column]. */
    fun mergeAt(r: Int, c: Int): IntArray? = mergesNow.firstOrNull { r in it[0]..it[2] && c in it[1]..it[3] }
    /** The cell a tap on (`r`, `c`) means: a merged range's first cell, where its value lives. */
    fun anchorOf(r: Int, c: Int): Pair<Int, Int> = mergeAt(r, c)?.let { it[0] to it[1] } ?: (r to c)
    val extend by rememberUpdatedState(onExtend)
    val chartsNow by rememberUpdatedState(charts)
    val chartTap by rememberUpdatedState(onChartTap)
    val line by rememberUpdatedState(onLine)
    val edit by rememberUpdatedState(onEditCell)
    /** The cell under screen point [p] (inside the cells area). */
    fun cellAt(p: Offset): Pair<Int, Int> {
        val k = unit * scale
        val gx = p.x - rowHeader
        val gy = p.y - colHeader
        val frozenW = columnAxis.start(fc) * k
        val frozenH = rowAxis.start(fr) * k
        val c = if (gx < frozenW) columnAxis.at(gx / k) else columnAxis.at(columnAxis.start(fc) + (gx - frozenW + offsetX) / k)
        val r = if (gy < frozenH) rowAxis.at(gy / k) else rowAxis.at(rowAxis.start(fr) + (gy - frozenH + offsetY) / k)
        return r.coerceIn(0, MAX_ROWS - 1) to c.coerceIn(0, MAX_COLS - 1)
    }

    var viewSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val panned by rememberUpdatedState(onPan)
    /** Brings cell ([row], [col]) into view, keeping a little margin around it. */
    fun showCell(row: Int, col: Int) {
        if (viewSize.width == 0) return
        val k = unit * scale
        val frozenW = columnAxis.start(fc) * k
        val frozenH = rowAxis.start(fr) * k
        val roomW = viewSize.width - rowHeader - frozenW
        val roomH = viewSize.height - colHeader - frozenH
        if (col >= fc) {
            val x0 = (columnAxis.start(col) - columnAxis.start(fc)) * k
            val x1 = (columnAxis.start(col + 1) - columnAxis.start(fc)) * k
            if (x0 < offsetX || x1 > offsetX + roomW) offsetX = max(0f, x0 - min(roomW / 3, max(0f, roomW - (x1 - x0))))
        }
        if (row >= fr) {
            val y0 = (rowAxis.start(row) - rowAxis.start(fr)) * k
            val y1 = (rowAxis.start(row + 1) - rowAxis.start(fr)) * k
            if (y0 < offsetY || y1 > offsetY + roomH) offsetY = max(0f, y0 - min(roomH / 3, max(0f, roomH - (y1 - y0))))
        }
    }
    /** Brings the selected cell into view, keeping a little margin around it. */
    fun showSelected() = showCell(selectedRow, selectedCol)
    LaunchedEffect(reveal) {
        if (reveal != 0) showSelected()
    }
    // The keyboard came up (or bars came back) while typing: the cell stays above it.
    LaunchedEffect(keepSelectionInView, viewSize) {
        if (keepSelectionInView) showSelected()
    }
    // A key moved the selection (an arrow, Page Down, or a jump the engine found a moment later):
    // the cell it reached comes into view. Fingers do not set this: they reach what is in view.
    var keyedAt by remember(sheet) { mutableLongStateOf(0L) }
    LaunchedEffect(selectedRow, selectedCol, endRow, endCol) {
        if (keyedAt != 0L && SystemClock.uptimeMillis() - keyedAt < KEY_REVEAL_MS) showCell(endRow, endCol)
    }

    // What a finger drags: the selection's far corner (held cell), a corner handle, the fill
    // handle, or whole rows or columns along their header.
    var dragKind by remember(sheet) { mutableStateOf(DragKind.CELLS) }
    // The selection as it was when a handle was picked up: [first row, first column, last row, last column].
    var dragFrom by remember(sheet) { mutableStateOf(IntArray(4)) }
    // Where the fill handle would fill if let go now (drawn as a dashed frame).
    var fillPreview by remember(sheet) { mutableStateOf<IntArray?>(null) }
    val stretchTo by rememberUpdatedState(onRange)
    val lineExtend by rememberUpdatedState(onLineExtend)
    /** The finger is over [p] (inside the cells area) in the current drag. */
    fun dragTo(p: Offset) {
        val (r, c) = cellAt(p)
        when (dragKind) {
            DragKind.CELLS -> extend(r, c)
            DragKind.START -> handleDragRange(GridHandle.START, dragFrom, r, c).let { stretchTo(it[0], it[1], it[2], it[3]) }
            DragKind.END -> handleDragRange(GridHandle.END, dragFrom, r, c).let { stretchTo(it[0], it[1], it[2], it[3]) }
            DragKind.FILL -> fillPreview = fillTarget(dragFrom, r, c)
            DragKind.ROWS -> lineExtend(r, null)
            DragKind.COLS -> lineExtend(null, c)
        }
    }

    // Stretching a selection near an edge: the sheet scrolls on by itself, as in Excel, for as
    // long as the finger stays there.
    var dragPoint by remember(sheet) { mutableStateOf<Offset?>(null) }
    LaunchedEffect(dragPoint != null) {
        while (true) {
            val p = dragPoint ?: break
            if (viewSize.width <= rowHeader + 1f || viewSize.height <= colHeader + 1f) {
                kotlinx.coroutines.delay(16)
                continue
            }
            val zone = with(density) { 40.dp.toPx() }
            fun speed(depth: Float) = (depth / zone).coerceIn(0f, 1f) * with(density) { 14.dp.toPx() }
            // Along a header only that header's way: rows go up and down, columns sideways.
            val vx = if (dragKind == DragKind.ROWS) 0f else speed(p.x - (viewSize.width - zone)) - speed(rowHeader + zone - p.x)
            val vy = if (dragKind == DragKind.COLS) 0f else speed(p.y - (viewSize.height - zone)) - speed(colHeader + zone - p.y)
            if (vx != 0f || vy != 0f) {
                val k = unit * scale
                val frozenW = columnAxis.start(fc) * k
                val frozenH = rowAxis.start(fr) * k
                offsetX = (offsetX + vx).coerceIn(0f, max(0f, (columnAxis.start(colsNow) - columnAxis.start(fc)) * k - (viewSize.width - rowHeader - frozenW)))
                offsetY = (offsetY + vy).coerceIn(0f, max(0f, (rowAxis.start(rowsNow) - rowAxis.start(fr)) * k - (viewSize.height - colHeader - frozenH)))
                val inside = Offset(p.x.coerceIn(rowHeader + 1f, viewSize.width - 1f), p.y.coerceIn(colHeader + 1f, viewSize.height - 1f))
                dragTo(inside)
            }
            kotlinx.coroutines.delay(16)
        }
    }

    // The handles' centres on screen: [start x, start y, end x, end y, fill x, fill y], with the
    // selection they belong to; null when they are not shown.
    val handlesNow by rememberUpdatedState(handles && cellEditor == null)
    val fillNow by rememberUpdatedState(onFill)
    val wholeLineNow by rememberUpdatedState(wholeLine)
    fun handleSpots(): Pair<FloatArray, IntArray>? {
        if (!handlesNow || viewSize.width == 0) return null
        val s = selNow
        val b = selectionBox(s[0], s[1], s[2], s[3], mergesNow, wholeLineNow)
        val k = unit * scale
        val cA = baseCols
        val rA = baseRows
        val frozenW = cA.start(fc) * k
        val frozenH = rA.start(fr) * k
        fun sx(c: Int) = if (c < fc) rowHeader + cA.start(c) * k else rowHeader + frozenW + (cA.start(c) - cA.start(fc)) * k - offsetX
        fun sy(r: Int) = if (r < fr) colHeader + rA.start(r) * k else colHeader + frozenH + (rA.start(r) - rA.start(fr)) * k - offsetY
        val x0 = sx(b[1])
        val y0 = sy(b[0])
        val x1 = x0 + (cA.start(b[3] + 1) - cA.start(b[1])) * k
        val y1 = y0 + (rA.start(b[2] + 1) - rA.start(b[0])) * k
        val hang = with(density) { HANDLE_HANG.toPx() }
        val knob = with(density) { HANDLE_RADIUS.toPx() }
        // The round handles hang just outside the corners (the fill square sits on the far one),
        // kept clear of the headers.
        val spots = floatArrayOf(
            max(x0 - hang, rowHeader + knob), max(y0 - hang, colHeader + knob),
            max(x1 + hang, rowHeader + knob), max(y1 + hang, colHeader + knob),
            x1, y1,
        )
        return spots to b
    }

    // A screen reader cannot see the drawn cells: name the grid and the selected cell (or range)
    // with its text. With a screen reader on, the name is a polite live region, so a move to
    // another cell is said; "read the cell" says it again (a space more changes the name).
    val ranged = selectedRow != endRow || selectedCol != endCol
    val gridLabel = if (ranged) {
        stringResource(R.string.a11y_sheet_range, columnName(min(selectedCol, endCol)) + (min(selectedRow, endRow) + 1) + ":" + columnName(max(selectedCol, endCol)) + (max(selectedRow, endRow) + 1))
    } else {
        stringResource(
            R.string.a11y_sheet_grid,
            columnName(selectedCol) + (selectedRow + 1),
            cellText(sheet, selectedRow, selectedCol)?.takeIf { it.isNotBlank() } ?: stringResource(R.string.a11y_cell_empty),
        )
    }
    var readAgain by remember { mutableIntStateOf(0) }
    val keyed by rememberUpdatedState(onKey)
    /** A key or a screen reader's action: done by the screen; the cell it reaches comes into view. */
    fun act(action: GridAction): Boolean {
        val used = keyed(action)
        if (used) keyedAt = SystemClock.uptimeMillis()
        return used
    }
    val a11yActions = listOf(
        CustomAccessibilityAction(stringResource(R.string.a11y_cell_up)) { act(GridAction.Move(-1, 0, extend = false, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_cell_down)) { act(GridAction.Move(1, 0, extend = false, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_cell_left)) { act(GridAction.Move(0, -1, extend = false, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_cell_right)) { act(GridAction.Move(0, 1, extend = false, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_extend_down)) { act(GridAction.Move(1, 0, extend = true, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_extend_right)) { act(GridAction.Move(0, 1, extend = true, jump = false)) },
        CustomAccessibilityAction(stringResource(R.string.a11y_edit_cell)) { act(GridAction.Edit) },
        CustomAccessibilityAction(stringResource(R.string.a11y_read_cell)) {
            readAgain++
            true
        },
    )
    val spoken = if (readAgain % 2 == 1) "$gridLabel " else gridLabel
    // A hardware keyboard's keys come to the grid while nothing else is typed in.
    val focus = remember { FocusRequester() }
    val keyFocusNow by rememberUpdatedState(keyFocus)
    LaunchedEffect(keyFocus) {
        if (keyFocus) runCatching { focus.requestFocus() }
    }
    // Which header the lines chosen last came from (true: row numbers), while they stay chosen.
    var lineAxis by remember(sheet) { mutableStateOf<Boolean?>(null) }
    val selectAll by rememberUpdatedState(onSelectAll)
    val headerMenu by rememberUpdatedState(onHeaderMenu)
    Box(modifier.fillMaxSize().onSizeChanged { viewSize = it }) {
    Canvas(
        Modifier
            .fillMaxSize()
            .semantics {
                contentDescription = spoken
                if (screenReader) liveRegion = LiveRegionMode.Polite
                customActions = a11yActions
            }
            .focusRequester(focus)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val action = gridKeyAction(gridKeyOf(event.pressedKey), event.isCtrlPressed, event.isShiftPressed, event.isAltPressed, event.utf16CodePoint)
                    ?: return@onKeyEvent false
                // Page Up and Down move a screenful of rows.
                val resolved = if (action is GridAction.Page) {
                    val k = unit * scale
                    val n = pageRows(viewSize.height - colHeader - rowAxis.start(fr) * k, rowAxis.size(max(fr, selectedRow)) * k)
                    GridAction.Move(if (action.down) n else -n, 0, extend = action.extend, jump = false)
                } else {
                    action
                }
                act(resolved)
            }
            .focusable()
            .pointerInput(sheet, columnAxis, rowAxis, fr, fc, rowHeader) {
                // A selection handle under the finger: the corners stretch or shrink the range,
                // the fill square fills on from it. Taken before panning and tapping see the finger.
                val reach = HANDLE_REACH.toPx()
                val fillReach = FILL_REACH.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val (spots, bounds) = handleSpots() ?: return@awaitEachGesture
                    val fill = fillNow
                    val hit = hitGridHandle(
                        down.position.x, down.position.y,
                        spots[0], spots[1], spots[2], spots[3],
                        if (fill != null) spots[4] else null, if (fill != null) spots[5] else null,
                        reach, fillReach,
                    ) ?: return@awaitEachGesture
                    // Only once the finger moves is it the handle's: a tap near a corner still
                    // picks the cell under it. Before panning sees the move, it is taken here.
                    val slop = viewConfiguration.touchSlop / 2
                    var started = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!started) {
                            if (!change.pressed || event.changes.size > 1) break
                            if ((change.position - down.position).getDistance() <= slop) continue
                            started = true
                            dragFrom = bounds
                            dragKind = when (hit) {
                                GridHandle.START -> DragKind.START
                                GridHandle.END -> DragKind.END
                                GridHandle.FILL -> DragKind.FILL
                            }
                        }
                        change.consume()
                        if (!change.pressed) break
                        val p = change.position
                        dragPoint = p
                        dragTo(Offset(p.x.coerceIn(rowHeader + 1f, max(rowHeader + 1f, size.width - 1f)), p.y.coerceIn(colHeader + 1f, max(colHeader + 1f, size.height - 1f))))
                    }
                    if (!started) return@awaitEachGesture
                    dragPoint = null
                    val target = fillPreview
                    fillPreview = null
                    if (dragKind == DragKind.FILL && target != null) fill?.invoke(target)
                    dragKind = DragKind.CELLS
                }
            }
            .pointerInput(sheet, fr, fc, rowHeader) {
                // Dragging the edge between two column letters (or row numbers) sizes that column (row).
                val edge = 14.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val p = down.position
                    val k = unit * scale
                    val cAxis = baseCols
                    val rAxis = baseRows
                    val target = when {
                        p.y <= colHeader && p.x > rowHeader -> {
                            // The column whose right edge is under the finger.
                            val frozenW = cAxis.start(fc) * k
                            fun rightEdge(c: Int) = if (c < fc) rowHeader + cAxis.start(c + 1) * k else rowHeader + frozenW + (cAxis.start(c + 1) - cAxis.start(fc)) * k - offsetX
                            val gx = p.x - rowHeader
                            val at = if (gx < frozenW) cAxis.at(gx / k) else cAxis.at(cAxis.start(fc) + (gx - frozenW + offsetX) / k)
                            listOf(at, at - 1).firstOrNull { it >= 0 && abs(rightEdge(it) - p.x) < edge }?.let { Triple(true, it, cAxis.size(it)) }
                        }
                        p.x <= rowHeader && p.y > colHeader -> {
                            val frozenH = rAxis.start(fr) * k
                            fun bottomEdge(r: Int) = if (r < fr) colHeader + rAxis.start(r + 1) * k else colHeader + frozenH + (rAxis.start(r + 1) - rAxis.start(fr)) * k - offsetY
                            val gy = p.y - colHeader
                            val at = if (gy < frozenH) rAxis.at(gy / k) else rAxis.at(rAxis.start(fr) + (gy - frozenH + offsetY) / k)
                            listOf(at, at - 1).firstOrNull { it >= 0 && abs(bottomEdge(it) - p.y) < edge }?.let { Triple(false, it, rAxis.size(it)) }
                        }
                        else -> null
                    } ?: return@awaitEachGesture
                    down.consume()
                    resizing = target
                    var size = target.third
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val d = change.position - change.previousPosition
                        size = (size + (if (target.first) d.x else d.y) / k).coerceIn(2f, 1000f)
                        resizing = Triple(target.first, target.second, size)
                        change.consume()
                    }
                    resizing = null
                    if (size != target.third) resized(if (target.first) target.second else -1, if (target.first) -1 else target.second, size)
                }
            }
            .pointerInput(sheet, rows, cols, columnAxis, rowAxis, fr, fc, rowHeader) {
                detectTransformGestures { centroid, pan, pinch, _ ->
                    if (pinch == 1f && pan.y != 0f) panned(pan.y)
                    if (pinch != 1f) zoomedByHand = true
                    val newScale = (scale * pinch).coerceIn(MIN_GRID_SCALE, MAX_GRID_SCALE)
                    // Keep the content under the fingers still while zooming.
                    val f = newScale / scale
                    val gx = centroid.x - rowHeader
                    val gy = centroid.y - colHeader
                    offsetX = (offsetX + gx) * f - gx - pan.x
                    offsetY = (offsetY + gy) * f - gy - pan.y
                    scale = newScale
                    val k = unit * scale
                    val frozenW = columnAxis.start(fc) * k
                    val frozenH = rowAxis.start(fr) * k
                    offsetX = offsetX.coerceIn(0f, max(0f, (columnAxis.start(cols) - columnAxis.start(fc)) * k - (size.width - rowHeader - frozenW)))
                    offsetY = offsetY.coerceIn(0f, max(0f, (rowAxis.start(rows) - rowAxis.start(fr)) * k - (size.height - colHeader - frozenH)))
                }
            }
            .pointerInput(sheet, columnAxis, rowAxis, fr, fc, rowHeader) {
                detectTapGestures { p ->
                    // A chart under the finger (the topmost): picked rather than the cell beneath.
                    val k = unit * scale
                    val frozenW = columnAxis.start(fc) * k
                    val frozenH = rowAxis.start(fr) * k
                    fun sx(c: Int) = if (c < fc) rowHeader + columnAxis.start(c) * k else rowHeader + frozenW + (columnAxis.start(c) - columnAxis.start(fc)) * k - offsetX
                    fun sy(r: Int) = if (r < fr) colHeader + rowAxis.start(r) * k else colHeader + frozenH + (rowAxis.start(r) - rowAxis.start(fr)) * k - offsetY
                    val chart = chartsNow.lastOrNull { box ->
                        // Charts only: pictures have no menu yet. A chart's picture slot is made by chartPicture.
                        box.isChart && run {
                            val x = sx(box.col.toInt()) + box.dx * k
                            val y = sy(box.row.toInt()) + box.dy * k
                            p.x in x..(x + box.width * k) && p.y in y..(y + box.height * k)
                        }
                    }
                    if (chart != null && p.x > rowHeader && p.y > colHeader) {
                        chartTap(chart.index.toInt())
                        return@detectTapGestures
                    }
                    // A tap on the sheet gives the grid a hardware keyboard's keys again.
                    if (keyFocusNow) runCatching { focus.requestFocus() }
                    when {
                        p.x > rowHeader && p.y > colHeader -> {
                            val (r, c) = cellAt(p).let { (r, c) -> anchorOf(r, c) }
                            val now = selNow
                            if (r == now[0] && c == now[1] && now[2] == now[0] && now[3] == now[1]) edit() else select(r, c)
                        }
                        p.y <= colHeader && p.x > rowHeader -> {
                            lineAxis = false
                            line(null, cellAt(Offset(p.x, colHeader + 1f)).second)
                        }
                        p.x <= rowHeader && p.y > colHeader -> {
                            lineAxis = true
                            line(cellAt(Offset(rowHeader + 1f, p.y)).first, null)
                        }
                        // The corner above the row numbers: the whole sheet, as in Excel.
                        else -> {
                            lineAxis = null
                            selectAll()
                        }
                    }
                }
            }
            .pointerInput(sheet, columnAxis, rowAxis, fr, fc, rowHeader) {
                // Hold a cell, then drag: the selection stretches with the finger. Hold a row number
                // or column letter: dragged along the header, more lines are chosen; let go
                // without moving, the header's menu opens (insert, delete, hide, size).
                val slop = 8.dp.toPx()
                var heldAt: Offset? = null
                var moved = false
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        moved = false
                        heldAt = null
                        when {
                            p.x > rowHeader && p.y > colHeader -> {
                                dragKind = DragKind.CELLS
                                cellAt(p).let { (r, c) -> anchorOf(r, c) }.let { (r, c) -> select(r, c) }
                                dragPoint = p
                            }
                            p.y <= colHeader && p.x > rowHeader -> {
                                val c = cellAt(Offset(p.x, colHeader + 1f)).second
                                val now = selNow
                                // Held inside the columns already chosen: the menu is for all of them.
                                if (!(wholeLineNow && lineAxis == false && c in min(now[1], now[3])..max(now[1], now[3]))) {
                                    lineAxis = false
                                    line(null, c)
                                }
                                dragKind = DragKind.COLS
                                heldAt = p
                            }
                            p.x <= rowHeader && p.y > colHeader -> {
                                val r = cellAt(Offset(rowHeader + 1f, p.y)).first
                                val now = selNow
                                if (!(wholeLineNow && lineAxis == true && r in min(now[0], now[2])..max(now[0], now[2]))) {
                                    lineAxis = true
                                    line(r, null)
                                }
                                dragKind = DragKind.ROWS
                                heldAt = p
                            }
                        }
                    },
                    onDragEnd = {
                        val at = heldAt
                        if (at != null && !moved) headerMenu(dragKind == DragKind.ROWS, at)
                        dragPoint = null
                        heldAt = null
                        dragKind = DragKind.CELLS
                    },
                    onDragCancel = {
                        dragPoint = null
                        heldAt = null
                        dragKind = DragKind.CELLS
                    },
                ) { change, _ ->
                    change.consume()
                    val p = change.position
                    if (dragPoint != null) dragPoint = p
                    val at = heldAt
                    when {
                        at != null -> {
                            if (!moved && (p - at).getDistance() > slop) moved = true
                            if (moved) {
                                // Near the sheet's edge the header scrolls on (only once moving).
                                dragPoint = p
                                if (dragKind == DragKind.ROWS) {
                                    lineExtend(cellAt(Offset(rowHeader + 1f, max(p.y, colHeader + 1f))).first, null)
                                } else {
                                    lineExtend(null, cellAt(Offset(max(p.x, rowHeader + 1f), colHeader + 1f)).second)
                                }
                            }
                        }
                        p.x > rowHeader && p.y > colHeader -> cellAt(p).let { (r, c) -> extend(r, c) }
                    }
                }
            },
    ) {
        val k = unit * scale
        val frozenW = columnAxis.start(fc) * k
        val frozenH = rowAxis.start(fr) * k
        // Where a column or row starts on screen: frozen ones stay put, the others scroll.
        fun xOf(c: Int) = if (c < fc) rowHeader + columnAxis.start(c) * k else rowHeader + frozenW + (columnAxis.start(c) - columnAxis.start(fc)) * k - offsetX
        fun yOf(r: Int) = if (r < fr) colHeader + rowAxis.start(r) * k else colHeader + frozenH + (rowAxis.start(r) - rowAxis.start(fr)) * k - offsetY
        val firstCol = max(fc, columnAxis.at(columnAxis.start(fc) + offsetX / k))
        val firstRow = max(fr, rowAxis.at(rowAxis.start(fr) + offsetY / k))
        val lastCol = min(cols - 1, columnAxis.at(columnAxis.start(fc) + (offsetX + size.width - rowHeader - frozenW) / k))
        val lastRow = min(rows - 1, rowAxis.at(rowAxis.start(fr) + (offsetY + size.height - colHeader - frozenH) / k))
        onViewport(firstRow, firstCol, lastRow, lastCol)
        val scrollCols = (firstCol..lastCol).toList()
        val scrollRows = (firstRow..lastRow).toList()
        val frozenColList = (0 until fc).toList()
        val frozenRowList = (0 until fr).toList()
        // The cells are paper, as in the file: white, black text, Excel's light grey grid, in the
        // dark theme too (the file's own colours are drawn as they are).
        val paper = Color.White
        val gridLine = Color(0xFFD9D9D9)
        val cellStyle = TextStyle(fontSize = (14 * scale).sp, color = Color.Black)
        if (stylesZoom[0] != scale || styles.size > 20_000) {
            styles.clear()
            stylesZoom[0] = scale
        }
        /** The text style of [look]: its font, size (points, at this zoom), weight, slant, lines and colour. */
        fun styleOf(look: CellLook?): TextStyle {
            if (look == null) return cellStyle
            styles[look]?.let { return it }
            val kind = sheetFontKind(look.fontName, look.fontClass.toInt())
            val shipped = fonts?.family(kind, look.bold, look.italic)
            val lines = buildList {
                if (look.underline || look.link) add(TextDecoration.Underline)
                if (look.strike) add(TextDecoration.LineThrough)
            }
            val made = cellStyle.copy(
                fontSize = sheetFontSp(look.fontSize, scale).sp,
                fontFamily = shipped ?: SheetFonts.system(kind),
                // A shipped font's file is already bold or italic; the phone's fonts are told to be.
                fontWeight = if (shipped == null && look.bold) FontWeight.Bold else null,
                fontStyle = if (shipped == null && look.italic) FontStyle.Italic else null,
                textDecoration = if (lines.isEmpty()) null else TextDecoration.combine(lines),
                // Text keeps its own colour; a link without one is blue, as Excel shows it.
                color = when {
                    look.color != 0u -> Color(look.color.toInt())
                    look.link -> LINK_BLUE
                    else -> cellStyle.color
                },
            )
            styles[look] = made
            return made
        }
        // Border dash patterns at this zoom, made when a style is first drawn in this frame.
        val dashes = arrayOfNulls<PathEffect>(14)
        fun dashOf(code: Int): PathEffect? {
            if (code !in dashes.indices) return null
            dashes[code]?.let { return it }
            val points = borderDashPoints(code) ?: return null
            return PathEffect.dashPathEffect(FloatArray(points.size) { max(1f, points[it] * k) }).also { dashes[code] = it }
        }
        val headerStyle = TextStyle(fontSize = 12.sp, color = colors.onSurfaceVariant)
        val pad = 4.dp.toPx() * scale

        drawRect(paper)

        /** [text] turned by [look]'s rotation inside the box at ([x], [y]) [w]×[h], kept within it. */
        fun DrawScope.drawTurned(text: String, look: CellLook, style: TextStyle, x: Float, y: Float, w: Float, h: Float) {
            val rotation = look.rotation.toInt()
            val align = look.align.toInt()
            val valign = look.valign.toInt()
            // Stacked: one letter under another, centred on the column.
            val stacked = rotation == 255
            val layout: TextLayoutResult = measurer.measure(
                if (stacked) text.toList().joinToString("\n") else text,
                style.copy(textAlign = TextAlign.Center),
                overflow = TextOverflow.Clip,
                softWrap = false,
                maxLines = if (stacked) Int.MAX_VALUE else 1,
            )
            val tw = layout.size.width.toFloat()
            val th = layout.size.height.toFloat()
            val degrees = if (stacked) 0f else rotation.coerceIn(-90, 90).toFloat()
            val rad = Math.toRadians(degrees.toDouble())
            val cos = abs(Math.cos(rad)).toFloat()
            val sin = abs(Math.sin(rad)).toFloat()
            // The turned text's bounding box, placed in the cell as the alignment says.
            val bw = tw * cos + th * sin
            val bh = tw * sin + th * cos
            val cx = when {
                align == 2 || stacked && align == 0 -> x + w / 2
                align == 3 -> x + w - pad - bw / 2
                else -> x + pad + bw / 2
            }
            val cy = when (valign) {
                2 -> y + pad / 2 + bh / 2
                1 -> y + h / 2
                else -> y + h - pad / 2 - bh / 2
            }
            clipRect(x, y, x + w, y + h) {
                // Excel turns text counter-clockwise for a positive angle; the canvas turns clockwise.
                rotate(-degrees, pivot = Offset(cx, cy)) {
                    drawText(layout, topLeft = Offset(cx - tw / 2, cy - th / 2))
                }
            }
        }

        /** [text] in a box at ([x], [y]) [w]×[h], aligned by [look], given [room] to run to the right. */
        fun DrawScope.drawCell(text: String, look: CellLook?, x: Float, y: Float, w: Float, h: Float, room: Float) {
            val style = styleOf(look)
            if (look != null && look.rotation.toInt() != 0) {
                drawTurned(text, look, style, x, y, w, h)
                return
            }
            val align = look?.align?.toInt() ?: 0
            // Indent levels move text away from the edge it is aligned to.
            val indent = (look?.indent?.toInt() ?: 0) * INDENT_POINTS * k
            // Text that wraps (or has its own line breaks) stays inside its cell, line by line;
            // other text is one line that may run on over empty cells.
            val wraps = look?.wrap == true || '\n' in text
            val lineAlign = when {
                align == 2 -> TextAlign.Center
                align == 3 -> TextAlign.End
                else -> TextAlign.Start
            }
            val box = max(1, ((if (wraps) w else room) - 2 * pad - indent).toInt())
            val layout = measurer.measure(
                text,
                style.copy(textAlign = lineAlign),
                overflow = TextOverflow.Clip,
                softWrap = look?.wrap == true,
                maxLines = if (wraps) Int.MAX_VALUE else 1,
                constraints = Constraints(minWidth = if (wraps) box else 0, maxWidth = box),
            )
            val tx = when {
                wraps && align == 3 -> x + pad
                wraps -> x + pad + indent
                align == 2 -> x + (w - layout.size.width) / 2
                align == 3 -> x + w - pad - indent - layout.size.width
                else -> x + pad + indent
            }
            // Excel puts text at the bottom unless the cell says centre or top.
            val ty = when (look?.valign?.toInt() ?: 0) {
                2 -> y + pad / 2
                1 -> y + (h - layout.size.height) / 2
                else -> y + h - layout.size.height - pad / 2
            }
            if (wraps || layout.size.height > h) {
                clipRect(x, y, x + if (wraps) w else room, y + h) { drawText(layout, topLeft = Offset(tx, max(y, ty))) }
            } else {
                drawText(layout, topLeft = Offset(tx, ty))
            }
        }

        /** Fills, lines, then texts (a long text may run over the empty cells to its right). */
        fun cells(rowList: List<Int>, colList: List<Int>, left: Float, top: Float, right: Float, bottom: Float) {
            if (rowList.isEmpty() || colList.isEmpty() || right <= left || bottom <= top) return
            clipRect(left, top, right, bottom) {
                for (r in rowList) {
                    val rh = rowAxis.size(r) * k
                    if (rh <= 0f) continue // a hidden row
                    val y = yOf(r)
                    drawLine(gridLine, Offset(left, y + rh), Offset(right, y + rh), 1f)
                    for (c in colList) {
                        val cw = columnAxis.size(c) * k
                        if (cw <= 0f) continue // a hidden column
                        val look = cellLook(sheet, r, c) ?: continue
                        if (look.fill != 0u) drawRect(Color(look.fill.toInt()), Offset(xOf(c) + 0.5f, y + 0.5f), Size(cw - 1f, rh - 1f))
                        // A conditional format's data bar, under the value as Excel draws it.
                        if (look.bar > 0f && look.barColor != 0u) {
                            val inset = 2f
                            drawRect(
                                Color(look.barColor.toInt()).copy(alpha = 0.75f),
                                Offset(xOf(c) + inset, y + inset * 1.5f),
                                Size(((cw - 2 * inset) * look.bar).coerceAtLeast(1f), rh - 3 * inset),
                            )
                        }
                        // A conditional format's icon at the cell's left, as Excel draws icon sets.
                        if (look.iconKind.toInt() != 0) drawCfIcon(look, Offset(xOf(c), y), rh)
                    }
                    // Excel's red corner on cells that have a note.
                    if (noteCells.isNotEmpty()) for (c in colList) {
                        if (r.toLong() * 16384 + c !in noteCells) continue
                        val cw = columnAxis.size(c) * k
                        val t = minOf(7.dp.toPx(), cw / 3, rh / 2)
                        val x1 = xOf(c) + cw
                        val tri = androidx.compose.ui.graphics.Path().apply { moveTo(x1 - t, y); lineTo(x1, y); lineTo(x1, y + t); close() }
                        drawPath(tri, Color(0xFFD32F2F))
                    }
                }
                for (c in colList) {
                    val cw = columnAxis.size(c) * k
                    if (cw <= 0f) continue
                    val x = xOf(c)
                    drawLine(gridLine, Offset(x + cw, top), Offset(x + cw, bottom), 1f)
                }
                // Merged ranges: one box (its first cell's fill, or paper over the inner lines);
                // the first cell's text goes across all of it below.
                val shown = merges.filter { m -> m[2] >= rowList.first() && m[0] <= rowList.last() && m[3] >= colList.first() && m[1] <= colList.last() }
                for (m in shown) {
                    val x0 = xOf(m[1])
                    val y0 = yOf(m[0])
                    val w = (columnAxis.start(m[3] + 1) - columnAxis.start(m[1])) * k
                    val h = (rowAxis.start(m[2] + 1) - rowAxis.start(m[0])) * k
                    val look = cellLook(sheet, m[0], m[1])
                    drawRect(if (look != null && look.fill != 0u) Color(look.fill.toInt()) else paper, Offset(x0 + 0.5f, y0 + 0.5f), Size(w - 1f, h - 1f))
                }
                fun inside(r: Int, c: Int) = shown.firstOrNull { m -> r in m[0]..m[2] && c in m[1]..m[3] }
                // Cell borders from the file, over the grid lines and merged boxes: thin, medium
                // and thick as on paper (¾, 1½ and 2¼ points), never under one pixel. A side inside
                // a merged range is not drawn.
                for (r in rowList) {
                    val rh = rowAxis.size(r) * k
                    if (rh <= 0f) continue
                    val y = yOf(r)
                    for (c in colList) {
                        val cw = columnAxis.size(c) * k
                        if (cw <= 0f) continue
                        val look = cellLook(sheet, r, c) ?: continue
                        val b = look.borderStyles.toInt()
                        if (b == 0) continue
                        val x = xOf(c)
                        val m = inside(r, c)
                        // Each side in its own style and colour (automatic is black); a double line
                        // is two thin strokes. Never under one pixel.
                        fun side(shift: Int, colour: UInt, inner: Boolean, from: Offset, to: Offset, across: Offset) {
                            val code = (b shr shift) and 0xFF
                            if (code == 0 || inner) return
                            val color = if (colour != 0u) Color(colour.toInt()) else Color.Black
                            if (code == BORDER_DOUBLE) {
                                val gap = max(1f, 0.75f * k)
                                val stroke = max(1f, 0.6f * k)
                                drawLine(color, from - across * gap, to - across * gap, stroke)
                                drawLine(color, from + across * gap, to + across * gap, stroke)
                            } else {
                                drawLine(color, from, to, max(1f, borderWidthPoints(code) * k), pathEffect = dashOf(code))
                            }
                        }
                        side(0, look.leftColor, m != null && c > m[1], Offset(x, y), Offset(x, y + rh), Offset(1f, 0f))
                        side(8, look.rightColor, m != null && c < m[3], Offset(x + cw, y), Offset(x + cw, y + rh), Offset(1f, 0f))
                        side(16, look.topColor, m != null && r > m[0], Offset(x, y), Offset(x + cw, y), Offset(0f, 1f))
                        side(24, look.bottomColor, m != null && r < m[2], Offset(x, y + rh), Offset(x + cw, y + rh), Offset(0f, 1f))
                    }
                }
                for (m in shown) {
                    val text = cellText(sheet, m[0], m[1])
                    if (text.isNullOrEmpty()) continue
                    val w = (columnAxis.start(m[3] + 1) - columnAxis.start(m[1])) * k
                    val h = (rowAxis.start(m[2] + 1) - rowAxis.start(m[0])) * k
                    drawCell(text, cellLook(sheet, m[0], m[1]), xOf(m[1]), yOf(m[0]), w, h, w)
                }
                for (r in rowList) {
                    val rh = rowAxis.size(r) * k
                    if (rh <= 0f) continue
                    val y = yOf(r)
                    for ((i, c) in colList.withIndex()) {
                        val cw = columnAxis.size(c) * k
                        if (cw <= 0f) continue
                        if (shown.any { m -> r in m[0]..m[2] && c in m[1]..m[3] }) continue
                        val text = cellText(sheet, r, c)
                        if (text.isNullOrEmpty()) continue
                        val look = cellLook(sheet, r, c)
                        val align = look?.align?.toInt() ?: 0
                        // Room to the right: the cell, and the empty cells after it for left-aligned text.
                        var room = cw
                        if (align == 1 || align == 0) {
                            var n = i + 1
                            while (n < colList.size && cellText(sheet, r, colList[n]) == "" && shown.none { m -> r in m[0]..m[2] && colList[n] in m[1]..m[3] }) {
                                room += columnAxis.size(colList[n]) * k
                                n++
                            }
                        }
                        drawCell(text, look, xOf(c), y, cw, rh, room)
                    }
                }
            }
        }

        val bodyLeft = rowHeader + frozenW
        val bodyTop = colHeader + frozenH
        cells(scrollRows, scrollCols, bodyLeft, bodyTop, size.width, size.height)
        cells(frozenRowList, scrollCols, bodyLeft, colHeader, size.width, bodyTop)
        cells(scrollRows, frozenColList, rowHeader, bodyTop, bodyLeft, size.height)
        cells(frozenRowList, frozenColList, rowHeader, colHeader, bodyLeft, bodyTop)
        // The edges of frozen panes, as Excel marks them.
        if (fr > 0) drawLine(colors.outline, Offset(rowHeader, bodyTop), Offset(size.width, bodyTop), 2.dp.toPx())
        if (fc > 0) drawLine(colors.outline, Offset(bodyLeft, colHeader), Offset(bodyLeft, size.height), 2.dp.toPx())

        // Pictures and charts, floating over the cells at their anchors, as Excel places them.
        if (charts.isNotEmpty()) clipRect(rowHeader, colHeader, size.width, size.height) {
            for (box in charts) {
                val x = xOf(box.col.toInt()) + box.dx * k
                val y = yOf(box.row.toInt()) + box.dy * k
                val w = box.width * k
                val h = box.height * k
                if (x > size.width || y > size.height || x + w < rowHeader || y + h < colHeader) continue
                val pic = chartImage(box, maxOf(w, h).roundToInt())
                if (pic != null) {
                    drawImage(
                        pic.asImageBitmap(),
                        dstOffset = androidx.compose.ui.unit.IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = androidx.compose.ui.unit.IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1)),
                    )
                } else {
                    drawRect(Color(0xFFF4F4F4), Offset(x, y), Size(w, h))
                }
                drawRect(Color(0xFFBDBDBD), Offset(x, y), Size(w, h), style = Stroke(1f))
                if (box.isChart && box.index.toInt() == pickedChart) drawRect(colors.primary, Offset(x, y), Size(w, h), style = Stroke(3.dp.toPx()))
            }
        }

        // Selection: the range tinted and framed, its first cell framed. A selection takes in every
        // merged range it touches, as Excel's does (not a whole row or column).
        val selBox = selectionBox(selectedRow, selectedCol, endRow, endCol, merges, wholeLine)
        val r0 = selBox[0]
        val c0 = selBox[1]
        val r1 = selBox[2]
        val c1 = selBox[3]
        clipRect(rowHeader, colHeader, size.width, size.height) {
            val x0 = xOf(c0)
            val y0 = yOf(r0)
            val w = (columnAxis.start(c1 + 1) - columnAxis.start(c0)) * k
            val h = (rowAxis.start(r1 + 1) - rowAxis.start(r0)) * k
            if (r0 != r1 || c0 != c1) drawRect(colors.primary.copy(alpha = 0.12f), Offset(x0, y0), Size(w, h))
            drawRect(colors.primary, Offset(x0, y0), Size(w, h), style = Stroke(2.dp.toPx()))
            // Where the fill handle would fill if let go now: a dashed frame, as Excel shows it.
            fillPreview?.let { f ->
                val fx = xOf(f[1])
                val fy = yOf(f[0])
                val fw = (columnAxis.start(f[3] + 1) - columnAxis.start(f[1])) * k
                val fh = (rowAxis.start(f[2] + 1) - rowAxis.start(f[0])) * k
                val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                drawRect(colors.primary, Offset(fx, fy), Size(fw, fh), style = Stroke(1.5.dp.toPx(), pathEffect = dash))
            }
        }

        // The cells a formula being typed refers to: each range framed and tinted in its own colour.
        if (formulaRefs.isNotEmpty()) clipRect(rowHeader, colHeader, size.width, size.height) {
            formulaRefs.forEachIndexed { i, ref ->
                val tint = REFERENCE_COLORS[i % REFERENCE_COLORS.size]
                val x0 = xOf(ref[1])
                val y0 = yOf(ref[0])
                val w = (columnAxis.start(ref[3] + 1) - columnAxis.start(ref[1])) * k
                val h = (rowAxis.start(ref[2] + 1) - rowAxis.start(ref[0])) * k
                drawRect(tint.copy(alpha = 0.10f), Offset(x0, y0), Size(w, h))
                drawRect(tint, Offset(x0, y0), Size(w, h), style = Stroke(2.dp.toPx()))
            }
        }

        // Headers: column letters and row numbers.
        drawRect(colors.surfaceVariant, Offset.Zero, Size(size.width, colHeader))
        drawRect(colors.surfaceVariant, Offset.Zero, Size(rowHeader, size.height))
        for (c in frozenColList + scrollCols) {
            val cw = columnAxis.size(c) * k
            if (cw <= 0f) continue
            val x = xOf(c)
            if (c >= fc && x + cw < bodyLeft) continue
            clipRect(if (c < fc) rowHeader else bodyLeft, 0f, size.width, colHeader) {
                if (c in c0..c1) drawRect(colors.secondaryContainer, Offset(x, 0f), Size(cw, colHeader))
                val l = measurer.measure(columnName(c), headerStyle)
                drawText(l, topLeft = Offset(x + (cw - l.size.width) / 2, (colHeader - l.size.height) / 2))
                drawLine(colors.outline, Offset(x + cw, 0f), Offset(x + cw, colHeader), 1f)
            }
        }
        for (r in frozenRowList + scrollRows) {
            val rh = rowAxis.size(r) * k
            if (rh <= 0f) continue
            val y = yOf(r)
            if (r >= fr && y + rh < bodyTop) continue
            clipRect(0f, if (r < fr) colHeader else bodyTop, rowHeader, size.height) {
                if (r in r0..r1) drawRect(colors.secondaryContainer, Offset(0f, y), Size(rowHeader, rh))
                val l = measurer.measure((r + 1).toString(), headerStyle)
                drawText(l, topLeft = Offset((rowHeader - l.size.width) / 2, y + (rh - l.size.height) / 2))
                drawLine(colors.outline, Offset(0f, y + rh), Offset(rowHeader, y + rh), 1f)
            }
        }
        drawRect(colors.surfaceVariant, Offset.Zero, Size(rowHeader, colHeader))

        // The selection's handles, over everything: round knobs just outside two corners, the
        // fill square on the far corner (where the finger finds them: handleSpots).
        if (handles && cellEditor == null) clipRect(rowHeader, colHeader, size.width, size.height) {
            val x0 = xOf(c0)
            val y0 = yOf(r0)
            val x1 = x0 + (columnAxis.start(c1 + 1) - columnAxis.start(c0)) * k
            val y1 = y0 + (rowAxis.start(r1 + 1) - rowAxis.start(r0)) * k
            val hang = HANDLE_HANG.toPx()
            val knob = HANDLE_RADIUS.toPx()
            for ((hx, hy) in listOf(
                Offset(max(x0 - hang, rowHeader + knob), max(y0 - hang, colHeader + knob)),
                Offset(max(x1 + hang, rowHeader + knob), max(y1 + hang, colHeader + knob)),
            )) {
                drawCircle(Color.White, knob + 1.5.dp.toPx(), Offset(hx, hy))
                drawCircle(colors.primary, knob, Offset(hx, hy))
            }
            if (onFill != null) {
                val side = FILL_SIDE.toPx()
                drawRect(Color.White, Offset(x1 - side / 2 - 1.dp.toPx(), y1 - side / 2 - 1.dp.toPx()), Size(side + 2.dp.toPx(), side + 2.dp.toPx()))
                drawRect(colors.primary, Offset(x1 - side / 2, y1 - side / 2), Size(side, side))
            }
        }
    }
    // With TalkBack on: an invisible node over each visible cell ("B3: 1.250,00"), so a screen
    // reader moves through the sheet cell by cell; a double tap selects the cell (a second one types
    // in it, as a tap does). With TalkBack off none of this is composed.
    if (screenReader && viewSize.width > 0 && viewSize.height > 0) {
        val viewW = viewSize.width.toFloat()
        val viewH = viewSize.height.toFloat()
        // These read the zoom and the scroll position when called, so they are called only from
        // the derived range below and from layout and semantics lambdas: scrolling or zooming
        // moves the nodes (layout) and recomposes only when another row or column comes into view.
        fun kNow() = unit * scale
        fun bodyLeftNow() = rowHeader + columnAxis.start(fc) * kNow()
        fun bodyTopNow() = colHeader + rowAxis.start(fr) * kNow()
        fun maxXNow() = max(0f, (columnAxis.start(cols) - columnAxis.start(fc)) * kNow() - (viewW - bodyLeftNow()))
        fun maxYNow() = max(0f, (rowAxis.start(rows) - rowAxis.start(fr)) * kNow() - (viewH - bodyTopNow()))
        /** The part of a cell (a merged range: its first and last cells) on screen, outside the headers and the frozen panes it scrolls under. */
        fun onScreen(r: Int, c: Int, lastR: Int, lastC: Int): androidx.compose.ui.geometry.Rect {
            val k = kNow()
            val bodyLeft = bodyLeftNow()
            val bodyTop = bodyTopNow()
            val x = if (c < fc) rowHeader + columnAxis.start(c) * k else bodyLeft + (columnAxis.start(c) - columnAxis.start(fc)) * k - offsetX
            val y = if (r < fr) colHeader + rowAxis.start(r) * k else bodyTop + (rowAxis.start(r) - rowAxis.start(fr)) * k - offsetY
            val x0 = max(x, if (c < fc) rowHeader else bodyLeft)
            val y0 = max(y, if (r < fr) colHeader else bodyTop)
            val x1 = min(x + (columnAxis.start(lastC + 1) - columnAxis.start(c)) * k, if (c < fc) bodyLeft else viewW)
            val y1 = min(y + (rowAxis.start(lastR + 1) - rowAxis.start(r)) * k, if (r < fr) bodyTop else viewH)
            return androidx.compose.ui.geometry.Rect(x0, y0, max(x0, x1), max(y0, y1))
        }
        // The scrolled rows and columns on screen. A derived value compared by equality: a scroll
        // within the same cells changes nothing here, so nothing is composed again.
        val range by remember(sheet, columnAxis, rowAxis, fc, fr, cols, rows, viewSize, unit, rowHeader, colHeader) {
            derivedStateOf {
                val k = kNow()
                VisibleCells(
                    firstRow = max(fr, rowAxis.at(rowAxis.start(fr) + offsetY / k)),
                    lastRow = min(rows - 1, rowAxis.at(rowAxis.start(fr) + (offsetY + viewH - bodyTopNow()) / k)),
                    firstCol = max(fc, columnAxis.at(columnAxis.start(fc) + offsetX / k)),
                    lastCol = min(cols - 1, columnAxis.at(columnAxis.start(fc) + (offsetX + viewW - bodyLeftNow()) / k)),
                )
            }
        }
        val visibleRows = (0 until fr) + (range.firstRow..range.lastRow)
        val visibleCols = (0 until fc) + (range.firstCol..range.lastCol)
        val empty = stringResource(R.string.a11y_cell_empty)
        val selectLabel = stringResource(R.string.a11y_select_cell)
        Box(
            Modifier.fillMaxSize().semantics {
                collectionInfo = CollectionInfo(rowCount = rows, columnCount = cols)
                // TalkBack's scroll gestures move the sheet, as a finger would.
                horizontalScrollAxisRange = ScrollAxisRange(value = { offsetX }, maxValue = { maxXNow() })
                verticalScrollAxisRange = ScrollAxisRange(value = { offsetY }, maxValue = { maxYNow() })
                scrollBy { dx, dy ->
                    offsetX = (offsetX + dx).coerceIn(0f, maxXNow())
                    offsetY = (offsetY + dy).coerceIn(0f, maxYNow())
                    true
                }
            },
        ) {
            var placed = 0
            for (r in visibleRows) {
                if (rowAxis.size(r) <= 0f) continue // a hidden row
                for (c in visibleCols) {
                    if (placed >= MAX_SPOKEN_CELLS) break
                    if (columnAxis.size(c) <= 0f) continue
                    // A merged range is one node, at its first cell (where its value lives).
                    val m = mergeAt(r, c)
                    if (m != null && (m[0] != r || m[1] != c)) continue
                    val lastR = m?.get(2) ?: r
                    val lastC = m?.get(3) ?: c
                    placed++
                    val name = columnName(c) + (r + 1)
                    val label = "$name: " + (cellText(sheet, r, c)?.takeIf { it.isNotBlank() } ?: empty)
                    val isSelected = r == selectedRow && c == selectedCol
                    key(r, c) {
                        Box(
                            Modifier
                                // Placed and sized while laying out (the scroll is read there), not
                                // while composing: scrolling moves the node without recomposing it.
                                .layout { measurable, _ ->
                                    val b = onScreen(r, c, lastR, lastC)
                                    val w = b.width.roundToInt().coerceAtLeast(0)
                                    val h = b.height.roundToInt().coerceAtLeast(0)
                                    val placeable = measurable.measure(Constraints.fixed(w, h))
                                    layout(w, h) { placeable.place(b.left.roundToInt(), b.top.roundToInt()) }
                                }
                                .semantics {
                                    contentDescription = label
                                    if (isSelected) {
                                        this.selected = true
                                        // Moving, stretching and typing from the cell TalkBack is on.
                                        customActions = a11yActions
                                    }
                                    collectionItemInfo = CollectionItemInfo(rowIndex = r, rowSpan = lastR - r + 1, columnIndex = c, columnSpan = lastC - c + 1)
                                    onClick(label = selectLabel) {
                                        val now = selNow
                                        if (r == now[0] && c == now[1] && now[2] == now[0] && now[3] == now[1]) edit() else select(r, c)
                                        true
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
    // Typing in the cell: a field over it, at least a comfortable size. It never leaves the screen,
    // however wide the cell is or wherever the sheet is panned: it grows with the text to the
    // screen's width, then wraps and grows down, and past that scrolls to the cursor by itself.
    if (cellEditor != null) {
        val k = unit * scale
        val frozenW = columnAxis.start(fc) * k
        val frozenH = rowAxis.start(fr) * k
        val x = if (selectedCol < fc) rowHeader + columnAxis.start(selectedCol) * k else rowHeader + frozenW + (columnAxis.start(selectedCol) - columnAxis.start(fc)) * k - offsetX
        val y = if (selectedRow < fr) colHeader + rowAxis.start(selectedRow) * k else colHeader + frozenH + (rowAxis.start(selectedRow) - rowAxis.start(fr)) * k - offsetY
        // A merged cell is typed in over its whole area.
        val m = merges.firstOrNull { it[0] == selectedRow && it[1] == selectedCol }
        val lastCol = m?.get(3) ?: selectedCol
        val lastRow = m?.get(2) ?: selectedRow
        val w = max((columnAxis.start(lastCol + 1) - columnAxis.start(selectedCol)) * k, with(density) { 120.dp.toPx() })
        val h = max((rowAxis.start(lastRow + 1) - rowAxis.start(selectedRow)) * k, with(density) { 40.dp.toPx() })
        cellEditor(
            Modifier.layout { measurable, constraints ->
                val left = rowHeader.roundToInt()
                val top = colHeader.roundToInt()
                val roomW = max(1, constraints.maxWidth - left)
                val roomH = max(1, constraints.maxHeight - top)
                val field = measurable.measure(
                    Constraints(minWidth = min(w.roundToInt(), roomW), maxWidth = roomW, minHeight = min(h.roundToInt(), roomH), maxHeight = roomH),
                )
                layout(field.width, field.height) {
                    field.place(
                        editorStart(x.roundToInt(), field.width, left, constraints.maxWidth),
                        editorStart(y.roundToInt(), field.height, top, constraints.maxHeight),
                    )
                }
            },
        )
    }
    }
}

/** What a finger drags across the grid. */
private enum class DragKind { CELLS, START, END, FILL, ROWS, COLS }

/** How far the round selection handles hang outside the corners, and their size. */
private val HANDLE_HANG = 11.dp
private val HANDLE_RADIUS = 7.dp
/** How near a finger must come to a round handle, and to the fill square, to take it. */
private val HANDLE_REACH = 22.dp
private val FILL_REACH = 14.dp
private val FILL_SIDE = 8.dp
/** How long two fingers must rest before a changed zoom is kept (ms). */
private const val ZOOM_SETTLE_MS = 700L
/** How long after a key the selection it moved is still scrolled into view (ms): a jump is answered by the engine. */
private const val KEY_REVEAL_MS = 1500L

/** A hardware key as the grid reads it. */
private fun gridKeyOf(key: Key): GridKey = when (key) {
    Key.DirectionUp -> GridKey.UP
    Key.DirectionDown -> GridKey.DOWN
    Key.DirectionLeft -> GridKey.LEFT
    Key.DirectionRight -> GridKey.RIGHT
    Key.Tab -> GridKey.TAB
    Key.Enter, Key.NumPadEnter -> GridKey.ENTER
    Key.F2 -> GridKey.F2
    Key.Delete -> GridKey.DELETE
    Key.Backspace -> GridKey.BACKSPACE
    Key.Escape -> GridKey.ESCAPE
    Key.PageUp -> GridKey.PAGE_UP
    Key.PageDown -> GridKey.PAGE_DOWN
    Key.MoveHome -> GridKey.HOME
    Key.MoveEnd -> GridKey.END
    Key.Spacebar -> GridKey.SPACE
    Key.A -> GridKey.A
    Key.B -> GridKey.B
    Key.C -> GridKey.C
    Key.F -> GridKey.F
    Key.I -> GridKey.I
    Key.S -> GridKey.S
    Key.U -> GridKey.U
    Key.V -> GridKey.V
    Key.X -> GridKey.X
    Key.Y -> GridKey.Y
    Key.Z -> GridKey.Z
    else -> GridKey.OTHER
}

/** Red, amber, green: low, middle and high icons (more icons blend between red and green). */
private fun iconColor(index: Int, count: Int): Color {
    if (count <= 3) return listOf(Color(0xFFD13B2F), Color(0xFFF2B82E), Color(0xFF2E9E4F)).getOrElse(index) { Color.Gray }
    val t = index.toFloat() / (count - 1).coerceAtLeast(1)
    return Color(red = (0xD1 * (1 - t) + 0x2E * t) / 255f, green = (0x3B * (1 - t) + 0x9E * t) / 255f, blue = (0x2F * (1 - t) + 0x4F * t) / 255f)
}

/** A conditional format's icon in a cell whose top-left corner is [at] and height [rowH]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCfIcon(look: CellLook, at: Offset, rowH: Float) {
    val side = minOf(rowH * 0.62f, 16.dp.toPx())
    val c = Offset(at.x + 3.dp.toPx() + side / 2, at.y + rowH / 2)
    val s = side / 2
    val i = look.iconIndex.toInt()
    val n = look.iconCount.toInt().coerceAtLeast(1)
    val col = iconColor(i, n)
    when (look.iconKind.toInt()) {
        1 -> {
            // Up for the highest, down for the lowest, sideways between.
            val path = androidx.compose.ui.graphics.Path().apply {
                when {
                    i + 1 == n -> { moveTo(c.x, c.y - s); lineTo(c.x + s, c.y + 0.1f * s); lineTo(c.x - s, c.y + 0.1f * s) }
                    i == 0 -> { moveTo(c.x, c.y + s); lineTo(c.x - s, c.y - 0.1f * s); lineTo(c.x + s, c.y - 0.1f * s) }
                    else -> { moveTo(c.x + s, c.y); lineTo(c.x - 0.1f * s, c.y - s); lineTo(c.x - 0.1f * s, c.y + s) }
                }
                close()
            }
            drawPath(path, col)
        }
        2 -> {
            val share = i.toFloat() / (n - 1).coerceAtLeast(1)
            drawCircle(Color.Gray, s - 0.5f, c, style = Stroke(1f))
            val h = (side - 4f) * share
            drawRect(Color(0xFF2B7CD3), Offset(c.x - s + 2f, c.y + s - 2f - h), Size(side - 4f, h))
        }
        else -> drawCircle(col, s - 0.5f, c)
    }
}

/** A link's text when the file gives it no colour of its own (Excel's hyperlink blue). */
private val LINK_BLUE = Color(0xFF0563C1)

/** Excel's colours for the references in a formula being typed, in turn. */
private val REFERENCE_COLORS = listOf(
    Color(0xFF4472C4), Color(0xFFC0504D), Color(0xFF8064A2), Color(0xFF4BACC6), Color(0xFF9BBB59), Color(0xFFF79646),
)

// Consume a qualified range as one token, so its final cell cannot become a local reference.
private val REFERENCE = Regex("""(?<![\p{L}\p{N}_.!'"\]])((?:'(?:[^']|'')+'|(?:\[[^\]]+\])?[\p{L}\p{N}_.]+)!)?\$?([A-Za-z]{1,3})\$?([0-9]{1,7})(?::\$?([A-Za-z]{1,3})\$?([0-9]{1,7}))?(?![\p{L}\p{N}_(!.])""")

/**
 * The cell ranges a formula refers to on its own sheet ("=TOPLA(A1:B3;C5)" → A1:B3, C5), as
 * [first row, first column, last row, last column]; text in quotes and other sheets are skipped.
 */
fun formulaReferences(formula: String): List<IntArray> {
    if (!formula.startsWith("=")) return emptyList()
    // Quoted text is not a reference: blank it out, keeping positions.
    val plain = Regex(""""[^"]*"?""").replace(formula) { " ".repeat(it.value.length) }
    fun col(letters: String): Int = letters.uppercase(java.util.Locale.ROOT).fold(0) { n, ch -> n * 26 + (ch - 'A' + 1) } - 1
    return REFERENCE.findAll(plain).mapNotNull { m ->
        val (sheet, c1, r1, c2, r2) = m.destructured
        if (sheet.isNotEmpty()) return@mapNotNull null
        val a = intArrayOf(r1.toInt() - 1, col(c1))
        val b = if (c2.isEmpty()) a else intArrayOf(r2.toInt() - 1, col(c2))
        if (a[0] !in 0 until MAX_ROWS || b[0] !in 0 until MAX_ROWS || a[1] !in 0 until MAX_COLS || b[1] !in 0 until MAX_COLS) null
        else intArrayOf(minOf(a[0], b[0]), minOf(a[1], b[1]), maxOf(a[0], b[0]), maxOf(a[1], b[1]))
    }.distinctBy { it.toList() }.take(12).toList()
}
