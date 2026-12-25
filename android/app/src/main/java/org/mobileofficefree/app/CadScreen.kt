package org.mobileofficefree.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce

/** DWG/DXF viewer: pinch to zoom, drag to pan, double tap to fit; layers and background in the top bar. */
@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun CadScreen(vm: CadViewModel, state: CadUiState) {
    var showLayers by remember { mutableStateOf(false) }
    var showMeasureList by remember { mutableStateOf(false) }
    var showSnaps by remember { mutableStateOf(false) }
    var showUnits by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    // Back, and the arrow at the top, first end measuring, then close the drawing.
    val back = { if (vm.measuring) vm.stopMeasuring() else vm.close() }
    BackHandler(onBack = back)
    // A sharp picture once the fingers rest; the last one is moved and scaled meanwhile.
    LaunchedEffect(Unit) {
        snapshotFlow { vm.view }.debounce(150).collect { vm.render() }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopAppBar(
            title = { Text(state.fileName.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = back) {
                    Icon(BadoIcons.Back, contentDescription = stringResource(R.string.back))
                }
            },
        )
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (state.dark) Color(0xFF212830) else Color.White)
                .onSizeChanged { vm.setViewport(it.width, it.height) }
                .pointerInput(state.uri) {
                    detectTransformGestures { centroid, pan, zoom, _ -> vm.transform(centroid.x, centroid.y, pan.x, pan.y, zoom) }
                }
                .pointerInput(state.uri, vm.measuring) {
                    if (vm.measuring) {
                        // A tap places a point (snapped). Dragging a point moves it; holding still
                        // anywhere else opens the magnifier and the lifted finger places the point
                        // it shows. A slide that starts away from a point pans; two fingers zoom.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val handle = vm.handleAt(down.position.x, down.position.y)
                            val slop = viewConfiguration.touchSlop
                            val decided: Int? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                var r = 0
                                while (r == 0) {
                                    val ev = awaitPointerEvent()
                                    val c = ev.changes.firstOrNull { it.id == down.id }
                                    r = if (c == null || ev.changes.size > 1) {
                                        GESTURE_GIVE_UP
                                    } else if (!c.pressed) {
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
                            when (decided) {
                                GESTURE_TAP -> vm.measureTap(down.position.x, down.position.y)
                                GESTURE_GIVE_UP -> Unit
                                else -> {
                                    if (decided == null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (handle != null) vm.beginDrag(handle, down.position.x, down.position.y) else vm.beginAim(down.position.x, down.position.y)
                                    var following = true
                                    while (following) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id }
                                        if (c == null || ev.changes.size > 1) {
                                            vm.cancelAim()
                                            following = false
                                        } else if (!c.pressed) {
                                            vm.aimDone()
                                            following = false
                                        } else {
                                            c.consume()
                                            vm.aimMove(c.position.x, c.position.y)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        detectTapGestures(onDoubleTap = { vm.fit() })
                    }
                },
        ) {
            val frame = vm.frame
            val view = vm.view
            val drawingLabel = stringResource(R.string.a11y_cad_drawing, state.fileName.substringBeforeLast('.'))
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = drawingLabel }) {
                if (frame == null || view == null) return@Canvas
                // Map the drawn frame onto the current view: scale k about the centre, then shift.
                val k = (view.scale / frame.view.scale).toFloat()
                val tx = ((frame.view.centerX - view.centerX) * view.scale).toFloat()
                val ty = (-(frame.view.centerY - view.centerY) * view.scale).toFloat()
                val half = Offset(size.width / 2, size.height / 2)
                withTransform({
                    translate(half.x + tx, half.y + ty)
                    scale(k, k, pivot = Offset.Zero)
                    translate(-half.x, -half.y)
                }) {
                    drawImage(frame.bitmap.asImageBitmap())
                }
            }
            if (vm.measuring) MeasureLayer(vm, state)
        }
        if (state.spaces.size > 1) {
            PrimaryScrollableTabRow(selectedTabIndex = state.space) {
                state.spaces.forEachIndexed { i, name ->
                    Tab(selected = i == state.space, onClick = { vm.selectSpace(i) }, text = { Text(name) })
                }
            }
        }
        val savePdf = rememberLauncherForActivityResult(CreateFile()) { uri -> if (uri != null) vm.exportPdf(uri) }
        var askPdfArea by remember { mutableStateOf(false) }
        if (askPdfArea) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { askPdfArea = false },
                title = { Text(stringResource(R.string.cad_pdf_area)) },
                text = {
                    androidx.compose.foundation.layout.Column {
                        for ((onlyView, label) in listOf(false to R.string.cad_pdf_whole, true to R.string.cad_pdf_view)) {
                            androidx.compose.material3.ListItem(
                                headlineContent = { Text(stringResource(label)) },
                                modifier = Modifier.clickable {
                                    askPdfArea = false
                                    vm.pdfOnlyView = onlyView
                                    savePdf.launch(CreateFile.Request(state.fileName.substringBeforeLast('.') + ".pdf", "application/pdf"))
                                },
                            )
                        }
                    }
                },
                confirmButton = { androidx.compose.material3.TextButton(onClick = { askPdfArea = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        val context = LocalContext.current
        if (vm.measuring) {
            SoftToolbar {
                ToolItem(BadoIcons.List, stringResource(R.string.measure_list), onClick = { showMeasureList = true })
                ToolItem(BadoIcons.Undo, stringResource(R.string.undo), enabled = vm.canUndo, onClick = vm::undoMeasure)
                ToolItem(BadoIcons.Redo, stringResource(R.string.redo), enabled = vm.canRedo, onClick = vm::redoMeasure)
                ToolItem(BadoIcons.Snap, stringResource(R.string.measure_snaps), onClick = { showSnaps = true })
                ToolItem(BadoIcons.Ruler, stringResource(R.string.measure_units), onClick = { showUnits = true })
                ToolItem(BadoIcons.Fit, stringResource(R.string.cad_fit), onClick = vm::fit)
                ToolItem(BadoIcons.Check, stringResource(R.string.cad_measure_stop), onClick = vm::stopMeasuring)
            }
        } else {
            SoftToolbar {
                ToolItem("⤢", stringResource(R.string.cad_fit), onClick = vm::fit)
                ToolItem("📏", stringResource(R.string.cad_measure), onClick = vm::startMeasuring)
                ToolItem("☰", stringResource(R.string.cad_layers), onClick = { showLayers = true })
                ToolItem(if (state.dark) "☀" else "☾", stringResource(if (state.dark) R.string.cad_white_sheet else R.string.cad_dark_sheet), onClick = vm::toggleBackground)
                ToolItem("⇩", stringResource(R.string.cad_save_pdf)) { askPdfArea = true }
                ToolItem("⇪", stringResource(R.string.share)) { Share.file(context, state.uri, state.fileName, "application/octet-stream") }
            }
        }
    }

    SavedFileOffer(vm.savedFile, vm::dismissSaved)
    if (showMeasureList) MeasureListSheet(vm, state) { showMeasureList = false }
    if (showSnaps) SnapSheet(vm, state.dark) { showSnaps = false }
    if (showUnits) UnitsSheet(vm) { showUnits = false }

    if (showLayers) {
        ModalBottomSheet(onDismissRequest = { showLayers = false }) {
            Text(
                stringResource(R.string.cad_layers),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            // A drawing can have hundreds of layers: all but the few of interest are quicker hidden at once.
            Row(Modifier.padding(horizontal = 16.dp)) {
                TextButton(onClick = { vm.setLayersVisible(state.layers.filter { !it.visible }.map { it.name }, true) }, enabled = state.layers.any { !it.visible }) {
                    Text(stringResource(R.string.cad_layers_show_all))
                }
                TextButton(onClick = { vm.setLayersVisible(state.layers.filter { it.visible }.map { it.name }, false) }, enabled = state.layers.any { it.visible }) {
                    Text(stringResource(R.string.cad_layers_hide_all))
                }
            }
            LazyColumn {
                items(state.layers, key = { it.name }) { layer ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = layer.visible, role = Role.Checkbox) { vm.setLayerVisible(layer.name, it) }.padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = layer.visible, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.size(14.dp).background(Color(0xFF000000 or layer.color.toLong()), CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(layer.name)
                    }
                }
            }
            Spacer(Modifier.size(24.dp))
        }
    }
}

private const val GESTURE_TAP = 1
private const val GESTURE_MOVE = 2
private const val GESTURE_GIVE_UP = 3
