package org.mobileofficefree.app

import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.DropdownMenu
import androidx.activity.compose.rememberLauncherForActivityResult
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The files inside a ZIP; tapping one opens it in its viewer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArchiveScreen(vm: ArchiveViewModel, state: ArchiveUiState, onOpen: (android.net.Uri) -> Unit) {
    val context = LocalContext.current
    BackHandler { vm.close() }
    SavedFileOffer(vm.savedFile, vm::dismissSaved)
    // The file being saved out of the archive, while the system's save screen is up.
    var saving by remember { mutableStateOf<ArchiveEntry?>(null) }
    val saveEntry = rememberLauncherForActivityResult(CreateFile()) { uri ->
        val e = saving
        saving = null
        if (uri != null && e != null) vm.saveEntry(e, uri)
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        TopAppBar(
            title = {
                Column {
                    Text(state.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(pluralStringResource(R.plurals.archive_info, state.entries.size, state.entries.size), style = MaterialTheme.typography.bodySmall)
                }
            },
            navigationIcon = {
                IconButton(onClick = vm::close) {
                    Icon(BadoIcons.Back, contentDescription = stringResource(R.string.back))
                }
            },
            actions = {
                // The archive itself, as it is (nothing in it is ever changed by the app).
                BadoIconButton(BadoIcons.Share, stringResource(R.string.share), onClick = { Share.file(context, state.uri, state.fileName) })
            },
        )
        if (vm.extracting) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.entries, key = { it.index }) { e ->
                val kind = DocumentKind.of(e.name, null)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !vm.extracting) { vm.openEntry(e, onOpen) }
                        .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    KindBadge(kind.badge(), kind.color())
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        val details = listOfNotNull(
                            e.folder.ifEmpty { null },
                            if (e.size >= 0) Formatter.formatShortFileSize(context, e.size) else null,
                        ).joinToString(" · ")
                        if (details.isNotEmpty()) {
                            Text(
                                details,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // One file out of the archive, without unpacking it elsewhere first.
                    Box {
                        var more by remember { mutableStateOf(false) }
                        BadoMoreButton(onClick = { more = true })
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            BadoMenuItem(stringResource(R.string.open_short), icon = BadoIcons.OpenWith, enabled = !vm.extracting, onClick = {
                                more = false
                                vm.openEntry(e, onOpen)
                            })
                            BadoMenuItem(stringResource(R.string.share), icon = BadoIcons.Share, enabled = !vm.extracting, onClick = {
                                more = false
                                vm.openEntry(e) { Share.file(context, it, e.name) }
                            })
                            BadoMenuItem(stringResource(R.string.archive_save_entry), icon = BadoIcons.Save, enabled = !vm.extracting, onClick = {
                                more = false
                                saving = e
                                saveEntry.launch(CreateFile.Request(e.name, Share.mimeFromName(e.name) ?: "application/octet-stream"))
                            })
                        }
                    }
                }
                Box(Modifier.padding(start = 76.dp)) { HorizontalDivider() }
            }
        }
    }
}
