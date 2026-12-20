package com.oddbitlab.hox.update

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import com.oddbitlab.hox.problems.HexProblems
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateInstallStatusTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)
    private val bytes = ByteArray(4_096) { (it % 251).toByte() }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun update(): PlatformUpdate = PlatformUpdate("android", "9.9.9", 99, "https://oddbitlab.com/hox.apk",
        bytes.size.toLong(), sha256(bytes), "1", LocalizedChanges(emptyMap(), emptyMap()))

    private fun writeApk(update: PlatformUpdate) {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        File(directory, "hox-${update.versionCode}.apk").writeBytes(bytes)
    }

    private fun offer(update: PlatformUpdate) {
        val manifest = UpdateManifest(mapOf("android" to update), emptyList())
        val apply = UpdateCenter::class.java.getDeclaredMethod("applyManifest", Context::class.java, UpdateManifest::class.java)
        apply.isAccessible = true
        apply.invoke(UpdateCenter, context, manifest)
    }

    private fun readyUpdate(): PlatformUpdate {
        val update = update()
        writeApk(update)
        prefs.edit().putBoolean("automatic", false).commit()
        offer(update)
        UpdateCenter.appOpened(context)
        UpdateCenter.awaitOpenForTest()
        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        shadowOf(context).clearNextStartedActivities()
        return update
    }

    @Before fun cleanBefore() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        HexProblems.clearForTest(context)
        File(context.cacheDir, "updates").deleteRecursively()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(true)
        shadowOf(context).clearNextStartedActivities()
    }

    @After fun cleanAfter() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        HexProblems.clearForTest(context)
        File(context.cacheDir, "updates").deleteRecursively()
        shadowOf(context.packageManager).setCanRequestPackageInstalls(false)
    }

    @Test fun successStartsNothingAndLeavesTheReadyCardAlone() {
        readyUpdate()

        UpdateCenter.installSessionStatus(context, 11, PackageInstaller.STATUS_SUCCESS, null, null)

        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun pendingUserActionStartsTheSystemConfirmationIntent() {
        readyUpdate()
        val confirmation = Intent("com.oddbitlab.hox.test.CONFIRM_INSTALL")

        UpdateCenter.installSessionStatus(context, 12, PackageInstaller.STATUS_PENDING_USER_ACTION, null, confirmation)

        val started = shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals("com.oddbitlab.hox.test.CONFIRM_INSTALL", started?.action)
        assertTrue((started?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun failureKeepsTheCardRecordsItAndFallsBackOnlyOnce() {
        readyUpdate()

        UpdateCenter.installSessionStatus(context, 13, PackageInstaller.STATUS_FAILURE_INVALID,
            "bad package at /data/user/0/example/hox.apk", null)

        val fallback = shadowOf(context).nextStartedActivity
        assertNotNull(fallback)
        assertEquals(Intent.ACTION_VIEW, fallback?.action)
        assertEquals("application/vnd.android.package-archive", fallback?.type)
        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        val problem = HexProblems.entries(context).firstOrNull { it.message.startsWith("update_install_session_failed") }
        assertNotNull(problem)
        assertTrue(problem!!.message.contains("status=${PackageInstaller.STATUS_FAILURE_INVALID}"))
        assertTrue(problem.message.contains("[path]"))
        assertFalse(problem.message.contains("/data/user"))

        UpdateCenter.installSessionStatus(context, 13, PackageInstaller.STATUS_FAILURE_INVALID,
            "bad package at /data/user/0/example/hox.apk", null)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun abortReturnsToTheReadyCardWithoutFallback() {
        readyUpdate()

        UpdateCenter.installSessionStatus(context, 14, PackageInstaller.STATUS_FAILURE_ABORTED, null, null)

        assertTrue(UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        assertNull(shadowOf(context).nextStartedActivity)
        assertFalse(HexProblems.entries(context).any { it.message.startsWith("update_install_session_failed") })
    }

    @Test fun installUsesAPackageInstallerSessionRatherThanTheViewFallback() {
        readyUpdate()

        assertTrue(UpdateCenter.installDownloaded(context))

        val sessions = context.packageManager.packageInstaller.mySessions
        assertEquals(1, sessions.size)
        assertEquals(context.packageName, sessions.single().appPackageName)
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test fun receiverStartsTheConfirmationCarriedByItsStatusBroadcast() {
        readyUpdate()
        val confirmation = Intent("com.oddbitlab.hox.test.RECEIVER_CONFIRM_INSTALL")
        val status = Intent(INSTALL_STATUS_ACTION)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, 21)
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, confirmation)

        UpdateInstallReceiver().onReceive(context, status)
        // The receiver hands the status to the update worker (hashing stays off the main thread).
        UpdateCenter.awaitOpenForTest()

        val started = shadowOf(context).nextStartedActivity
        assertNotNull(started)
        assertEquals("com.oddbitlab.hox.test.RECEIVER_CONFIRM_INSTALL", started?.action)
        assertTrue((started?.flags ?: 0) and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun installStatusReceiverIsPresentAndNotExported() {
        val info = context.packageManager.getReceiverInfo(ComponentName(context, UpdateInstallReceiver::class.java), 0)

        assertFalse(info.exported)
    }

    @Test fun aSessionExceptionBeforeCommitAbandonsTheSession() {
        val update = update()
        val missing = File(context.cacheDir, "missing-update.apk")

        assertFalse(UpdateSessionInstall.install(context, update, missing))

        assertTrue(context.packageManager.packageInstaller.mySessions.isEmpty())
        assertTrue(HexProblems.entries(context).any { it.message == "update_install_session_start_failed" })
    }
}
