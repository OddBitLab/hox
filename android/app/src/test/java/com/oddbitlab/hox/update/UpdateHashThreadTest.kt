package com.oddbitlab.hox.update

import android.app.Application
import android.content.Context
import android.os.Looper
import java.io.File
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The whole-APK hash of a downloaded update never runs on the main thread: opening the app restores the
 * download card on a worker, and the Install tap decides on a worker too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateHashThreadTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)
    private val bytes = ByteArray(4_096) { (it % 251).toByte() }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun writeApk(versionCode: Long = 99): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(directory, "hox-$versionCode.apk").apply { writeBytes(bytes) }
    }

    private fun offerSavedUpdate() {
        val update = PlatformUpdate("android", "9.9.9", 99, "https://oddbitlab.com/hox.apk",
            bytes.size.toLong(), sha256(bytes), "1", LocalizedChanges(emptyMap(), emptyMap()))
        val manifest = UpdateManifest(mapOf("android" to update), emptyList())
        val apply = UpdateCenter::class.java.getDeclaredMethod("applyManifest", Context::class.java, UpdateManifest::class.java)
        apply.isAccessible = true
        apply.invoke(UpdateCenter, context, manifest)
    }

    @Before fun cleanBefore() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        File(context.cacheDir, "updates").deleteRecursively()
        UpdateNetwork.lastHashThread = null
    }

    @After fun cleanAfter() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
        File(context.cacheDir, "updates").deleteRecursively()
    }

    @Test fun openingTheAppHashesTheDownloadedApkOffTheMainThread() {
        prefs.edit().putBoolean("automatic", false).commit()
        writeApk()
        offerSavedUpdate()
        assertEquals(Looper.getMainLooper().thread, Thread.currentThread())

        UpdateCenter.appOpened(context)
        UpdateCenter.awaitOpenForTest()

        assertTrue("the download was restored", UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Ready)
        assertTrue("the APK was hashed", UpdateNetwork.lastHashThread != null)
        assertNotSame("the hash did not run on the main thread",
            Looper.getMainLooper().thread, UpdateNetwork.lastHashThread)
    }

    @Test fun openingTheAppWithoutAnApkNeverHashes() {
        prefs.edit().putBoolean("automatic", false).commit()
        UpdateCenter.appOpened(context)
        UpdateCenter.awaitOpenForTest()
        assertEquals(null, UpdateNetwork.lastHashThread)
    }
}
