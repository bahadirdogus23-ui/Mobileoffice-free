package org.mobileofficefree.app

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt

/**
 * "Görünüm": the palette, light/dark/Gece, corner style, density, tool names, the home layout and
 * the app's text size. Every choice is saved at once and the whole app, this screen included,
 * redraws with it, so the preview at the top is the app itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val theme = remember { ThemeSettings.get(context) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.settings_section_look)) },
                    navigationIcon = { BadoBackButton(onDismiss) },
                )
            },
        ) { padding ->
            Column(
                Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AppearancePreview()

                BadoSectionLabel(stringResource(R.string.appearance_palette), Modifier.padding(start = 4.dp, top = 12.dp))
                BadoCard {
                    PalettePicker(theme)
                }

                BadoSectionLabel(stringResource(R.string.theme_mode), Modifier.padding(start = 4.dp, top = 12.dp))
                BadoCard {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Segmented(ThemeMode.entries.map { stringResource(it.label) }, theme.mode.ordinal, { theme.updateMode(ThemeMode.entries[it]) })
                        Text(stringResource(R.string.theme_amoled_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                BadoSectionLabel(stringResource(R.string.theme_round), Modifier.padding(start = 4.dp, top = 12.dp))
                BadoCard {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Segmented(CornerStyle.entries.map { stringResource(it.label) }, theme.corners.ordinal, { theme.updateCorners(CornerStyle.entries[it]) })
                        Text(stringResource(R.string.density), style = MaterialTheme.typography.titleSmall)
                        Segmented(UiDensity.entries.map { stringResource(it.label) }, theme.density.ordinal, { theme.updateDensity(UiDensity.entries[it]) })
                        Text(stringResource(R.string.home_layout), style = MaterialTheme.typography.titleSmall)
                        Segmented(HomeLayout.entries.map { stringResource(it.label) }, theme.homeLayout.ordinal, { theme.updateHomeLayout(HomeLayout.entries[it]) })
                    }
                }

                BadoCard {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(value = theme.toolLabels, role = Role.Switch, onValueChange = theme::updateToolLabels)
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BadoTile(BadoIcons.Text, TileTone.PRIMARY)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.tool_labels), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.tool_labels_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = theme.toolLabels, onCheckedChange = null)
                    }
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BadoTile(BadoIcons.TextSize, TileTone.PRIMARY)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.text_scale, (theme.textScale * 100).roundToInt()), style = MaterialTheme.typography.bodyLarge)
                                Text(stringResource(R.string.text_scale_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        // 85 % to 130 % in steps of 5.
                        Slider(
                            value = theme.textScale,
                            onValueChange = { theme.updateTextScale((it * 20).roundToInt() / 20f) },
                            valueRange = ThemeSettings.MIN_SCALE..ThemeSettings.MAX_SCALE,
                            steps = 8,
                        )
                    }
                }

                Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                    BadoButton(stringResource(R.string.appearance_reset), onClick = theme::reset, icon = BadoIcons.RotateLeft, kind = BadoButtonKind.QUIET)
                }
            }
        }
    }
}

/** A small piece of the app drawn with the current choices: a document row, chips, tools and buttons. */
@Composable
private fun AppearancePreview() {
    val colors = MaterialTheme.colorScheme
    BadoCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).clip(Bado.shapes.leaf).background(DocumentKind.WORD.color()), contentAlignment = Alignment.Center) {
                    Icon(BadoIcons.Document, null, Modifier.size(24.dp), tint = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.appearance_sample_doc), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(R.string.appearance_sample_meta), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BadoChip(stringResource(R.string.appearance_sample_pen), selected = true, onClick = {}, icon = BadoIcons.Draw)
                BadoChip(stringResource(R.string.appearance_sample_mark), selected = false, onClick = {}, icon = BadoIcons.Highlighter)
            }
            Row(Modifier.fillMaxWidth().clip(Bado.shapes.tool).background(colors.surfaceContainer).padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                ToolItem(BadoIcons.Draw, stringResource(R.string.annotate), selected = true, onClick = {})
                ToolItem(BadoIcons.Pages, stringResource(R.string.pages), onClick = {})
                ToolItem(BadoIcons.Share, stringResource(R.string.share), onClick = {})
            }
        }
    }
}

/** The palettes as leaf-shaped samples (main colour over the second and accent), then the phone's colours and one's own. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PalettePicker(theme: ThemeSettings) {
    val darkness = if (Bado.options.dark) Darkness.DARK else Darkness.LIGHT
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (p in BadoPalette.entries) {
                val roles = remember(p, darkness) { p.roles(darkness) }
                PaletteSwatch(stringResource(p.label), theme.look == p.name, onClick = { theme.updateLook(p.name) }) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxWidth().weight(1.4f).background(Color(roles.primary)))
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            Box(Modifier.fillMaxSize().weight(1f).background(Color(roles.secondary)))
                            Box(Modifier.fillMaxSize().weight(1f).background(Color(roles.tertiary)))
                            Box(Modifier.fillMaxSize().weight(1f).background(Color(roles.background)))
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PaletteSwatch(stringResource(R.string.theme_phone), theme.look == ThemeSettings.PHONE, onClick = { theme.updateLook(ThemeSettings.PHONE) }) {
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(listOf(Color(0xFF7FA7D9), Color(0xFF9BC59D), Color(0xFFE7C77C), Color(0xFFD99A9A))),
                        ),
                        contentAlignment = Alignment.Center,
                    ) { Icon(BadoIcons.Sparkle, null, Modifier.size(22.dp), tint = Color.White) }
                }
            }
            PaletteSwatch(stringResource(R.string.theme_custom), theme.look == ThemeSettings.CUSTOM, onClick = { theme.updateLook(ThemeSettings.CUSTOM) }) {
                Box(
                    Modifier.fillMaxSize().background(Brush.sweepGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.7f, 0.85f) })),
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(20.dp).clip(CircleShape).background(Color(theme.customAccent)).border(2.dp, Color.White, CircleShape)) }
            }
        }
        if (theme.look == ThemeSettings.CUSTOM) {
            // One's own colour: any hue and how lively; the app keeps its text readable whatever is picked.
            val hsv = remember(theme.customAccent) { FloatArray(3).also { android.graphics.Color.colorToHSV(theme.customAccent, it) } }
            Text(stringResource(R.string.theme_hue), style = MaterialTheme.typography.titleSmall)
            Box(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(Brush.horizontalGradient((0..6).map { Color.hsv(it * 60f % 360f, 0.75f, 0.85f) })))
            Slider(
                value = hsv[0],
                onValueChange = { h -> theme.updateCustomAccent(Color.hsv(h, hsv[1].coerceAtLeast(0.3f), hsv[2].coerceIn(0.45f, 0.9f)).toArgb()) },
                valueRange = 0f..359f,
                colors = SliderDefaults.colors(thumbColor = Color(theme.customAccent), activeTrackColor = Color(theme.customAccent)),
            )
            Text(stringResource(R.string.theme_vivid), style = MaterialTheme.typography.titleSmall)
            Slider(
                value = hsv[1],
                onValueChange = { s -> theme.updateCustomAccent(Color.hsv(hsv[0], s, hsv[2].coerceIn(0.45f, 0.9f)).toArgb()) },
                valueRange = 0.15f..1f,
                colors = SliderDefaults.colors(thumbColor = Color(theme.customAccent), activeTrackColor = Color(theme.customAccent)),
            )
        }
    }
}

/** One palette sample with its name; a ring and a check mark the chosen one. */
@Composable
private fun PaletteSwatch(name: String, chosen: Boolean, onClick: () -> Unit, fill: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(72.dp).clip(Bado.shapes.tool).selectable(selected = chosen, role = Role.RadioButton, onClick = onClick).padding(vertical = 4.dp),
    ) {
        Box(
            Modifier.size(58.dp).border(if (chosen) 2.5.dp else 1.dp, if (chosen) colors.onSurface else colors.outlineVariant, Bado.shapes.leaf).padding(4.dp)
                .clip(Bado.shapes.leaf),
        ) {
            fill()
            if (chosen) {
                Box(Modifier.align(Alignment.Center).size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
                    Icon(BadoIcons.Check, null, Modifier.size(16.dp), tint = Color(0xFF15171C))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            name,
            style = MaterialTheme.typography.labelMedium,
            color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
