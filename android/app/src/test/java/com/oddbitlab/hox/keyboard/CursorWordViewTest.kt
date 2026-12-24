package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TypingModel
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The keyboard as built: the word the cursor rests on is read on the keys it draws, after the pause and only then. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CursorWordViewTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var view: KeyboardView
    private var strip: List<String> = emptyList()

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        TypingModel.sharedAsset(ime.assets, "en", ime.noBackupFilesDir)
        edit = EditText(ime).apply { setText("teh yoyr recieve it"); setSelection(0) }
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
            // As an app's field does: it moves the cursor and reports it.
            override fun setSelection(start: Int, end: Int): Boolean { moveTo(start); return true }
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"; fieldId = 1; inputType = InputType.TYPE_CLASS_TEXT; initialSelStart = 0; initialSelEnd = 0
        }
        fun set(name: String, value: Any) = InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
        set("mInputBinding", InputBinding(ic, Binder(), 0, 0)); set("mStartedInputConnection", ic); set("mInputEditorInfo", info)
        set("mInputStarted", true); set("mDecorViewVisible", true)
        ime.onStartInput(info, false); ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        ShadowLooper.idleMainLooper()
        val real = view
        ime.engine.surface = object : KeyboardSurface by real {
            override fun shown(slots: List<Suggestion?>) { strip = slots.filterNotNull().map { it.text }; real.shown(slots) }
            override fun suggestions(slots: List<Suggestion>) = shown(Suggestion.place(slots))
        }
    }

    @After fun tearDown() { runCatching { ime.onDestroy() } }

    private fun moveTo(at: Int) {
        val from = edit.selectionStart
        edit.setSelection(at)
        ime.engine.updateSelection(from, from, at, at)
    }

    @Test fun onlyTheWordTheCursorRestsOnIsRead() {
        for (at in listOf(3, 8, 16)) {
            moveTo(at)
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
            assertTrue("$strip", strip.isEmpty())
        }
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertEquals(listOf("recieve", "receive"), strip.take(2))
        ime.engine.pickSuggestion("receive")
        assertEquals("teh yoyr receive it", edit.text.toString())
    }

    @Test fun insideAWordThePickReplacesBothSidesInTheRealField() {
        moveTo(12)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertEquals(listOf("recieve", "receive"), strip.take(2))
        ime.engine.pickSuggestion("receive")
        assertEquals("teh yoyr receive it", edit.text.toString())
        assertEquals(16, edit.selectionStart)
    }

    @Test fun aSpaceSlideThatEndsInsideAWordOffersForIt() {
        moveTo(edit.text.length)
        ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
        val keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        val space = KeyPlaneView::class.java.getDeclaredField("spaceKey").apply { isAccessible = true }.get(keys) as View
        val start = SystemClock.uptimeMillis()
        var x = space.width / 2f
        fun send(action: Int) = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, space.height / 2f, 0).let {
            space.dispatchTouchEvent(it); it.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)
        var moves = 0
        while (edit.selectionStart > 12 && moves++ < 200) {
            x -= 4f; send(MotionEvent.ACTION_MOVE)
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
        }
        send(MotionEvent.ACTION_UP)
        assertEquals(12, edit.selectionStart)
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertEquals(listOf("recieve", "receive"), strip.take(2))
        assertEquals("teh yoyr recieve it", edit.text.toString())
    }

    @Test fun theLetterPageAloneHasLetterKeys() {
        assertNotNull(view.letterGrid)
        ime.engine.mode()
        assertNull(view.letterGrid)
        ime.engine.mode()
    }
}
