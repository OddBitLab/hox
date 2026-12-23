package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Delete download while a transfer runs: a download asked for at once starts, and the stopped transfer, still unwinding,
 * never touches the new one's part file or state. No network: the transfers are their start, file access and end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelStoreTest {
    private val store = ModelStore.english
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun part(dir: File) = File(dir, store.fileName.substringBeforeLast('.') + ".part")

    @Test fun aDownloadAskedForRightAfterADeleteStartsAndTheStoppedOneLeavesItsFileAlone() {
        val dir = createTempDirectory().toFile()
        val part = part(dir)
        val old = store.begin()
        store.owned(old) { part.writeBytes(byteArrayOf(9, 9)) }
        assertTrue(store.downloading)
        store.deleteIn(dir)
        assertFalse("a delete frees the store at once", store.downloading)
        assertFalse(part.exists())
        val new = store.begin()
        store.owned(new) { part.writeBytes(byteArrayOf(1, 2, 3)) }
        // The stopped transfer can't delete, truncate or write the new one's part file.
        assertThrows(ModelStore.Deleted::class.java) { store.owned(old) { part.delete() } }
        assertThrows(ModelStore.Deleted::class.java) { store.owned(old) { FileOutputStream(part, false).close() } }
        assertEquals(3L, part.length())
        // Its end leaves the new download's file and state alone; the new one's own end frees the store.
        assertTrue(store.endedStopped(old, dir))
        assertTrue(part.exists())
        assertTrue(store.downloading)
        assertFalse(store.endedStopped(new, dir))
        assertFalse(store.downloading)
        store.deleteIn(dir)
    }

    @Test fun aStoppedTransferWithNothingAfterItClearsWhatItWroteLast() {
        val dir = createTempDirectory().toFile()
        val part = part(dir)
        val old = store.begin()
        store.deleteIn(dir)
        part.writeBytes(byteArrayOf(1)) // a last write already under way when the delete came
        assertTrue(store.endedStopped(old, dir))
        assertFalse(part.exists())
        assertEquals(ModelStore.State.Available, store.state.value)
        assertFalse(store.downloading)
    }

    @Test fun aVerifiedMarkerSkipsHashingUntilTheFileChanges() {
        val bytes = "model bytes".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = ModelStore("test-model", bytes.size.toLong(), hash, "https://example.org/model.gguf", "bin")
        val dir = createTempDirectory().toFile()
        val file = File(dir, model.fileName)
        file.writeBytes(bytes)
        val at = file.lastModified()
        assertEquals(file, model.verifiedIn(dir, context))
        // Same path, length and lastModified: the marker is trusted without hashing the new bytes.
        val changed = ByteArray(bytes.size) { (bytes[it].toInt() + 1).toByte() }
        file.writeBytes(changed)
        assertTrue(file.setLastModified(at))
        assertEquals(file, model.verifiedIn(dir, context))
        // Touching the file invalidates the marker; the changed bytes then fail the hash and are deleted.
        assertTrue(file.setLastModified(at + 10_000))
        assertEquals(null, model.verifiedIn(dir, context))
        assertFalse(file.exists())
    }

    @Test fun deletingAModelForgetsItsVerificationMarkerOnDiskAndInMemory() {
        val bytes = "model delete marker bytes".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = ModelStore("test-delete-verify", bytes.size.toLong(), hash, "https://example.org/model.gguf", "bin")
        val dir = createTempDirectory().toFile()
        try {
            val file = File(dir, model.fileName)
            file.writeBytes(bytes)
            val at = file.lastModified()
            assertEquals(file, model.verifiedIn(dir, context))
            val prefs = context.getSharedPreferences("modelVerification", Context.MODE_PRIVATE)
            val path = file.absolutePath
            assertEquals(1, prefs.all.keys.count { path in it })
            model.deleteIn(dir)
            assertFalse(file.exists())
            assertEquals("deleteIn clears the persisted marker", 0, prefs.all.keys.count { path in it })
            val changed = ByteArray(bytes.size) { (bytes[it].toInt() + 1).toByte() }
            file.writeBytes(changed)
            assertTrue(file.setLastModified(at))
            assertEquals("same size and time is hashed again after delete", null, model.verifiedIn(dir, context))
            assertFalse(file.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun deletingAModelForgetsItsInMemoryVerificationWithoutContext() {
        val bytes = "model in memory bytes".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = ModelStore("test-delete-memory", bytes.size.toLong(), hash, "https://example.org/model.gguf", "bin")
        val dir = createTempDirectory().toFile()
        try {
            val file = File(dir, model.fileName)
            file.writeBytes(bytes)
            val at = file.lastModified()
            assertEquals(file, model.verifiedIn(dir, null))
            model.deleteIn(dir)
            val changed = ByteArray(bytes.size) { (bytes[it].toInt() + 1).toByte() }
            file.writeBytes(changed)
            assertTrue(file.setLastModified(at))
            assertEquals(null, model.verifiedIn(dir, null))
            assertFalse(file.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun aFailedFileIsForgottenSoARecreatedFileWithTheSameIdentityIsHashedAgain() {
        val bytes = "model recovered bytes".toByteArray()
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val model = ModelStore("test-failed-clear", bytes.size.toLong(), hash, "https://example.org/model.gguf", "bin")
        val dir = createTempDirectory().toFile()
        try {
            val file = File(dir, model.fileName)
            file.writeBytes(ByteArray(bytes.size))
            val at = file.lastModified()
            assertEquals("wrong bytes fail and are deleted", null, model.verifiedIn(dir, context))
            assertFalse(file.exists())
            file.writeBytes(bytes)
            assertTrue(file.setLastModified(at))
            assertEquals("the failed check is forgotten, so the recreated file is verified",
                file, model.verifiedIn(dir, context))
        } finally { dir.deleteRecursively() }
    }

    @Test fun leavingTheScreenGivesTheWifiWatchBackAndComingBackTakesItAgain() {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val shadow = org.robolectric.Shadows.shadowOf(cm)
        // A connected network without the unmetered capability: mobile data.
        val network = org.robolectric.shadows.ShadowNetwork.newInstance(android.net.ConnectivityManager.TYPE_MOBILE)
        val info = org.robolectric.shadows.ShadowNetworkInfo.newInstance(android.net.NetworkInfo.DetailedState.CONNECTED,
            android.net.ConnectivityManager.TYPE_MOBILE, 0, true, android.net.NetworkInfo.State.CONNECTED)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        shadow.setNetworkCapabilities(network, org.robolectric.shadows.ShadowNetworkCapabilities.newInstance())
        val model = ModelStore("test-wifi-leave", 100L, "hash", "https://example.org/model.gguf", "bin", wifiFirst = true)
        model.refresh(context)
        val screen = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try {
            model.download(context)
            assertEquals(ModelStore.State.WaitingForWifi, model.state.value)
            assertEquals(1, shadow.networkCallbacks.size)
            screen.pause().stop()
            assertEquals("nobody is looking: the callback is given back", 0, shadow.networkCallbacks.size)
            screen.restart().start().resume()
            assertEquals(ModelStore.State.WaitingForWifi, model.state.value)
            assertEquals("back in front, the wait watches again", 1, shadow.networkCallbacks.size)
        } finally {
            model.deleteIn(createTempDirectory().toFile())
            screen.pause().stop().destroy()
        }
    }

    @Test fun theWifiWatchCallbackIsUnregisteredWhenTheWaitEnds() {
        // The network callback must not live until process death; it goes when the download starts, ends
        // or is deleted, and the next wait registers again.
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val shadow = org.robolectric.Shadows.shadowOf(cm)
        val model = ModelStore("test-wifi-watch", 100L, "hash", "https://example.org/model.gguf", "bin", wifiFirst = true)
        val watch = ModelStore::class.java.getDeclaredMethod("watchNetwork", Context::class.java).apply { isAccessible = true }
        val dir = createTempDirectory().toFile()
        try {
            assertEquals(0, shadow.networkCallbacks.size)
            watch.invoke(model, context)
            assertEquals("the wait registers one callback", 1, shadow.networkCallbacks.size)
            val mine = model.begin()
            assertEquals("the download's start unregisters it", 0, shadow.networkCallbacks.size)
            watch.invoke(model, context)
            assertEquals(1, shadow.networkCallbacks.size)
            model.endedStopped(mine, dir)
            assertEquals("the transfer's end unregisters it", 0, shadow.networkCallbacks.size)
            watch.invoke(model, context)
            assertEquals(1, shadow.networkCallbacks.size)
            model.deleteIn(dir)
            assertEquals("a delete unregisters it", 0, shadow.networkCallbacks.size)
        } finally {
            model.deleteIn(dir)
            dir.deleteRecursively()
        }
    }
}
