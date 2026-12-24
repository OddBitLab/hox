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
import com.oddbitlab.hox.typing.TypingModel
import java.util.concurrent.TimeUnit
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

/** An app that rewrites its field while you type restarts the keyboard in the same box: the page, caps lock and the keys
 * under the fingers go on. Another box starts afresh, and a password box always. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SameBoxRestartTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var keys: KeyPlaneView

    private fun <T> get(owner: Any, name: String): T {
        @Suppress("UNCHECKED_CAST")
        return owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner) as T
    }
    private fun ims(name: String, value: Any?) =
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)

    private fun start(restarting: Boolean, id: Int = 1, type: Int = InputType.TYPE_CLASS_TEXT, app: String = "com.example.notes") {
        val info = EditorInfo().apply {
            packageName = app; fieldId = id; inputType = type
            initialSelStart = edit.selectionStart; initialSelEnd = edit.selectionEnd
        }
        ims("mInputEditorInfo", info)
        ime.onStartInput(info, restarting); ime.onStartInputView(info, restarting)
        ShadowLooper.idleMainLooper()
    }
    /** As TextView.setText does: the text anew, a cursor Hox has not heard of, and a restart. */
    private fun rewrite(text: String = edit.text.toString() + " ") { edit.setText(text); edit.setSelection(text.length); start(restarting = true) }

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.autoCapitalize = false; ime.feedback.deleteWords = false
        TypingModel.sharedAsset(ime.assets, "en", ime.noBackupFilesDir)
        edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) { override fun getEditable(): Editable = edit.text }
        ims("mInputBinding", InputBinding(ic, Binder(), 0, 0)); ims("mStartedInputConnection", ic)
        ims("mInputStarted", true); ims("mDecorViewVisible", true)
        start(restarting = false)
        val view = get<KeyboardView>(ime, "view")
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        keys = get(view, "keys")
        ShadowLooper.idleMainLooper()
    }
    @After fun tearDown() { runCatching { ime.onDestroy() } }

    private fun letter(c: Char) = get<Map<Char, KeyCap>>(keys, "letters").getValue(c)
    private fun touch(key: View, t: Long, action: Int) {
        key.dispatchTouchEvent(MotionEvent.obtain(0, t, action, key.width / 2f, key.height / 2f, 0))
        ShadowLooper.idleMainLooper()
    }
    private val page get() = get<KeyboardPage>(keys, "current")

    @Test fun aHeldLetterIsTypedAfterARestartOfItsBox() {
        val a = letter('a')
        touch(a, 0, MotionEvent.ACTION_DOWN)
        rewrite("x ")
        touch(a, 60, MotionEvent.ACTION_UP)
        assertEquals("x a", edit.text.toString())
        assertFalse(a.isPressed)
        val b = letter('b')
        touch(b, 0, MotionEvent.ACTION_DOWN)
        start(restarting = true, id = 2)
        touch(b, 60, MotionEvent.ACTION_UP)
        assertEquals("another box: the key is let go", "x a", edit.text.toString())
    }

    @Test fun heldDeleteGoesOnThroughRestarts() {
        edit.setText("abcdefgh"); edit.setSelection(8); start(restarting = true)
        val delete = get<View>(keys, "deleteKey")
        delete.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, delete.width / 2f, delete.height / 2f, 0))
        ShadowLooper.idleMainLooper(430, TimeUnit.MILLISECONDS)
        val first = edit.text.length
        assertTrue(first < 8)
        rewrite(edit.text.toString())
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertTrue("${edit.text}", edit.text.length < first)
        delete.dispatchTouchEvent(MotionEvent.obtain(0, 900, MotionEvent.ACTION_UP, delete.width / 2f, delete.height / 2f, 0))
        val left = edit.text.length
        ShadowLooper.idleMainLooper(600, TimeUnit.MILLISECONDS)
        assertEquals("the lift ends it", left, edit.text.length)
    }

    @Test fun thePageAndCapsLockStayInTheirBoxOnly() {
        ime.engine.mode(); ime.engine.moreSymbols()
        rewrite()
        assertTrue(page.symbols && page.more)
        ime.engine.mode()
        ime.engine.shiftDown(); ime.engine.shiftUp(); ime.engine.shiftDown(); ime.engine.shiftUp()
        assertTrue(page.locked)
        rewrite()
        assertTrue(page.locked)
        start(restarting = true, id = 2)
        assertFalse(page.locked)
        ime.engine.mode()
        start(restarting = true, id = 3)
        assertFalse(page.symbols)
        ime.engine.mode()
        start(restarting = false, id = 3)
        assertFalse("the box opened again", page.symbols)
        ime.engine.mode()
        start(restarting = true, id = 3, app = "com.example.other")
        assertFalse(page.symbols)
    }

    @Test fun aPasswordOrWebBoxInheritsNothing() {
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ime.engine.mode()
        start(restarting = true, type = password)
        assertFalse(page.symbols)
        ime.engine.mode()
        start(restarting = true, type = password)
        assertFalse(page.symbols)
        start(restarting = false, id = 0); ime.engine.mode()
        start(restarting = true, id = 0)
        assertFalse(page.symbols)
    }
}
