package org.mobileofficefree.app

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.DateFormat
import java.util.Date
import java.util.zip.ZipFile

/** Starts crash recording before anything else runs. */
class MobileOfficeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Test builds name disk access on the main thread in logcat (tag StrictMode), so what
        // stalls the screen's frames can be found; release builds do not check.
        if (BuildConfig.DEBUG) {
            android.os.StrictMode.setThreadPolicy(
                android.os.StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectCustomSlowCalls().penaltyLog().build(),
            )
        }
        // The settings the first screen (and its settings sheet and search) reads, opened early on
        // a thread of their own: their files are then loaded before the screen asks, instead of
        // while it draws its first frames. The date formats' locale data is loaded here too: the
        // first one made on the main thread (the home list's dates, the measurements' times)
        // otherwise read it there.
        Thread({
            for (name in listOf("privacy", "theme", "reading", "recent_files", "folders", "home", "reports", "profile", "content_search", "updates", "hakedis", SheetViewPrefs.NAME)) {
                runCatching { getSharedPreferences(name, Context.MODE_PRIVATE).all }
            }
            runCatching {
                DateFormat.getDateInstance(DateFormat.SHORT).format(Date())
                java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.ROOT).format(Date())
            }
        }, "prefs-warmup").start()
        Diagnostics.installCrashRecorder(this)
        Measurements.load(this)
        registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = Measurements.trimmed(level)
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
            @Deprecated("Deprecated in Android") override fun onLowMemory() = Diagnostics.event("Android: düşük bellek (onLowMemory) · ekran: ${Measurements.where()}")
        })
        // The screen on show, for a picture of it when something goes wrong.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) {
                Diagnostics.current = java.lang.ref.WeakReference(activity)
                // Stutters and memory are measured while the app is on screen.
                Measurements.watchFrames(true)
                Measurements.watchMemory(activity, true)
            }
            override fun onActivityPaused(activity: android.app.Activity) {
                Measurements.watchFrames(false)
                Measurements.watchMemory(activity, false)
            }
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) {}
            override fun onActivityStarted(activity: android.app.Activity) {}
            override fun onActivityStopped(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
    }
}

/**
 * What the person can send us without the app ever going online: a crash report written to the
 * app's own storage (offered for sharing on the next start) and timings of the documents opened
 * in this session, with the phone's model, memory and the app's size. Nothing leaves the phone
 * unless the person shares it themselves.
 */
object Diagnostics {
    private const val CRASH_FILE = "last-crash.txt"
    private const val CRASH_SHOT = "last-crash.png"
    /** The whole report attached to an e-mail when it is too long for the message itself. */
    private const val REPORT_FILE = "BadoOffice-hata-bildirimi.txt"
    // Kept across sessions (see [load]), so measurements gather up until the person sends them.
    private const val MAX_TIMINGS = 500
    private const val MAX_EVENTS = 1000
    private const val LOG_FILE = "measurements.txt"
    private const val MAX_SHOTS = 3

    /** Where problem reports go: the developer's mailbox, through the person's own mail app. */
    const val REPORT_EMAIL = "bahadirdogus23@gmail.com"

    private val timings = ArrayDeque<String>()
    /** What happened in this session: problems, and what was opened, with times. */
    private val events = ArrayDeque<String>()
    @Volatile var current: java.lang.ref.WeakReference<android.app.Activity>? = null

    private fun now(): String = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.ROOT).format(Date())

    /** Where the events and timings are kept between sessions (the app's private storage). */
    @Volatile private var logFile: File? = null
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Guards [logFile] being set against [clear], so a clear made while loading is not undone. */
    private val loadLock = Any()
    /** [clear] was called before the kept history was loaded: it is not brought back. Under [loadLock]. */
    private var clearedBeforeLoad = false

    /**
     * Reads the events and timings kept from earlier sessions, on a thread of its own (this runs in
     * `Application.onCreate`); from then on every new one is kept too. They stay until the person
     * clears them ([clear]), however often the app is closed. What happens while the file is read
     * ("İlk kare"…) is kept in front of the earlier history, and nothing is written until that
     * history is in memory, so the file is never replaced without it.
     */
    fun load(context: Context) {
        val file = File(context.filesDir, LOG_FILE)
        writer.execute {
            val ev = ArrayList<String>()
            val tm = ArrayList<String>()
            runCatching {
                if (file.exists()) {
                    var section = 0
                    file.forEachLine { line ->
                        when (line) {
                            "[events]" -> section = 1
                            "[timings]" -> section = 2
                            else -> if (line.isNotBlank()) (if (section == 1) ev else if (section == 2) tm else null)?.add(line)
                        }
                    }
                }
            }
            val write = synchronized(loadLock) {
                val cleared = clearedBeforeLoad
                // Newest first: this session's entries, then the kept ones.
                val freshEvents = synchronized(events) {
                    val fresh = events.toList()
                    if (!cleared) {
                        events.clear()
                        events.addAll((fresh + ev).take(MAX_EVENTS))
                    }
                    fresh.isNotEmpty()
                }
                val freshTimings = synchronized(timings) {
                    val fresh = timings.toList()
                    if (!cleared) {
                        timings.clear()
                        timings.addAll((fresh + tm).take(MAX_TIMINGS))
                    }
                    fresh.isNotEmpty()
                }
                logFile = file
                freshEvents || freshTimings || cleared
            }
            // What was recorded (or cleared) while loading reaches the file now.
            if (write) persist()
        }
    }

    /** Writes the events and timings out (off the calling thread; a file written whole beside, then moved). */
    private fun persist() {
        val file = logFile ?: return
        val ev = events()
        val tm = timings()
        writer.execute {
            runCatching {
                val tmp = File(file.parentFile, "$LOG_FILE.tmp")
                tmp.bufferedWriter().use { w ->
                    w.write("[events]\n")
                    ev.forEach { w.write(it.replace('\n', ' ')); w.write("\n") }
                    w.write("[timings]\n")
                    tm.forEach { w.write(it.replace('\n', ' ')); w.write("\n") }
                }
                tmp.renameTo(file)
            }
        }
    }

    /** Forgets every kept event and timing (the person sent them, or wants a fresh start). */
    fun clear() {
        synchronized(loadLock) {
            synchronized(events) { events.clear() }
            synchronized(timings) { timings.clear() }
            if (logFile == null) clearedBeforeLoad = true
        }
        Measurements.clear()
        persist()
    }

    /** Remembers something worth knowing in a report (an open, a save, a setting changed). */
    fun event(what: String) {
        synchronized(events) {
            events.addFirst("${now()} $what")
            while (events.size > MAX_EVENTS) events.removeLast()
        }
        persist()
    }

    fun events(): List<String> = synchronized(events) { events.toList() }

    /**
     * Something went wrong that the person was told about: it is kept with the session's events,
     * and the screen as it is now is pictured for the report (unless screenshots are blocked).
     * Call on the main thread. Returns the picture, if one was taken.
     */
    fun problem(context: Context, what: String, error: Throwable? = null): File? {
        event("SORUN: $what" + (error?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: ""))
        return captureScreen(context)
    }

    /** The current screen as a PNG in the reports folder, unless the person blocks screenshots. */
    fun captureScreen(context: Context, name: String = "screen-${System.currentTimeMillis()}.png"): File? {
        val privacy = PrivacySettings.get(context)
        if (privacy.blockScreenshots || privacy.lockApp || !ReportSettings.get(context).screenshots) return null
        val activity = current?.get() ?: return null
        return runCatching {
            val view = activity.window.decorView
            if (view.width <= 0 || view.height <= 0) return null
            val bmp = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bmp))
            val dir = reportsDir(context)
            val file = File(dir, name)
            file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
            bmp.recycle()
            // Only the newest few are kept.
            dir.listFiles { f -> f.name.startsWith("screen-") }?.sortedByDescending { it.lastModified() }?.drop(MAX_SHOTS)?.forEach { it.delete() }
            file
        }.getOrNull()
    }

    fun reportsDir(context: Context): File = File(context.cacheDir, "reports").apply { mkdirs() }

    /** The newest screen picture taken for a problem, if any. */
    fun latestScreen(context: Context): File? =
        reportsDir(context).listFiles { f -> f.name.startsWith("screen-") || f.name == CRASH_SHOT }?.maxByOrNull { it.lastModified() }

    /**
     * Opens the person's mail app with a report to [REPORT_EMAIL]: [summary], the full report
     * and the screen pictures as attachments. Nothing is sent until the person sends it; the app
     * itself never sends reports (its only network use is the update check, ADR-0007).
     */
    fun emailReport(context: Context, summary: String, shots: List<File> = listOfNotNull(latestScreen(context))) {
        val body = buildString {
            appendLine(summary)
            appendLine()
            appendLine(context.getString(R.string.report_what_were_you_doing))
            appendLine()
            appendLine()
            append(report(context))
        }
        val uris = ArrayList(
            shots.filter { it.exists() }.mapNotNull { f ->
                runCatching { androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", f) }.getOrNull()
            },
        )
        // A report too long for an intent (Android then finds no app to take it) is cut, and
        // goes along whole as a text file.
        var text = body
        var hasText = false
        if (body.length > Share.MAX_TEXT_CHARS) {
            val file = runCatching { Share.textFile(context, body, REPORT_FILE) }.getOrNull()
            if (file != null) {
                uris.add(file)
                hasText = true
            }
            text = Share.clipText(body, Share.MAX_TEXT_CHARS, context.getString(if (file != null) R.string.share_text_cut else R.string.share_text_cut_no_file))
        }
        val subject = "BadoOffice hata bildirimi · ${appVersion(context)} · ${Build.MODEL}"
        val type = when {
            uris.isEmpty() -> "text/plain"
            hasText -> "*/*"
            else -> "image/png"
        }
        val send = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
            .setType(type)
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(REPORT_EMAIL))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, text)
        when (uris.size) {
            0 -> {}
            1 -> send.putExtra(Intent.EXTRA_STREAM, uris[0])
            else -> send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        if (uris.isNotEmpty()) {
            // The addresses a read grant covers are those in ClipData.
            val clip = android.content.ClipData(subject, arrayOf(type), android.content.ClipData.Item(uris[0]))
            for (u in uris.drop(1)) clip.addItem(android.content.ClipData.Item(u))
            send.clipData = clip
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        // Mail apps only, when the phone has one. A chooser shows "no app can perform this
        // action" (it does not fail) when its selector finds nothing, so ask first.
        val mailto = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:"))
        val hasMailApp = runCatching { context.packageManager.queryIntentActivities(mailto, 0).isNotEmpty() }.getOrDefault(false)
        if (hasMailApp) send.selector = mailto
        Share.start(context, Intent.createChooser(send, context.getString(R.string.report_send)))
    }

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

    /** Remembers how long [what] took since [startedAt] (a [SystemClock.elapsedRealtime] value). */
    fun record(what: String, startedAt: Long) {
        val ms = SystemClock.elapsedRealtime() - startedAt
        synchronized(timings) {
            timings.addFirst("${now()} $what: $ms ms")
            while (timings.size > MAX_TIMINGS) timings.removeLast()
        }
        event("$what: $ms ms")
    }

    fun timings(): List<String> = synchronized(timings) { timings.toList() }

    fun installCrashRecorder(context: Context) {
        load(context)
        val file = File(context.filesDir, CRASH_FILE)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // A crash on the screen's own thread: picture the screen as it was.
            if (thread == android.os.Looper.getMainLooper().thread) runCatching { captureScreen(context, CRASH_SHOT) }
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                file.writeText(
                    buildString {
                        appendLine("${DateFormat.getDateTimeInstance().format(Date())} · ${thread.name}")
                        appendLine(device(context))
                        appendLine()
                        appendLine("Son olaylar:")
                        events().take(20).forEach { appendLine("  $it") }
                        appendLine("Son işlemler:")
                        timings().take(10).forEach { appendLine("  $it") }
                        appendLine()
                        append(trace.take(20_000))
                    },
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The report of the last crash, if the app crashed since it was last read. */
    fun takeCrashReport(context: Context): String? {
        val file = File(context.filesDir, CRASH_FILE)
        if (!file.exists()) return null
        return runCatching { file.readText() }.getOrNull().also { file.delete() }
    }

    fun device(context: Context): String {
        val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        return "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · " +
            "${Build.SUPPORTED_ABIS.firstOrNull()} · uygulama ${pkg?.versionName}"
    }

    /** Everything on the measurement screen, as text to share. */
    fun report(context: Context): String = buildString {
        appendLine(device(context))
        val dm = context.resources.displayMetrics
        appendLine("Ekran: ${dm.widthPixels}×${dm.heightPixels} px, ${dm.densityDpi} dpi, yazı ölçeği ${context.resources.configuration.fontScale}")
        appendLine("Dil: ${java.util.Locale.getDefault().toLanguageTag()} · Saat dilimi: ${java.util.TimeZone.getDefault().id}")
        val theme = ThemeSettings.get(context)
        val reading = runCatching { ReadingSettings(context) }.getOrNull()
        appendLine("Tema: ${theme.look} / ${theme.mode} · köşe ${theme.roundness} · sıkı ${theme.compact} · yazı ${theme.typeSize} · araç adları ${theme.toolLabels} · ana sayfa ${theme.homeLayout} · Gece modu: ${reading?.night} · Koyu sayfalar: ${reading?.darkPages}")
        val privacy = PrivacySettings.get(context)
        appendLine("Kilit: ${privacy.lockApp} · Ekran görüntüsü engeli: ${privacy.blockScreenshots} · Gizli mod: ${privacy.incognito}")
        appendLine("Tüm dosyalara erişim: ${DeviceFiles.hasAccess(context)}")
        runCatching {
            val stat = android.os.StatFs(context.filesDir.path)
            appendLine("Depolama: boş ${mb(stat.availableBytes)} / ${mb(stat.totalBytes)}")
        }
        appendLine("Çalışma süresi: ${SystemClock.elapsedRealtime() / 60_000} dk (telefon)")
        val apk = File(context.packageCodePath)
        // The kind of build and the size in CI's decimal megabytes too: a debug APK (the main test
        // download) is ~12 MB larger than a release one (not minified), which once read as growth
        // (docs/BOYUT.md, 20 November).
        val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val build = if (debuggable) "hata ayıklama derlemesi (debug)" else "yayın derlemesi (release)"
        appendLine("APK: ${mb(apk.length())} (= ${"%.1f".format(java.util.Locale.ROOT, apk.length() / 1e6)} milyon bayt) · $build")
        nativeLibrarySize(context)?.let { appendLine("Motor kitaplığı (libmo_ffi.so): ${mb(it)}") }
        val rt = Runtime.getRuntime()
        appendLine("Java belleği: ${mb(rt.totalMemory() - rt.freeMemory())} / ${mb(rt.maxMemory())}")
        appendLine("Yerel bellek: ${mb(Debug.getNativeHeapAllocatedSize())}")
        val am = context.getSystemService(ActivityManager::class.java)
        val pss = am?.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))?.firstOrNull()?.totalPss
        if (pss != null) appendLine("Toplam bellek (PSS): ${mb(pss * 1024L)}")
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        appendLine("Telefonun belleği: ${mb(info.totalMem)}, boş ${mb(info.availMem)}")
        appendLine()
        append(Measurements.report(context))
        appendLine()
        appendLine("── Açma süreleri (saklanan, en yenisi üstte) ──")
        val t = timings()
        if (t.isEmpty()) appendLine("  —") else t.forEach { appendLine("  $it") }
        appendLine()
        appendLine("── Olaylar (saklanan, en yenisi üstte) ──")
        val e = events()
        if (e.isEmpty()) appendLine("  —") else e.forEach { appendLine("  $it") }
    }

    /** The engine library's size in the APK (it is kept uncompressed there, not unpacked). */
    private fun nativeLibrarySize(context: Context): Long? = runCatching {
        ZipFile(context.packageCodePath).use { zip ->
            Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi -> zip.getEntry("lib/$abi/libmo_ffi.so")?.size }
        }
    }.getOrNull() ?: File(context.applicationInfo.nativeLibraryDir, "libmo_ffi.so").takeIf { it.exists() }?.length()

    private fun mb(bytes: Long) = "%.1f MB".format(java.util.Locale.ROOT, bytes / (1024.0 * 1024.0))
}

/** Whether problem reports carry a picture of the screen (Settings → Support). */
class ReportSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reports", Context.MODE_PRIVATE)
    var screenshots by androidx.compose.runtime.mutableStateOf(prefs.getBoolean("screenshots", true))
        private set

    fun updateScreenshots(on: Boolean) {
        screenshots = on
        prefs.edit { putBoolean("screenshots", on) }
    }

    companion object {
        @Volatile private var instance: ReportSettings? = null
        fun get(context: Context): ReportSettings = instance ?: synchronized(this) { instance ?: ReportSettings(context).also { instance = it } }
    }
}
