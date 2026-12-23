package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.TypingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.Duration
import android.os.Looper
import org.robolectric.Shadows.shadowOf

/** A key must never stay drawn pressed once its finger is gone. Report 2026-12-21: on the AZERTY letters a key ("r")
 * kept its pressed colour after a quick two-finger roll-over. Another key going down makes the held key type at once
 * (rollover) and clears its press; a small wobble of the first finger then re-pressed it, and its lift no longer
 * owned the rollover, so nothing cleared the press. These tests drive each key's own (split) touch stream, as the
 * keyboard row delivers it, and check the press is gone after every lift or cancel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StuckKeyTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var keys: KeyPlaneView
    private val grid: KeyGrid get() = KeyPlaneView::class.java.getDeclaredMethod("geometry").apply { isAccessible = true }.invoke(keys) as KeyGrid
    private lateinit var letters: Map<Char, KeyCap>
    private var slop = 0

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.swipe = true
        ime.feedback.autoCapitalize = false
        TypingModel.sharedAsset(ime.assets, "en", ime.noBackupFilesDir)
        slop = ViewConfiguration.get(ime).scaledTouchSlop
        edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = 0
            initialSelEnd = 0
        }
        InputMethodService::class.java.getDeclaredField("mInputBinding").apply { isAccessible = true }
            .set(ime, InputBinding(ic, Binder(), 0, 0))
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }
            .set(ime, ic)
        InputMethodService::class.java.getDeclaredField("mInputEditorInfo").apply { isAccessible = true }
            .set(ime, info)
        InputMethodService::class.java.getDeclaredField("mInputStarted").apply { isAccessible = true }
            .set(ime, true)
        InputMethodService::class.java.getDeclaredField("mDecorViewVisible").apply { isAccessible = true }
            .set(ime, true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()

        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        ShadowLooper.idleMainLooper()
        @Suppress("UNCHECKED_CAST")
        letters = KeyPlaneView::class.java.getDeclaredField("letters").apply { isAccessible = true }.get(keys) as Map<Char, KeyCap>
        assertNotNull(grid)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun event(key: View, t: Long, action: Int, x: Float, y: Float) {
        key.dispatchTouchEvent(MotionEvent.obtain(0, t, action, x, y, 0))
        ShadowLooper.idleMainLooper()
    }

    private val feedback: LetterFeedback get() =
        KeyPlaneView::class.java.getDeclaredField("feedback").apply { isAccessible = true }.get(keys) as LetterFeedback

    private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun noneStuck() {
        for ((c, k) in letters) assertFalse("'$c' is still drawn pressed with no finger on it", k.isPressed)
    }

    @Test fun rollOverThenWobbleThenLiftsClearsBothKeys() {
        val r = letters.getValue('r'); val t = letters.getValue('t')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(t, 30, MotionEvent.ACTION_DOWN, cx, cy) // second finger: "r" types now (rollover)
        assertFalse("rollover typed r: its press is over", r.isPressed)
        event(r, 40, MotionEvent.ACTION_MOVE, cx + 1f, cy) // first finger wobbles a pixel, still on r
        assertFalse("a key the rollover already typed must not press again", r.isPressed)
        event(r, 60, MotionEvent.ACTION_UP, cx + 1f, cy)
        event(t, 80, MotionEvent.ACTION_UP, cx, cy)
        assertEquals("rt", edit.text.toString())
        noneStuck()
    }

    @Test fun rollOverLiftedInTheOtherOrderClearsBothKeys() {
        val r = letters.getValue('r'); val t = letters.getValue('t')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(t, 30, MotionEvent.ACTION_DOWN, cx, cy)
        event(r, 40, MotionEvent.ACTION_MOVE, cx, cy + 1f)
        event(t, 50, MotionEvent.ACTION_UP, cx, cy)
        event(r, 70, MotionEvent.ACTION_MOVE, cx, cy + 2f)
        event(r, 90, MotionEvent.ACTION_UP, cx, cy + 2f)
        assertEquals("rt", edit.text.toString())
        noneStuck()
    }

    @Test fun rolledOverKeyThenCancelledIsNotPressed() {
        val r = letters.getValue('r'); val t = letters.getValue('t')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(t, 30, MotionEvent.ACTION_DOWN, cx, cy)
        event(r, 40, MotionEvent.ACTION_MOVE, cx + 1f, cy)
        event(r, 50, MotionEvent.ACTION_CANCEL, cx + 1f, cy)
        event(t, 60, MotionEvent.ACTION_CANCEL, cx, cy)
        noneStuck()
    }

    @Test fun downThenCancelIsNotPressed() {
        val r = letters.getValue('r')
        event(r, 0, MotionEvent.ACTION_DOWN, r.width / 2f, r.height / 2f)
        assertTrue(r.isPressed)
        event(r, 30, MotionEvent.ACTION_CANCEL, r.width / 2f, r.height / 2f)
        noneStuck()
        assertEquals("", edit.text.toString())
    }

    @Test fun rolledOverKeyHeldLongOpensNoAccentsAndLiftsClean() {
        val r = letters.getValue('r'); val t = letters.getValue('t')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(t, 30, MotionEvent.ACTION_DOWN, cx, cy)
        event(t, 50, MotionEvent.ACTION_UP, cx, cy)
        event(r, 60, MotionEvent.ACTION_MOVE, cx + 1f, cy)
        later(ime.feedback.holdDelay.millis + 200)
        assertFalse("r already typed: its held options must not open", feedback.choosing)
        event(r, 1000, MotionEvent.ACTION_UP, cx + 1f, cy)
        assertEquals("rt", edit.text.toString())
        assertFalse(feedback.choosing)
        noneStuck()
    }

    @Test fun longPressPopupDismissedByCancelLeavesNoPress() {
        val r = letters.getValue('r')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        later(ime.feedback.holdDelay.millis + 200)
        assertTrue("held r shows its options", feedback.choosing)
        event(r, 1000, MotionEvent.ACTION_CANCEL, cx, cy)
        assertFalse(feedback.choosing)
        noneStuck()
        assertEquals("", edit.text.toString())
    }

    @Test fun longPressPopupLiftedLeavesNoPress() {
        val r = letters.getValue('r')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        later(ime.feedback.holdDelay.millis + 200)
        assertTrue(feedback.choosing)
        event(r, 1000, MotionEvent.ACTION_UP, cx, cy)
        assertFalse(feedback.choosing)
        noneStuck()
    }

    @Test fun stripTapWhileHeldThenWobbleLeavesNoPress() {
        val r = letters.getValue('r')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        keys.flushRollover() // a suggestion tapped with the other thumb: r types first
        event(r, 40, MotionEvent.ACTION_MOVE, cx + 1f, cy)
        event(r, 60, MotionEvent.ACTION_UP, cx + 1f, cy)
        assertEquals("r", edit.text.toString())
        noneStuck()
    }

    @Test fun keyboardResetWhileHeldThenWobbleLeavesNoPress() {
        val r = letters.getValue('r')
        val cx = r.width / 2f; val cy = r.height / 2f
        event(r, 0, MotionEvent.ACTION_DOWN, cx, cy)
        keys.cancelGestures() // the app or the keyboard cancels every gesture under the finger
        event(r, 40, MotionEvent.ACTION_MOVE, cx + 1f, cy)
        event(r, 60, MotionEvent.ACTION_UP, cx + 1f, cy)
        assertEquals("", edit.text.toString())
        noneStuck()
    }
    /** Two fingers as the screen sends them, to the whole key plane: the row splits them per key, so "r" sees its own
     * move the instant "t" goes down (no wobble needed), then its finger's up. */
    private fun twoFinger(action: Int, t: Long, a: Pair<Float, Float>, b: Pair<Float, Float>?) {
        val pts = listOfNotNull(a, b)
        val props = Array(pts.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(pts.size) { i -> MotionEvent.PointerCoords().apply { x = pts[i].first; y = pts[i].second; pressure = 1f; size = 1f } }
        val e = MotionEvent.obtain(0, t, action, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        keys.dispatchTouchEvent(e); e.recycle()
        ShadowLooper.idleMainLooper()
    }
    private fun centreInPlane(k: View): Pair<Float, Float> {
        val at = IntArray(2); val plane = IntArray(2)
        k.getLocationInWindow(at); keys.getLocationInWindow(plane)
        return (at[0] - plane[0] + k.width / 2f) to (at[1] - plane[1] + k.height / 2f)
    }

    @Test fun realTwoFingerRollOverThroughThePlaneLeavesNoPress() {
        val r = centreInPlane(letters.getValue('r')); val t = centreInPlane(letters.getValue('t'))
        twoFinger(MotionEvent.ACTION_DOWN, 0, r, null)
        twoFinger(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30, r, t)
        twoFinger(MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 60, r, t)
        // Pointer 1 ("t") is now the only finger, at index 0.
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { x = t.first; y = t.second; pressure = 1f; size = 1f })
        val up = MotionEvent.obtain(0, 90, MotionEvent.ACTION_UP, 1, props, coords, 0, 0, 1f, 1f, 0, 0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        keys.dispatchTouchEvent(up); up.recycle(); ShadowLooper.idleMainLooper()
        assertEquals("rt", edit.text.toString())
        noneStuck()
    }

    /** Shift or ?123 held, a letter tapped with the other thumb, the held key lifted first: neither stays pressed. */
    @Test fun modifierLiftedBeforeTheLetterLeavesNoPress() {
        val mode = KeyPlaneView::class.java.getDeclaredField("modeKey").apply { isAccessible = true }.get(keys) as KeyCap
        val shift = (letters.getValue('w').parent as ViewGroup).getChildAt(0) as KeyCap
        for (held in listOf(shift, mode)) {
            val a = centreInPlane(held); val b = centreInPlane(letters.getValue('t'))
            twoFinger(MotionEvent.ACTION_DOWN, 0, a, null)
            assertTrue(held.isPressed)
            twoFinger(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 30, a, b)
            twoFinger(MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 60, a, b)
            assertFalse("the held modifier lifted: its press is over", held.isPressed)
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 1; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { x = b.first; y = b.second; pressure = 1f; size = 1f })
            val up = MotionEvent.obtain(0, 90, MotionEvent.ACTION_UP, 1, props, coords, 0, 0, 1f, 1f, 0, 0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            keys.dispatchTouchEvent(up); up.recycle(); ShadowLooper.idleMainLooper()
            assertFalse(held.isPressed)
            noneStuck()
        }
    }
}
