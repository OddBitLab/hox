package com.oddbitlab.hox.keyboard

import kotlin.math.roundToInt

/** Android 11's inline autofill suggestions (Labs › Keyboard › Password manager suggestions): how
 * the strip shows what Android's autofill service sends back. The service builds the chips and fills
 * the field when one is tapped; Hox only lays them out, so it never reads a login, a code or a card.
 * Kept pure so the decisions can be tested without a view or the framework. */
internal object InlineAutofill {
    /** The most suggestions asked for: one scrolling line of small chips. */
    const val MAX = 6
    /** A chip's width range in dp: a pinned chip holding only the manager's icon is as wide as it
     * is tall (a wider floor drew it as an empty pill), and a login's title and subtitle need no
     * more than 240 before the row scrolls. */
    const val MIN_WIDTH = 30f
    const val MAX_WIDTH = 240f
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

    /** A chip's minimum and maximum width in px. */
    fun chipWidths(density: Float): IntRange =
        (MIN_WIDTH * density).roundToInt()..(MAX_WIDTH * density).roundToInt()
}
