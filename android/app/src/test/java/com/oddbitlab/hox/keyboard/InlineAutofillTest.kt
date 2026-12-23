package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineAutofillTest {
    @Test fun pinnedSuggestionsAreKeptApartAndInAndroidsOrder() {
        assertEquals(InlineAutofill.Split(listOf(0, 1, 2), emptyList()),
            InlineAutofill.split(listOf(false, false, false)))
        assertEquals(InlineAutofill.Split(listOf(0, 2), listOf(1)),
            InlineAutofill.split(listOf(false, true, false)))
        assertEquals(InlineAutofill.Split(listOf(1), listOf(0, 2)),
            InlineAutofill.split(listOf(true, false, true)))
        assertEquals(InlineAutofill.Split(emptyList(), listOf(0, 1, 2)),
            InlineAutofill.split(listOf(true, true, true)))
        assertEquals(InlineAutofill.Split(emptyList(), emptyList()), InlineAutofill.split(emptyList()))
    }

    @Test fun chipHeightsAreARangeThatNeverLeavesTheStrip() {
        assertEquals(30..36, InlineAutofill.chipHeights(strip = 108, density = 1f))
        assertEquals(20..20, InlineAutofill.chipHeights(strip = 20, density = 1f))
        assertEquals(60..72, InlineAutofill.chipHeights(strip = 500, density = 2f))
    }

    @Test fun theWidestChipFitsBesideTheToolsAPinnedChipAndTheArrow() {
        // 392 dp phone, 87 dp of other tools: 3 before the chips, 28 of arrow, a 30 dp pinned chip and its 6 dp gap.
        assertEquals(30..237, InlineAutofill.chipWidths(strip = 392, tools = 87, density = 1f))
        val widest = InlineAutofill.chipWidths(strip = 1080, tools = 239, density = 2.75f).last
        val room = 1080 - 239 - ((3 + 28 + 6 + 30) * 2.75f).toInt()
        assertTrue(widest in room - 2..room)
        // A wide screen keeps a chip's own limit, and a tiny one never asks for an empty range.
        assertEquals(30..320, InlineAutofill.chipWidths(strip = 1200, tools = 87, density = 1f))
        assertEquals(30..30, InlineAutofill.chipWidths(strip = 100, tools = 87, density = 1f))
    }

    @Test fun aRowThatFitsIsOnePage() {
        assertEquals(InlineAutofill.Pages(emptyList(), 0), InlineAutofill.pages(emptyList(), room = 200, gap = 6))
        assertEquals(InlineAutofill.Pages(listOf(0), 1), InlineAutofill.pages(listOf(200), room = 200, gap = 6))
        assertEquals(InlineAutofill.Pages(listOf(0, 103), 1), InlineAutofill.pages(listOf(97, 97), room = 200, gap = 6))
    }

    @Test fun aChipThatDoesNotFitWholeStartsTheNextPage() {
        // One px too wide for the first page: nothing is cut, the second page starts a gap after the first.
        assertEquals(InlineAutofill.Pages(listOf(0, 206), 2), InlineAutofill.pages(listOf(97, 98), room = 200, gap = 6))
        assertEquals(InlineAutofill.Pages(listOf(0, 206, 262, 412), 3),
            InlineAutofill.pages(listOf(180, 50, 60, 100), room = 200, gap = 6))
    }

    @Test fun everyChipIsWholeOnItsPageInAndroidsOrder() {
        val widths = listOf(30, 190, 64, 150, 200, 45)
        val pages = InlineAutofill.pages(widths, room = 200, gap = 6)
        assertEquals(pages.x.sorted(), pages.x)
        widths.forEachIndexed { i, width ->
            val inPage = pages.x[i] % 206
            assertTrue("chip $i is cut", inPage + width <= 200)
        }
        assertEquals(pages.count - 1, pages.x.last() / 206)
    }

    @Test fun aChipWiderThanThePageStillHasItsOwnPage() {
        assertEquals(InlineAutofill.Pages(listOf(0, 206, 412), 3), InlineAutofill.pages(listOf(100, 260, 50), room = 200, gap = 6))
    }

    @Test fun chipsAreDrawnAtTheStripsOwnChipHeight() {
        assertEquals(30, InlineAutofill.chipHeight(strip = 108, density = 1f))
        assertEquals(90, InlineAutofill.chipHeight(strip = 300, density = 3f))
        assertEquals(20, InlineAutofill.chipHeight(strip = 20, density = 1f))
    }

    @Test fun anIconOnlyChipCanBeAsNarrowAsItIsTall() {
        assertEquals(InlineAutofill.chipHeight(strip = 108, density = 2.75f),
            InlineAutofill.chipWidths(strip = 1080, tools = 239, density = 2.75f).first)
    }
}
