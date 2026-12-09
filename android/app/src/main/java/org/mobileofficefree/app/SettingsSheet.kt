package org.mobileofficefree.app

import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The settings screen: reading, privacy, support and about, each in its own card. Shown full
 * screen over the home screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    reading: ReadingSettings,
    engineVersion: String,
    onDiagnostics: () -> Unit,
    onDismiss: () -> Unit,
    onRecentsCleared: () -> Unit,
) {
    val context = LocalContext.current
    val privacy = remember { PrivacySettings.get(context) }
    val canLock = remember { AppLock().available(context) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    var support by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf(false) }
    val profile = remember { Profile.get(context) }
    var guide by remember { mutableStateOf(false) }
    var licenses by remember { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    val back: () -> Unit = { if (appearanceOpen) appearanceOpen = false else onDismiss() }
    val theme = remember(context) { ThemeSettings.get(context) }
    val settingsScroll = rememberScrollState()
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(if (appearanceOpen) R.string.settings_section_look else R.string.settings)) },
                    navigationIcon = { BadoBackButton(back) },
                )
            },
        ) { padding ->
            if (appearanceOpen) {
                AppearanceSettings(Modifier.padding(padding))
                return@Scaffold
            }
            Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(settingsScroll).padding(horizontal = 16.dp),
            ) {
                val lookLabel = when (theme.look) {
                    ThemeSettings.CUSTOM -> R.string.theme_custom
                    ThemeSettings.PHONE -> R.string.theme_phone
                    else -> (ThemePreset.entries.firstOrNull { it.name == theme.look } ?: ThemePreset.IZNIK).label
                }
                Card(
                    onClick = { appearanceOpen = true },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_section_look)) },
                        supportingContent = { Text(stringResource(lookLabel) + " · " + stringResource(theme.mode.label)) },
                        leadingContent = { Icon(painterResource(R.drawable.ic_desk_tune), null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
                Section(stringResource(R.string.settings_section_reading)) {
                    Toggle(BadoIcons.Moon, TileTone.PRIMARY, stringResource(R.string.night_mode), stringResource(R.string.night_mode_hint), reading.night, true, reading::updateNight)
                    if (reading.night) {
                        Toggle(BadoIcons.Contrast, TileTone.PRIMARY, stringResource(R.string.dark_pages), stringResource(R.string.dark_pages_hint), reading.darkPages, true, reading::updateDarkPages)
                    }
                    Toggle(BadoIcons.Sun, TileTone.PRIMARY, stringResource(R.string.keep_screen_on), null, reading.keepScreenOn, true, reading::updateKeepScreenOn)
                    Toggle(BadoIcons.VolumeKeys, TileTone.PRIMARY, stringResource(R.string.volume_keys), stringResource(R.string.volume_keys_hint), reading.volumeKeys, true, reading::updateVolumeKeys)
                    Item(
                        BadoIcons.TextSize,
                        TileTone.PRIMARY,
                        stringResource(R.string.settings_text_size, reading.textSize.roundToInt()),
                        support = {
                            Slider(value = reading.textSize, onValueChange = reading::updateTextSize, valueRange = 12f..40f, steps = 13)
                        },
                    )
                }
                Section(stringResource(R.string.settings_section_privacy)) {
                    Toggle(
                        BadoIcons.Lock,
                        TileTone.SECONDARY,
                        stringResource(R.string.settings_lock),
                        stringResource(if (canLock) R.string.settings_lock_hint else R.string.settings_lock_unavailable),
                        privacy.lockApp,
                        canLock || privacy.lockApp,
                        privacy::updateLockApp,
                    )
                    Toggle(BadoIcons.ScreenBlock, TileTone.SECONDARY, stringResource(R.string.settings_secure), stringResource(R.string.settings_secure_hint), privacy.blockScreenshots, true, privacy::updateBlockScreenshots)
                    Toggle(BadoIcons.Incognito, TileTone.SECONDARY, stringResource(R.string.settings_incognito), stringResource(R.string.settings_incognito_hint), privacy.incognito, true, privacy::updateIncognito)
                    val cleared = stringResource(R.string.settings_recents_cleared)
                    Item(BadoIcons.History, TileTone.ERROR, stringResource(R.string.settings_clear_recents), stringResource(R.string.settings_clear_recents_hint)) {
                        RecentFiles(context).clear()
                        onRecentsCleared()
                        Toast.makeText(context, cleared, Toast.LENGTH_SHORT).show()
                    }
                }
                Section(stringResource(R.string.settings_section_search)) {
                    SearchIndexRows()
                }
                Section(stringResource(R.string.settings_section_hakedis)) {
                    HakedisRateRows()
                }
                Section(stringResource(R.string.settings_profile)) {
                    Item(BadoIcons.Person, TileTone.SECONDARY, profile.name.ifBlank { stringResource(R.string.profile_unset) }, stringResource(R.string.settings_profile_hint)) { editProfile = true }
                }
                Section(stringResource(R.string.settings_section_support)) {
                    Item(BadoIcons.Heart, TileTone.TERTIARY, stringResource(R.string.support_developer), stringResource(R.string.support_developer_hint)) { support = true }
                    Item(BadoIcons.Coffee, TileTone.TERTIARY, stringResource(R.string.buy_coffee), stringResource(R.string.buy_coffee_hint)) { Coffee.open() }
                    Item(BadoIcons.Megaphone, TileTone.TERTIARY, stringResource(R.string.support_share_app), null) { Support.shareApp(context) }
                    // One place to report a problem or suggest something: by email or on GitHub.
                    Item(BadoIcons.Bug, TileTone.TERTIARY, stringResource(R.string.support_report), stringResource(R.string.report_problem_hint)) { report = true }
                    val reports = remember { ReportSettings.get(context) }
                    Toggle(BadoIcons.Camera, TileTone.TERTIARY, stringResource(R.string.report_screenshots), stringResource(R.string.report_screenshots_hint), reports.screenshots, true, reports::updateScreenshots)
                }
                Section(stringResource(R.string.settings_section_about)) {
                    Item(BadoIcons.Help, TileTone.NEUTRAL, stringResource(R.string.guide), stringResource(R.string.guide_hint)) { guide = true }
                    Item(BadoIcons.Person, TileTone.NEUTRAL, stringResource(R.string.about_developer), Support.DEVELOPER)
                    Item(BadoIcons.Mail, TileTone.NEUTRAL, stringResource(R.string.about_contact), Support.EMAIL) { Support.mail(context) }
                    Item(BadoIcons.Info, TileTone.NEUTRAL, stringResource(R.string.about_version), version)
                    UpdateRows()
                    Item(BadoIcons.Layers, TileTone.NEUTRAL, stringResource(R.string.about_engines), engineVersion)
                    Item(BadoIcons.Seal, TileTone.NEUTRAL, stringResource(R.string.about_licenses), stringResource(R.string.about_licenses_hint)) { licenses = true }
                    Item(BadoIcons.Pulse, TileTone.NEUTRAL, stringResource(R.string.diagnostics), stringResource(R.string.about_diagnostics_hint)) {
                        onDismiss()
                        onDiagnostics()
                    }
                }
                Section(stringResource(R.string.about_purpose)) {
                    Text(
                        stringResource(R.string.about_purpose_text),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                Text(
                    stringResource(R.string.about_promise),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                )
            }
        }
    }
    // Composed after the settings screen, so they open over it.
    if (support) SupportDialog { support = false }
    if (editProfile) {
        var name by remember { mutableStateOf(profile.name) }
        AlertDialog(
            onDismissRequest = { editProfile = false },
            title = { Text(stringResource(R.string.settings_profile)) },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.profile_name)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    profile.updateName(name)
                    editProfile = false
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { editProfile = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (report) {
        val reportSummary = stringResource(R.string.report_summary_feedback)
        AlertDialog(
            onDismissRequest = { report = false },
            title = { Text(stringResource(R.string.support_report)) },
            text = {
                Column {
                    ListItem(
                        leadingContent = { androidx.compose.material3.Icon(BadoIcons.Mail, null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text(stringResource(R.string.report_by_email)) },
                        modifier = Modifier.clickable {
                            report = false
                            Diagnostics.emailReport(context, reportSummary)
                        },
                    )
                    ListItem(
                        leadingContent = { androidx.compose.material3.Icon(BadoIcons.Code, null, tint = MaterialTheme.colorScheme.primary) },
                        headlineContent = { Text(stringResource(R.string.report_on_github)) },
                        modifier = Modifier.clickable {
                            report = false
                            Support.open(context, Support.ISSUES_URL)
                        },
                    )
                }
            },
            confirmButton = { TextButton(onClick = { report = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (guide) GuideScreen { guide = false }
    if (licenses) LicensesDialog { licenses = false }
    CoffeeDialog()
}

/** A titled card holding rows, separated by thin lines. */
@Composable
private fun Section(title: String, rows: @Composable () -> Unit) {
    // Display text: upper-cased in the language the interface is shown in (Turkish "i" → "İ" only
    // in Turkish; an English title keeps "I").
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Text(
        title.uppercase(locale),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 24.dp, bottom = 6.dp),
    )
    Card(
        shape = Bado.shapes.card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column { rows() }
    }
}

@Composable
private fun Item(icon: ImageVector, tone: TileTone, title: String, hint: String? = null, support: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    ListItem(
        leadingContent = { BadoTile(icon, tone) },
        headlineContent = { Text(title) },
        supportingContent = support ?: hint?.let { { Text(it) } },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
private fun Toggle(icon: ImageVector, tone: TileTone, title: String, hint: String?, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        leadingContent = { BadoTile(icon, tone) },
        headlineContent = { Text(title) },
        supportingContent = hint?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    )
}

/**
 * Settings → About: "Check for updates" with the last check's time and result, and the update
 * choices (ADR-0007). A build installed from Google Play, or made without self-update, says where
 * its updates come from instead.
 */
@Composable
private fun UpdateRows() {
    val context = LocalContext.current
    val allowed = remember { UpdatePolicy.selfUpdateAllowed(context) }
    if (!allowed) {
        val fromPlay = remember { UpdatePolicy.installedByPlay(context) }
        if (fromPlay) {
            Item(BadoIcons.Download, TileTone.NEUTRAL, stringResource(R.string.update_play), stringResource(R.string.update_play_hint)) {
                Support.open(context, "https://play.google.com/store/apps/details?id=" + context.packageName)
            }
        } else {
            Item(BadoIcons.Download, TileTone.NEUTRAL, stringResource(R.string.update_section), stringResource(R.string.update_off_build))
        }
        return
    }
    val updates = remember { UpdateSettings.get(context) }
    var notifyGranted by remember { mutableStateOf(UpdateNotifier.allowed(context)) }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifyGranted = granted
        updates.updateNotify(granted)
    }
    Item(BadoIcons.Download, TileTone.NEUTRAL, stringResource(R.string.update_check), updateStatusText()) {
        UpdateController.checkFromSettings(context)
    }
    Toggle(BadoIcons.History, TileTone.NEUTRAL, stringResource(R.string.update_auto), stringResource(R.string.update_auto_hint), updates.auto, true) { on ->
        updates.updateAuto(on)
        if (on) UpdateJob.schedule(context) else UpdateJob.cancel(context)
    }
    Toggle(BadoIcons.Pulse, TileTone.NEUTRAL, stringResource(R.string.update_wifi), null, updates.wifiOnly, true, updates::updateWifiOnly)
    Toggle(
        BadoIcons.Megaphone,
        TileTone.NEUTRAL,
        stringResource(R.string.update_notify),
        if (updates.notify && !notifyGranted) stringResource(R.string.update_notify_denied) else null,
        updates.notify && notifyGranted,
        true,
    ) { on ->
        // Android 13+ asks for the notification permission only now, when the person wants them.
        if (on && !notifyGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else {
            updates.updateNotify(on)
        }
    }
}

/** Folder of the licence texts shipped with the bundled fonts (`assets/fonts/LICENSES`). */
/**
 * Settings → Search inside files: whether the index is prepared in the background, and clearing
 * it (only the app's own copy of the words goes; the person's files are untouched).
 */
@Composable
private fun SearchIndexRows() {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var background by remember { mutableStateOf(ContentSearch.background(context)) }
    // Grows after clearing, so the size is read again.
    var cleared by remember { mutableIntStateOf(0) }
    val size by produceState<Long?>(null, cleared) {
        value = withContext(Dispatchers.IO) { runCatching { ContentSearch.size(context) }.getOrNull() }
    }
    Toggle(
        BadoIcons.SearchText,
        TileTone.SECONDARY,
        stringResource(R.string.search_index_background),
        stringResource(R.string.search_index_background_hint),
        background,
        true,
    ) { on ->
        ContentSearch.setBackground(context, on)
        background = on
    }
    val shownSize = size?.let { android.text.format.Formatter.formatShortFileSize(context, it) } ?: "…"
    Item(BadoIcons.Trash, TileTone.ERROR, stringResource(R.string.search_index_clear), stringResource(R.string.search_index_clear_hint, shownSize)) {
        scope.launch {
            ContentSearch.clear(context)
            cleared++
            Toast.makeText(context, resources.getString(R.string.search_index_cleared), Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Settings → Hakediş rates: the four rates a new hakediş file starts with, in percent. A value is
 * kept as soon as it is a number from 0 to 100; otherwise the field says so and the last good value
 * stays. Files already made are not touched.
 */
@Composable
private fun HakedisRateRows() {
    val context = LocalContext.current
    val settings = remember { HakedisSettings.get(context) }
    // Grows on "Reset to defaults", so every field shows the default again.
    var resets by rememberSaveable { mutableIntStateOf(0) }
    Text(
        stringResource(R.string.hakedis_rates_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
    for (rate in HakedisRate.entries) {
        val label = when (rate) {
            HakedisRate.VAT -> R.string.hakedis_rate_vat
            HakedisRate.WITHHOLDING -> R.string.hakedis_rate_withholding
            HakedisRate.INCOME_TAX -> R.string.hakedis_rate_income_tax
            HakedisRate.GUARANTEE -> R.string.hakedis_rate_guarantee
        }
        // Keyed, so each field keeps its own text across configuration changes.
        key(rate) {
            HakedisRateField(rate, label, settings, resets)
        }
    }
    Item(BadoIcons.Undo, TileTone.NEUTRAL, stringResource(R.string.hakedis_rates_reset), stringResource(R.string.hakedis_rates_reset_hint)) {
        settings.reset()
        resets++
    }
}

/** One rate's percent field; [resets] restarts it from the stored value. */
@Composable
private fun HakedisRateField(rate: HakedisRate, label: Int, settings: HakedisSettings, resets: Int) {
    var text by rememberSaveable(resets) { mutableStateOf(RatePercent.format(settings.percents[rate] ?: rate.defaultPercent)) }
    val invalid = RatePercent.parse(text) == null
    val support: Int? = when {
        invalid -> R.string.hakedis_rate_invalid
        rate == HakedisRate.WITHHOLDING -> R.string.hakedis_rate_withholding_hint
        else -> null
    }
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed
            RatePercent.parse(typed)?.let { settings.update(rate, it) }
        },
        label = { Text(stringResource(label)) },
        singleLine = true,
        isError = invalid,
        supportingText = support?.let { res -> { Text(stringResource(res)) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

private const val LICENSE_DIR = "fonts/LICENSES"

/**
 * The open source licences of what the app ships beside its own code: the notice first, then each
 * licence text. Read from the assets off the UI thread.
 */
@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val text by produceState<String?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val assets = context.applicationContext.assets
                val names = assets.list(LICENSE_DIR).orEmpty().sortedWith(compareBy<String>({ it != "NOTICE.txt" }, { it }))
                names.joinToString("\n\n────────\n\n") { name -> assets.open("$LICENSE_DIR/$name").use { it.readBytes().decodeToString() } }
            }.getOrElse { it.message.orEmpty() }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_licenses)) },
        text = {
            Text(
                text.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
