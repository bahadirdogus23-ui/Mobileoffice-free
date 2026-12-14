package org.mobileofficefree.app

import java.util.Locale

/**
 * The rules for the copies the app hands out when the person shares a file ([Share.file]): where
 * a copy goes, what it is called, which MIME type it is sent as and which old copies are thrown
 * away. Plain Kotlin (no Android types), so the unit tests cover it.
 *
 * Why copies: an address the app only relays (a MediaStore or another app's document address)
 * carries a read grant that some receivers (WhatsApp among them) cannot use from the background
 * process that uploads the file, and some providers report no size or name for it; the upload
 * then never finishes. A copy in the app's own cache, under its own provider, always has the
 * right name, size and type, and the grant stays valid as long as the receiver needs it.
 */
internal object ShareCopies {
    /** The cache folder the copies go in, one sub-folder per share (res/xml/file_paths.xml: "share"). */
    const val DIR = "share"

    /** How long a copy is kept: long enough for a slow upload to finish, then it goes. */
    const val KEEP_MS = 24L * 60 * 60 * 1000

    /** Room left free on the cache's volume after a copy, so sharing never fills the phone. */
    const val SPARE_BYTES = 32L * 1024 * 1024

    /** Used when a name has nothing left after cleaning. */
    const val FALLBACK_NAME = "belge"

    /** The generic type for a single file whose kind is not known (rather than any type, which some apps refuse). */
    const val OCTET_STREAM = "application/octet-stream"

    /** Longest name most file systems take, in UTF-8 bytes. */
    private const val MAX_NAME_BYTES = 200

    /**
     * [name] as a file name the cache can hold and the receiving app shows as it is: no folder
     * separators, control characters or characters other systems refuse, no leading dots or
     * surrounding spaces, at most [MAX_NAME_BYTES] UTF-8 bytes with its extension kept.
     */
    fun safeName(name: String): String {
        val cleaned = buildString {
            for (c in name) {
                append(
                    when {
                        c < ' ' || c == '\u007F' -> ' '
                        c in FileNames.ILLEGAL_CHARS -> '_'
                        else -> c
                    },
                )
            }
        }.trim().trimStart('.').trim()
        if (cleaned.isEmpty()) return FALLBACK_NAME
        if (cleaned.toByteArray(Charsets.UTF_8).size <= MAX_NAME_BYTES) return cleaned
        val ext = FileNames.extension(cleaned).takeIf { it.toByteArray(Charsets.UTF_8).size <= 16 }.orEmpty()
        val suffix = if (ext.isEmpty()) "" else ".$ext"
        val stem = if (ext.isEmpty()) cleaned else cleaned.substring(0, cleaned.length - suffix.length)
        val room = MAX_NAME_BYTES - suffix.toByteArray(Charsets.UTF_8).size
        val cut = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < stem.length) {
            val cp = stem.codePointAt(i)
            val size = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
            if (bytes + size > room) break
            cut.appendCodePoint(cp)
            bytes += size
            i += Character.charCount(cp)
        }
        val shortened = cut.toString().trimEnd()
        return (shortened.ifEmpty { FALLBACK_NAME }) + suffix
    }

    /**
     * [names] made safe ([safeName]) and different from each other, letter case aside, so several
     * files shared together can sit in one folder: a second "Rapor.pdf" becomes "Rapor (2).pdf".
     */
    fun distinctNames(names: List<String>): List<String> {
        val taken = HashSet<String>()
        return names.map { raw ->
            val safe = safeName(raw)
            var candidate = safe
            var n = 2
            while (!taken.add(candidate.lowercase(Locale.ROOT))) {
                val ext = FileNames.extension(safe)
                val stem = FileNames.base(safe)
                candidate = if (ext.isEmpty()) "$stem ($n)" else "$stem ($n).$ext"
                n++
            }
            candidate
        }
    }

    /** The sub-folder of [DIR] for one share made at [now] (ms); [sequence] tells shares in the same millisecond apart. */
    fun folderName(now: Long, sequence: Int): String = "$now-${sequence.coerceAtLeast(0)}"

    /**
     * Which of the folders in [DIR] ([folders]: name to last change, ms) to delete at [now]:
     * those older than [KEEP_MS]. A change time in the future (a clock set back) counts as old,
     * so nothing stays for ever.
     */
    fun expired(folders: List<Pair<String, Long>>, now: Long, keepMs: Long = KEEP_MS): List<String> =
        folders.filter { (_, changed) -> changed > now + keepMs || now - changed > keepMs }.map { it.first }

    /**
     * The type to share a single file as: what its name's extension says ([fromName]), else what
     * its provider says ([fromProvider]) when that is a real type, else [OCTET_STREAM].
     */
    fun mimeFor(fromName: String?, fromProvider: String?): String =
        fromName?.takeIf(::isConcrete) ?: fromProvider?.takeIf(::isConcrete) ?: OCTET_STREAM

    /**
     * The one type for several files shared together: their type when they all have the same,
     * one wildcard type such as image/(any) when they share the first part, else any type.
     */
    fun mimeForMany(mimes: List<String>): String {
        val distinct = mimes.map { it.lowercase(Locale.ROOT) }.distinct()
        distinct.singleOrNull()?.let { return it }
        val tops = distinct.map { it.substringBefore('/') }.distinct()
        val top = tops.singleOrNull()
        return if (top != null && top.isNotEmpty() && top != "*") "$top/*" else "*/*"
    }

    /** Whether a copy of [size] bytes (-1: not known) fits in [free] bytes and still leaves [SPARE_BYTES]. */
    fun fits(size: Long, free: Long): Boolean = size < 0 || free - size >= SPARE_BYTES

    private fun isConcrete(mime: String): Boolean {
        val m = mime.trim()
        if (m.isEmpty() || !m.contains('/')) return false
        return !m.contains('*')
    }
}
