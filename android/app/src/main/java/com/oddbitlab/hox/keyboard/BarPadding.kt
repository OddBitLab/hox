package com.oddbitlab.hox.keyboard

import android.graphics.Insets
import android.os.Build
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager

/** Keeps a keyboard's root view above the system's bars at the bottom of its window; [pad] sets the padding.
 *
 * A new window is told "no bars" once, before Android has placed it, and the real ones after it is measured. Growing
 * then, while Android slides the keyboard in, left the whole window a bar's height too low under the gesture handle
 * (Android 15, 22 openings of 34). So the first size already counts non-tappable bars (the gesture handle) that
 * Android states for the display, until the window has been laid out and its own insets are known.
 *
 * A 3-button navigation bar is a tappable element ([WindowInsets.Type.tappableElement]). Even on Android 15+ the IME
 * window (or its DecorView) can end above the 3-button bar, so tappable display or root bars are never pre-applied:
 * only the insets actually dispatched to this view set padding for them. */
internal class BarPadding(private val view: View, private val pad: (Insets) -> Unit,
                          private val display: () -> WindowInsets? = { displayBars(view) }) :
    View.OnApplyWindowInsetsListener, View.OnAttachStateChangeListener {
    private var bars = Insets.NONE
    private var placed = false
    private var settleScheduled = false
    private val settle = Runnable {
        settleScheduled = false
        if (!placed) {
            placed = true
            set(rootOwn(view))
        }
    }

    init { view.setOnApplyWindowInsetsListener(this); view.addOnAttachStateChangeListener(this) }

    /** Android hands the bars to a window as it changes, not to a view added later, so they are read and asked for here. */
    override fun onViewAttachedToWindow(v: View) {
        cancelSettle()
        val own = rootOwn(view)
        placed = own != Insets.NONE
        bars = if (placed) own else ofNonTappable(display())
        pad(bars)
        if (!placed && bars != Insets.NONE) scheduleSettle()
        view.requestApplyInsets()
    }
    override fun onViewDetachedFromWindow(v: View) = cancelSettle()

    override fun onApplyWindowInsets(v: View, insets: WindowInsets): WindowInsets {
        val own = of(insets)
        if (own != Insets.NONE || placed) {
            placed = true
            cancelSettle()
            set(own)
        } else if (bars != Insets.NONE) {
            scheduleSettle()
        }
        return insets
    }

    private fun scheduleSettle() {
        if (settleScheduled) return
        settleScheduled = true
        view.post(settle)
    }

    private fun cancelSettle() {
        if (!settleScheduled) return
        settleScheduled = false
        view.removeCallbacks(settle)
    }

    private fun set(new: Insets) {
        if (bars == new) return
        bars = new
        pad(new)
        // The bars can arrive inside the layout pass that sized the window without them (a new view after a rotation):
        // measure again after it, or the window keeps that height and clips the bottom row.
        view.post { view.requestLayout() }
    }

    private fun of(insets: WindowInsets?): Insets {
        val all = insets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()) ?: return Insets.NONE
        return Insets.of(all.left, 0, all.right, all.bottom)
    }

    /** Non-tappable display or root bars only: keeps the gesture handle and cutouts, omits 3-button nav bars. */
    private fun ofNonTappable(insets: WindowInsets?): Insets {
        val all = of(insets)
        if (all == Insets.NONE || insets == null) return Insets.NONE
        val tappable = insets.getInsets(WindowInsets.Type.tappableElement())
        return Insets.of(
            if (tappable.left > 0) 0 else all.left,
            0,
            if (tappable.right > 0) 0 else all.right,
            if (tappable.bottom > 0) 0 else all.bottom,
        )
    }

    /** Non-tappable insets from the window root that still overlap [view] after subtracting any ancestor padding. */
    private fun rootOwn(view: View): Insets {
        val root = ofNonTappable(view.rootWindowInsets)
        if (root == Insets.NONE || !view.isLaidOut) return root
        val rootView = view.rootView
        if (rootView === view || rootView.height <= 0) return root
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val below = (rootView.height - (loc[1] + view.height)).coerceAtLeast(0)
        val leftGap = loc[0].coerceAtLeast(0)
        val rightGap = (rootView.width - (loc[0] + view.width)).coerceAtLeast(0)
        return Insets.of(
            (root.left - leftGap).coerceAtLeast(0),
            0,
            (root.right - rightGap).coerceAtLeast(0),
            (root.bottom - below).coerceAtLeast(0),
        )
    }

    private companion object {
        /** Before Android 15 a keyboard's window can end above the bars, so none are expected there. */
        fun displayBars(view: View): WindowInsets? = if (Build.VERSION.SDK_INT < 35) null else runCatching {
            view.context.getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
        }.getOrNull()
    }
}
