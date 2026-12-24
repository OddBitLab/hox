package com.oddbitlab.hox.keyboard

import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import com.oddbitlab.hox.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Password managers' chips in the strip (Labs › Keyboard › Password manager suggestions). The chips are another
 * process's surfaces drawn above the keyboard, so nothing of Hox's can fade or cover a chip cut by the row's end:
 * instead the row is laid out in pages of whole chips ([InlineAutofill.pages]), a swipe settles on a page, and a
 * small arrow says there is another. Pinned chips keep their place at the end, as Android asks. */
internal class InlineChips(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = (value * density).roundToInt()
    private val gap = dp(InlineAutofill.GAP)
    private val lead = dp(InlineAutofill.LEAD)
    private val arrowWidth = dp(InlineAutofill.ARROW)

    private var chips: List<View> = emptyList()
    private var pinned: List<View> = emptyList()
    private var pages = InlineAutofill.Pages(emptyList(), 0)
    private var page = 0
    private val row = object : ViewGroup(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            for (chip in chips) measureChip(chip)
            setMeasuredDimension(maxOf(pages.count, 1) * stride - gap, MeasureSpec.getSize(heightMeasureSpec))
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            chips.forEachIndexed { i, chip -> pages.x.getOrNull(i)?.let { place(chip, it, b - t) } }
        }
    }
    private val scroll = Pager(context)
    /** One page and the gap before the next, in px. */
    private val stride get() = scroll.measuredWidth + gap
    private val arrow = FrameLayout(context).apply {
        isFocusable = true
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_end)
            imageTintList = ColorStateList.valueOf(context.getColor(R.color.quiet))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(18f), dp(18f), Gravity.CENTER))
        // The last page's arrow points back and returns to the first.
        setOnClickListener { turnTo(if (page < pages.count - 1) page + 1 else 0) }
        // A swipe that starts on the arrow turns the page too.
        var down = 0f
        setOnTouchListener { view, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) down = ev.x
            val moved = ev.x - down
            (ev.actionMasked == MotionEvent.ACTION_UP && abs(moved) > dp(SWIPE)).also {
                if (it) { view.isPressed = false; view.cancelPendingInputEvents(); turnTo(if (moved < 0) page + 1 else page - 1) }
            }
        }
    }

    init {
        scroll.isHorizontalScrollBarEnabled = false
        scroll.overScrollMode = OVER_SCROLL_NEVER
        scroll.isFillViewport = true
        scroll.addView(row, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(scroll)
        addView(arrow)
        settled(0)
    }

    val isEmpty get() = chips.isEmpty() && pinned.isEmpty()
    /** Only the service's pinned chips (its icon) are left, as once something is typed that no login matches. */
    val onlyPinned get() = chips.isEmpty() && pinned.isNotEmpty()
    /** The width the pinned chips need by themselves. */
    fun pinnedWidth(): Int { pinned.forEach(::measureChip); return pinned.sumOf { it.measuredWidth + gap } }

    /** Shows these chips from the first page. The same chips again change nothing, so their surfaces don't blink. */
    fun show(chips: List<View>, pinned: List<View>) {
        if (chips == this.chips && pinned == this.pinned) return
        row.removeAllViews()
        this.pinned.forEach(::removeView)
        this.chips = chips
        this.pinned = pinned
        for (chip in chips) { (chip.parent as? ViewGroup)?.removeView(chip); row.addView(chip) }
        for (chip in pinned) { (chip.parent as? ViewGroup)?.removeView(chip); addView(chip) }
        settled(0)
        scroll.scrollTo(0, 0)
        row.requestLayout()
        requestLayout()
    }

    // InlineContentView has no size of its own: a chip keeps the size Android drew it at.
    private fun measureChip(chip: View) {
        val size = chip.layoutParams
        fun exact(value: Int, fallback: Float) = MeasureSpec.makeMeasureSpec(if (value > 0) value else dp(fallback), MeasureSpec.EXACTLY)
        chip.measure(exact(size.width, 56f), exact(size.height, InlineAutofill.MIN_HEIGHT))
    }
    private fun place(child: View, x: Int, height: Int) {
        val top = (height - child.measuredHeight) / 2
        child.layout(x, top, x + child.measuredWidth, top + child.measuredHeight)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        chips.forEach(::measureChip)
        pinned.forEach(::measureChip)
        val room = (width - lead - pinned.sumOf { it.measuredWidth + gap }).coerceAtLeast(0)
        val widths = chips.map { it.measuredWidth }
        pages = InlineAutofill.pages(widths, room, gap)
        val several = pages.count > 1
        if (several) pages = InlineAutofill.pages(widths, (room - arrowWidth).coerceAtLeast(0), gap)
        arrow.visibility = if (several) VISIBLE else GONE
        val exactHeight = MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
        arrow.measure(MeasureSpec.makeMeasureSpec(arrowWidth, MeasureSpec.EXACTLY), exactHeight)
        scroll.measure(MeasureSpec.makeMeasureSpec((if (several) room - arrowWidth else room).coerceAtLeast(0),
            MeasureSpec.EXACTLY), exactHeight)
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val height = b - t
        scroll.layout(lead, 0, lead + scroll.measuredWidth, height)
        if (arrow.visibility == VISIBLE) arrow.layout(scroll.right, 0, scroll.right + arrow.measuredWidth, height)
        var x = r - l
        for (chip in pinned.asReversed()) { x -= chip.measuredWidth; place(chip, x, height); x -= gap }
    }

    private fun settled(to: Int) {
        page = to
        val back = pages.count > 1 && to == pages.count - 1
        arrow.getChildAt(0).rotation = if (back) 180f else 0f
        arrow.contentDescription = context.getString(if (back) R.string.back else R.string.advanced_more)
    }
    private fun turnTo(to: Int) {
        settled(to.coerceIn(0, maxOf(pages.count - 1, 0)))
        scroll.smoothScrollTo(page * stride, 0)
    }

    /** The chips' row: a swipe always ends on a page, the next one in its direction even when it was short. Android
     * hands a touch over only once it has left the chip's own tap, so the row sees no more than the end of a swipe. */
    private inner class Pager(context: Context) : HorizontalScrollView(context) {
        private var flung = false
        private var from = 0
        private fun settle(way: Float) {
            if (stride <= 0) return
            val at = scrollX.toFloat() / stride
            turnTo((if (way > 0) ceil(at) else if (way < 0) floor(at) else at).roundToInt())
        }
        override fun fling(velocityX: Int) { flung = true; settle(velocityX.toFloat()) }
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) { flung = false; from = scrollX }
            val used = super.onTouchEvent(ev)
            if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && !flung &&
                scrollX != page * stride) settle((scrollX - from).toFloat().takeIf { abs(it) > dp(SWIPE) } ?: 0f)
            return used
        }
    }

    private companion object {
        /** A swipe that moved the row this far, in dp, turns the page. */
        const val SWIPE = 16f
    }
}
