package com.oddbitlab.hox.speech

import android.app.Application
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The pinned model files' names and sizes, and the on-disk rules around them: what counts as installed and
 * what deleting a model removes. (The checksum and Wi-Fi rules are covered in SignatureTest.kt.) */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelStoreFilesTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val small = ModelStore.small
    private val english = ModelStore.english

    @Before fun cleanBefore() {
        testDir().deleteRecursively()
    }

    @After fun cleanAfter() {
        testDir().deleteRecursively()
    }

    private fun testDir() = File(context.cacheDir, "model-store-test")
    private fun dir() = testDir().apply { mkdirs() }

    private fun sizeOf(store: ModelStore): Long =
        ModelStore::class.java.getDeclaredField("size").apply { isAccessible = true }.getLong(store)

    @Test fun thePinnedFilesAreNamedAfterTheirSha256() {
        assertEquals("whisper-small-ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb.bin",
            small.fileName)
        assertEquals("parakeet-tdt_ctc-110m-7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296.gguf",
            english.fileName)
    }

    @Test fun megabytesRoundsToTheNearestMillion() {
        assertEquals(190, small.megabytes)
        assertEquals(135, english.megabytes)
    }

    @Test fun installedMeansAFileOfExactlyThePinnedSize() {
        val dir = dir()
        val size = sizeOf(small)
        assertNull(small.installedIn(dir))
        val file = File(dir, small.fileName)
        RandomAccessFile(file, "rw").apply { setLength(size - 1); close() }
        assertNull(small.installedIn(dir)) // the wrong size
        RandomAccessFile(file, "rw").apply { setLength(size); close() }
        assertEquals(file, small.installedIn(dir)) // the exact size; contents are checked by verifiedIn
        file.delete()
        file.mkdir()
        assertNull(small.installedIn(dir)) // a directory is not a file
    }

    @Test fun deleteRemovesTheFileAndItsPartAndResetsTheState() {
        val dir = dir()
        val file = File(dir, small.fileName).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        // The partial download's name: the installed name with its extension replaced by .part. deleteIn must
        // remove exactly this file, which pins the naming convention.
        val part = File(dir, small.fileName.substringBeforeLast('.') + ".part").apply { writeBytes(byteArrayOf(4)) }
        small.deleteIn(dir)
        assertFalse(file.exists())
        assertFalse(part.exists())
        assertEquals(ModelStore.State.Available, small.state.value)
        assertFalse(small.downloading)
    }
}
