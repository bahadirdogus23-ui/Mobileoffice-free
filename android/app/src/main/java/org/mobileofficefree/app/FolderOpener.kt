package org.mobileofficefree.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log

/** A file's folder: its document address for the file manager, and its path for showing it (either may be unknown). */
internal data class FolderPlace(val uri: Uri?, val path: String?)

/** How far "Open folder" got. */
internal enum class FolderOpened {
    /** A file manager opened at the folder. */
    FOLDER,

    /** Only the file manager's start (its storage root or its home): the person goes on from there. */
    MANAGER,

    /** Nothing opened. */
    NONE,
}

/**
 * "Open folder" for a home-list file: finds the folder ([place], off the main thread) and opens the
 * phone's file manager there ([open], on the main thread). No permission is involved: the file
 * managers read the folder with their own access, and every attempt that no app answers is skipped.
 */
internal object FolderOpener {
    // Samsung's My Files (One UI). Not a public API: best effort, any failure falls through.
    private const val MY_FILES_PACKAGE = "com.sec.android.app.myfiles"
    private const val MY_FILES_LAUNCH = "samsung.myfiles.intent.action.LAUNCH_MY_FILES"
    private const val MY_FILES_START_PATH = "samsung.myfiles.intent.extra.START_PATH"

    @Suppress("DEPRECATION")
    private fun primaryRoot(): String =
        runCatching { Environment.getExternalStorageDirectory().path }.getOrNull() ?: FolderLocation.DEFAULT_PRIMARY_ROOT

    private fun storageDocument(documentId: String): Uri = DocumentsContract.buildDocumentUri(FolderLocation.EXTERNAL_STORAGE_AUTHORITY, documentId)

    /** The folder of the file at [uri] (a path, MediaStore record, picked document or the app's own provider). Does I/O. */
    fun place(context: Context, uri: Uri): FolderPlace? {
        val root = primaryRoot()
        // A path on disk: listed with all-files access, MediaStore's DATA, or the app's own provider.
        FileOps.pathOf(context, uri)?.let { file ->
            val folder = file.parent
            val id = FolderLocation.folderDocumentId(file.path, root)
            if (folder != null || id != null) return FolderPlace(id?.let(::storageDocument), folder)
        }
        // MediaStore without a readable path: its volume and RELATIVE_PATH.
        if (uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = runCatching {
                context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            val volume = runCatching { MediaStore.getVolumeName(uri) }.getOrNull()
            val id = if (relative != null && volume != null) FolderLocation.folderDocumentIdFromMedia(volume, relative) else null
            if (id != null) return FolderPlace(storageDocument(id), FolderLocation.pathOfDocumentId(id, root))
            if (relative != null) return FolderPlace(null, relative.trimEnd('/'))
        }
        // A document picked through the system (a file, or one in a picked folder).
        if (runCatching { DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)) {
            val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
            val authority = uri.authority ?: return null
            FolderLocation.folderDocumentIdForDocument(authority, docId, root)?.let { id ->
                return FolderPlace(storageDocument(id), FolderLocation.pathOfDocumentId(id, root))
            }
            // Another provider with a picked folder: ask it for the document's path within the tree.
            if (runCatching { DocumentsContract.isTreeUri(uri) }.getOrDefault(false)) {
                val parentId = runCatching { DocumentsContract.findDocumentPath(context.contentResolver, uri)?.path }.getOrNull()
                    ?.takeIf { it.size >= 2 }?.let { it[it.size - 2] }
                if (parentId != null) return FolderPlace(DocumentsContract.buildDocumentUriUsingTree(uri, parentId), null)
            }
        }
        return null
    }

    private fun start(context: Context, intent: Intent, what: String): Boolean {
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            Log.i(FILES_LOG_TAG, "open folder: $what")
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            Log.w(FILES_LOG_TAG, "open folder: $what refused", e)
            false
        }
    }

    /**
     * Opens the phone's file manager at [place], trying in turn:
     * 1. Samsung's My Files at the folder's path. On Samsung phones a VIEW of a folder (step 2) is
     *    answered by Android's own Files screen (DocumentsUI), not by My Files, which is the file
     *    manager the person knows there; so My Files goes first. Elsewhere the package is missing
     *    and the attempt fails at once.
     * 2. VIEW of the folder's document address as a folder (`vnd.android.document/directory`):
     *    Android's Files opens at it on most phones. Read access is passed on only when this app
     *    holds it (a picked folder); granting an address it does not hold would be refused.
     * 3. Only the file manager's start: the storage root in Android's Files, then any app in the
     *    "Files" category (Android 10+). [FolderOpened.MANAGER]: the caller says where the folder is.
     */
    fun open(context: Context, place: FolderPlace): FolderOpened {
        val path = place.path?.takeIf { it.startsWith("/") }
        if (path != null) {
            val myFiles = Intent(MY_FILES_LAUNCH).setPackage(MY_FILES_PACKAGE).addCategory(Intent.CATEGORY_DEFAULT).putExtra(MY_FILES_START_PATH, path)
            if (start(context, myFiles, "My Files")) return FolderOpened.FOLDER
        }
        place.uri?.let { uri ->
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            val held = runCatching {
                context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
            if (held) view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (start(context, view, "folder view")) return FolderOpened.FOLDER
        }
        val rootId = place.uri?.takeIf { it.authority == FolderLocation.EXTERNAL_STORAGE_AUTHORITY }
            ?.let { runCatching { DocumentsContract.getDocumentId(it) }.getOrNull() }
            ?.let(FolderLocation::rootOf) ?: FolderLocation.PRIMARY
        val root = Intent(Intent.ACTION_VIEW).setDataAndType(
            DocumentsContract.buildRootUri(FolderLocation.EXTERNAL_STORAGE_AUTHORITY, rootId),
            DocumentsContract.Root.MIME_TYPE_ITEM,
        )
        if (start(context, root, "storage root")) return FolderOpened.MANAGER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val files = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_FILES)
            if (start(context, files, "files app")) return FolderOpened.MANAGER
        }
        return FolderOpened.NONE
    }
}
