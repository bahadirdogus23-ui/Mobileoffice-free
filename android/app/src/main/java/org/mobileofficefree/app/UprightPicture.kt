package org.mobileofficefree.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * How a stored picture is turned to stand upright: mirrored left to right first when [mirrored],
 * then turned [degrees] clockwise. A phone held upright stores its photo lying on its side and
 * notes the turn beside it (the EXIF orientation). Office programs, the engines and Android's
 * [BitmapFactory] do not look at that note.
 */
internal data class PictureTurn(val degrees: Int, val mirrored: Boolean = false) {
    /** Whether the width and the height change places. */
    val sideways: Boolean get() = degrees % 180 != 0

    companion object {
        val NONE = PictureTurn(0)

        /** The turn an EXIF [orientation] (1 to 8) stands for. */
        fun of(orientation: Int): PictureTurn = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> PictureTurn(0, mirrored = true)
            ExifInterface.ORIENTATION_ROTATE_180 -> PictureTurn(180)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> PictureTurn(180, mirrored = true)
            ExifInterface.ORIENTATION_TRANSPOSE -> PictureTurn(270, mirrored = true)
            ExifInterface.ORIENTATION_ROTATE_90 -> PictureTurn(90)
            ExifInterface.ORIENTATION_TRANSVERSE -> PictureTurn(90, mirrored = true)
            ExifInterface.ORIENTATION_ROTATE_270 -> PictureTurn(270)
            else -> NONE
        }

        /** The turn noted in the picture [stream] gives; none when it has no such note. */
        fun read(stream: InputStream): PictureTurn =
            runCatching { of(ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) }.getOrDefault(NONE)
    }
}

/** This bitmap turned by [turn] and made [scale] times its size. The old one is let go of when a new one is made. */
internal fun Bitmap.turned(turn: PictureTurn, scale: Float = 1f): Bitmap {
    if (turn == PictureTurn.NONE && scale == 1f) return this
    val matrix = Matrix().apply {
        if (turn.mirrored) postScale(-1f, 1f)
        postRotate(turn.degrees.toFloat())
        postScale(scale, scale)
    }
    val new = Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    if (new !== this) recycle()
    return new
}

/** By how much a picture [side] pixels long can be made smaller while it is read (a power of two) and still be [wanted] pixels long. */
internal fun sampleFor(side: Int, wanted: Int): Int {
    var sample = 1
    while (side / (sample * 2) >= wanted) sample *= 2
    return sample
}

/** The picture [open] gives, upright and at most [maxSide] pixels long; null when it cannot be read. See [storedPicture]. */
internal fun uprightPicture(maxSide: Int, open: () -> InputStream?): Bitmap? =
    storedPicture(maxSide, { open()?.use(PictureTurn::read) ?: PictureTurn.NONE }, open)

/**
 * The picture [open] gives at most [maxSide] pixels long, turned by [turn] or as it is stored; null
 * when it cannot be read. [open] is called several times and starts over each time. A photo of 200
 * megapixels is never in memory at its full size.
 */
internal fun storedPicture(maxSide: Int, turn: () -> PictureTurn = { PictureTurn.NONE }, open: () -> InputStream?): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val side = maxOf(bounds.outWidth, bounds.outHeight)
    if (side <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleFor(side, maxSide)
        // Of the colours a wide-colour camera gives, the ones every program shows alike.
        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    val stored = open()?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    return stored.turned(turn(), minOf(1f, maxSide / maxOf(stored.width, stored.height).toFloat()))
}

/** A picture on its way into a document: the bytes of a PNG, JPEG or GIF, and its size in pixels. */
internal class DocumentPicture(val bytes: ByteArray, val width: Int, val height: Int)

/** A picture goes into a document no longer than this: sharp on a whole printed page, and ten photos still make a file that can be sent. */
private const val DOCUMENT_PICTURE_SIDE = 2560

/** A larger file than this is not kept as it is, however few pixels it has (a long GIF). */
private const val DOCUMENT_PICTURE_BYTES = 16L shl 20

/** What every Office program shows; anything else (HEIC, WebP…) becomes one of them. */
private val DOCUMENT_PICTURE_TYPES = setOf("image/png", "image/jpeg", "image/gif")

/**
 * The picture at [uri] as it goes into a document: upright, not needlessly large, and of a kind
 * every Office program shows. One that is all that already is not touched. Null when it cannot be
 * read as a picture. Not for the UI thread.
 */
internal fun documentPicture(context: Context, uri: Uri): DocumentPicture? {
    // Asked for once: the app that keeps it may have to download it. Then read from here.
    val file = File.createTempFile("picture", null, context.cacheDir)
    try {
        context.contentResolver.openInputStream(uri)?.use { from -> file.outputStream().use { from.copyTo(it) } } ?: error("no data")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val asItIs = bounds.outMimeType in DOCUMENT_PICTURE_TYPES &&
            maxOf(bounds.outWidth, bounds.outHeight) <= DOCUMENT_PICTURE_SIDE &&
            file.length() <= DOCUMENT_PICTURE_BYTES &&
            file.inputStream().use(PictureTurn::read) == PictureTurn.NONE
        if (asItIs) return DocumentPicture(file.readBytes(), bounds.outWidth, bounds.outHeight)
        val picture = uprightPicture(DOCUMENT_PICTURE_SIDE) { file.inputStream() } ?: return null
        val out = ByteArrayOutputStream()
        // A JPEG would blacken what is see-through and blur the letters of a screenshot.
        val png = picture.hasAlpha() || bounds.outMimeType == "image/png"
        picture.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        return DocumentPicture(out.toByteArray(), picture.width, picture.height).also { picture.recycle() }
    } finally {
        file.delete()
    }
}

/** Why a picture could not be added, in the person's words. The error itself goes to the log. */
internal fun pictureProblem(context: Context, e: Throwable?): String {
    if (e != null) android.util.Log.w("BadoPicture", "picture not added", e)
    return context.getString(e?.let(::openProblemOf) ?: R.string.slide_picture_unreadable)
}
