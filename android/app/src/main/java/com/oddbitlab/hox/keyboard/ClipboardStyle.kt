package com.oddbitlab.hox.keyboard

import android.graphics.Color
import kotlin.math.roundToInt

internal const val ACCENT_INK = 0xFF001511.toInt()

internal fun withAlpha(color: Int, alpha: Float) =
    Color.argb((alpha * 255).roundToInt(), Color.red(color), Color.green(color), Color.blue(color))

internal fun blendColors(from: Int, to: Int, amount: Float): Int {
    val a = amount.coerceIn(0f, 1f)
    fun channel(f: Int, t: Int) = (f + (t - f) * a).roundToInt()
    return Color.argb(channel(Color.alpha(from), Color.alpha(to)), channel(Color.red(from), Color.red(to)),
        channel(Color.green(from), Color.green(to)), channel(Color.blue(from), Color.blue(to)))
}
