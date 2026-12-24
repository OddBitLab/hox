package com.oddbitlab.hox.speech

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Installing a model that is already there hashes the installed file, never under the lock the keyboard needs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomModelsHashLockTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val directory get() = File(context.noBackupFilesDir, "custom-models")
    private val bytes = ByteArray(4096) { it.toByte() }
    private val info = CustomGgufInfo("cohere_v2", "nano")
    private val pool = Executors.newFixedThreadPool(2)

    private fun digest(data: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    private fun part() = File(directory.apply { mkdirs() }, "new-${System.nanoTime()}.part").apply { writeBytes(bytes) }

    private fun install(): ImportedModel =
        (CustomModels.install(context, part(), info, "Model", bytes.size.toLong(), digest(bytes))
            as ImportResult.Imported).model

    private fun installAgain(hash: (File) -> String): ImportResult.Imported {
        val part = part()
        val result = CustomModels.install(context, part, info, "Model", bytes.size.toLong(), digest(bytes), hash = hash)
        assertFalse("the copy is gone", part.exists())
        return result as ImportResult.Imported
    }

    @Before fun clear() {
        context.getSharedPreferences("customModels", Context.MODE_PRIVATE).edit().clear().commit()
        directory.deleteRecursively()
    }
    @After fun stop() { pool.shutdownNow() }

    @Test fun theKeyboardReadsTheStoreWhileTheInstalledFileIsHashed() {
        val model = install()
        val hashing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val second = pool.submit<ImportResult.Imported> {
            installAgain { file -> hashing.countDown(); release.await(20, TimeUnit.SECONDS); digest(file.readBytes()) }
        }
        try {
            assertTrue(hashing.await(10, TimeUnit.SECONDS))
            assertEquals(model.id, pool.submit<String?> { CustomModels.selected(context)?.id }.get(5, TimeUnit.SECONDS))
        } finally {
            release.countDown()
        }
        assertTrue(second.get(10, TimeUnit.SECONDS).alreadyHere)
    }

    @Test fun anUnchangedFileIsHashedOnceAndKept() {
        install()
        var hashed = 0
        assertTrue(installAgain { hashed++; digest(it.readBytes()) }.alreadyHere)
        assertEquals(1, hashed)
    }

    @Test fun aFileChangedWhileItWasHashedIsHashedAgainAndReplaced() {
        val model = install()
        var hashed = 0
        val again = installAgain { file ->
            val result = digest(file.readBytes())
            if (hashed++ == 0) {
                // Same size, other bytes, a later time.
                val modified = file.lastModified()
                file.writeBytes(ByteArray(bytes.size))
                file.setLastModified(modified + 5_000)
            }
            result
        }
        assertEquals(2, hashed)
        assertFalse(again.alreadyHere)
        assertArrayEquals(bytes, model.file(context).readBytes())
    }

    @Test fun aModelDeletedWhileItWasHashedIsInstalledAfresh() {
        val model = install()
        val again = installAgain { file ->
            val result = digest(file.readBytes())
            context.getSharedPreferences("customModels", Context.MODE_PRIVATE).edit().clear().commit()
            result
        }
        assertFalse(again.alreadyHere)
        assertArrayEquals(bytes, model.file(context).readBytes())
    }
}
