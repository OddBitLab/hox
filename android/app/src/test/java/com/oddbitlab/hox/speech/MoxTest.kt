package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoxTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    @Test fun thePublishedShapeIsPinnedExactly() {
        assertEquals("https://huggingface.co/OddBitLab/mox/resolve/main/mox-v2-phone-q4_0.gguf", Mox.URL)
        assertEquals(253_146_688L, Mox.SIZE_BYTES)
        assertEquals("0042a32c01a5417403dbee36b3add33e62791a5a31479537a8356e6de1c25dc5", Mox.SHA256)
        assertEquals(253, Mox.megabytes)
    }

    @Test fun thePinAcceptsOnlyThePublishedSizeAndHash() {
        assertTrue(Mox.pinned.matches(Mox.SIZE_BYTES, Mox.SHA256))
        assertTrue(Mox.pinned.matches(Mox.SIZE_BYTES, Mox.SHA256.uppercase()))
        assertFalse(Mox.pinned.matches(Mox.SIZE_BYTES - 1, Mox.SHA256))
        assertFalse(Mox.pinned.matches(Mox.SIZE_BYTES, "0".repeat(64)))
    }

    @Test fun progressUsesThePinnedSize() {
        assertEquals(0, Mox.percent(0))
        assertEquals(50, Mox.percent(Mox.SIZE_BYTES / 2))
        assertEquals(100, Mox.percent(Mox.SIZE_BYTES))
        assertEquals(100, Mox.percent(Mox.SIZE_BYTES * 2))
    }
    @Test fun aPinnedFileMustHaveTheRightBytesAndHash() {
        val file = java.io.File.createTempFile("mox-test", ".gguf")
        file.writeBytes(ByteArray(16))
        assertFalse(Mox.fileMatches(file))
        file.delete()
    }

    @Test fun theInstalledAnswerIsComputedOffTheCallingThreadAndPostedBack() {
        // The 253 MB hash never runs on the calling thread. The check returns at once, computes on a
        // worker and posts the answer to the main handler; until it exists the cheap look decides.
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val answered = CountDownLatch(1)
        Mox.checkInstalledAsync(context, main) { answered.countDown() }
        // The call returned without waiting for any hash; the answer arrives on the main looper.
        val deadline = System.currentTimeMillis() + 10_000
        while (answered.count > 0L && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals("the answer is posted back to the main thread", 0L, answered.count)
        assertEquals("no Mox file in this sandbox", false, Mox.installedAnswer)
        assertFalse("the cheap look agrees without hashing", Mox.installedCheap(context))
    }

    @Test fun aValidMarkerSkipsHashingUntilTheFileChanges() {
        val bytes = "mox marker bytes".toByteArray()
        val expected = sha256(bytes)
        val file = java.io.File.createTempFile("mox-marker", ".gguf")
        try {
            file.writeBytes(bytes)
            val at = file.lastModified()
            assertTrue(Mox.fileMatches(file, context, bytes.size.toLong(), expected))
            // Same path, length and lastModified: the persisted marker is trusted without hashing the new bytes.
            val changed = ByteArray(bytes.size) { (bytes[it].toInt() + 1).toByte() }
            file.writeBytes(changed)
            assertTrue(file.setLastModified(at))
            assertTrue(Mox.fileMatches(file, context, bytes.size.toLong(), expected))
            // Touching the file invalidates the marker; the changed bytes then fail their hash.
            assertTrue(file.setLastModified(at + 10_000))
            assertFalse(Mox.fileMatches(file, context, bytes.size.toLong(), expected))
        } finally { file.delete() }
    }

    @Test fun aFailedHashIsRememberedForTheSameFileUntilItChanges() {
        val wrong = "wrong model bytes".toByteArray()
        val right = ByteArray(wrong.size) { (wrong[it].toInt() + 1).toByte() }
        val expected = sha256(right)
        val file = java.io.File.createTempFile("mox-failed", ".gguf")
        try {
            file.writeBytes(wrong)
            val at = file.lastModified()
            assertFalse(Mox.fileMatches(file, context, wrong.size.toLong(), expected))
            // Same path, length and lastModified: the failed result is cached, so the right bytes are not hashed.
            file.writeBytes(right)
            assertTrue(file.setLastModified(at))
            assertFalse(Mox.fileMatches(file, context, wrong.size.toLong(), expected))
            // lastModified changed: hash again, and now it matches.
            assertTrue(file.setLastModified(at + 10_000))
            assertTrue(Mox.fileMatches(file, context, wrong.size.toLong(), expected))
        } finally { file.delete() }
    }

    @Test fun missingAndWrongSizeFilesStillNeverMatch() {
        val file = java.io.File.createTempFile("mox-size", ".gguf")
        try {
            assertTrue(file.delete())
            assertFalse(Mox.fileMatches(file, context))
            file.writeBytes(ByteArray(16))
            assertFalse(Mox.fileMatches(file, context))
        } finally { file.delete() }
    }

    @Test fun aReadErrorIsNotCachedAndTheNextCheckHashesAgain() {
        val bytes = "read error bytes".toByteArray()
        val expected = sha256(bytes)
        val file = File.createTempFile("mox-read-error", ".gguf")
        try {
            file.writeBytes(bytes)
            var attempts = 0
            val open: (File) -> InputStream = { target ->
                attempts++
                if (attempts == 1) object : InputStream() {
                    override fun read(): Int = throw IOException("read failed")
                    override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("read failed")
                } else target.inputStream()
            }
            assertFalse(ModelVerification.matches(file, context, bytes.size.toLong(), expected, "mox.test.", open))
            assertTrue("a read error must not be cached",
                ModelVerification.matches(file, context, bytes.size.toLong(), expected, "mox.test.", open))
            assertEquals(2, attempts)
        } finally { file.delete() }
    }

    @Test fun aFailureForOneExpectedHashDoesNotHideAnotherExpectedHash() {
        val bytes = "right model bytes".toByteArray()
        val expected = sha256(bytes)
        val wrong = "f".repeat(64)
        val file = File.createTempFile("mox-hash-key", ".gguf")
        try {
            file.writeBytes(bytes)
            assertFalse(Mox.fileMatches(file, context, bytes.size.toLong(), wrong))
            assertTrue("a failure for another hash must not block the right one",
                Mox.fileMatches(file, context, bytes.size.toLong(), expected))
        } finally { file.delete() }
    }

    @Test fun aNewMarkerReplacesTheOldOneForTheSamePath() {
        val bytes = "mox marker cleanup".toByteArray()
        val expected = sha256(bytes)
        val file = File.createTempFile("mox-marker-cleanup", ".gguf")
        try {
            file.writeBytes(bytes)
            val at = file.lastModified()
            assertTrue(Mox.fileMatches(file, context, bytes.size.toLong(), expected))
            val prefs = context.getSharedPreferences("modelVerification", Context.MODE_PRIVATE)
            val path = file.absolutePath
            assertEquals(1, prefs.all.keys.count { path in it })
            assertTrue(file.setLastModified(at + 10_000))
            assertTrue(Mox.fileMatches(file, context, bytes.size.toLong(), expected))
            assertEquals("an old marker for the same path is replaced", 1, prefs.all.keys.count { path in it })
        } finally { file.delete() }
    }

    @Test fun aClearWhileHashingDoesNotLeaveAStaleMarkerBehind() {
        val bytes = "clear while hashing".toByteArray()
        val expected = sha256(bytes)
        val prefix = "mox.clear-race."
        val file = File.createTempFile("mox-clear-race", ".gguf")
        try {
            file.writeBytes(bytes)
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            var attempts = 0
            val open: (File) -> InputStream = { target ->
                attempts++
                if (attempts == 1) {
                    started.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
                target.inputStream()
            }
            var result = false
            val failure = AtomicReference<Throwable?>()
            val hasher = Thread({
                try {
                    result = ModelVerification.matches(file, context, bytes.size.toLong(), expected, prefix, open)
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }, "mox test hasher")
            hasher.start()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            ModelVerification.clear(file, prefix, context)
            release.countDown()
            hasher.join(5_000)
            failure.get()?.let { throw AssertionError("hash failed: ${it.javaClass.name}") }
            assertTrue(result)
            val prefs = context.getSharedPreferences("modelVerification", Context.MODE_PRIVATE)
            assertEquals("a hash cleared mid-flight must not persist a marker",
                0, prefs.all.keys.count { file.absolutePath in it })
            attempts = 0
            assertTrue(ModelVerification.matches(file, null, bytes.size.toLong(), expected, prefix) {
                attempts++
                it.inputStream()
            })
            assertEquals("the cleared result must not be cached in memory", 1, attempts)
        } finally { file.delete() }
    }

    @Test fun aFileChangedWhileHashingIsNotCachedOrPersisted() {
        val bytes = "identity changes while hashing".toByteArray()
        val expected = sha256(bytes)
        val prefix = "mox.identity-race."
        val file = File.createTempFile("mox-identity-race", ".gguf")
        try {
            file.writeBytes(bytes)
            val at = file.lastModified()
            var attempts = 0
            val open: (File) -> InputStream = { target ->
                attempts++
                if (attempts == 1) assertTrue(target.setLastModified(at + 10_000))
                target.inputStream()
            }
            assertTrue(ModelVerification.matches(file, context, bytes.size.toLong(), expected, prefix, open))
            val prefs = context.getSharedPreferences("modelVerification", Context.MODE_PRIVATE)
            assertEquals("a file changed mid-hash must not persist a marker",
                0, prefs.all.keys.count { file.absolutePath in it })
            assertTrue(ModelVerification.matches(file, null, bytes.size.toLong(), expected, prefix) {
                attempts++
                it.inputStream()
            })
            assertEquals("the stale identity result must not be cached in memory", 2, attempts)
        } finally { file.delete() }
    }
}
