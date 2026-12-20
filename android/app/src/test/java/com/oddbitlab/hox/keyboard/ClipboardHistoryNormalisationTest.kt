package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Every ClipboardHistory mutator leaves loaded as ClipboardRules.current(loaded, now), so the items() fast path can
 * return loaded without re-normalising it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardHistoryNormalisationTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() = ClipboardHistory.deleteAll(context)
    @After fun clean() = ClipboardHistory.deleteAll(context)

    @Suppress("UNCHECKED_CAST")
    private fun loaded(): List<CopiedText> =
        ClipboardHistory::class.java.getDeclaredField("loaded").apply { isAccessible = true }
            .get(ClipboardHistory) as List<CopiedText>

    private fun assertNormalised(after: String) {
        val items = loaded()
        assertEquals("after $after", ClipboardRules.current(items, System.currentTimeMillis()), items)
    }

    private fun description(): ClipDescription = ClipDescription("test", arrayOf("text/plain"))

    @Test fun everyMutatorLeavesLoadedNormalised() {
        val now = System.currentTimeMillis()
        assertNormalised("start")

        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("test", "first") }, privateField = false)
        assertNormalised("copied")

        ClipboardHistory.pin(context, "first", true)
        assertNormalised("pin")

        // A skipped copy withdraws the older offer, setting offerDone through update().
        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("test", "  ") }, privateField = false)
        assertNormalised("withdrawOffers")

        ClipboardHistory.copied(context, description(), { ClipData.newPlainText("test", "second") }, privateField = false)
        assertNormalised("copied second")

        val secondAt = loaded().first { it.text == "second" }.copiedAt
        ClipboardHistory.markOffered(context, secondAt)
        assertNormalised("markOffered")

        ClipboardHistory.addImage(context, CopiedImage("a".repeat(64) + ".png", "image/png"), now)
        assertNormalised("addImage")

        ClipboardHistory.clearUnpinned(context)
        assertNormalised("clearUnpinned")

        ClipboardHistory.delete(context, "first")
        assertNormalised("delete")

        ClipboardHistory.begin(context)
        assertNormalised("begin")

        ClipboardHistory.items(context)
        assertNormalised("items")

        ClipboardHistory.deleteAll(context)
        assertNormalised("deleteAll")
    }
}
