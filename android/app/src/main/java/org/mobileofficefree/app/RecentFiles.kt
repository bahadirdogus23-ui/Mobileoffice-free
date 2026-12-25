package org.mobileofficefree.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

data class RecentFile(
    val uri: Uri,
    val name: String,
    val kind: DocumentKind,
    val size: Long,
    val openedAt: Long,
    /** How far the person read, 0–100 (shown as "Görüntülenen %N"). */
    val progress: Int = 0,
    /** The page (a text file's line) on screen when it was last read, from 0: it opens there again. */
    val page: Int = 0,
)

/**
 * Files opened in the app, newest first. Only what the person chose to open is listed: the app has
 * no storage permission and keeps a persistable grant for each entry where the provider allows one.
 */
class RecentFiles(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("recent_files", Context.MODE_PRIVATE)

    fun all(): List<RecentFile> {
        val arr = runCatching { JSONArray(prefs.getString(KEY, "[]")) }.getOrDefault(JSONArray())
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            runCatching {
                RecentFile(
                    uri = Uri.parse(o.getString("uri")),
                    name = o.getString("name"),
                    kind = DocumentKind.valueOf(o.getString("kind")),
                    size = o.optLong("size", -1),
                    openedAt = o.getLong("openedAt"),
                    progress = o.optInt("progress", 0),
                    page = o.optInt("page", 0).coerceAtLeast(0),
                )
            }.getOrNull()
        }
    }

    fun remember(uri: Uri, name: String, kind: DocumentKind, size: Long) {
        synchronized(changing) {
            // Files unpacked from an archive live in the cache only while it is open.
            if (ArchiveFiles.isCacheCopy(app, uri)) return
            // Incognito: nothing is listed (the file opens all the same).
            if (PrivacySettings.get(app).incognito) return
            keepAccess(uri)
            val before = all()
            val previous = before.firstOrNull { it.uri == uri }
            save(listOf(RecentFile(uri, name, kind, size, System.currentTimeMillis(), previous?.progress ?: 0, previous?.page ?: 0)) +
                before.filter { it.uri != uri })
        }
    }

    /** The page (a text file's line) [uri] was left at, from 0; 0 for a file not in the list. */
    fun pageOf(uri: Uri): Int = all().firstOrNull { it.uri == uri }?.page ?: 0

    /**
     * The file at [old] was renamed from the home list: its entry keeps its place and progress,
     * under [name] and the file's address now ([new], the same for MediaStore renames).
     */
    fun replace(old: Uri, new: Uri, name: String) {
        synchronized(changing) {
            val files = all()
            if (files.none { it.uri == old }) return
            if (new != old) {
                keepAccess(new)
                release(old)
            }
            val kind = DocumentKind.of(name, null).takeIf { it != DocumentKind.OTHER }
            save(files.filter { it.uri != new || new == old }.map { if (it.uri == old) it.copy(uri = new, name = name, kind = kind ?: it.kind) else it })
        }
    }

    /** Keeps read access to [uri] across restarts, where its provider allows that. */
    private fun keepAccess(uri: Uri) {
        // Write access too where the picker gave it (rename and delete from the home list), else read.
        runCatching { app.contentResolver.takePersistableUriPermission(uri, READ_WRITE) }
            .onFailure { runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    /** Remembers where [uri] is read: its [page] (from 0) and how far that is (0–100). */
    fun setPosition(uri: Uri, page: Int, progress: Int) {
        synchronized(changing) {
            // Incognito: how far a file was read is not kept either.
            if (PrivacySettings.get(app).incognito) return
            val files = all()
            val at = files.firstOrNull { it.uri == uri } ?: return
            val now = at.copy(progress = progress.coerceIn(0, 100), page = page.coerceAtLeast(0))
            if (now != at) save(files.map { if (it.uri == uri) now else it })
        }
    }

    /** Empties the list and gives back the access kept for each file. Call off the main thread. */
    fun clear() {
        synchronized(changing) {
            all().forEach { release(it.uri) }
            save(emptyList())
        }
    }

    fun forget(uri: Uri) = forget(listOf(uri))

    /** Takes [uris] off the list at once. Call off the main thread for more than a few. */
    fun forget(uris: Collection<Uri>) {
        synchronized(changing) {
            uris.forEach(::release)
            save(all().filter { it.uri !in uris })
        }
    }

    private fun release(uri: Uri) {
        runCatching { app.contentResolver.releasePersistableUriPermission(uri, READ_WRITE) }
            .onFailure { runCatching { app.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    private fun save(files: List<RecentFile>) {
        val arr = JSONArray()
        files.take(MAX).forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uri.toString())
                    .put("name", it.name)
                    .put("kind", it.kind.name)
                    .put("size", it.size)
                    .put("openedAt", it.openedAt)
                    .put("progress", it.progress)
                    .put("page", it.page),
            )
        }
        prefs.edit { putString(KEY, arr.toString()) }
    }

    private companion object {
        /** Held while the list is read, changed and written back: engines, the screen and the home list do so on their own threads. */
        val changing = Any()
        const val KEY = "files"
        const val MAX = 200
        const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
