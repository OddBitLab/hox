package com.oddbitlab.hox.keyboard

import android.graphics.Rect
import android.graphics.Region
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.roundToInt

/** Gives small [keys] inside [host] a 48 dp touch area without moving anything drawn. A touch another view takes
 * never gets here. */
internal class TouchAreas private constructor(host: ViewGroup, private val areas: List<Pair<Rect, View>>) :
    TouchDelegate(Rect(), host) {
    private val delegates = areas.map { (area, key) -> TouchDelegate(area, key) }

    override fun onTouchEvent(event: MotionEvent) = delegates.any { it.onTouchEvent(event) }
    override fun onTouchExplorationHoverEvent(event: MotionEvent) = delegates.any { it.onTouchExplorationHoverEvent(event) }
    override fun getTouchDelegateInfo() =
        AccessibilityNodeInfo.TouchDelegateInfo(areas.associate { (area, key) -> Region(area) to key })

    companion object {
        fun widen(host: ViewGroup, vararg keys: View) {
            val least = (48 * host.resources.displayMetrics.density).roundToInt()
            var placed = emptyList<Rect>()
            host.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                val rects = keys.map { key ->
                    Rect(0, 0, key.width, key.height).also {
                        host.offsetDescendantRectToMyCoords(key, it)
                        it.inset(-maxOf(0, least - key.width + 1) / 2, -maxOf(0, least - key.height + 1) / 2)
                    }
                }
                // The same places keep the same delegates, so a layout during a press does not lose the tap.
                if (rects != placed) { placed = rects; host.touchDelegate = TouchAreas(host, rects.zip(keys)) }
            }
        }
    }
}
