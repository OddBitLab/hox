package com.oddbitlab.hox.keyboard

import android.Manifest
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
import android.view.inputmethod.InputMethodSubtype
import android.widget.EditText
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper

/** Switching the keyboard subtype (or the voice-only lab) while a dictation is going on must not
 * cancel it silently: like the bar's own key, the dictation finishes so what was said still goes in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubtypeDictationTest {
    private lateinit var ime: HexKeyboard
    private lateinit var capture: MicCapture

    @Before fun setUp() {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(20)
                    return size
                }
            }
        }
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val edit = EditText(ime)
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
        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        capture = HexKeyboard::class.java.getDeclaredField("capture").apply { isAccessible = true }.get(ime) as MicCapture
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        ShadowAudioRecord.clearSource()
    }

    private fun setPrivate(name: String, value: Any?) {
        HexKeyboard::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun modeChanged() {
        HexKeyboard::class.java.getDeclaredMethod(
            "modeChanged", InputMethodSubtype::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }.invoke(ime, null, false)
    }

    @Test fun aModeSwitchUnderADictationFinishesItInsteadOfCancelling() {
        // The menu's Voice only is what makes the mode actually change here: the keys collapse to the bar.
        ime.feedback.voiceBarFromMenu = true
        assertTrue("A dictation must start", ime.beginSpeech())
        assertTrue(capture.phase == SpeechPhase.Opening || capture.phase == SpeechPhase.Listening)
        setPrivate("collapsed", true)

        modeChanged()

        assertEquals("A mode switch must finish the dictation, not cancel it",
            SpeechPhase.Transcribing, capture.phase)
    }

    @Test fun aModeSwitchWithNoDictationKeepsTheOldBehaviour() {
        ime.feedback.voiceBarFromMenu = true
        setPrivate("collapsed", true)
        assertEquals(SpeechPhase.Idle, capture.phase)

        modeChanged()
        ShadowLooper.idleMainLooper()

        assertEquals(SpeechPhase.Idle, capture.phase)
    }
}
