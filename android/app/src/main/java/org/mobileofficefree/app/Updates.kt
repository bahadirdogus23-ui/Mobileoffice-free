package org.mobileofficefree.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Logcat tag of the update check (checked, offered, downloaded, verified, install status). */
internal const val UPDATE_LOG_TAG = "BadoUpdate"

/**
 * Where updates come from (ADR-0007): the project's own GitHub pre-release, nothing else. The
 * check reads version.json there; the download follows GitHub's redirect to its download host.
 */
object UpdateConfig {
    private const val BASE = "https://github.com/bahadirdogus23-ui/Mobileoffice-free/releases"
    const val MANIFEST_URL = "$BASE/download/gelistirme/version.json"
    const val DOWNLOAD_BASE = "$BASE/download/gelistirme/"
    const val RELEASES_PAGE = "$BASE/tag/gelistirme"
    const val PLAY_STORE = "com.android.vending"

    /**
     * An extra on any intent to the main screen that turns the automatic check off, for the
     * emulator tests (`am start ... --ez <this> true`; scripts/emulator-smoke.sh). Honoured only
     * while USB debugging is on, so an ordinary app cannot use it to stop someone's updates.
     */
    const val EXTRA_NO_UPDATE_CHECK = "org.mobileofficefree.app.extra.NO_UPDATE_CHECK"

    /** Set by the update notification: the home screen shows the update's details. */
    const val EXTRA_SHOW_UPDATE = "org.mobileofficefree.app.extra.SHOW_UPDATE"

    const val CHANNEL = "updates"
    const val NOTIFICATION_ID = 7001
    const val JOB_ID = 7002
    const val ACTION_SKIP = "org.mobileofficefree.app.action.UPDATE_SKIP"
    const val ACTION_LATER = "org.mobileofficefree.app.action.UPDATE_LATER"
    const val ACTION_INSTALL_STATUS = "org.mobileofficefree.app.action.UPDATE_INSTALL_STATUS"
    const val EXTRA_CODE = "org.mobileofficefree.app.extra.UPDATE_CODE"
}

/** The update choices and what the last check found, kept across launches. */
class UpdateSettings private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("updates", Context.MODE_PRIVATE)

    var auto by mutableStateOf(prefs.getBoolean(AUTO, true))
        private set
    var wifiOnly by mutableStateOf(prefs.getBoolean(WIFI_ONLY, true))
        private set
    var notify by mutableStateOf(prefs.getBoolean(NOTIFY, true))
        private set
    var lastCheck by mutableStateOf(prefs.getLong(LAST_CHECK, 0L))
        private set
    var lastOutcome by mutableStateOf(prefs.getString(LAST_OUTCOME, null))
        private set
    var lastDetail by mutableStateOf(prefs.getString(LAST_DETAIL, null))
        private set
    val skippedCode: Int get() = prefs.getInt(SKIPPED, 0)
    /** The version the person put off with "Later" or the pill's ×: its pill stays hidden. */
    val dismissedCode: Int get() = prefs.getInt(DISMISSED, 0)
    val firstSeen: Long get() = prefs.getLong(FIRST_SEEN, 0L)
    val cachedManifest: String? get() = prefs.getString(MANIFEST, null)

    fun updateAuto(on: Boolean) {
        auto = on
        prefs.edit { putBoolean(AUTO, on) }
    }

    fun updateWifiOnly(on: Boolean) {
        wifiOnly = on
        prefs.edit { putBoolean(WIFI_ONLY, on) }
    }

    fun updateNotify(on: Boolean) {
        notify = on
        prefs.edit { putBoolean(NOTIFY, on) }
    }

    fun skip(code: Int) = prefs.edit { putInt(SKIPPED, code) }

    fun dismiss(code: Int) = prefs.edit { putInt(DISMISSED, code) }

    /**
     * The relaunch marker: the person started the update of [targetCode] from inside the app at
     * [now]. Written synchronously (commit), because Android ends the app right after the
     * installer session is committed and an asynchronous write could be lost with it.
     */
    fun markRelaunch(now: Long, targetCode: Int) {
        prefs.edit(commit = true) {
            putLong(RELAUNCH_AT, now)
            putInt(RELAUNCH_CODE, targetCode)
        }
    }

    val relaunchAt: Long get() = prefs.getLong(RELAUNCH_AT, 0L)
    val relaunchCode: Int get() = prefs.getInt(RELAUNCH_CODE, 0)

    fun clearRelaunch() {
        prefs.edit(commit = true) {
            remove(RELAUNCH_AT)
            remove(RELAUNCH_CODE)
        }
    }

    /**
     * The update waiting for "Install unknown apps": the person was sent to Settings for it at
     * [now]; when they come back with it allowed, the installation goes on (even if Android
     * ended the app meanwhile).
     */
    fun markPendingInstall(now: Long, code: Int) = prefs.edit(commit = true) {
        putLong(PENDING_AT, now)
        putInt(PENDING_CODE, code)
    }

    val pendingInstallAt: Long get() = prefs.getLong(PENDING_AT, 0L)
    val pendingInstallCode: Int get() = prefs.getInt(PENDING_CODE, 0)

    fun clearPendingInstall() = prefs.edit {
        remove(PENDING_AT)
        remove(PENDING_CODE)
    }

    /** The version the in-app update installed, until its one-time "Updated" pill has shown. */
    val updatedCode: Int get() = prefs.getInt(UPDATED_CODE, 0)

    fun markUpdated(code: Int) = prefs.edit(commit = true) { putInt(UPDATED_CODE, code) }

    fun clearUpdated() = prefs.edit { remove(UPDATED_CODE) }

    /**
     * What the update to [code] brings ([UpdateCore.encodeChanges]), kept when the person starts
     * it, so the new version can show it ("What's new") after it replaced this one.
     */
    fun saveWhatsNew(code: Int, encoded: String) = prefs.edit {
        putInt(WHATS_NEW_CODE, code)
        putString(WHATS_NEW, encoded)
    }

    /** What [saveWhatsNew] kept for [code]; none when it was kept for another version. */
    fun whatsNew(code: Int): List<UpdateChange> =
        if (prefs.getInt(WHATS_NEW_CODE, 0) == code) UpdateCore.decodeChanges(prefs.getString(WHATS_NEW, null)) else emptyList()

    /**
     * The phone refused this app updating itself ([UpdateCore.isSelfUpdateBlocked]) while
     * [installedCode] ran on the system build [fingerprint]: later updates go straight to Android's
     * own installer ([UpdateCore.preferSystemInstaller]).
     */
    fun markSelfUpdateBlocked(installedCode: Long, fingerprint: String) = prefs.edit {
        putLong(SELF_BLOCKED_CODE, installedCode)
        putString(SELF_BLOCKED_FINGERPRINT, fingerprint)
    }

    val selfUpdateBlockedCode: Long get() = prefs.getLong(SELF_BLOCKED_CODE, 0L)
    val selfUpdateBlockedFingerprint: String? get() = prefs.getString(SELF_BLOCKED_FINGERPRINT, null)

    fun clearSelfUpdateBlocked() = prefs.edit {
        remove(SELF_BLOCKED_CODE)
        remove(SELF_BLOCKED_FINGERPRINT)
    }

    /** Notes the first start (the first automatic check waits an hour after it). */
    fun markFirstSeen(now: Long) {
        if (firstSeen == 0L) prefs.edit { putLong(FIRST_SEEN, now) }
    }

    fun recordCheck(now: Long, outcome: String, detail: String?, manifestText: String?) {
        lastCheck = now
        lastOutcome = outcome
        lastDetail = detail
        prefs.edit {
            putLong(LAST_CHECK, now)
            putString(LAST_OUTCOME, outcome)
            putString(LAST_DETAIL, detail)
            if (manifestText != null) putString(MANIFEST, manifestText)
        }
    }

    companion object {
        private const val AUTO = "auto"
        private const val WIFI_ONLY = "wifi_only"
        private const val NOTIFY = "notify"
        private const val LAST_CHECK = "last_check"
        private const val LAST_OUTCOME = "last_outcome"
        private const val LAST_DETAIL = "last_detail"
        private const val SKIPPED = "skipped_code"
        private const val DISMISSED = "dismissed_code"
        private const val RELAUNCH_AT = "relaunch_at"
        private const val RELAUNCH_CODE = "relaunch_code"
        private const val UPDATED_CODE = "updated_code"
        private const val WHATS_NEW_CODE = "whats_new_code"
        private const val WHATS_NEW = "whats_new"
        private const val PENDING_AT = "pending_install_at"
        private const val PENDING_CODE = "pending_install_code"
        private const val FIRST_SEEN = "first_seen"
        private const val SELF_BLOCKED_CODE = "self_update_blocked_code"
        private const val SELF_BLOCKED_FINGERPRINT = "self_update_blocked_fingerprint"
        private const val MANIFEST = "manifest"

        const val LATEST = "latest"
        const val AVAILABLE = "available"
        const val NO_APK = "no_apk"
        const val FAILED = "failed"

        @Volatile private var instance: UpdateSettings? = null

        fun get(context: Context): UpdateSettings =
            instance ?: synchronized(this) { instance ?: UpdateSettings(context).also { instance = it } }
    }
}

/** Whether this installation may update itself, and what it runs as. */
object UpdatePolicy {
    /** Installed by Google Play: Play's rules allow updates only through Play (docs/GOOGLE-PLAY.md). */
    fun installedByPlay(context: Context): Boolean {
        val pm = context.packageManager
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                pm.getInstallerPackageName(context.packageName)
            }
        }.getOrNull()
        return installer == UpdateConfig.PLAY_STORE
    }

    /**
     * Whether the check, the download and the installation are on at all: never in a build made
     * without them (`-Pmo.selfUpdate=false`, the Play bundle; it has no internet permission
     * either) and never when Play installed the app.
     */
    fun selfUpdateAllowed(context: Context): Boolean = BuildConfig.SELF_UPDATE && !installedByPlay(context)

    /** The ABI the app runs as (a 32-bit build on a 64-bit phone runs as 32-bit). */
    fun runningAbi(): String {
        val list = if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        return list.firstOrNull() ?: Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
    }

    fun onMeteredNetwork(context: Context): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    /** The automatic check may be turned off from adb only while USB debugging is on (UpdateConfig.EXTRA_NO_UPDATE_CHECK). */
    fun adbEnabled(context: Context): Boolean =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1 }.getOrDefault(false)
}

/** HTTPS to GitHub only: redirects are followed by hand and each address is checked. */
internal object UpdateHttp {
    private const val MAX_REDIRECTS = 5

    /** Opens [url] (after GitHub's redirects) and returns the connection with its response read. */
    fun open(url: String, from: Long = 0L): HttpURLConnection {
        var target = URL(url)
        var hops = 0
        while (true) {
            if (target.protocol != "https" || !UpdateCore.isAllowedHost(target.host)) throw IOException("address not allowed: ${target.host}")
            val c = target.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.useCaches = false
            // Nothing that says who the person is: the app's name and version only, no cookies.
            c.setRequestProperty("User-Agent", "BadoOffice/${BuildConfig.VERSION_NAME}")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (from > 0L) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code in 300..399 && code != 304) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location == null || ++hops > MAX_REDIRECTS) throw IOException("bad redirect")
                target = URL(target, location)
                continue
            }
            return c
        }
    }

    /** Reads at most [max] bytes; more is an error (version.json is tiny). */
    fun readCapped(input: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > max) throw IOException("response too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }
}

/** A later build and the APK of it that fits this installation. */
data class UpdateOffer(val manifest: UpdateManifest, val apk: UpdateApk) {
    val code: Int get() = manifest.versionCode
    val shortName: String get() = UpdateCore.shortName(manifest.versionName)
}

/** Where an update stands while the person waits for it. */
sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data class Downloading(val done: Long, val total: Long) : UpdatePhase
    data object Installing : UpdatePhase
}

/** Why an update did not go ahead; each has its own explanation on screen. */
sealed interface UpdateProblem {
    data object NeedsInstallPermission : UpdateProblem
    data object Metered : UpdateProblem
    data object SignatureMismatch : UpdateProblem
    data object HashMismatch : UpdateProblem
    data object NoApk : UpdateProblem
    /** The open documents' recovery copies were not written in time: nothing was installed. */
    data object RecoveryNotReady : UpdateProblem
    data class DownloadFailed(val message: String) : UpdateProblem
    data class InstallFailed(val message: String) : UpdateProblem
    /**
     * Android's confirmation closed without installing (STATUS_FAILURE_ABORTED): the person
     * cancelled, or the window went away by itself. The verified download is kept for a retry.
     */
    data object InstallAborted : UpdateProblem
    /** The installer's message names Samsung's Auto Blocker. */
    data object AutoBlocker : UpdateProblem
    /** STATUS_FAILURE_BLOCKED: something on the phone (a policy, a security setting) refused it. */
    data class InstallBlocked(val message: String) : UpdateProblem
}

/** Problems after which the verified download can be handed to Android's own installer instead. */
internal val UpdateProblem.offersSystemInstaller: Boolean
    get() = this is UpdateProblem.InstallAborted || this is UpdateProblem.AutoBlocker ||
        this is UpdateProblem.InstallBlocked || this is UpdateProblem.InstallFailed

/** What a check found. */
sealed interface CheckOutcome {
    data object Latest : CheckOutcome
    data class Available(val offer: UpdateOffer) : CheckOutcome
    data object NoApk : CheckOutcome
    data class Failed(val message: String) : CheckOutcome
}

/**
 * The update check, download and installation, and their state for the screens. One for the
 * process; network and file work run on [Dispatchers.IO], never on the main thread.
 */
object UpdateController {
    /** A later build that fits this installation, from the last check (or the one kept from it). */
    var offer by mutableStateOf<UpdateOffer?>(null)
        private set
    var checking by mutableStateOf(false)
        private set
    var phase by mutableStateOf<UpdatePhase>(UpdatePhase.Idle)
        private set
    var problem by mutableStateOf<UpdateProblem?>(null)
    /** "Later" or the pill's ×: the version whose pill stays hidden (a later one shows again). */
    var dismissedCode by mutableStateOf(0)
        private set
    /** The version the in-app update just installed: its one-time "Updated" pill (null: none). */
    var justUpdated by mutableStateOf<String?>(null)
    /** What the version just installed brought, kept from its update (empty: none known). */
    var whatsNew by mutableStateOf<List<UpdateChange>>(emptyList())
        private set
    /** The "What's new" dialog of the version just installed is open. */
    var showWhatsNew by mutableStateOf(false)
    /** The details dialog is open (from the card, Settings or the notification). */
    var showDetails by mutableStateOf(false)
    /** The person skipped this version: no card or notification for it. */
    var skippedCode by mutableStateOf(0)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private var work: Job? = null

    private fun currentCode(): Long = BuildConfig.VERSION_CODE.toLong()

    private fun offerFrom(manifest: UpdateManifest): UpdateOffer? {
        if (!UpdateCore.isNewer(manifest, currentCode())) return null
        val apk = UpdateCore.select(manifest, BuildConfig.BUILD_TYPE, UpdatePolicy.runningAbi()) ?: return null
        return UpdateOffer(manifest, apk)
    }

    /** Once per process, from the first screen: the kept offer, old downloads, the daily check. */
    fun start(context: Context) {
        val app = context.applicationContext
        if (started) return
        started = true
        scope.launch {
            if (!UpdatePolicy.selfUpdateAllowed(app)) return@launch
            val settings = UpdateSettings.get(app)
            val now = System.currentTimeMillis()
            settings.markFirstSeen(now)
            // The first start after the in-app update: the one-time "Updated" pill. (Normally the
            // receiver took the relaunch marker already; this covers a start that came first.)
            UpdateRelaunch.consume(app, replaced = false)
            val updated = settings.updatedCode
            val announce = UpdateCore.announceUpdated(updated, currentCode())
            if (updated != 0) settings.clearUpdated()
            val brought = if (announce) settings.whatsNew(updated) else emptyList()
            val kept = settings.cachedManifest?.let { runCatching { UpdateCore.parse(it) }.getOrNull() }?.let { offerFrom(it) }
            withContext(Dispatchers.Main) {
                skippedCode = settings.skippedCode
                dismissedCode = settings.dismissedCode
                if (announce) {
                    whatsNew = brought
                    justUpdated = UpdateCore.shortName(BuildConfig.VERSION_NAME)
                }
                if (offer == null) offer = kept
                resumeAfterPermission(app)
            }
            UpdateDownloads.cleanup(app, kept)
            if (settings.auto) UpdateJob.schedule(app) else UpdateJob.cancel(app)
            if (settings.auto && UpdateCore.autoCheckDue(now, settings.lastCheck, settings.firstSeen)) check(app)
        }
    }

    /** Asks GitHub for version.json now (Settings → "Check for updates", or the daily check). */
    suspend fun check(context: Context): CheckOutcome {
        val app = context.applicationContext
        val settings = UpdateSettings.get(app)
        withContext(Dispatchers.Main) { checking = true }
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                val c = UpdateHttp.open(UpdateConfig.MANIFEST_URL)
                try {
                    if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
                    val text = c.inputStream.use { UpdateHttp.readCapped(it, UpdateCore.MAX_MANIFEST_BYTES) }.decodeToString()
                    val manifest = UpdateCore.parse(text)
                    text to manifest
                } finally {
                    c.disconnect()
                }
            }.fold(
                onSuccess = { (text, manifest) ->
                    val found = offerFrom(manifest)
                    val result = when {
                        found != null -> CheckOutcome.Available(found)
                        UpdateCore.isNewer(manifest, currentCode()) -> CheckOutcome.NoApk
                        else -> CheckOutcome.Latest
                    }
                    val code = when (result) {
                        is CheckOutcome.Available -> UpdateSettings.AVAILABLE
                        CheckOutcome.NoApk -> UpdateSettings.NO_APK
                        else -> UpdateSettings.LATEST
                    }
                    settings.recordCheck(System.currentTimeMillis(), code, manifest.versionName, text)
                    result
                },
                onFailure = {
                    val message = it.message ?: it.javaClass.simpleName
                    settings.recordCheck(System.currentTimeMillis(), UpdateSettings.FAILED, message, null)
                    CheckOutcome.Failed(message)
                },
            )
        }
        Log.i(UPDATE_LOG_TAG, "check: $outcome")
        withContext(Dispatchers.Main) {
            checking = false
            when (outcome) {
                is CheckOutcome.Available -> offer = outcome.offer
                CheckOutcome.Latest, CheckOutcome.NoApk -> offer = null
                is CheckOutcome.Failed -> Unit
            }
        }
        if (outcome is CheckOutcome.Available) UpdateDownloads.cleanup(app, outcome.offer)
        return outcome
    }

    /** Settings → "Check for updates": checks, and opens the details when there is something. */
    fun checkFromSettings(context: Context) {
        if (checking) return
        scope.launch {
            val outcome = check(context)
            if (outcome is CheckOutcome.Available) withContext(Dispatchers.Main) { showDetails = true }
        }
    }

    /** The daily job: checks, notifies and, on Wi-Fi (or when allowed on mobile data), downloads ahead. */
    suspend fun backgroundCheck(context: Context) {
        val app = context.applicationContext
        if (!UpdatePolicy.selfUpdateAllowed(app)) return
        val settings = UpdateSettings.get(app)
        val now = System.currentTimeMillis()
        settings.markFirstSeen(now)
        if (!settings.auto || !UpdateCore.autoCheckDue(now, settings.lastCheck, settings.firstSeen)) return
        val outcome = check(app)
        if (outcome !is CheckOutcome.Available || outcome.offer.code == settings.skippedCode) return
        if (!settings.wifiOnly || !UpdatePolicy.onMeteredNetwork(app)) {
            runCatching { UpdateDownloads.download(app, outcome.offer) { _, _ -> } }
                .onFailure { Log.i(UPDATE_LOG_TAG, "download ahead stopped: ${it.message}") }
        }
        UpdateNotifier.show(app, outcome.offer)
    }

    /** "Later" (the details or the pill's ×): no pill for this version; a later one shows again. */
    fun later(context: Context, code: Int) {
        UpdateSettings.get(context).dismiss(code)
        dismissedCode = code
        showDetails = false
    }

    fun skip(context: Context, code: Int) {
        UpdateSettings.get(context).skip(code)
        skippedCode = code
        showDetails = false
        UpdateNotifier.cancel(context)
    }

    fun cancel() {
        if (work?.isActive == true) Diagnostics.event("Güncelleme: kişi durdurdu")
        work?.cancel()
        work = null
        phase = UpdatePhase.Idle
    }

    /**
     * Downloads, verifies and installs [offer]. Started from the home screen, where no document
     * is open; the open documents' recovery copies are written first all the same.
     */
    fun update(context: Context, offer: UpdateOffer, allowMetered: Boolean) {
        val app = context.applicationContext
        if (work?.isActive == true) return
        problem = null
        val settings = UpdateSettings.get(app)
        rememberWhatsNew(settings, offer)
        if (!UpdateInstaller.canInstall(app)) {
            // Goes on by itself when the person comes back with it allowed (resumeAfterPermission).
            settings.markPendingInstall(System.currentTimeMillis(), offer.code)
            Diagnostics.event("Güncelleme: \"Bilinmeyen uygulamaları yükle\" izni yok, ayar bekleniyor")
            problem = UpdateProblem.NeedsInstallPermission
            return
        }
        settings.clearPendingInstall()
        val ready = UpdateDownloads.readyFile(app, offer)
        if (ready == null && settings.wifiOnly && !allowMetered && UpdatePolicy.onMeteredNetwork(app)) {
            problem = UpdateProblem.Metered
            return
        }
        UpdateNotifier.cancel(app)
        // This phone refused the installer session before (Samsung: "Self update is blocked by
        // unknown source package"): the verified file goes straight to Android's own installer.
        val viaSystemInstaller = preferSystemInstaller(settings)
        work = scope.launch {
            val result = runCatching {
                val file = ready ?: run {
                    withContext(Dispatchers.Main) { phase = UpdatePhase.Downloading(0, offer.apk.size) }
                    var shown = -1L
                    UpdateDownloads.download(app, offer, cancelled = { !isActive }) { done, total ->
                        // About two hundred steps, not one per buffer.
                        val step = done * 200 / total.coerceAtLeast(1)
                        if (step != shown) {
                            shown = step
                            scope.launch(Dispatchers.Main) { if (phase is UpdatePhase.Downloading) phase = UpdatePhase.Downloading(done, total) }
                        }
                    }
                }
                ensureActive()
                withContext(Dispatchers.Main) { phase = UpdatePhase.Installing }
                // Android ends the app to replace it: every document with unsaved edits gets its
                // recovery copy first, and the update waits for them. If they are not written in
                // time (a busy engine), nothing is installed; the person can try again or save
                // first. The reopened app then offers the copies as after any ending.
                if (!RecoveryHub.copyAllAndWait(RECOVERY_BEFORE_INSTALL_MS)) throw RecoveryNotReadyException()
                if (UpdateInstaller.signatureDiffers(app, file)) throw SignatureMismatchException()
                if (viaSystemInstaller) {
                    // A kept download was checked only by its size so far; the session would hash
                    // it on the way, the system installer does not.
                    if (!UpdateCore.verify(file, offer.apk)) {
                        file.delete()
                        throw HashMismatchException()
                    }
                    val opened = withContext(Dispatchers.Main) {
                        UpdateInstaller.openInSystemInstaller(screenContext(app), file, offer.code).also {
                            Diagnostics.event("Güncelleme: sistem yükleyicisi " + if (it) "açıldı" else "açılamadı")
                            if (it) phase = UpdatePhase.Idle
                        }
                    }
                    if (!opened) throw InstallException(app.getString(R.string.update_system_installer_missing))
                } else {
                    UpdateInstaller.install(app, file, offer.apk, offer.code)
                }
            }
            withContext(Dispatchers.Main) {
                val failure = result.exceptionOrNull()
                if (failure is kotlinx.coroutines.CancellationException) {
                    phase = UpdatePhase.Idle
                    return@withContext
                }
                if (failure != null) {
                    phase = UpdatePhase.Idle
                    problem = when (failure) {
                        is HashMismatchException -> UpdateProblem.HashMismatch
                        is SignatureMismatchException -> UpdateProblem.SignatureMismatch
                        is RecoveryNotReadyException -> UpdateProblem.RecoveryNotReady
                        is InstallException -> UpdateProblem.InstallFailed(failure.message.orEmpty())
                        else -> UpdateProblem.DownloadFailed(failure.message ?: failure.javaClass.simpleName)
                    }
                    Log.i(UPDATE_LOG_TAG, "update stopped: $problem")
                    // So a report also says why an update ended before the installer opened.
                    Diagnostics.event("Güncelleme: kurulumdan önce durdu · ${failure.javaClass.simpleName}: ${failure.message.orEmpty().take(200)}")
                }
                // On success the installer takes over: the system asks to confirm, then replaces the app.
            }
        }
    }

    /**
     * Keeps what [offer] brings to this build, as the update sheet lists it, for the new
     * version's "What's new" (a few kilobytes at most).
     */
    private fun rememberWhatsNew(settings: UpdateSettings, offer: UpdateOffer) {
        val brought = UpdateCore.changesSince(offer.manifest.changes, BuildConfig.BUILT_AT).changes
        if (brought.isNotEmpty()) settings.saveWhatsNew(offer.code, UpdateCore.encodeChanges(brought))
    }

    /**
     * Whether this update skips the installer session ([UpdateCore.preferSystemInstaller]). A
     * remembered refusal that no longer applies (a system update, an older build) is forgotten.
     * Each decision goes into the event log.
     */
    private fun preferSystemInstaller(settings: UpdateSettings): Boolean {
        val blockedCode = settings.selfUpdateBlockedCode
        if (blockedCode <= 0L) return false
        val prefer = UpdateCore.preferSystemInstaller(blockedCode, settings.selfUpdateBlockedFingerprint, currentCode(), Build.FINGERPRINT.orEmpty())
        if (prefer) {
            Diagnostics.event("Güncelleme: bu telefon kendini güncellemeyi engelliyor, doğrudan sistem yükleyicisi kullanılıyor")
        } else {
            settings.clearSelfUpdateBlocked()
            Diagnostics.event("Güncelleme: sistem ya da sürüm değişti, kurulum oturumu yeniden denenecek")
        }
        return prefer
    }

    /** The app's screen when it is on show (the system installer opens in its task), else [fallback]. */
    private fun screenContext(fallback: Context): Context =
        (Diagnostics.current?.get() as? MainActivity)?.takeUnless { it.isFinishing || it.isDestroyed } ?: fallback

    /** The installer's answer (UpdateInstallReceiver), on the main thread. */
    internal fun installStatus(context: Context, status: Int, message: String?) {
        Log.i(UPDATE_LOG_TAG, "install status $status: $message")
        // Every answer goes into the event log of Settings › Measurements, so a report says why
        // an installation did not happen (the installer's own words; nothing about the person).
        Diagnostics.event("Güncelleme: kurulum durumu ${UpdateCore.installStatusName(status)}" + (message?.let { " · ${it.take(200)}" } ?: ""))
        // Whatever stopped the installation, the app must not reopen itself later.
        if (status != PackageInstaller.STATUS_SUCCESS) UpdateSettings.get(context).clearRelaunch()
        phase = UpdatePhase.Idle
        if (status != PackageInstaller.STATUS_SUCCESS && UpdateCore.isSelfUpdateBlocked(message)) {
            // The phone refuses this app updating itself, but not Android's own installer: from
            // now on updates go there directly, and this one goes on there at once (the recovery
            // copies and the relaunch marker are written again on that path).
            UpdateSettings.get(context).markSelfUpdateBlocked(currentCode(), Build.FINGERPRINT.orEmpty())
            Diagnostics.event("Güncelleme: kendini güncelleme engellendi, sonraki güncellemeler doğrudan sistem yükleyicisiyle yapılacak")
            val current = offer
            if (current != null) {
                Diagnostics.event("Güncelleme: sistem yükleyicisi kendiliğinden açılıyor")
                installWithSystemInstaller(screenContext(context.applicationContext), current)
                return
            }
        }
        when (UpdateCore.installVerdict(status, message)) {
            // Normally heard by the new version's process, after Android replaced the app.
            UpdateCore.InstallVerdict.SUCCESS -> {
                UpdateRelaunch.onReplaced(context, fromSystemBroadcast = false)
                UpdateDownloads.cleanup(context, null)
            }
            UpdateCore.InstallVerdict.PENDING_USER_ACTION -> Unit
            // Not silent any more: a flash of Android's window and nothing else is what people
            // saw when the confirmation closed by itself (or was blocked) without a word.
            UpdateCore.InstallVerdict.ABORTED -> problem = UpdateProblem.InstallAborted
            UpdateCore.InstallVerdict.AUTO_BLOCKER -> problem = UpdateProblem.AutoBlocker
            UpdateCore.InstallVerdict.BLOCKED -> problem = UpdateProblem.InstallBlocked(message ?: UpdateCore.installStatusName(status))
            UpdateCore.InstallVerdict.SIGNATURE -> problem = UpdateProblem.SignatureMismatch
            UpdateCore.InstallVerdict.FAILED -> problem = UpdateProblem.InstallFailed(message ?: UpdateCore.installStatusName(status))
        }
    }

    /**
     * Back on screen (MainActivity.onResume, and the first start): an update that waited for
     * "Install unknown apps" goes on once the person has allowed it, using the kept download.
     */
    fun resumeAfterPermission(context: Context) {
        if (!BuildConfig.SELF_UPDATE) return
        val app = context.applicationContext
        val settings = UpdateSettings.get(app)
        val at = settings.pendingInstallAt
        if (at == 0L) return
        val current = offer
        val now = System.currentTimeMillis()
        val canInstall = UpdateInstaller.canInstall(app)
        if (UpdateCore.resumeInstallDue(now, at, settings.pendingInstallCode, current?.code, canInstall) && current != null) {
            settings.clearPendingInstall()
            Diagnostics.event("Güncelleme: izin verildi, kuruluma devam ediliyor")
            if (problem == UpdateProblem.NeedsInstallPermission) problem = null
            update(app, current, allowMetered = false)
        } else if (now < at || now - at > UpdateCore.RELAUNCH_WINDOW_MS || (current != null && current.code != settings.pendingInstallCode)) {
            settings.clearPendingInstall()
        }
    }

    /** "Close" on the permission explanation: the update no longer waits for it. */
    fun forgetPendingInstall(context: Context) = UpdateSettings.get(context).clearPendingInstall()

    /**
     * "Install with the system installer": the verified download, checked once more, handed to
     * Android's own package installer through the app's FileProvider (a content address readable
     * only by the app it is given to). For when the installer session keeps failing. Without a
     * complete download, the usual update runs (it downloads first).
     */
    fun installWithSystemInstaller(context: Context, offer: UpdateOffer) {
        if (!BuildConfig.SELF_UPDATE) return
        val app = context.applicationContext
        problem = null
        rememberWhatsNew(UpdateSettings.get(app), offer)
        if (!UpdateInstaller.canInstall(app)) {
            UpdateSettings.get(app).markPendingInstall(System.currentTimeMillis(), offer.code)
            problem = UpdateProblem.NeedsInstallPermission
            return
        }
        scope.launch {
            val file = UpdateDownloads.readyFile(app, offer)?.takeIf { UpdateCore.verify(it, offer.apk) }
            withContext(Dispatchers.Main) {
                if (file == null) {
                    Diagnostics.event("Güncelleme: sistem yükleyicisi için hazır dosya yok, indiriliyor")
                    update(context, offer, allowMetered = false)
                    return@withContext
                }
                // As in update(): Android ends the app to replace it, so unsaved work is copied first.
                if (!RecoveryHub.copyAllAndWait(RECOVERY_BEFORE_INSTALL_MS)) {
                    problem = UpdateProblem.RecoveryNotReady
                    return@withContext
                }
                val started = UpdateInstaller.openInSystemInstaller(context, file, offer.code)
                Diagnostics.event("Güncelleme: sistem yükleyicisi " + if (started) "açıldı" else "açılamadı")
                if (!started) problem = UpdateProblem.InstallFailed(context.getString(R.string.update_system_installer_missing))
            }
        }
    }
}

internal class HashMismatchException : IOException("hash mismatch")
internal class SignatureMismatchException : IOException("signature mismatch")
internal class RecoveryNotReadyException : IOException("recovery copies not written in time")
internal class InstallException(message: String) : IOException(message)

/** How long installing waits for the open documents' recovery copies. */
private const val RECOVERY_BEFORE_INSTALL_MS = 5_000L

/** Downloads in the app's cache (`cache/updates`), resumed where they stopped, always verified. */
internal object UpdateDownloads {
    private fun dir(context: Context) = File(context.cacheDir, "updates").apply { mkdirs() }

    /** The verified download of [offer], if it is already complete. */
    fun readyFile(context: Context, offer: UpdateOffer): File? =
        File(dir(context), UpdateCore.downloadName(offer.code, offer.apk)).takeIf { it.isFile && it.length() == offer.apk.size }

    /**
     * Downloads [offer]'s APK (continuing a part left by an earlier try) and checks its size and
     * SHA-256 against version.json. A file that does not match is deleted, never installed.
     */
    fun download(
        context: Context,
        offer: UpdateOffer,
        cancelled: () -> Boolean = { Thread.currentThread().isInterrupted },
        progress: (Long, Long) -> Unit,
    ): File {
        val apk = offer.apk
        val done = File(dir(context), UpdateCore.downloadName(offer.code, apk))
        if (done.isFile && UpdateCore.verify(done, apk)) return done
        done.delete()
        val part = File(done.parentFile, done.name + ".part")
        if (part.length() > apk.size) part.delete()
        var have = part.length()
        if (have < apk.size) {
            val c = UpdateHttp.open(UpdateConfig.DOWNLOAD_BASE + apk.file, have)
            try {
                val append = when (c.responseCode) {
                    206 -> c.getHeaderField("Content-Range")?.startsWith("bytes $have-") == true
                    200 -> false
                    else -> {
                        if (c.responseCode == 416) part.delete()
                        throw IOException("HTTP ${c.responseCode}")
                    }
                }
                if (c.responseCode == 206 && !append) {
                    part.delete()
                    throw IOException("unexpected range")
                }
                if (!append) have = 0L
                val buffer = ByteArray(64 * 1024)
                FileOutputStream(part, append).use { out ->
                    c.inputStream.use { input ->
                        while (true) {
                            if (cancelled()) throw IOException("cancelled")
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (have + n > apk.size) {
                                part.delete()
                                throw HashMismatchException()
                            }
                            out.write(buffer, 0, n)
                            have += n
                            progress(have, apk.size)
                        }
                    }
                }
            } finally {
                c.disconnect()
            }
        }
        if (!part.renameTo(done)) throw IOException("could not finish the download")
        if (!UpdateCore.verify(done, apk)) {
            done.delete()
            Log.w(UPDATE_LOG_TAG, "download did not match version.json: deleted")
            throw HashMismatchException()
        }
        Log.i(UPDATE_LOG_TAG, "downloaded and verified: ${apk.file} (${apk.size} bytes)")
        return done
    }

    /** Deletes downloads of builds that are installed or older, and of any build but [keep]. */
    fun cleanup(context: Context, keep: UpdateOffer?) {
        val current = BuildConfig.VERSION_CODE
        val keepName = keep?.let { UpdateCore.downloadName(it.code, it.apk) }
        dir(context).listFiles()?.forEach { f ->
            val code = UpdateCore.downloadCode(f.name)
            val kept = keepName != null && (f.name == keepName || f.name == "$keepName.part")
            if (code == null || code <= current || !kept) f.delete()
        }
    }
}

/** Hands a verified APK to Android's package installer (Android asks the person to confirm). */
internal object UpdateInstaller {
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Settings → "Install unknown apps" for this app. */
    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /**
     * Whether [file] is signed with a key the installed app does not have (Android would refuse
     * it). False when it matches or cannot be told (before Android 9 the installer says so).
     */
    fun signatureDiffers(context: Context, file: File): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val pm = context.packageManager
        return runCatching {
            val archive = pm.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
            if (archive.packageName != context.packageName) return true
            val info = archive.signingInfo ?: return false
            val signers = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            val list = signers ?: return false
            if (list.isEmpty()) return false
            list.none { pm.hasSigningCertificate(context.packageName, it.toByteArray(), PackageManager.CERT_INPUT_RAW_X509) }
        }.getOrDefault(false)
    }

    /**
     * Opens the verified [file] in Android's own package installer (ACTION_VIEW of a content
     * address from the app's FileProvider, `cache/updates`, readable only by the installer it is
     * granted to). Whether an installer was found and started.
     */
    fun openInSystemInstaller(context: Context, file: File, offerCode: Int): Boolean {
        val uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", file) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Started by the person from inside the app: the new version may reopen it (UpdateRelaunch).
        UpdateSettings.get(context).markRelaunch(System.currentTimeMillis(), offerCode)
        return runCatching { context.startActivity(intent) }.fold(
            onSuccess = { true },
            onFailure = {
                UpdateSettings.get(context).clearRelaunch()
                false
            },
        )
    }

    /**
     * Writes [file] into an installer session, hashing it on the way: if what goes in is not the
     * APK version.json names, the session is abandoned and the file deleted.
     */
    fun install(context: Context, file: File, apk: UpdateApk, offerCode: Int) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        var committed = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            session.openWrite("base.apk", 0, apk.size).use { out ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
                session.fsync(out)
            }
            if (UpdateCore.hex(digest.digest()) != apk.sha256) {
                file.delete()
                throw HashMismatchException()
            }
            val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(UpdateConfig.ACTION_INSTALL_STATUS)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(context, id, intent, flags)
            // Lets the replaced app reopen itself (UpdateRelaunch); only this in-app path writes it.
            UpdateSettings.get(context).markRelaunch(System.currentTimeMillis(), offerCode)
            session.commit(pending.intentSender)
            committed = true
            Log.i(UPDATE_LOG_TAG, "installer session $id committed")
        } finally {
            if (!committed) {
                runCatching { session.abandon() }
                UpdateSettings.get(context).clearRelaunch()
            }
            session.close()
        }
    }
}

/** Starting Android's confirmation screen ("Do you want to update this app?"). */
internal object UpdateConfirm {
    /**
     * Opens [confirm] from the app's own screen when it is on show (MainActivity's launcher, so
     * the window belongs to the app's task and its result comes back); otherwise, as before,
     * from the receiver with a new task. A direct start from the receiver has no
     * background-start exemption of its own (ActivityOptions' PendingIntent opt-ins do not apply
     * to it), so while the app is not on screen Android 10+ may refuse it; the person then
     * starts the update again from the app. Each way is written into the event log.
     */
    fun launch(context: Context, confirm: Intent) {
        val activity = Diagnostics.current?.get() as? MainActivity
        if (activity != null && activity.launchInstallConfirm(confirm)) {
            Diagnostics.event("Güncelleme: onay penceresi uygulamanın ekranından açıldı")
            return
        }
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(confirm) }
            .onSuccess { Diagnostics.event("Güncelleme: onay penceresi alıcıdan açıldı (uygulama ekranda değil)") }
            .onFailure {
                Diagnostics.event("Güncelleme: onay penceresi açılamadı (${it.javaClass.simpleName})")
                UpdateController.installStatus(context, PackageInstaller.STATUS_FAILURE, it.message)
            }
    }
}

/** The installer's status, and the notification's "Later" and "Skip this version". */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            UpdateConfig.ACTION_SKIP -> UpdateController.skip(context, intent.getIntExtra(UpdateConfig.EXTRA_CODE, 0))
            UpdateConfig.ACTION_LATER -> UpdateNotifier.cancel(context)
            UpdateConfig.ACTION_INSTALL_STATUS -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    // Android's own "Do you want to update this app?" screen.
                    Diagnostics.event("Güncelleme: kurulum durumu PENDING_USER_ACTION (onay isteniyor)")
                    val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                    if (confirm != null) {
                        UpdateConfirm.launch(context, confirm)
                    } else {
                        UpdateController.installStatus(context, PackageInstaller.STATUS_FAILURE, "no confirmation screen")
                    }
                } else {
                    UpdateController.installStatus(context, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                }
            }
        }
    }
}

/** "New version ready: dev.NNN", with Update / Later / Skip this version. */
internal object UpdateNotifier {
    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(UpdateConfig.NOTIFICATION_ID)
    }

    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, offer: UpdateOffer) {
        if (!UpdateSettings.get(context).notify) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(UpdateConfig.CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(UpdateConfig.EXTRA_SHOW_UPDATE, true)
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = PendingIntent.getActivity(context, 1, open, immutable)
        fun action(action: String, request: Int) = PendingIntent.getBroadcast(
            context,
            request,
            Intent(context, UpdateInstallReceiver::class.java).setAction(action).putExtra(UpdateConfig.EXTRA_CODE, offer.code),
            immutable,
        )
        val notes = UpdateCore.notes(offer.manifest, context.resources.configuration.locales[0].language)
        val notification = NotificationCompat.Builder(context, UpdateConfig.CHANNEL)
            .setSmallIcon(R.drawable.ic_bado_mark)
            .setContentTitle(context.getString(R.string.update_ready_title, offer.shortName))
            .setContentText(context.getString(R.string.update_ready_body))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notes ?: context.getString(R.string.update_ready_body)))
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.update_now), openIntent)
            .addAction(0, context.getString(R.string.update_later), action(UpdateConfig.ACTION_LATER, 2))
            .addAction(0, context.getString(R.string.update_skip), action(UpdateConfig.ACTION_SKIP, 3))
            .build()
        runCatching { manager.notify(UpdateConfig.NOTIFICATION_ID, notification) }
    }
}

/**
 * The daily check while the app is not open: a JobScheduler job that runs only with a network
 * (no WorkManager dependency). It is not kept over a restart of the phone (that needs another
 * permission); the next start of the app schedules it again.
 */
class UpdateJobService : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        val thread = Thread {
            runCatching { kotlinx.coroutines.runBlocking { UpdateController.backgroundCheck(app) } }
                .onFailure { Log.i(UPDATE_LOG_TAG, "background check failed: ${it.message}") }
            jobFinished(params, false)
        }
        worker = thread
        thread.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return false
    }
}

internal object UpdateJob {
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(UpdateConfig.JOB_ID) != null) return
        val job = JobInfo.Builder(UpdateConfig.JOB_ID, ComponentName(context, UpdateJobService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(UpdateCore.CHECK_EVERY_MS)
            .build()
        runCatching { scheduler.schedule(job) }.onFailure { Log.i(UPDATE_LOG_TAG, "could not schedule the daily check: ${it.message}") }
    }

    fun cancel(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(UpdateConfig.JOB_ID)
    }
}
