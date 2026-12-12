package org.mobileofficefree.app

import java.util.Locale

/**
 * Where a home-list file's folder is, as the system's external storage provider names it
 * (`com.android.externalstorage.documents`): a document id "<root>:<path in the volume>", where the
 * root is "primary" for the phone's own storage and the volume's UUID ("1234-ABCD") for an SD card
 * or USB drive. "Open folder" hands the folder's document address to the file manager. Pure string
 * work, so it is unit-tested; the Android side is in [FolderOpener].
 */
internal object FolderLocation {
    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    const val DOWNLOADS_AUTHORITY = "com.android.providers.downloads.documents"
    const val PRIMARY = "primary"

    /** The external storage provider's root for the phone's Documents folder ("home:<path>"). */
    private const val HOME = "home"
    const val DEFAULT_PRIMARY_ROOT = "/storage/emulated/0"

    /** Other spellings of the primary volume's root. */
    private val PRIMARY_ALIASES = listOf("/sdcard", "/storage/self/primary", "/mnt/sdcard")

    /** A volume's root id: "primary", "home" or a file system UUID such as "1234-ABCD". */
    private val ROOT_ID = Regex("[0-9A-Za-z][0-9A-Za-z-]*")

    /** The segments of [path] without empty ones; null when one is "." or "..". */
    private fun segments(path: String): List<String>? = path.split('/').filter { it.isNotEmpty() }.takeIf { s -> s.none { it == "." || it == ".." } }

    /** [path] with single slashes and no trailing one; null unless it is absolute and plain. */
    fun normalize(path: String): String? {
        if (!path.startsWith("/")) return null
        return "/" + (segments(path) ?: return null).joinToString("/")
    }

    /** The document id of the folder that holds the file at [filePath]; null when it is not on a shared volume. */
    fun folderDocumentId(filePath: String, primaryRoot: String = DEFAULT_PRIMARY_ROOT): String? {
        val file = normalize(filePath) ?: return null
        val folder = file.substringBeforeLast('/', "").ifEmpty { return null }
        return documentIdOfFolder(folder, primaryRoot)
    }

    /** The document id of the folder at [folderPath] ("primary:" for the volume's root itself). */
    fun documentIdOfFolder(folderPath: String, primaryRoot: String = DEFAULT_PRIMARY_ROOT): String? {
        val folder = normalize(folderPath) ?: return null
        val roots = (listOfNotNull(normalize(primaryRoot)) + PRIMARY_ALIASES).distinct()
        for (root in roots) {
            when {
                folder == root -> return "$PRIMARY:"
                folder.startsWith("$root/") -> return "$PRIMARY:" + folder.substring(root.length + 1)
            }
        }
        // A removable volume is mounted at /storage/<its UUID>; "emulated" and "self" are the phone's own.
        val parts = folder.removePrefix("/").split('/')
        if (parts.size >= 2 && parts[0] == "storage" && parts[1] != "emulated" && parts[1] != "self" && ROOT_ID.matches(parts[1])) {
            return parts[1] + ":" + parts.drop(2).joinToString("/")
        }
        return null
    }

    /**
     * The folder's document id from MediaStore's volume name ("external_primary", or an SD card's
     * UUID in lower case, "1234-abcd") and its RELATIVE_PATH ("Documents/Sub/").
     */
    fun folderDocumentIdFromMedia(volumeName: String, relativePath: String): String? {
        val volume = volumeName.trim()
        val root = when {
            volume == "external_primary" || volume == "external" -> PRIMARY
            volume == "internal" || volume.isEmpty() -> return null
            ROOT_ID.matches(volume) -> volume.uppercase(Locale.ROOT)
            else -> return null
        }
        return "$root:" + (segments(relativePath) ?: return null).joinToString("/")
    }

    /** The parent folder of an external storage document id: "primary:a/b/c.pdf" → "primary:a/b", "primary:c.pdf" → "primary:". */
    fun parentDocumentId(documentId: String): String? {
        val colon = documentId.indexOf(':')
        if (colon <= 0) return null
        val root = documentId.substring(0, colon)
        if (!ROOT_ID.matches(root)) return null
        val parts = segments(documentId.substring(colon + 1)) ?: return null
        if (parts.isEmpty()) return null
        return "$root:" + parts.dropLast(1).joinToString("/")
    }

    /**
     * The folder of a document picked through the system (a SAF document of [authority] with
     * [documentId]), on the external storage provider: its own path-form ids, and the Downloads
     * provider's "raw:<absolute path>" ids. Null for ids without a path ("msf:123", cloud providers).
     */
    fun folderDocumentIdForDocument(authority: String, documentId: String, primaryRoot: String = DEFAULT_PRIMARY_ROOT): String? = when (authority) {
        EXTERNAL_STORAGE_AUTHORITY -> parentDocumentId(documentId)
        DOWNLOADS_AUTHORITY -> documentId.takeIf { it.startsWith("raw:") }?.let { folderDocumentId(it.removePrefix("raw:"), primaryRoot) }
        else -> null
    }

    /** The root id of an external storage document id ("primary" of "primary:a/b"). */
    fun rootOf(documentId: String): String? = documentId.substringBefore(':', "").takeIf { ROOT_ID.matches(it) }

    /** The absolute path of the folder with external storage document id [documentId], for showing it and for file managers that take a path. */
    fun pathOfDocumentId(documentId: String, primaryRoot: String = DEFAULT_PRIMARY_ROOT): String? {
        val root = rootOf(documentId) ?: return null
        val rest = segments(documentId.substringAfter(':')) ?: return null
        val base = when (root) {
            PRIMARY -> normalize(primaryRoot) ?: return null
            HOME -> (normalize(primaryRoot) ?: return null) + "/Documents"
            else -> "/storage/$root"
        }
        return if (rest.isEmpty()) base else base + "/" + rest.joinToString("/")
    }
}
