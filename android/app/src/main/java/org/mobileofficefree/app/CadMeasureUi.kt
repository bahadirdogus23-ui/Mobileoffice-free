package org.mobileofficefree.app

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.CadAreaUnit
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadSnapModes
import org.mobileofficefree.engine.XlsxMeasureWords
import org.mobileofficefree.engine.measurementsXlsx

/*
 * The CAD measuring screen parts (docs/CAD-OLCUM.md): the measurements drawn over the drawing
 * with their movable points and the magnifier, the tool chips and the result card, and the sheets
 * for the measurement list, snapping and units.
 */

/** The measuring tools in the order the chips show them. */
val MeasureKinds = listOf(
    CadMeasureKind.DISTANCE, CadMeasureKind.CHAIN, CadMeasureKind.AREA, CadMeasureKind.ANGLE,
    CadMeasureKind.RADIUS, CadMeasureKind.COORDINATE, CadMeasureKind.SLOPE, CadMeasureKind.DELTA,
)

@StringRes
fun measureKindLabel(kind: CadMeasureKind): Int = when (kind) {
    CadMeasureKind.DISTANCE -> R.string.measure_kind_distance
    CadMeasureKind.CHAIN -> R.string.measure_kind_chain
    CadMeasureKind.AREA -> R.string.measure_kind_area
    CadMeasureKind.ANGLE -> R.string.measure_kind_angle
    CadMeasureKind.RADIUS -> R.string.measure_kind_radius
    CadMeasureKind.COORDINATE -> R.string.measure_kind_coordinate
    CadMeasureKind.SLOPE -> R.string.measure_kind_slope
    CadMeasureKind.DELTA -> R.string.measure_kind_delta
}

/** The name of a snap the engine reports ("Endpoint"…), or null for a free point. */
@StringRes
fun snapLabel(kind: String): Int? = when (kind) {
    "Endpoint" -> R.string.snap_end
    "Vertex" -> R.string.snap_vertex
    "Midpoint" -> R.string.snap_mid
    "Center" -> R.string.snap_center
    "Intersection" -> R.string.snap_intersection
    "Nearest" -> R.string.snap_nearest
    "Quadrant" -> R.string.snap_quadrant
    "Node" -> R.string.snap_node
    "Insertion" -> R.string.snap_insertion
    else -> null
}

/** The words results, the list and the export use, in the app's language. */
@Composable
fun rememberMeasureWords(): MeasureWords {
    val res = LocalResources.current
    val config = LocalConfiguration.current
    return remember(config, res) {
        MeasureWords(
            kinds = MeasureKinds.associateWith { res.getString(measureKindLabel(it)) },
            header = res.getString(R.string.measure_csv_header).split(';'),
            length = res.getString(R.string.measure_length),
            area = res.getString(R.string.measure_area),
            perimeter = res.getString(R.string.measure_perimeter),
            angle = res.getString(R.string.measure_angle),
            reflex = res.getString(R.string.measure_reflex),
            radius = res.getString(R.string.measure_radius),
            diameter = res.getString(R.string.measure_diameter),
            slope = res.getString(R.string.measure_slope),
        )
    }
}

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

/** The measurement colour on the dark or the white sheet. */
fun measureAccent(dark: Boolean) = if (dark) Color(0xFFFFC107) else Color(0xFFD32F2F)

/**
 * The measurements of this tab drawn over the drawing: lines, the area's fill, the angle's arc,
 * a label with the main result, and every movable point as a handle marked with what it snapped
 * to. While a finger aims or moves a point, a magnifier above it shows the spot three times
 * larger with the snap and its coordinates.
 */
@Composable
fun MeasureOverlay(vm: CadViewModel, state: CadUiState) {
    val accent = measureAccent(state.dark)
    val measurer = rememberTextMeasurer()
    val words = rememberMeasureWords()
    val format = vm.measureFormat(currentLocale())
    val items = vm.measurements.filter { it.space == state.space && !it.hidden }
    val labelStyle = MaterialTheme.typography.labelLarge.copy(color = Color.White)
    val smallStyle = MaterialTheme.typography.labelMedium.copy(color = Color.White)
    val sheet = if (state.dark) Color(0xFF212830) else Color.White
    val aim = vm.aim
    val aimSnap = aim?.point?.snap?.let { snapLabel(it) }?.let { stringResource(it) }
    val aimText = aim?.let { a ->
        "X ${format.coordinate(a.point.x)}  Y ${format.coordinate(a.point.y)}" +
            (a.point.z?.takeIf { it != 0.0 }?.let { "  Z ${format.coordinate(it)}" } ?: "") +
            (aimSnap?.let { "\n$it" } ?: "")
    }
    val a11y = stringResource(R.string.a11y_measure_overlay, items.size) + (aimText?.let { " · " + stringResource(R.string.a11y_measure_aim, it) } ?: "")
    // While a new point is aimed, the measurement taking points shows it already placed.
    val active = vm.activeMeasurement()
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = a11y }) {
        if (vm.view == null) return@Canvas
        for (m in items) {
            val shown = if (aim != null && aim.target == null && m.id == active?.id) m.copy(points = m.points + aim.point) else m
            drawMeasurement(
                shown,
                { p -> vm.screenOf(p.x to p.y)?.let { Offset(it.first, it.second) } },
                accent,
                m.id == vm.activeId,
                resultLines(shown, shown.measured(), format, words),
                measurer,
                labelStyle,
            )
        }
        if (aim != null) {
            val p = vm.screenOf(aim.point.x to aim.point.y) ?: return@Canvas
            val c = Offset(p.first, p.second)
            if (aim.target == null && active == null) drawSnapMarker(aim.point.snap, c, accent, 9.dp.toPx(), 2.5.dp.toPx())
            drawLoupe(vm, c, Offset(aim.fingerX, aim.fingerY), accent, sheet, aim.point.snap, aimText.orEmpty(), measurer, smallStyle)
        }
    }
}

/**
 * One measurement over a drawing or a PDF page: [screen] places its points, [lines] are its
 * results (the first one is the label), [active] rings the points of the one taking points.
 */
internal fun DrawScope.drawMeasurement(
    m: Measurement,
    screen: (MeasurePoint) -> Offset?,
    accent: Color,
    active: Boolean,
    lines: List<Pair<String, String>>,
    measurer: androidx.compose.ui.text.TextMeasurer,
    labelStyle: TextStyle,
) {
    val pts = m.points.mapNotNull(screen)
    if (pts.size != m.points.size) return
    val line = 2.5.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))
    val faint = accent.copy(alpha = 0.6f)
    when (m.kind) {
        CadMeasureKind.AREA -> if (pts.size >= 2) {
            val path = Path().apply {
                moveTo(pts[0].x, pts[0].y)
                for (q in pts.drop(1)) lineTo(q.x, q.y)
                close()
            }
            if (pts.size >= 3) drawPath(path, accent.copy(alpha = 0.18f))
            drawPath(path, accent, style = Stroke(line))
        }
        CadMeasureKind.ANGLE -> {
            if (pts.size >= 2) drawLine(accent, pts[1], pts[0], line)
            if (pts.size >= 3) {
                drawLine(accent, pts[1], pts[2], line)
                val r = 28.dp.toPx()
                val a1 = Math.toDegrees(kotlin.math.atan2((pts[0].y - pts[1].y).toDouble(), (pts[0].x - pts[1].x).toDouble())).toFloat()
                val a2 = Math.toDegrees(kotlin.math.atan2((pts[2].y - pts[1].y).toDouble(), (pts[2].x - pts[1].x).toDouble())).toFloat()
                var sweep = a2 - a1
                while (sweep > 180f) sweep -= 360f
                while (sweep <= -180f) sweep += 360f
                drawArc(accent, a1, sweep, useCenter = false, topLeft = pts[1] - Offset(r, r), size = Size(2 * r, 2 * r), style = Stroke(line))
            }
        }
        CadMeasureKind.RADIUS -> if (pts.size >= 2) {
            drawLine(accent, pts[0], pts[1], line)
            drawCircle(faint, radius = (pts[1] - pts[0]).getDistance(), center = pts[0], style = Stroke(1.5.dp.toPx(), pathEffect = dash))
        }
        CadMeasureKind.DELTA, CadMeasureKind.SLOPE -> if (pts.size >= 2) {
            // The right-angled legs: ΔX along, ΔY up.
            val corner = Offset(pts[1].x, pts[0].y)
            drawLine(faint, pts[0], corner, 1.5.dp.toPx(), pathEffect = dash)
            drawLine(faint, corner, pts[1], 1.5.dp.toPx(), pathEffect = dash)
            drawLine(accent, pts[0], pts[1], line)
        }
        else -> for (i in 1 until pts.size) drawLine(accent, pts[i - 1], pts[i], line)
    }
    // The label: the main result next to the measurement.
    val main = lines.firstOrNull()?.second
    if (main != null && pts.isNotEmpty()) {
        val anchor = when (m.kind) {
            CadMeasureKind.AREA -> Offset(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat())
            CadMeasureKind.ANGLE -> pts[1] + Offset(14.dp.toPx(), 14.dp.toPx())
            CadMeasureKind.COORDINATE -> pts[0] + Offset(14.dp.toPx(), -36.dp.toPx())
            CadMeasureKind.CHAIN -> (pts[pts.size - 2] + pts[pts.size - 1]) / 2f
            else -> (pts[0] + pts[pts.size - 1]) / 2f
        }
        val text = if (m.kind == CadMeasureKind.COORDINATE) {
            lines.joinToString("\n") { "${it.first} ${it.second}" }
        } else {
            main
        }
        val layout = measurer.measure(AnnotatedString(text), labelStyle)
        val pad = 6.dp.toPx()
        val w = layout.size.width + 2 * pad
        val h = layout.size.height + 2 * pad
        val tl = Offset((anchor.x - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), (anchor.y - h / 2).coerceIn(0f, (size.height - h).coerceAtLeast(0f)))
        drawRoundRect(Color(0xD9000000), tl, Size(w, h), CornerRadius(6.dp.toPx()))
        drawText(layout, topLeft = tl + Offset(pad, pad))
    }
    if (!m.editable) return
    pts.forEachIndexed { i, p ->
        val snap = m.points[i].snap
        if (active) drawCircle(accent.copy(alpha = 0.25f), radius = 14.dp.toPx(), center = p)
        if (snap.isEmpty()) {
            drawCircle(accent, radius = 6.dp.toPx(), center = p)
            drawCircle(Color.White, radius = 2.5.dp.toPx(), center = p)
        } else {
            drawSnapMarker(snap, p, accent, 7.dp.toPx(), 2.5.dp.toPx())
        }
    }
}

/**
 * The CAD-style mark of a snap at [c]: a square for an end, a square with a dot for a polyline
 * corner, a triangle for a middle, a circle for a centre, a cross for a crossing, an hourglass for
 * the nearest point, a diamond for a quadrant; a dot for a free point.
 */
fun DrawScope.drawSnapMarker(kind: String, c: Offset, color: Color, r: Float, width: Float) {
    val stroke = Stroke(width)
    fun poly(p: List<Offset>) = Path().apply {
        moveTo(p[0].x, p[0].y)
        for (q in p.drop(1)) lineTo(q.x, q.y)
        close()
    }
    when (kind) {
        "Endpoint", "Insertion" -> drawRect(color, c - Offset(r, r), Size(2 * r, 2 * r), style = stroke)
        "Vertex" -> {
            drawRect(color, c - Offset(r, r), Size(2 * r, 2 * r), style = stroke)
            drawCircle(color, radius = width, center = c)
        }
        "Midpoint" -> drawPath(poly(listOf(Offset(c.x, c.y - r), Offset(c.x + r, c.y + r * 0.8f), Offset(c.x - r, c.y + r * 0.8f))), color, style = stroke)
        "Center" -> drawCircle(color, radius = r, center = c, style = stroke)
        "Node" -> {
            drawCircle(color, radius = r, center = c, style = stroke)
            drawLine(color, c - Offset(r * 0.7f, r * 0.7f), c + Offset(r * 0.7f, r * 0.7f), width)
            drawLine(color, c + Offset(-r * 0.7f, r * 0.7f), c + Offset(r * 0.7f, -r * 0.7f), width)
        }
        "Intersection" -> {
            drawLine(color, c - Offset(r, r), c + Offset(r, r), width * 1.3f)
            drawLine(color, c + Offset(-r, r), c + Offset(r, -r), width * 1.3f)
        }
        "Nearest" -> drawPath(poly(listOf(Offset(c.x - r, c.y - r), Offset(c.x + r, c.y - r), Offset(c.x - r, c.y + r), Offset(c.x + r, c.y + r))), color, style = stroke)
        "Quadrant" -> drawPath(poly(listOf(Offset(c.x, c.y - r), Offset(c.x + r, c.y), Offset(c.x, c.y + r), Offset(c.x - r, c.y))), color, style = stroke)
        else -> {
            drawCircle(color, radius = r * 0.85f, center = c)
            drawCircle(Color.White, radius = r * 0.35f, center = c)
        }
    }
}

/**
 * The magnifier: the drawing around [point] three times larger, in a circle above the finger
 * (below it near the top edge), with a crosshair, the snap mark and the coordinates under it.
 */
private fun DrawScope.drawLoupe(
    vm: CadViewModel,
    point: Offset,
    finger: Offset,
    accent: Color,
    sheet: Color,
    snap: String,
    text: String,
    measurer: androidx.compose.ui.text.TextMeasurer,
    style: TextStyle,
) {
    val frame = vm.frame ?: return
    val view = vm.view ?: return
    val radius = 60.dp.toPx()
    val zoom = 3f
    val above = finger.y - 120.dp.toPx()
    val cy = if (above - radius < 0f) finger.y + 120.dp.toPx() else above
    val center = Offset(finger.x.coerceIn(radius, (size.width - radius).coerceAtLeast(radius)), cy)
    val circle = Path().apply { addOval(Rect(center, radius)) }
    clipPath(circle) {
        drawRect(sheet)
        // The frame as the main canvas maps it, then magnified about the aimed point.
        val k = (view.scale / frame.view.scale).toFloat()
        val tx = ((frame.view.centerX - view.centerX) * view.scale).toFloat()
        val ty = (-(frame.view.centerY - view.centerY) * view.scale).toFloat()
        val half = Offset(size.width / 2, size.height / 2)
        withTransform({
            translate(center.x, center.y)
            scale(zoom, zoom, pivot = Offset.Zero)
            translate(-point.x, -point.y)
            translate(half.x + tx, half.y + ty)
            scale(k, k, pivot = Offset.Zero)
            translate(-half.x, -half.y)
        }) {
            drawImage(frame.bitmap.asImageBitmap())
        }
        val r = 14.dp.toPx()
        drawLine(accent, center - Offset(radius, 0f), center - Offset(r, 0f), 1.dp.toPx())
        drawLine(accent, center + Offset(r, 0f), center + Offset(radius, 0f), 1.dp.toPx())
        drawLine(accent, center - Offset(0f, radius), center - Offset(0f, r), 1.dp.toPx())
        drawLine(accent, center + Offset(0f, r), center + Offset(0f, radius), 1.dp.toPx())
        drawSnapMarker(snap, center, accent, 9.dp.toPx(), 2.5.dp.toPx())
    }
    drawCircle(accent, radius = radius, center = center, style = Stroke(2.dp.toPx()))
    if (text.isNotEmpty()) {
        val layout = measurer.measure(AnnotatedString(text), style)
        val pad = 5.dp.toPx()
        val w = layout.size.width + 2 * pad
        val h = layout.size.height + 2 * pad
        val below = center.y + radius + 4.dp.toPx()
        val top = if (below + h > size.height) center.y - radius - 4.dp.toPx() - h else below
        val tl = Offset((center.x - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f)), top)
        drawRoundRect(Color(0xD9000000), tl, Size(w, h), CornerRadius(6.dp.toPx()))
        drawText(layout, topLeft = tl + Offset(pad, pad))
    }
}

/**
 * Over the top of the drawing while measuring: the tool chips, then a card with the measurement
 * in hand (its results live while a point moves) and what to do next. Screen readers hear the
 * card when it changes.
 */
@Composable
fun MeasurePanel(vm: CadViewModel, state: CadUiState) {
    val colors = MaterialTheme.colorScheme
    val words = rememberMeasureWords()
    val format = vm.measureFormat(currentLocale())
    val active = vm.activeMeasurement()
    val aim = vm.aim
    val focus = vm.measurements.firstOrNull { it.id == (aim?.target?.first ?: vm.focusId) && it.space == state.space }
    val shown = when {
        active != null && aim != null && aim.target == null -> active.copy(points = active.points + aim.point)
        active != null -> active
        else -> focus
    }
    val kind = active?.kind ?: vm.measureKind
    val n = active?.points?.size ?: 0
    val hint = stringResource(
        when (kind) {
            CadMeasureKind.COORDINATE -> R.string.measure_hint_coordinate
            CadMeasureKind.AREA -> if (n == 0) R.string.measure_hint_area else if (n < 3) R.string.measure_hint_next else R.string.measure_hint_more
            CadMeasureKind.CHAIN -> if (n == 0) R.string.measure_hint_first else if (n < 2) R.string.measure_hint_next else R.string.measure_hint_more
            CadMeasureKind.ANGLE -> when (n) {
                0 -> R.string.measure_hint_first
                1 -> R.string.measure_hint_angle_vertex
                else -> R.string.measure_hint_angle_arm
            }
            CadMeasureKind.RADIUS -> if (n == 0) R.string.measure_hint_radius else R.string.measure_hint_radius_rim
            else -> if (n == 0) R.string.measure_hint_first else R.string.measure_hint_next
        },
    )
    Column(
        Modifier
            .fillMaxWidth()
            // Touches on the panel are the panel's: they do not place points on the drawing below.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (k in MeasureKinds) {
                BadoChip(stringResource(measureKindLabel(k)), selected = vm.measureKind == k, onClick = { vm.selectMeasureKind(k) })
            }
        }
        val lines = shown?.let { resultLines(it, it.measured(), format, words) }.orEmpty()
        Column(
            Modifier
                .fillMaxWidth()
                .clip(Bado.shapes.card)
                .background(colors.surfaceContainerHigh.copy(alpha = 0.94f))
                .semantics { liveRegion = LiveRegionMode.Polite }
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            if (shown != null && lines.isNotEmpty()) {
                Text(shown.name, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                Text("${lines[0].first} ${lines[0].second}".trim(), style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
                if (lines.size > 1) {
                    Text(lines.drop(1).joinToString("   ") { "${it.first} ${it.second}".trim() }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (active != null && (kind == CadMeasureKind.CHAIN || kind == CadMeasureKind.AREA) && n >= minPoints(kind)) {
                    Spacer(Modifier.width(8.dp))
                    BadoButton(stringResource(R.string.done), onClick = vm::finishActive, icon = BadoIcons.Check, kind = BadoButtonKind.PRIMARY)
                }
            }
        }
    }
}

/**
 * The column and sheet names of the Excel export, in the app's language. [perimeterUnit] is the
 * length unit perimeters are given in; [coordinateUnit] names the points' unit ("mm" on paper),
 * empty for drawing coordinates.
 */
@Composable
fun rememberXlsxMeasureWords(perimeterUnit: String, coordinateUnit: String = ""): XlsxMeasureWords {
    val res = LocalResources.current
    val config = LocalConfiguration.current
    return remember(config, res, perimeterUnit, coordinateUnit) {
        val axis = { a: String -> if (coordinateUnit.isEmpty()) a else "$a ($coordinateUnit)" }
        XlsxMeasureWords(
            sheet = res.getString(R.string.xlsx_sheet_measurements),
            pointsSheet = res.getString(R.string.xlsx_sheet_points),
            no = res.getString(R.string.xlsx_col_no),
            name = res.getString(R.string.xlsx_col_name),
            kind = res.getString(R.string.xlsx_col_kind),
            page = res.getString(R.string.xlsx_col_page),
            value = res.getString(R.string.xlsx_col_value),
            unit = res.getString(R.string.xlsx_col_unit),
            areaM2 = res.getString(R.string.xlsx_col_area_m2),
            donum = res.getString(R.string.xlsx_col_donum),
            hectare = res.getString(R.string.xlsx_col_hectare),
            perimeter = res.getString(R.string.xlsx_col_perimeter, perimeterUnit),
            scale = res.getString(R.string.xlsx_col_scale),
            points = res.getString(R.string.xlsx_col_points),
            total = res.getString(R.string.xlsx_total),
            pointNo = res.getString(R.string.xlsx_col_point_no),
            x = axis("X"),
            y = axis("Y"),
            z = axis("Z"),
        )
    }
}

/** The measurements of this drawing: tap one to see it, rename, hide or delete it; share them as CSV or copy them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasureListSheet(vm: CadViewModel, state: CadUiState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val words = rememberMeasureWords()
    val format = vm.measureFormat(currentLocale())
    var renaming by remember { mutableStateOf<Measurement?>(null) }
    val items = vm.measurements
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.measure_list),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        val copiedText = stringResource(R.string.copied)
        val csvName = state.fileName.substringBeforeLast('.') + "-" + stringResource(R.string.measure_csv_file) + ".csv"
        val xlsxName = XlsxExport.fileName(state.fileName, stringResource(R.string.measure_csv_file))
        val xlsxWords = rememberXlsxMeasureWords(MeasureFormat.lengthSymbol(format.units.length))
        // The workbook is plain arithmetic and the spreadsheet engine on a blank workbook: no
        // drawing is touched, so it is built off the UI thread without the drawing's engine thread.
        val saveXlsx = rememberXlsxSaver {
            withContext(Dispatchers.Default) {
                // The scale factor the person set (1 when none), as the "Ölçek" column shows it.
                val factor = format.units.scale
                val scaleText = if (factor == 1.0) "" else "× " + format.number(factor, if (factor % 1.0 == 0.0) 0 else 3)
                val rows = measurementXlsxRows(items, words, formatOf = { format }, scale = { scaleText })
                measurementsXlsx(xlsxWords, false, format.units.decimals.coerceIn(0, 8).toUInt(), maxOf(format.units.decimals, 3).coerceIn(0, 8).toUInt(), rows)
            }
        }
        BadoToolRow(Modifier.padding(horizontal = 12.dp).horizontalScroll(rememberScrollState())) {
            BadoToolButton(stringResource(R.string.measure_share_csv), enabled = items.isNotEmpty(), icon = BadoIcons.Share, onClick = {
                val uri = runCatching { Share.textFile(context, measurementsCsv(items, format, words), csvName) }.getOrNull()
                if (uri != null) Share.file(context, uri, csvName, "text/csv")
            })
            BadoToolButton(stringResource(R.string.xlsx_export), enabled = items.isNotEmpty(), icon = BadoIcons.Sheet, onClick = {
                saveXlsx(xlsxName)
            })
            BadoToolButton(stringResource(R.string.copy), enabled = items.isNotEmpty(), icon = BadoIcons.Duplicate, onClick = {
                context.getSystemService(android.content.ClipboardManager::class.java)
                    ?.setPrimaryClip(android.content.ClipData.newPlainText(csvName, measurementsText(items, format, words)))
                android.widget.Toast.makeText(context, copiedText, android.widget.Toast.LENGTH_SHORT).show()
            })
        }
        if (items.isEmpty()) {
            Text(
                stringResource(R.string.measure_list_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        val hiddenWord = stringResource(R.string.measure_hidden)
        LazyColumn {
            items(items, key = { it.id }) { m ->
                val lines = resultLines(m, m.measured(), format, words)
                val summary = (words.kinds[m.kind] ?: "") + (lines.firstOrNull()?.let { " · ${it.second}" } ?: "") +
                    (if (state.spaces.size > 1) " · ${state.spaces.getOrNull(m.space).orEmpty()}" else "") +
                    (if (m.hidden) " · $hiddenWord" else "")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(onClickLabel = stringResource(R.string.measure_zoom)) {
                            vm.zoomToMeasurement(m.id)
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
                        onClick = { vm.toggleMeasurementHidden(m.id) },
                    )
                    BadoIconButton(BadoIcons.Rename, stringResource(R.string.measure_rename) + ": " + m.name, onClick = { renaming = m })
                    BadoIconButton(BadoIcons.Trash, stringResource(R.string.delete) + ": " + m.name, onClick = { vm.deleteMeasurement(m.id) }, tint = MaterialTheme.colorScheme.error)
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
                    vm.renameMeasurement(m.id, name)
                    renaming = null
                }, kind = BadoButtonKind.QUIET)
            },
            dismissButton = { BadoButton(stringResource(R.string.cancel), onClick = { renaming = null }, kind = BadoButtonKind.QUIET) },
        )
    }
}

/** "Yakalama": which snaps measuring uses, each with the mark it shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapSheet(vm: CadViewModel, dark: Boolean, onDismiss: () -> Unit) {
    val m = vm.snaps
    val accent = measureAccent(dark)
    val rows: List<Triple<Int, String, (Boolean) -> CadSnapModes>> = listOf(
        Triple(R.string.snap_toggle_end, "Endpoint", { on: Boolean -> m.copy(endpoint = on) }),
        Triple(R.string.snap_toggle_vertex, "Vertex", { on: Boolean -> m.copy(vertex = on) }),
        Triple(R.string.snap_toggle_mid, "Midpoint", { on: Boolean -> m.copy(midpoint = on) }),
        Triple(R.string.snap_toggle_center, "Center", { on: Boolean -> m.copy(center = on) }),
        Triple(R.string.snap_toggle_intersection, "Intersection", { on: Boolean -> m.copy(intersection = on) }),
        Triple(R.string.snap_toggle_nearest, "Nearest", { on: Boolean -> m.copy(nearest = on) }),
    )
    val values = listOf(m.endpoint, m.vertex, m.midpoint, m.center, m.intersection, m.nearest)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(stringResource(R.string.measure_snaps), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        rows.forEachIndexed { i, (label, kind, set) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = values[i], role = Role.Checkbox) { vm.setSnapModes(set(it)) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = values[i], onCheckedChange = null)
                Canvas(Modifier.size(28.dp)) { drawSnapMarker(kind, center, accent, 8.dp.toPx(), 2.dp.toPx()) }
                Spacer(Modifier.width(12.dp))
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Text(
            stringResource(R.string.snap_toggles_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        Spacer(Modifier.size(24.dp))
    }
}

/** "Birimler": the drawing's unit (from INSUNITS or chosen), length and area units, decimals and a scale factor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnitsSheet(vm: CadViewModel, onDismiss: () -> Unit) {
    val u = vm.units
    val fileMeters = vm.fileMeters
    val inch = stringResource(R.string.unit_inch)
    val fileLabel = fileMeters?.let { unitName(it, inch) } ?: "—"
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.measure_units), style = MaterialTheme.typography.titleLarge)
            BadoSectionLabel(stringResource(R.string.units_drawing))
            val choices: List<Pair<Double?, String>> = listOf(null to stringResource(R.string.units_from_file, fileLabel)) +
                listOf(0.001, 0.01, 0.1, 1.0, 1000.0, 0.0254, 0.3048).map { it to unitName(it, inch) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((meters, label) in choices) {
                    BadoChip(label, selected = u.drawingMeters == meters, onClick = { vm.setMeasureUnits(u.copy(drawingMeters = meters)) })
                }
            }
            if (fileMeters == null && u.drawingMeters == null) {
                Text(stringResource(R.string.units_file_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            BadoSectionLabel(stringResource(R.string.units_length))
            val lengths = listOf(CadLengthUnit.MILLIMETER, CadLengthUnit.CENTIMETER, CadLengthUnit.METER, CadLengthUnit.KILOMETER)
            Segmented(lengths.map { MeasureFormat.lengthSymbol(it) }, lengths.indexOf(u.length), { vm.setMeasureUnits(u.copy(length = lengths[it])) })
            BadoSectionLabel(stringResource(R.string.units_area))
            val areas = listOf(CadAreaUnit.SQUARE_METER, CadAreaUnit.DONUM, CadAreaUnit.HECTARE)
            Segmented(
                listOf("m²", stringResource(R.string.unit_donum), stringResource(R.string.unit_hectare)),
                areas.indexOf(u.area),
                { vm.setMeasureUnits(u.copy(area = areas[it])) },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.units_decimals, u.decimals), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                BadoIconButton(BadoIcons.Minus, stringResource(R.string.units_decimals, u.decimals - 1), onClick = { vm.setMeasureUnits(u.copy(decimals = (u.decimals - 1).coerceAtLeast(0))) }, enabled = u.decimals > 0)
                BadoIconButton(BadoIcons.Plus, stringResource(R.string.units_decimals, u.decimals + 1), onClick = { vm.setMeasureUnits(u.copy(decimals = (u.decimals + 1).coerceAtMost(6))) }, enabled = u.decimals < 6)
            }
            BadoSectionLabel(stringResource(R.string.units_scale))
            var scaleText by remember { mutableStateOf(u.scale.toBigDecimal().stripTrailingZeros().toPlainString()) }
            OutlinedTextField(
                scaleText,
                { text ->
                    scaleText = text
                    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let { vm.setMeasureUnits(u.copy(scale = it)) }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.units_scale_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(16.dp))
        }
    }
}

/** A drawing unit's short name from its size in metres; [inch]: the inch's, in the person's language. */
private fun unitName(meters: Double, inch: String): String = when (meters) {
    0.001 -> "mm"
    0.01 -> "cm"
    0.1 -> "dm"
    1.0 -> "m"
    1000.0 -> "km"
    0.0254 -> inch
    0.3048 -> "ft"
    else -> String.format(Locale.ROOT, "%g m", meters)
}

/** Fills the drawing area under the measuring overlays (keeps the composable tree shape steady). */
@Composable
fun MeasureLayer(vm: CadViewModel, state: CadUiState) {
    Box(Modifier.fillMaxSize()) {
        MeasureOverlay(vm, state)
        Box(Modifier.fillMaxWidth().align(Alignment.TopCenter)) { MeasurePanel(vm, state) }
    }
}
