package com.oddbitlab.hox.keyboard

import android.content.Context
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Orphan image files are not history: the purge removes them whatever the history setting, while a file the
 * system clipboard's current clip still points at (a paste fallback's) is spared for as long as it is referenced.
 * With history off the purge touches no history item and reads no copy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardOrphanPurgeTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val imagesDir get() = File(context.noBackupFilesDir, ClipboardImages.DIRECTORY)
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")
    private var controller: ServiceController<HexKeyboard>? = null

    @Before fun reset() {
        awaitClipboardLeftovers()
        ClipboardHistory.deleteAll(context)
        awaitClipboardLeftovers()
        ClipboardHistory.flush()
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        imagesDir.deleteRecursively()
        warmUpStarted().set(true) // FirstUseWarmUp.start becomes a no-op: only the service's own start path purges
        TypingPreferences(context).clipboardHistory = true
    }

    @After fun clean() {
        runCatching { controller?.destroy() }
        ClipboardHistory.deleteAll(context)
        awaitClipboardLeftovers()
        ClipboardHistory.flush()
        historyFile.delete()
        setField("loaded", null); setField("seen", 0L); setField("print", null)
        imagesDir.deleteRecursively()
        warmUpStarted().set(false)
        TypingPreferences(context).clipboardHistory = true
    }

    private fun warmUpStarted(): AtomicBoolean =
        FirstUseWarmUp::class.java.getDeclaredField("started").apply { isAccessible = true }
            .get(FirstUseWarmUp) as AtomicBoolean

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    private fun loadedField(): Any? =
        ClipboardHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }.get(ClipboardHistory)

    private fun waitFor(reason: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(reason, condition())
    }

    /** An image file in clipboard-images with a valid name, last modified [ageMs] ago. */
    private fun imageFile(hex: Char, ageMs: Long): File {
        imagesDir.mkdirs()
        return File(imagesDir, hex.toString().repeat(64) + ".png").apply {
            writeBytes(byteArrayOf(1))
            setLastModified(System.currentTimeMillis() - ageMs)
        }
    }

    @Test fun anOrphanImageGoesAtProcessStartEvenWhenHistoryIsOff() {
        TypingPreferences(context).clipboardHistory = false
        val hour = ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS
        val orphan = imageFile('a', 2 * hour)
        val young = imageFile('b', hour / 6)

        controller = Robolectric.buildService(HexKeyboard::class.java)
        controller!!.create()

        waitFor("the orphan older than an hour goes even with history off") { !orphan.exists() }
        assertTrue("an orphan younger than an hour stays", young.exists())
        assertNull("with history off the purge reads no history file into memory", loadedField())
        ShadowLooper.idleMainLooper()
    }

    @Test fun aFileTheSystemClipboardStillPointsAtIsSparedWhileAnOrphanGoes() {
        val hour = ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS
        val now = System.currentTimeMillis()
        val spared = imageFile('c', 2 * hour)
        val orphan = imageFile('d', 2 * hour)
        val kept = imageFile('e', 2 * hour)
        // A kept item references its file; the paste fallback put another on the system clipboard.
        setField("loaded", listOf(CopiedText("", now, pinned = true,
            image = CopiedImage(kept.name, "image/png"))))
        assertTrue("the fallback copy reaches the system clipboard",
            ClipboardSystemCopy.copy(context, CopiedText("", now, image = CopiedImage(spared.name, "image/png"))))

        ClipboardHistory.purge(context, now)

        waitFor("the unreferenced orphan older than an hour goes") { !orphan.exists() }
        assertTrue("the file the system clipboard still points at is spared", spared.exists())
        assertTrue("the kept item's file is spared", kept.exists())
    }

    @Test fun onceTheClipboardMovesOnTheSparedFileAgesOutAsAnOrphan() {
        val hour = ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS
        val now = System.currentTimeMillis()
        val spared = imageFile('f', 2 * hour)
        assertTrue(ClipboardSystemCopy.copy(context, CopiedText("", now, image = CopiedImage(spared.name, "image/png"))))
        // The person copies something else: the clipboard no longer points at the file.
        context.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("other", "text"))

        ClipboardHistory.purge(context, now)

        waitFor("the file ages out as an orphan once the clipboard moved on") { !spared.exists() }
    }

    @Test fun withHistoryOffThePurgeReadsNoHistoryFileAndLeavesItAlone() {
        TypingPreferences(context).clipboardHistory = false
        val now = System.currentTimeMillis()
        historyFile.writeText("""{"seen": 0, "items": [
            {"text": "leftover", "at": $now, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        val before = historyFile.readText()
        val orphan = imageFile('a', 2 * ClipboardRules.ORPHAN_IMAGE_LIFETIME_MS)

        ClipboardHistory.purge(context, now)

        waitFor("the orphan goes with history off") { !orphan.exists() }
        assertNull("no history item is loaded while the setting is off", loadedField())
        assertEquals("the history file is not rewritten while the setting is off", before, historyFile.readText())
    }
}
