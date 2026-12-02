package org.mobileofficefree.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * The tool bar under a document (Bado design language): a raised bar with a hairline on top, tools
 * as an icon tile over a short name. Scrolls sideways when the tools do not fit.
 */
@Composable
fun SoftToolbar(content: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = Bado.spacing.barPadding),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * One tool: [icon] on a tile over [label]. With tool names turned off ("Görünüm") the name is not
 * drawn but still read out (and found by the device tests). [selected] marks a tool that is on:
 * its tile fills with the main colour and takes the Bado leaf shape.
 */
@Composable
fun ToolItem(icon: ImageVector, label: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    ToolItemFrame(label, enabled, selected, onClick) { tint ->
        Icon(icon, null, Modifier.size(if (Bado.spacing.compact) 20.dp else 22.dp), tint = tint)
    }
}

/**
 * A tool given as a symbol character (older call sites): drawn with the matching Bado icon when
 * there is one ([BadoIcons.forGlyph]), else as the character in a fixed size.
 */
@Composable
fun ToolItem(glyph: String, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val icon = BadoIcons.forGlyph(glyph)
    if (icon != null) {
        ToolItem(icon, label, enabled, onClick = onClick)
    } else {
        ToolItemFrame(label, enabled, false, onClick) { tint ->
            // A symbol in a fixed box: kept at its size at large font settings rather than clipped.
            Text(glyph, fontSize = with(LocalDensity.current) { 17.dp.toSp() }, color = tint, fontFamily = ActiveLook.fontFamily, maxLines = 1)
        }
    }
}

@Composable
private fun ToolItemFrame(label: String, enabled: Boolean, selected: Boolean, onClick: () -> Unit, symbol: @Composable (androidx.compose.ui.graphics.Color) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val spacing = Bado.spacing
    val shapes = Bado.shapes
    val labels = Bado.options.toolLabels
    Column(
        Modifier
            .widthIn(min = if (labels) spacing.toolMinWidth else 48.dp)
            .clip(shapes.tool)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                this.selected = selected
                if (!labels) contentDescription = label
            }
            .alpha(if (enabled) 1f else 0.38f)
            .heightIn(min = 48.dp)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(spacing.toolTile).clip(if (selected) shapes.leaf else shapes.tool)
                .background(if (selected) colors.primary else colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.decorative()) { symbol(if (selected) colors.onPrimary else colors.onPrimaryContainer) }
        }
        if (labels) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
    }
}

/** What a screen reader says for a control that shows only a sign (an icon, ⋮, ✕…). */
fun androidx.compose.ui.Modifier.described(text: String): androidx.compose.ui.Modifier =
    this.then(androidx.compose.ui.Modifier.semantics { contentDescription = text })

/** Hides a symbol that only decorates a labelled control, so a screen reader says the label alone. */
fun androidx.compose.ui.Modifier.decorative(): androidx.compose.ui.Modifier =
    this.then(androidx.compose.ui.Modifier.clearAndSetSemantics { })
