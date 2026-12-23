package com.oddbitlab.hox.keyboard

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** A new pin above the limit is refused — with a short notice — instead of silently dropping a pinned item, and
 * pinning an old item as the 21st pin no longer makes the just-pinned item vanish from history. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ClipboardPinLimitTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() {
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        setField("loaded", null)
    }

    @After fun clean() {
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        setField("loaded", null)
    }

    private fun setField(name: String, value: Any?) {
        ClipboardHistory::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ClipboardHistory, value)
    }

    private fun seed(items: List<CopiedText>) = setField("loaded", items)

    private fun fullAndOne(): Pair<List<CopiedText>, CopiedText> {
        val now = System.currentTimeMillis()
        val pinned = (1..ClipboardRules.PINNED).map { CopiedText("p$it", now - it * 1_000L, pinned = true) }
        return pinned to CopiedText("recent", now - 500L)
    }

    @Test fun aNewPinAboveTheLimitIsRefusedAndNothingIsDropped() {
        val (pinned, recent) = fullAndOne()
        seed(pinned + recent)

        ClipboardHistory.pin(context, recent.id, true)

        val items = ClipboardHistory.items(context)
        assertEquals("nothing is dropped", ClipboardRules.PINNED + 1, items.size)
        assertEquals("the pin count stays at the limit", ClipboardRules.PINNED, items.count { it.pinned })
        val stillThere = items.firstOrNull { it.id == recent.id }
        assertNotNull("the item stays in history", stillThere)
        assertFalse("and unpinned", stillThere!!.pinned)
    }

    @Test fun pinningAnOldItemAsTheNextPinDoesNotMakeItVanish() {
        val now = System.currentTimeMillis()
        val pinned = (1..ClipboardRules.PINNED).map { CopiedText("p$it", now - it * 1_000L, pinned = true) }
        val old = CopiedText("old", now - 100_000L) // older by copy time than every pinned item
        seed(pinned + old)

        ClipboardHistory.pin(context, old.id, true)

        val items = ClipboardHistory.items(context)
        assertEquals(ClipboardRules.PINNED + 1, items.size)
        assertTrue("the just-pinned item stays in history", items.any { it.id == old.id })
        assertEquals(ClipboardRules.PINNED, items.count { it.pinned })
    }

    @Test fun underTheLimitPinningStillWorksAndUnpinningIsAlwaysAllowed() {
        val (pinned, recent) = fullAndOne()
        seed(pinned + recent)

        ClipboardHistory.pin(context, pinned.first().id, false)
        assertEquals("unpinning at the limit applies", ClipboardRules.PINNED - 1,
            ClipboardHistory.items(context).count { it.pinned })
        ClipboardHistory.pin(context, recent.id, true)
        assertTrue("a pin under the limit applies", ClipboardHistory.items(context).first { it.id == recent.id }.pinned)
        ClipboardHistory.pin(context, recent.id, true)
        assertEquals("re-pinning an already pinned item is a no-op, not a refusal", ClipboardRules.PINNED,
            ClipboardHistory.items(context).count { it.pinned })
    }

    @Test fun thePinLimitRuleItself() {
        val now = 1_000_000L
        val full = (1..ClipboardRules.PINNED).map { CopiedText("p$it", now - it, pinned = true) }
        val recent = CopiedText("r", now)
        assertFalse(ClipboardRules.canPin(full + recent, recent.id))
        assertTrue("re-pinning an already pinned item is allowed", ClipboardRules.canPin(full, full.first().id))
        assertTrue("an unknown id changes nothing", ClipboardRules.canPin(full, "missing"))
        assertTrue("under the limit a pin applies", ClipboardRules.canPin(full.drop(1) + recent, recent.id))
    }

    // The page: the refusal says so, in the same dialog style as Clear.

    private class Harness(val page: ClipboardPage, val body: LinearLayout)

    private fun harness(items: List<CopiedText>): Harness {
        seed(items)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        FixedChildScrollView(context).apply { fixedChildHeight = true }.addView(body)
        lateinit var page: ClipboardPage
        page = ClipboardPage(context, body,
            paste = {},
            redraw = { page.fill() },
            historyOn = { true },
            setHistory = {},
            panelHeight = { 720 })
        page.open(); page.fill()
        return Harness(page, body)
    }

    private fun allViews(view: View): List<View> = listOf(view) + ((view as? ViewGroup)?.let { group ->
        (0 until group.childCount).flatMap { allViews(group.getChildAt(it)) }
    } ?: emptyList())

    private fun findTag(view: View, tag: String) = allViews(view).firstOrNull { (it.tag as? ClipboardTileTag)?.id == tag }
    private fun findText(view: View, text: String) =
        allViews(view).firstOrNull { (it as? android.widget.TextView)?.text?.toString() == text }
    private fun findDescription(view: View, description: String) =
        allViews(view).firstOrNull { it.contentDescription?.toString() == description }

    @Test fun thePageRefusesThePinAndSaysSo() {
        val (pinned, recent) = fullAndOne()
        val h = harness(pinned + recent)
        findTag(h.body, recent.id)!!.performLongClick()
        ShadowLooper.idleMainLooper()
        assertNotNull(findDescription(h.body, "Pin"))

        findDescription(h.body, "Pin")!!.performClick()
        ShadowLooper.idleMainLooper()

        val items = ClipboardHistory.items(context)
        assertEquals("nothing is dropped", ClipboardRules.PINNED + 1, items.size)
        assertFalse("the pin was refused", items.first { it.id == recent.id }.pinned)
        assertNotNull("the refusal says so", findText(h.body, "20 pins at most. Unpin one first."))
        assertNull("the hold sheet closed", h.page.holding)

        findDescription(h.body, "Dismiss")!!.performClick()
        ShadowLooper.idleMainLooper()
        assertNull("dismissing returns to the page", findText(h.body, "20 pins at most. Unpin one first."))
    }

    @Test fun thePageStillPinsUnderTheLimit() {
        val now = System.currentTimeMillis()
        val pinned = (1 until ClipboardRules.PINNED).map { CopiedText("p$it", now - it * 1_000L, pinned = true) }
        val recent = CopiedText("recent", now - 500L)
        val h = harness(pinned + recent)
        findTag(h.body, recent.id)!!.performLongClick()
        ShadowLooper.idleMainLooper()

        findDescription(h.body, "Pin")!!.performClick()
        ShadowLooper.idleMainLooper()

        assertTrue("a pin under the limit applies", ClipboardHistory.items(context).first { it.id == recent.id }.pinned)
        assertNull("no refusal is shown", findText(h.body, "20 pins at most. Unpin one first."))
    }
}
