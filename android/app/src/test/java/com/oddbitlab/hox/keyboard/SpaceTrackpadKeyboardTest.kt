package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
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

/** Touches on the held space bar, through to the arrow keys the field receives. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpaceTrackpadKeyboardTest {
    private var ime: HexKeyboard? = null

    @After fun clean() { ime?.onDestroy() }

    /** Holds the space bar, then moves up twice and down once; the arrow keys sent. */
    private fun arrows(type: Int): List<Int> {
        val service = Robolectric.buildService(HexKeyboard::class.java).create().get().also { ime = it }
        service.feedback.holdSpace = HoldSpace.Cursor
        val edit = EditText(service).apply { setText("one\ntwo\nsix"); setSelection(5) }
        val sent = ArrayList<Int>()
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) sent.add(event.keyCode)
                return true
            }
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = type
            initialSelStart = 5
            initialSelEnd = 5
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
        val x = space.width / 2f
        var y = space.height / 2f
        fun send(action: Int) {
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0)
            space.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
        // Each move is far more than one line, and far less than two.
        val line = SpaceGesture.LINE_STEPS * KeyboardMetrics.CURSOR_STEP * service.resources.displayMetrics.density
        for (rise in listOf(-1.5f, -1.5f, 2.5f)) {
            y += rise * line
            send(MotionEvent.ACTION_MOVE)
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        }
        send(MotionEvent.ACTION_UP)
        ShadowLooper.idleMainLooper()
        assertEquals("the hold types nothing", "one\ntwo\nsix", edit.text.toString())
        return sent
    }

    @Test fun upAndDownReachAFieldOfSeveralLines() {
        assertEquals(listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN),
            arrows(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE))
    }

    @Test fun aFieldOfOneLineGetsNone() {
        assertEquals(emptyList<Int>(), arrows(InputType.TYPE_CLASS_TEXT))
    }
}
