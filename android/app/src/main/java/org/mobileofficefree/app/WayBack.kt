package org.mobileofficefree.app

import android.app.Activity
import android.content.Intent

/** Where the person goes when a document another app brought here is closed. */
internal enum class WayBack {
    /** To this app's home screen: nobody is waiting under it. */
    HOME,

    /** To the screen it was opened from: under this one, or in the app that was in front before. */
    FINISH,

    /** To the app it came from, with this app's own earlier screens put behind it. */
    TASK_BACK,
}

/**
 * The way back for a document opened by the app [referrer] (null when Android does not say).
 * [newTask]: it was given a task of [own]'s, instead of a place in the other app's. [root]:
 * nothing lies under this screen in its task.
 */
internal fun wayBack(referrer: String?, own: String, newTask: Boolean, root: Boolean): WayBack {
    // This app's own "Open", a command line (the tests), or nobody known: only what lies under it counts.
    val another = referrer != null && referrer != own && referrer != "com.android.shell"
    return when {
        root -> if (another) WayBack.FINISH else WayBack.HOME
        newTask && another -> WayBack.TASK_BACK
        else -> WayBack.FINISH
    }
}

internal val Activity.wayBack: WayBack
    get() = wayBack(
        referrer = runCatching { referrer?.takeIf { it.scheme == "android-app" }?.host }.getOrNull(),
        own = packageName,
        newTask = intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0,
        root = isTaskRoot,
    )

/** Leaves for where [way] says; nothing for [WayBack.HOME]. */
internal fun Activity.goBack(way: WayBack) {
    if (way == WayBack.HOME) return
    if (way == WayBack.TASK_BACK) moveTaskToBack(true)
    finish()
}
