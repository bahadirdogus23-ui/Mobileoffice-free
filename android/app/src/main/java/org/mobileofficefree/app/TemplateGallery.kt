package org.mobileofficefree.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.mobileofficefree.engine.DocTemplate

/** The gallery's groups and their templates, as the engine lists them. */
private class TemplateShelf(val categories: List<String>, val templates: List<DocTemplate>)

/** The group order used if the engine's own list could not be read. */
private val FALLBACK_CATEGORIES = listOf("dilekce", "tutanak", "is", "sozlesme", "genel")

/** The name of a gallery group (the ids come from the engine's `template_categories`). */
private fun categoryLabel(id: String): Int = when (id) {
    "dilekce" -> R.string.template_cat_petitions
    "tutanak" -> R.string.template_cat_records
    "is" -> R.string.template_cat_work
    "sozlesme" -> R.string.template_cat_contracts
    else -> R.string.template_cat_other
}

/**
 * New → Templates: the Turkish starting documents grouped as petitions, records, work and quotes,
 * contract samples and the rest, each with a short description. Picking one closes the sheet;
 * [onPick] then asks where to save it (the engine builds the file off the main thread there).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateGallery(onDismiss: () -> Unit, onPick: (DocTemplate) -> Unit) {
    // Read off the main thread: the first engine call loads the native library. The sheet opens
    // only once the list is in: opened with the empty list and filled during its opening slide, it
    // could stay placed for the short empty content, the rows below the screen's edge.
    val loaded by produceState<TemplateShelf?>(null) {
        value = withContext(Dispatchers.IO) {
            val templates = runCatching { org.mobileofficefree.engine.documentTemplates() }.getOrDefault(emptyList())
            val categories = runCatching { org.mobileofficefree.engine.templateCategories() }.getOrDefault(FALLBACK_CATEGORIES)
            TemplateShelf(categories, templates)
        }
    }
    val turkish = LocalConfiguration.current.locales[0].language == "tr"
    val shelf = loaded ?: return
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.template_gallery_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.template_gallery_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Groups the engine names first, in its order; a template in an unknown group goes last.
            val known = shelf.categories
            val groups = known + shelf.templates.map { it.category }.filter { it !in known }.distinct()
            for (category in groups) {
                val inGroup = shelf.templates.filter { it.category == category }
                if (inGroup.isEmpty()) continue
                BadoSectionLabel(
                    stringResource(categoryLabel(category)),
                    Modifier.padding(start = 4.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
                )
                BadoCard {
                    inGroup.forEachIndexed { i, t ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        TemplateRow(t, turkish) { onPick(t) }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TemplateRow(t: DocTemplate, turkish: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val kind = if (t.ext == "xlsx") DocumentKind.SHEET else DocumentKind.WORD
        KindBadge(kind.badge(), kind.color(), small = true)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(if (turkish) t.titleTr else t.titleEn, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (turkish) t.descriptionTr else t.descriptionEn,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
