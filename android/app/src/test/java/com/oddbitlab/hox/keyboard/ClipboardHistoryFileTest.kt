package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ClipboardHistory's JSON file through AtomicFile: the write, a simulated process restart, the read back, and the
 * corrupt-file paths. The store is a process-wide object read once per process, so a restart is simulated by clearing
 * its in-memory fields (loaded, seen, print) while the file stays on disk. Nothing here touches the rules themselves
 * (ClipboardHistoryTest) or the persistence coalescing (same file). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardHistoryFileTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val dir get() = context.noBackupFilesDir
    private val file get() = File(dir, "clipboard-history.json")

    @Before fun setUp() = resetProcess()
    @After fun tearDown() = resetProcess()

    /** Everything a fresh process would have: no queued write, no file, no in-memory state. HexProblems keeps its
     * own process-wide ring, so it is reset too — otherwise one test's deliberate read failure shows up in the next. */
    private fun resetProcess() {
        ClipboardHistory.flush() // let any write a previous test queued land before the file goes
        file.delete()
        setField("loaded", null)
        setField("seen", 0L)
        setField("print", null)
        ClipboardHistory.changed = null
        HexProblems::class.java.getDeclaredField("loaded").apply { isAccessible = true }.set(HexProblems, null)
    }

    /** A process restart: the file stays on disk, the in-memory state goes. */
    private fun restartProcess() {
        ClipboardHistory.flush()
        setField("loaded", null)
        setField("seen", 0L)
        setField("print", null)
    }

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    private fun getField(name: String): Any? =
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ClipboardHistory)

    private fun description(): ClipDescription = ClipDescription("test", arrayOf("text/plain"))

    private fun copyText(text: String) =
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("test", text) }, privateField = false)

    @Test fun aCopyWrittenToTheFileSurvivesASimulatedProcessRestart() {
        val now = System.currentTimeMillis()
        copyText("hello world")
        ClipboardHistory.addImage(context, CopiedImage("a".repeat(64) + ".png", "image/png"), now)
        ClipboardHistory.flush()

        // The AtomicFile write landed as one clean JSON file: no .new or .bak leftover beside it.
        assertTrue(file.isFile)
        assertFalse(File(dir, "clipboard-history.json.new").exists())
        assertFalse(File(dir, "clipboard-history.json.bak").exists())
        val json = JSONObject(file.readText())
        assertTrue(json.has("seen"))
        assertTrue(json.has("print"))
        val written = json.getJSONArray("items")
        assertEquals(2, written.length())
        val texts = List(written.length()) { written.getJSONObject(it) }
        assertTrue(texts.any { it.optString("text") == "hello world" && it.has("at") && !it.optBoolean("pinned") })
        assertTrue(texts.any { it.optString("imageFile") == "a".repeat(64) + ".png" && it.optString("imageMime") == "image/png" })

        val before = ClipboardHistory.items(context)
        assertEquals(2, before.size)
        val seenBefore = ClipboardHistory.diagnosticState(context).seen
        val printBefore = getField("print")
        assertTrue(seenBefore > 0)
        assertTrue(printBefore is String)

        restartProcess()

        // The read back is the same list, field for field (CopiedText is a data class), and seen/print are restored.
        val after = ClipboardHistory.items(context)
        assertEquals(before, after)
        assertEquals(seenBefore, ClipboardHistory.diagnosticState(context).seen)
        assertEquals(printBefore, getField("print"))
        assertTrue(after.any { it.text == "hello world" && !it.isImage })
        assertTrue(after.any { it.image?.file == "a".repeat(64) + ".png" && it.image?.mimeType == "image/png" })
    }

    @Test fun pinAndOfferDoneFlagsSurviveTheRestart() {
        copyText("pin me")
        ClipboardHistory.flush()
        val item = ClipboardHistory.items(context).first()
        ClipboardHistory.pin(context, item.id, true)
        ClipboardHistory.markOffered(context, item.copiedAt)
        ClipboardHistory.flush()

        restartProcess()

        val after = ClipboardHistory.items(context)
        assertEquals(1, after.size)
        assertEquals("pin me", after[0].text)
        assertTrue(after[0].pinned)
        assertTrue(after[0].offerDone)
    }

    @Test fun aMissingFileIsTheNormalFirstRunNotAnError() {
        assertFalse(file.exists())
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
        assertEquals(0L, ClipboardHistory.diagnosticState(context).seen)
        assertFalse(HexProblems.entries(context).any { it.message == "clipboard_history_read_failed" })
    }

    @Test fun aCorruptFileReadsAsEmptyWithoutCrashing() {
        file.writeBytes("this is not json {{{".toByteArray())
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
        assertTrue(HexProblems.entries(context).any { it.message == "clipboard_history_read_failed" })
        // The keyboard keeps working on the empty list; the next change writes a fresh file over the corrupt one.
        copyText("after the corrupt file")
        ClipboardHistory.flush()
        restartProcess()
        assertEquals(listOf("after the corrupt file"), ClipboardHistory.items(context).map { it.text })
    }

    @Test fun anItemWithoutACopyTimeIsSkippedAloneNotTheWholeRead() {
        // Fail-closed became a per-item skip: one bad row must not empty the list and let the next write wipe the file.
        file.writeText("""{"seen": 5, "items": [{"text": "kept?", "pinned": false}]}""")
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
        assertTrue(HexProblems.entries(context).any { it.message == "clipboard_history_items_skipped count=1" })
        assertFalse(HexProblems.entries(context).any { it.message == "clipboard_history_read_failed" })
        // seen was read before the items loop, so it is restored even though the one item was skipped.
        assertEquals(5L, ClipboardHistory.diagnosticState(context).seen)
    }

    @Test fun oneBadItemAmongGoodOnesKeepsTheGoodOnesAndRecordsTheProblem() {
        val now = System.currentTimeMillis()
        val good = "c".repeat(64) + ".png"
        file.writeText("""{"seen": 0, "items": [
            {"text": "first", "at": ${now - 3000}, "pinned": false, "offerDone": false},
            {"text": "no copy time", "pinned": true},
            {"text": "pinned keep", "at": ${now - 2000}, "pinned": true, "offerDone": true},
            "not an object row",
            {"text": "", "at": ${now - 1000}, "imageFile": "$good", "imageMime": "image/png"}
        ]}""".trimIndent())
        // The two malformed rows (no "at", not an object) skip alone; the good ones keep their fields, pinned first.
        assertEquals(listOf(
            CopiedText("pinned keep", now - 2000, pinned = true, offerDone = true),
            CopiedText("", now - 1000, image = CopiedImage(good, "image/png")),
            CopiedText("first", now - 3000),
        ), ClipboardHistory.items(context))
        // ONE problem line for the two skipped rows, no clip text in it, and no read-failed error.
        val problems = HexProblems.entries(context)
        assertEquals(1, problems.count { it.message == "clipboard_history_items_skipped count=2" })
        assertFalse(problems.any { it.message == "clipboard_history_read_failed" })
        // The next write saves the good items, not an empty list: the bad rows never wipe the history.
        copyText("after the bad rows")
        ClipboardHistory.flush()
        assertEquals(4, JSONObject(file.readText()).getJSONArray("items").length())
        restartProcess()
        val after = ClipboardHistory.items(context).map { it.text }
        assertTrue(after.containsAll(listOf("first", "pinned keep", "after the bad rows")))
    }

    @Test fun theReadDropsItemsWithNoUsableIdentity() {
        val now = System.currentTimeMillis()
        val good = "b".repeat(64) + ".png"
        file.writeText("""{"seen": 0, "items": [
            {"text": "real text", "at": $now, "pinned": false, "offerDone": false},
            {"text": "", "at": $now, "imageFile": "../evil.png", "imageMime": "image/png"},
            {"text": "", "at": $now, "imageFile": "$good", "imageMime": "text/plain"},
            {"text": "", "at": $now},
            {"text": "", "at": $now, "imageFile": "$good", "imageMime": "image/png", "imagePreviewable": false, "imageFromScreenshot": true}
        ]}""".trimIndent())
        val items = ClipboardHistory.items(context)
        // An image file name that is not a SHA-256 name, an image MIME that is not an image, and an empty item with no
        // image at all are all dropped; the text item and the well-formed image item are kept.
        assertEquals(2, items.size)
        val text = items.first { it.text == "real text" }
        assertNull(text.image)
        val image = items.first { it.isImage }
        assertEquals(good, image.image?.file)
        assertEquals("image/png", image.image?.mimeType)
        assertFalse(image.image?.previewable == true)
        assertTrue(image.image?.fromScreenshot == true)
        assertFalse(HexProblems.entries(context).any { it.message == "clipboard_history_read_failed" })
    }

    @Test fun turningHistoryOffDeletesTheFile() {
        copyText("gone soon")
        ClipboardHistory.flush()
        assertTrue(file.isFile)
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush() // the delete is queued on the same executor as the writes
        assertFalse(file.exists())
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
        restartProcess()
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
    }

    // The chosen keep time (Settings › Clipboard › Keep copied items).

    private fun cleanImages() {
        File(dir, ClipboardImages.DIRECTORY).deleteRecursively()
    }

    private fun waitFor(reason: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(reason, condition())
    }

    @Test fun nothingStoredMeansOneHour() {
        assertEquals(ClipboardKeep.OneHour, TypingPreferences(context).clipboardKeep)
        val now = System.currentTimeMillis()
        file.writeText("""{"seen": 0, "items": [
            {"text": "within", "at": ${now - 59 * 60_000}, "pinned": false, "offerDone": false},
            {"text": "beyond", "at": ${now - 61 * 60_000}, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        assertEquals(listOf("within"), ClipboardHistory.items(context).map { it.text })
    }

    @Test fun anUnknownStoredNumberMeansOneHour() {
        context.getSharedPreferences("typing", Context.MODE_PRIVATE).edit()
            .putInt(TypingPreferences.CLIPBOARD_KEEP_MINUTES, 7).commit()
        assertEquals(ClipboardKeep.OneHour, TypingPreferences(context).clipboardKeep)
        val now = System.currentTimeMillis()
        file.writeText("""{"seen": 0, "items": [
            {"text": "beyond", "at": ${now - 61 * 60_000}, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        assertEquals(emptyList<String>(), ClipboardHistory.items(context).map { it.text })
    }

    @Test fun theChoiceSurvivesANewPreferencesInstanceARestartAndHistoryOffOn() {
        val typing = TypingPreferences(context)
        typing.clipboardKeep = ClipboardKeep.SixHours
        // A new TypingPreferences on the same store reads the choice back.
        assertEquals(ClipboardKeep.SixHours, TypingPreferences(context).clipboardKeep)
        // History off and on does not touch the choice.
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.begin(context)
        ClipboardHistory.flush() // let begin's write land before the file is seeded below
        assertEquals(ClipboardKeep.SixHours, TypingPreferences(context).clipboardKeep)
        // A process restart keeps applying it: an item two hours old is still kept.
        val now = System.currentTimeMillis()
        file.writeText("""{"seen": 0, "items": [
            {"text": "two hours old", "at": ${now - 2 * 60 * 60_000}, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        restartProcess()
        assertEquals(listOf("two hours old"), ClipboardHistory.items(context).map { it.text })
    }

    @Test fun shorteningTheChoiceRemovesTooOldItemsAtOnceFromMemoryDiskAndImages() {
        cleanImages()
        val typing = TypingPreferences(context)
        typing.clipboardKeep = ClipboardKeep.SixHours
        val now = System.currentTimeMillis()
        val imageFile = "e".repeat(64) + ".png"
        val imageDir = File(dir, ClipboardImages.DIRECTORY)
        imageDir.mkdirs()
        val dropped = File(imageDir, imageFile)
        dropped.writeBytes(byteArrayOf(1, 2, 3))
        file.writeText("""{"seen": 0, "items": [
            {"text": "recent", "at": ${now - 5 * 60_000}, "pinned": false, "offerDone": false},
            {"text": "", "at": ${now - 2 * 60 * 60_000}, "pinned": false, "offerDone": false, "imageFile": "$imageFile", "imageMime": "image/png"}
        ]}""".trimIndent())
        restartProcess()
        assertEquals(listOf("recent", ""), ClipboardHistory.items(context).map { it.text })
        var changes = 0
        ClipboardHistory.changed = { changes++ }

        typing.clipboardKeep = ClipboardKeep.TenMinutes
        ClipboardHistory.keepChanged(context)

        // Memory: only the recent text stays.
        assertEquals(listOf("recent"), ClipboardHistory.items(context).map { it.text })
        // Disk: keepChanged flushed, so the file no longer holds the dropped item.
        val onDisk = file.readText()
        assertTrue("the recent text stays on disk", onDisk.contains("recent"))
        assertFalse("the dropped item left the file", onDisk.contains(imageFile))
        // The dropped item's image file goes too (deleted on the image worker).
        waitFor("the dropped image file is deleted") { !dropped.exists() }
        assertEquals(1, changes)
        cleanImages()
    }

    @Test fun lengtheningTheChoiceKeepsWhatIsThereAndCallsChanged() {
        val typing = TypingPreferences(context)
        typing.clipboardKeep = ClipboardKeep.TenMinutes
        val now = System.currentTimeMillis()
        file.writeText("""{"seen": 0, "items": [
            {"text": "five minutes", "at": ${now - 5 * 60_000}, "pinned": false, "offerDone": false}
        ]}""".trimIndent())
        restartProcess()
        assertEquals(listOf("five minutes"), ClipboardHistory.items(context).map { it.text })
        val before = file.readText()
        var changes = 0
        ClipboardHistory.changed = { changes++ }

        typing.clipboardKeep = ClipboardKeep.SixHours
        ClipboardHistory.keepChanged(context)

        assertEquals(listOf("five minutes"), ClipboardHistory.items(context).map { it.text })
        assertEquals("nothing is rewritten when nothing goes", before, file.readText())
        assertEquals(1, changes)
    }

    @Test fun aKeptImageKeepsItsFileThroughPurgeWhileAnOrphanOlderThanAnHourGoes() {
        cleanImages()
        val typing = TypingPreferences(context)
        typing.clipboardKeep = ClipboardKeep.SixHours
        val now = System.currentTimeMillis()
        val twoHoursAgo = now - 2 * 60 * 60_000
        val imageDir = File(dir, ClipboardImages.DIRECTORY)
        imageDir.mkdirs()
        val kept = File(imageDir, "f".repeat(64) + ".png")
        kept.writeBytes(byteArrayOf(1))
        val orphan = File(imageDir, "0".repeat(64) + ".png")
        orphan.writeBytes(byteArrayOf(2))
        kept.setLastModified(twoHoursAgo)
        orphan.setLastModified(twoHoursAgo)
        file.writeText("""{"seen": 0, "items": [
            {"text": "", "at": $twoHoursAgo, "pinned": false, "offerDone": false, "imageFile": "${kept.name}", "imageMime": "image/png"}
        ]}""".trimIndent())
        restartProcess()

        ClipboardHistory.purge(context, now)

        // The image item is two hours old but the choice is six hours: it and its file stay.
        assertEquals(listOf(kept.name), ClipboardHistory.items(context).map { it.image?.file })
        // The unreferenced file is not history: it keeps exactly one hour and goes.
        waitFor("the unreferenced file older than an hour goes") { !orphan.exists() }
        assertTrue("the referenced image file survives purge", kept.exists())
        cleanImages()
    }
}
