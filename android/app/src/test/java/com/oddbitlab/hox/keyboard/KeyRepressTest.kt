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

/** A finger that slides off a letter and comes back re-presses it, so lifting there types the
 * letter, as Gboard's and iOS's keys do. The drift is the report's: just past the keycap edge (touch
 * slop beyond it), a fraction of a key pitch, so the touch never becomes a swipe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyRepressTest {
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

    @Test fun slidingOffAndBackOnALetterTypesIt() {
        val key = letters.getValue('a')
        val cy = key.height / 2f
        // Down near the right edge, a drift of touch slop past it, and back: well under a key pitch.
        val insideX = key.width - 2f
        val outsideX = key.width + slop + 2f
        event(key, 0, MotionEvent.ACTION_DOWN, insideX, cy)
        assertTrue(key.isPressed)
        event(key, 40, MotionEvent.ACTION_MOVE, outsideX, cy)
        assertFalse("Sliding off the key must clear the press", key.isPressed)
        event(key, 80, MotionEvent.ACTION_MOVE, insideX, cy)
        assertTrue("Sliding back must press the key again", key.isPressed)
        event(key, 120, MotionEvent.ACTION_UP, insideX, cy)
        assertEquals("a", edit.text.toString())
    }

    @Test fun slidingOffAndLiftingOutsideTypesNothing() {
        val key = letters.getValue('a')
        val cy = key.height / 2f
        val insideX = key.width - 2f
        val outsideX = key.width + slop + 2f
        event(key, 0, MotionEvent.ACTION_DOWN, insideX, cy)
        event(key, 40, MotionEvent.ACTION_MOVE, outsideX, cy)
        event(key, 80, MotionEvent.ACTION_UP, outsideX, cy)
        assertEquals("", edit.text.toString())
    }

    @Test fun slidingOffTheTopAndBackTypesTheLetter() {
        val key = letters.getValue('e')
        val cx = key.width / 2f
        // Down near the top edge, a drift of touch slop above it, and back.
        val insideY = 2f
        val outsideY = -slop - 2f
        event(key, 0, MotionEvent.ACTION_DOWN, cx, insideY)
        event(key, 40, MotionEvent.ACTION_MOVE, cx, outsideY)
        assertFalse(key.isPressed)
        event(key, 80, MotionEvent.ACTION_MOVE, cx, insideY)
        assertTrue(key.isPressed)
        event(key, 120, MotionEvent.ACTION_UP, cx, insideY)
        assertEquals("e", edit.text.toString())
    }
}
