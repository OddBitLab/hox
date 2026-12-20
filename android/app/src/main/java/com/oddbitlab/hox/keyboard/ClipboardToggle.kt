package com.oddbitlab.hox.keyboard

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.oddbitlab.hox.R
import kotlin.math.roundToInt

/** The clipboard history switch, drawn by Hox rather than a framework Switch: a rounded accent track and an
 * animated thumb. Its commit is slightly delayed only so the finger can see the thumb move before the page redraws. */
internal class ClipboardToggleView(context: Context, initiallyOn: Boolean, private val change: () -> Unit,
                                   private val commit: () -> Unit) : FrameLayout(context) {
    var visualOn = initiallyOn
        private set
    private val density = context.resources.displayMetrics.density
    private fun dp(n: Float) = (density * n).roundToInt()
    // On is the keyboard's text colour, not the app's accent: the keyboard has no accent anywhere else.
    private val accent = context.getColor(R.color.ink)
    private val rule = context.getColor(R.color.rule)
    private val quiet = context.getColor(R.color.quiet)
    val offTrackColor = context.getColor(R.color.modifier)
    private val onThumb = context.getColor(R.color.keyboard)
    val offThumbColor = context.getColor(R.color.clipboard_toggle_off_thumb)
    private val offStroke = blendColors(rule, quiet, 0.45f)
    private val trackShape = GradientDrawable().apply { cornerRadius = dp(12f).toFloat() }
    private val thumbShape = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val thumb: View
    private val handler = Handler(Looper.getMainLooper())
    private var animator: ValueAnimator? = null
    private var progress = if (initiallyOn) 1f else 0f
    private var pending = false
    private val commitRunnable = Runnable {
        pending = false
        commit()
    }

    init {
        isFocusable = true; isClickable = true
        contentDescription = context.getString(R.string.keyboard_clipboard_history_switch)
        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"; info.isCheckable = true; info.isChecked = visualOn
            }
        })
        addView(View(context).apply {
            background = trackShape
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LayoutParams(dp(44f), dp(24f), Gravity.CENTER))
        thumb = View(context).apply {
            background = thumbShape
            elevation = dp(1f).toFloat()
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(thumb, LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
        render(progress)
        setOnClickListener {
            if (pending) return@setOnClickListener
            pending = true
            visualOn = !visualOn
            change()
            val target = if (visualOn) 1f else 0f
            if (ValueAnimator.areAnimatorsEnabled()) {
                animator?.cancel()
                animator = ValueAnimator.ofFloat(progress, target).apply {
                    duration = COMMIT_MS
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { render(it.animatedValue as Float) }
                    start()
                }
                handler.postDelayed(commitRunnable, COMMIT_MS)
            } else commitRunnable.run()
        }
    }

    private fun render(value: Float) {
        progress = value
        trackShape.setColor(blendColors(offTrackColor, accent, value))
        trackShape.setStroke(dp(1f), blendColors(offStroke, accent, value))
        thumbShape.setColor(blendColors(offThumbColor, onThumb, value))
        thumb.translationX = dp(10f) * (value * 2f - 1f)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(commitRunnable)
        animator?.cancel(); animator = null
        super.onDetachedFromWindow()
    }

    private companion object { const val COMMIT_MS = 140L }
}
