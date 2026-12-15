package com.oddbitlab.hox.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingInstallDecisionTest {
    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    private val update = PlatformUpdate("android", "0.3.21", 42, "https://oddbitlab.com/hox.apk", 123_456,
        sha256, "31", LocalizedChanges(emptyMap(), emptyMap()))
    private val pending = PendingInstall(update.versionCode, update.sha256)
    private val downloaded = DownloadedApk(update.size, update.sha256)

    @Test fun installWithoutPermissionStoresTheVerifiedApkMarker() {
        val plan = PendingInstallDecision.pressed(update, downloaded, canInstall = false)
        assertTrue(plan.openPermission)
        assertEquals(PendingInstall(42, sha256), plan.markerToSave)
        assertTrue(plan.keepReadyCard)
        assertFalse(plan.install)
    }

    @Test fun resumeWithPermissionInstallsOnceAndClearsTheMarker() {
        val plan = PendingInstallDecision.resume(pending, update, downloaded, canInstall = true)
        assertTrue(plan.install)
        assertTrue(plan.clearMarker)
        // Once that marker is gone, another resume is not another install request.
        val again = PendingInstallDecision.resume(null, update, downloaded, canInstall = true)
        assertFalse(again.install)
    }

    @Test fun resumeWithoutPermissionKeepsTheReadyCardAndDoesNotInstall() {
        val plan = PendingInstallDecision.resume(pending, update, downloaded, canInstall = false)
        assertFalse(plan.install)
        assertTrue(plan.keepReadyCard)
        assertFalse(plan.clearMarker)
        assertFalse(plan.showDownloadState)
    }

    @Test fun aChangedHashClearsTheMarkerAndReturnsToDownload() {
        val changed = downloaded.copy(sha256 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789")
        val plan = PendingInstallDecision.resume(pending, update, changed, canInstall = true)
        assertFalse(plan.install)
        assertTrue(plan.clearMarker)
        assertTrue(plan.showDownloadState)
        assertNull(PendingInstallDecision.resume(pending, update, null, canInstall = true).markerToSave)
        assertTrue(PendingInstallDecision.resume(pending, update, null, canInstall = true).clearMarker)
    }
}
