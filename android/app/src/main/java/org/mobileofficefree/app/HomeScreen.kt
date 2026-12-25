package org.mobileofficefree.app

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.Manifest
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.core.content.edit
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import java.text.Collator
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bottom tabs: all recent files, then one per document family. */
private enum class HomeTab(val label: Int, val icon: Int, val kind: DocumentKind?) {
    ALL(R.string.tab_home, R.drawable.ic_desk_library, null),
    WORD(R.string.tab_word, R.drawable.ic_desk_word, DocumentKind.WORD),
    SHEET(R.string.tab_excel, R.drawable.ic_desk_sheet, DocumentKind.SHEET),
    SLIDES(R.string.tab_powerpoint, R.drawable.ic_desk_slides, DocumentKind.SLIDES),
    PDF(R.string.tab_pdf, R.drawable.ic_desk_pdf, DocumentKind.PDF),
}

/** One colour per document family, used for badges and tabs. */
fun DocumentKind.color(): Color = ActiveLook.kindColor(this)

internal fun DocumentKind.badge(): String = when (this) {
    DocumentKind.WORD -> "W"
    DocumentKind.SHEET -> "X"
    DocumentKind.SLIDES -> "P"
    DocumentKind.PDF -> "PDF"
    DocumentKind.CAD -> "DWG"
    DocumentKind.TIFF -> "TIFF"
    DocumentKind.IMAGE -> "IMG"
    DocumentKind.TEXT -> "TXT"
    DocumentKind.ARCHIVE -> "ZIP"
    DocumentKind.INVOICE -> "FTR"
    DocumentKind.OTHER -> "?"
}

internal val UDF_COLOR: Color get() = ActiveLook.udfColor

/** Quick filters on the home tab for the families the bottom tabs do not have. */
private enum class ExtraFilter(val label: Int) {
    UDF(R.string.filter_udf),
    INVOICE(R.string.filter_invoice),
    CAD(R.string.filter_cad),
    TIFF(R.string.filter_tiff),
    ARCHIVE(R.string.filter_archive),
    TEXT(R.string.filter_text);

    fun matches(item: HomeItem): Boolean = when (this) {
        UDF -> item.name.endsWith(".udf", ignoreCase = true)
        INVOICE -> item.kind == DocumentKind.INVOICE
        CAD -> item.kind == DocumentKind.CAD
        TIFF -> item.kind == DocumentKind.TIFF
        ARCHIVE -> item.kind == DocumentKind.ARCHIVE
        TEXT -> item.kind == DocumentKind.TEXT
    }
}

/** Orders the home list can be shown in; the choice is remembered. */
internal enum class HomeSort(val label: Int) {
    NEWEST(R.string.sort_newest),
    OLDEST(R.string.sort_oldest),
    NAME_AZ(R.string.sort_name_az),
    NAME_ZA(R.string.sort_name_za),
    LARGEST(R.string.sort_largest),
    SMALLEST(R.string.sort_smallest),
    KIND(R.string.sort_kind),
}

private fun List<HomeItem>.sortedBy(sort: HomeSort): List<HomeItem> {
    // Made only for the orders that compare names (loading a collator is not free).
    val collator by lazy(LazyThreadSafetyMode.NONE) { Collator.getInstance(Locale.forLanguageTag("tr")).apply { strength = Collator.SECONDARY } }
    val byName = Comparator<HomeItem> { a, b -> collator.compare(a.name, b.name) }
    return when (sort) {
        HomeSort.NEWEST -> sortedByDescending { it.date }
        HomeSort.OLDEST -> sortedBy { it.date }
        HomeSort.NAME_AZ -> sortedWith(byName)
        HomeSort.NAME_ZA -> sortedWith(byName.reversed())
        HomeSort.LARGEST -> sortedByDescending { it.size }
        HomeSort.SMALLEST -> sortedBy { it.size }
        HomeSort.KIND -> sortedWith(compareBy<HomeItem> { it.kind.ordinal }.then(byName))
    }
}

/** One row of the home list, from a device scan or the recent-files list. */
private data class HomeItem(
    val uri: Uri,
    val name: String,
    val kind: DocumentKind,
    val size: Long,
    val date: Long,
    val progress: Int,
    val folder: String? = null,
) {
    /** The name folded for search, worked out once per row rather than on every keystroke. */
    val foldedName: String by lazy(LazyThreadSafetyMode.PUBLICATION) { name.searchFold() }

    fun target() = FileTarget(uri, name, kind, size, date)
}

/** A row's file action as TalkBack offers it (a custom action of the row); the same list as the row's ⋮ sheet. */
private class RowAction(val label: String, val run: () -> Unit)

/** Actions after which the selection bar lets the selected rows go. */
private val releasesSelection = setOf(FileAction.OPEN, FileAction.EDIT, FileAction.SHARE, FileAction.OPEN_WITH, FileAction.OPEN_FOLDER, FileAction.DUPLICATE, FileAction.MERGE, FileAction.FORGET)

/** The "source" segment that shows the app's view of Android's trash (after "All documents" and "Recently opened"). */
private const val SOURCE_TRASH = 2

/** Lists up to this long are filtered and sorted on the main thread; longer ones on a worker thread. */
private const val CHEAP_LIST = 400

/** How long the empty home screen waits before it asks for the engines' version (and so loads them). */
private const val ENGINE_VERSION_DELAY_MS = 2500L

/** What [rememberComputed] last worked out, and for which keys. */
private class Computed<T>(val keys: List<Any?>, val value: T)

/** Holds [rememberComputed]'s current value between compositions (not state: reading it never recomposes). */
private class ComputedBox<T> {
    var keys: List<Any?>? = null
    var value: T? = null
}

/**
 * [compute] for [keys], remembered. While [cheap] (or the first time) it runs here, at once, as
 * `remember(keys)` would; otherwise on a worker thread, and the screen keeps the last value until
 * the new one is ready. Startup and a rescan of thousands of files then never sort on the main thread.
 */
@Composable
private fun <T> rememberComputed(vararg keys: Any?, cheap: Boolean, compute: () -> T): T {
    val keyList = keys.toList()
    val box = remember { ComputedBox<T>() }
    var ready by remember { mutableStateOf<Computed<T>?>(null) }
    val done = ready
    if (done != null && done.keys == keyList && box.keys != keyList) {
        box.value = done.value
        box.keys = keyList
    }
    if (box.keys != keyList && (cheap || box.keys == null)) {
        box.value = compute()
        box.keys = keyList
    }
    LaunchedEffect(keyList) {
        if (box.keys == keyList) return@LaunchedEffect
        val value = withContext(Dispatchers.Default) { compute() }
        ready = Computed(keyList, value)
    }
    @Suppress("UNCHECKED_CAST")
    return box.value as T
}

/** Families whose contents "Search in files" can read. */
private val searchableKinds = setOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.PDF, DocumentKind.TEXT)

@Composable
fun HomeScreen(home: HomeViewModel, onOpen: (Uri) -> Unit, onOpenAt: (Uri, String) -> Unit, onEdit: (Uri) -> Unit, onNewSheet: () -> Unit, onOpenUnsaved: (RecoveryStore.Copy) -> Unit, onDiagnostics: () -> Unit, engineVersion: String, onNeedEngineVersion: () -> Unit, reading: ReadingSettings) {
    val context = LocalContext.current
    val appearance = remember(context) { ThemeSettings.get(context) }
    val recents = remember { RecentFiles(context) }
    // The lists, tab, filter, search and scroll position live in [home]: this screen leaves
    // composition while a document is open, and coming back must show it as it was left.
    // Recents are re-read whenever the screen comes back, off the main thread (preferences and
    // JSON); the list is replaced only when they changed.
    val files = home.files
    val homeScope = rememberCoroutineScope()
    val reloadRecents: () -> Unit = {
        homeScope.launch {
            val read = withContext(Dispatchers.IO) { recents.all() }
            if (read != home.files) home.files = read
        }
    }
    // New workbooks that were never saved but left a recovery copy (the app was ended while one
    // was open): offered back on a card, as there is no file whose opening could offer them.
    var unsavedNew by remember { mutableStateOf<List<RecoveryStore.Copy>>(emptyList()) }
    var discardNew by remember { mutableStateOf<RecoveryStore.Copy?>(null) }
    val reloadUnsavedNew: () -> Unit = {
        homeScope.launch {
            unsavedNew = withContext(Dispatchers.IO) { runCatching { RecoveryStore(context).unsavedNew() }.getOrDefault(emptyList()) }
        }
    }
    var access by remember { mutableStateOf(DeviceFiles.hasAccess(context)) }
    val device = home.device
    val tab = home.tab
    val source = home.source // 0: all documents, 1: recently opened
    val query = home.query
    // A narrower family on the home tab: UDF, e-invoices, drawings, archives, text.
    val extraName = home.extraName
    val extra = extraName?.let { n -> ExtraFilter.entries.firstOrNull { it.name == n } }
    val folderAccess = remember { FolderAccess(context) }
    var folders by remember { mutableStateOf(folderAccess.all()) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            folderAccess.add(tree)
            folders = folderAccess.all()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onOpen(uri)
    }
    val imagesToPdf = rememberImagesToPdf(onOpen)
    val mergePdfs = rememberPdfMerge(onOpen)
    // Rows chosen by holding them (to share, delete or combine them), in the order chosen.
    var chosen by remember(tab, source, extraName, query) { mutableStateOf<List<HomeItem>>(emptyList()) }
    // Every document, whatever tab, filter or the trash was on show.
    val showAll = {
        home.tab = 0
        home.extraName = null
        if (home.source == SOURCE_TRASH) home.source = 0
    }
    // Back takes one step at a time: the selection, the search, then another tab, a filter or the
    // trash goes back to all documents; only from there is the app left.
    val away = tab != 0 || extraName != null || source == SOURCE_TRASH
    BackHandler(enabled = chosen.isNotEmpty() || query.isNotEmpty() || away) {
        when {
            chosen.isNotEmpty() -> chosen = emptyList()
            query.isNotEmpty() -> home.query = ""
            else -> showAll()
        }
    }
    // Rename, copy, delete, details: the list follows each change at once, then looks again quietly.
    val actions = rememberFileActions { change ->
        when (change) {
            is FileChange.Renamed -> {
                home.device = home.device?.map { if (it.uri == change.old) it.copy(uri = change.new, name = change.name) else it }
                chosen = emptyList()
            }
            is FileChange.Deleted -> {
                home.device = home.device?.filter { it.uri !in change.uris }
                chosen = chosen.filter { it.uri !in change.uris }
            }
            FileChange.Added -> Unit
            is FileChange.Restored -> home.trash = home.trash?.filter { it.uri !in change.uris }
            is FileChange.Purged -> home.trash = home.trash?.filter { it.uri !in change.uris }
        }
        reloadRecents()
        home.changes++
    }
    FileActionDialogs(actions)
    // What each file action does, whether picked from a row's ⋮ (one file), the row's TalkBack
    // actions or the selection bar (the selected files): one place, so they all behave the same.
    val runAction: (FileAction, List<HomeItem>) -> Unit = { action, files ->
        val targets = files.map { it.target() }
        val first = files.firstOrNull()
        val selecting = chosen.isNotEmpty()
        when (action) {
            FileAction.OPEN -> first?.let {
                FileInfo.rememberName(it.uri, it.name)
                onOpen(it.uri)
            }
            FileAction.EDIT -> first?.let {
                FileInfo.rememberName(it.uri, it.name)
                onEdit(it.uri)
            }
            FileAction.SHARE -> actions.share(targets)
            FileAction.OPEN_WITH -> first?.let { actions.openWith(it.target()) }
            FileAction.OPEN_FOLDER -> first?.let { actions.openFolder(it.target()) }
            FileAction.RENAME -> first?.let { actions.rename(it.target()) }
            FileAction.DUPLICATE -> first?.let { actions.duplicate(it.target()) }
            FileAction.MERGE -> mergePdfs.with(files.map { it.uri to it.name })
            FileAction.DETAILS -> first?.let { actions.details(it.target()) }
            FileAction.SELECT -> chosen = chosen.filter { c -> files.none { it.uri == c.uri } } + files
            FileAction.FORGET -> homeScope.launch {
                withContext(Dispatchers.IO) { recents.forget(files.map { it.uri }) }
                reloadRecents()
            }
            FileAction.DELETE -> actions.delete(targets)
        }
        // The selection is let go once an action has taken the files; renaming, details and
        // deleting keep it until they are done (the list follows) or cancelled.
        if (selecting && action in releasesSelection) chosen = emptyList()
    }
    // The ⋮ sheet of one row, or the selection bar's "More" sheet of the selected rows.
    var sheetFor by remember { mutableStateOf<List<HomeItem>?>(null) }
    var showSettings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (showSettings) {
        LaunchedEffect(Unit) { onNeedEngineVersion() }
        SettingsSheet(
            reading = reading,
            engineVersion = engineVersion,
            onDiagnostics = onDiagnostics,
            onDismiss = { showSettings = false },
            onRecentsCleared = reloadRecents,
        )
    }
    // The update's details, progress and problems: here, where no document is open (ADR-0007).
    UpdateDialogs()
    val scan = rememberScanner(onOpen)
    // "New": a blank Word document or presentation written where the person chooses, then opened.
    var newMenu by remember { mutableStateOf(false) }
    var newKind by remember { mutableStateOf("docx") }
    // A template chosen under New → Templates (null: a blank file).
    var newTemplate by remember { mutableStateOf<String?>(null) }
    var templatePicker by remember { mutableStateOf(false) }
    val newScope = rememberCoroutineScope()
    val resources = androidx.compose.ui.platform.LocalResources.current
    val newFile = rememberLauncherForActivityResult(CreateFile()) { dest ->
        if (dest == null) return@rememberLauncherForActivityResult
        val ext = newKind
        val template = newTemplate
        // The hakediş template starts with the rates set in Settings (only new files get them).
        val hakedisRates = HakedisSettings.get(context).engineRates()
        newScope.launch {
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bytes = when (template) {
                        null -> org.mobileofficefree.engine.blankDocument(ext)
                        "hakedis" -> org.mobileofficefree.engine.templateDocumentWithRates(template, hakedisRates)
                        else -> org.mobileofficefree.engine.templateDocument(template)
                    }
                    context.contentResolver.openOutputStream(dest, "wt")?.use { it.write(bytes) } ?: error("cannot write")
                }
            }
            ok.fold(
                onSuccess = { onOpen(dest) },
                onFailure = { android.widget.Toast.makeText(context, resources.getString(R.string.save_failed, saveProblem(context, it)), android.widget.Toast.LENGTH_LONG).show() },
            )
        }
    }
    val askLegacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        access = granted
    }
    val askAccess: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                context.startActivity(DeviceFiles.accessSettingsIntent(context))
            } catch (_: ActivityNotFoundException) {
                context.startActivity(DeviceFiles.fallbackSettingsIntent())
            }
        } else {
            askLegacy.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    // Coming back from Settings or from a document: re-check access and refresh both lists. The
    // first resume arrives with the screen itself, whose scan has just started: only later ones rescan.
    val firstResume = remember { booleanArrayOf(true) }
    // Coming back from a document is such a first resume too (the activity never paused): it
    // keeps the list it had.
    LifecycleResumeEffect(Unit) {
        access = DeviceFiles.hasAccess(context)
        reloadRecents()
        reloadUnsavedNew()
        if (firstResume[0]) firstResume[0] = false else home.refresh++
        onPauseOrDispose { }
    }
    // With "All files access" the whole device is listed; without it, the folders the person picked.
    val listsDevice = access || folders.isNotEmpty()
    // "Remove from list" applies to recently opened files (and to the list without device access).
    val forgets = source == 1 || !listsDevice
    // What the screen is doing, kept with its stutter events (Settings › Measurements): reading
    // the file list, settings open, or nothing in particular.
    val measuredState = when {
        showSettings -> "ayarlar açık"
        source == 0 && listsDevice && device == null -> "dosya listesi okunuyor"
        files == null -> "son açılanlar okunuyor"
        else -> null
    }
    SideEffect { Measurements.homeState = measuredState }
    sheetFor?.let { files ->
        val targets = files.map { it.target() }
        val selected = files.all { f -> chosen.any { it.uri == f.uri } }
        FileActionSheet(
            files = targets,
            available = FileAction.available(targets, FileActionScope(forgets = forgets, selected = selected)),
            onPick = { a ->
                sheetFor = null
                runAction(a, files)
            },
            onDismiss = { sheetFor = null },
        )
    }
    // The trash, read when its segment is shown and again after any file change; a read that
    // failed keeps what was shown.
    LaunchedEffect(source, access, home.refresh, home.changes) {
        if (source != SOURCE_TRASH) return@LaunchedEffect
        val list = withContext(Dispatchers.IO) { runCatching { FileTrash.list(context) }.getOrNull() }
        if (list != null) {
            if (list != home.trash) home.trash = list
        } else if (home.trash == null) {
            home.trash = emptyList()
        }
    }
    LaunchedEffect(access, folders, home.refresh, home.changes) {
        val key = listOf(access, folders, home.refresh)
        // The same list again (back from a document): shown at once from [home], and looked at
        // again quietly only when files may have changed (a save, a "Save as"), never walked in full.
        val again = home.scannedFor == key
        val generation = withContext(Dispatchers.IO) { HomeViewModel.storageGeneration(context) }
        if (again && access && generation != null && generation == home.scannedGeneration) return@LaunchedEffect
        val list = withContext(Dispatchers.IO) {
            when {
                access -> runCatching { DeviceFiles.scan(context, refreshFolders = !again) }.getOrNull()
                folders.isNotEmpty() -> runCatching { folderAccess.scan() }.getOrNull()
                else -> null
            }
        }
        // A quiet look that failed keeps the list shown (and is tried again next time); an
        // unchanged list is not replaced, so the rows are not rebuilt and the scroll position stays.
        if (again && list == null) return@LaunchedEffect
        home.scanFailed = list == null && (access || folders.isNotEmpty())
        if (list != home.device) home.device = list
        home.scannedGeneration = generation
        home.scannedFor = key
    }

    // The search index, prepared quietly while the home screen is shown (Settings can turn this
    // off): the words of each listed document not read yet, one file at a time on the search's own
    // engine thread. It stops when a document is opened or Settings are shown, and goes on later.
    LaunchedEffect(home.device, showSettings) {
        val list = home.device
        if (showSettings || list.isNullOrEmpty() || !ContentSearch.background(context)) return@LaunchedEffect
        // Let the list settle first; a rescan restarts this wait.
        kotlinx.coroutines.delay(5_000)
        val docs = list.filter { it.kind in searchableKinds }.map { ContentSearch.Doc(it.uri, it.name, it.size, it.modifiedAt) }
        try {
            Measurements.indexing = true
            ContentSearch.prepare(context, docs) { at, of -> home.indexing = if (at < of) at to of else null }
        } finally {
            Measurements.indexing = false
            home.indexing = null
        }
    }

    val current = HomeTab.entries[tab]
    // Built again only when a list changes, not on every recomposition (choosing rows, menus,
    // search progress): the device list can hold thousands of files.
    val listsDeviceNow = source == 0 && listsDevice
    // A list of thousands of files is mapped, filtered and sorted off the main thread
    // (rememberComputed); a short one (recently opened files) at once, as before.
    val big = listsDeviceNow && (device?.size ?: 0) > CHEAP_LIST
    val items = rememberComputed(files, device, listsDeviceNow, cheap = !big) {
        val recent = files.orEmpty()
        if (listsDeviceNow) {
            val progressOf = recent.associate { it.uri to it.progress }
            device.orEmpty().map { HomeItem(it.uri, it.name, it.kind, it.size, it.modifiedAt, progressOf[it.uri] ?: 0, it.folder) }
        } else {
            recent.map { HomeItem(it.uri, it.name, it.kind, it.size, it.openedAt, it.progress) }
        }
    }
    val needle = remember(query) { query.trim().searchFold() }
    val prefs = remember { context.getSharedPreferences("home", android.content.Context.MODE_PRIVATE) }
    var sort by remember {
        mutableStateOf(HomeSort.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: HomeSort.NEWEST)
    }
    var sortMenu by remember { mutableStateOf(false) }
    val trashShown = remember(home.trash, needle) { home.trash.orEmpty().filter { needle.isEmpty() || needle in it.name.searchFold() } }
    val family = rememberComputed(items, current, extra, cheap = items.size <= CHEAP_LIST) {
        items.filter {
            (current.kind == null || it.kind == current.kind) &&
                (current.kind != null || extra == null || extra.matches(it))
        }
    }
    val shown = rememberComputed(family, needle, sort, cheap = family.size <= CHEAP_LIST) {
        (if (needle.isEmpty()) family else family.filter { needle in it.foldedName }).sortedBy(sort)
    }
    // The first look through the phone's folders is still going on: nothing can be said to be missing yet.
    val scanning = listsDeviceNow && device == null && !home.scanFailed
    // One set of date formats for every row (made again when the configuration, and so the language,
    // changes, and when the list is read again: "today" may be another day by then).
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val dates = remember(configuration, resources, home.refresh, device, files) {
        FileDates(
            marks = DayMarks.at(System.currentTimeMillis()),
            date = DateFormat.getDateInstance(DateFormat.SHORT),
            time = android.text.format.DateFormat.getTimeFormat(context),
            today = { resources.getString(R.string.date_today, it) },
            yesterday = { resources.getString(R.string.date_yesterday, it) },
        )
    }

    if (templatePicker) {
        TemplateGallery(onDismiss = { templatePicker = false }) { t ->
            templatePicker = false
            newKind = t.ext
            newTemplate = t.id
            val mime = if (t.ext == "xlsx") "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            newFile.launch(CreateFile.Request("${t.fileName}.${t.ext}", mime))
        }
    }
    discardNew?.let { copy ->
        // Asked first: the copy is the only place these edits are kept.
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { discardNew = null },
            title = { Text(stringResource(R.string.recovery_new_discard_title)) },
            text = { Text(stringResource(R.string.recovery_new_discard_text)) },
            confirmButton = {
                TextButton(onClick = {
                    discardNew = null
                    unsavedNew = unsavedNew.filter { it !== copy }
                    val key = copy.key
                    if (key != null) {
                        homeScope.launch(Dispatchers.IO) {
                            runCatching {
                                val store = RecoveryStore(context)
                                store.note(key, "copy discarded")
                                store.clear(key)
                            }
                        }
                    }
                }) { Text(stringResource(R.string.recovery_discard), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { discardNew = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    // Read through derivedStateOf: the screen recomposes when the keyboard opens or closes, not
    // on every frame of its animation.
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val keyboardOpen by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    Scaffold(
        modifier = Modifier.imePadding(),
        snackbarHost = { SnackbarHost(actions.snackbar) },
        floatingActionButton = {
            // Hidden while rows are chosen (the selection bar's actions take its place), while typing,
            // and in the trash: there it would sit over the rows' "Restore" and "Delete permanently".
            if (chosen.isEmpty() && !keyboardOpen && source != SOURCE_TRASH) Box {
                BadoFab(stringResource(R.string.new_document), BadoIcons.Plus, onClick = { newMenu = true })
                DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                    BadoMenuItem(stringResource(R.string.new_word), icon = ImageVector.vectorResource(R.drawable.ic_desk_word), onClick = {
                        newMenu = false
                        newKind = "docx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_word_name), "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    })
                    BadoMenuItem(stringResource(R.string.new_spreadsheet), icon = ImageVector.vectorResource(R.drawable.ic_desk_sheet), onClick = {
                        newMenu = false
                        onNewSheet()
                    })
                    BadoMenuItem(stringResource(R.string.new_slides), icon = ImageVector.vectorResource(R.drawable.ic_desk_slides), onClick = {
                        newMenu = false
                        newKind = "pptx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_slides_name), "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
                    })
                    BadoMenuItem(stringResource(R.string.new_from_template), icon = ImageVector.vectorResource(R.drawable.ic_desk_library), onClick = {
                        newMenu = false
                        templatePicker = true
                    })
                }
            }
        },
        bottomBar = {
            if (chosen.isNotEmpty()) {
                // Chosen rows: the actions for them (the same list, order and names as a row's ⋮;
                // the most used ones as buttons, every one under "More"), or let them go. The tool
                // bar keeps clear of the navigation bar (three-button navigation draws over an
                // edge-to-edge app otherwise).
                val inBar = FileAction.available(chosen.map { it.target() }, FileActionScope(forgets = forgets, selected = true)).filter { it.inBar }
                Column {
                    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.selected_count, chosen.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            if (chosen.size < shown.size) {
                                TextButton(onClick = { chosen = shown }) { Text(stringResource(R.string.select_all)) }
                            }
                            TextButton(onClick = { chosen = emptyList() }) { Text(stringResource(R.string.cancel)) }
                        }
                    }
                    SoftToolbar {
                        for (a in inBar) {
                            ToolItem(a.icon, stringResource(a.label)) { runAction(a, chosen) }
                        }
                        ToolItem(BadoIcons.More, stringResource(R.string.file_more)) { sheetFor = chosen }
                    }
                }
            } else if (!keyboardOpen) NavigationBar {
                HomeTab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = i == tab,
                        // The tab already on show goes back to the top of its list.
                        onClick = { if (i == tab) homeScope.launch { home.shownList()?.animateScrollToItem(0) } else home.tab = i },
                        icon = { Icon(painterResource(t.icon), contentDescription = null) },
                        label = { Text(stringResource(t.label), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            val colors = MaterialTheme.colorScheme
            Column(
                Modifier.fillMaxWidth().background(colors.primaryContainer)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                // The tiny update pill (ADR-0007): in the title row, or on a line of its own under
                // it when the text is large or the screen narrow, so the title keeps its room.
                val pillInTitleRow = LocalDensity.current.fontScale * appearance.typeSize.factor <= 1.3f &&
                    with(LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() } >= 360.dp
                if (!keyboardOpen) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_bado_mark), null,
                        Modifier.size(40.dp).clip(MaterialTheme.shapes.small).background(colors.primary).padding(7.dp),
                        tint = colors.onPrimary)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelLarge, color = colors.onPrimaryContainer)
                        Text(
                            stringResource(if (current.kind == null) R.string.home_title else current.label),
                            style = MaterialTheme.typography.headlineMedium, color = colors.onPrimaryContainer,
                        )
                    }
                    if (pillInTitleRow) UpdatePills(Modifier.widthIn(max = 180.dp))
                    BadoIconButton(
                        ImageVector.vectorResource(R.drawable.ic_desk_tune), stringResource(R.string.settings),
                        onClick = { showSettings = true }, tint = colors.onPrimaryContainer,
                    )
                }
                if (!keyboardOpen && !pillInTitleRow) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { UpdatePills() }
                }
                SearchPill(query, onChange = { home.query = it }, modifier = Modifier.padding(top = 6.dp))
            }
            if (!keyboardOpen && chosen.isEmpty()) {
                // Normally one; a few at most, so the list keeps its room (the next shows once one goes).
                for (copy in unsavedNew.take(3)) {
                    UnsavedNewCard(
                        copy,
                        onRestore = { onOpenUnsaved(copy) },
                        onDiscard = { discardNew = copy },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            // A rename, copy or delete at work (each runs off the main thread).
            if (actions.busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            // Searching inside the files ("İçerikte ara", docs/ICERIK-ARAMA.md): a toggle kept
            // between visits. While it is on, a pause in typing searches the words of the files
            // in this view (from the kept index; files not read yet are read now, one at a time
            // on the search's own engine thread). Each search belongs to the current text,
            // source and family: changing any of them cancels the reader and disposes its
            // results, including during a device rescan.
            var contentOn by remember { mutableStateOf(prefs.getBoolean("search_contents", false)) }
            var contentResult by remember(query, current, source, extra, family) { mutableStateOf<ContentSearch.Result?>(null) }
            var contentProgress by remember(query, current, source, extra, family) { mutableStateOf<Pair<Int, Int>?>(null) }
            var searching by remember(query, current, source, extra, family) { mutableStateOf(false) }
            // "Cancel" stops this search; the next change of the text searches again.
            var stopped by remember(query, current, source, extra, family) { mutableStateOf(false) }
            LaunchedEffect(query, current, source, extra, family, contentOn, stopped) {
                if (!contentOn || stopped || needle.length < 2 || source == SOURCE_TRASH) {
                    contentResult = null
                    return@LaunchedEffect
                }
                // Wait for a pause in typing before reading anything.
                kotlinx.coroutines.delay(400)
                val docs = family.filter { it.kind in searchableKinds }
                    .map { ContentSearch.Doc(it.uri, it.name, it.size, it.date) }
                searching = true
                try {
                    contentResult = ContentSearch.search(context, docs, query) { at, of -> contentProgress = at to of }
                } finally {
                    searching = false
                }
            }
            if (needle.length >= 2 && source != SOURCE_TRASH) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    BadoChip(
                        stringResource(R.string.search_contents),
                        selected = contentOn,
                        onClick = {
                            contentOn = !contentOn
                            prefs.edit { putBoolean("search_contents", contentOn) }
                        },
                        icon = BadoIcons.SearchText,
                    )
                    // Each file read moves these on: they are read inside ContentSearchProgress, so
                    // a step redraws only that, not the whole screen with its list of thousands.
                    if (contentOn) ContentSearchProgress(searching, { contentProgress }, { home.indexing }, onCancel = { stopped = true })
                }
            }
            // Everything below the search scrolls together, so the list gets the screen; a new tab,
            // source, filter or sort starts at its top.
            val listState = remember(tab, source, extraName, sort, needle) { home.listStateFor(listOf(tab, source, extraName, sort, needle)) }
            val windowWidth = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
            val grid = Bado.options.homeGrid
            val columns = when {
                grid && windowWidth >= 720.dp -> 4
                grid -> 2
                windowWidth >= 720.dp -> 2
                else -> 1
            }
            val selectLabel = stringResource(R.string.file_select)
            // Every action's name, by its ordinal (read once here, not in every row).
            val actionLabels = FileAction.entries.map { stringResource(it.label) }
            val docRow: @Composable (HomeItem) -> Unit = { f ->
                val isChosen = chosen.any { it.uri == f.uri }
                // TalkBack's actions for the row: the same list as its ⋮ sheet.
                val rowActions = FileAction.available(listOf(f.target()), FileActionScope(forgets = forgets, selected = isChosen))
                    .map { a -> RowAction(actionLabels[a.ordinal]) { runAction(a, listOf(f)) } }
                DocumentRow(
                    file = f,
                    dates = dates,
                    chosen = isChosen,
                    onOpen = {
                        if (chosen.isNotEmpty()) {
                            // Choosing: a tap adds or removes the row.
                            chosen = if (chosen.any { it.uri == f.uri }) chosen.filter { it.uri != f.uri } else chosen + f
                        } else {
                            runAction(FileAction.OPEN, listOf(f))
                        }
                    },
                    onHold = { if (chosen.none { it.uri == f.uri }) chosen = chosen + f },
                    holdLabel = selectLabel,
                    actions = rowActions,
                    onMore = { sheetFor = listOf(f) },
                )
            }
            // The rows of the list or grid, cut up once per list (the list's builder below runs again
            // whenever a selection, menu or search state changes, and the list can hold thousands).
            val shownRows = remember(shown, columns) { shown.chunked(columns) }
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
                if (!keyboardOpen) item(key = "header") {
                    Column {
                        // Quick actions: one card of library shortcuts (two rows when narrow or the text is large).
                        if (needle.isEmpty()) {
                            val actionsInTwoRows = windowWidth < 360.dp || LocalDensity.current.fontScale * appearance.typeSize.factor > 1.3f
                            val shortcuts = listOf(
                                LibraryShortcut(R.drawable.ic_desk_folder, R.string.open_short) { pick.launch(DocumentKind.openableTypes) },
                                LibraryShortcut(R.drawable.ic_desk_scan, R.string.scan, scan),
                                LibraryShortcut(R.drawable.ic_desk_photos, R.string.images_to_pdf, imagesToPdf),
                                LibraryShortcut(R.drawable.ic_desk_merge, R.string.merge_short, mergePdfs.pick),
                            )
                            Column(
                                Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth()
                                    .clip(MaterialTheme.shapes.large).background(colors.surfaceContainerLow),
                            ) {
                                for (group in shortcuts.chunked(if (actionsInTwoRows) 2 else 4)) {
                                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                        for (action in group) QuickTile(action, Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                        if (current.kind == null) {
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (f in ExtraFilter.entries) {
                                    BadoChip(
                                        stringResource(f.label),
                                        selected = extra == f,
                                        onClick = { home.extraName = if (extra == f) null else f.name },
                                    )
                                }
                            }
                        }
                        Segmented(
                            listOfNotNull(
                                stringResource(R.string.all_documents),
                                stringResource(R.string.recently_opened),
                                // Android 10 and earlier have no trash: a deleted file is gone.
                                if (FileTrash.available()) stringResource(R.string.trash_tab) else null,
                            ),
                            source,
                            {
                                home.source = it
                                // The selection belongs to the list it was made in.
                                chosen = emptyList()
                                // The trash has its own "Restore": a delete's "Undo" would only cover its rows.
                                if (it == SOURCE_TRASH) actions.snackbar.currentSnackbarData?.dismiss()
                            },
                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        if (source == SOURCE_TRASH) {
                            TrashHeader(
                                inTrash = home.trash.orEmpty(),
                                access = access,
                                busy = actions.busy,
                                onAskAccess = askAccess,
                                onEmpty = { actions.purge(home.trash.orEmpty(), all = true) },
                            )
                        } else if (shown.isNotEmpty()) {
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    pluralStringResource(R.plurals.documents_count, shown.size, shown.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                Box {
                                    BadoToolButton(stringResource(R.string.sort_by, stringResource(sort.label)), onClick = { sortMenu = true }, icon = BadoIcons.Sort)
                                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                        for (s in HomeSort.entries) {
                                            BadoMenuItem(
                                                stringResource(s.label),
                                                checked = s == sort,
                                                onClick = {
                                                    sortMenu = false
                                                    sort = s
                                                    prefs.edit { putString("sort", s.name) }
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (needle.isEmpty() && source == 0 && !access) {
                            Card(Modifier.fillMaxWidth().padding(16.dp)) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(stringResource(R.string.all_files_title), style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    Text(stringResource(R.string.all_files_body), style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.height(12.dp))
                                    Row {
                                        Button(onClick = askAccess) { Text(stringResource(R.string.all_files_button)) }
                                        Spacer(Modifier.width(8.dp))
                                        OutlinedButton(onClick = { pickFolder.launch(null) }) { Text(stringResource(R.string.pick_folder)) }
                                    }
                                    for (tree in folders) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                stringResource(R.string.folder_label, folderAccess.label(tree)),
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.weight(1f),
                                            )
                                            IconButton(onClick = {
                                                folderAccess.remove(tree)
                                                folders = folderAccess.all()
                                            }, modifier = Modifier.described(stringResource(R.string.a11y_remove))) { androidx.compose.material3.Icon(BadoIcons.Close, null) }
                                        }
                                    }
                                }
                            }
                        }
                        if (needle.isEmpty() && current.kind == DocumentKind.SHEET) {
                            OutlinedButton(onClick = onNewSheet, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                                Text(stringResource(R.string.new_spreadsheet))
                            }
                        }
                    }
                }
                contentResult?.takeIf { source != SOURCE_TRASH }?.let { result ->
                    val hits = result.hits
                    item(key = "content-hits") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(when {
                                hits.isNotEmpty() -> stringResource(R.string.search_contents_found, hits.size)
                                result.total == 0 -> stringResource(R.string.search_contents_no_candidates)
                                result.skipped < result.examined -> stringResource(R.string.search_contents_none)
                                else -> stringResource(R.string.search_contents_no_readable)
                            }, style = MaterialTheme.typography.titleSmall)
                            if (result.skipped > 0) Text(stringResource(R.string.search_contents_skipped, result.skipped), style = MaterialTheme.typography.bodySmall)
                            if (result.tooLarge.isNotEmpty()) {
                                Text(
                                    stringResource(
                                        R.string.search_contents_too_large,
                                        (ContentSearch.MAX_FILE / (1024 * 1024)).toInt(),
                                        result.tooLarge.take(5).joinToString(", ") + if (result.tooLarge.size > 5) " …" else "",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (result.examined < result.total) Text(stringResource(R.string.search_contents_limited, hits.size), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(hits, key = { "hit:" + it.uri }) { hit ->
                        val highlight = androidx.compose.ui.text.SpanStyle(
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            background = MaterialTheme.colorScheme.primaryContainer,
                            fontWeight = FontWeight.Bold,
                        )
                        // The best passage always; the others (up to two more) when expanded.
                        var expanded by remember(hit.uri, hit.find) { mutableStateOf(false) }
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    FileInfo.rememberName(hit.uri, hit.name)
                                    // The opened document looks for the words found (as it writes them).
                                    onOpenAt(hit.uri, hit.find.ifBlank { query.trim() })
                                }.padding(8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(hit.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    pluralStringResource(R.plurals.search_match_count, hit.count, hit.count),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            val passages = if (expanded) hit.passages else hit.passages.take(1)
                            for (passage in passages) {
                                Text(
                                    remember(passage, highlight) {
                                        androidx.compose.ui.text.AnnotatedString.Builder().apply {
                                            for (part in passage.parts) {
                                                if (part.highlight) {
                                                    pushStyle(highlight)
                                                    append(part.text)
                                                    pop()
                                                } else {
                                                    append(part.text)
                                                }
                                            }
                                        }.toAnnotatedString()
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (hit.passages.size > 1) {
                                TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                                    Text(
                                        if (expanded) stringResource(R.string.search_fewer_passages)
                                        else stringResource(R.string.search_more_passages, hit.passages.size - 1),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                    }
                }
                if (source == SOURCE_TRASH) {
                    if (trashShown.isEmpty() && home.trash != null) {
                        item(key = "trash-empty") {
                            Text(
                                if (needle.isNotEmpty()) stringResource(R.string.no_search_results, query.trim()) else stringResource(R.string.trash_none),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        }
                    }
                    this.itemsIndexed(trashShown, key = { _, t -> "trash:" + t.uri }) { i, t ->
                        val r = Bado.shapes.cardRadius
                        val last = trashShown.lastIndex
                        val shape = RoundedCornerShape(topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp, bottomStart = if (i == last) r else 0.dp, bottomEnd = if (i == last) r else 0.dp)
                        Column(Modifier.padding(horizontal = 16.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                            TrashRow(t, enabled = !actions.busy, onRestore = { actions.restore(listOf(t.uri)) }, onDelete = { actions.purge(listOf(t)) })
                            if (i < last) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                if (source != SOURCE_TRASH && shown.isEmpty() && contentResult == null && !searching) {
                    item(key = "empty") {
                        // A tab or a filter leaves documents out: the way to all of them is one tap.
                        val narrowed = current.kind != null || extra != null
                        when {
                            scanning -> Scanning()
                            // It did not work: said, instead of looking for ever or claiming there is nothing.
                            listsDeviceNow && device == null -> NothingHere(
                                stringResource(R.string.home_scan_failed),
                                stringResource(R.string.update_retry),
                            ) {
                                home.scanFailed = false
                                home.refresh++
                            }
                            needle.isNotEmpty() -> NothingHere(
                                stringResource(R.string.no_search_results, query.trim()),
                                stringResource(R.string.search_all_documents),
                                showAll.takeIf { narrowed },
                            )
                            files == null -> Unit
                            narrowed -> NothingHere(
                                stringResource(R.string.none_of_kind, stringResource(extra?.label ?: current.label)),
                                stringResource(R.string.show_all_documents),
                                showAll,
                            )
                            else -> {
                                LaunchedEffect(Unit) {
                                    // Loading the engines' library (tens of MB) holds the system linker
                                    // while it maps; started once the first frames are drawn, so the
                                    // graphics driver's own loading never waits behind it.
                                    kotlinx.coroutines.delay(ENGINE_VERSION_DELAY_MS)
                                    onNeedEngineVersion()
                                }
                                EmptyState(engineVersion)
                            }
                        }
                    }
                }
                // A wide screen (tablet, unfolded phone, landscape) shows the files in two columns.
                if (source != SOURCE_TRASH) this.itemsIndexed(shownRows, key = { _, g -> g.first().uri.toString() }) { chunk, group ->
                    // The row's place in the list (rows are chunked by the column count).
                    val i = chunk * columns
                    if (columns == 1) {
                        val f = group.first()
                        // One white rounded group, as iPhone lists: the first and last rows round it off.
                        val r = Bado.shapes.cardRadius
                        val shape = RoundedCornerShape(topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp, bottomStart = if (i == shown.lastIndex) r else 0.dp, bottomEnd = if (i == shown.lastIndex) r else 0.dp)
                        Column(Modifier.padding(horizontal = 16.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                            docRow(f)
                            if (i < shown.lastIndex) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    } else {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (f in group) {
                                Box(Modifier.weight(1f).clip(Bado.shapes.card).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                                    if (grid) CompositionLocalProvider(LocalDocumentTile provides true) { docRow(f) } else docRow(f)
                                }
                            }
                            if (group.size < columns) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (needle.isEmpty() && !keyboardOpen) item(key = "support") { SupportCard(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) }
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DocumentRow(file: HomeItem, dates: FileDates, onOpen: () -> Unit, actions: List<RowAction>, onMore: () -> Unit, chosen: Boolean = false, onHold: () -> Unit = {}, holdLabel: String? = null) {
    if (LocalDocumentTile.current) {
        DocumentTile(file, dates, onOpen, actions, onMore, chosen, onHold, holdLabel)
        return
    }
    val context = LocalContext.current
    val compact = Bado.spacing.compact
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").uppercase(Locale.ROOT) }
    // Formatted once per row, not on every recomposition while the list scrolls.
    val details = remember(ext, file.size, file.date, file.folder, dates) {
        val size = if (file.size >= 0) Formatter.formatShortFileSize(context, file.size) else null
        listOfNotNull(ext, size, dates.label(file.date), file.folder).filter { it.isNotEmpty() }.joinToString(" · ")
    }
    Column(
        Modifier.fillMaxWidth()
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = holdLabel)
            // TalkBack: the ⋮ sheet's entries are also the row's actions (rename, delete…).
            .semantics {
                selected = chosen
                customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = if (compact) 2.dp else 9.dp, bottom = if (compact) 2.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (chosen) {
                ChosenMark(if (compact) 30.dp else 44.dp)
            } else if (ext == "UDF") {
                // UYAP documents read as Word files but are a family of their own to people.
                KindBadge("UDF", UDF_COLOR, compact)
            } else {
                KindBadge(file.kind.badge(), file.kind.color(), compact)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                // The folder comes last: it is what a narrow screen or large text cuts off.
                Text(details, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // The file's actions as a sheet (FileActionSheet), the same as the selection bar's "More".
            BadoMoreButton(onClick = onMore)
        }
        if (file.progress > 0) {
            // How far it was read: a thin line along the row's foot.
            androidx.compose.material3.LinearProgressIndicator(
                progress = { file.progress.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                gapSize = 0.dp,
                drawStopIndicator = {},
            )
        }
    }
}

/** In place of its badge, the tick of a document that is chosen (a row and a tile alike). */
@Composable
private fun ChosenMark(side: androidx.compose.ui.unit.Dp) {
    Box(
        // As wide as the badge it stands for, so the names do not move.
        Modifier.size(width = side * 0.86f, height = side).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.material3.Icon(BadoIcons.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
    }
}

/** While the phone's folders are looked through for the first time: before, the list was simply empty. */
@Composable
private fun Scanning() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.material3.CircularProgressIndicator()
        Text(stringResource(R.string.home_scanning), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}

/** An empty list that has a reason ([text]) and, with [onAction], a way out of it ([action]). */
@Composable
private fun NothingHere(text: String, action: String, onAction: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (onAction != null) BadoButton(action, onClick = onAction)
    }
}

/** Above the trash's list: what it is, access, how many files and "Empty trash". */
@Composable
private fun TrashHeader(inTrash: List<TrashedFile>, access: Boolean, busy: Boolean, onAskAccess: () -> Unit, onEmpty: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            stringResource(R.string.trash_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        if (!access) {
            Card(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.trash_needs_access), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onAskAccess) { Text(stringResource(R.string.all_files_button)) }
                }
            }
        }
        if (inTrash.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(R.plurals.trash_count, inTrash.size, inTrash.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                TextButton(onClick = onEmpty, enabled = !busy) {
                    Text(stringResource(R.string.trash_empty), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

/** One file in the trash: its name, the folder it came from, size and days left; "Restore" and "Delete permanently". */
@Composable
private fun TrashRow(item: TrashedFile, enabled: Boolean, onRestore: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val restoreLabel = stringResource(R.string.trash_restore)
    val deleteLabel = stringResource(R.string.delete_permanent_confirm)
    val days = FileNames.daysLeft(item.expiresAt, System.currentTimeMillis())
    val left = when {
        days < 0 -> null
        days == 0 -> stringResource(R.string.trash_last_day)
        else -> pluralStringResource(R.plurals.trash_days_left, days, days)
    }
    val size = if (item.size >= 0) Formatter.formatShortFileSize(context, item.size) else null
    val details = listOfNotNull(item.folder, size, left).joinToString(" · ")
    val ext = FileNames.extension(item.name).uppercase(Locale.ROOT)
    Row(
        Modifier.fillMaxWidth()
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction(restoreLabel) { onRestore(); true },
                    CustomAccessibilityAction(deleteLabel) { onDelete(); true },
                )
            }
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ext == "UDF") KindBadge("UDF", UDF_COLOR) else KindBadge(item.kind.badge(), item.kind.color())
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            // The whole name, extension included: the trash is not filtered by type.
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onRestore, enabled = enabled) { Text(restoreLabel) }
        IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.described(deleteLabel)) {
            androidx.compose.material3.Icon(BadoIcons.Trash, null, tint = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
internal fun KindBadge(text: String, color: Color, small: Boolean = false) {
    val side = if (small) 30.dp else 44.dp
    Box(
        Modifier.size(width = side * 0.86f, height = side).clip(
            androidx.compose.foundation.shape.CutCornerShape(topEnd = if (small) 5.dp else 8.dp),
        ).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = remember(color) { readableInk(Color.White, color) },
            fontWeight = FontWeight.Bold,
            // A fixed-size mark: its letters keep their size at large font settings instead of spilling out
            // (the extension is also written, at the person's size, beside it).
            fontSize = with(LocalDensity.current) { (if (small) (if (text.length > 1) 8 else 13) else (if (text.length > 1) 12 else 20)).dp.toSp() },
            maxLines = 1,
        )
    }
}

/**
 * Beside "Search in files": a running search's progress (with "Cancel"), or else the background
 * preparation of the index (Settings: search inside files). [progress] and [indexing] are read
 * here, so the step after each file read recomposes only this.
 */
@Composable
private fun RowScope.ContentSearchProgress(searching: Boolean, progress: () -> Pair<Int, Int>?, indexing: () -> Pair<Int, Int>?, onCancel: () -> Unit) {
    if (searching) {
        val p = progress()
        Spacer(Modifier.width(8.dp))
        if (p != null) {
            androidx.compose.material3.LinearProgressIndicator(progress = { p.first.toFloat() / p.second.coerceAtLeast(1) }, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.search_contents_progress, p.first, p.second), style = MaterialTheme.typography.labelSmall)
        } else {
            Spacer(Modifier.weight(1f))
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
    } else {
        val ix = indexing() ?: return
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.search_index_preparing, ix.first, ix.second),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EmptyState(engineVersion: String) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.no_recent_files), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.privacy_note),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.engine_version, engineVersion),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

    }
}

/** A soft, pill-shaped search field. */
@Composable
private fun SearchPill(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val searchLabel = stringResource(R.string.search_files)
    val keyboard = LocalSoftwareKeyboardController.current
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        // The keyboard's "Search" puts it away, so the whole list can be seen.
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = modifier.fillMaxWidth().described(searchLabel),
        decorationBox = { input ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.medium)
                    .background(colors.surfaceContainerLow).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_desk_search), null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(searchLabel, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant, modifier = Modifier.decorative())
                    input()
                }
                if (query.isNotEmpty()) {
                    BadoIconButton(BadoIcons.Close, stringResource(R.string.a11y_clear_search), onClick = { onChange("") }, tint = colors.onSurfaceVariant)
                }
            }
        },
    )
}

private data class LibraryShortcut(val icon: Int, val label: Int, val run: () -> Unit)

@Composable
private fun QuickTile(action: LibraryShortcut, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxHeight().clickable(role = Role.Button, onClick = action.run)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(action.icon), null, tint = colors.primary)
        Text(stringResource(action.label), style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center, color = colors.onSurface)
    }
}

/** Set where a document is drawn as a grid tile rather than a list row. */
private val LocalDocumentTile = androidx.compose.runtime.staticCompositionLocalOf { false }

/** A document in the home grid: its badge and ⋮ on top, the name on two lines, the details below. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DocumentTile(file: HomeItem, dates: FileDates, onOpen: () -> Unit, actions: List<RowAction>, onMore: () -> Unit, chosen: Boolean, onHold: () -> Unit, holdLabel: String?) {
    val context = LocalContext.current
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").uppercase(Locale.ROOT) }
    val details = remember(ext, file.size, file.date, file.folder, dates) {
        val size = if (file.size >= 0) Formatter.formatShortFileSize(context, file.size) else null
        listOfNotNull(size, dates.label(file.date), file.folder).filter { it.isNotEmpty() }.joinToString(" · ")
    }
    Column(
        Modifier.fillMaxWidth()
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = holdLabel)
            .semantics {
                selected = chosen
                customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } }
            }
            .padding(start = 14.dp, top = 12.dp, bottom = 14.dp, end = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (chosen) ChosenMark(44.dp) else if (ext == "UDF") KindBadge("UDF", UDF_COLOR) else KindBadge(file.kind.badge(), file.kind.color())
            Spacer(Modifier.weight(1f))
            BadoMoreButton(onClick = onMore)
        }
        Spacer(Modifier.height(10.dp))
        Text(file.name.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 10.dp))
        Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 10.dp))
        if (file.progress > 0) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            val fill = MaterialTheme.colorScheme.primary
            Box(Modifier.padding(top = 8.dp, end = 10.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(file.progress.coerceIn(0, 100) / 100f).background(fill))
            }
        }
    }
}

/**
 * A new workbook that was never saved and left a recovery copy (the app was ended while it was
 * open): "Restore" opens it as a new workbook again (no file; "Save" asks where), "Discard" asks
 * before deleting the copy. The copy's time says how recent it is.
 */
@Composable
private fun UnsavedNewCard(copy: RecoveryStore.Copy, onRestore: () -> Unit, onDiscard: () -> Unit, modifier: Modifier = Modifier) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val time = remember(copy, configuration) {
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(java.util.Date(copy.savedAt))
    }
    BadoCard(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ImageVector.vectorResource(R.drawable.ic_desk_sheet), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(stringResource(R.string.recovery_new_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.recovery_new_time, time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
            BadoButton(stringResource(R.string.recovery_discard), onClick = onDiscard, kind = BadoButtonKind.DANGER)
            BadoButton(stringResource(R.string.recovery_restore), onClick = onRestore, kind = BadoButtonKind.QUIET)
        }
    }
}
