package org.mobileofficefree.app

import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
private enum class HomeTab(val label: Int, val icon: Int, val kind: DocumentKind?) {
    ALL(R.string.tab_home, R.drawable.ic_desk_library, null),
    WORD(R.string.tab_word, R.drawable.ic_desk_word, DocumentKind.WORD),
    SHEET(R.string.tab_excel, R.drawable.ic_desk_sheet, DocumentKind.SHEET),
    SLIDES(R.string.tab_powerpoint, R.drawable.ic_desk_slides, DocumentKind.SLIDES),
    PDF(R.string.tab_pdf, R.drawable.ic_desk_pdf, DocumentKind.PDF),
}

/** One colour per document family, used for badges and tabs. */
fun DocumentKind.color(): Color = when (this) {
    DocumentKind.WORD -> Color(0xFF2B6CD4)
    DocumentKind.SHEET -> Color(0xFF1E8E4E)
    DocumentKind.SLIDES -> Color(0xFFD0581F)
    DocumentKind.PDF -> Color(0xFFD03A35)
    DocumentKind.CAD -> Color(0xFF0E8FA8)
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

private val UDF_COLOR = Color(0xFFB71C1C)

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

/** One entry of a row's ⋮ menu, also offered to TalkBack as a custom action of the row. */
private class RowAction(val label: String, val destructive: Boolean = false, val run: () -> Unit)

private val searchableKinds = setOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.PDF, DocumentKind.TEXT)

/** Families whose screen has an editing mode of its own ("Edit" opens straight into it; a sheet is always editable). */
private val editableKinds = setOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.TEXT)

@Composable
fun HomeScreen(home: HomeViewModel, onOpen: (Uri) -> Unit, onEdit: (Uri) -> Unit, onNewSheet: () -> Unit, onDiagnostics: () -> Unit, engineVersion: String, onNeedEngineVersion: () -> Unit, reading: ReadingSettings) {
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
    BackHandler(enabled = chosen.isNotEmpty() || query.isNotEmpty()) {
        if (chosen.isNotEmpty()) chosen = emptyList() else home.query = ""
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
        }
        reloadRecents()
        home.changes++
    }
    FileActionDialogs(actions)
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
    val family = remember(items, current, extra) {
        items.filter {
            (current.kind == null || it.kind == current.kind) &&
                (current.kind != null || extra == null || extra.matches(it))
        }
    }
    val shown = remember(family, needle, sort) {
        (if (needle.isEmpty()) family else family.filter { needle in it.foldedName }).sortedBy(sort)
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
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Scaffold(
        modifier = Modifier.imePadding(),
        floatingActionButton = {
            // Hidden while rows are chosen: the selection bar's actions take its place.
            if (chosen.isEmpty() && !keyboardOpen) Box {
                ExtendedFloatingActionButton(onClick = { newMenu = true }, text = { Text(stringResource(R.string.new_document)) }, icon = { Text("＋", fontSize = 20.sp, modifier = Modifier.decorative()) })
                DropdownMenu(expanded = newMenu, onDismissRequest = { newMenu = false }) {
                    DropdownMenuItem(leadingIcon = { Icon(painterResource(R.drawable.ic_desk_word), null) }, text = { Text(stringResource(R.string.new_word)) }, onClick = {
                        newMenu = false
                        newKind = "docx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_word_name), "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    })
                    DropdownMenuItem(leadingIcon = { Icon(painterResource(R.drawable.ic_desk_sheet), null) }, text = { Text(stringResource(R.string.new_spreadsheet)) }, onClick = {
                        newMenu = false
                        onNewSheet()
                    })
                    DropdownMenuItem(leadingIcon = { Icon(painterResource(R.drawable.ic_desk_slides), null) }, text = { Text(stringResource(R.string.new_slides)) }, onClick = {
                        newMenu = false
                        newKind = "pptx"
                        newTemplate = null
                        newFile.launch(CreateFile.Request(resources.getString(R.string.new_slides_name), "application/vnd.openxmlformats-officedocument.presentationml.presentation"))
                    })
                    DropdownMenuItem(leadingIcon = { Icon(painterResource(R.drawable.ic_desk_library), null) }, text = { Text(stringResource(R.string.new_from_template)) }, onClick = {
                        newMenu = false
                        templatePicker = true
                    })
                }
            }
        },
        bottomBar = {
            if (chosen.isNotEmpty()) {
                // Chosen rows: share or delete them, rename, copy or look at one, combine the PDFs
                // among them, or let them go. The tool bar keeps clear of the navigation bar
                // (three-button navigation draws over an edge-to-edge app otherwise).
                val pdfs = chosen.filter { it.kind == DocumentKind.PDF }
                val one = chosen.singleOrNull()
                Column {
                    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.selected_count, chosen.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { chosen = emptyList() }) { Text(stringResource(R.string.cancel)) }
                        }
                    }
                    SoftToolbar {
                        ToolItem("⤴", stringResource(R.string.share)) {
                            actions.share(chosen.map { it.target() })
                            chosen = emptyList()
                        }
                        if (one != null) {
                            ToolItem("✎", stringResource(R.string.file_rename)) { actions.rename(one.target()) }
                            ToolItem("⧉", stringResource(R.string.file_duplicate)) {
                                actions.duplicate(one.target())
                                chosen = emptyList()
                            }
                            ToolItem("ⓘ", stringResource(R.string.file_info)) { actions.details(one.target()) }
                        }
                        if (pdfs.isNotEmpty()) {
                            ToolItem("📑", stringResource(R.string.merge_selected), enabled = pdfs.size >= 2) {
                                mergePdfs.with(pdfs.map { it.uri to it.name })
                                chosen = emptyList()
                            }
                        }
                        ToolItem("🗑", stringResource(R.string.delete)) { actions.delete(chosen.map { it.target() }) }
                    }
                }
            } else if (!keyboardOpen) NavigationBar {
                HomeTab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = i == tab,
                        onClick = { home.tab = i },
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
                    IconButton(onClick = { showSettings = true }) {
                        Icon(painterResource(R.drawable.ic_desk_tune), stringResource(R.string.settings), tint = colors.onPrimaryContainer)
                    }
                }
                SearchPill(query, onChange = { home.query = it }, modifier = Modifier.padding(top = 6.dp))
            }
            // A rename, copy or delete at work (each runs off the main thread).
            if (actions.busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            // Searching inside the files: started on purpose (it reads them), answered as it goes.
            // Each search belongs to the current text, source and family. Changing any of
            // them cancels the reader and disposes its results, including during a device rescan.
            var contentResult by remember(query, current, source, extra, family) { mutableStateOf<ContentSearch.Result?>(null) }
            var contentProgress by remember(query, current, source, extra, family) { mutableStateOf<Pair<Int, Int>?>(null) }
            var searching by remember(query, current, source, extra, family) { mutableStateOf(false) }
            LaunchedEffect(query, current, source, extra, family, searching) {
                if (!searching) return@LaunchedEffect
                val docs = family.filter { it.kind in searchableKinds }
                    .map { ContentSearch.Doc(it.uri, it.name, it.size, it.date) }
                contentResult = ContentSearch.search(context, docs, query) { at, of -> contentProgress = at to of }
                searching = false
            }
            if (needle.length >= 2) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    val p = contentProgress
                    if (searching) {
                        if (p != null) {
                            androidx.compose.material3.LinearProgressIndicator(progress = { p.first.toFloat() / p.second.coerceAtLeast(1) }, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.search_contents_progress, p.first, p.second), style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = { searching = false }) { Text(stringResource(R.string.cancel)) }
                    } else {
                        TextButton(onClick = {
                            contentResult = null
                            contentProgress = null
                            searching = true
                        }) { Text(stringResource(R.string.search_contents)) }
                    }
                }
            }
            // Everything below the search scrolls together, so the list gets the screen; a new tab,
            // source, filter or sort starts at its top.
            val listState = remember(tab, source, extraName, sort, needle) { home.listStateFor(listOf(tab, source, extraName, sort, needle)) }
            val windowWidth = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() }
            val columns = if (windowWidth >= 720.dp) 2 else 1
            val openLabel = stringResource(R.string.file_open)
            val editLabel = stringResource(R.string.edit)
            val renameLabel = stringResource(R.string.file_rename)
            val duplicateLabel = stringResource(R.string.file_duplicate)
            val shareLabel = stringResource(R.string.share)
            val openWithLabel = stringResource(R.string.file_open_with)
            val infoLabel = stringResource(R.string.file_info)
            val selectLabel = stringResource(R.string.file_select)
            val forgetLabel = stringResource(R.string.remove_from_list)
            val deleteLabel = stringResource(R.string.delete)
            val forgets = source == 1 || !listsDevice
            val docRow: @Composable (HomeItem) -> Unit = { f ->
                val open = {
                    FileInfo.rememberName(f.uri, f.name)
                    onOpen(f.uri)
                }
                val rowActions = run {
                    val t = f.target()
                    buildList {
                        add(RowAction(openLabel) { open() })
                        if (f.kind in editableKinds) {
                            add(RowAction(editLabel) {
                                FileInfo.rememberName(f.uri, f.name)
                                onEdit(f.uri)
                            })
                        }
                        add(RowAction(renameLabel) { actions.rename(t) })
                        add(RowAction(duplicateLabel) { actions.duplicate(t) })
                        add(RowAction(shareLabel) { actions.share(listOf(t)) })
                        add(RowAction(openWithLabel) { actions.openWith(t) })
                        add(RowAction(infoLabel) { actions.details(t) })
                        add(RowAction(selectLabel) { chosen = chosen.filter { it.uri != f.uri } + f })
                        if (forgets) {
                            add(RowAction(forgetLabel) {
                                recents.forget(f.uri)
                                reloadRecents()
                            })
                        }
                        add(RowAction(deleteLabel, destructive = true) { actions.delete(listOf(t)) })
                    }
                }
                DocumentRow(
                    file = f,
                    compact = appearance.compact,
                    dateFormat = shortDate,
                    chosen = chosen.any { it.uri == f.uri },
                    onOpen = {
                        if (chosen.isNotEmpty()) {
                            // Choosing: a tap adds or removes the row.
                            chosen = if (chosen.any { it.uri == f.uri }) chosen.filter { it.uri != f.uri } else chosen + f
                        } else {
                            open()
                        }
                    },
                    onHold = { if (chosen.none { it.uri == f.uri }) chosen = chosen + f },
                    holdLabel = selectLabel,
                    actions = rowActions,
                )
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
                if (!keyboardOpen) item(key = "header") {
                    Column {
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
                                    FilterChip(
                                        selected = extra == f,
                                        onClick = { home.extraName = if (extra == f) null else f.name },
                                        label = { Text(stringResource(f.label)) },
                                    )
                                }
                            }
                        }
                        Segmented(
                            listOf(stringResource(R.string.all_documents), stringResource(R.string.recently_opened)),
                            source,
                            { home.source = it },
                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                        if (shown.isNotEmpty()) {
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
                                    TextButton(onClick = { sortMenu = true }) {
                                        Text(stringResource(R.string.sort_by, stringResource(sort.label)) + " ▾")
                                    }
                                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                                        for (s in HomeSort.entries) {
                                            DropdownMenuItem(
                                                text = { Text((if (s == sort) "✓ " else "") + stringResource(s.label)) },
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
                                            }, modifier = Modifier.described(stringResource(R.string.a11y_remove))) { Text("✕") }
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
                contentResult?.let { result ->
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
                            if (result.examined < result.total) Text(stringResource(R.string.search_contents_limited, hits.size), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    items(hits, key = { "hit:" + it.uri }) { hit ->
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    FileInfo.rememberName(hit.uri, hit.name)
                                    onOpen(hit.uri)
                                }.padding(8.dp),
                        ) {
                            Text(hit.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hit.snippet, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (shown.isEmpty() && contentResult == null && !searching) {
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
                this.itemsIndexed(shown.chunked(columns), key = { _, g -> g.first().uri.toString() }) { chunk, group ->
                    // The row's place in the list (rows are chunked by the column count).
                    val i = chunk * columns
                    if (columns == 1) {
                        val f = group.first()
                        val r = MaterialTheme.shapes.large.topStart
                        val flat = androidx.compose.foundation.shape.CornerSize(0.dp)
                        val top = if (i == 0) r else flat
                        val bottom = if (i == shown.lastIndex) r else flat
                        val shape = RoundedCornerShape(top, top, bottom, bottom)
                        Column(Modifier.padding(horizontal = 16.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                            docRow(f)
                            if (i < shown.lastIndex) HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    } else {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (f in group) {
                                Box(Modifier.weight(1f).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerLow)) { docRow(f) }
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
private fun DocumentRow(file: HomeItem, compact: Boolean, dateFormat: DateFormat, onOpen: () -> Unit, actions: List<RowAction>, chosen: Boolean = false, onHold: () -> Unit = {}, holdLabel: String? = null) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val ext = remember(file.name) { file.name.substringAfterLast('.', "").uppercase(Locale.ROOT) }
    // Formatted once per row, not on every recomposition while the list scrolls.
    val details = remember(ext, file.size, file.date, dateFormat) {
        val size = if (file.size >= 0) Formatter.formatShortFileSize(context, file.size) else null
        listOfNotNull(ext, size, dateFormat.format(Date(file.date))).joinToString(" · ")
    }
    Column(
        Modifier.fillMaxWidth()
            .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = holdLabel)
            // TalkBack: the ⋮ menu's entries are also the row's actions (rename, delete…).
            .semantics {
                selected = chosen
                customActions = actions.map { a -> CustomAccessibilityAction(a.label) { a.run(); true } }
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = if (compact) 2.dp else 9.dp, bottom = if (compact) 2.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // UYAP documents read as Word files but are a family of their own to people.
            if (chosen) {
                Box(Modifier.size(if (compact) 30.dp else 44.dp).clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Text("✓", color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.decorative())
                }
            } else if (ext == "UDF") KindBadge("UDF", UDF_COLOR, compact) else KindBadge(file.kind.badge(), file.kind.color(), compact)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(file.name.substringBeforeLast('.'), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.described(stringResource(R.string.a11y_more))) { Text("⋮", fontSize = 22.sp) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    for (a in actions) {
                        if (a.destructive) HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(a.label, color = if (a.destructive) MaterialTheme.colorScheme.error else Color.Unspecified) },
                            onClick = {
                                menu = false
                                a.run()
                            },
                        )
                    }
                }
            }
        }
        if (file.progress > 0) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { file.progress.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                gapSize = 0.dp, drawStopIndicator = {},
            )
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
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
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
                    IconButton(onClick = { onChange("") }, modifier = Modifier.described(stringResource(R.string.a11y_clear_search))) {
                        Text("×", fontSize = 22.sp, modifier = Modifier.decorative())
                    }
                }
            }
        },
    )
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
