package org.mobileofficefree.app

import java.util.Locale

/**
 * What the app could learn about where the file behind one address is, so that two addresses
 * (a MediaStore record from the home list, a `file://` path, a storage document from the system's
 * "Save as") can be told to name the same file. No Android types: the lookups are in
 * [FileOps.identity]; the decision is [sameFileIdentity].
 */
internal data class FileIdentity(
    /** The address as given. */
    val raw: String,
    /** Paths on disk, normalized with [normalizedPath]. */
    val paths: Set<String> = emptySet(),
    /** MediaStore record ids (one table for every file on a device). */
    val mediaIds: Set<Long> = emptySet(),
    /** The name the provider shows, if it answered. */
    val name: String? = null,
    /** The size the provider gives, if it answered. */
    val size: Long? = null,
)

/** Where a storage document id points: a path on disk, or a MediaStore record. */
internal data class DocumentTarget(val path: String? = null, val mediaId: Long? = null)

private const val PRIMARY_STORAGE = "/storage/emulated/0"

/**
 * Where the document [documentId] of the system provider [authority] is, for the providers whose
 * ids say it: the device's own storage ("primary:Documents/a.xlsx", "1A2B-3C4D:a.xlsx", "home:a.xlsx"),
 * Downloads ("raw:/storage/…", "msf:123") and the media provider ("document:123", "image:123").
 * Null for any other provider or id (a cloud drive's ids say nothing about a path).
 */
internal fun documentTarget(authority: String?, documentId: String): DocumentTarget? {
    val kind = documentId.substringBefore(':', "")
    val rest = documentId.substringAfter(':', "")
    return when (authority) {
        "com.android.externalstorage.documents" -> when {
            documentId.isEmpty() -> null
            kind.isEmpty() && documentId == "primary" -> DocumentTarget(path = PRIMARY_STORAGE)
            kind.isEmpty() -> null
            kind == "primary" -> DocumentTarget(path = "$PRIMARY_STORAGE/$rest")
            // "home" is the Documents folder of the device's own storage.
            kind == "home" -> DocumentTarget(path = "$PRIMARY_STORAGE/Documents/$rest")
            // Another volume (an SD card, a USB stick) by its id.
            else -> DocumentTarget(path = "/storage/$kind/$rest")
        }
        "com.android.providers.downloads.documents" -> when (kind) {
            "raw" -> rest.takeIf { it.startsWith("/") }?.let { DocumentTarget(path = it) }
            "msf" -> rest.toLongOrNull()?.let { DocumentTarget(mediaId = it) }
            // A bare number is the download manager's own id, not MediaStore's.
            else -> null
        }
        "com.android.providers.media.documents" -> rest.toLongOrNull()?.let { DocumentTarget(mediaId = it) }
        else -> null
    }
}

/**
 * [path] in one spelling for comparing: lower case (shared storage ignores letter case, so two
 * spellings are the same file) and the usual aliases of the device's own storage
 * (`/sdcard`, `/mnt/sdcard`, `/storage/self/primary`) written as `/storage/emulated/0`.
 */
internal fun normalizedPath(path: String): String {
    var p = path.trim().trimEnd('/')
    for (alias in listOf("/storage/self/primary", "/mnt/sdcard", "/sdcard")) {
        if (p == alias || p.startsWith("$alias/")) {
            p = PRIMARY_STORAGE + p.removePrefix(alias)
            break
        }
    }
    return p.lowercase(Locale.ROOT)
}

/**
 * Whether [a] and [b] are the same file. Equal addresses, a shared path or a shared MediaStore
 * record are the same. When both sides were located in a way that can be compared (both have a
 * path, or both a MediaStore record) and nothing matched, they are different. Otherwise the app
 * cannot tell, and errs on "same" when the two have the same name and the same, non-zero, size:
 * this decides whether the parts of a file the engine could not read may be written over, and a
 * wrong "same" only asks the person for another name, while a wrong "different" loses data.
 */
internal fun sameFileIdentity(a: FileIdentity, b: FileIdentity): Boolean {
    if (a.raw == b.raw) return true
    if (a.paths.any { it in b.paths }) return true
    if (a.mediaIds.any { it in b.mediaIds }) return true
    val comparable = (a.paths.isNotEmpty() && b.paths.isNotEmpty()) || (a.mediaIds.isNotEmpty() && b.mediaIds.isNotEmpty())
    if (comparable) return false
    val nameA = a.name ?: return false
    val nameB = b.name ?: return false
    val size = a.size ?: return false
    return size > 0 && size == b.size && nameA.lowercase(Locale.ROOT) == nameB.lowercase(Locale.ROOT)
}
