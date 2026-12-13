package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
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

    @Test fun chipsAreTappableAndFitALogin() {
        assertEquals(30..240, InlineAutofill.chipWidths(1f))
        assertEquals(60..480, InlineAutofill.chipWidths(2f))
    }

    @Test fun chipsAreDrawnAtTheStripsOwnChipHeight() {
        assertEquals(30, InlineAutofill.chipHeight(strip = 108, density = 1f))
        assertEquals(90, InlineAutofill.chipHeight(strip = 300, density = 3f))
        assertEquals(20, InlineAutofill.chipHeight(strip = 20, density = 1f))
    }

    @Test fun anIconOnlyChipCanBeAsNarrowAsItIsTall() {
        assertEquals(InlineAutofill.chipHeight(strip = 108, density = 2.75f),
            InlineAutofill.chipWidths(2.75f).first)
    }
}
