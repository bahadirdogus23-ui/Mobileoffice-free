package org.mobileofficefree.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle

class MainActivity : ComponentActivity() {
    private val home: HomeViewModel by viewModels()
    private val sheet: SheetViewModel by viewModels()
    private val word: WordViewModel by viewModels()
    private val pdf: PdfViewModel by viewModels()
    private val slides: SlidesViewModel by viewModels()
    private val cad: CadViewModel by viewModels()
    private val tiff: TiffViewModel by viewModels()
    private val image: ImageViewModel by viewModels()
    private val text: TextViewModel by viewModels()
    private val archive: ArchiveViewModel by viewModels()
    private val invoice: InvoiceViewModel by viewModels()

    /** One lock for the process: turning the phone or recreating the screen does not lock again. */
    private val lock get() = processLock

    /** The system's confirm-credential screen reports here. */
    private val confirmCredential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) lock.unlocked()
    }

    /**
     * Android's "Do you want to update this app?" screen, started from this activity (not from a
     * receiver's application context), so it lives in the app's task; the result is only logged:
     * the installer's own status (UpdateInstallReceiver) says what happened.
     */
    private val installConfirm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        Diagnostics.event("Güncelleme: onay penceresi kapandı (sonuç ${it.resultCode})")
    }

    /** Starts [confirm] from this screen if it is on show; false otherwise (the caller falls back). */
    fun launchInstallConfirm(confirm: Intent): Boolean {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
        // A new-task flag would cancel the result at once; the screen joins this task instead.
        confirm.flags = confirm.flags and Intent.FLAG_ACTIVITY_NEW_TASK.inv()
        return runCatching { installConfirm.launch(confirm) }.isSuccess
    }

    /** A file handed over by "Open with"; AppRoot routes it by type, then clears it. */
    private var openRequest by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        val privacy = PrivacySettings.get(this)
        lock.returning(privacy.lockApp)
        setContent {
            // No screenshots or recent-apps preview while "block screenshots" or the lock is on.
            val secure = privacy.blockScreenshots || privacy.lockApp
            DisposableEffect(secure) {
                if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose { }
            }
            MobileOfficeTheme {
                if (privacy.lockApp && lock.locked) {
                    LockScreen(onUnlock = ::askToUnlock)
                    LaunchedEffect(Unit) { askToUnlock() }
                } else {
                    AppRoot(home, sheet, word, pdf, slides, cad, tiff, image, text, archive, invoice, openRequest, onOpenHandled = { openRequest = null })
                }
            }
        }
    }

    private fun askToUnlock() {
        lock.ask(this, getString(R.string.lock_title), confirmCredential::launch)
    }

    override fun onStop() {
        super.onStop()
        lock.leaving()
        // Leaving the screen: Android may end the app now, so unsaved edits are copied at once.
        RecoveryHub.copyAll()
    }

    override fun onStart() {
        super.onStart()
        lock.returning(PrivacySettings.get(this).lockApp)
        // Open again after an update: "BadoOffice güncellendi — açmak için dokunun" has done its job.
        UpdateRelaunch.cancelNotice(this)
    }

    override fun onResume() {
        super.onResume()
        // Back from Settings › "Install unknown apps": the update that waited for it goes on.
        UpdateController.resumeAfterPermission(this)
    }

    /** Set while a viewer turns pages with the volume keys; called with +1 (next) or -1 (previous). */
    var volumeKeyHandler: ((Int) -> Unit)? = null

    /** The open document's answer to keyboard shortcuts (a tablet or phone keyboard); true when handled. */
    var shortcutHandler: ((Shortcut) -> Boolean)? = null

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val shortcut = when {
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_S -> Shortcut.SAVE
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_F -> Shortcut.FIND
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_Z && event.isShiftPressed -> Shortcut.REDO
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_Z -> Shortcut.UNDO
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_Y -> Shortcut.REDO
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_P -> Shortcut.PRINT
            keyCode == KeyEvent.KEYCODE_PAGE_DOWN -> Shortcut.NEXT_PAGE
            keyCode == KeyEvent.KEYCODE_PAGE_UP -> Shortcut.PREVIOUS_PAGE
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_MOVE_HOME -> Shortcut.FIRST_PAGE
            event.isCtrlPressed && keyCode == KeyEvent.KEYCODE_MOVE_END -> Shortcut.LAST_PAGE
            else -> null
        }
        if (shortcut != null && shortcutHandler?.invoke(shortcut) == true) return true
        val handler = volumeKeyHandler
        val step = volumeStep(keyCode)
        if (handler == null || step == 0) return super.onKeyDown(keyCode, event)
        handler(step)
        return true
    }

    // Consume the key-up too, so the volume does not change while pages turn.
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (volumeKeyHandler != null && volumeStep(keyCode) != 0) true else super.onKeyUp(keyCode, event)

    private fun volumeStep(keyCode: Int) = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_DOWN -> 1
        KeyEvent.KEYCODE_VOLUME_UP -> -1
        else -> 0
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** "Open with" / "Edit" from file managers, mail and messaging apps. */
    private fun handle(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW || intent?.action == Intent.ACTION_EDIT) {
            openRequest = intent.data
        }
        // The update notification: its details open on the home screen.
        if (intent?.getBooleanExtra(UpdateConfig.EXTRA_SHOW_UPDATE, false) == true) UpdateController.showDetails = true
        // The emulator tests turn the automatic update check off (scripts/emulator-smoke.sh);
        // only while USB debugging is on, so another app cannot do it.
        if (intent?.getBooleanExtra(UpdateConfig.EXTRA_NO_UPDATE_CHECK, false) == true && UpdatePolicy.adbEnabled(this)) {
            UpdateSettings.get(this).updateAuto(false)
            UpdateJob.cancel(this)
        }
    }
}

private val processLock = AppLock()

/** Shown instead of everything else while the app is locked. */
@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            BadoTile(BadoIcons.Lock, TileTone.PRIMARY, size = 72.dp)
            Text(stringResource(R.string.lock_body), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onUnlock) { Text(stringResource(R.string.lock_unlock)) }
        }
    }
}

/** Keyboard shortcuts the open document can answer (Ctrl+S, Ctrl+F, Ctrl+Z/Y, Ctrl+P, Page Up/Down…). */
enum class Shortcut { SAVE, FIND, UNDO, REDO, PRINT, NEXT_PAGE, PREVIOUS_PAGE, FIRST_PAGE, LAST_PAGE }
