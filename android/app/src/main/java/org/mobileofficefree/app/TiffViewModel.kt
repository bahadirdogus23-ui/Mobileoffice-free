package org.mobileofficefree.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.lifecycle.viewModelScope
import java.nio.ByteBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.OcrPage
import org.mobileofficefree.engine.TiffDocument

/**
 * TIFF scans (docs/TIFF.md), often many pages of CCITT fax: decoded by mo-image and shown in the
 * paged viewer. The pages can be turned on screen, saved as a PDF (all or some, searchable after
 * text recognition) or one page as a PNG. The opened file is only ever read.
 */
class TiffViewModel(app: Application) : PagedViewModel(app, DocumentKind.TIFF) {
    private var doc: TiffDocument? = null
    /** Page sizes in points as the file gives them, before any turn. */
    private var sizes: List<Pair<Float, Float>> = emptyList()
    /** Quarter turns clockwise per page, on screen and in what is saved from it. Touched on [engine]. */
    private var turns = IntArray(0)

    /** A save or recognition in progress (buttons wait). */
    var busy by mutableStateOf(false)
        private set
    /** Text recognition for a searchable PDF: the page being read and how many. */
    var ocrProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    private var ocrJob: Job? = null

    override fun load(uri: Uri, name: String): List<Pair<Float, Float>> {
        val resolver = getApplication<Application>().contentResolver
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: error("no data")
        val next = TiffDocument.open(bytes)
        val count = next.pageCount().toInt()
        sizes = List(count) { i ->
            val info = next.pageInfo(i.toUInt())
            info.widthPt to info.heightPt
        }
        doc = next
        turns = IntArray(count)
        return shownSizes()
    }

    /** Page sizes with each page's turn. Runs on [engine]. */
    private fun shownSizes(): List<Pair<Float, Float>> = sizes.mapIndexed { i, (w, h) ->
        if (turns.getOrElse(i) { 0 } % 2 == 1) h to w else w to h
    }

    override fun renderPage(index: Int, widthPx: Int, night: Boolean): Bitmap? {
        val d = doc ?: return null
        val raster = d.renderPage(index.toUInt(), widthPx.toUInt(), turns.getOrElse(index) { 0 }.toUInt())
        // Premultiplied RGBA is ARGB_8888's memory layout.
        return createBitmap(raster.width.toInt(), raster.height.toInt()).apply {
            copyPixelsFromBuffer(ByteBuffer.wrap(raster.pixels))
        }
    }

    override fun release() {
        doc?.close()
        doc = null
        sizes = emptyList()
        turns = IntArray(0)
    }

    /** Turns [pages] a quarter clockwise ([quarters] 1) or anticlockwise (-1), on screen only until saved. */
    fun rotate(pages: List<Int>, quarters: Int) {
        if (pages.isEmpty()) return
        viewModelScope.launch {
            val shown = withContext(engine) {
                for (p in pages) if (p in turns.indices) turns[p] = Math.floorMod(turns[p] + quarters, 4)
                shownSizes()
            }
            pagesChanged(shown)
        }
    }

    private fun title(): String = state?.fileName?.substringBeforeLast('.') ?: "tarama"

    /** Writes [bytes] over the new file [uri] ("wt" truncates what a provider kept before). */
    private fun write(uri: Uri, bytes: ByteArray) {
        getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("cannot write")
    }

    private fun failed(e: Throwable): String =
        getApplication<Application>().getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)

    /** [pages] (all when empty) as a new PDF in [uri], each page at the scan's size and resolution, turned as shown. */
    fun savePdf(uri: Uri, pages: List<Int>) {
        if (busy) return
        val opened = state ?: return
        busy = true
        viewModelScope.launch {
            val started = SystemClock.elapsedRealtime()
            val result = withContext(engine) {
                runCatching {
                    val d = doc ?: error("closed")
                    val picked = pages.ifEmpty { opened.pages.indices.toList() }
                    val bytes = d.toPdf(title(), picked.map { it.toUInt() }, picked.map { turns.getOrElse(it) { 0 }.toUInt() }, emptyList())
                    write(uri, bytes)
                    picked.size
                }
            }
            busy = false
            result.fold(
                onSuccess = {
                    Diagnostics.record("TIFF → PDF ($it sayfa)", started)
                    offerSaved(SavedFile.at(getApplication(), uri, title() + ".pdf", "application/pdf"))
                },
                onFailure = { tell(failed(it)) },
            )
        }
    }

    /**
     * [pages] (all when empty) as a new, searchable PDF in [uri]: each page's text recognised on
     * the phone (Tesseract, ADR-0006) and laid under the picture as invisible text.
     */
    fun saveSearchablePdf(uri: Uri, pages: List<Int>) {
        val opened = state ?: return
        if (busy || ocrJob != null) return
        val session = documentSession
        val app = getApplication<Application>()
        busy = true
        ocrJob = viewModelScope.launch {
            suspend fun checkOpen() {
                currentCoroutineContext().ensureActive()
                if (session != documentSession || state?.uri != opened.uri) throw CancellationException()
            }
            try {
                val picked = pages.ifEmpty { opened.pages.indices.toList() }
                val found = ArrayList<OcrPage>()
                for ((at, page) in picked.withIndex()) {
                    checkOpen()
                    ocrProgress = (at + 1) to picked.size
                    var bmp: Bitmap? = null
                    val words = try {
                        // About 300 dpi for an A4 page, the size Tesseract reads best.
                        bmp = withContext(engine) {
                            checkOpen()
                            renderPage(page, 2480, false)
                        } ?: error(app.getString(R.string.ocr_page_failed, page + 1))
                        Ocr.recognizeWords(app, checkNotNull(bmp))
                    } finally {
                        bmp?.recycle()
                    }
                    if (words.isNotEmpty()) found += OcrPage(at.toUInt(), words)
                }
                checkOpen()
                ocrProgress = null
                val words = found.sumOf { it.words.size }
                withContext(engine) {
                    val d = doc ?: error("closed")
                    write(uri, d.toPdf(title(), picked.map { it.toUInt() }, picked.map { turns.getOrElse(it) { 0 }.toUInt() }, found))
                }
                val what = if (found.isEmpty()) app.getString(R.string.tiff_ocr_saved_no_text) else app.getString(R.string.tiff_ocr_saved, found.size, words)
                offerSaved(SavedFile.at(app, uri, title() + ".pdf", "application/pdf", note = what))
            } catch (_: CancellationException) {
                // Closed, or cancelled by the person: nothing is written.
            } catch (e: Exception) {
                if (session == documentSession) tell(failed(e))
            } finally {
                if (session == documentSession) {
                    ocrProgress = null
                    ocrJob = null
                    busy = false
                }
            }
        }
    }

    fun cancelOcr() {
        ocrJob?.cancel()
    }

    /** Page [page] as a PNG of its own in [uri], turned as shown, at the scan's resolution. */
    fun savePagePng(uri: Uri, page: Int) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val result = withContext(engine) {
                runCatching {
                    val d = doc ?: error("closed")
                    write(uri, d.pagePng(page.toUInt(), turns.getOrElse(page) { 0 }.toUInt()))
                }
            }
            busy = false
            result.fold(
                onSuccess = { offerSaved(SavedFile.at(getApplication(), uri, title() + ".png", "image/png")) },
                onFailure = { tell(failed(it)) },
            )
        }
    }
}
