package org.mobileofficefree.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Reopening the app after the update the person started inside it has replaced it (ADR-0007,
 * "Güncellemeden sonra yeniden açılma"). Installing over itself ends the app's process; Android
 * then sends ACTION_MY_PACKAGE_REPLACED to the new version ([UpdateRelaunchReceiver]).
 *
 * Only when the relaunch marker says so: [UpdateSettings.markRelaunch] is written just before
 * the installer session is committed, for that exact target version, and counts for
 * [UpdateCore.RELAUNCH_WINDOW_MS]. An update from Google Play, a file manager or adb writes no
 * marker, so it never reopens the app. A Play build (`-Pmo.selfUpdate=false`) has neither the
 * receiver (src/selfUpdate/AndroidManifest.xml) nor a way to write the marker.
 *
 * What to expect, honestly:
 * - Android 8–9 (API 26–28): no background-activity-start limits; the receiver opens the app.
 * - Android 10 and later (API 29+), including Samsung One UI 7–9 (Android 15–17): Android blocks
 *   activity starts from the background. A manifest receiver of a freshly started process has no
 *   exemption (no visible window, no recent activity; the update finished the old activities),
 *   and the installer's status broadcast is not a documented exemption either (recent AOSP
 *   versions send it with background activity starts explicitly denied). The creator/sender
 *   opt-ins of ActivityOptions (API 34/35) only pass on privileges the app has, and here it has
 *   none. So the direct start is still tried (it is harmless, and some builds allow it), but the
 *   way back that works is a notification, "BadoOffice güncellendi — açmak için dokunun",
 *   posted first and only when the person turned update notifications on (and Android 13+ lets
 *   the app post them). [MainActivity] removes it when it opens. With notifications off, the app
 *   is opened from the launcher as usual, and the one-time "Updated" pill shows there.
 *   No SYSTEM_ALERT_WINDOW, full-screen-intent or exact-alarm permission is used for this.
 */
internal object UpdateRelaunch {
    const val NOTIFICATION_ID = 7003
    private val lock = Any()

    /**
     * Takes the relaunch marker. True when the app has just been replaced by the very update the
     * person started in it, within the window; the marker is then cleared and the one-time
     * "Updated" pill set. [replaced]: called because the package was replaced (any marker that
     * does not fit is cleared); otherwise from a normal start, where an update still waiting for
     * Android's confirmation keeps its marker until it is stale.
     */
    fun consume(context: Context, replaced: Boolean): Boolean {
        if (!BuildConfig.SELF_UPDATE) return false
        val settings = UpdateSettings.get(context)
        synchronized(lock) {
            val at = settings.relaunchAt
            val code = settings.relaunchCode
            if (at == 0L && code == 0) return false
            val now = System.currentTimeMillis()
            val installed = BuildConfig.VERSION_CODE.toLong()
            val fresh = UpdateCore.relaunchMarkerFresh(now, at, code, installed)
            val stale = !UpdateCore.relaunchMarkerFresh(now, at, code, code.toLong())
            if (fresh || replaced || stale || installed >= code) settings.clearRelaunch()
            if (fresh) settings.markUpdated(code)
            return fresh
        }
    }

    /**
     * The package was replaced ([fromSystemBroadcast]: ACTION_MY_PACKAGE_REPLACED) or the
     * installer reported success (normally heard by the new version's process; the marker is
     * then only taken if this process already runs the target version). Whichever comes first
     * reopens the app; the other finds no marker.
     */
    fun onReplaced(context: Context, fromSystemBroadcast: Boolean) {
        val app = context.applicationContext
        if (!consume(app, replaced = fromSystemBroadcast)) return
        Log.i(UPDATE_LOG_TAG, "replaced by the in-app update: reopening")
        // From Android 10 on a background start is normally blocked, so the notice goes first.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) showNotice(app)
        val open = Intent(app, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        runCatching { app.startActivity(open) }
            .onFailure { Log.i(UPDATE_LOG_TAG, "could not reopen: ${it.message}") }
    }

    /** "BadoOffice güncellendi — açmak için dokunun", only with update notifications on. */
    private fun showNotice(context: Context) {
        if (!UpdateSettings.get(context).notify || !UpdateNotifier.allowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(UpdateConfig.CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val pending = PendingIntent.getActivity(context, 4, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, UpdateConfig.CHANNEL)
            .setSmallIcon(R.drawable.ic_bado_mark)
            .setContentTitle(context.getString(R.string.update_relaunch_title, UpdateCore.shortName(BuildConfig.VERSION_NAME)))
            .setContentText(context.getString(R.string.update_relaunch_body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    /** The app is open: the "updated, tap to open" notice is no longer needed. */
    fun cancelNotice(context: Context) {
        if (!BuildConfig.SELF_UPDATE) return
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }
}

/**
 * ACTION_MY_PACKAGE_REPLACED: Android sends it only to the app that was replaced (a protected
 * broadcast from the system, so the receiver needs no export). Declared only in
 * src/selfUpdate/AndroidManifest.xml; does nothing without a fresh relaunch marker.
 */
class UpdateRelaunchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        UpdateRelaunch.onReplaced(context, fromSystemBroadcast = true)
    }
}
