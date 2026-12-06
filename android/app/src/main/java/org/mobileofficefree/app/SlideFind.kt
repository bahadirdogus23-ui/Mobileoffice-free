package org.mobileofficefree.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * Under the find bar of a presentation: where the current match is ("Slayt 3", or the speaker
 * notes) with a little of its text, and "Değiştir" → "Tümünü değiştir" through the engine.
 */
@Composable
fun SlideFindExtras(vm: SlidesViewModel) {
    val hit = remember(vm.found, vm.currentMatch) { if (vm.matchCount > 0) vm.slideHit(vm.currentMatch) else null }
    if (hit != null) {
        val where = if (hit.notes) {
            stringResource(R.string.slides_find_in_notes, hit.slide.toInt() + 1)
        } else {
            stringResource(R.string.slides_find_on_slide, hit.slide.toInt() + 1)
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(where) }
                append("  ")
                append(hit.before)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = MaterialTheme.colorScheme.secondaryContainer)) { append(hit.matched) }
                append(hit.after)
            },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        )
    }
    var replacing by remember { mutableStateOf(false) }
    var with by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (replacing) {
            OutlinedTextField(
                value = with,
                onValueChange = { with = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.replace_with)) },
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { vm.replaceAll(vm.query, with) }, enabled = vm.query.isNotBlank() && vm.matchCount > 0) {
                Text(stringResource(R.string.replace_all))
            }
        } else {
            TextButton(onClick = { replacing = true }) { Text(stringResource(R.string.replace)) }
        }
    }
}
