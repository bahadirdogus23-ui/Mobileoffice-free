package org.mobileofficefree.app

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Equal-width choices with a filled active segment.
 */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val bg by animateColorAsState(if (i == selected) colors.primary else Color.Transparent, label = "segment")
            Box(
                Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(bg).selectable(selected = i == selected, role = Role.Tab) { onSelect(i) }.heightIn(min = 44.dp).padding(horizontal = 3.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (i == selected) colors.onPrimary else colors.onSurface, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Light/dark, the look (presets, the phone's colours, custom), and the custom look's settings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettings(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val theme = remember { ThemeSettings.get(context) }
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(colors.primaryContainer)
                .padding(horizontal = 16.dp, vertical = if (theme.compact) 8.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            KindBadge("PDF", DocumentKind.PDF.color(), small = theme.compact)
            Column {
                Text(stringResource(R.string.theme_preview), style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
                Text(stringResource(R.string.theme_sample_file), style = MaterialTheme.typography.titleMedium, color = colors.onPrimaryContainer)
            }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Label(R.string.theme_mode)
            Segmented(ThemeMode.entries.map { stringResource(it.label) }, theme.mode.ordinal, { theme.updateMode(ThemeMode.entries[it]) })

            Label(R.string.theme_look)
            val classic = ThemePreset.entries.dropWhile { it != ThemePreset.OCEAN }
            var showClassic by rememberSaveable { mutableStateOf(classic.any { it.name == theme.look }) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (p in ThemePreset.entries.filter { it !in classic }) {
                    Swatch(Brush.linearGradient(listOf(Color(p.accent), Color(p.accent).copy(alpha = 0.55f))), stringResource(p.label), theme.look == p.name) {
                        theme.updateLook(p.name)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Swatch(
                        Brush.sweepGradient(listOf(Color(0xFF4285F4), Color(0xFF34A853), Color(0xFFFBBC05), Color(0xFFEA4335), Color(0xFF4285F4))),
                        stringResource(R.string.theme_phone),
                        theme.look == ThemeSettings.PHONE,
                    ) { theme.updateLook(ThemeSettings.PHONE) }
                }
                Swatch(
                    Brush.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)),
                    stringResource(R.string.theme_custom),
                    theme.look == ThemeSettings.CUSTOM,
                ) { theme.updateLook(ThemeSettings.CUSTOM) }
            }

            TextButton(onClick = { showClassic = !showClassic }) {
                Text(stringResource(R.string.theme_other_palettes) + if (showClassic) "  ▴" else "  ▾")
            }
            if (showClassic) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (p in classic) {
                        Swatch(androidx.compose.ui.graphics.SolidColor(Color(p.accent)), stringResource(p.label), theme.look == p.name) {
                            theme.updateLook(p.name)
                        }
                    }
                }
            }

            if (theme.look == ThemeSettings.CUSTOM) {
                // Create your own: any hue for the accent, how lively it is, and a tint for the background.
                Text(stringResource(R.string.theme_create), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                val hsv = remember(theme.customAccent) { FloatArray(3).also { android.graphics.Color.colorToHSV(theme.customAccent, it) } }
                Label(R.string.theme_hue)
                Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.8f, 0.95f) })))
                Slider(
                    value = hsv[0],
                    onValueChange = { h -> theme.updateCustomAccent(Color.hsv(h, hsv[1].coerceAtLeast(0.35f), hsv[2].coerceAtLeast(0.55f)).toArgb()) },
                    valueRange = 0f..359f,
                    colors = SliderDefaults.colors(thumbColor = Color(theme.customAccent), activeTrackColor = Color(theme.customAccent)),
                )
                Label(R.string.theme_accent)
                Slider(
                    value = hsv[1],
                    onValueChange = { s -> theme.updateCustomAccent(Color.hsv(hsv[0], s, hsv[2].coerceAtLeast(0.55f)).toArgb()) },
                    valueRange = 0.25f..1f,
                    colors = SliderDefaults.colors(thumbColor = Color(theme.customAccent), activeTrackColor = Color(theme.customAccent)),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.toggleable(value = theme.customTint != 0, role = Role.Switch) { theme.updateCustomTint(if (it) theme.customAccent else 0) },
                ) {
                    Text(stringResource(R.string.theme_tint), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = theme.customTint != 0, onCheckedChange = null)
                }
            }

            Label(R.string.theme_type_size)
            Segmented(UiTypeSize.entries.map { stringResource(it.label) }, theme.typeSize.ordinal,
                { theme.updateTypeSize(UiTypeSize.entries[it]) })
            Label(R.string.theme_density)
            Segmented(listOf(stringResource(R.string.theme_roomy), stringResource(R.string.theme_compact)),
                if (theme.compact) 1 else 0, { theme.updateCompact(it == 1) })
            Label(R.string.theme_round)
            Segmented(listOf(R.string.theme_round_0, R.string.theme_round_1, R.string.theme_round_2).map { stringResource(it) }, theme.roundness, theme::updateRoundness)
            ProfileSettings(theme)
        }
    }
}

@Composable
private fun Label(text: Int) {
    // Display text, not an identifier: upper-cased in the language the interface is shown in.
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Text(stringResource(text).uppercase(locale), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A round sample of a look with its name; a ring marks the chosen one. */
@Composable
private fun Swatch(fill: Brush, name: String, chosen: Boolean, onClick: () -> Unit) {
    val ring = MaterialTheme.colorScheme.onSurface
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(76.dp).selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)) {
        Box(
            Modifier.size(46.dp).border(if (chosen) 2.5.dp else 0.dp, if (chosen) ring else Color.Transparent, CircleShape).padding(4.dp)
                .clip(CircleShape).background(fill),
        )
        Text(name, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ProfileSettings(theme: ThemeSettings) {
    var naming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    Label(R.string.theme_profiles)
    for (name in theme.profiles.keys.sorted()) {
        val profile = theme.profiles.getValue(name)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val selected = profile == theme.currentProfile()
            Row(
                Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                    .selectable(selected = selected, role = Role.Button) { theme.applyProfile(profile) }
                    .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (selected) Text("✓", modifier = Modifier.decorative())
            }
            TextButton(onClick = { removing = name }) { Text(stringResource(R.string.delete)) }
        }
    }
    OutlinedButton(onClick = { naming = true }) { Text(stringResource(R.string.theme_save_profile)) }
    if (naming) {
        var name by rememberSaveable { mutableStateOf("") }
        val taken = name.trim() in theme.profiles
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.theme_save_profile)) },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, singleLine = true,
                        label = { Text(stringResource(R.string.theme_profile_name)) }, isError = taken)
                    if (taken) Text(stringResource(R.string.theme_name_taken), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !taken, onClick = { theme.saveProfile(name); naming = false }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    removing?.let { name ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.theme_remove_profile, name)) },
            confirmButton = { TextButton(onClick = { theme.removeProfile(name); removing = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
