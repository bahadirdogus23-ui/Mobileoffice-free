package org.mobileofficefree.app

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

/** The installed build's name, as Settings shows it ("0.1.0-dev.245"). */
internal fun installedVersionName(): String = BuildConfig.VERSION_NAME

private fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/**
 * The home screen's quiet note about a later build: what it is, and Update / Later. Shown only
 * when there is one and the person has not put it off or skipped it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateCard(modifier: Modifier = Modifier) {
    val offer = UpdateController.offer ?: return
    if (UpdateController.dismissed || offer.code == UpdateController.skippedCode) return
    BadoCard(modifier) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            BadoTile(BadoIcons.Download, TileTone.PRIMARY)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_ready_title, offer.shortName), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.update_card_body, UpdateCore.shortName(installedVersionName())),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            BadoButton(stringResource(R.string.update_later), onClick = { UpdateController.later() }, kind = BadoButtonKind.QUIET)
            BadoButton(stringResource(R.string.update_now), onClick = { UpdateController.showDetails = true }, kind = BadoButtonKind.QUIET)
        }
    }
}

/**
 * The update's details (what changed, sizes), its progress and anything that stopped it. Only
 * on the home screen: no document is open there, so installing (which ends the app) cannot lose
 * unsaved work.
 */
@Composable
fun UpdateDialogs() {
    val context = LocalContext.current
    val problem = UpdateController.problem
    if (problem != null) {
        UpdateProblemDialog(context, problem)
        return
    }
    val offer = UpdateController.offer ?: return
    val phase = UpdateController.phase
    if (phase !is UpdatePhase.Idle) {
        UpdateProgressDialog(context, phase)
        return
    }
    if (!UpdateController.showDetails) return
    val language = LocalConfiguration.current.locales[0].language
    val notes = UpdateCore.notes(offer.manifest, language)
    AlertDialog(
        onDismissRequest = { UpdateController.showDetails = false },
        icon = { BadoTile(BadoIcons.Download, TileTone.PRIMARY) },
        title = { Text(stringResource(R.string.update_ready_title, offer.shortName)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.update_versions, installedVersionName(), offer.manifest.versionName, size(context, offer.apk.size)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (notes != null) {
                    Spacer(Modifier.height(12.dp))
                    BadoSectionLabel(stringResource(R.string.update_whats_new))
                    Spacer(Modifier.height(4.dp))
                    Text(notes, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            BadoButton(stringResource(R.string.update_now), onClick = {
                UpdateController.showDetails = false
                UpdateController.update(context, offer, allowMetered = false)
            }, kind = BadoButtonKind.QUIET)
        },
        dismissButton = {
            Row {
                BadoButton(stringResource(R.string.update_skip), onClick = { UpdateController.skip(context, offer.code) }, kind = BadoButtonKind.QUIET)
                BadoButton(stringResource(R.string.update_later), onClick = { UpdateController.later() }, kind = BadoButtonKind.QUIET)
            }
        },
    )
}

@Composable
private fun UpdateProgressDialog(context: Context, phase: UpdatePhase) {
    AlertDialog(
        // The download goes on behind; "Cancel" stops it (what is downloaded is kept for next time).
        onDismissRequest = {},
        title = { Text(stringResource(R.string.update_now)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (phase) {
                    is UpdatePhase.Downloading -> {
                        Text(stringResource(R.string.update_downloading, size(context, phase.done), size(context, phase.total)))
                        val fraction = if (phase.total > 0) (phase.done.toFloat() / phase.total).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> {
                        Text(stringResource(R.string.update_installing))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.update_install_hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (phase is UpdatePhase.Downloading) {
                BadoButton(stringResource(R.string.cancel), onClick = { UpdateController.cancel() }, kind = BadoButtonKind.QUIET)
            } else {
                BadoButton(stringResource(R.string.close), onClick = { UpdateController.cancel() }, kind = BadoButtonKind.QUIET)
            }
        },
    )
}

@Composable
private fun UpdateProblemDialog(context: Context, problem: UpdateProblem) {
    val dismiss: () -> Unit = { UpdateController.problem = null }
    val offer = UpdateController.offer
    val title = when (problem) {
        UpdateProblem.NeedsInstallPermission -> stringResource(R.string.update_perm_title)
        UpdateProblem.Metered -> stringResource(R.string.update_metered_title)
        UpdateProblem.SignatureMismatch -> stringResource(R.string.update_signature_title)
        else -> stringResource(R.string.update_section)
    }
    val body = when (problem) {
        UpdateProblem.NeedsInstallPermission -> stringResource(R.string.update_perm_body)
        UpdateProblem.Metered -> stringResource(R.string.update_metered_body, offer?.let { size(context, it.apk.size) } ?: "")
        UpdateProblem.SignatureMismatch -> stringResource(R.string.update_signature_body)
        UpdateProblem.HashMismatch -> stringResource(R.string.update_hash_body)
        UpdateProblem.NoApk -> stringResource(R.string.update_no_apk)
        is UpdateProblem.DownloadFailed -> stringResource(R.string.update_failed_download, problem.message)
        is UpdateProblem.InstallFailed -> stringResource(R.string.update_failed_install, problem.message)
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(body, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            when (problem) {
                UpdateProblem.NeedsInstallPermission -> BadoButton(stringResource(R.string.update_perm_open), onClick = {
                    dismiss()
                    try {
                        context.startActivity(UpdateInstaller.permissionIntent(context))
                    } catch (_: android.content.ActivityNotFoundException) {
                        Support.open(context, UpdateConfig.RELEASES_PAGE)
                    }
                }, kind = BadoButtonKind.QUIET)
                UpdateProblem.Metered -> BadoButton(stringResource(R.string.update_metered_go), onClick = {
                    dismiss()
                    if (offer != null) UpdateController.update(context, offer, allowMetered = true)
                }, kind = BadoButtonKind.QUIET)
                UpdateProblem.SignatureMismatch, UpdateProblem.NoApk -> BadoButton(stringResource(R.string.update_open_page), onClick = {
                    dismiss()
                    Support.open(context, UpdateConfig.RELEASES_PAGE)
                }, kind = BadoButtonKind.QUIET)
                else -> BadoButton(stringResource(R.string.ok), onClick = dismiss, kind = BadoButtonKind.QUIET)
            }
        },
        dismissButton = {
            when (problem) {
                UpdateProblem.Metered -> BadoButton(stringResource(R.string.update_metered_wait), onClick = dismiss, kind = BadoButtonKind.QUIET)
                UpdateProblem.NeedsInstallPermission, UpdateProblem.SignatureMismatch, UpdateProblem.NoApk ->
                    BadoButton(stringResource(R.string.close), onClick = dismiss, kind = BadoButtonKind.QUIET)
                else -> Unit
            }
        },
    )
}

/** "Last check: 2 Dec 14:05 · up to date" for Settings → About. */
@Composable
internal fun updateStatusText(): String {
    val settings = UpdateSettings.get(LocalContext.current)
    if (UpdateController.checking) return stringResource(R.string.update_checking)
    val at = settings.lastCheck
    if (at <= 0L) return stringResource(R.string.update_never)
    val locale = LocalConfiguration.current.locales[0]
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(at))
    val detail = settings.lastDetail.orEmpty()
    val result = when (settings.lastOutcome) {
        UpdateSettings.AVAILABLE -> stringResource(R.string.update_result_available, UpdateCore.shortName(detail))
        UpdateSettings.NO_APK -> stringResource(R.string.update_result_no_apk, UpdateCore.shortName(detail))
        UpdateSettings.FAILED -> stringResource(R.string.update_result_failed, detail)
        else -> stringResource(R.string.update_result_latest)
    }
    return stringResource(R.string.update_last, time, result)
}
