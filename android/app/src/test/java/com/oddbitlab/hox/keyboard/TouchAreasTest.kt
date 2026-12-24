package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.oddbitlab.hox.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The voice bar's keys and the emoji search's ✕ take a touch 48 dp wide and high, and stay where they were drawn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class TouchAreasTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val density get() = context.resources.displayMetrics.density

    private fun View.layOut(height: Int) {
        // In a window: a view outside one keeps its click for later.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setContentView(FrameLayout(activity).also {
            it.addView(this, FrameLayout.LayoutParams((360 * density).toInt(), (height * density).toInt()))
        })
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun View.tapAt(x: Float, y: Float) {
        val at = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(at, at, action, x * density, y * density, 0)
            dispatchTouchEvent(event)
            event.recycle()
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun theVoiceBarsKeysTakeATouchJustOutsideThem() {
        val taps = mutableListOf<String>()
        val bar = VoiceBarView(context, tap = { taps += "done" }, cancel = { taps += "cancel" })
        bar.layOut(58)
        // Drawn at 12..52 dp across and 12..46 dp down; the touch area is 8..56 and 5..53.
        assertEquals((12 * density).toInt(), bar.getChildAt(0).left)
        assertEquals((40 * density).toInt(), bar.getChildAt(0).width)
        bar.tapAt(9f, 6f)
        bar.tapAt(55f, 52f)
        assertEquals(listOf("cancel", "cancel"), taps)
        taps.clear()
        bar.tapAt(351f, 6f)
        assertEquals(listOf("done"), taps)
        taps.clear()
        bar.tapAt(3f, 6f)
        bar.tapAt(180f, 6f)
        assertEquals(emptyList<String>(), taps)
    }

    @Test fun theEmojiSearchsCloseTakesATouchJustOutsideIt() {
        var closed = 0
        val view = EmojiSearchView(context, 0, 0, 0, pick = {}, close = { closed++ })
        view.size((88 * density).toInt(), (48 * density).toInt())
        view.layOut(136)
        fun find(group: ViewGroup): View? = (0 until group.childCount).map(group::getChildAt).firstNotNullOfOrNull {
            if (it.contentDescription == context.getString(R.string.emoji_search_close)) it else (it as? ViewGroup)?.let(::find)
        }
        assertEquals((40 * density).toInt(), find(view)!!.width)
        // Drawn at 308..348 dp across and 92..132 dp down.
        view.tapAt(328f, 134f)
        view.tapAt(351f, 112f)
        view.tapAt(305f, 112f)
        assertEquals(3, closed)
        view.tapAt(200f, 112f)
        assertEquals(3, closed)
    }
}
