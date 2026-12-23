package com.oddbitlab.hox.keyboard

import kotlin.math.roundToInt

/** Android 11's inline autofill suggestions (Labs › Keyboard › Password manager suggestions): how
 * the strip shows what Android's autofill service sends back. The service builds the chips and fills
 * the field when one is tapped; Hox only lays them out, so it never reads a login, a code or a card.
 * Kept pure so the decisions can be tested without a view or the framework. */
internal object InlineAutofill {
    /** The most suggestions asked for: one scrolling line of small chips. */
    const val MAX = 6
    /** The narrowest chip in dp: a pinned chip holding only the manager's icon is as wide as it is tall (a wider
     * floor drew it as an empty pill). */
    const val MIN_WIDTH = 30f
    /** The widest chip in dp, on a screen with room for it: a login's name beside its email needs no more. */
    const val MAX_WIDTH = 320f
    /** The space between two chips, before the first one (which then starts where the keys do) and the arrow to the
     * other chips, in dp. */
    const val GAP = 6f
    const val LEAD = 3f
    const val ARROW = 28f
    /** How long a row waits for its last chips before it shows those it has, in ms. */
    const val TOGETHER_MS = 250L
    /** A chip height range in dp. It is a range because some managers reject or misuse a fixed one;
     * even the high end stays inside the strip, beside the strip's own 30 dp chips. */
    const val MIN_HEIGHT = 30f
    const val MAX_HEIGHT = 36f
    /** HeliBoard sends three presentation specs because some password managers index past the first. */
    const val SPECS = 3

    /** Android's suggestions split by its pinned flag: [unpinned] fill the scrolling row in
     * Android's order and [pinned] the fixed row at its edge, since pinned UI may not scroll. Each
     * list keeps Android's order. */
    data class Split(val unpinned: List<Int>, val pinned: List<Int>)

    fun split(pinned: List<Boolean>): Split = Split(
        unpinned = pinned.indices.filter { !pinned[it] },
        pinned = pinned.indices.filter { pinned[it] })

    /** A chip's minimum and maximum height in px: a real range, never taller than the [strip]. */
    fun chipHeights(strip: Int, density: Float): IntRange {
        val low = minOf((MIN_HEIGHT * density).roundToInt(), strip)
        val high = minOf((MAX_HEIGHT * density).roundToInt(), strip)
        return low..maxOf(low, high)
    }

    /** The height every chip is drawn at in px: the low end of [chipHeights], the strip's own chip
     * height. Inflated at the content's own height, managers drew pills taller and wider than the
     * strip's tools. */
    fun chipHeight(strip: Int, density: Float): Int = chipHeights(strip, density).first

    /** A chip's minimum and maximum width in px on a strip [strip] px wide whose other tools take [tools] px. The
     * widest one still fits beside a pinned chip and the arrow, so the manager itself shortens a long email with an
     * ellipsis and no chip is cut by the row's end. */
    fun chipWidths(strip: Int, tools: Int, density: Float): IntRange {
        val low = (MIN_WIDTH * density).roundToInt()
        val room = strip - tools - ((LEAD + ARROW + GAP + MIN_WIDTH) * density).roundToInt() - 1
        return low..minOf(room, (MAX_WIDTH * density).roundToInt()).coerceAtLeast(low)
    }

    /** Where each chip starts, in px from the first page's start, and how many pages they fill. */
    data class Pages(val x: List<Int>, val count: Int)

    /** Chips of these [widths] in pages [room] px wide, in Android's order: a chip that doesn't fit whole starts the
     * next page, which is [gap] px further. */
    fun pages(widths: List<Int>, room: Int, gap: Int): Pages {
        val x = ArrayList<Int>(widths.size)
        var page = 0
        var used = 0
        for (width in widths) {
            if (used > 0 && used + width > room) { page++; used = 0 }
            x += page * (room + gap) + used
            used += width + gap
        }
        return Pages(x, if (widths.isEmpty()) 0 else page + 1)
    }
}
