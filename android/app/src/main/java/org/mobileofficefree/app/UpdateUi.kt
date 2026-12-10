package org.mobileofficefree.app

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** The installed build's name, as Settings shows it ("0.1.0-dev.245"). */
internal fun installedVersionName(): String = BuildConfig.VERSION_NAME

private fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)

/**
 * The home screen's tiny note about the update (ADR-0007): a small pill in the top bar, so a
 * new version is noticed without taking the list's room.
 * - Just after the in-app update: "Updated: dev.NNN", once; it goes after a few seconds or on a tap.
 * - A later build: "New version dev.NNN"; a tap opens its details (Update / Later / Skip), the ×
 *   hides it for this version (remembered; a later version shows again).
 * The visual pill is small; each tap target is at least 48 dp. Colours come from the theme
 * (primary on the top bar's primaryContainer), so every app theme and the dark theme work.
 */
@Composable
fun UpdatePills(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val updated = UpdateController.justUpdated
    if (updated != null) {
        LaunchedEffect(updated) {
            delay(UPDATED_PILL_MS)
            UpdateController.justUpdated = null
        }
        TinyPill(
            text = stringResource(R.string.update_updated_pill, updated),
            icon = BadoIcons.Check,
            description = stringResource(R.string.update_updated_pill, updated),
            onClick = { UpdateController.justUpdated = null },
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        return
    }
    val offer = UpdateController.offer ?: return
    if (!UpdateCore.showOfferPill(offer.code, UpdateController.dismissedCode, UpdateController.skippedCode)) return
    // Not while the update downloads or installs: its dialog says more.
    if (UpdateController.phase !is UpdatePhase.Idle) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TinyPill(
            text = stringResource(R.string.update_pill, offer.shortName),
            icon = BadoIcons.Download,
            description = stringResource(R.string.update_pill_desc, offer.shortName),
            onClick = { UpdateController.showDetails = true },
            modifier = Modifier.weight(1f, fill = false),
        )
        val hide = stringResource(R.string.update_pill_hide, offer.shortName)
        Box(
            Modifier.size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { UpdateController.later(context, offer.code) }
                .semantics { contentDescription = hide },
            contentAlignment = Alignment.Center,
        ) {
            Icon(BadoIcons.Close, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** How long the one-time "Updated" pill stays. */
private const val UPDATED_PILL_MS = 6_000L

/** A small rounded pill (about 28 dp high at normal text size) with a 48 dp tap target. */
@Composable
private fun TinyPill(text: String, icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(colors.primary)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = colors.onPrimary)
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = colors.onPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                BadoButton(stringResource(R.string.update_later), onClick = { UpdateController.later(context, offer.code) }, kind = BadoButtonKind.QUIET)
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
        UpdateProblem.InstallAborted -> stringResource(R.string.update_aborted_title)
        UpdateProblem.AutoBlocker, is UpdateProblem.InstallBlocked -> stringResource(R.string.update_blocked_title)
        else -> stringResource(R.string.update_section)
    }
    val body = when (problem) {
        UpdateProblem.NeedsInstallPermission -> stringResource(R.string.update_perm_body)
        UpdateProblem.Metered -> stringResource(R.string.update_metered_body, offer?.let { size(context, it.apk.size) } ?: "")
        UpdateProblem.SignatureMismatch -> stringResource(R.string.update_signature_body)
        UpdateProblem.HashMismatch -> stringResource(R.string.update_hash_body)
        UpdateProblem.NoApk -> stringResource(R.string.update_no_apk)
        UpdateProblem.RecoveryNotReady -> stringResource(R.string.update_recovery_body)
        is UpdateProblem.DownloadFailed -> stringResource(R.string.update_failed_download, problem.message)
        is UpdateProblem.InstallFailed -> stringResource(R.string.update_failed_install, problem.message)
        UpdateProblem.InstallAborted -> stringResource(R.string.update_aborted_body)
        UpdateProblem.AutoBlocker -> stringResource(R.string.update_auto_blocker_body)
        is UpdateProblem.InstallBlocked -> stringResource(R.string.update_blocked_body, problem.message) +
            // Named only on Samsung phones, where Auto Blocker is a likely source of such a block.
            (if (android.os.Build.MANUFACTURER.equals("samsung", ignoreCase = true)) "\n\n" + stringResource(R.string.update_blocked_samsung) else "")
    }
    // After a failed or interrupted installation: try again with the kept download, or let
    // Android's own installer take the verified file.
    val retry = offer != null && problem.offersSystemInstaller
    AlertDialog(
        onDismissRequest = {
            if (problem == UpdateProblem.NeedsInstallPermission) UpdateController.forgetPendingInstall(context)
            dismiss()
        },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(body)
                if (retry && offer != null) {
                    Spacer(Modifier.height(8.dp))
                    BadoButton(stringResource(R.string.update_system_installer), onClick = {
                        dismiss()
                        UpdateController.installWithSystemInstaller(context, offer)
                    }, kind = BadoButtonKind.QUIET)
                }
            }
        },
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
                else -> if (retry && offer != null) {
                    BadoButton(stringResource(R.string.update_retry), onClick = {
                        dismiss()
                        // Uses the kept, verified download (no new download, so no data question).
                        UpdateController.update(context, offer, allowMetered = false)
                    }, kind = BadoButtonKind.QUIET)
                } else {
                    BadoButton(stringResource(R.string.ok), onClick = dismiss, kind = BadoButtonKind.QUIET)
                }
            }
        },
        dismissButton = {
            when (problem) {
                UpdateProblem.Metered -> BadoButton(stringResource(R.string.update_metered_wait), onClick = dismiss, kind = BadoButtonKind.QUIET)
                UpdateProblem.NeedsInstallPermission -> BadoButton(stringResource(R.string.close), onClick = {
                    UpdateController.forgetPendingInstall(context)
                    dismiss()
                }, kind = BadoButtonKind.QUIET)
                UpdateProblem.SignatureMismatch, UpdateProblem.NoApk ->
                    BadoButton(stringResource(R.string.close), onClick = dismiss, kind = BadoButtonKind.QUIET)
                else -> {
                    if (retry) BadoButton(stringResource(R.string.close), onClick = dismiss, kind = BadoButtonKind.QUIET)
                }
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
    // The formatter loads the locale's date patterns on first use, so it runs off the UI thread
    // ("…" for the moment until it is ready).
    val formatted = androidx.compose.runtime.produceState<String?>(null, at, locale) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(at)) }.getOrElse { Date(at).toString() }
        }
    }.value
    val time = formatted ?: "…"
    val detail = settings.lastDetail.orEmpty()
    val result = when (settings.lastOutcome) {
        UpdateSettings.AVAILABLE -> stringResource(R.string.update_result_available, UpdateCore.shortName(detail))
        UpdateSettings.NO_APK -> stringResource(R.string.update_result_no_apk, UpdateCore.shortName(detail))
        UpdateSettings.FAILED -> stringResource(R.string.update_result_failed, detail)
        else -> stringResource(R.string.update_result_latest)
    }
    return stringResource(R.string.update_last, time, result)
}
