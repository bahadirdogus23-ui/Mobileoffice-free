package org.mobileofficefree.app

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.XlsxPoint
import org.mobileofficefree.engine.measurementsXlsx
import org.mobileofficefree.engine.pdfPaperSize

/*
 * The PDF measuring screen parts (docs/PDF-OLCUM.md): the gestures on a page, the measurements
 * drawn over it with their movable points and the magnifier, the tool chips and result card over
 * the pages, the tool bar under them, and the sheets for the list and for scale and units. The
 * drawing over a page reuses the drawing viewer's [drawMeasurement] (CadMeasureUi.kt).
 */

/** How far from a point a finger still takes it (as in the drawing viewer). */
private const val FINGER_REACH_DP = 28

private const val GESTURE_TAP = 1
private const val GESTURE_MOVE = 2
private const val GESTURE_GIVE_UP = 3

/** The colour of the line a scale is set from (apart from the measurements' red). */
private val CalibrationColor = Color(0xFF1565C0)

/**
 * The touches on page [page] (`widthPt` × `heightPt` points) while measuring: a tap places a
 * point; dragging a point moves it; holding still anywhere else opens the magnifier and the
 * lifted finger places the point it shows. A slide that starts away from a point scrolls the
 * pages, two fingers zoom.
 */
fun Modifier.pdfMeasureGestures(model: PdfMeasureModel, page: Int, widthPt: Float, heightPt: Float, haptic: HapticFeedback): Modifier =
    pointerInput(model, page, widthPt, heightPt) {
        fun pt(o: Offset): Pair<Double, Double> {
            val k = widthPt / size.width.coerceAtLeast(1)
            return (o.x * k).toDouble().coerceIn(0.0, widthPt.toDouble()) to (o.y * k).toDouble().coerceIn(0.0, heightPt.toDouble())
        }
        awaitEachGesture {
            val down = awaitFirstDown()
            val reach = (FINGER_REACH_DP.dp.toPx() * widthPt / size.width.coerceAtLeast(1)).toDouble()
            val (x0, y0) = pt(down.position)
            val handle = model.handleAt(page, x0, y0, reach)
            val slop = viewConfiguration.touchSlop
            val decided: Int? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var r = 0
                while (r == 0) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id }
                    r = if (c == null || ev.changes.size > 1 || c.isConsumed) {
                        GESTURE_GIVE_UP
                    } else if (!c.pressed) {
                        c.consume()
                        GESTURE_TAP
                    } else if ((c.position - down.position).getDistance() > slop) {
                        if (handle != null) {
                            c.consume()
                            GESTURE_MOVE
                        } else {
                            GESTURE_GIVE_UP
                        }
                    } else {
                        0
                    }
                }
                r
            }
            if (decided == GESTURE_TAP) {
                model.tap(page, x0, y0, reach)
            } else if (decided != GESTURE_GIVE_UP) {
                if (decided == null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                if (handle != null) {
                    model.beginDrag(page, handle, x0, y0, down.position.x, down.position.y)
                } else {
                    model.beginAim(page, x0, y0, down.position.x, down.position.y)
                }
                var following = true
                while (following) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull { it.id == down.id }
                    if (c == null || ev.changes.size > 1 || c.isConsumed) {
                        model.cancelAim()
                        following = false
                    } else if (!c.pressed) {
                        c.consume()
                        model.aimDone()
                        following = false
                    } else {
                        c.consume()
                        val (x, y) = pt(c.position)
                        model.aimMove(x, y, c.position.x, c.position.y)
                    }
                }
            }
        }
    }

/**
 * The measurements of page [page] drawn over it ([widthPt] its width in points): lines, the
 * area's fill, the angle's arc, a label with the main result and every movable point; the line
 * a scale is being set from in blue; while a finger aims or moves a point, a magnifier above it
 * shows the page around the point three times larger ([image]: the page as drawn).
 */
@Composable
fun PdfMeasureOverlay(model: PdfMeasureModel, page: Int, widthPt: Float, image: ImageBitmap?) {
    val accent = measureAccent(dark = false)
    val measurer = rememberTextMeasurer()
    val words = rememberMeasureWords()
    val format = model.formatOf(page, currentLocale())
    val items = model.measurements.filter { it.space == page && !it.hidden }
    val labelStyle = MaterialTheme.typography.labelLarge.copy(color = Color.White)
    val smallStyle = MaterialTheme.typography.labelMedium.copy(color = Color.White)
    val aim = model.aim?.takeIf { it.page == page }
    val active = model.activeMeasurement()
    val calibration = model.calibration?.takeIf { it.space == page }
    val a11y = stringResource(R.string.a11y_pdf_measure_overlay, items.size)
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = a11y }) {
        val k = size.width / widthPt
        val screen: (MeasurePoint) -> Offset? = { p -> Offset((p.x * k).toFloat(), (p.y * k).toFloat()) }
        // While a new point is aimed, the measurement taking points shows it already placed.
        val added = aim?.takeIf { it.target == null }?.point
        var aimLabel = ""
        for (m in items) {
            val shown = if (added != null && calibration == null && m.id == active?.id) m.copy(points = m.points + added) else m
            val lines = pdfResultLines(shown, shown.measured(), format, words)
            if (aim != null && (m.id == aim.target?.first || shown !== m)) aimLabel = lines.firstOrNull()?.second.orEmpty()
            drawMeasurement(shown, screen, accent, m.id == model.activeId, lines, measurer, labelStyle)
        }
        if (calibration != null) {
            val shown = if (added != null) calibration.copy(points = calibration.points + added) else calibration
            drawMeasurement(shown, screen, CalibrationColor, true, emptyList(), measurer, labelStyle)
        }
        if (aim != null) {
            val at = screen(aim.point) ?: return@Canvas
            drawPageLoupe(image, at, Offset(aim.fingerX, aim.fingerY), if (calibration != null) CalibrationColor else accent, aimLabel, measurer, smallStyle)
        }
    }
}

/**
 * The magnifier: the page around [point] three times larger, in a circle above the finger
 * (below it near the page's top), with a crosshair and the live result under it.
 */
private fun DrawScope.drawPageLoupe(
    image: ImageBitmap?,
    point: Offset,
    finger: Offset,
    accent: Color,
    text: String,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    val radius = 60.dp.toPx()
    val zoom = 3f
    val above = finger.y - 120.dp.toPx()
    val cy = if (above - radius < 0f) finger.y + 120.dp.toPx() else above
    val center = Offset(finger.x.coerceIn(radius, (size.width - radius).coerceAtLeast(radius)), cy)
    val circle = Path().apply { addOval(Rect(center, radius)) }
    clipPath(circle) {
        drawRect(Color.White)
        if (image != null) {
            withTransform({
                translate(center.x, center.y)
                scale(zoom, zoom, pivot = Offset.Zero)
                translate(-point.x, -point.y)
            }) {
                drawImage(image, dstSize = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1)))
            }
        }
        val r = 10.dp.toPx()
        drawLine(accent, center - Offset(radius, 0f), center - Offset(r, 0f), 1.dp.toPx())
        drawLine(accent, center + Offset(r, 0f), center + Offset(radius, 0f), 1.dp.toPx())
        drawLine(accent, center - Offset(0f, radius), center - Offset(0f, r), 1.dp.toPx())
        drawLine(accent, center + Offset(0f, r), center + Offset(0f, radius), 1.dp.toPx())
        drawCircle(accent, radius = 2.5.dp.toPx(), center = center)
    }
    drawCircle(accent, radius = radius, center = center, style = Stroke(2.dp.toPx()))
    if (text.isNotEmpty()) {
        val layout = measurer.measure(AnnotatedString(text), style)
        val pad = 5.dp.toPx()
        val w = layout.size.width + 2 * pad
        val h = layout.size.height + 2 * pad
        val below = center.y + radius + 4.dp.toPx()
        val tl = Offset((center.x - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), below)
        drawRoundRect(Color(0xD9000000), tl, Size(w, h), CornerRadius(6.dp.toPx()))
        drawText(layout, topLeft = tl + Offset(pad, pad))
    }
}

/**
 * Over the pages while measuring: the tool chips and the scale chip, then a card with the
 * measurement in hand (live while a point moves), a warning when the page has no scale, and what
 * to do next. While a scale is set from two points, the card leads through that instead.
 * [page] is the page on screen.
 */
@Composable
fun PdfMeasurePanel(model: PdfMeasureModel, page: Int) {
    val colors = MaterialTheme.colorScheme
    val words = rememberMeasureWords()
    val locale = currentLocale()
    val calibration = model.calibration
    val active = model.activeMeasurement()
    val aim = model.aim
    val focus = model.measurements.firstOrNull { it.id == (aim?.target?.first ?: model.focusId) }
    val shown = when {
        calibration != null -> null
        active != null && aim != null && aim.target == null -> active.copy(points = active.points + aim.point)
        active != null -> active
        else -> focus
    }
    val shownPage = shown?.space ?: page
    val scale = model.scales.of(shownPage)
    val format = model.formatOf(shownPage, locale)
    val kind = active?.kind ?: model.kind
    val n = active?.points?.size ?: 0
    val hint = stringResource(
        when {
            calibration != null -> when (calibration.points.size) {
                0 -> R.string.pdf_calibrate_first
                1 -> R.string.pdf_calibrate_second
                else -> R.string.pdf_calibrate_adjust
            }
            kind == CadMeasureKind.AREA || kind == CadMeasureKind.CHAIN ->
                if (n == 0) R.string.measure_hint_first else if (n < minPoints(kind)) R.string.measure_hint_next else R.string.measure_hint_more
            kind == CadMeasureKind.ANGLE -> when (n) {
                0 -> R.string.measure_hint_first
                1 -> R.string.measure_hint_angle_vertex
                else -> R.string.measure_hint_angle_arm
            }
            else -> if (n == 0) R.string.measure_hint_first else R.string.measure_hint_next
        },
    )
    var askLength by remember { mutableStateOf(false) }
    Surface(color = colors.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (calibration == null) {
                // The scale chip comes first: at the end of the row it scrolled off a narrow
                // screen, and the page's scale (1:100…) is what every result depends on.
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BadoChip(
                        scale?.let { model.scaleLabel(it, locale) } ?: stringResource(R.string.pdf_measure_scale),
                        selected = false,
                        onClick = { model.sheet = PdfMeasureModel.Sheet.SCALE },
                        icon = BadoIcons.Ruler,
                    )
                    for (k in PdfMeasureKinds) {
                        BadoChip(stringResource(measureKindLabel(k)), selected = model.kind == k, onClick = { model.selectKind(k) })
                    }
                }
            }
            val lines = shown?.let { pdfResultLines(it, it.measured(), format, words) }.orEmpty()
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Bado.shapes.card)
                    .background(colors.surfaceContainerHigh)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (shown != null && lines.isNotEmpty()) {
                    Text(shown.name + " · " + stringResource(R.string.pdf_measure_page, shown.space + 1), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    Text("${lines[0].first} ${lines[0].second}".trim(), style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                    if (lines.size > 1) {
                        Text(lines.drop(1).joinToString("   ") { "${it.first} ${it.second}".trim() }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                    }
                }
                if (calibration == null && scale == null) {
                    Text(stringResource(R.string.pdf_scale_none), style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (calibration != null) {
                        Spacer(Modifier.width(8.dp))
                        BadoButton(stringResource(R.string.cancel), onClick = model::cancelCalibration, kind = BadoButtonKind.QUIET)
                        if (model.calibrationReady) {
                            BadoButton(stringResource(R.string.pdf_calibrate_enter), onClick = { askLength = true }, kind = BadoButtonKind.PRIMARY)
                        }
                    } else if (active != null && (kind == CadMeasureKind.CHAIN || kind == CadMeasureKind.AREA) && n >= minPoints(kind)) {
                        Spacer(Modifier.width(8.dp))
                        BadoButton(stringResource(R.string.done), onClick = model::finishActive, icon = BadoIcons.Check, kind = BadoButtonKind.PRIMARY)
                    }
                }
            }
        }
    }
    if (askLength && model.calibrationReady) {
        CalibrationLengthDialog(model, onDismiss = { askLength = false })
    }
}

/** "Gerçek uzunluk": the real length between the two points, its unit, and whether it is for every page. */
@Composable
private fun CalibrationLengthDialog(model: PdfMeasureModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf(CadLengthUnit.METER) }
    var allPages by remember { mutableStateOf(model.scales.default != null && model.scales.pages.isEmpty()) }
    var bad by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pdf_calibrate_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    text,
                    { value ->
                        text = value
                        bad = false
                    },
                    label = { Text(stringResource(R.string.pdf_calibrate_length)) },
                    singleLine = true,
                    isError = bad,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (bad) {
                    Text(stringResource(R.string.pdf_calibrate_bad), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Segmented(PdfLengthUnits.map { MeasureFormat.lengthSymbol(it) }, PdfLengthUnits.indexOf(unit), { unit = PdfLengthUnits[it] })
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = allPages, role = Role.Checkbox) { allPages = it },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = allPages, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pdf_scale_all_pages), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            BadoButton(stringResource(R.string.ok), onClick = {
                val length = parsePositive(text)
                if (length != null && model.applyCalibration(length, unit, allPages)) {
                    onDismiss()
                } else {
                    bad = true
                }
            }, kind = BadoButtonKind.QUIET)
        },
        dismissButton = { BadoButton(stringResource(R.string.cancel), onClick = onDismiss, kind = BadoButtonKind.QUIET) },
    )
}

/** The tool bar under the pages while measuring. */
@Composable
fun PdfMeasureBar(model: PdfMeasureModel) {
    SoftToolbar {
        ToolItem(BadoIcons.List, stringResource(R.string.measure_list), onClick = { model.sheet = PdfMeasureModel.Sheet.LIST })
        ToolItem(BadoIcons.Undo, stringResource(R.string.undo), enabled = model.canUndo, onClick = model::undo)
        ToolItem(BadoIcons.Redo, stringResource(R.string.redo), enabled = model.canRedo, onClick = model::redo)
        ToolItem(BadoIcons.Ruler, stringResource(R.string.pdf_measure_scale), onClick = { model.sheet = PdfMeasureModel.Sheet.SCALE })
        ToolItem(BadoIcons.Check, stringResource(R.string.cad_measure_stop), onClick = model::stop)
    }
}

/**
 * The open measuring sheet, if any. [page] is the page on screen, [pageSize] its size in points;
 * [onShow] brings a page into view (a measurement tapped in the list).
 */
@Composable
fun PdfMeasureSheets(model: PdfMeasureModel, fileName: String, page: Int, pageSize: Pair<Float, Float>?, onShow: (Int) -> Unit) {
    val close = { model.sheet = PdfMeasureModel.Sheet.NONE }
    when (model.sheet) {
        PdfMeasureModel.Sheet.LIST -> PdfMeasureListSheet(model, fileName, onShow, close)
        PdfMeasureModel.Sheet.SCALE -> PdfScaleSheet(model, page, pageSize, close)
        PdfMeasureModel.Sheet.NONE -> Unit
    }
}

/** The words of the CSV and the copied text for PDF pages (the drawing's, with the PDF columns). */
@Composable
private fun rememberPdfMeasureWords(): MeasureWords {
    val base = rememberMeasureWords()
    val res = LocalResources.current
    return remember(base, res) {
        MeasureWords(
            kinds = base.kinds,
            header = res.getString(R.string.pdf_measure_csv_header).split(';'),
            length = base.length,
            area = base.area,
            perimeter = base.perimeter,
            angle = base.angle,
            reflex = base.reflex,
            radius = base.radius,
            diameter = base.diameter,
            slope = base.slope,
        )
    }
}

/** The measurements of this document: tap one to see it, rename, hide or delete it; share or save them as CSV, or copy them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfMeasureListSheet(model: PdfMeasureModel, fileName: String, onShow: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val words = rememberPdfMeasureWords()
    val locale = currentLocale()
    var renaming by remember { mutableStateOf<Measurement?>(null) }
    val items = model.measurements
    val notSet = stringResource(R.string.pdf_scale_not_set)
    val pointMm = model.paperMeters * 1000.0
    val csv = {
        measurementsCsv(
            items,
            words,
            formatOf = { m -> model.formatOf(m.space, locale) },
            linesOf = ::pdfResultLines,
            pointText = { f, p -> pdfPointText(f, p, pointMm) },
            extra = { m -> listOf((m.space + 1).toString(), model.scales.of(m.space)?.let { model.scaleLabel(it, locale) } ?: notSet) },
        )
    }
    val csvName = fileName.substringBeforeLast('.') + "-" + stringResource(R.string.measure_csv_file) + ".csv"
    val xlsxName = XlsxExport.fileName(fileName, stringResource(R.string.measure_csv_file))
    val xlsxWords = rememberXlsxMeasureWords(MeasureFormat.lengthSymbol(model.units.length), "mm")
    // Plain arithmetic and the spreadsheet engine on a blank workbook: the PDF is not touched.
    val saveXlsx = rememberXlsxSaver {
        val list = items
        val units = model.units
        val scaleOf = { m: Measurement -> model.scales.of(m.space)?.let { model.scaleLabel(it, locale) } ?: notSet }
        withContext(Dispatchers.Default) {
            val rows = measurementXlsxRows(
                list,
                words,
                formatOf = { m -> model.formatOf(m.space, locale) },
                pointText = { f, p -> pdfPointText(f, p, pointMm) },
                point = { _, p -> XlsxPoint(p.x * pointMm, p.y * pointMm, null) },
                page = { m -> m.space + 1 },
                scale = scaleOf,
            )
            measurementsXlsx(xlsxWords, true, units.decimals.coerceIn(0, 8).toUInt(), 1u, rows)
        }
    }
    val savedText = stringResource(R.string.saved)
    val failedText = stringResource(R.string.save_failed, "CSV")
    val copiedText = stringResource(R.string.copied)
    val saveCsv = rememberLauncherForActivityResult(CreateFile()) { uri ->
        if (uri != null) {
            val text = csv()
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    // "wt" truncates: without it some providers leave an old file's tail behind.
                    runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) } != null }.getOrDefault(false)
                }
                Toast.makeText(context, if (ok) savedText else failedText, Toast.LENGTH_SHORT).show()
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.measure_list),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        BadoToolRow(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState())) {
            BadoToolButton(stringResource(R.string.measure_share_csv), enabled = items.isNotEmpty(), icon = BadoIcons.Share, onClick = {
                val uri = runCatching { Share.textFile(context, csv(), csvName) }.getOrNull()
                if (uri != null) Share.file(context, uri, csvName, "text/csv")
            })
            BadoToolButton(stringResource(R.string.measure_save_csv), enabled = items.isNotEmpty(), icon = BadoIcons.Save, onClick = {
                saveCsv.launch(CreateFile.Request(csvName, "text/csv"))
            })
            BadoToolButton(stringResource(R.string.xlsx_export), enabled = items.isNotEmpty(), icon = BadoIcons.Sheet, onClick = {
                saveXlsx(xlsxName)
            })
            BadoToolButton(stringResource(R.string.copy), enabled = items.isNotEmpty(), icon = BadoIcons.Duplicate, onClick = {
                val text = measurementsText(items, words, { m -> model.formatOf(m.space, locale) }, ::pdfResultLines)
                context.getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText(csvName, text))
                Toast.makeText(context, copiedText, Toast.LENGTH_SHORT).show()
            })
        }
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.pdf_measure_list_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        val hiddenWord = stringResource(R.string.measure_hidden)
        LazyColumn {
            items(items, key = { it.id }) { m ->
                val lines = pdfResultLines(m, m.measured(), model.formatOf(m.space, locale), words)
                val summary = (words.kinds[m.kind] ?: "") + (lines.firstOrNull()?.let { " · ${it.second}" } ?: "") +
                    " · " + stringResource(R.string.pdf_measure_page, m.space + 1) + (if (m.hidden) " · $hiddenWord" else "")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(onClickLabel = stringResource(R.string.measure_zoom)) {
                            model.focus(m.id)
                            onShow(m.space)
                            onDismiss()
                        }
                        .padding(start = 24.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = MaterialTheme.typography.titleSmall)
                        Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BadoIconButton(
                        if (m.hidden) BadoIcons.EyeOff else BadoIcons.Eye,
                        stringResource(if (m.hidden) R.string.show else R.string.hide) + ": " + m.name,
                        onClick = { model.toggleHidden(m.id) },
                    )
                    BadoIconButton(BadoIcons.Rename, stringResource(R.string.measure_rename) + ": " + m.name, onClick = { renaming = m })
                    BadoIconButton(BadoIcons.Trash, stringResource(R.string.delete) + ": " + m.name, onClick = { model.delete(m.id) }, tint = MaterialTheme.colorScheme.error)
                }
            }
        }
        Spacer(Modifier.size(24.dp))
    }
    renaming?.let { m ->
        var name by remember(m.id) { mutableStateOf(m.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.measure_rename)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.measure_name)) }, singleLine = true) },
            confirmButton = {
                BadoButton(stringResource(R.string.ok), onClick = {
                    model.rename(m.id, name)
                    renaming = null
                }, kind = BadoButtonKind.QUIET)
            },
            dismissButton = { BadoButton(stringResource(R.string.cancel), onClick = { renaming = null }, kind = BadoButtonKind.QUIET) },
        )
    }
}

/**
 * "Ölçek ve birimler": the page's scale (its own or the document's), the page's paper size, setting
 * the scale from two points or as a ratio (this page or every page), the length unit and decimals.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfScaleSheet(model: PdfMeasureModel, page: Int, pageSize: Pair<Float, Float>?, onDismiss: () -> Unit) {
    val locale = currentLocale()
    val scales = model.scales
    val own = scales.pages[page]
    val current = scales.of(page)
    val u = model.units
    var allPages by remember { mutableStateOf(scales.pages.isEmpty()) }
    var ratioText by remember { mutableStateOf("") }
    var badRatio by remember { mutableStateOf(false) }
    val paper = remember(pageSize) { pageSize?.let { (w, h) -> measuringMath(null) { pdfPaperSize(w.toDouble(), h.toDouble()) } } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.pdf_scale_title), style = MaterialTheme.typography.titleLarge)
            val label = when {
                own != null -> model.scaleLabel(own, locale)
                current != null -> stringResource(R.string.pdf_scale_of_document, model.scaleLabel(current, locale))
                else -> stringResource(R.string.pdf_scale_not_set)
            }
            Text(stringResource(R.string.pdf_scale_this_page, page + 1, label), style = MaterialTheme.typography.bodyLarge)
            if (paper != null) {
                val size = String.format(locale, "%.0f × %.0f mm", paper.widthMm, paper.heightMm) + (paper.sheet?.let { " ($it)" } ?: "")
                Text(stringResource(R.string.pdf_scale_paper, size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = allPages, role = Role.Switch) { allPages = it },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pdf_scale_all_pages), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.pdf_scale_all_pages_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = allPages, onCheckedChange = null)
            }
            BadoSectionLabel(stringResource(R.string.pdf_scale_from_points))
            Text(stringResource(R.string.pdf_scale_from_points_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BadoButton(stringResource(R.string.pdf_scale_from_points), onClick = {
                model.startCalibration(page)
                onDismiss()
            }, icon = BadoIcons.Ruler, kind = BadoButtonKind.PRIMARY)
            BadoSectionLabel(stringResource(R.string.pdf_scale_ratio))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in PdfScaleRatios) {
                    BadoChip(
                        "1:" + String.format(Locale.ROOT, "%.0f", r),
                        selected = current?.ratio == r,
                        onClick = { model.setRatio(if (allPages) null else page, r) },
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    ratioText,
                    { value ->
                        ratioText = value
                        badRatio = false
                    },
                    label = { Text(stringResource(R.string.pdf_scale_custom)) },
                    singleLine = true,
                    isError = badRatio,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                BadoButton(stringResource(R.string.apply), onClick = {
                    val r = parseRatio(ratioText)
                    if (r != null && model.setRatio(if (allPages) null else page, r)) {
                        ratioText = ""
                    } else {
                        badRatio = true
                    }
                })
            }
            if (badRatio) {
                Text(stringResource(R.string.pdf_scale_bad_ratio), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.pdf_scale_ratio_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (current != null) {
                BadoButton(stringResource(R.string.pdf_scale_remove), onClick = {
                    if (own != null) model.setScale(page, null) else model.setScale(null, null)
                }, icon = BadoIcons.Trash, kind = BadoButtonKind.DANGER)
            }
            BadoSectionLabel(stringResource(R.string.units_length))
            Segmented(PdfLengthUnits.map { MeasureFormat.lengthSymbol(it) }, PdfLengthUnits.indexOf(u.length), { model.changeUnits(u.copy(length = PdfLengthUnits[it])) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.units_decimals, u.decimals), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                BadoIconButton(BadoIcons.Minus, stringResource(R.string.units_decimals, u.decimals - 1), onClick = { model.changeUnits(u.copy(decimals = (u.decimals - 1).coerceAtLeast(0))) }, enabled = u.decimals > 0)
                BadoIconButton(BadoIcons.Plus, stringResource(R.string.units_decimals, u.decimals + 1), onClick = { model.changeUnits(u.copy(decimals = (u.decimals + 1).coerceAtMost(6))) }, enabled = u.decimals < 6)
            }
            Spacer(Modifier.size(16.dp))
        }
    }
}
