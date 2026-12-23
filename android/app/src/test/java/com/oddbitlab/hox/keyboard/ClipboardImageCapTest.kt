package com.oddbitlab.hox.keyboard

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Kept clipboard images are capped in total bytes, oldest unpinned first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardImageCapTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")
    private val imagesDir get() = File(context.noBackupFilesDir, ClipboardImages.DIRECTORY)

    @Before fun reset() {
        awaitClipboardLeftovers()
        ClipboardHistory.deleteAll(context)
        awaitClipboardLeftovers()
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        imagesDir.deleteRecursively()
    }

    @After fun clean() {
        ClipboardHistory.deleteAll(context)
        awaitClipboardLeftovers()
        imagesDir.deleteRecursively()
    }

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    // The total-byte cap on kept images.

    private fun image(hex: Char, at: Long, pinned: Boolean = false) =
        CopiedText("", at, pinned, CopiedImage(hex.toString().repeat(64) + ".png", "image/png"))

    @Test fun theCapEvictsTheOldestUnpinnedImageFirst() {
        val megabyte = 1024 * 1024L
        val items = listOf(
            image('a', at = 1),                       // 20 MB, oldest unpinned: goes first
            image('b', at = 2),                       // 20 MB unpinned: stays
            image('c', at = 3, pinned = true),         // 20 MB pinned: stays
        )
        val bytes = mapOf('a' to 20L, 'b' to 20L, 'c' to 20L)
        val kept = ClipboardRules.capImageBytes(items) { bytes.getValue(it.file.first()) * megabyte }
        assertEquals(listOf(2L, 3L), kept.map { it.copiedAt })
    }

    @Test fun theCapEvictsPinnedImagesOnlyAfterTheUnpinnedOnes() {
        val megabyte = 1024 * 1024L
        val items = listOf(
            image('a', at = 1),                       // 10 MB unpinned: goes first
            image('b', at = 2, pinned = true),         // 45 MB pinned, older: goes second
            image('c', at = 3, pinned = true),         // 45 MB pinned, newer: stays
        )
        val bytes = mapOf('a' to 10L, 'b' to 45L, 'c' to 45L)
        val kept = ClipboardRules.capImageBytes(items) { bytes.getValue(it.file.first()) * megabyte }
        assertEquals(listOf(3L), kept.map { it.copiedAt })
    }

    @Test fun underTheCapNothingChangesAndTextsAreNeverTouched() {
        val items = listOf(
            CopiedText("a text", copiedAt = 1),
            image('a', at = 2),
        )
        val kept = ClipboardRules.capImageBytes(items) { 1L }
        assertEquals(items, kept)
    }

    @Test fun keptImagesOnDiskAreCappedOldestUnpinnedFirst() {
        // Six 10 MB images (sparse files: the cap measures lengths, not contents) exceed the 50 MB total.
        imagesDir.mkdirs()
        val now = System.currentTimeMillis()
        val names = ('a'..'f').map { it.toString().repeat(64) + ".png" }
        names.forEach { name -> RandomAccessFile(File(imagesDir, name), "rw").setLength(10L * 1024 * 1024) }
        names.forEachIndexed { index, name ->
            ClipboardHistory.addImage(context, CopiedImage(name, "image/png"), at = now - 1000L + index)
        }
        val kept = ClipboardHistory.items(context)
        assertEquals(5, kept.size)
        val keptAts = kept.map { it.copiedAt }.sorted()
        assertFalse("the oldest unpinned image is evicted", keptAts.contains(now - 1000L))
        assertEquals((1..5).map { now - 1000L + it }, keptAts)
    }
}
