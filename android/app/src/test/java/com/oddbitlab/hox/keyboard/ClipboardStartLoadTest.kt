package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import com.oddbitlab.hox.FirstUseWarmUp
import com.oddbitlab.hox.typing.TypingPreferences

/** The keyboard's main thread must not read and parse the clipboard-history file when the process starts.
 * The process-start purge runs on a worker; expired texts still leave the file and the first paste offer still
 * appears. The warm-up thread is disabled here so the race it would win cannot mask which thread read the file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardStartLoadTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")
    private val readThreads = Collections.synchronizedList(ArrayList<Thread>())
    private var controller: ServiceController<HexKeyboard>? = null

    @Before fun reset() {
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        ClipboardOffer::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(ClipboardOffer, null)
        ClipboardOffer::class.java.getDeclaredField("read").apply { isAccessible = true }.setBoolean(ClipboardOffer, false)
        TypingPreferences(context).clipboardHistory = true
        warmUpStarted().set(true) // FirstUseWarmUp.start becomes a no-op: only the service's own start path reads
        readThreads.clear()
        ClipboardHistory.readHookForTest = { readThreads += Thread.currentThread() }
    }

    @After fun clean() {
        ClipboardHistory.readHookForTest = null
        warmUpStarted().set(false)
        runCatching { controller?.destroy() }
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
    }

    private fun warmUpStarted(): AtomicBoolean =
        FirstUseWarmUp::class.java.getDeclaredField("started").apply { isAccessible = true }
            .get(FirstUseWarmUp) as AtomicBoolean

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    private fun loadedField(): Any? =
        ClipboardHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(ClipboardHistory)

    /** Simulates a process restart: the file stays on disk, the in-memory state goes. */
    private fun simulateProcessRestart() {
        ClipboardHistory.flush()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        ClipboardOffer::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(ClipboardOffer, null)
        ClipboardOffer::class.java.getDeclaredField("read").apply { isAccessible = true }.setBoolean(ClipboardOffer, false)
    }

    private fun startService() {
        controller = Robolectric.buildService(HexKeyboard::class.java)
        controller!!.create()
    }

    /** Waits until the start load has read the file into memory, without calling items() on this thread. */
    private fun awaitLoad() {
        val until = System.currentTimeMillis() + 5_000
        while (loadedField() == null && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue("the start load never read the file", loadedField() != null)
        ShadowLooper.idleMainLooper()
    }

    private fun seedCopy(text: String) {
        ClipboardHistory.copied(context, ClipDescription("test", arrayOf("text/plain")),
            { ClipData.newPlainText("test", text) }, privateField = false)
        ClipboardHistory.flush()
    }

    @Test fun theProcessStartReadsTheHistoryFileOffTheCallingThread() {
        seedCopy("seed text")
        simulateProcessRestart()
        val callingThread = Thread.currentThread()

        startService()
        awaitLoad()

        assertEquals("the kept text is in memory after the start load", listOf("seed text"),
            ClipboardHistory.items(context).map { it.text })
        assertFalse("the file was never read", readThreads.isEmpty())
        assertTrue("the history file was read on the calling thread: $readThreads",
            readThreads.none { it == callingThread })
    }

    @Test fun expiredTextsStillLeaveTheFileAtStart() {
        val now = System.currentTimeMillis()
        historyFile.writeText("""{"seen": $now, "items": [
            {"text": "expired text", "at": ${now - 2 * ClipboardRules.LIFETIME_MS}, "pinned": false, "offerDone": false},
            {"text": "fresh text", "at": $now, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        simulateProcessRestart()

        startService()
        awaitLoad()

        assertEquals(listOf("fresh text"), ClipboardHistory.items(context).map { it.text })
        ClipboardHistory.flush()
        assertFalse("the expired text left the file", historyFile.readText().contains("expired text"))
        assertTrue(historyFile.readText().contains("fresh text"))
    }

    @Test fun theFirstPasteOfferStillAppearsAfterTheStartLoad() {
        seedCopy("offered text")
        simulateProcessRestart()

        startService()
        awaitLoad()

        assertEquals("offered text", ClipboardOffer.current(context)?.text)
    }
}
