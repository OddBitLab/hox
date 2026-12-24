package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.view.KeyEvent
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** An up or down step of the held space bar leaves from where the finger had put the cursor. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackpadLineKeepsPlaceTest {
    private var ime: HexKeyboard? = null

    @After fun clean() { ime?.onDestroy() }

    @Test fun aLineStepKeepsTheSidewaysMoveJustMade() {
        val text = "abcdefgh\nabcdefgh"
        val service = Robolectric.buildService(HexKeyboard::class.java).create().get().also { ime = it }
        service.feedback.holdSpace = HoldSpace.Cursor
        val edit = EditText(service).apply { setText(text); setSelection(text.length) }
        var atUp = -1
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_UP)
                    atUp = Selection.getSelectionStart(edit.text)
                return true
            }
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"; fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            initialSelStart = text.length; initialSelEnd = text.length
        }
        fun set(name: String, value: Any) =
            InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(service, value)
        set("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        set("mStartedInputConnection", ic)
        set("mInputEditorInfo", info)
        set("mInputStarted", true)
        set("mDecorViewVisible", true)
        service.onStartInput(info, false)
        service.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(service) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        val space = KeyPlaneView::class.java.getDeclaredField("spaceKey").apply { isAccessible = true }.get(keys) as View
        val start = SystemClock.uptimeMillis()
        var x = space.width / 2f
        var y = space.height / 2f
        fun send(action: Int) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            space.dispatchTouchEvent(event)
            event.recycle()
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        }
        send(MotionEvent.ACTION_DOWN)
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        val step = KeyboardMetrics.CURSOR_STEP * service.resources.displayMetrics.density
        x -= 4.5f * step
        send(MotionEvent.ACTION_MOVE)
        assertEquals("four characters left", text.length - 4, Selection.getSelectionStart(edit.text))
        y -= 1.5f * SpaceGesture.LINE_STEPS * step
        send(MotionEvent.ACTION_MOVE)
        send(MotionEvent.ACTION_UP)
        assertEquals("cursor when the up arrow was sent", text.length - 4, atUp)
    }
}
