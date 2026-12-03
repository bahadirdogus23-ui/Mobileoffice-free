package org.mobileofficefree.app

import androidx.compose.foundation.Canvas
import android.widget.Toast
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.DocTable
import org.mobileofficefree.engine.SlideBorders
import org.mobileofficefree.engine.SlideCellFormat
import org.mobileofficefree.engine.SlideCellRange
import org.mobileofficefree.engine.SlideTableEdit
import org.mobileofficefree.engine.SlideTableStyle
import org.mobileofficefree.engine.tableXlsx

/*
 * The "Tablo" sheet of the slide editor: docked under the slides (not modal, so cells can be
 * picked on the slide while it is open), with three tabs, Stil (style gallery and options),
 * Düzen (rows, columns, merges) and Hücre (fill, borders, alignment, margins, text). Everything
 * acts on the selected cells through the engine (SlidesViewModel → mo-deck).
 */

/** The "Tablo" sheet for the picked table. */
@Composable
fun SlideTableSheet(vm: SlidesViewModel) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    // "Tabloyu Excel'e aktar": the table is read when chosen, then saved where the person picks.
    var tableToExport by remember { mutableStateOf<DocTable?>(null) }
    val tableSheet = stringResource(R.string.table_to_excel_sheet)
    val noTable = stringResource(R.string.table_to_excel_none)
    val tableFileName = XlsxExport.fileName(vm.state?.fileName ?: "", stringResource(R.string.table_to_excel_file))
    val saveTable = rememberXlsxSaver {
        val t = tableToExport
        if (t == null) null else withContext(Dispatchers.Default) { tableXlsx(tableSheet, t) }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            BadoIcon(BadoIcons.Table, null, Modifier.padding(start = 6.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.table_sheet),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            BadoIconButton(BadoIcons.Undo, stringResource(R.string.undo), onClick = vm::tableUndo, enabled = vm.canUndo)
            BadoIconButton(BadoIcons.Redo, stringResource(R.string.redo), onClick = vm::tableRedo, enabled = vm.canRedo)
            BadoButton(stringResource(R.string.done), onClick = vm::closeTableSheet, icon = BadoIcons.Check, kind = BadoButtonKind.PRIMARY)
        }
        SelectionLine(vm, onExport = {
            vm.pickedTableCells { t ->
                if (t == null) {
                    Toast.makeText(context, noTable, Toast.LENGTH_SHORT).show()
                } else {
                    tableToExport = t
                    saveTable(tableFileName)
                }
            }
        })
        Segmented(
            listOf(stringResource(R.string.table_tab_style), stringResource(R.string.table_tab_layout), stringResource(R.string.table_tab_cell)),
            selected = tab,
            onSelect = { tab = it },
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (tab) {
                0 -> StyleTab(vm)
                1 -> LayoutTab(vm)
                else -> CellTab(vm)
            }
        }
    }
}

/** What is selected, said aloud when it changes, and moves for those who cannot drag on the slide. */
@Composable
private fun SelectionLine(vm: SlidesViewModel, onExport: () -> Unit) {
    val r = vm.tableRange ?: return
    val label = rangeLabel(r)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Text(
            stringResource(R.string.table_selection, label),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(stringResource(R.string.table_selection_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            BadoIconButton(BadoIcons.ChevronLeft, stringResource(R.string.table_cell_prev_col), onClick = { vm.moveSelection(0, -1) })
            BadoIconButton(BadoIcons.ChevronRight, stringResource(R.string.table_cell_next_col), onClick = { vm.moveSelection(0, 1) })
            BadoIconButton(BadoIcons.ChevronUp, stringResource(R.string.table_cell_prev_row), onClick = { vm.moveSelection(-1, 0) })
            BadoIconButton(BadoIcons.ChevronDown, stringResource(R.string.table_cell_next_row), onClick = { vm.moveSelection(1, 0) })
            BadoToolButton(stringResource(R.string.table_select_row), onClick = { vm.selectWhole(true) }, icon = BadoIcons.Rows)
            BadoToolButton(stringResource(R.string.table_select_col), onClick = { vm.selectWhole(false) })
            BadoToolButton(stringResource(R.string.table_select_all), onClick = { vm.selectWhole(null) }, icon = BadoIcons.Select)
            BadoToolButton(stringResource(R.string.table_to_excel), onClick = onExport, icon = BadoIcons.Sheet)
        }
    }
}

@Composable
private fun rangeLabel(r: SlideCellRange): String {
    val one = r.firstRow == r.lastRow && r.firstCol == r.lastCol
    return if (one) {
        stringResource(R.string.a11y_table_cell, r.firstRow.toInt() + 1, r.firstCol.toInt() + 1)
    } else {
        stringResource(R.string.a11y_table_range, r.firstRow.toInt() + 1, r.lastRow.toInt() + 1, r.firstCol.toInt() + 1, r.lastCol.toInt() + 1)
    }
}

/** A labelled check box that is one touch target (and one TalkBack item). */
@Composable
private fun OptionCheck(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.size(6.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleTab(vm: SlidesViewModel) {
    val info = vm.tableInfo ?: return
    val o = info.options
    BadoSectionLabel(stringResource(R.string.table_options))
    FlowRow {
        OptionCheck(stringResource(R.string.table_opt_header), o.headerRow) { vm.setTableOptions(o.copy(headerRow = it)) }
        OptionCheck(stringResource(R.string.table_opt_total), o.totalRow) { vm.setTableOptions(o.copy(totalRow = it)) }
        OptionCheck(stringResource(R.string.table_opt_banded_rows), o.bandedRows) { vm.setTableOptions(o.copy(bandedRows = it)) }
        OptionCheck(stringResource(R.string.table_opt_first_col), o.firstColumn) { vm.setTableOptions(o.copy(firstColumn = it)) }
        OptionCheck(stringResource(R.string.table_opt_last_col), o.lastColumn) { vm.setTableOptions(o.copy(lastColumn = it)) }
        OptionCheck(stringResource(R.string.table_opt_banded_cols), o.bandedColumns) { vm.setTableOptions(o.copy(bandedColumns = it)) }
    }
    BadoSectionLabel(stringResource(R.string.table_styles))
    if (info.style.isEmpty() && info.styleName.isNotEmpty()) {
        Text(stringResource(R.string.table_own_style, info.styleName), style = MaterialTheme.typography.bodySmall)
    }
    // One row per family, as in PowerPoint's gallery: the two No Style ones lead the Themed rows.
    val groups = vm.tableStyles.groupBy {
        when (it.family) {
            "none" -> "themed1"
            "grid" -> "themed2"
            else -> it.family
        }
    }
    for ((family, styles) in groups) {
        Text(familyLabel(family), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (style in styles) {
                StylePreview(style, isSelected = style.id == info.style) { vm.tableStylePicked(style.id) }
            }
        }
    }
}

@Composable
private fun familyLabel(family: String): String = when (family) {
    "none" -> stringResource(R.string.table_family_none)
    "grid" -> stringResource(R.string.table_family_grid)
    "themed1" -> stringResource(R.string.table_family_themed1)
    "themed2" -> stringResource(R.string.table_family_themed2)
    else -> {
        val n = family.takeLast(1).toIntOrNull() ?: 1
        when {
            family.startsWith("light") -> stringResource(R.string.table_family_light, n)
            family.startsWith("medium") -> stringResource(R.string.table_family_medium, n)
            else -> stringResource(R.string.table_family_dark, n)
        }
    }
}

/** The style's name for screen readers, in the app's language. */
@Composable
private fun styleLabel(style: SlideTableStyle): String {
    val family = familyLabel(style.family)
    if (style.family == "none" || style.family == "grid") return family
    val accent = when {
        style.accent.toInt() == 0 -> stringResource(R.string.table_accent_plain)
        style.family == "dark2" -> stringResource(R.string.table_accent_pair, style.accent.toInt(), style.accent.toInt() + 1)
        else -> stringResource(R.string.table_accent_n, style.accent.toInt())
    }
    return "$family, $accent"
}

/** A small table drawn in the style's colours, as the engine draws it with the table's options. */
@Composable
private fun StylePreview(style: SlideTableStyle, isSelected: Boolean, onPick: () -> Unit) {
    val label = styleLabel(style)
    val chosen = stringResource(R.string.table_style_selected)
    val frame = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val rows = style.previewRows.toInt().coerceAtLeast(1)
    val cols = style.previewCols.toInt().coerceAtLeast(1)
    Canvas(
        Modifier
            .size(width = 64.dp, height = 48.dp)
            .border(if (isSelected) 3.dp else 1.dp, frame, Bado.shapes.small)
            .padding(4.dp)
            .clickable(role = Role.Button, onClick = onPick)
            .semantics {
                contentDescription = label
                selected = isSelected
                if (isSelected) stateDescription = chosen
            },
    ) {
        val cw = size.width / cols
        val ch = size.height / rows
        val line = 1.dp.toPx()
        fun argb(v: UInt) = Color(v.toInt())
        style.preview.forEachIndexed { i, cell ->
            val x = (i % cols) * cw
            val y = (i / cols) * ch
            drawRect(argb(cell.fill), Offset(x, y), Size(cw, ch))
            // The cell's text as a short bar in its colour.
            drawRect(argb(cell.text), Offset(x + cw * 0.2f, y + ch * 0.42f), Size(cw * 0.5f, ch * 0.16f))
            if (cell.left shr 24 != 0u) drawLine(argb(cell.left), Offset(x, y), Offset(x, y + ch), line)
            if (cell.right shr 24 != 0u) drawLine(argb(cell.right), Offset(x + cw, y), Offset(x + cw, y + ch), line)
            if (cell.top shr 24 != 0u) drawLine(argb(cell.top), Offset(x, y), Offset(x + cw, y), line)
            if (cell.bottom shr 24 != 0u) drawLine(argb(cell.bottom), Offset(x, y + ch), Offset(x + cw, y + ch), line)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LayoutTab(vm: SlidesViewModel) {
    val info = vm.tableInfo ?: return
    val r = vm.tableRange ?: return
    val state = vm.cellState
    val manyCells = r.firstRow != r.lastRow || r.firstCol != r.lastCol
    val merged = state != null && (state.rowSpan > 1u || state.colSpan > 1u)
    BadoSectionLabel(stringResource(R.string.table_rows_cols))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BadoToolButton(stringResource(R.string.table_insert_above), onClick = { vm.editTable(SlideTableEdit.INSERT_ROW_ABOVE) }, icon = BadoIcons.ArrowUp)
        BadoToolButton(stringResource(R.string.table_insert_below), onClick = { vm.editTable(SlideTableEdit.INSERT_ROW_BELOW) }, icon = BadoIcons.ArrowDown)
        BadoToolButton(stringResource(R.string.table_insert_left), onClick = { vm.editTable(SlideTableEdit.INSERT_COLUMN_LEFT) }, icon = BadoIcons.ChevronLeft)
        BadoToolButton(stringResource(R.string.table_insert_right), onClick = { vm.editTable(SlideTableEdit.INSERT_COLUMN_RIGHT) }, icon = BadoIcons.ChevronRight)
        BadoToolButton(
            stringResource(R.string.table_delete_rows),
            onClick = { vm.editTable(SlideTableEdit.DELETE_ROWS) },
            icon = BadoIcons.Trash,
            destructive = true,
            enabled = (r.lastRow - r.firstRow + 1u) < info.rows,
        )
        BadoToolButton(
            stringResource(R.string.table_delete_cols),
            onClick = { vm.editTable(SlideTableEdit.DELETE_COLUMNS) },
            icon = BadoIcons.Trash,
            destructive = true,
            enabled = (r.lastCol - r.firstCol + 1u) < info.cols,
        )
    }
    BadoSectionLabel(stringResource(R.string.table_merge_split))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BadoToolButton(stringResource(R.string.table_merge), onClick = { vm.editTable(SlideTableEdit.MERGE) }, icon = BadoIcons.MergeCells, enabled = manyCells)
        BadoToolButton(stringResource(R.string.table_split), onClick = { vm.editTable(SlideTableEdit.SPLIT) }, icon = BadoIcons.SplitCells, enabled = merged || manyCells)
    }
    BadoSectionLabel(stringResource(R.string.table_distribute))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BadoToolButton(stringResource(R.string.table_distribute_rows), onClick = { vm.editTable(SlideTableEdit.DISTRIBUTE_ROWS) }, icon = BadoIcons.Rows)
        BadoToolButton(stringResource(R.string.table_distribute_cols), onClick = { vm.editTable(SlideTableEdit.DISTRIBUTE_COLUMNS) }, icon = BadoIcons.Grid)
    }
}

/** Border widths offered, in points. */
private val BORDER_WIDTHS = listOf(0.5, 1.0, 2.25, 4.5)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CellTab(vm: SlidesViewModel) {
    val state = vm.cellState
    var borderColor by remember { mutableIntStateOf(0x000000) }
    var borderWidth by remember { mutableFloatStateOf(1f) }

    BadoSectionLabel(stringResource(R.string.table_fill))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BadoToolButton(stringResource(R.string.slide_fill_none), onClick = { vm.formatCells(SlideCellFormat.Fill(null)) })
        BadoToolButton(stringResource(R.string.table_fill_style), onClick = { vm.formatCells(SlideCellFormat.ClearFormatting) })
    }
    ColorRow(SLIDE_COLORS) { vm.formatCells(SlideCellFormat.Fill(it.toUInt())) }

    BadoSectionLabel(stringResource(R.string.table_borders))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val w = borderWidth.toDouble()
        val c = borderColor.toUInt()
        BadoToolButton(stringResource(R.string.table_border_all), onClick = { vm.formatCells(SlideCellFormat.Borders(SlideBorders.ALL, c, w)) }, icon = BadoIcons.Borders)
        BadoToolButton(stringResource(R.string.table_border_outer), onClick = { vm.formatCells(SlideCellFormat.Borders(SlideBorders.OUTER, c, w)) })
        BadoToolButton(stringResource(R.string.table_border_inner), onClick = { vm.formatCells(SlideCellFormat.Borders(SlideBorders.INNER, c, w)) })
        BadoToolButton(stringResource(R.string.table_border_none), onClick = { vm.formatCells(SlideCellFormat.NoBorders(SlideBorders.ALL)) })
    }
    Text(stringResource(R.string.table_border_width), style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (bw in BORDER_WIDTHS) {
            val text = stringResource(R.string.table_border_width_pt, if (bw % 1.0 == 0.0) bw.toInt().toString() else bw.toString())
            BadoChip(text, selected = borderWidth.toDouble() == bw, onClick = { borderWidth = bw.toFloat() })
        }
    }
    Text(stringResource(R.string.table_border_color), style = MaterialTheme.typography.labelMedium)
    ColorRow(SLIDE_COLORS, selected = borderColor) { borderColor = it }

    BadoSectionLabel(stringResource(R.string.table_alignment))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val h = state?.alignH?.toInt() ?: 0
        BadoToolButton(stringResource(R.string.align_left), onClick = { vm.formatCells(SlideCellFormat.AlignH(0u)) }, icon = BadoIcons.AlignLeft, selected = h == 0)
        BadoToolButton(stringResource(R.string.align_center), onClick = { vm.formatCells(SlideCellFormat.AlignH(1u)) }, icon = BadoIcons.AlignCenter, selected = h == 1)
        BadoToolButton(stringResource(R.string.align_right), onClick = { vm.formatCells(SlideCellFormat.AlignH(2u)) }, icon = BadoIcons.AlignRight, selected = h == 2)
        BadoToolButton(stringResource(R.string.align_justify), onClick = { vm.formatCells(SlideCellFormat.AlignH(3u)) }, selected = h == 3)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val v = state?.alignV?.toInt() ?: 0
        BadoToolButton(stringResource(R.string.table_valign_top), onClick = { vm.formatCells(SlideCellFormat.AlignV(0u)) }, selected = v == 0)
        BadoToolButton(stringResource(R.string.table_valign_middle), onClick = { vm.formatCells(SlideCellFormat.AlignV(1u)) }, selected = v == 1)
        BadoToolButton(stringResource(R.string.table_valign_bottom), onClick = { vm.formatCells(SlideCellFormat.AlignV(2u)) }, selected = v == 2)
    }

    BadoSectionLabel(stringResource(R.string.table_margins))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val now = state?.marginLeft ?: 7.2
        for ((label, m) in listOf(R.string.table_margins_narrow to 3.6, R.string.table_margins_normal to 7.2, R.string.table_margins_wide to 14.4)) {
            BadoChip(stringResource(label), selected = now == m, onClick = { vm.formatCells(SlideCellFormat.Margins(m, m, m / 2, m / 2)) })
        }
    }

    BadoSectionLabel(stringResource(R.string.table_text))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val bold = state?.bold == true
        val italic = state?.italic == true
        BadoToolButton("K", onClick = { vm.formatCells(SlideCellFormat.Bold(!bold)) }, selected = bold, modifier = Modifier.described(stringResource(R.string.table_bold)))
        BadoToolButton("İ", onClick = { vm.formatCells(SlideCellFormat.Italic(!italic)) }, selected = italic, modifier = Modifier.described(stringResource(R.string.table_italic)))
        BadoToolButton("A−", onClick = { vm.formatCells(SlideCellFormat.TextSize(-2.0)) }, modifier = Modifier.described(stringResource(R.string.a11y_text_smaller)))
        BadoToolButton("A+", onClick = { vm.formatCells(SlideCellFormat.TextSize(2.0)) }, modifier = Modifier.described(stringResource(R.string.a11y_text_larger)))
        BadoToolButton(stringResource(R.string.table_clear_format), onClick = { vm.formatCells(SlideCellFormat.ClearFormatting) })
    }
    Text(stringResource(R.string.table_text_color), style = MaterialTheme.typography.labelMedium)
    ColorRow(SLIDE_COLORS) { vm.formatCells(SlideCellFormat.TextColor(it.toUInt())) }
    Spacer(Modifier.size(8.dp))
}

/**
 * Over a picked table while the "Tablo" sheet is open: a tap selects the cell under the finger, a
 * drag selects the cells it crosses; the selection is drawn. Touches away from the table are left
 * to the page. [slideWidth] is the slide's width in points.
 */
@Composable
fun TableSelectionOverlay(vm: SlidesViewModel, slideWidth: Float) {
    val tint = MaterialTheme.colorScheme.primary
    val cells = vm.tableCells
    val range = vm.tableRange
    Canvas(
        Modifier
            .fillMaxSize()
            .pointerInput(cells, slideWidth) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val k = slideWidth / size.width
                    val start = vm.cellAt(down.position.x * k, down.position.y * k) ?: return@awaitEachGesture
                    down.consume()
                    vm.selectCell(start.first, start.second)
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        vm.cellAt(change.position.x * k, change.position.y * k)?.let { (r, c) -> vm.extendSelection(r, c) }
                    }
                }
            },
    ) {
        val k = size.width / slideWidth
        val box = cells.fold<org.mobileofficefree.engine.SlideText, FloatArray?>(null) { acc, c ->
            val a = acc ?: floatArrayOf(c.x, c.y, c.x + c.width, c.y + c.height)
            floatArrayOf(minOf(a[0], c.x), minOf(a[1], c.y), maxOf(a[2], c.x + c.width), maxOf(a[3], c.y + c.height))
        }
        if (box != null) {
            drawRect(tint.copy(alpha = 0.6f), Offset(box[0] * k, box[1] * k), Size((box[2] - box[0]) * k, (box[3] - box[1]) * k), style = Stroke(1.5.dp.toPx()))
        }
        if (range == null) return@Canvas
        val inRange = cells.filter {
            it.row.toUInt() in range.firstRow..range.lastRow && it.col.toUInt() in range.firstCol..range.lastCol
        }
        if (inRange.isEmpty()) return@Canvas
        val l = inRange.minOf { it.x }
        val t = inRange.minOf { it.y }
        val r = inRange.maxOf { it.x + it.width }
        val b = inRange.maxOf { it.y + it.height }
        drawRect(tint.copy(alpha = 0.18f), Offset(l * k, t * k), Size((r - l) * k, (b - t) * k))
        drawRect(tint, Offset(l * k, t * k), Size((r - l) * k, (b - t) * k), style = Stroke(3.dp.toPx()))
    }
}
