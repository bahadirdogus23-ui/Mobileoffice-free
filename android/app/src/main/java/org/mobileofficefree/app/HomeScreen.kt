package org.mobileofficefree.app

import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import android.Manifest
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.text.format.Formatter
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bottom tabs: all recent files, then one per document family. */
private enum class HomeTab(val label: Int, val badge: String, val kind: DocumentKind?) {
    ALL(R.string.tab_home, "⌂", null),
    WORD(R.string.tab_word, "W", DocumentKind.WORD),
    SHEET(R.string.tab_excel, "X", DocumentKind.SHEET),
    SLIDES(R.string.tab_powerpoint, "P", DocumentKind.SLIDES),
    PDF(R.string.tab_pdf, "PDF", DocumentKind.PDF),
}

/** One colour per document family, used for badges and tabs. */
fun DocumentKind.color(): Color = when (this) {
    DocumentKind.WORD -> Color(0xFF2B6CD4)
    DocumentKind.SHEET -> Color(0xFF1A7F45)
    DocumentKind.SLIDES -> Color(0xFFBF4E17)
    DocumentKind.PDF -> Color(0xFFD03A35)
    DocumentKind.CAD -> Color(0xFF0B7A90)
    DocumentKind.IMAGE -> Color(0xFF8E44AD)
    DocumentKind.TEXT -> Color(0xFF546E7A)
    DocumentKind.ARCHIVE -> Color(0xFF8D6E63)
    DocumentKind.INVOICE -> Color(0xFF3949AB)
    DocumentKind.OTHER -> Color(0xFF6B7280)
}

internal fun DocumentKind.badge(): String = when (this) {
    DocumentKind.WORD -> "W"
    DocumentKind.SHEET -> "X"
    DocumentKind.SLIDES -> "P"
    DocumentKind.PDF -> "PDF"
    DocumentKind.CAD -> "DWG"
    DocumentKind.IMAGE -> "IMG"
    DocumentKind.TEXT -> "TXT"
    DocumentKind.ARCHIVE -> "ZIP"
    DocumentKind.INVOICE -> "FTR"
    DocumentKind.OTHER -> "?"
}

internal val UDF_COLOR = Color(0xFFB71C1C)

/** Quick filters on the home tab for the families the bottom tabs do not have. */
private enum class ExtraFilter(val label: Int) {
    UDF(R.string.filter_udf),
    INVOICE(R.string.filter_invoice),
    CAD(R.string.filter_cad),
    ARCHIVE(R.string.filter_archive),
    TEXT(R.string.filter_text);

    fun matches(item: HomeItem): Boolean = when (this) {
        UDF -> item.name.endsWith(".udf", ignoreCase = true)
        INVOICE -> item.kind == DocumentKind.INVOICE
        CAD -> item.kind == DocumentKind.CAD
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
) {
    /** The name folded for search, worked out once per row rather than on every keystroke. */
    val foldedName: String by lazy(LazyThreadSafetyMode.NONE) { name.searchFold() }

    fun target() = FileTarget(uri, name, kind, size, date)
}

/** A row's file action as TalkBack offers it (a custom action of the row); the same list as the row's ⋮ sheet. */
private class RowAction(val label: String, val run: () -> Unit)

/** Actions after which the selection bar lets the selected rows go. */
private val releasesSelection = setOf(FileAction.OPEN, FileAction.EDIT, FileAction.SHARE, FileAction.OPEN_WITH, FileAction.DUPLICATE, FileAction.MERGE, FileAction.FORGET)

/** The "source" segment that shows the app's view of Android's trash (after "All documents" and "Recently opened"). */
private const val SOURCE_TRASH = 2

@Composable
fun HomeScreen(home: HomeViewModel, onOpen: (Uri) -> Unit, onEdit: (Uri) -> Unit, onNewSheet: () -> Unit, onDiagnostics: () -> Unit, engineVersion: String, onNeedEngineVersion: () -> Unit, reading: ReadingSettings) {
    val context = LocalContext.current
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
    var chosen by remember { mutableStateOf<List<HomeItem>>(emptyList()) }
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
            FileAction.RENAME -> first?.let { actions.rename(it.target()) }
            FileAction.DUPLICATE -> first?.let { actions.duplicate(it.target()) }
            FileAction.MERGE -> mergePdfs.with(files.map { it.uri to it.name })
            FileAction.DETAILS -> first?.let { actions.details(it.target()) }
            FileAction.SELECT -> chosen = chosen.filter { c -> files.none { it.uri == c.uri } } + files
            FileAction.FORGET -> {
                files.forEach { recents.forget(it.uri) }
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
    var showSettings by remember { mutableStateOf(false) }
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
    val scan = rememberScanner(onOpen)
    // "New": a blank Word document or presentation written where the person chooses, then opened.
    var newMenu by remember { mutableStateOf(false) }
    var newKind by remember { mutableStateOf("docx") }
    // A template chosen under New → From a template (null: a blank file).
    var newTemplate by remember { mutableStateOf<String?>(null) }
    var templatePicker by remember { mutableStateOf(false) }
    val newScope = rememberCoroutineScope()
    val resources = androidx.compose.ui.platform.LocalResources.current
    val newFile = rememberLauncherForActivityResult(CreateFile()) { dest ->
        if (dest == null) return@rememberLauncherForActivityResult
        val ext = newKind
        val template = newTemplate
        newScope.launch {
            val ok = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bytes = if (template != null) org.mobileofficefree.engine.templateDocument(template) else org.mobileofficefree.engine.blankDocument(ext)
                    context.contentResolver.openOutputStream(dest, "wt")?.use { it.write(bytes) } ?: error("cannot write")
                }
            }
            ok.fold(
                onSuccess = { onOpen(dest) },
                onFailure = { android.widget.Toast.makeText(context, resources.getString(R.string.save_failed, it.message ?: ""), android.widget.Toast.LENGTH_LONG).show() },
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
        if (firstResume[0]) firstResume[0] = false else home.refresh++
        onPauseOrDispose { }
    }
    // With "All files access" the whole device is listed; without it, the folders the person picked.
    val listsDevice = access || folders.isNotEmpty()
    // "Remove from list" applies to recently opened files (and to the list without device access).
    val forgets = source == 1 || !listsDevice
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
        if (list != home.device) home.device = list
        home.scannedGeneration = generation
        home.scannedFor = key
    }

    val current = HomeTab.entries[tab]
    // Built again only when a list changes, not on every recomposition (choosing rows, menus,
    // search progress): the device list can hold thousands of files.
    val listsDeviceNow = source == 0 && listsDevice
    val items = remember(files, device, listsDeviceNow) {
        val recent = files.orEmpty()
        if (listsDeviceNow) {
            val progressOf = recent.associate { it.uri to it.progress }
            device.orEmpty().map { HomeItem(it.uri, it.name, it.kind, it.size, it.modifiedAt, progressOf[it.uri] ?: 0) }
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
    val shown = remember(items, current, extra, needle, sort) {
        items.filter {
            (current.kind == null || it.kind == current.kind) &&
                (current.kind != null || extra == null || extra.matches(it)) &&
                (needle.isEmpty() || needle in it.foldedName)
        }.sortedBy(sort)
    }
    // One date format for every row (made again when the configuration, and so the language, changes).
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val shortDate = remember(configuration) { DateFormat.getDateInstance(DateFormat.SHORT) }

    if (templatePicker) {
        TemplatePicker(onDismiss = { templatePicker = false }) { t ->
            templatePicker = false
            newKind = t.ext
            newTemplate = t.id
            val mime = if (t.ext == "xlsx") "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            newFile.launch(CreateFile.Request("${t.fileName}.${t.ext}", mime))
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(actions.snackbar) },
        floatingActionButton = {
            // Hidden while rows are chosen: the selection bar's actions take its place.
            if (chosen.isEmpty()) Box {
                BadoFab(stringResource(R.string.new_document), BadoIcons.Plus, onClick = { newMenu = true })
                DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                    BadoMenuItem(stringResource(R.string.new_word), icon = BadoIcons.Document, onClick = {
                        newMenu = false
                        newKind = "docx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_word_name), "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    })
                    BadoMenuItem(stringResource(R.string.new_spreadsheet), icon = BadoIcons.Sheet, onClick = {
                        newMenu = false
                        onNewSheet()
                    })
                    BadoMenuItem(stringResource(R.string.new_slides), icon = BadoIcons.Slides, onClick = {
                        newMenu = false
                        newKind = "pptx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_slides_name), "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
                    })
                    BadoMenuItem(stringResource(R.string.new_from_template), icon = BadoIcons.Template, onClick = {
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
            } else NavigationBar {
                HomeTab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = i == tab,
                        onClick = { home.tab = i },
                        icon = { if (t.kind == null) androidx.compose.material3.Icon(BadoIcons.Home, null) else KindBadge(t.badge, t.kind.color(), small = true) },
                        label = { Text(stringResource(t.label), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // Large title and settings, as iPhone screens open.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 20.dp, top = 18.dp, end = 12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.home_title), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        stringResource(R.string.home_tagline),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                    )
                }
                BadoIconButton(BadoIcons.Settings, stringResource(R.string.settings), onClick = { showSettings = true }, tonal = true)
            }
            // Search, as a soft pill.
            SearchPill(query, onChange = { home.query = it }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
            // A rename, copy or delete at work (each runs off the main thread).
            if (actions.busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            // Searching inside the files: started on purpose (it reads them), answered as it goes.
            var contentHits by remember(query, tab) { mutableStateOf<List<ContentSearch.Hit>?>(null) }
            var contentProgress by remember(query, tab) { mutableStateOf<Pair<Int, Int>?>(null) }
            var contentRun by remember(query, tab) { mutableIntStateOf(0) }
            LaunchedEffect(contentRun) {
                if (contentRun == 0) return@LaunchedEffect
                val searchable = setOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.PDF, DocumentKind.TEXT)
                val docs = items.filter { (current.kind == null || it.kind == current.kind) && it.kind in searchable }
                    .map { ContentSearch.Doc(it.uri, it.name, it.size, it.date) }
                contentHits = ContentSearch.search(context, docs, query) { at, of -> contentProgress = at to of }
                contentProgress = null
            }
            if (needle.length >= 2 && source != SOURCE_TRASH) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val p = contentProgress
                    if (p != null) {
                        androidx.compose.material3.LinearProgressIndicator(progress = { p.first.toFloat() / p.second.coerceAtLeast(1) }, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.search_contents_progress, p.first, p.second), style = MaterialTheme.typography.labelSmall)
                    } else {
                        BadoToolButton(stringResource(R.string.search_contents), onClick = { contentRun++ }, icon = BadoIcons.SearchText)
                    }
                }
            }
            // Everything below the search scrolls together, so the list gets the screen; a new tab,
            // source, filter or sort starts at its top.
            val listState = remember(tab, source, extraName, sort) { home.listStateFor(listOf(tab, source, extraName, sort)) }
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
                    dateFormat = shortDate,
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
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
                item(key = "header") {
                    Column {
                        // Quick actions: lively tiles.
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            QuickTile(BadoIcons.Camera, stringResource(R.string.scan), TileTone.PRIMARY, Modifier.weight(1f), scan)
                            QuickTile(BadoIcons.Image, stringResource(R.string.images_to_pdf), TileTone.TERTIARY, Modifier.weight(1f), imagesToPdf)
                            QuickTile(BadoIcons.Merge, stringResource(R.string.merge_short), TileTone.SECONDARY, Modifier.weight(1f), mergePdfs.pick)
                            QuickTile(BadoIcons.Folder, stringResource(R.string.open_short), TileTone.PRIMARY, Modifier.weight(1f)) { pick.launch(DocumentKind.openableTypes) }
                        }
                        Spacer(Modifier.height(10.dp))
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
                                    stringResource(R.string.documents_count, shown.size),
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
                        if (source == 0 && !access) {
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
                        if (current.kind == DocumentKind.SHEET) {
                            OutlinedButton(onClick = onNewSheet, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                                Text(stringResource(R.string.new_spreadsheet))
                            }
                        }
                    }
                }
                contentHits?.takeIf { source != SOURCE_TRASH }?.let { hits ->
                    item(key = "content-hits") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(
                                if (hits.isEmpty()) stringResource(R.string.search_contents_none) else stringResource(R.string.search_contents_found, hits.size),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            for (h in hits) {
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                        FileInfo.rememberName(h.uri, h.name)
                                        onOpen(h.uri)
                                    }.padding(vertical = 8.dp, horizontal = 4.dp),
                                ) {
                                    Text(h.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(h.snippet, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                        val r = 16.dp
                        val last = trashShown.lastIndex
                        val shape = RoundedCornerShape(topStart = if (i == 0) r else 0.dp, topEnd = if (i == 0) r else 0.dp, bottomStart = if (i == last) r else 0.dp, bottomEnd = if (i == last) r else 0.dp)
                        Column(Modifier.padding(horizontal = 16.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                            TrashRow(t, enabled = !actions.busy, onRestore = { actions.restore(listOf(t.uri)) }, onDelete = { actions.purge(listOf(t)) })
                            if (i < last) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
                if (source != SOURCE_TRASH && shown.isEmpty()) {
                    item(key = "empty") {
                        if (shown.isEmpty() && needle.isNotEmpty()) {
                            Text(
                                stringResource(R.string.no_search_results, query.trim()),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        } else if (shown.isEmpty() && files != null && !(source == 0 && listsDevice && device == null)) {
                            LaunchedEffect(Unit) { onNeedEngineVersion() }
                            EmptyState(engineVersion)
                        }
                    }
                }
                // A wide screen (tablet, unfolded phone, landscape) shows the files in two columns.
                if (source != SOURCE_TRASH) this.itemsIndexed(shown.chunked(columns), key = { _, g -> g.first().uri.toString() }) { chunk, group ->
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
                item(key = "support") { SupportCard(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) }
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DocumentRow(file: HomeItem, dateFormat: DateFormat, onOpen: () -> Unit, actions: List<RowAction>, onMore: () -> Unit, chosen: Boolean = false, onHold: () -> Unit = {}, holdLabel: String? = null) {
    if (LocalDocumentTile.current) {
        DocumentTile(file, dateFormat, onOpen, actions, onMore, chosen, onHold, holdLabel)
        return
    }
    val context = LocalContext.current
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").uppercase(Locale.ROOT) }
    // Formatted once per row, not on every recomposition while the list scrolls.
    val details = remember(ext, file.size, file.date, dateFormat) {
        val size = if (file.size >= 0) Formatter.formatShortFileSize(context, file.size) else null
        listOfNotNull(ext, size, dateFormat.format(Date(file.date))).joinToString(" · ")
    }
    Row(
        Modifier.fillMaxWidth()
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = holdLabel)
            // TalkBack: the ⋮ sheet's entries are also the row's actions (rename, delete…).
            .semantics { customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } } }
            .padding(horizontal = 16.dp, vertical = Bado.spacing.rowPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // UYAP documents read as Word files but are a family of their own to people.
        if (ext == "UDF") KindBadge("UDF", UDF_COLOR) else KindBadge(file.kind.badge(), file.kind.color())
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    details,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (file.progress > 0) {
                // How far it was read: a thin bar under the name.
                val track = MaterialTheme.colorScheme.surfaceVariant
                val fill = MaterialTheme.colorScheme.primary
                Box(Modifier.padding(top = 6.dp).width(96.dp).height(3.dp).clip(RoundedCornerShape(50)).background(track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(file.progress.coerceIn(0, 100) / 100f).background(fill))
                }
            }
        }
        // The file's actions as a sheet (FileActionSheet), the same as the selection bar's "More".
        BadoMoreButton(onClick = onMore)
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
    val side = if (small) 26.dp else 44.dp
    Box(
        Modifier.size(side).background(color, if (small) Bado.shapes.small else Bado.shapes.leaf),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            // A fixed-size mark: its letters keep their size at large font settings instead of spilling out
            // (the extension is also written, at the person's size, beside it).
            fontSize = with(LocalDensity.current) { (if (small) (if (text.length > 1) 8 else 13) else (if (text.length > 1) 12 else 20)).dp.toSp() },
            maxLines = 1,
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
        Spacer(Modifier.height(24.dp))
        SupportCard()
    }
}

/** A soft, pill-shaped search field. */
@Composable
private fun SearchPill(query: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(Bado.shapes.control).background(colors.surfaceVariant).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Icon(BadoIcons.Search, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(stringResource(R.string.search_files), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            androidx.compose.material3.Icon(
                BadoIcons.Close,
                null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.clip(CircleShape).clickable(role = Role.Button) { onChange("") }.described(stringResource(R.string.a11y_clear_search)).padding(4.dp).size(18.dp),
            )
        }
    }
}

/** The Turkish starting documents (petition, CV, budget…) to make a new file from. */
@Composable
private fun TemplatePicker(onDismiss: () -> Unit, onPick: (org.mobileofficefree.engine.DocTemplate) -> Unit) {
    // Read off the main thread: the first engine call loads the native library.
    val templates by androidx.compose.runtime.produceState(emptyList<org.mobileofficefree.engine.DocTemplate>()) {
        value = withContext(Dispatchers.IO) { runCatching { org.mobileofficefree.engine.documentTemplates() }.getOrDefault(emptyList()) }
    }
    val turkish = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "tr"
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_from_template)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (t in templates) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(t) }.padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val kind = if (t.ext == "xlsx") DocumentKind.SHEET else DocumentKind.WORD
                        KindBadge(kind.badge(), kind.color(), small = true)
                        Spacer(Modifier.width(12.dp))
                        Text(if (turkish) t.titleTr else t.titleEn, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A quick action: a Bado icon on a leaf tile over its name, on a card. */
@Composable
private fun QuickTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tone: TileTone, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().clip(Bado.shapes.card).background(MaterialTheme.colorScheme.surfaceContainerLow).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BadoTile(icon, tone, size = 40.dp)
        // Large system font sizes: the name wraps to a second, centred line rather than spilling out.
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Set where a document is drawn as a grid tile rather than a list row. */
private val LocalDocumentTile = androidx.compose.runtime.staticCompositionLocalOf { false }

/** A document in the home grid: its badge and ⋮ on top, the name on two lines, the details below. */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DocumentTile(file: HomeItem, dateFormat: DateFormat, onOpen: () -> Unit, actions: List<RowAction>, onMore: () -> Unit, chosen: Boolean, onHold: () -> Unit, holdLabel: String?) {
    val context = LocalContext.current
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").uppercase(Locale.ROOT) }
    val details = remember(ext, file.size, file.date, dateFormat) {
        val size = if (file.size >= 0) Formatter.formatShortFileSize(context, file.size) else null
        listOfNotNull(size, dateFormat.format(Date(file.date))).joinToString(" · ")
    }
    Column(
        Modifier.fillMaxWidth()
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = holdLabel)
            .semantics { customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } } }
            .padding(start = 14.dp, top = 12.dp, bottom = 14.dp, end = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            if (ext == "UDF") KindBadge("UDF", UDF_COLOR) else KindBadge(file.kind.badge(), file.kind.color())
            Spacer(Modifier.weight(1f))
            BadoMoreButton(onClick = onMore)
        }
        Spacer(Modifier.height(10.dp))
        Text(file.name.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 10.dp))
        Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, modifier = Modifier.padding(end = 10.dp))
        if (file.progress > 0) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            val fill = MaterialTheme.colorScheme.primary
            Box(Modifier.padding(top = 8.dp, end = 10.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(50)).background(track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(file.progress.coerceIn(0, 100) / 100f).background(fill))
            }
        }
    }
}
