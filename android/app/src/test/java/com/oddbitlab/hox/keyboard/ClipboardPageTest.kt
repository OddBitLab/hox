package com.oddbitlab.hox.keyboard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import com.oddbitlab.hox.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** ClipboardPage's real-view state machine, plus the pure filter/search/relative-time rules it renders. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ClipboardPageTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun reset() = seedHistory(emptyList())

    @Test fun thePanelKeepsTheKeyAreaHeightAndTilesArePinnedThenRecent() {
        val items = sampleItems()
        val h = harness(items)
        assertEquals(PANEL_HEIGHT, h.body.layoutParams.height)
        assertEquals(items.map { it.id }, tiles(h.body))
    }

    @Test fun aLoneLastCardKeepsItsHeight() {
        for (count in listOf(1, 2, 3, 5)) {
            val now = System.currentTimeMillis()
            val h = harness((1..count).map { CopiedText("copy $it", now - it * 1_000L) })
            layout(h.body)
            val cards = allViews(h.body).filter { it.tag is ClipboardTileTag }
            assertEquals(count, cards.size)
            val least = (72 * context.resources.displayMetrics.density).toInt()
            cards.forEach { assertTrue("card of $count: ${it.height}", it.height in least..least * 2) }
        }
    }

    @Test fun emptyAndOffStatesHaveTheirOwnCopyAndTurnOnUsesTheSameSetting() {
        val empty = harness(emptyList(), on = true)
        assertNotNull(findText(empty.body, "Copied text and images show here"))
        assertNotNull(findText(empty.body, "Copy something and it shows up here"))

        val off = harness(sampleItems(), on = false)
        assertNotNull(findText(off.body, "Clipboard history is off"))
        assertNotNull(findText(off.body, "Turn it on to keep copied text and images here."))
        assertEquals(emptyList<String>(), tiles(off.body))
        findText(off.body, "Turn on")!!.performClick()
        assertEquals(listOf(true), off.settings)
    }

    @Test fun thePanelHasNoOnOffSwitchSearchOrFilters() {
        val h = harness(sampleItems(), on = true)
        assertNull(findDescription(h.body, "Clipboard history"))
        assertNull(findDescription(h.body, "Images"))
        assertTrue(allViews(h.body).none { it is EditText })
        assertTrue(allViews(h.body).none { it is ClipboardToggleView })
        assertEquals(emptyList<Boolean>(), h.settings)
    }

    @Test fun filterRulesChooseTypesAndPinnedWithoutChangingItems() {
        val now = System.currentTimeMillis()
        val image = CopiedImage("0".repeat(64) + ".png", "image/png")
        val items = listOf(
            CopiedText("alpha", now, pinned = true),
            CopiedText("beta", now - 1),
            CopiedText("", now - 2, pinned = true, image = image),
            CopiedText("", now - 3, image = image.copy(file = "1".repeat(64) + ".png")),
        )
        assertEquals(items.map { it.id }, ClipboardPresentation.filter(items, ClipboardFilter.All).map { it.id })
        assertEquals(listOf("alpha", "beta"), ClipboardPresentation.filter(items, ClipboardFilter.Text).map { it.id })
        assertEquals(items.filter { it.isImage }.map { it.id }, ClipboardPresentation.filter(items, ClipboardFilter.Images).map { it.id })
        assertEquals(listOf("alpha", image.file), ClipboardPresentation.filter(items, ClipboardFilter.Pinned).map { it.id })
    }

    @Test fun relativeTimeUsesTheSmallClipboardUnits() {
        val now = 1_800_000_000_000L
        assertEquals(ClipboardAge.Now, ClipboardPresentation.age(now - 10_000, now))
        assertEquals(ClipboardAge.Minutes(2), ClipboardPresentation.age(now - 2 * 60_000, now))
        assertEquals(ClipboardAge.Hours(1), ClipboardPresentation.age(now - 60 * 60_000, now))
        assertEquals(ClipboardAge.Yesterday, ClipboardPresentation.age(now - 24 * 60 * 60_000, now))
        assertEquals(ClipboardAge.Days(3), ClipboardPresentation.age(now - 3 * 24 * 60 * 60_000, now))
        assertNull(ClipboardPresentation.age(0, now))
    }

    @Test fun longPressOpensTheSheetAndPinMovesTheItem() {
        val h = harness(sampleItems())
        findTag(h.body, "recent two")!!.performLongClick()
        ShadowLooper.idleMainLooper()
        assertEquals("recent two", h.page.holding)
        assertNotNull(findDescription(h.body, "Pin"))
        assertNotNull(findDescription(h.body, "Copy"))
        assertNotNull(findDescription(h.body, "Delete"))

        findDescription(h.body, "Pin")!!.performClick()
        val item = ClipboardHistory.items(context).first { it.id == "recent two" }
        assertTrue(item.pinned)
        assertNull(h.page.holding)
    }


    @Test fun refreshingHistoryKeepsScrollPositionAndTheOpenHoldSheet() {
        val now = System.currentTimeMillis()
        val many = (1..18).map { CopiedText("item $it with enough text for a tile", now - it * 1_000L) }
        val h = harness(many)
        layout(h.body)
        val firstScroll = allViews(h.body).filterIsInstance<ScrollView>().first()
        firstScroll.scrollTo(0, 220)
        ShadowLooper.idleMainLooper()
        assertEquals("fixture scrolls before refresh", 220, firstScroll.scrollY)
        findTag(h.body, many[4].id)!!.performLongClick()
        layout(h.body)
        ShadowLooper.idleMainLooper()
        assertEquals(many[4].id, h.page.holding)
        assertNotNull(findDescription(h.body, "Copy"))

        seedHistory(listOf(CopiedText("new screenshot-era item", now + 1_000L)) + many)
        h.page.fill()
        layout(h.body)
        ShadowLooper.idleMainLooper()

        assertEquals("the held item's sheet stays open", many[4].id, h.page.holding)
        assertNotNull(findDescription(h.body, "Copy"))
        val refreshedScroll = allViews(h.body).filterIsInstance<ScrollView>().first()
        assertEquals("scroll position is preserved", 220, refreshedScroll.scrollY)
    }

    @Test fun partialPhotoAccessShowsTheSameKindOfHintWithSelectedPhotosCopy() {
        val h = harness(sampleItems(), screenshotAccess = ScreenshotRules.Access.Partial)
        assertNotNull(findText(h.body, "Only selected photos are shared. Allow all photos so Hox can see screenshots."))
        assertNotNull(findText(h.body, "Grant"))
    }


    @Test fun thePanelHasNoHeaderAndClearHidesWithOnlyPinnedItems() {
        val h = harness(sampleItems())
        assertNull(findDescription(h.body, "Clear history"))
        assertNull(findText(h.body, "Clipboard"))
        val pinnedOnly = harness(listOf(CopiedText("pin", System.currentTimeMillis(), pinned = true)))
        assertEquals(listOf(false), pinnedOnly.clearShown)
        val off = harness(sampleItems(), on = false)
        assertEquals(listOf(false), off.clearShown)
    }

    @Test fun clearDialogCanCancelAndThenDeletesOnlyUnpinnedItems() {
        val h = harness(sampleItems())
        assertEquals(listOf(true), h.clearShown)
        h.clearClicks.last()()
        assertTrue(h.page.clearing)
        assertNotNull(findText(h.body, "Remove 5 items? Pinned items stay."))
        assertNotNull(findText(h.body, "Clear clipboard history?"))

        findDescription(h.body, "Cancel")!!.performClick()
        assertFalse(h.page.clearing)
        assertEquals(7, ClipboardHistory.items(context).size)

        h.clearClicks.last()()
        findDescription(h.body, "Clear")!!.performClick()
        assertEquals(listOf("pin one", "pin two"), ClipboardHistory.items(context).map { it.id })
        assertFalse(h.page.clearing)
    }

    @Test fun missingOrBrokenImageShowsTheNeutralPlaceholderInsteadOfAnEmptyBox() {
        val missing = CopiedImage("4".repeat(64) + ".png", "image/png")
        val h = harness(listOf(CopiedText("", System.currentTimeMillis(), image = missing)))
        layout(h.body)
        val placeholder = allViews(h.body).firstOrNull { it.tag == ClipboardImagePlaceholder }
        assertNotNull(placeholder)
        assertEquals(View.VISIBLE, placeholder!!.visibility)
        val thumb = allViews(h.body).filterIsInstance<RoundedThumbnailView>().single()
        assertNull(thumb.drawable)
    }

    @Test fun pinnedTileHasAVisiblePinBadgeInsideTheCard() {
        val h = harness(listOf(CopiedText("pinned text", System.currentTimeMillis(), pinned = true)))
        layout(h.body)
        val tile = findTag(h.body, "pinned text")!!
        val badge = allViews(tile).firstOrNull { it.tag == ClipboardBadge.Pin }
        assertNotNull(badge)
        assertTrue(badge!!.right <= tile.width)
        assertTrue(badge.top >= 0)
    }

    @Test fun offToggleColorsStandOutFromThePanelInBothThemes() {
        for (night in listOf(false, true)) {
            val themed = context(night)
            val toggle = ClipboardToggleView(themed, false, change = {}, commit = {})
            val panel = themed.getColor(R.color.keyboard)
            val theme = if (night) "dark" else "light"
            assertTrue("$theme track/panel contrast", contrastRatio(toggle.offTrackColor, panel) >= 1.2)
            assertTrue("$theme thumb/panel contrast", contrastRatio(toggle.offThumbColor, panel) >= 1.2)
            assertTrue("$theme thumb/track contrast", contrastRatio(toggle.offThumbColor, toggle.offTrackColor) >= 4.3)
        }
    }

    @Test fun theScreenshotCardIsAsWideAsTheTiles() {
        val h = harness(sampleItems(), screenshotAccess = ScreenshotRules.Access.Partial)
        layout(h.body)
        val card = findText(h.body, context.getString(R.string.keyboard_clipboard_grant))!!.parent as View
        val row = findTag(h.body, "pin one")!!.parent as View
        assertEquals(row.left, card.left)
        assertEquals(row.right, card.right)
    }

    @Test fun aShortTileKeepsItsAgeAtTheBottom() {
        val now = System.currentTimeMillis()
        val h = harness(listOf(CopiedText("OK", now - 90_000), CopiedText("one\ntwo\nthree", now - 100_000)))
        layout(h.body)
        val density = context.resources.displayMetrics.density
        for (tile in allViews(h.body).filter { it.tag is ClipboardTileTag }) {
            val column = (tile as ViewGroup).getChildAt(0) as ViewGroup
            val meta = column.getChildAt(column.childCount - 1)
            assertEquals((9 * density).roundToInt(), tile.height - (column.top + meta.bottom))
        }
    }

    @Test fun theEmptyPageLeavesRoomForTheScreenshotCard() {
        val h = harness(emptyList(), screenshotAccess = ScreenshotRules.Access.Partial)
        layout(h.body)
        val scroll = allViews(h.body).first { it is ScrollView } as ScrollView
        assertTrue("${scroll.getChildAt(0).height} in ${scroll.height}",
            scroll.getChildAt(0).height + scroll.paddingBottom <= scroll.height)
    }

    @Test fun emptyAndOffSentencesMayTakeTwoLines() {
        for (on in listOf(true, false)) {
            val h = harness(emptyList(), on = on)
            val detail = context.getString(if (on) R.string.keyboard_clipboard_empty_detail else R.string.keyboard_clipboard_off)
            val title = context.getString(if (on) R.string.keyboard_clipboard_empty_title else R.string.keyboard_clipboard_off_title)
            assertEquals(2, (findText(h.body, detail) as TextView).maxLines)
            assertEquals(2, (findText(h.body, title) as TextView).maxLines)
        }
    }

    private class Harness(val page: ClipboardPage, val body: LinearLayout, val settings: MutableList<Boolean>,
                          val clearShown: MutableList<Boolean>, val clearClicks: MutableList<() -> Unit>)

    private fun harness(items: List<CopiedText>, on: Boolean = true,
                        screenshotAccess: ScreenshotRules.Access = ScreenshotRules.Access.Full): Harness {
        seedHistory(items)
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        FixedChildScrollView(context).apply { fixedChildHeight = true }.addView(body)
        var enabled = on
        val settings = mutableListOf<Boolean>()
        val clearShown = mutableListOf<Boolean>()
        val clearClicks = mutableListOf<() -> Unit>()
        lateinit var page: ClipboardPage
        page = ClipboardPage(context, body,
            paste = {},
            redraw = { page.fill() },
            historyOn = { enabled },
            setHistory = { enabled = it; settings += it },
            panelHeight = { PANEL_HEIGHT },
            haptics = { false },
            screenshotMissing = { screenshotAccess != ScreenshotRules.Access.Full },
            screenshotAccess = { screenshotAccess },
            clearAction = { show, action -> clearShown += show; clearClicks += action })
        page.open(); page.fill()
        return Harness(page, body, settings, clearShown, clearClicks)
    }

    private fun sampleItems(): List<CopiedText> {
        val now = System.currentTimeMillis()
        return listOf(
            CopiedText("pin one", now - 100, pinned = true),
            CopiedText("pin two", now - 200, pinned = true),
            CopiedText("recent one", now - 300),
            CopiedText("recent two", now - 400),
            CopiedText("recent three", now - 500),
            CopiedText("recent four", now - 600),
            CopiedText("recent five", now - 700),
        )
    }

    private fun seedHistory(items: List<CopiedText>) {
        val field = ClipboardHistory::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(ClipboardHistory, items)
    }

    private fun allViews(view: View): List<View> = listOf(view) + ((view as? ViewGroup)?.let { group ->
        (0 until group.childCount).flatMap { allViews(group.getChildAt(it)) }
    } ?: emptyList())

    private fun layout(view: View) {
        val width = (412f * context.resources.displayMetrics.density).roundToInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(PANEL_HEIGHT, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, PANEL_HEIGHT)
    }

    private fun context(night: Boolean): Context {
        val configuration = Configuration(context.resources.configuration)
        configuration.uiMode = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        configuration.orientation = Configuration.ORIENTATION_PORTRAIT
        configuration.screenWidthDp = 412
        configuration.smallestScreenWidthDp = 412
        configuration.screenHeightDp = 892
        return context.createConfigurationContext(configuration)
    }

    private fun contrastRatio(first: Int, second: Int): Double {
        val lighter = maxOf(luminance(first), luminance(second)) + 0.05
        val darker = minOf(luminance(first), luminance(second)) + 0.05
        return lighter / darker
    }

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double {
            val linear = value / 255.0
            return if (linear <= 0.03928) linear / 12.92 else Math.pow((linear + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
    }

    private fun tiles(view: View) = allViews(view).mapNotNull { (it.tag as? ClipboardTileTag)?.id }
    private fun findTag(view: View, tag: String) = allViews(view).firstOrNull { (it.tag as? ClipboardTileTag)?.id == tag }
    private fun findText(view: View, text: String) =
        allViews(view).firstOrNull { (it as? TextView)?.text?.toString() == text }
    private fun findDescription(view: View, description: String) =
        allViews(view).firstOrNull { it.contentDescription?.toString() == description }

    private companion object { const val PANEL_HEIGHT = 720 }
}
