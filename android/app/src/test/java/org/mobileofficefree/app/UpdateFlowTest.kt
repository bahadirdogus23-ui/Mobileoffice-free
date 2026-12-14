package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.mobileofficefree.app.UpdateCore.InstallVerdict as V
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The update pill, the relaunch marker and the installer status mapping (UpdateCore). */
class UpdateFlowTest {
    private val minute = 60_000L
    private val t0 = 1_800_000_000_000L

    @Test
    fun pillShowsForANewOfferOnly() {
        assertFalse(UpdateCore.showOfferPill(null, 0, 0))
        assertTrue(UpdateCore.showOfferPill(246, 0, 0))
    }

    @Test
    fun dismissingHidesThatVersionButNotALaterOne() {
        assertFalse(UpdateCore.showOfferPill(246, dismissedCode = 246, skippedCode = 0))
        assertTrue(UpdateCore.showOfferPill(247, dismissedCode = 246, skippedCode = 0))
        // An older offer than the one put off (a manifest rolled back) stays hidden.
        assertFalse(UpdateCore.showOfferPill(245, dismissedCode = 246, skippedCode = 0))
    }

    @Test
    fun skippedVersionStaysHidden() {
        assertFalse(UpdateCore.showOfferPill(246, dismissedCode = 0, skippedCode = 246))
        assertTrue(UpdateCore.showOfferPill(247, dismissedCode = 0, skippedCode = 246))
    }

    @Test
    fun freshMarkerForTheInstalledVersionReopens() {
        assertTrue(UpdateCore.relaunchMarkerFresh(t0 + 2 * minute, t0, 246, 246L))
        assertTrue(UpdateCore.relaunchMarkerFresh(t0 + UpdateCore.RELAUNCH_WINDOW_MS, t0, 246, 246L))
    }

    @Test
    fun staleOrForeignMarkersNeverReopen() {
        // Too old.
        assertFalse(UpdateCore.relaunchMarkerFresh(t0 + UpdateCore.RELAUNCH_WINDOW_MS + 1, t0, 246, 246L))
        // Another version was installed (a sideload, Play): not the in-app update.
        assertFalse(UpdateCore.relaunchMarkerFresh(t0 + minute, t0, 246, 247L))
        assertFalse(UpdateCore.relaunchMarkerFresh(t0 + minute, t0, 246, 245L))
        // No marker, or a clock set back.
        assertFalse(UpdateCore.relaunchMarkerFresh(t0, 0L, 0, 246L))
        assertFalse(UpdateCore.relaunchMarkerFresh(t0 - minute, t0, 246, 246L))
    }

    @Test
    fun updatedPillOnlyForTheRunningVersion() {
        assertTrue(UpdateCore.announceUpdated(246, 246L))
        assertFalse(UpdateCore.announceUpdated(0, 246L))
        assertFalse(UpdateCore.announceUpdated(245, 246L))
    }

    @Test
    fun installGoesOnAfterThePermissionOnlyWhenItFits() {
        assertTrue(UpdateCore.resumeInstallDue(t0 + minute, t0, 246, 246, canInstall = true))
        assertFalse(UpdateCore.resumeInstallDue(t0 + minute, t0, 246, 246, canInstall = false))
        assertFalse(UpdateCore.resumeInstallDue(t0 + minute, t0, 246, 247, canInstall = true))
        assertFalse(UpdateCore.resumeInstallDue(t0 + minute, t0, 246, null, canInstall = true))
        assertFalse(UpdateCore.resumeInstallDue(t0 + UpdateCore.RELAUNCH_WINDOW_MS + 1, t0, 246, 246, canInstall = true))
        assertFalse(UpdateCore.resumeInstallDue(t0 + minute, 0L, 0, 246, canInstall = true))
    }

    @Test
    fun installerStatusesMapToWhatThePersonIsTold() {
        assertEquals(V.SUCCESS, UpdateCore.installVerdict(UpdateCore.INSTALL_SUCCESS, null))
        assertEquals(V.PENDING_USER_ACTION, UpdateCore.installVerdict(UpdateCore.INSTALL_PENDING_USER_ACTION, null))
        // Aborted is no longer silent: it has its own message.
        assertEquals(V.ABORTED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_ABORTED, null))
        assertEquals(V.ABORTED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_ABORTED, "User rejected permissions"))
        assertEquals(V.BLOCKED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_BLOCKED, "INSTALL_FAILED_USER_RESTRICTED"))
        assertEquals(V.SIGNATURE, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"))
        assertEquals(V.SIGNATURE, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_CONFLICT, null))
        assertEquals(V.FAILED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_STORAGE, "INSTALL_FAILED_INSUFFICIENT_STORAGE"))
        assertEquals(V.FAILED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE, null))
    }

    @Test
    fun autoBlockerOnlyWhenTheMessageNamesIt() {
        assertEquals(V.AUTO_BLOCKER, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_BLOCKED, "Blocked by Auto Blocker"))
        assertEquals(V.AUTO_BLOCKER, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_ABORTED, "auto_blocker policy"))
        assertEquals(V.AUTO_BLOCKER, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE, "Otomatik Engelleyici kurulumu engelledi"))
        assertEquals(V.AUTO_BLOCKER, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE, "OTOMATİK ENGELLEYİCİ"))
        // A plain block names nothing.
        assertEquals(V.BLOCKED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_BLOCKED, null))
    }

    @Test
    fun samsungSelfUpdateBlockIsABlockNotACancel() {
        val samsung = "INSTALL_FAILED_ABORTED: Self update is blocked by unknown source package"
        assertTrue(UpdateCore.isSelfUpdateBlocked(samsung))
        assertTrue(UpdateCore.isSelfUpdateBlocked("SELF UPDATE IS BLOCKED BY UNKNOWN SOURCE PACKAGE"))
        assertFalse(UpdateCore.isSelfUpdateBlocked(null))
        assertFalse(UpdateCore.isSelfUpdateBlocked("User rejected permissions"))
        assertEquals(V.BLOCKED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_ABORTED, samsung))
        assertEquals(V.BLOCKED, UpdateCore.installVerdict(UpdateCore.INSTALL_FAILURE_BLOCKED, samsung))
    }

    @Test
    fun systemInstallerIsUsedWhileTheBlockStillApplies() {
        val fp = "samsung/x/y:17/AP1/123:user/release-keys"
        // Remembered for this build and the later ones the system installer puts in its place.
        assertTrue(UpdateCore.preferSystemInstaller(246L, fp, 246L, fp))
        assertTrue(UpdateCore.preferSystemInstaller(246L, fp, 250L, fp))
        // Nothing remembered.
        assertFalse(UpdateCore.preferSystemInstaller(0L, null, 246L, fp))
        assertFalse(UpdateCore.preferSystemInstaller(246L, null, 246L, fp))
        assertFalse(UpdateCore.preferSystemInstaller(246L, "", 246L, ""))
        // A system update, or an older build installed some other way: the session is tried again.
        assertFalse(UpdateCore.preferSystemInstaller(246L, fp, 246L, "samsung/x/y:17/AP1/124:user/release-keys"))
        assertFalse(UpdateCore.preferSystemInstaller(246L, fp, 245L, fp))
    }

    @Test
    fun statusNamesForTheEventLog() {
        assertEquals("FAILURE_ABORTED", UpdateCore.installStatusName(3))
        assertEquals("PENDING_USER_ACTION", UpdateCore.installStatusName(-1))
        assertEquals("STATUS_42", UpdateCore.installStatusName(42))
    }
}
