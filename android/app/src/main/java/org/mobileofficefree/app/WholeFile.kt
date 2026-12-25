package org.mobileofficefree.app

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import org.mobileofficefree.engine.FileBytes

// Whole files on their way between the phone and the engines. Android gives an app a Java heap of
// 256 MB on most phones, however much memory the phone has, and a presentation of 160 MB read into
// one ByteArray did not open. So a file is held by the engine's library (FileBytes, native memory)
// and passes through the Java heap a chunk at a time.

/** How much of a file is in the Java heap at a time. */
private const val CHUNK_BYTES = 1 shl 20
private const val SMALL_CHUNK_BYTES = 64 * 1024

/** The file at [uri], whole; [size] is what its provider says it is (-1: not known). Close it. */
internal fun ContentResolver.wholeFile(uri: Uri, size: Long = -1L): FileBytes =
    (openInputStream(uri) ?: error("no data")).use { it.wholeFile(sizeOnDisk(uri, size)) }

/**
 * [said] (what a provider says the file at [uri] holds) or, where none answers, as for the home
 * list's own `file:` addresses, what is on the phone; -1: not known. [FileInfo.size] stays as it
 * is said: measurements are kept by it.
 */
internal fun sizeOnDisk(uri: Uri, said: Long): Long {
    if (said >= 0 || uri.scheme != "file") return said
    return uri.path?.let { File(it).length() }?.takeIf { it > 0 } ?: said
}

internal fun File.wholeFile(): FileBytes = inputStream().use { it.wholeFile(length()) }

internal fun ByteArray.wholeFile(): FileBytes = inputStream().wholeFile(size.toLong())

/** Everything this stream gives. [size] only decides how much is set aside at once: it may be wrong. */
internal fun InputStream.wholeFile(size: Long): FileBytes {
    val file = FileBytes(size.coerceAtLeast(0L).toULong())
    try {
        // One more than the file has, so a small one ends with the first read.
        val chunk = ByteArray((size + 1).coerceIn(SMALL_CHUNK_BYTES.toLong(), CHUNK_BYTES.toLong()).toInt())
        while (true) {
            // Filled before it goes on: a pipe gives a few KB at a time.
            var n = 0
            while (n < chunk.size) {
                val read = read(chunk, n, chunk.size - n)
                if (read < 0) break
                n += read
            }
            if (n > 0) file.append(if (n == chunk.size) chunk else chunk.copyOf(n))
            if (n < chunk.size) return file
        }
    } catch (e: Throwable) {
        file.close()
        throw e
    }
}

/** Writes the whole file into [out]. */
internal fun FileBytes.writeTo(out: OutputStream) {
    var at = 0UL
    while (true) {
        val chunk = chunk(at, CHUNK_BYTES.toUInt())
        if (chunk.isEmpty()) return
        out.write(chunk)
        at += chunk.size.toULong()
    }
}

/** A stream whose bytes are added to this file (a ZIP made page by page). Close it to have them all. */
internal fun FileBytes.output(): OutputStream = object : OutputStream() {
    override fun write(b: Int) = append(byteArrayOf(b.toByte()))

    override fun write(b: ByteArray, off: Int, len: Int) = append(b.copyOfRange(off, off + len))
}.buffered(SMALL_CHUNK_BYTES)
