package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import java.util.concurrent.TimeUnit
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** The two wrong TalkBack labels — a stale "Transcribing" announced over a new
 * recording, and the =< page's back key announced as "More symbols" although it returns to ?123. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TalkBackLabelsTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var view: KeyboardView

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.autoCapitalize = false
        edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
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
        view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        ShadowLooper.idleMainLooper()
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun keys(): KeyPlaneView =
        KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView

    private fun scopeDescription(): String? {
        val strip = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(view) as StripView
        val scope = StripView::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(strip) as View
        return scope.contentDescription?.toString()
    }

    @Test fun aNewRecordingIsNotAnnouncedAsTranscribing() {
        val recording = ime.getString(R.string.keyboard_recording)
        val transcribing = ime.getString(R.string.keyboard_transcribing)
        // Listening, then ✓ (Transcribing), then a new dictation within the 200 ms announcement delay.
        view.status(SpeechPhase.Listening, "hint")
        ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        view.status(SpeechPhase.Transcribing, "hint")
        ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        view.status(SpeechPhase.Listening, "hint")
        // At 260 ms the stale "Transcribing" announcement (scheduled for 250 ms) has fired; the new
        // recording's own announcement is due at 300 ms.
        ShadowLooper.idleMainLooper(160, TimeUnit.MILLISECONDS)
        assertEquals("A new recording must not be announced with the old phase's word",
            recording, scopeDescription())
        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
        assertEquals(recording, scopeDescription())
    }

    @Test fun theSymbolPageBackKeyIsNamedForWhereItGoes() {
        val keys = keys()
        val rows = KeyPlaneView::class.java.getDeclaredField("rows").apply { isAccessible = true }.get(keys) as ViewGroup

        // ?123 page: the row-3 key shows =< and goes forward, to more symbols.
        ime.engine.mode()
        ShadowLooper.idleMainLooper()
        var switch = (rows.getChildAt(2) as ViewGroup).getChildAt(0)
        assertEquals(ime.getString(R.string.keyboard_more_symbols), switch.contentDescription?.toString())

        // =< page: the same key shows ?123 and goes back — it must not be announced as "More symbols".
        ime.engine.moreSymbols()
        ShadowLooper.idleMainLooper()
        switch = (rows.getChildAt(2) as ViewGroup).getChildAt(0)
        assertEquals(ime.getString(R.string.keyboard_numbers), switch.contentDescription?.toString())
    }
}
