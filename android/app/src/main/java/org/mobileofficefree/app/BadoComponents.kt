package org.mobileofficefree.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The shared Bado components (docs/TASARIM-DILI.md, "Bileşenler"). Every button, chip, tool and
 * menu row in the app is one of these, so they share one shape scale, one set of colours and one
 * icon set, and follow the person's corner style and density.
 */

/** A Bado icon at the standard size, tinted with the content colour. */
@Composable
fun BadoIcon(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 22.dp) {
    Icon(icon, contentDescription, modifier.size(size), tint = tint)
}

/**
 * A button that shows only an icon: top-bar actions, undo/redo, steppers. [contentDescription]
 * is what screen readers (and the device tests) find it by. [tonal] gives it a soft filled tile.
 */
@Composable
fun BadoIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tonal: Boolean = false,
    selected: Boolean = false,
    tint: Color? = null,
) {
    val colors = MaterialTheme.colorScheme
    val container = when {
        selected -> colors.primary
        tonal -> colors.secondaryContainer
        else -> Color.Transparent
    }
    val content = tint ?: when {
        selected -> colors.onPrimary
        tonal -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    Box(
        modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(if (selected) Bado.shapes.leaf else Bado.shapes.control)
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .alpha(if (enabled) 1f else 0.38f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = content)
    }
}

/** The kinds of [BadoButton]: one filled main action, soft tonal ones, quiet text ones, and the destructive one. */
enum class BadoButtonKind { PRIMARY, TONAL, QUIET, DANGER }

/**
 * A labelled button with an optional icon before the label. In a dialog: the confirming action is
 * [BadoButtonKind.QUIET] (or [BadoButtonKind.DANGER] when it deletes), never filled.
 */
@Composable
fun BadoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    kind: BadoButtonKind = BadoButtonKind.TONAL,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (kind) {
        BadoButtonKind.PRIMARY -> colors.primary to colors.onPrimary
        BadoButtonKind.TONAL -> colors.secondaryContainer to colors.onSecondaryContainer
        BadoButtonKind.QUIET -> Color.Transparent to colors.primary
        BadoButtonKind.DANGER -> Color.Transparent to colors.error
    }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp)
            .clip(Bado.shapes.control)
            .background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .padding(horizontal = if (kind == BadoButtonKind.QUIET || kind == BadoButtonKind.DANGER) 12.dp else 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), tint = content)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A compact action in a row of tools (the slide editing bar, a selection's actions): icon and
 * label side by side. [selected] marks a state that is on.
 */
@Composable
fun BadoToolButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    selected: Boolean = false,
    destructive: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val content = when {
        destructive -> colors.error
        selected -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 40.dp)
            .clip(Bado.shapes.control)
            .background(if (selected) colors.secondaryContainer else Color.Transparent)
            .selectableOrClickable(selected, enabled, onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (destructive) colors.error else colors.primary)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
}

private fun Modifier.selectableOrClickable(selected: Boolean, enabled: Boolean, onClick: () -> Unit): Modifier =
    if (selected) selectable(selected = true, enabled = enabled, role = Role.Button, onClick = onClick) else clickable(enabled = enabled, role = Role.Button, onClick = onClick)

/**
 * A choice among a few (annotation tools, sheet tool groups, filters): a soft chip that fills
 * with the main colour when chosen.
 */
@Composable
fun BadoChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    swatch: Color? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(if (selected) colors.primary else colors.surfaceVariant, label = "chip")
    val content = if (selected) colors.onPrimary else colors.onSurface
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = if (Bado.spacing.compact) 32.dp else 36.dp)
            .clip(Bado.shapes.control)
            .background(container)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .alpha(if (enabled) 1f else 0.38f)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (swatch != null) {
            Box(Modifier.size(12.dp).clip(Bado.shapes.small).background(swatch).border(1.dp, content.copy(alpha = 0.4f), Bado.shapes.small))
            Spacer(Modifier.width(8.dp))
        } else if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = content)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
    }
}

/** A row of a drop-down menu: optional icon, the text, a check when it is the current choice. */
@Composable
fun BadoMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    checked: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (destructive) colors.error else colors.primary
    DropdownMenuItem(
        text = { Text(text, color = if (destructive) colors.error else Color.Unspecified, style = MaterialTheme.typography.bodyLarge) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = if (icon != null) {
            { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
        } else {
            null
        },
        trailingIcon = if (checked) {
            { Icon(BadoIcons.Check, null, Modifier.size(20.dp), tint = colors.primary) }
        } else {
            null
        },
    )
}

/** The back arrow of a top bar; screen readers and the device tests know it as "Geri". */
@Composable
fun BadoBackButton(onClick: () -> Unit) {
    BadoIconButton(BadoIcons.Back, stringResource(R.string.back), onClick)
}

/** The "more options" (⋮) button of a top bar or a row. */
@Composable
fun BadoMoreButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    BadoIconButton(BadoIcons.More, stringResource(R.string.a11y_more), onClick, modifier)
}

/**
 * The screen's main action: the leaf-shaped button in the main colour. Material's extended FAB
 * hides its text from accessibility (clearAndSetSemantics) and expects the icon to carry the
 * name, so the icon is described by [text]: otherwise TalkBack and UI Automator see a button
 * without a name.
 */
@Composable
fun BadoFab(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        text = { Text(text, style = MaterialTheme.typography.labelLarge) },
        icon = { Icon(icon, contentDescription = text, modifier = Modifier.size(22.dp)) },
        shape = Bado.shapes.leaf,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier,
    )
}

/** The colour family of a settings tile: one per settings section, so a section reads as a group. */
enum class TileTone { PRIMARY, SECONDARY, TERTIARY, ERROR, NEUTRAL }

/** A settings row's sign: a Bado icon on a leaf-shaped tile of the section's tone. */
@Composable
fun BadoTile(icon: ImageVector, tone: TileTone, size: Dp = 36.dp) {
    val c = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) {
        TileTone.PRIMARY -> c.primaryContainer to c.onPrimaryContainer
        TileTone.SECONDARY -> c.secondaryContainer to c.onSecondaryContainer
        TileTone.TERTIARY -> c.tertiaryContainer to c.onTertiaryContainer
        TileTone.ERROR -> c.errorContainer to c.onErrorContainer
        TileTone.NEUTRAL -> c.surfaceVariant to c.onSurfaceVariant
    }
    Box(Modifier.size(size).clip(Bado.shapes.leaf).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(size * 0.58f), tint = fg)
    }
}

/**
 * Equal segments on a soft track, the chosen one raised: light/dark, list/grid, the corner style.
 */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val raised = if (Bado.options.dark) colors.surfaceContainerHighest else colors.surfaceContainerHigh
    Row(
        modifier.fillMaxWidth().clip(Bado.shapes.control).background(colors.surfaceVariant).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val bg by animateColorAsState(if (i == selected) raised else Color.Transparent, label = "segment")
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(Bado.shapes.control).background(bg)
                    .selectable(selected = i == selected, role = Role.Tab) { onSelect(i) }.padding(horizontal = 4.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (i == selected) colors.onSurface else colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** A section's small upper-case title, in the language shown (Turkish "i" → "İ" only in Turkish). */
@Composable
fun BadoSectionLabel(text: String, modifier: Modifier = Modifier) {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Text(text.uppercase(locale), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}

/** A card holding rows: the card colour and the corner style's card shape. */
@Composable
fun BadoCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().clip(Bado.shapes.card).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) { content() }
    }
}

/**
 * The rows of a bottom sheet that is a plain list. It scrolls: on a phone on its side, or with
 * large text, the last rows were below the screen's edge and could not be reached.
 */
@Composable
fun SheetRows(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()), content = content)
}

/** A horizontal row of [BadoToolButton]s or chips with the density's spacing. */
@Composable
fun BadoToolRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(Bado.spacing.gap / 2),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
