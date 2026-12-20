package com.oddbitlab.hox.speech

import android.app.Application
import java.io.File
import java.security.MessageDigest
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A failed decode must keep the downloaded model whose checksum still matches, and remove it only when it does not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FailedDecodeDownloadTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()

    private fun model(bytes: ByteArray) = ModelStore("failed-decode-test", bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) },
        "https://example.org/model.bin", "bin")

    private fun dirWith(store: ModelStore, bytes: ByteArray): File = createTempDirectory().toFile()
        .also { File(it, store.fileName).writeBytes(bytes) }

    @Test fun aFailedDecodeKeepsTheDownloadWhenItsChecksumStillMatches() {
        val bytes = "verified weights".toByteArray()
        val store = model(bytes)
        val dir = dirWith(store, bytes)
        try {
            store.removeIfChecksumFailed(dir, context)
            assertTrue("verified weights must stay for the next dictation", File(dir, store.fileName).exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun aFailedDecodeRemovesTheDownloadWhenItsChecksumNoLongerMatches() {
        val bytes = "verified weights".toByteArray()
        val store = model(bytes)
        val dir = dirWith(store, bytes)
        try {
            val file = File(dir, store.fileName)
            // Same pinned size, different bytes: only a fresh checksum check can tell.
            file.writeBytes(ByteArray(bytes.size) { (bytes[it].toInt() + 1).toByte() })
            store.removeIfChecksumFailed(dir, context)
            assertFalse("weights that no longer match must not stay", file.exists())
        } finally { dir.deleteRecursively() }
    }
}
