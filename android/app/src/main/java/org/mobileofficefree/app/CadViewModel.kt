package org.mobileofficefree.app

import android.app.ActivityManager
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.nio.ByteBuffer
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.CadDocument
import org.mobileofficefree.engine.CadLayer
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.CadShape
import org.mobileofficefree.engine.CadSnapModes
import org.mobileofficefree.engine.cadInsunitsMeters

data class CadUiState(
    val uri: Uri,
    val fileName: String,
    val spaces: List<String>,
    val space: Int,
    val layers: List<CadLayer>,
    val dark: Boolean,
    val notes: List<String>,
    /** The drawing's INSUNITS code (0: it does not say). */
    val insunits: Long = 0,
)

/** Where the drawing is looked at: world centre and pixels per drawing unit. */
data class CadView(val centerX: Double, val centerY: Double, val scale: Double)

/** A drawn view and the view it was drawn for (gestures move it until the next one is ready). */
class CadFrame(val bitmap: Bitmap, val view: CadView)

/** A drawing that probably needs more memory to open ([estimate]) than is free ([available]), in bytes. */
class CadMemoryWarning(val fileName: String, val estimate: Long, val available: Long)

/** DWG/DXF viewing through the CADCraft engine (view only, by design: plan §7.6). */
class CadViewModel(app: Application) : AndroidViewModel(app) {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val engine: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private var doc: CadDocument? = null
    private val recents = RecentFiles(app)

    var state by mutableStateOf<CadUiState?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** The view the person is looking at now; it follows the fingers. */
    var view by mutableStateOf<CadView?>(null)
        private set
    var frame by mutableStateOf<CadFrame?>(null)
        private set

    private var viewport = 0 to 0
    private var renderedFor: Pair<CadView, Pair<Int, Int>>? = null

    /** The render in flight; views asked for meanwhile are drawn once it ends (only the newest). */
    private var renderJob: Job? = null
    private var renderAgain = false

    /** The picture shown before the current one: the next render draws into it instead of a new one. */
    private var spare: Bitmap? = null

    /** Bumped when a document opens or closes: a render of the previous one is then dropped. */
    private var generation = 0

    /** A drawing held back because opening it probably needs more memory than is free; the person decides. */
    var memoryWarning by mutableStateOf<CadMemoryWarning?>(null)
        private set

    /** The file read for [memoryWarning]: opened as it is on "Open anyway", so it is not read twice. */
    private var held: HeldOpen? = null

    private class HeldOpen(val uri: Uri, val info: FileInfo, val bytes: ByteArray, val note: String)

    /** What reading a file before opening it led to. */
    private sealed interface Checked
    private class Opened(val state: CadUiState) : Checked
    private class Held(val file: HeldOpen, val warning: CadMemoryWarning) : Checked

    fun open(uri: Uri) {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        loading = true
        generation++
        held = null
        memoryWarning = null
        val gen = generation
        val started = SystemClock.elapsedRealtime()
        viewModelScope.launch {
            val result: Result<Checked> = withContext(engine) {
                runCatching {
                    doc?.close()
                    doc = null
                    val info = FileInfo.of(resolver, uri)
                    val bytes = readAll(resolver, uri, info.size)
                    // Checked before the engine sees the bytes: its peak while opening is many
                    // times the file, all native memory, and running out ends the whole app.
                    val format = CadMemory.format(bytes)
                    val estimate = CadMemory.estimate(format, bytes.size.toLong())
                    val memory = ActivityManager.MemoryInfo()
                    app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
                    val budget = CadMemory.budget(memory.availMem, memory.threshold)
                    val note = "CAD bellek tahmini: ${format.label} ${sizeLabel(bytes.size.toLong())} → ${CadMemory.label(estimate, Locale.ROOT)}, " +
                        "boş ${CadMemory.label(memory.availMem, Locale.ROOT)} (eşik ${CadMemory.label(memory.threshold, Locale.ROOT)}" +
                        (if (memory.lowMemory) ", bellek az" else "") + ")"
                    // availMem is 0 only when the system could not be asked: then open as before.
                    if (memory.availMem > 0 && CadMemory.tooLarge(estimate, budget)) {
                        Diagnostics.event("$note → soruldu")
                        Held(HeldOpen(uri, info, bytes, note),CadMemoryWarning(info.name, estimate, memory.availMem))
                    } else {
                        Diagnostics.event("$note → açıldı")
                        Opened(openOnEngine(uri, info, bytes, started))
                    }
                }
            }
            if (gen != generation) return@launch
            val checked = result.getOrNull()
            if (checked is Held) {
                // The question is asked over the home screen; nothing has reached the engine yet.
                loading = false
                held = checked.file
                memoryWarning = checked.warning
                return@launch
            }
            shown(result.map { (it as Opened).state })
        }
    }

    /** "Open anyway": other documents' unsaved edits are copied for recovery first, then the held file opens. */
    fun openAnyway() {
        val h = held ?: return
        held = null
        memoryWarning = null
        loading = true
        generation++
        val gen = generation
        viewModelScope.launch {
            // Should Android end the app while the drawing opens, the other documents lose
            // nothing since this copy (a busy engine is waited for a few seconds at most).
            val copied = RecoveryHub.copyAllAndWait(RECOVERY_WAIT_MS)
            Diagnostics.event("${h.note} → yine de açıldı" + if (copied) "" else " (kurtarma kopyası zamanında bitmedi)")
            // Timed from here: the time the question was on screen is not the engine's.
            val started = SystemClock.elapsedRealtime()
            val result = withContext(engine) { runCatching { openOnEngine(h.uri, h.info, h.bytes, started) } }
            if (gen == generation) shown(result)
        }
    }

    /**
     * "Cancel" while the drawing opens (a large DWG takes many seconds): the screen is free at
     * once; the engine, which cannot stop half way, lets the drawing go when it has read it.
     */
    fun cancelLoading() {
        if (!loading) return
        loading = false
        Diagnostics.event("CAD açılırken vazgeçildi")
        close()
    }

    /** "Cancel": the held file is let go and the drawing is not opened. */
    fun cancelOpen() {
        val h = held ?: return
        held = null
        memoryWarning = null
        Diagnostics.event("${h.note} → vazgeçildi")
        close()
    }

    /** Opens [bytes] in the engine; on the engine thread. */
    private fun openOnEngine(uri: Uri, info: FileInfo, bytes: ByteArray, started: Long): CadUiState {
        doc?.close()
        doc = null
        // The file's bytes are not kept: the engine keeps the drawing it reads, not the file
        // (a large DWG is tens of MB on top of the drawing).
        val peakBefore = CadMemory.peakResident()
        val next = CadDocument.open(info.typedName, bytes)
        Diagnostics.record("CAD ${info.typedName.substringAfterLast('.')} açma (${sizeLabel(info.size)})", started)
        // The process's real peak so far, to check the estimate against on this phone.
        val peakAfter = CadMemory.peakResident()
        if (peakBefore > 0 && peakAfter > 0) {
            Diagnostics.event("CAD açıldı: süreç tepe belleği (VmHWM) ${CadMemory.label(peakBefore, Locale.ROOT)} → ${CadMemory.label(peakAfter, Locale.ROOT)}")
        }
        doc = next
        openedInfo = info
        recents.remember(uri, info.name, DocumentKind.CAD, info.size)
        return CadUiState(uri, info.name, next.spaceNames(), 0, next.layers(), dark = true, notes = next.notes(), insunits = next.insunits())
    }

    /** The file the open document was read from (for its kept measurements). */
    @Volatile private var openedInfo: FileInfo? = null

    /** Puts the outcome of an open on screen. */
    private fun shown(result: Result<CadUiState>) {
        loading = false
        frame = null
        spare = null
        view = null
        resetMeasuring()
        result.fold(
            onSuccess = {
                state = it
                openedInfo?.let(::loadMeasurements)
                fit()
            },
            onFailure = { error = openProblem(getApplication(), it) },
        )
    }

    fun close() {
        resetMeasuring()
        savedFile = null
        state = null
        frame = null
        spare = null
        view = null
        generation++
        viewModelScope.launch(engine) {
            doc?.close()
            doc = null
        }
    }

    fun consumeError() {
        error = null
    }

    /** The screen area the drawing fills; the first one fits the whole drawing. */
    fun setViewport(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || viewport == width to height) return
        viewport = width to height
        if (view == null) fit() else render()
    }

    /** Fits the whole of the current space on screen. */
    fun fit() {
        val s = state ?: return
        val (w, h) = viewport
        if (w <= 0) return
        viewModelScope.launch {
            val e = withContext(engine) { runCatching { doc?.extents(s.space.toUInt()) }.getOrNull() } ?: return@launch
            val ew = (e.maxX - e.minX).coerceAtLeast(1e-9)
            val eh = (e.maxY - e.minY).coerceAtLeast(1e-9)
            view = CadView((e.minX + e.maxX) / 2, (e.minY + e.maxY) / 2, minOf(w / ew, h / eh) * 0.95)
            render()
        }
    }

    /** A pinch/pan step: [zoom] about screen point ([cx], [cy]), then move by ([dx], [dy]) pixels. */
    fun transform(cx: Float, cy: Float, dx: Float, dy: Float, zoom: Float) {
        val v = view ?: return
        val (w, h) = viewport
        val s1 = (v.scale * zoom).coerceIn(1e-9, 1e9)
        // The world point under the fingers stays under them while zooming (screen y points down).
        val wx = v.centerX + (cx - w / 2.0) / v.scale
        val wy = v.centerY - (cy - h / 2.0) / v.scale
        val ncx = wx - (cx - w / 2.0) / s1 - dx / s1
        val ncy = wy + (cy - h / 2.0) / s1 + dy / s1
        view = CadView(ncx, ncy, s1)
    }

    /**
     * Draws the current view sharply (called when a gesture settles). One render runs at a time;
     * views asked for while it runs are not queued one by one: once it ends, only the newest is
     * drawn. The picture before the current one is reused as the canvas of the next.
     */
    fun render() {
        val s = state ?: return
        val v = view ?: return
        val (w, h) = viewport
        if (w <= 0 || renderedFor == (v to viewport)) return
        if (renderJob?.isActive == true) {
            renderAgain = true
            return
        }
        renderedFor = v to viewport
        val gen = generation
        val reuse = spare?.takeIf { !it.isRecycled && it.width == w && it.height == h }
        spare = null
        renderJob = viewModelScope.launch {
            try {
                val bmp = withContext(engine) {
                    runCatching {
                        val r = Measurements.time("CAD: görünüm çizimi") { doc?.render(s.space.toUInt(), v.centerX, v.centerY, v.scale, w.toUInt(), h.toUInt(), s.dark) }
                            ?: return@runCatching null
                        // tiny-skia's premultiplied RGBA is exactly ARGB_8888's memory layout.
                        val target = reuse?.takeIf { it.width == r.width.toInt() && it.height == r.height.toInt() }
                            ?: createBitmap(r.width.toInt(), r.height.toInt())
                        target.apply { copyPixelsFromBuffer(ByteBuffer.wrap(r.pixels)) }
                    }.getOrNull()
                }
                if (bmp != null && gen == generation) {
                    val shown = frame?.bitmap
                    frame = CadFrame(bmp, v)
                    if (shown !== bmp) spare = shown
                }
            } finally {
                renderJob = null
                if (renderAgain) {
                    renderAgain = false
                    render()
                }
            }
        }
    }

    fun selectSpace(index: Int) {
        val s = state ?: return
        finishActive()
        cancelAim()
        state = s.copy(space = index)
        renderedFor = null
        fit()
        if (measuring) startMeasuring()
    }

    /** The world point under screen point ([x], [y]) of the current view. */
    fun worldAt(x: Float, y: Float): Pair<Double, Double>? {
        val v = view ?: return null
        val (w, h) = viewport
        return (v.centerX + (x - w / 2.0) / v.scale) to (v.centerY - (y - h / 2.0) / v.scale)
    }

    /** Screen point of world point [p] in the current view. */
    fun screenOf(p: Pair<Double, Double>): Pair<Float, Float>? {
        val v = view ?: return null
        val (w, h) = viewport
        return ((p.first - v.centerX) * v.scale + w / 2.0).toFloat() to (-(p.second - v.centerY) * v.scale + h / 2.0).toFloat()
    }

    // ---- Measuring (docs/CAD-OLCUM.md) ----
    // Snaps and object picks run on the engine thread; the results' geometry (Measurement.measured)
    // is the bridge's plain arithmetic without a document, cheap enough for every frame of a drag.

    var measuring by mutableStateOf(false)
        private set

    /** The measuring tool new points start: Mesafe, Zincir, Alan… */
    var measureKind by mutableStateOf(CadMeasureKind.DISTANCE)
        private set

    /** Every measurement of this drawing (all tabs), oldest first. */
    var measurements by mutableStateOf<List<Measurement>>(emptyList())
        private set

    /** The measurement taking points now, if any. */
    var activeId by mutableStateOf<Long?>(null)
        private set

    /** The measurement the result card shows: the last one placed, moved, tapped or shown. */
    var focusId by mutableStateOf<Long?>(null)
        private set

    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    var units by mutableStateOf(MeasureUnits())
        private set
    var snaps by mutableStateOf(AllSnaps)
        private set

    /**
     * A finger placing a new point ([target] null) or moving point [target] (measurement id,
     * point index): the point it would set, snapped, and where the finger is (screen pixels).
     */
    data class Aim(val point: MeasurePoint, val fingerX: Float, val fingerY: Float, val target: Pair<Long, Int>?)

    var aim by mutableStateOf<Aim?>(null)
        private set

    private var history = MeasureHistory()
    private var measureKey: String? = null
    private var nextId = 1L
    /** The list as it was when a point started moving (restored if the move is cancelled). */
    private var dragBefore: List<Measurement>? = null
    /** The finger's offset from the point it moves, so the point does not jump under it. */
    private var grab = 0f to 0f

    /** Metres per drawing unit the file states (INSUNITS), null when it does not say. */
    val fileMeters: Double? get() = state?.insunits?.let { code -> measuringMath(null) { cadInsunitsMeters(code) } }

    fun measureFormat(locale: Locale) = MeasureFormat(units, fileMeters, locale)

    fun activeMeasurement(): Measurement? = measurements.firstOrNull { it.id == activeId && !it.complete }

    fun startMeasuring() {
        measuring = true
        val s = state ?: return
        // The spatial index is built once per drawing: here, rather than on the first touch.
        viewModelScope.launch(engine) {
            val started = SystemClock.elapsedRealtime()
            val n = runCatching { doc?.prepareSnaps(s.space.toUInt()) }.getOrNull() ?: return@launch
            Diagnostics.record("CAD: yakalama dizini ($n nesne)", started)
        }
    }

    fun stopMeasuring() {
        finishActive()
        measuring = false
        cancelAim()
    }

    fun selectMeasureKind(kind: CadMeasureKind) {
        finishActive()
        measureKind = kind
    }

    fun setMeasureUnits(u: MeasureUnits) {
        units = u
        save()
    }

    fun setSnapModes(m: CadSnapModes) {
        snaps = m
        save()
    }

    fun undoMeasure() {
        cancelAim()
        if (history.undo()) synced()
    }

    fun redoMeasure() {
        cancelAim()
        if (history.redo()) synced()
    }

    /** Ends the measurement taking points: kept when it has enough of them, dropped otherwise. */
    fun finishActive() {
        val a = activeMeasurement() ?: run { activeId = null; return }
        activeId = null
        val items = history.items
        if (a.points.size >= minPoints(a.kind)) change(items.map { if (it.id == a.id) it.copy(done = true) else it })
        else change(items.filter { it.id != a.id })
    }

    fun renameMeasurement(id: Long, name: String) {
        val n = name.trim().take(MEASURE_NAME_LENGTH).ifEmpty { return }
        change(history.items.map { if (it.id == id) it.copy(name = n) else it })
    }

    fun deleteMeasurement(id: Long) {
        if (activeId == id) activeId = null
        change(history.items.filter { it.id != id })
    }

    fun toggleMeasurementHidden(id: Long) {
        change(history.items.map { if (it.id == id) it.copy(hidden = !it.hidden) else it })
    }

    /** Shows measurement [id] filling most of the screen (on its own tab). */
    fun zoomToMeasurement(id: Long) {
        val m = history.items.firstOrNull { it.id == id } ?: return
        val b = measureBounds(m.points) ?: return
        val s = state ?: return
        val (w, h) = viewport
        if (w <= 0) return
        if (m.space != s.space && m.space in s.spaces.indices) {
            state = s.copy(space = m.space)
            renderedFor = null
        }
        focusId = id
        if (m.hidden) toggleMeasurementHidden(id)
        val bw = (b[2] - b[0]).coerceAtLeast(1e-9)
        val bh = (b[3] - b[1]).coerceAtLeast(1e-9)
        // A single point (a coordinate) is shown at the current zoom.
        val scale = if (b[2] - b[0] < 1e-9 && b[3] - b[1] < 1e-9) view?.scale ?: 1.0 else minOf(w / bw, h / bh) * 0.6
        view = CadView((b[0] + b[2]) / 2, (b[1] + b[3]) / 2, scale.coerceIn(1e-9, 1e9))
        render()
    }

    /** The movable point of a measurement on this tab within a fingertip of screen point ([x], [y]), the nearest. */
    fun handleAt(x: Float, y: Float): Pair<Long, Int>? {
        val s = state ?: return null
        val reach = 28f * density()
        var best: Triple<Long, Int, Float>? = null
        for (m in measurements) {
            if (m.space != s.space || m.hidden || !m.editable) continue
            m.points.forEachIndexed { i, p ->
                val (sx, sy) = screenOf(p.x to p.y) ?: return@forEachIndexed
                // The measurement taking points wins a tie with one beneath it.
                val d = kotlin.math.hypot(sx - x, sy - y) - if (m.id == activeId) 4f * density() else 0f
                if (d <= reach && d < (best?.third ?: Float.POSITIVE_INFINITY)) best = Triple(m.id, i, d)
            }
        }
        return best?.let { it.first to it.second }
    }

    /**
     * A tap while measuring: on a point of an unfinished measurement, that one takes the next
     * points; elsewhere the next point (snapped). With Alan or Yarıçap and nothing started, a tap
     * on a closed outline, a hatch, a circle or an arc measures that object whole (a tap that
     * snaps to a corner starts a polygon instead).
     */
    fun measureTap(x: Float, y: Float) {
        handleAt(x, y)?.let { (id, index) ->
            focusId = id
            val m = history.items.firstOrNull { it.id == id }
            // Tapping the first corner again closes a polygon (or ends a chain), as in CAD.
            if (m != null && m.id == activeId && index == 0 && !m.complete && m.points.size >= minPoints(m.kind)) {
                finishActive()
                return
            }
            if (m?.complete == false) {
                activeId = id
                return
            }
        }
        val raw = worldAt(x, y) ?: return
        viewModelScope.launch {
            val p = snapAt(x, y) ?: return@launch
            val kind = measureKind
            if (activeMeasurement() == null && (kind == CadMeasureKind.AREA || kind == CadMeasureKind.RADIUS)) {
                val specific = p.snap.isNotEmpty() && p.snap != "Nearest"
                if (!(kind == CadMeasureKind.AREA && specific) && !(kind == CadMeasureKind.RADIUS && p.snap == "Center")) {
                    val whole = pickShapeAt(x, y)?.let { shapeMeasurement(kind, it, raw) }
                    if (whole != null) {
                        focusId = whole.id
                        change(history.items + whole)
                        return@launch
                    }
                }
            }
            addPoint(p)
        }
    }

    /** A long press away from any point: aiming a new point, shown in the loupe until the finger lifts. */
    fun beginAim(x: Float, y: Float) {
        val raw = worldAt(x, y) ?: return
        grab = 0f to 0f
        aim = Aim(MeasurePoint(raw.first, raw.second), x, y, null)
        requestAim(x, y)
    }

    /** A point of a measurement starts moving under the finger at ([x], [y]). */
    fun beginDrag(target: Pair<Long, Int>, x: Float, y: Float) {
        val m = history.items.firstOrNull { it.id == target.first } ?: return
        val p = m.points.getOrNull(target.second) ?: return
        val (sx, sy) = screenOf(p.x to p.y) ?: return
        grab = (sx - x) to (sy - y)
        focusId = target.first
        dragBefore = history.items
        history.checkpoint()
        aim = Aim(p, x, y, target)
    }

    /** The finger moved to ([x], [y]): the point follows at once, then settles on the snap there. */
    fun aimMove(x: Float, y: Float) {
        val a = aim ?: return
        val raw = worldAt(x + grab.first, y + grab.second) ?: return
        val free = MeasurePoint(raw.first, raw.second)
        aim = a.copy(point = free, fingerX = x, fingerY = y)
        a.target?.let { movePoint(it, free, quiet = true) }
        requestAim(x, y)
    }

    /** The finger lifted: the aimed point is added, or the moved point stays where it snapped. */
    fun aimDone() {
        val a = aim ?: return
        aim = null
        aimSeq++
        val (gx, gy) = grab
        viewModelScope.launch {
            // The snap where the finger lifted (the live one may still be on its way).
            val p = snapAt(a.fingerX + gx, a.fingerY + gy) ?: a.point
            val target = a.target
            if (target == null) {
                addPoint(p)
                return@launch
            }
            movePoint(target, p, quiet = true)
            if (history.items == dragBefore) history.dropCheckpoint()
            dragBefore = null
            synced()
        }
    }

    /** A second finger or a cancelled gesture: nothing is added, a moved point goes back. */
    fun cancelAim() {
        val a = aim
        aim = null
        aimSeq++
        if (a?.target != null) {
            dragBefore?.let { history.replaceQuietly(it) }
            history.dropCheckpoint()
            dragBefore = null
            synced()
        }
    }

    private var aimSeq = 0
    private var aimJob: Job? = null
    private var aimPending: Pair<Float, Float>? = null

    /** Looks up the snap under the aim; one lookup at a time, then only the newest finger position. */
    private fun requestAim(x: Float, y: Float) {
        aimPending = x to y
        if (aimJob?.isActive == true) return
        aimJob = viewModelScope.launch {
            while (true) {
                val (px, py) = aimPending ?: break
                aimPending = null
                val seq = aimSeq
                val p = snapAt(px + grab.first, py + grab.second) ?: break
                val a = aim
                if (seq != aimSeq || a == null) break
                aim = a.copy(point = p)
                a.target?.let { movePoint(it, p, quiet = true) }
            }
        }
    }

    private fun movePoint(target: Pair<Long, Int>, p: MeasurePoint, quiet: Boolean) {
        val next = history.items.map { m ->
            if (m.id != target.first || target.second !in m.points.indices) m
            else m.copy(points = m.points.toMutableList().also { it[target.second] = p }, fixedArea = null, fixedPerimeter = null)
        }
        if (quiet) history.replaceQuietly(next) else history.change(next)
        measurements = history.items
    }

    private fun addPoint(p: MeasurePoint) {
        val s = state ?: return
        val items = history.items
        val active = activeMeasurement()
        if (active != null && active.space == s.space) {
            val updated = active.copy(points = active.points + p)
            focusId = active.id
            if (updated.complete) activeId = null
            change(items.map { if (it.id == active.id) updated else it })
            return
        }
        val kind = measureKind
        val n = items.count { it.kind == kind } + 1
        val m = Measurement(nextId++, kind, listOf(p), defaultMeasureName(kindLabel(kind), n), space = s.space)
        activeId = if (m.complete) null else m.id
        focusId = m.id
        change(items + m)
    }

    /** The whole-object measurement a tap on [shape] gives, or null when [kind] cannot use it. */
    private fun shapeMeasurement(kind: CadMeasureKind, shape: CadShape, tap: Pair<Double, Double>): Measurement? {
        val s = state ?: return null
        val n = history.items.count { it.kind == kind } + 1
        val name = defaultMeasureName(kindLabel(kind), n)
        return when {
            kind == CadMeasureKind.RADIUS && (shape.kind == "Circle" || shape.kind == "Arc") -> {
                val dx = tap.first - shape.centerX
                val dy = tap.second - shape.centerY
                val len = kotlin.math.hypot(dx, dy).takeIf { it > 0 } ?: return null
                val rim = MeasurePoint(shape.centerX + dx / len * shape.radius, shape.centerY + dy / len * shape.radius, snap = "Nearest")
                Measurement(nextId++, kind, listOf(MeasurePoint(shape.centerX, shape.centerY, snap = "Center"), rim), name, s.space, done = true)
            }
            kind == CadMeasureKind.AREA && shape.closed -> {
                if (shape.editable && shape.points.size >= 3) {
                    Measurement(nextId++, kind, shape.points.map { MeasurePoint(it.x, it.y, it.z, "Vertex") }, name, s.space, done = true)
                } else {
                    val outline = if (shape.kind == "Circle") {
                        (0 until 96).map { i ->
                            val t = i * 2 * Math.PI / 96
                            MeasurePoint(shape.centerX + shape.radius * kotlin.math.cos(t), shape.centerY + shape.radius * kotlin.math.sin(t))
                        }
                    } else {
                        shape.points.map { MeasurePoint(it.x, it.y, it.z) }
                    }
                    Measurement(
                        nextId++, kind, outline, name, s.space,
                        fixedArea = shape.area, fixedPerimeter = shape.perimeter, outlineOnly = true, done = true,
                    )
                }
            }
            else -> null
        }
    }

    /** The point under screen point ([x], [y]), snapped as the person chose; null without a view. */
    private suspend fun snapAt(x: Float, y: Float): MeasurePoint? {
        val raw = worldAt(x, y) ?: return null
        val s = state ?: return null
        val v = view ?: return null
        val modes = snaps
        val free = MeasurePoint(raw.first, raw.second)
        if (!(modes.endpoint || modes.midpoint || modes.center || modes.intersection || modes.nearest || modes.vertex)) return free
        val aperture = 24.0 * density() / v.scale
        val hit = withContext(engine) {
            runCatching {
                Measurements.time("CAD: yakalama sorgusu") { doc?.measureSnap(s.space.toUInt(), raw.first, raw.second, aperture, modes) }
            }.getOrNull()
        }
        return hit?.let { MeasurePoint(it.x, it.y, it.z, it.kind) } ?: free
    }

    private suspend fun pickShapeAt(x: Float, y: Float): CadShape? {
        val raw = worldAt(x, y) ?: return null
        val s = state ?: return null
        val v = view ?: return null
        val aperture = 16.0 * density() / v.scale
        return withContext(engine) {
            runCatching { Measurements.time("CAD: nesne seçme") { doc?.pickShape(s.space.toUInt(), raw.first, raw.second, aperture) } }.getOrNull()
        }
    }

    private fun density() = getApplication<Application>().resources.displayMetrics.density

    private fun kindLabel(kind: CadMeasureKind) = getApplication<Application>().getString(measureKindLabel(kind))

    /** A change the person can undo. */
    private fun change(next: List<Measurement>) {
        history.change(next)
        synced()
    }

    /** Puts [history] on screen and keeps it. */
    private fun synced() {
        measurements = history.items
        canUndo = history.canUndo
        canRedo = history.canRedo
        if (activeId != null && history.items.none { it.id == activeId && !it.complete }) activeId = null
        save()
    }

    /** Clears measuring for another drawing (or none). */
    private fun resetMeasuring() {
        measuring = false
        aim = null
        aimSeq++
        activeId = null
        focusId = null
        history = MeasureHistory()
        measurements = emptyList()
        canUndo = false
        canRedo = false
        units = MeasureUnits()
        snaps = AllSnaps
        measureKey = null
        nextId = 1L
    }

    /** Reads the drawing's kept measurements (by file name and size) from the app's storage. */
    private fun loadMeasurements(info: FileInfo) {
        val key = measureKeyOf(info.name, info.size)
        measureKey = key
        val file = measureFileOf(key)
        val gen = generation
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { if (file.exists()) MeasureFile.read(file.readText()) else null }.getOrNull() }
            if (saved == null || gen != generation || measureKey != key) return@launch
            history = MeasureHistory(saved.items)
            units = saved.units
            snaps = saved.snaps
            nextId = (saved.items.maxOfOrNull { it.id } ?: 0L) + 1
            measurements = history.items
            canUndo = false
            canRedo = false
        }
    }

    private val saveLock = Any()
    private var pendingSave: Pair<java.io.File, String>? = null
    private var saving = false

    /**
     * Keeps the measurements, units and snaps in the app's storage (never in the drawing): one
     * writer at a time, only the newest text, written to a side file and renamed over the old one.
     * The writer is not tied to this screen, so closing the drawing does not lose the last change.
     */
    private fun save() {
        val key = measureKey ?: return
        val text = MeasureFile.write(MeasureFile.Saved(history.items, units, snaps))
        synchronized(saveLock) {
            pendingSave = measureFileOf(key) to text
            if (saving) return
            saving = true
        }
        CoroutineScope(Dispatchers.IO).launch {
            while (true) {
                val (file, t) = synchronized(saveLock) {
                    pendingSave.also { pendingSave = null } ?: run { saving = false; null }
                } ?: break
                runCatching {
                    file.parentFile?.mkdirs()
                    val side = java.io.File(file.parentFile, file.name + ".yeni")
                    side.writeText(t, Charsets.UTF_8)
                    if (!side.renameTo(file)) {
                        file.writeText(t, Charsets.UTF_8)
                        side.delete()
                    }
                }.onFailure { Diagnostics.event("CAD ölçümleri kaydedilemedi: ${it.message}") }
            }
        }
    }

    private fun measureFileOf(key: String) = java.io.File(getApplication<Application>().filesDir, "cad-olcum/$key.txt")

    private fun measureKeyOf(name: String, size: Long): String {
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest("$name|$size".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    /**
     * Writes the current space, whole, as a one-page PDF into [dest]: landscape A4 or portrait,
     * whichever the drawing fits better, drawn at 200 dpi on white.
     */
    /** Whether the next PDF holds only the area on screen (true) or the whole drawing. */
    var pdfOnlyView = false

    fun exportPdf(dest: Uri) {
        val s = state ?: return
        val app = getApplication<Application>()
        // The area on screen, in drawing units, when only it goes in the PDF.
        val shown = view?.takeIf { pdfOnlyView }?.let { v ->
            val (vw, vh) = viewport
            doubleArrayOf(v.centerX, v.centerY, vw / v.scale, vh / v.scale)
        }
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val d = doc ?: error("no document")
                    val e = d.extents(s.space.toUInt())
                    val cx = shown?.get(0) ?: ((e.minX + e.maxX) / 2)
                    val cy = shown?.get(1) ?: ((e.minY + e.maxY) / 2)
                    val ew = (shown?.get(2) ?: (e.maxX - e.minX)).coerceAtLeast(1e-9)
                    val eh = (shown?.get(3) ?: (e.maxY - e.minY)).coerceAtLeast(1e-9)
                    val (pw, ph) = if (ew >= eh) 842 to 595 else 595 to 842
                    val margin = 24
                    val dpi = 200.0 / 72.0
                    val w = ((pw - 2 * margin) * dpi).toInt()
                    val h = ((ph - 2 * margin) * dpi).toInt()
                    val scale = minOf(w / ew, h / eh)
                    val r = d.render(s.space.toUInt(), cx, cy, scale, w.toUInt(), h.toUInt(), false)
                    val bmp = createBitmap(r.width.toInt(), r.height.toInt()).apply { copyPixelsFromBuffer(ByteBuffer.wrap(r.pixels)) }
                    val pdf = android.graphics.pdf.PdfDocument()
                    try {
                        val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(pw, ph, 1).create())
                        page.canvas.drawColor(android.graphics.Color.WHITE)
                        page.canvas.drawBitmap(
                            bmp,
                            null,
                            android.graphics.RectF(margin.toFloat(), margin.toFloat(), (pw - margin).toFloat(), (ph - margin).toFloat()),
                            android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG),
                        )
                        pdf.finishPage(page)
                        app.contentResolver.openOutputStream(dest, "wt")?.use { pdf.writeTo(it) } ?: error("cannot write")
                    } finally {
                        pdf.close()
                        bmp.recycle()
                    }
                }
            }
            result.fold(
                onSuccess = { savedFile = SavedFile.at(app, dest, convertedName(s.fileName, "pdf"), "application/pdf") },
                onFailure = {
                    // Not [error]: that is shown as "the file could not be opened".
                    val why = app.getString(R.string.save_failed, it.message ?: it.javaClass.simpleName)
                    android.widget.Toast.makeText(app, why, android.widget.Toast.LENGTH_LONG).show()
                },
            )
        }
    }

    /** The PDF just written, offered to be opened or shared ([SavedFileOffer]). */
    var savedFile by mutableStateOf<SavedFile?>(null)
        private set

    fun dismissSaved() {
        savedFile = null
    }

    fun toggleBackground() {
        val s = state ?: return
        state = s.copy(dark = !s.dark)
        renderedFor = null
        render()
    }

    fun setLayerVisible(name: String, visible: Boolean) = setLayersVisible(listOf(name), visible)

    /** Shows or hides [names] at once: the drawing is drawn again only when all of them are set. */
    fun setLayersVisible(names: List<String>, visible: Boolean) {
        viewModelScope.launch {
            val layers = withContext(engine) {
                runCatching {
                    for (name in names) doc?.setLayerVisible(name, visible)
                    doc?.layers()
                }.getOrNull()
            } ?: return@launch
            state = state?.copy(layers = layers)
            renderedFor = null
            render()
        }
    }

    /** All of a document's bytes, read into one array of the file's size when the provider tells it. */
    private fun readAll(resolver: android.content.ContentResolver, uri: Uri, size: Long): ByteArray {
        val input = resolver.openInputStream(uri) ?: error("no data")
        return input.use { stream ->
            if (size <= 0 || size > Int.MAX_VALUE - 8) return@use stream.readBytes()
            val bytes = ByteArray(size.toInt())
            var read = 0
            while (read < bytes.size) {
                val n = stream.read(bytes, read, bytes.size - read)
                if (n < 0) break
                read += n
            }
            if (read < bytes.size) return@use bytes.copyOf(read)
            // A provider whose size was too small: the rest is read on.
            val next = stream.read()
            if (next < 0) return@use bytes
            val all = java.io.ByteArrayOutputStream(bytes.size * 2)
            all.write(bytes)
            all.write(next)
            stream.copyTo(all)
            all.toByteArray()
        }
    }

    private companion object {
        /** How long "Open anyway" waits for the other documents' recovery copies. */
        const val RECOVERY_WAIT_MS = 5_000L
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here; close on the engine thread after any render in flight.
        CoroutineScope(engine).launch { doc?.close() }
    }
}
