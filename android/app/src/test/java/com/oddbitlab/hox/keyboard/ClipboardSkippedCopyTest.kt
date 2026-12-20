package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.os.PersistableBundle
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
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

/** A skipped (sensitive) copy must not wait for the disk on the calling thread. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardSkippedCopyTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")

    @Before fun reset() {
        ClipboardHistory.deleteAll(context)
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
    }

    @After fun clean() {
        ClipboardHistory.deleteAll(context)
    }

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    private fun description(sensitive: Boolean = false): ClipDescription =
        ClipDescription("test", arrayOf("text/plain")).apply {
            if (sensitive) extras = PersistableBundle().apply { putBoolean(ClipboardRules.SENSITIVE, true) }
        }

    private fun copy(text: String, sensitive: Boolean = false) {
        ClipboardHistory.copied(context, description(sensitive), { ClipData.newPlainText("test", text) }, privateField = false)
    }

    // The copy path must not block on the disk.

    @Test fun aSkippedCopyDoesNotWaitForQueuedDiskWrites() {
        // Swap in a persistence whose worker never runs: the disk is as busy as it likes, forever.
        val field = ClipboardHistory::class.java.getDeclaredField("persistence").apply { isAccessible = true }
        val original = field.get(ClipboardHistory)
        val frozen = ClipboardPersistence<Any?>(
            executor = Executor { },
            write = { _, _ -> }, remove = { }, isOffer = { false })
        field.set(ClipboardHistory, frozen)
        val returned = CountDownLatch(1)
        val worker = Thread {
            try {
                copy("older")
                copy("secret", sensitive = true)
            } finally {
                returned.countDown()
            }
        }
        try {
            worker.start()
            assertTrue("the copy path returned without waiting for the disk",
                returned.await(10, TimeUnit.SECONDS))
        } finally {
            worker.interrupt() // flush() gives up on an interrupt, so a failing run cannot hang the suite
            worker.join(10_000)
            field.set(ClipboardHistory, original)
        }
        // The sensitive text never reached the disk, while an ordinary copy after it did.
        copy("after")
        ClipboardHistory.flush()
        val onDisk = historyFile.readText()
        assertTrue("an ordinary copy is written", onDisk.contains("after"))
        assertFalse("the sensitive text is never left on disk", onDisk.contains("secret"))
    }

}
