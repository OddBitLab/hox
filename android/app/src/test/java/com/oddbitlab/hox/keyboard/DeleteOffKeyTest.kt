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
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A finger that leaves Delete upward, downward or to the right cancels the press and stops the
 * repeat, as every letter key does — while the slide left to delete words keeps working. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeleteOffKeyTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var keys: KeyPlaneView
    private var slop = 0

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        // The held-delete-words lab stays off: the repeat under test deletes single characters.
        ime.feedback.deleteWords = false
        edit = EditText(ime)
        slop = ViewConfiguration.get(ime).scaledTouchSlop
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun openField(inputType: Int, initial: String): View {
        edit.setText(initial)
        edit.setSelection(initial.length)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            this.inputType = inputType
            initialSelStart = initial.length
            initialSelEnd = initial.length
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
        return KeyPlaneView::class.java.getDeclaredField("deleteKey").apply { isAccessible = true }.get(keys) as View
    }

    private fun event(key: View, t: Long, action: Int, x: Float, y: Float) {
        key.dispatchTouchEvent(MotionEvent.obtain(0, t, action, x, y, 0))
    }

    @Test fun liftingOffTheTopOfDeleteDeletesNothing() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "abc")
        val cx = key.width / 2f
        val cy = key.height / 2f
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(key, 60, MotionEvent.ACTION_MOVE, cx, cy - key.height - slop * 2f)
        event(key, 120, MotionEvent.ACTION_UP, cx, cy - key.height - slop * 2f)
        ShadowLooper.idleMainLooper()
        assertEquals("A press that left Delete upward must delete nothing", "abc", edit.text.toString())
    }

    @Test fun liftingOffTheRightEdgeOfDeleteDeletesNothing() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "abc")
        val slop = ViewConfiguration.get(ime).scaledTouchSlop.toFloat()
        val cy = key.height / 2f
        // Down near the right edge, then a small slip past it: within the old 32 dp tap reach, so the old
        // code still counted the lift as a tap and deleted; a letter key cancels here.
        val downX = key.width - 2f
        val offX = key.width + slop + 1f
        event(key, 0, MotionEvent.ACTION_DOWN, downX, cy)
        event(key, 60, MotionEvent.ACTION_MOVE, offX, cy)
        assertFalse("Leaving Delete must clear the press, as a letter key's does", key.isPressed)
        event(key, 120, MotionEvent.ACTION_UP, offX, cy)
        ShadowLooper.idleMainLooper()
        assertEquals("A press that left Delete sideways must delete nothing", "abc", edit.text.toString())
    }

    @Test fun driftingOffTheRightEdgeStopsTheHeldRepeat() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "abcdefgh")
        val slop = ViewConfiguration.get(ime).scaledTouchSlop.toFloat()
        val cx = key.width / 2f
        val cy = key.height / 2f
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        // Past DELETE_REPEAT_DELAY (400 ms) the held key has deleted once; stop short of the next repost.
        ShadowLooper.idleMainLooper(430, TimeUnit.MILLISECONDS)
        assertEquals("abcdefg", edit.text.toString())
        // Once repeating, only the lift or the cancel stopped the old repeat; leaving the key must too.
        event(key, 460, MotionEvent.ACTION_MOVE, key.width + slop * 2f, cy)
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS)
        event(key, 1060, MotionEvent.ACTION_UP, key.width + slop * 2f, cy)
        ShadowLooper.idleMainLooper()
        assertEquals("The repeat must stop when the finger leaves Delete", "abcdefg", edit.text.toString())
    }

    @Test fun driftingOffTheTopStopsTheHeldRepeat() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "abcdef")
        val cx = key.width / 2f
        val cy = key.height / 2f
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        // Past DELETE_REPEAT_DELAY (400 ms) the held key has deleted once; stop short of the next repost.
        ShadowLooper.idleMainLooper(430, TimeUnit.MILLISECONDS)
        assertEquals("abcde", edit.text.toString())
        // The finger drifts off the top: the repeat must stop, not keep deleting until the lift.
        event(key, 460, MotionEvent.ACTION_MOVE, cx, cy - key.height - slop * 2f)
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS)
        event(key, 1060, MotionEvent.ACTION_UP, cx, cy - key.height - slop * 2f)
        ShadowLooper.idleMainLooper()
        assertEquals("The repeat must stop when the finger leaves Delete", "abcde", edit.text.toString())
    }

    @Test fun theSlideLeftToDeleteWordsStillWorks() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "hello world")
        val density = key.resources.displayMetrics.density
        val cx = key.width / 2f
        val cy = key.height / 2f
        val leftX = cx - 80f * density
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(key, 40, MotionEvent.ACTION_MOVE, leftX, cy)
        event(key, 80, MotionEvent.ACTION_UP, leftX, cy)
        ShadowLooper.idleMainLooper()
        assertEquals("hello ", edit.text.toString())
    }

    @Test fun aSlideAlreadyRunningKeepsTheGestureWhenTheFingerDriftsUp() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "hello world")
        val density = key.resources.displayMetrics.density
        val cx = key.width / 2f
        val cy = key.height / 2f
        val leftX = cx - 80f * density
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(key, 40, MotionEvent.ACTION_MOVE, leftX, cy)
        // The slide has the gesture now; drifting up does not cancel the selection it made.
        event(key, 60, MotionEvent.ACTION_MOVE, leftX, cy - key.height - slop * 2f)
        event(key, 80, MotionEvent.ACTION_UP, leftX, cy - key.height - slop * 2f)
        ShadowLooper.idleMainLooper()
        assertEquals("hello ", edit.text.toString())
    }

    @Test fun aPlainPressStillDeletesOneCharacter() {
        val key = openField(InputType.TYPE_CLASS_TEXT, "abc")
        val cx = key.width / 2f
        val cy = key.height / 2f
        event(key, 0, MotionEvent.ACTION_DOWN, cx, cy)
        event(key, 80, MotionEvent.ACTION_UP, cx, cy)
        ShadowLooper.idleMainLooper()
        assertEquals("ab", edit.text.toString())
    }
}
