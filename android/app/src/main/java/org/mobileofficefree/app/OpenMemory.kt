package org.mobileofficefree.app

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import java.util.Locale

/** Opening [fileName] at [uri] may need about [estimate] bytes of memory, and [available] are free: the person decides. */
class MemoryWarning(val uri: Uri, val fileName: String, val estimate: Long, val available: Long)

/** Thrown instead of opening a file: the person is asked first. */
internal class NeedsMemory(val warning: MemoryWarning) : Exception("needs ${warning.estimate} bytes, ${warning.available} are free")

/**
 * The memory guard before a document is opened, as [CadMemory] is for drawings. The engines work
 * in native memory, which the Java heap's limit does not cover; when what they need does not fit
 * in the phone's free memory, Android ends the app instead of saying so, so the person is asked first.
 */
internal object OpenMemory {
    /** How long "Open anyway" waits for the other documents' recovery copies. */
    const val RECOVERY_WAIT_MS = 5_000L

    /** Smaller files open without a question, also on a phone that is nearly out of memory: most have little. */
    private const val MIN_ASKED_BYTES = 50L shl 20

    /** What opening any document takes on top of the file's own share (engine tables, fonts, a page's picture). */
    private const val BASE_BYTES = 64L shl 20

    /**
     * Peak native memory while opening, per byte of the file. A presentation of 160 MB, 63 phone
     * photos and a video, took 3.4 times its size (the file, its unpacked parts and the engine's
     * own copy of the pictures). Files this large are mostly pictures in the other formats too.
     */
    private fun factor(kind: DocumentKind): Double = when (kind) {
        DocumentKind.SLIDES, DocumentKind.WORD, DocumentKind.SHEET -> 4.0
        DocumentKind.TIFF -> 1.5
        // Read by Android's own reader a piece at a time, or not by an engine at all.
        else -> 0.0
    }

    /** About the most memory opening a [kind] file of [size] bytes takes; 0: not worth asking about. */
    fun estimate(kind: DocumentKind, size: Long): Long {
        val factor = factor(kind)
        return if (factor == 0.0 || size < MIN_ASKED_BYTES) 0L else BASE_BYTES + (size * factor).toLong()
    }

    /**
     * Whether the person is asked before a [kind] file of [size] bytes opens on a phone with
     * [availMem] bytes free (0: the system could not be asked, so the file opens) that starts
     * ending apps below [threshold].
     */
    fun asks(kind: DocumentKind, size: Long, availMem: Long, threshold: Long): Boolean {
        val estimate = estimate(kind, size)
        return estimate > 0 && availMem > 0 && CadMemory.tooLarge(estimate, CadMemory.budget(availMem, threshold))
    }

    /** Fails with [NeedsMemory] when opening [info] probably needs more memory than is free. Off the main thread. */
    fun check(context: Context, uri: Uri, kind: DocumentKind, info: FileInfo) {
        val size = sizeOnDisk(uri, info.size)
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory)
        if (!asks(kind, size, memory.availMem, memory.threshold)) return
        val estimate = estimate(kind, size)
        Diagnostics.event(
            "bellek tahmini: ${kind.name} ${sizeLabel(size)} → ${CadMemory.label(estimate, Locale.ROOT)}, " +
                "boş ${CadMemory.label(memory.availMem, Locale.ROOT)} → soruldu",
        )
        throw NeedsMemory(MemoryWarning(uri, info.name, estimate, memory.availMem))
    }
}
