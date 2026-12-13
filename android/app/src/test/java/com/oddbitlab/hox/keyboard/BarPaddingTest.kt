package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.graphics.Insets
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class BarPaddingTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val view = View(activity)
    private val pads = mutableListOf<Int>()
    private fun bars(bottom: Int, top: Int = 0, tappableBottom: Int = 0) = WindowInsets.Builder()
        .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, top, 0, 0))
        .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, bottom))
        .setInsets(WindowInsets.Type.tappableElement(), Insets.of(0, 0, 0, tappableBottom)).build()

    @Test fun barsToldBeforeTheWindowIsPlacedKeepTheExpectedRoom() {
        val padding = BarPadding(view, { pads += it.bottom }) { bars(63) }
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, bars(0)) // The new window's first word, before Android has placed it.
        padding.onApplyWindowInsets(view, bars(63))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the height never changes", listOf(63), pads)
    }

    @Test fun aWindowThatEndsAboveTheBarsGetsNoRoomOnceItIsLaidOut() {
        BarPadding(view, { pads += it.bottom }) { bars(63) }
        activity.setContentView(view) // Its window has no bars here.
        view.dispatchApplyWindowInsets(bars(0))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(63, 0), pads)
    }

    @Test fun barsThatChangeLaterAreFollowedAndTheStatusBarIsNot() {
        val padding = BarPadding(view, { pads += it.bottom; assertEquals(0, it.top) }) { null }
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, bars(63, top = 80))
        padding.onApplyWindowInsets(view, bars(126, top = 80))
        padding.onApplyWindowInsets(view, bars(0))
        assertEquals(listOf(0, 63, 126, 0), pads)
    }

    @Test
    @Config(sdk = [35])
    fun firstOpenWithGestureNavOnAndroid15PrePadsHandleAndKeepsRoomOnReopen() {
        val gestureDisplay = bars(bottom = 63, top = 120, tappableBottom = 0)
        val padding = BarPadding(view, { pads += it.bottom }) { gestureDisplay }
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, bars(0))
        padding.onApplyWindowInsets(view, bars(bottom = 63, top = 120, tappableBottom = 0))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("first open stays steady at handle height", listOf(63), pads)
        // Reopen with caption bar (48 dp) or gesture handle stays accurate.
        padding.onApplyWindowInsets(view, bars(bottom = 126, top = 120, tappableBottom = 0))
        padding.onApplyWindowInsets(view, bars(bottom = 126, top = 120, tappableBottom = 0))
        assertEquals(listOf(63, 126), pads)
    }

    @Test
    @Config(sdk = [35])
    fun firstOpenWithThreeButtonNavOnAndroid15AboveBarAddsNoGap() {
        // 3-button nav reports a tappable bottom bar on the display, while the IME window ends above it.
        val threeButtonDisplay = bars(bottom = 144, top = 120, tappableBottom = 144)
        val padding = BarPadding(view, { pads += it.bottom }) { threeButtonDisplay }
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, bars(0))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("no empty band above 3-button bar on first open", listOf(0), pads)
        // Reopening still keeps 0.
        padding.onApplyWindowInsets(view, bars(0))
        assertEquals(listOf(0), pads)
    }

    @Test
    @Config(sdk = [35])
    fun firstOpenWithThreeButtonNavWhenDecorConsumedRootInsetsStillAddsNoGap() {
        // DecorView placed the keyboard above the 3-button bar and consumed navigationBars, while
        // rootWindowInsets still carries the unconsumed 3-button bar.
        val unconsumedRoot = bars(bottom = 144, top = 120, tappableBottom = 144)
        val customView = object : View(activity) {
            override fun getRootWindowInsets(): WindowInsets = unconsumedRoot
        }
        val padding = BarPadding(customView, { pads += it.bottom }) { unconsumedRoot }
        padding.onViewAttachedToWindow(customView)
        padding.onApplyWindowInsets(customView, bars(0))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("unconsumed root 3-button insets must not double-pad", listOf(0), pads)
    }

    @Test
    @Config(sdk = [35])
    fun threeButtonNavWindowBehindBarStillGetsItsOwnDispatchedPadding() {
        val threeButton = bars(bottom = 144, top = 120, tappableBottom = 144)
        val padding = BarPadding(view, { pads += it.bottom }) { threeButton }
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, threeButton)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(0, 144), pads)
        // Reopening keeps 144.
        padding.onApplyWindowInsets(view, threeButton)
        assertEquals(listOf(0, 144), pads)
    }

    @Test
    @Config(sdk = [34])
    fun firstOpenOnAndroid14StartsAtZeroAndFollowsWindowInsets() {
        // Default displayBars(view) returns null on Android 12-14 (SDK < 35).
        val padding = BarPadding(view, { pads += it.bottom })
        padding.onViewAttachedToWindow(view)
        padding.onApplyWindowInsets(view, bars(0))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("window above bar on Android 12-14 stays at 0", listOf(0), pads)
        // If an Android 12-14 window later reports its own edge-to-edge bar, it is applied.
        padding.onApplyWindowInsets(view, bars(63))
        assertEquals(listOf(0, 63), pads)
    }
}
