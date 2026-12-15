package com.oddbitlab.hox.update

import android.app.Application
import android.content.Context
import android.provider.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** The install handoff across Android's unknown-apps permission screen, with the real preferences and cache file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCenterInstallTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)
    private val bytes = ByteArray(4_096) { (it % 251).toByte() }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun update(): PlatformUpdate {
        val digest = sha256(bytes)
        return PlatformUpdate("android", "9.9.9", 99, "https://oddbitlab.com/hox.apk", bytes.size.toLong(),
            digest, "1", LocalizedChanges(emptyMap(), emptyMap()))
    }

    private fun writeApk(update: PlatformUpdate, contents: ByteArray = bytes): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(directory, "hox-${update.versionCode}.apk").apply { writeBytes(contents) }
    }

    private fun offer(update: PlatformUpdate) {
        val manifest = UpdateManifest(mapOf("android" to update), emptyList())
        val apply = UpdateCenter::class.java.getDeclaredMethod("applyManifest", Context::class.java, UpdateManifest::class.java)
        apply.isAccessible = true
        apply.invoke(UpdateCenter, context, manifest)
    }

    private fun readyWithMarker(): PlatformUpdate {
        val update = update()
        writeApk(update)
        prefs.edit().putBoolean("automatic", false).commit()
        offer(update)
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
        UpdateCenter.appOpened(context)
        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        assertFalse(UpdateCenter.installDownloaded(context))
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(context).nextStartedActivity?.action)
        assertEquals(update.versionCode, prefs.getLong("pendingInstallVersionCode", 0L))
        assertEquals(update.sha256, prefs.getString("pendingInstallSha256", null))
        return update
    }

    @Before fun cleanBefore() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        File(context.cacheDir, "updates").deleteRecursively()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
    }

    @After fun cleanAfter() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        File(context.cacheDir, "updates").deleteRecursively()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
    }

    @Test fun installWithoutPermissionPersistsTheMarkerAndKeepsTheCardReady() {
        val update = readyWithMarker()
        assertEquals(update.versionCode, prefs.getLong("pendingInstallVersionCode", 0L))
        assertEquals(update.sha256, prefs.getString("pendingInstallSha256", null))
        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
    }

    @Test fun resumeWithPermissionStartsTheInstallerOnceAndClearsTheMarker() {
        readyWithMarker()
        UpdateCenter.resetForTest()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)

        UpdateCenter.appOpened(context)
        val sessions = context.packageManager.packageInstaller.mySessions
        assertEquals(1, sessions.size)
        assertEquals(context.packageName, sessions.single().appPackageName)
        assertEquals(0L, prefs.getLong("pendingInstallVersionCode", 0L))
        assertNull(prefs.getString("pendingInstallSha256", null))

        UpdateCenter.appOpened(context)
        assertEquals(1, context.packageManager.packageInstaller.mySessions.size)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun resumeWithoutPermissionKeepsTheReadyCardAndDoesNotInstall() {
        readyWithMarker()
        UpdateCenter.resetForTest()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)

        UpdateCenter.appOpened(context)
        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        assertTrue(prefs.contains("pendingInstallVersionCode"))
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun aChangedDownloadClearsTheMarkerAndReturnsTheCardToDownload() {
        val update = readyWithMarker()
        writeApk(update, bytes.copyOf().also { it[0] = (it[0] + 1).toByte() })
        UpdateCenter.resetForTest()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)

        UpdateCenter.appOpened(context)
        assertEquals(0L, prefs.getLong("pendingInstallVersionCode", 0L))
        assertEquals(UpdateCenter.AppTransfer.Idle, UpdateCenter.state.transfer)
        assertNotNull(UpdateCenter.state.appUpdate)
        assertNull(shadowOf(context).nextStartedActivity)
    }
}
