package org.mobileofficefree.app

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the app itself moved to Android's trash: MediaStore's address, the name the file had, its
 * folder, where the trashed file is now and when. Only these few words are kept (in the app's own
 * storage, never a copy of the file), so that [FileTrash.list] can still show a file the app trashed
 * when MediaStore's trash query leaves it out (some phones, non-media files). A record goes when the
 * file is restored, deleted for good, or no longer in the trash. Every function does I/O.
 */
internal object TrashRecords {
    data class Record(
        val uri: Uri,
        val name: String,
        val folder: String?,
        val path: String?,
        val at: Long,
    )

    private const val FILE_NAME = "trash-records.json"

    /** Android removes trashed files after about 30 days; records older than this are dropped. */
    private const val KEEP_MS = 45L * 24 * 60 * 60 * 1000

    private const val MAX_RECORDS = 500

    private fun file(context: Context) = File(context.filesDir, FILE_NAME)

    @Synchronized
    fun all(context: Context): List<Record> {
        val f = file(context)
        if (!f.isFile) return emptyList()
        return try {
            val array = JSONArray(f.readText())
            val now = System.currentTimeMillis()
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val name = o.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                Record(
                    uri = Uri.parse(uri),
                    name = name,
                    folder = o.optString("folder").ifEmpty { null },
                    path = o.optString("path").ifEmpty { null },
                    at = o.optLong("at"),
                )
            }.filter { now - it.at < KEEP_MS }
        } catch (e: Exception) {
            Log.w(FILES_LOG_TAG, "trash records: could not read $FILE_NAME", e)
            emptyList()
        }
    }

    private fun write(context: Context, records: List<Record>) {
        val array = JSONArray()
        for (r in records.takeLast(MAX_RECORDS)) {
            array.put(
                JSONObject()
                    .put("uri", r.uri.toString())
                    .put("name", r.name)
                    .put("folder", r.folder ?: "")
                    .put("path", r.path ?: "")
                    .put("at", r.at),
            )
        }
        val f = file(context)
        val tmp = File(f.parentFile, "$FILE_NAME.tmp")
        try {
            tmp.writeText(array.toString())
            if (!tmp.renameTo(f)) {
                f.writeText(array.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.w(FILES_LOG_TAG, "trash records: could not write $FILE_NAME", e)
        }
    }

    @Synchronized
    fun add(context: Context, record: Record) {
        val kept = all(context).filterNot { same(it.uri, record.uri) }
        write(context, kept + record)
        Log.i(FILES_LOG_TAG, "trash records: kept ${record.uri} \"${record.name}\" (file ${record.path}); ${kept.size + 1} record(s)")
    }

    @Synchronized
    fun forget(context: Context, uris: Collection<Uri>) {
        if (uris.isEmpty()) return
        val before = all(context)
        val kept = before.filterNot { r -> uris.any { same(it, r.uri) || (it.scheme == "file" && it.path == r.path) } }
        if (kept.size != before.size) {
            write(context, kept)
            Log.i(FILES_LOG_TAG, "trash records: forgot ${before.size - kept.size} record(s); ${kept.size} left")
        }
    }

    /**
     * The same MediaStore record, whatever volume name its address carries ("external" or
     * "external_primary": one database, one id), or the same file address.
     */
    fun same(a: Uri, b: Uri): Boolean {
        if (a == b) return true
        if (a.scheme != b.scheme || a.authority != b.authority) return false
        if (a.scheme == "file") return a.path == b.path
        val ia = a.lastPathSegment?.toLongOrNull() ?: return false
        val ib = b.lastPathSegment?.toLongOrNull() ?: return false
        return ia == ib
    }
}
