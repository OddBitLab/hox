package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Sliding left on Delete in a password field or emoji search (where word delete-slide
 * cannot run) must not stop the repeat or eat the press. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeleteSlideUnavailableTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: BaseInputConnection

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun openField(inputType: Int, initial: String): KeyPlaneView {
        edit.setText(initial)
        edit.setSelection(initial.length)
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
        // onStartInputView already parented the view to the IME window; move it to a shown activity
        // so View.post and postDelayed run instead of waiting in the attach run queue.
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
    }

    private fun deleteKeyOf(keys: KeyPlaneView): View =
        KeyPlaneView::class.java.getDeclaredField("deleteKey").apply { isAccessible = true }.get(keys) as View

    private fun slideLeft(deleteKey: View, holdMs: Long) {
        val density = deleteKey.resources.displayMetrics.density
        val startX = (deleteKey.width / 2f).coerceAtLeast(10f)
        val cy = (deleteKey.height / 2f).coerceAtLeast(10f)
        val leftX = startX - 80f * density

        deleteKey.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, startX, cy, 0))
        deleteKey.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_MOVE, leftX, cy, 0))
        // Idle in small steps so the repeat's own reposts (every DELETE_REPEAT_EVERY ms) also run.
        if (holdMs > 0) repeat((holdMs / 50).toInt()) { ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
        deleteKey.dispatchTouchEvent(MotionEvent.obtain(0, 40 + holdMs, MotionEvent.ACTION_UP, leftX, cy, 0))
        ShadowLooper.idleMainLooper()
    }

    @Test fun leftSlideOnDeleteInPasswordFieldDoesNotEatPressOrStopRepeat() {
        val keys = openField(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, "secret")
        val deleteKey = deleteKeyOf(keys)

        // Quick left slide and lift: must delete one character rather than eating the press.
        slideLeft(deleteKey, holdMs = 0)
        assertEquals("Quick left slide on Delete in password field must still delete a character",
            "secre", edit.text.toString())

        // Left slide and hold past DELETE_REPEAT_DELAY (400 ms): must keep repeating.
        slideLeft(deleteKey, holdMs = 550)
        assertTrue("Held left slide on Delete in password field must repeat (remaining: '${edit.text}')",
            edit.text.length <= 2)
    }

    @Test fun leftSlideOnDeleteInEmojiSearchDoesNotEatPressOrStopRepeat() {
        val keys = openField(InputType.TYPE_CLASS_TEXT, "hello")
        val query = EmojiQuery(changed = {}, done = {}).apply { type("laugh") }
        ime.engine.searchEmoji(query)
        val deleteKey = deleteKeyOf(keys)

        // Quick left slide and lift: must delete one character from the emoji search query.
        slideLeft(deleteKey, holdMs = 0)
        assertEquals("Quick left slide on Delete in emoji search must delete one character",
            "laug", query.text)

        // Left slide and hold: must keep repeating on the emoji search query.
        slideLeft(deleteKey, holdMs = 550)
        assertTrue("Held left slide on Delete in emoji search must repeat (remaining: '${query.text}')",
            query.text.length <= 1)
    }

    @Test fun normalFieldLeftSlideStillSelectsAndDeletesWord() {
        val keys = openField(InputType.TYPE_CLASS_TEXT, "hello world")
        val deleteKey = deleteKeyOf(keys)

        slideLeft(deleteKey, holdMs = 0)
        assertEquals("hello ", edit.text.toString())
    }
}
