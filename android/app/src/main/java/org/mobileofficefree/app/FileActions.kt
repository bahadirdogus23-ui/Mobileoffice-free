package org.mobileofficefree.app

import android.app.Activity
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.view.View
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A file on the home list, as the file actions need it. */
data class FileTarget(val uri: Uri, val name: String, val kind: DocumentKind, val size: Long, val date: Long)

/** What a file action changed, for the home list to follow. */
sealed interface FileChange {
    data class Renamed(val old: Uri, val new: Uri, val name: String) : FileChange
    data class Deleted(val uris: List<Uri>) : FileChange
    data object Added : FileChange
    /** Taken out of the trash (MediaStore addresses, as the trash lists them). */
    data class Restored(val uris: List<Uri>) : FileChange
    /** Deleted for good from the trash. */
    data class Purged(val uris: List<Uri>) : FileChange
}

/** The delete confirmation: each file and how it would go (to the trash, for good, or not from here). */
class DeletePlan(val items: List<Pair<FileTarget, DeleteWay>>)

/** The confirmation for deleting [items] from the trash for good; [all]: "Empty trash". */
class PurgePlan(val items: List<TrashedFile>, val all: Boolean)

/**
 * Rename, copy, delete (with "Undo"), the trash (restore, delete for good), details, "Open with" and sharing for the home list's files: the dialogs,
 * the system's questions (write, trash and delete confirmations, the "Save" picker for a copy that
 * cannot go next to its file), and the bookkeeping afterwards (recent files, recovery copies). The
 * file work itself is in [FileOps] and [FileTrash], always off the main thread.
 */
@Stable
class FileActions internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val changed: (FileChange) -> Unit,
) {
    var renaming by mutableStateOf<FileTarget?>(null)
        private set
    var renameError by mutableStateOf<String?>(null)
        private set
    var deleting by mutableStateOf<DeletePlan?>(null)
        private set
    /** Files the trash would not take: deleting them for good needs a second "yes". */
    var permanentAfterTrash by mutableStateOf<List<FileTarget>?>(null)
        private set
    var showing by mutableStateOf<Pair<FileTarget, FileDetails?>?>(null)
        private set
    /** A file action is running (the list shows a thin progress bar; dialogs disable their buttons). */
    var busy by mutableStateOf(false)
        private set
    /** Deleting from the trash for good: asked first. */
    var purging by mutableStateOf<PurgePlan?>(null)
        private set
    /** "Open folder" found no file manager to open it: the folder's path, shown to be copied. */
    var folderNotOpened by mutableStateOf<String?>(null)
        private set

    /** The home screen's snackbar: what a delete did, with "Undo" while the files are in the trash. */
    val snackbar = SnackbarHostState()

    internal var consentLauncher: ActivityResultLauncher<IntentSenderRequest>? = null
    internal var placeLauncher: ActivityResultLauncher<CreateFile.Request>? = null
    private var consentWait: CompletableDeferred<Boolean>? = null
    private var placeWait: CompletableDeferred<Uri?>? = null

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    internal fun consentAnswered(ok: Boolean) {
        consentWait?.complete(ok)
        consentWait = null
    }

    internal fun placeAnswered(uri: Uri?) {
        placeWait?.complete(uri)
        placeWait = null
    }

    /** Shows the system's confirmation and waits for the answer. */
    private suspend fun askConsent(sender: IntentSender): Boolean {
        val launcher = consentLauncher ?: return false
        consentWait?.complete(false)
        val wait = CompletableDeferred<Boolean>()
        consentWait = wait
        try {
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        } catch (_: Exception) {
            consentWait = null
            return false
        }
        return wait.await()
    }

    /** Runs [op] off the main thread; when Android asks the person first, asks, then runs it again if needed. */
    private suspend fun perform(op: (consented: Boolean) -> FileOutcome): FileOutcome {
        val first = withContext(Dispatchers.IO) { op(false) }
        if (first !is FileOutcome.NeedsConsent) return first
        if (!askConsent(first.sender)) return FileOutcome.Cancelled
        first.granted?.let { return it }
        val again = withContext(Dispatchers.IO) { op(true) }
        return if (again is FileOutcome.NeedsConsent) FileOutcome.Failed(context.getString(R.string.file_no_permission)) else again
    }

    // --- Rename ------------------------------------------------------------------------------

    fun rename(target: FileTarget) {
        renameError = null
        renaming = target
    }

    fun dismissRename() {
        if (!busy) renaming = null
    }

    fun clearRenameError() {
        renameError = null
    }

    internal fun confirmRename(target: FileTarget, newName: String) {
        if (busy) return
        scope.launch {
            busy = true
            val outcome = try {
                perform { consented -> FileOps.rename(context, target.uri, target.name, newName, consented) }
            } finally {
                busy = false
            }
            when (outcome) {
                is FileOutcome.Done -> {
                    renaming = null
                    withContext(Dispatchers.IO) {
                        // Nothing may keep pointing at the old name or address.
                        RecentFiles(context).replace(target.uri, outcome.uri, outcome.name)
                        runCatching { RecoveryStore(context).move(target.uri, outcome.uri, outcome.name) }
                    }
                    FileInfo.rememberName(outcome.uri, outcome.name)
                    toast(context.getString(R.string.rename_done, outcome.name))
                    changed(FileChange.Renamed(target.uri, outcome.uri, outcome.name))
                }
                is FileOutcome.Failed -> renameError = outcome.message
                else -> Unit
            }
        }
    }

    // --- Copy --------------------------------------------------------------------------------

    fun duplicate(target: FileTarget) {
        if (busy) return
        scope.launch {
            busy = true
            var outcome = try {
                withContext(Dispatchers.IO) { FileOps.duplicate(context, target.uri, target.name, context.getString(R.string.copy_word)) }
            } finally {
                busy = false
            }
            if (outcome is FileOutcome.NeedsLocation) {
                toast(context.getString(R.string.duplicate_pick_place))
                val name = outcome.name
                val dest = askPlace(CreateFile.Request(name, outcome.mime, near = target.uri)) ?: return@launch
                outcome = if (dest == target.uri) {
                    FileOutcome.Failed(context.getString(R.string.duplicate_same_file))
                } else {
                    busy = true
                    try {
                        withContext(Dispatchers.IO) { FileOps.copyTo(context, target.uri, dest, name) }
                    } finally {
                        busy = false
                    }
                }
            }
            when (outcome) {
                is FileOutcome.Done -> {
                    toast(context.getString(R.string.duplicate_done, outcome.name))
                    changed(FileChange.Added)
                }
                is FileOutcome.Failed -> toast(context.getString(R.string.duplicate_failed, outcome.message))
                else -> Unit
            }
        }
    }

    private suspend fun askPlace(request: CreateFile.Request): Uri? {
        val launcher = placeLauncher ?: return null
        placeWait?.complete(null)
        val wait = CompletableDeferred<Uri?>()
        placeWait = wait
        try {
            launcher.launch(request)
        } catch (_: Exception) {
            placeWait = null
            return null
        }
        return wait.await()
    }

    // --- Delete ------------------------------------------------------------------------------

    /** Asks how each file would be deleted, then shows the confirmation. Nothing is deleted before the person confirms. */
    fun delete(targets: List<FileTarget>) {
        if (busy || targets.isEmpty()) return
        scope.launch {
            busy = true
            val plan = try {
                withContext(Dispatchers.IO) { targets.map { it to FileOps.deleteWay(context, it.uri) } }
            } finally {
                busy = false
            }
            deleting = DeletePlan(plan)
        }
    }

    fun dismissDelete() {
        deleting = null
        permanentAfterTrash = null
    }

    internal fun confirmDelete(plan: DeletePlan) {
        deleting = null
        if (busy) return
        scope.launch {
            busy = true
            try {
                val trash = plan.items.filter { it.second == DeleteWay.TRASH }.map { it.first }
                val permanent = plan.items.filter { it.second == DeleteWay.PERMANENT }.map { it.first }
                Log.i(FILES_LOG_TAG, "delete confirmed: ${trash.size} to the trash, ${permanent.size} for good")
                // Each trashed file with MediaStore's record of it, which "Undo" restores.
                val trashed = ArrayList<Pair<FileTarget, Uri?>>()
                var trashRefused = emptyList<FileTarget>()
                if (trash.isNotEmpty()) {
                    // With "All files access" the app moves them to the trash itself (no system dialog);
                    // Android is asked only for what that did not take.
                    val direct = withContext(Dispatchers.IO) { trash.mapNotNull { t -> FileOps.trashDirectly(context, t.uri)?.let { t to it } } }
                    trashed += direct
                    val rest = trash.filter { t -> direct.none { it.first == t } }
                    if (rest.isNotEmpty()) {
                        val records = withContext(Dispatchers.IO) { rest.map { FileOps.mediaFor(context, it.uri) } }
                        val outcome = perform { FileOps.trash(context, rest.map { it.uri }) }
                        Log.i(FILES_LOG_TAG, "trash request for ${rest.size} file(s): ${outcome.javaClass.simpleName}")
                        when (outcome) {
                            is FileOutcome.Done -> {
                                trashed += rest.zip(records)
                                withContext(Dispatchers.IO) {
                                    for ((t, r) in rest.zip(records)) {
                                        if (r != null) runCatching { FileTrash.recordTrashed(context, r, t.name, null) }
                                    }
                                }
                            }
                            is FileOutcome.Failed -> trashRefused = rest
                            else -> {
                                // The person said no to the system: nothing else is deleted either.
                                finish(trashed, emptyList())
                                return@launch
                            }
                        }
                    }
                }
                val deleted = deleteForGood(permanent)
                finish(trashed, deleted)
                if (trashRefused.isNotEmpty()) {
                    // Nothing is deleted for good without the app's own second "yes".
                    Log.i(FILES_LOG_TAG, "trash refused for ${trashRefused.size} file(s): asking about deleting them for good")
                    permanentAfterTrash = trashRefused
                }
            } finally {
                busy = false
            }
        }
    }

    /** The second "yes" for files the trash would not take. */
    internal fun confirmPermanent(targets: List<FileTarget>) {
        permanentAfterTrash = null
        if (busy) return
        scope.launch {
            busy = true
            try {
                finish(emptyList(), deleteForGood(targets))
            } finally {
                busy = false
            }
        }
    }

    private suspend fun deleteForGood(targets: List<FileTarget>): List<FileTarget> {
        val deleted = ArrayList<FileTarget>()
        for (t in targets) {
            when (val o = perform { consented -> FileOps.deletePermanently(context, t.uri, consented) }) {
                is FileOutcome.Done -> deleted += t
                is FileOutcome.Failed -> toast(context.getString(R.string.delete_failed, t.name, o.message))
                is FileOutcome.Cancelled -> break
                else -> Unit
            }
        }
        return deleted
    }

    private suspend fun finish(trashed: List<Pair<FileTarget, Uri?>>, deleted: List<FileTarget>) {
        val gone = trashed.map { it.first } + deleted
        if (gone.isEmpty()) return
        withContext(Dispatchers.IO) {
            val recents = RecentFiles(context)
            val recovery = RecoveryStore(context)
            for (t in gone) {
                recents.forget(t.uri)
                runCatching { recovery.clear(t.uri) }
            }
        }
        val res = context.resources
        val message = when {
            gone.size == 1 && trashed.size == 1 -> res.getString(R.string.delete_done_trash, gone[0].name)
            gone.size == 1 -> res.getString(R.string.delete_done, gone[0].name)
            deleted.isEmpty() -> res.getQuantityString(R.plurals.delete_many_done_trash, gone.size, gone.size)
            else -> res.getQuantityString(R.plurals.delete_many_done, gone.size, gone.size)
        }
        changed(FileChange.Deleted(gone.map { it.uri }))
        // "Undo" takes back what went to the trash (what was deleted for good cannot come back).
        val restorable = trashed.mapNotNull { it.second }
        Log.i(FILES_LOG_TAG, "delete done: ${trashed.size} to the trash (${restorable.size} restorable), ${deleted.size} for good")
        notify(message, restorable.ifEmpty { null })
    }

    /** Shows [message] in the snackbar; with [undo], its "Undo" restores those trashed files. */
    private fun notify(message: String, undo: List<Uri>?) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message = message,
                actionLabel = if (undo != null) context.getString(R.string.undo) else null,
                withDismissAction = undo == null,
                duration = if (undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed && undo != null) {
                Log.i(FILES_LOG_TAG, "undo: restoring ${undo.size} file(s)")
                restore(undo)
            }
        }
    }

    // --- Trash -------------------------------------------------------------------------------

    /**
     * Takes [uris] (MediaStore records of trashed files) out of the trash: by the app itself where
     * it may, Android asked for the rest in one question. Nothing is deleted or written over:
     * MediaStore gives each file its name and folder back.
     */
    fun restore(uris: List<Uri>) {
        if (busy || uris.isEmpty()) return
        scope.launch {
            busy = true
            try {
                val direct = withContext(Dispatchers.IO) { uris.filter { FileTrash.restoreDirectly(context, it) } }
                val rest = uris.filter { it !in direct }
                var back = direct
                var refused = false
                if (rest.isNotEmpty()) {
                    val ask = withContext(Dispatchers.IO) { FileTrash.restoreRequest(context, rest) }
                    when {
                        ask == null -> refused = true
                        askConsent(ask) -> back = back + rest
                        else -> Unit
                    }
                }
                Log.i(FILES_LOG_TAG, "restore: ${back.size} of ${uris.size} restored (${direct.size} directly), refused: $refused")
                if (back.isNotEmpty()) {
                    val names = withContext(Dispatchers.IO) { back.map { FileTrash.nameOf(context, it) } }
                    val name = names.singleOrNull()
                    toast(
                        if (back.size == 1 && name != null) {
                            context.getString(R.string.trash_restore_done, name)
                        } else {
                            context.resources.getQuantityString(R.plurals.trash_restore_many_done, back.size, back.size)
                        },
                    )
                    changed(FileChange.Restored(back))
                }
                if (refused) toast(context.getString(R.string.trash_restore_failed))
            } finally {
                busy = false
            }
        }
    }

    /** Asks before deleting [items] from the trash for good; [all]: the whole trash ("Empty trash"). */
    fun purge(items: List<TrashedFile>, all: Boolean = false) {
        if (busy || items.isEmpty()) return
        purging = PurgePlan(items, all)
    }

    fun dismissPurge() {
        purging = null
    }

    internal fun confirmPurge(plan: PurgePlan) {
        purging = null
        if (busy) return
        scope.launch {
            busy = true
            try {
                val direct = withContext(Dispatchers.IO) { plan.items.filter { FileTrash.deleteDirectly(context, it) } }
                val rest = plan.items.filter { it !in direct }
                var gone = direct
                var failed = emptyList<TrashedFile>()
                if (rest.isNotEmpty()) {
                    val ask = withContext(Dispatchers.IO) { FileTrash.deleteRequest(context, rest.map { it.uri }) }
                    when {
                        ask == null -> failed = rest
                        askConsent(ask) -> gone = gone + rest
                        else -> Unit
                    }
                }
                Log.i(FILES_LOG_TAG, "delete from trash: ${gone.size} of ${plan.items.size} deleted for good (${direct.size} directly), ${failed.size} refused")
                if (gone.isNotEmpty()) {
                    toast(context.resources.getQuantityString(R.plurals.trash_purge_done, gone.size, gone.size))
                    changed(FileChange.Purged(gone.map { it.uri }))
                }
                if (failed.isNotEmpty()) toast(context.resources.getQuantityString(R.plurals.trash_purge_failed, failed.size, failed.size))
            } finally {
                busy = false
            }
        }
    }

    // --- Details, Open with, Share -------------------------------------------------------------

    fun details(target: FileTarget) {
        showing = target to null
        scope.launch {
            val d = withContext(Dispatchers.IO) { runCatching { FileOps.details(context, target.uri, target.name, target.size, target.date) }.getOrNull() }
            if (showing?.first == target) showing = target to (d ?: FileDetails(target.name, null, target.size, null, target.date))
        }
    }

    fun dismissDetails() {
        showing = null
    }

    /** "Open with another app": the system's chooser for viewing the file, this app left out, with read access granted. */
    fun openWith(target: FileTarget) {
        val uri = Share.shareable(context, target.uri)
        if (uri == null) {
            Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val mime = Share.mimeFromName(target.name) ?: runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        view.clipData = ClipData.newRawUri(target.name, uri)
        val chooser = Intent.createChooser(view, context.getString(R.string.open_with_title, target.name))
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
        Share.start(context, chooser)
    }

    /**
     * "Open folder": the phone's file manager at the folder that holds [target] ([FolderOpener]).
     * When only the file manager's start opened, the folder's path is shown briefly; when nothing
     * opened, a dialog shows it with "Copy path".
     */
    fun openFolder(target: FileTarget) {
        scope.launch {
            val place = withContext(Dispatchers.IO) { runCatching { FolderOpener.place(context, target.uri) }.getOrNull() }
            if (place == null || (place.uri == null && place.path == null)) {
                toast(context.getString(R.string.folder_unknown))
                return@launch
            }
            val shown = place.path ?: place.uri?.let { runCatching { DocumentsContract.getDocumentId(it) }.getOrNull() }
            when (FolderOpener.open(context, place)) {
                FolderOpened.FOLDER -> {}
                FolderOpened.MANAGER -> {
                    if (shown != null) toast(context.getString(R.string.folder_shown_at, shown))
                }
                FolderOpened.NONE -> {
                    if (shown != null) {
                        folderNotOpened = shown
                    } else {
                        toast(context.getString(R.string.share_no_app))
                    }
                }
            }
        }
    }

    fun dismissFolder() {
        folderNotOpened = null
    }

    /** Copies the folder's path the dialog shows, then closes it. */
    internal fun copyFolderPath(path: String) {
        context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(path, path))
        Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
        folderNotOpened = null
    }

    /** Shares one file, or several in one go. */
    fun share(targets: List<FileTarget>) {
        if (targets.size == 1) {
            Share.file(context, targets[0].uri, targets[0].name)
            return
        }
        val uris = targets.mapNotNull { Share.shareable(context, it.uri) }
        if (uris.isEmpty()) {
            Toast.makeText(context, R.string.share_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val mimes = targets.map { Share.mimeFromName(it.name) ?: "*/*" }.distinct()
        val type = mimes.singleOrNull() ?: "*/*"
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).setType(type)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData(targets[0].name, arrayOf(type), ClipData.Item(uris[0])).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        Share.start(context, Intent.createChooser(send, null))
    }
}

/** The home list's file actions, with the launchers they need; [onChanged] follows each change. */
@Composable
fun rememberFileActions(onChanged: (FileChange) -> Unit): FileActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val latest = rememberUpdatedState(onChanged)
    val actions = remember { FileActions(context, scope) { latest.value(it) } }
    actions.consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        Log.i(FILES_LOG_TAG, "system confirmation answered: result code ${it.resultCode}")
        actions.consentAnswered(it.resultCode == Activity.RESULT_OK)
    }
    actions.placeLauncher = rememberLauncherForActivityResult(CreateFile()) { actions.placeAnswered(it) }
    return actions
}

/** The dialogs of [actions] (rename, delete, details); shown while one is asked for. */
@Composable
fun FileActionDialogs(actions: FileActions) {
    actions.renaming?.let { RenameDialog(it, actions) }
    actions.deleting?.let { DeleteDialog(it, actions) }
    actions.permanentAfterTrash?.let { targets ->
        AlertDialog(
            onDismissRequest = actions::dismissDelete,
            title = { Text(stringResource(R.string.delete_trash_failed_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.delete_trash_failed_body, targets.joinToString("\n") { "• " + it.name }))
                }
            },
            confirmButton = {
                TextButton(onClick = { actions.confirmPermanent(targets) }) {
                    Text(stringResource(R.string.delete_permanent_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = actions::dismissDelete) { Text(stringResource(R.string.cancel)) } },
        )
    }
    actions.showing?.let { (target, details) -> DetailsDialog(target, details, actions::dismissDetails) }
    actions.purging?.let { PurgeDialog(it, actions) }
    actions.folderNotOpened?.let { path ->
        AlertDialog(
            onDismissRequest = actions::dismissFolder,
            title = { Text(stringResource(R.string.folder_open_failed_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.folder_open_failed_body))
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer { Text(stringResource(R.string.folder_shown_at, path), style = MaterialTheme.typography.bodyMedium) }
                }
            },
            confirmButton = { TextButton(onClick = { actions.copyFolderPath(path) }) { Text(stringResource(R.string.folder_copy_path)) } },
            dismissButton = { TextButton(onClick = actions::dismissFolder) { Text(stringResource(R.string.close)) } },
        )
    }
}

/** Deleting from the trash for good, or emptying it: says how many and that it cannot be undone. */
@Composable
private fun PurgeDialog(plan: PurgePlan, actions: FileActions) {
    val single = plan.items.singleOrNull()?.takeIf { !plan.all }
    AlertDialog(
        onDismissRequest = actions::dismissPurge,
        title = { Text(stringResource(if (plan.all) R.string.trash_empty_title else R.string.trash_purge_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (single != null) {
                    Text(single.name, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.delete_permanent_body, single.name))
                } else {
                    Text(pluralStringResource(R.plurals.trash_empty_body, plan.items.size, plan.items.size))
                    if (!plan.all) {
                        Spacer(Modifier.height(8.dp))
                        Text(plan.items.joinToString("\n") { "• " + it.name }, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.confirmPurge(plan) }) {
                Text(stringResource(if (plan.all) R.string.trash_empty else R.string.delete_permanent_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = actions::dismissPurge) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * The actions for [files] as a modal bottom sheet: the file's name and type at the top (or how many
 * are selected), then [available] in their order, destructive ones last and in red. Used by the
 * row's ⋮ and by the selection bar's "More", so both offer the same. The sheet closes before
 * [onPick] runs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileActionSheet(files: List<FileTarget>, available: List<FileAction>, onPick: (FileAction) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val one = files.singleOrNull()
    // Opened all the way: a half-open sheet left the lower actions (Rename, Delete) below the screen's
    // edge, where neither a glance nor TalkBack nor the device tests found them.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (one != null) {
                val ext = FileNames.extension(one.name).uppercase(Locale.ROOT)
                if (ext == "UDF") KindBadge("UDF", UDF_COLOR) else KindBadge(one.kind.badge(), one.kind.color())
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(one.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    val size = one.size.takeIf { it >= 0 }?.let { Formatter.formatShortFileSize(context, it) }
                    Text(
                        listOfNotNull(ext.ifEmpty { null }, size).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Text(
                    stringResource(R.string.selected_count, files.size),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.verticalScroll(rememberScrollState())) {
            available.forEachIndexed { i, a ->
                if (a.destructive && i > 0 && !available[i - 1].destructive) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                val tint = if (a.destructive) MaterialTheme.colorScheme.error else Color.Unspecified
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(a) }.padding(horizontal = 24.dp, vertical = Bado.spacing.rowPadding + 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The action's Bado icon, fixed in size at large font settings; the label is what is read.
                    androidx.compose.material3.Icon(
                        a.icon,
                        null,
                        Modifier.size(22.dp),
                        tint = if (a.destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(20.dp))
                    Text(stringResource(a.label), style = MaterialTheme.typography.bodyLarge, color = tint)
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** The dialog window's focus owner, keyboard controller and view, as its content last saw them. */
private class DialogWindowRefs {
    var focus: FocusManager? = null
    var keyboard: SoftwareKeyboardController? = null
    var view: View? = null
}

@Composable
private fun RenameDialog(target: FileTarget, actions: FileActions) {
    // The name without its extension is selected, so typing replaces just that.
    val base = FileNames.base(target.name)
    var value by remember(target) { mutableStateOf(TextFieldValue(target.name, TextRange(0, base.length))) }
    val problem = FileNames.problem(value.text)
    val newName = value.text.trim()
    val extChanged = problem == null && FileNames.extensionChanged(target.name, newName)
    val canConfirm = problem == null && newName != target.name && !actions.busy
    val focus = remember { FocusRequester() }
    LaunchedEffect(target) {
        // The dialog's window composes a moment later: ask for the keyboard once its field exists.
        kotlinx.coroutines.delay(150)
        runCatching { focus.requestFocus() }
    }
    // The keyboard opened for the field can stay up over the list after the dialog's window has
    // gone, and with it up the home screen hides its header (the segments, the trash) and bottom
    // bar. Closed here, on the screen's own window, once the dialog has left.
    // The keyboard is hidden from the dialog's own window first (focus cleared, then the
    // controller and the input method manager asked), before the dialog is told to go: once its
    // window is gone, a request from another window is ignored while the keyboard still serves
    // the old one. The dialog's window has its own focus owner, keyboard controller and view,
    // read inside its content ([DialogWindowRefs]); the ones read here belong to the screen's
    // window, and asking them while the dialog's field has the keyboard does nothing.
    val dialogRefs = remember { DialogWindowRefs() }
    val keyboard = LocalSoftwareKeyboardController.current
    val closeKeyboard: () -> Unit = {
        dialogRefs.focus?.clearFocus(force = true)
        dialogRefs.keyboard?.hide()
        dialogRefs.view?.let { v ->
            v.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(v.windowToken, 0)
        }
        keyboard?.hide()
    }
    val confirm: () -> Unit = {
        if (canConfirm) {
            closeKeyboard()
            actions.confirmRename(target, newName)
        }
    }
    val dismiss: () -> Unit = {
        closeKeyboard()
        actions.dismissRename()
    }
    val hostView = LocalView.current
    DisposableEffect(hostView) {
        onDispose {
            // And again on the screen's own window once the dialog has left (focus may come back to it).
            val hide = Runnable {
                hostView.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(hostView.windowToken, 0)
                androidx.core.view.ViewCompat.getWindowInsetsController(hostView)?.hide(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            hostView.post(hide)
            hostView.postDelayed(hide, 300)
            // What the screen's window sees a moment later, for the emulator smoke's log (logcat -s BadoFiles).
            hostView.postDelayed({
                val insets = androidx.core.view.ViewCompat.getRootWindowInsets(hostView)
                val shown = insets?.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
                Log.i(FILES_LOG_TAG, "rename dialog closed: keyboard visible on the screen's window 800 ms later: $shown")
            }, 800)
        }
    }
    val problemText = when (problem) {
        FileNames.Problem.EMPTY -> stringResource(R.string.rename_error_empty)
        FileNames.Problem.ILLEGAL -> stringResource(R.string.rename_error_illegal, FileNames.ILLEGAL_CHARS.toList().joinToString(" "))
        FileNames.Problem.HIDDEN -> stringResource(R.string.rename_error_hidden)
        FileNames.Problem.TOO_LONG -> stringResource(R.string.rename_error_long)
        null -> null
    }
    val message = problemText ?: actions.renameError
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.rename_title)) },
        text = {
            // Composed in the dialog's own window: its focus owner, keyboard controller and view.
            val dialogFocus = LocalFocusManager.current
            val dialogKeyboard = LocalSoftwareKeyboardController.current
            val dialogView = LocalView.current
            SideEffect {
                dialogRefs.focus = dialogFocus
                dialogRefs.keyboard = dialogKeyboard
                dialogRefs.view = dialogView
            }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = value,
                    onValueChange = {
                        value = it
                        actions.clearRenameError()
                    },
                    label = { Text(stringResource(R.string.rename_label)) },
                    singleLine = true,
                    isError = message != null,
                    enabled = !actions.busy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { confirm() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (message != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (extChanged) {
                    Spacer(Modifier.height(6.dp))
                    val old = FileNames.extension(target.name).ifEmpty { "—" }
                    val new = FileNames.extension(newName).ifEmpty { "—" }
                    Text(
                        stringResource(R.string.rename_ext_warning, old, new),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canConfirm, onClick = confirm) {
                Text(stringResource(R.string.file_rename_confirm))
            }
        },
        dismissButton = { TextButton(enabled = !actions.busy, onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun DeleteDialog(plan: DeletePlan, actions: FileActions) {
    val items = plan.items
    val trash = items.count { it.second == DeleteWay.TRASH }
    val permanent = items.count { it.second == DeleteWay.PERMANENT }
    val none = items.filter { it.second == DeleteWay.NONE }.map { it.first }
    val single = items.singleOrNull()
    AlertDialog(
        onDismissRequest = actions::dismissDelete,
        title = { Text(stringResource(if (trash + permanent == 0) R.string.delete_cannot_title else R.string.delete_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (single != null) {
                    val name = single.first.name
                    Text(name, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        when (single.second) {
                            DeleteWay.TRASH -> stringResource(R.string.delete_trash_body, name)
                            DeleteWay.PERMANENT -> stringResource(R.string.delete_permanent_body, name)
                            DeleteWay.NONE -> stringResource(R.string.file_not_here)
                        },
                    )
                    if (single.second == DeleteWay.PERMANENT && !FileTrash.available()) {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.trash_unavailable_old), style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    if (trash > 0) Text(pluralStringResource(R.plurals.delete_many_trash, trash, trash))
                    if (permanent > 0) Text(pluralStringResource(R.plurals.delete_many_permanent, permanent, permanent), color = MaterialTheme.colorScheme.error)
                    if (none.isNotEmpty()) {
                        Text(pluralStringResource(R.plurals.delete_many_skipped, none.size, none.size))
                        Text(none.joinToString("\n") { "• " + it.name }, style = MaterialTheme.typography.bodySmall)
                    }
                    if (permanent > 0 && !FileTrash.available()) Text(stringResource(R.string.trash_unavailable_old), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text(items.filter { it.second != DeleteWay.NONE }.joinToString("\n") { "• " + it.first.name }, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (trash + permanent > 0) {
                TextButton(onClick = { actions.confirmDelete(plan) }) {
                    Text(
                        stringResource(if (permanent > 0) R.string.delete_permanent_confirm else R.string.delete_trash_confirm),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            } else {
                TextButton(onClick = actions::dismissDelete) { Text(stringResource(R.string.ok)) }
            }
        },
        dismissButton = {
            if (trash + permanent > 0) TextButton(onClick = actions::dismissDelete) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun DetailsDialog(target: FileTarget, details: FileDetails?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val unknown = stringResource(R.string.info_unknown)
    val d = details
    val name = d?.name ?: target.name
    val ext = FileNames.extension(name).uppercase(Locale.ROOT)
    val type = listOfNotNull(ext.ifEmpty { null }, d?.mime).joinToString(" · ").ifEmpty { unknown }
    val size = (d?.size ?: target.size).takeIf { it >= 0 }?.let { Formatter.formatFileSize(context, it) } ?: unknown
    val modified = (d?.modified ?: target.date).takeIf { it > 0 }?.let {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
    } ?: unknown
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.info_title)) },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InfoLine(stringResource(R.string.info_name), name)
                    InfoLine(stringResource(R.string.info_type), type)
                    InfoLine(stringResource(R.string.info_size), size)
                    InfoLine(stringResource(R.string.info_folder), if (d == null) "…" else d.folder ?: unknown)
                    InfoLine(stringResource(R.string.info_modified), modified)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(8.dp))
    }
}
