package org.mobileofficefree.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.CadLengthUnit
import org.mobileofficefree.engine.CadMeasureKind
import org.mobileofficefree.engine.pdfPointMeters
import org.mobileofficefree.engine.pdfScaleFromRatio
import org.mobileofficefree.engine.pdfScaleFromReference
import org.mobileofficefree.engine.pdfScaleRatio

/**
 * Measuring on the pages of the open PDF (docs/PDF-OLCUM.md): the measurements with undo and
 * redo, the page scales, calibrating a scale from two points, and the finger that places or
 * moves a point. Owned by [PdfViewModel]; state is read by the screen on the main thread.
 *
 * Points are page points (1/72 inch, from the page's top left), so measurements stay put when the
 * page is zoomed or scrolled. Nothing here opens the document: the results come from the bridge's
 * measuring geometry (no document, as in the drawing viewer), and the list is kept in the app's
 * own folder (`files/pdf-olcum/<sha1(name|size)>.txt`), never in the PDF.
 */
class PdfMeasureModel(
    private val scope: CoroutineScope,
    private val filesDir: File,
    private val kindLabel: (CadMeasureKind) -> String,
) {
    var measuring by mutableStateOf(false)
        private set

    /** The tool new points start: Mesafe, Zincir, Alan, Açı. */
    var kind by mutableStateOf(CadMeasureKind.DISTANCE)
        private set

    /** Every measurement of this document (all pages), oldest first. */
    var measurements by mutableStateOf<List<Measurement>>(emptyList())
        private set

    /** The measurement taking points now, if any. */
    var activeId by mutableStateOf<Long?>(null)
        private set

    /** The measurement the result card shows: the last one placed, moved or tapped. */
    var focusId by mutableStateOf<Long?>(null)
        private set

    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    /** Length unit and decimals (areas are shown in m², dönüm and hectare at once). */
    var units by mutableStateOf(MeasureUnits())
        private set

    var scales by mutableStateOf(PdfScales())
        private set

    /** Setting a scale from two points: the line drawn so far (id [CALIBRATION_ID], on its page). */
    var calibration by mutableStateOf<Measurement?>(null)
        private set

    /**
     * A finger placing a new point ([target] null) or moving point [target] (measurement id,
     * point index) on [page]: the point it sets (page points) and the finger (pixels in the page).
     */
    data class Aim(val page: Int, val point: MeasurePoint, val fingerX: Float, val fingerY: Float, val target: Pair<Long, Int>?)

    var aim by mutableStateOf<Aim?>(null)
        private set

    /** Which measuring sheet is open (the list, or scale and units). */
    enum class Sheet { NONE, LIST, SCALE }

    var sheet by mutableStateOf(Sheet.NONE)

    private var history = MeasureHistory()
    private var nextId = 1L
    private var key: String? = null
    private var generation = 0
    private var dragBefore: List<Measurement>? = null
    private var calibrationBefore: Measurement? = null
    /** The point's offset from the finger (page points), so a moved point does not jump under it. */
    private var grab = 0.0 to 0.0

    /** One PDF point on paper, in metres (the bridge's constant; 1/72 inch if the call fails). */
    val paperMeters: Double by lazy { measuringMath(0.0254 / 72) { pdfPointMeters() } }

    fun formatOf(page: Int, locale: Locale): MeasureFormat = pdfMeasureFormat(scales.of(page), units, paperMeters, locale)

    fun scaleLabel(s: PdfScale, locale: Locale): String = pdfScaleLabel(s, locale) { m -> measuringMath(Double.NaN) { pdfScaleRatio(m) } }

    fun activeMeasurement(): Measurement? = measurements.firstOrNull { it.id == activeId && !it.complete }

    fun start() {
        measuring = true
    }

    fun stop() {
        finishActive()
        cancelAim()
        calibration = null
        sheet = Sheet.NONE
        measuring = false
    }

    fun selectKind(k: CadMeasureKind) {
        finishActive()
        kind = k
    }

    fun changeUnits(u: MeasureUnits) {
        units = u
        save()
    }

    /** Sets [scale] for [page] alone, or (page null) for every page; null removes it. */
    fun setScale(page: Int?, scale: PdfScale?) {
        scales = scales.with(page, scale)
        save()
    }

    /** Sets the scale of [page] (or every page) to 1:[ratio]; false for a ratio that is not a positive number. */
    fun setRatio(page: Int?, ratio: Double): Boolean {
        val meters = measuringMath(null) { pdfScaleFromRatio(ratio) } ?: return false
        setScale(page, PdfScale(meters, ratio = ratio))
        return true
    }

    // ---- Calibrating from a known length ----

    /** Starts setting [page]'s scale from two points on a length the person knows. */
    fun startCalibration(page: Int) {
        finishActive()
        cancelAim()
        calibration = Measurement(CALIBRATION_ID, CadMeasureKind.DISTANCE, emptyList(), "", space = page)
    }

    fun cancelCalibration() {
        cancelAim()
        calibration = null
    }

    /** Whether both ends of the known length are placed (the length can be asked). */
    val calibrationReady: Boolean get() = (calibration?.points?.size ?: 0) >= 2

    /**
     * The two points are [length] [unit]s apart on the ground: that becomes the scale of their
     * page, or of every page with [allPages]. False when the points coincide or the length is not
     * a positive number (nothing changes).
     */
    fun applyCalibration(length: Double, unit: CadLengthUnit, allPages: Boolean): Boolean {
        val c = calibration ?: return false
        val (a, b) = c.points.takeIf { it.size >= 2 } ?: return false
        val meters = measuringMath(null) { pdfScaleFromReference(a.x, a.y, b.x, b.y, length, unit) } ?: return false
        setScale(if (allPages) null else c.space, PdfScale(meters, refLength = length, refUnit = unit))
        calibration = null
        return true
    }

    // ---- Placing and moving points ----

    /** The movable point on [page] within [reach] page points of ([x], [y]), the nearest; the calibration line first. */
    fun handleAt(page: Int, x: Double, y: Double, reach: Double): Pair<Long, Int>? {
        var best: Triple<Long, Int, Double>? = null
        val candidates = listOfNotNull(calibration) + if (calibration == null) measurements else emptyList()
        for (m in candidates) {
            if (m.space != page || m.hidden || !m.editable) continue
            m.points.forEachIndexed { i, p ->
                // The measurement taking points wins a tie with one beneath it.
                val d = kotlin.math.hypot(p.x - x, p.y - y) - if (m.id == activeId) reach / 7 else 0.0
                if (d <= reach && d < (best?.third ?: Double.POSITIVE_INFINITY)) best = Triple(m.id, i, d)
            }
        }
        return best?.let { it.first to it.second }
    }

    /**
     * A tap at ([x], [y]) on [page]: while calibrating, the next end of the known length;
     * on a point of an unfinished measurement, that one takes the next points (its first corner
     * again closes it); elsewhere the next point.
     */
    fun tap(page: Int, x: Double, y: Double, reach: Double) {
        val p = MeasurePoint(x, y)
        calibration?.let { c ->
            if (c.space == page && c.points.size < 2) calibration = c.copy(points = c.points + p)
            return
        }
        handleAt(page, x, y, reach)?.let { (id, index) ->
            focusId = id
            val m = history.items.firstOrNull { it.id == id }
            if (m != null && m.id == activeId && index == 0 && !m.complete && m.points.size >= minPoints(m.kind)) {
                finishActive()
                return
            }
            if (m?.complete == false) {
                activeId = id
                return
            }
        }
        addPoint(page, p)
    }

    /** A long press away from any point: aiming a new point, shown in the magnifier until the finger lifts. */
    fun beginAim(page: Int, x: Double, y: Double, fingerX: Float, fingerY: Float) {
        if (calibration?.let { it.space != page || it.points.size >= 2 } == true) return
        grab = 0.0 to 0.0
        aim = Aim(page, MeasurePoint(x, y), fingerX, fingerY, null)
    }

    /** Point [target] starts moving under the finger at ([x], [y]) (page points). */
    fun beginDrag(page: Int, target: Pair<Long, Int>, x: Double, y: Double, fingerX: Float, fingerY: Float) {
        val m = (if (target.first == CALIBRATION_ID) calibration else history.items.firstOrNull { it.id == target.first }) ?: return
        val p = m.points.getOrNull(target.second) ?: return
        grab = (p.x - x) to (p.y - y)
        if (target.first == CALIBRATION_ID) {
            calibrationBefore = calibration
        } else {
            focusId = target.first
            dragBefore = history.items
            history.checkpoint()
        }
        aim = Aim(page, p, fingerX, fingerY, target)
    }

    /** The finger moved to ([x], [y]) (page points, clamped to the page by the caller): the point follows. */
    fun aimMove(x: Double, y: Double, fingerX: Float, fingerY: Float) {
        val a = aim ?: return
        val p = MeasurePoint(x + grab.first, y + grab.second)
        aim = a.copy(point = p, fingerX = fingerX, fingerY = fingerY)
        a.target?.let { movePoint(it, p) }
    }

    /** The finger lifted: the aimed point is added, or the moved point stays where it is. */
    fun aimDone() {
        val a = aim ?: return
        aim = null
        val target = a.target
        when {
            target == null && calibration != null -> calibration = calibration?.let { it.copy(points = it.points + a.point) }
            target == null -> addPoint(a.page, a.point)
            target.first == CALIBRATION_ID -> calibrationBefore = null
            else -> {
                if (history.items == dragBefore) history.dropCheckpoint()
                dragBefore = null
                synced()
            }
        }
    }

    /** A second finger, a scroll or a cancelled gesture: nothing is added, a moved point goes back. */
    fun cancelAim() {
        val a = aim ?: return
        aim = null
        val target = a.target ?: return
        if (target.first == CALIBRATION_ID) {
            calibrationBefore?.let { calibration = it }
            calibrationBefore = null
            return
        }
        dragBefore?.let { history.replaceQuietly(it) }
        history.dropCheckpoint()
        dragBefore = null
        synced()
    }

    private fun movePoint(target: Pair<Long, Int>, p: MeasurePoint) {
        if (target.first == CALIBRATION_ID) {
            calibration = calibration?.let { c ->
                if (target.second !in c.points.indices) c else c.copy(points = c.points.toMutableList().also { it[target.second] = p })
            }
            return
        }
        history.replaceQuietly(
            history.items.map { m ->
                if (m.id != target.first || target.second !in m.points.indices) m
                else m.copy(points = m.points.toMutableList().also { it[target.second] = p })
            },
        )
        measurements = history.items
    }

    private fun addPoint(page: Int, p: MeasurePoint) {
        val items = history.items
        val active = activeMeasurement()
        if (active != null && active.space == page) {
            val updated = active.copy(points = active.points + p)
            focusId = active.id
            if (updated.complete) activeId = null
            change(items.map { if (it.id == active.id) updated else it })
            return
        }
        if (active != null) finishActive()
        val k = kind
        val n = history.items.count { it.kind == k } + 1
        val m = Measurement(nextId++, k, listOf(p), defaultMeasureName(kindLabel(k), n), space = page)
        activeId = if (m.complete) null else m.id
        focusId = m.id
        change(history.items + m)
    }

    // ---- The list ----

    /** Ends the measurement taking points: kept when it has enough of them, dropped otherwise. */
    fun finishActive() {
        val a = activeMeasurement() ?: run { activeId = null; return }
        activeId = null
        val items = history.items
        if (a.points.size >= minPoints(a.kind)) change(items.map { if (it.id == a.id) it.copy(done = true) else it })
        else change(items.filter { it.id != a.id })
    }

    fun rename(id: Long, name: String) {
        val n = name.trim().take(MEASURE_NAME_LENGTH).ifEmpty { return }
        change(history.items.map { if (it.id == id) it.copy(name = n) else it })
    }

    fun delete(id: Long) {
        if (activeId == id) activeId = null
        if (focusId == id) focusId = null
        change(history.items.filter { it.id != id })
    }

    fun toggleHidden(id: Long) {
        change(history.items.map { if (it.id == id) it.copy(hidden = !it.hidden) else it })
    }

    fun focus(id: Long) {
        focusId = id
        val m = history.items.firstOrNull { it.id == id } ?: return
        if (m.hidden) toggleHidden(id)
    }

    fun undo() {
        cancelAim()
        if (history.undo()) synced()
    }

    fun redo() {
        cancelAim()
        if (history.redo()) synced()
    }

    private fun change(next: List<Measurement>) {
        history.change(next)
        synced()
    }

    private fun synced() {
        measurements = history.items
        canUndo = history.canUndo
        canRedo = history.canRedo
        if (activeId != null && history.items.none { it.id == activeId && !it.complete }) activeId = null
        save()
    }

    // ---- Keeping them ----

    /**
     * The document named [name] of [size] bytes was opened: its kept measurements and scales come
     * back (read off the main thread). Any thread.
     */
    fun attach(name: String, size: Long) {
        val k = keyOf(name, size)
        scope.launch(Dispatchers.Main) {
            reset()
            key = k
            val gen = generation
            val saved = withContext(Dispatchers.IO) {
                runCatching { fileOf(k).takeIf { it.exists() }?.readText()?.let(PdfMeasureFile::read) }.getOrNull()
            }
            if (saved == null || gen != generation || key != k) return@launch
            history = MeasureHistory(saved.items)
            units = saved.units
            scales = saved.scales
            nextId = (saved.items.maxOfOrNull { it.id } ?: 0L) + 1
            measurements = history.items
        }
    }

    /** Forgets the open document's measurements (another document, or none). Main thread. */
    fun reset() {
        generation++
        measuring = false
        sheet = Sheet.NONE
        aim = null
        calibration = null
        activeId = null
        focusId = null
        history = MeasureHistory()
        measurements = emptyList()
        canUndo = false
        canRedo = false
        units = MeasureUnits()
        scales = PdfScales()
        key = null
        nextId = 1L
    }

    private val saveLock = Any()
    private var pendingSave: Pair<File, String>? = null
    private var saving = false

    /** One writer at a time, only the newest text, written to a side file and renamed over the old one. */
    private fun save() {
        val k = key ?: return
        val text = PdfMeasureFile.write(PdfMeasureFile.Saved(history.items, units, scales))
        synchronized(saveLock) {
            pendingSave = fileOf(k) to text
            if (saving) return
            saving = true
        }
        // Not tied to the screen: closing the document does not lose the last change.
        CoroutineScope(Dispatchers.IO).launch {
            while (true) {
                val (file, t) = synchronized(saveLock) {
                    pendingSave.also { pendingSave = null } ?: run { saving = false; null }
                } ?: break
                runCatching {
                    file.parentFile?.mkdirs()
                    val side = File(file.parentFile, file.name + ".yeni")
                    side.writeText(t, Charsets.UTF_8)
                    if (!side.renameTo(file)) {
                        file.writeText(t, Charsets.UTF_8)
                        side.delete()
                    }
                }.onFailure { Diagnostics.event("PDF ölçümleri kaydedilemedi: ${it.message}") }
            }
        }
    }

    private fun fileOf(k: String) = File(filesDir, "pdf-olcum/$k.txt")

    private fun keyOf(name: String, size: Long): String {
        val digest = java.security.MessageDigest.getInstance("SHA-1").digest("$name|$size".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    companion object {
        /** The id of the line a scale is being set from (never a kept measurement). */
        const val CALIBRATION_ID = -1L
    }
}
