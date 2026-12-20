package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import android.os.PersistableBundle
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

/** Privacy and destructive clipboard changes reach disk before returning; ordinary copies stay asynchronous. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardHistoryDurabilityTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() = ClipboardHistory.deleteAll(context)
    @After fun clean() = ClipboardHistory.deleteAll(context)

    private fun description(): ClipDescription = ClipDescription("test", arrayOf("text/plain"))
    private fun historyFile() = File(context.noBackupFilesDir, "clipboard-history.json")
    private fun offerFile() = File(context.noBackupFilesDir, ClipboardOffer.FILE)

    private fun copy(text: String) {
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("test", text) }, privateField = false)
    }

    @Test fun deleteAllRemovesHistoryAndOfferOnDiskBeforeReturning() {
        copy("kept")
        ClipboardHistory.flush()
        assertTrue(historyFile().isFile)
        assertTrue(offerFile().isFile)
        ClipboardHistory.deleteAll(context)
        assertFalse("history file is gone before deleteAll returns", historyFile().exists())
        assertFalse("offer file is gone before deleteAll returns", offerFile().exists())
        assertEquals(emptyList<CopiedText>(), ClipboardHistory.items(context))
    }

    @Test fun clearUnpinnedWritesThePinnedResultBeforeReturning() {
        copy("pinned")
        ClipboardHistory.flush()
        val pinnedId = ClipboardHistory.items(context).first { it.text == "pinned" }.id
        ClipboardHistory.pin(context, pinnedId, true)
        copy("unpinned")
        ClipboardHistory.flush()
        assertTrue("unpinned" in historyFile().readText())
        ClipboardHistory.clearUnpinned(context)
        val after = historyFile().readText()
        assertTrue("pinned survives", "pinned" in after)
        assertFalse("unpinned is gone before clearUnpinned returns", "unpinned" in after)
    }

    @Test fun clearingTheOfferForPasteOrDismissRemovesItOnDiskBeforeReturning() {
        copy("offered")
        ClipboardHistory.flush()
        assertTrue(offerFile().isFile)
        ClipboardOffer.clear(context)
        assertFalse("offer file is gone before clear returns", offerFile().exists())
        assertNull(ClipboardOffer.reference(context))
    }

    @Test fun aSkippedCopyWithdrawsTheOlderOfferOnDiskWithoutBlockingTheCopyPath() {
        // The skipped copy itself never waits for the disk (it arrives on the IME main thread); the
        // withdrawal is queued on the history worker like every ordinary copy and lands there in order.
        copy("older")
        ClipboardHistory.flush()
        assertFalse(ClipboardHistory.items(context).first { it.text == "older" }.offerDone)
        val sensitive = ClipDescription("test", arrayOf("text/plain")).apply {
            extras = PersistableBundle().apply { putBoolean(ClipboardRules.SENSITIVE, true) }
        }
        ClipboardHistory.copied(context, sensitive, { ClipData.newPlainText("test", "secret") }, privateField = false)
        // The copy path returned without waiting for the disk (proven in ClipboardNightFix20Test); the withdrawal
        // lands once the queued writes drain.
        ClipboardHistory.flush()
        assertFalse("the offer file is gone once the queued writes land", offerFile().exists())
        val items = JSONObject(historyFile().readText()).getJSONArray("items")
        assertEquals(1, items.length())
        assertTrue(items.getJSONObject(0).getBoolean("offerDone"))
        assertFalse("the sensitive text is never left on disk", historyFile().readText().contains("secret"))
    }

    @Test fun deletingOneRowRemovesItsOfferAndWritesHistoryBeforeReturning() {
        copy("offered row")
        ClipboardHistory.flush()
        val id = ClipboardHistory.items(context).first { it.text == "offered row" }.id
        assertTrue(offerFile().isFile)
        ClipboardHistory.delete(context, id)
        assertFalse("the deleted row is gone before delete returns", "offered row" in historyFile().readText())
        assertFalse("its offer is gone before delete returns", offerFile().exists())
        assertNull(ClipboardOffer.reference(context))
    }
}
