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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** An app that rewrites its box during a delete slide ends the slide: its words are no longer where they were. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeleteSlideRestartTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var delete: View

    private fun <T> get(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }
    private fun ims(name: String, value: Any?) =
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)

    private fun start(restarting: Boolean) {
        val info = EditorInfo().apply {
            packageName = "com.example.notes"; fieldId = 1; inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = edit.selectionStart; initialSelEnd = edit.selectionEnd
        }
        ims("mInputEditorInfo", info)
        ime.onStartInput(info, restarting); ime.onStartInputView(info, restarting)
        ShadowLooper.idleMainLooper()
    }

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.deleteWords = false
        edit = EditText(ime)
        edit.setText("hello big world"); edit.setSelection(15)
        val ic = object : BaseInputConnection(edit, true) { override fun getEditable(): Editable = edit.text }
        ims("mInputBinding", InputBinding(ic, Binder(), 0, 0)); ims("mStartedInputConnection", ic)
        ims("mInputStarted", true); ims("mDecorViewVisible", true)
        start(restarting = false)
        val view = get<KeyboardView>(ime, "view")
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        delete = get(get<KeyPlaneView>(view, "keys"), "deleteKey")
    }
    @After fun tearDown() { runCatching { ime.onDestroy() } }

    private fun touch(t: Long, action: Int, left: Float = 0f) {
        val x = delete.width / 2f - left * delete.resources.displayMetrics.density
        delete.dispatchTouchEvent(MotionEvent.obtain(0, t, action, x, delete.height / 2f, 0))
        ShadowLooper.idleMainLooper()
    }
    /** Returns the text the slide would leave. */
    private fun slide(): String {
        touch(0, MotionEvent.ACTION_DOWN)
        touch(40, MotionEvent.ACTION_MOVE, 80f)
        assertTrue(edit.selectionStart < 15 && edit.selectionEnd == 15)
        ime.onUpdateSelection(15, 15, edit.selectionStart, edit.selectionEnd, -1, -1)
        return edit.text.substring(0, edit.selectionStart)
    }

    @Test fun aRewrittenBoxKeepsItsTextAndCursor() {
        slide()
        edit.setText("a new draft from the app"); edit.setSelection(24); start(restarting = true)
        touch(80, MotionEvent.ACTION_MOVE, 40f)
        touch(120, MotionEvent.ACTION_UP, 40f)
        assertEquals("a new draft from the app", edit.text.toString())
        assertEquals(24, edit.selectionStart)
        assertEquals(24, edit.selectionEnd)
        assertFalse(delete.isPressed)
    }

    @Test fun aRestartThatChangesNothingKeepsTheSlide() {
        val left = slide()
        start(restarting = true)
        touch(80, MotionEvent.ACTION_UP, 80f)
        assertEquals(left, edit.text.toString())
    }

    @Test fun theNextDeleteWorksAgain() {
        slide()
        edit.setText("abc"); edit.setSelection(3); start(restarting = true)
        touch(80, MotionEvent.ACTION_UP, 80f)
        assertEquals("abc", edit.text.toString())
        touch(200, MotionEvent.ACTION_DOWN)
        touch(260, MotionEvent.ACTION_UP)
        assertEquals("ab", edit.text.toString())
    }
}
