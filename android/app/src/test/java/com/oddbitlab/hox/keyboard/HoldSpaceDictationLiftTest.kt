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
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import org.junit.Assert.assertFalse
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** Settings › Hold the space bar › Dictate: the hold starts a dictation and takes the space bar out of the rollover;
 * lifting must still finish that dictation and clear the bar's press (it stayed drawn pressed and kept listening). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HoldSpaceDictationLiftTest {
    private lateinit var ime: HexKeyboard
    private lateinit var capture: MicCapture
    private lateinit var keys: KeyPlaneView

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
        keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        ShadowLooper.idleMainLooper()
        capture = HexKeyboard::class.java.getDeclaredField("capture").apply { isAccessible = true }.get(ime) as MicCapture
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        ShadowAudioRecord.clearSource()
    }

    private fun field(name: String): Any? = KeyPlaneView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(keys)

    private fun event(key: View, t: Long, action: Int, x: Float, y: Float) {
        key.dispatchTouchEvent(MotionEvent.obtain(0, t, action, x, y, 0))
        ShadowLooper.idleMainLooper()
    }

    @Test fun liftingAHeldSpaceThatDictatesFinishesItAndClearsThePress() {
        ime.feedback.holdSpace = HoldSpace.Dictation
        val space = field("spaceKey") as KeyCap
        val cx = space.width / 2f; val cy = space.height / 2f
        event(space, 0, MotionEvent.ACTION_DOWN, cx, cy)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() * 4L + 1000))
        assertTrue("the hold must start a dictation", field("talkingSpace") as Boolean)
        assertTrue(capture.phase == SpeechPhase.Opening || capture.phase == SpeechPhase.Listening)
        event(space, 5000, MotionEvent.ACTION_UP, cx, cy)
        assertFalse("the space bar must not stay drawn pressed", space.isPressed)
        assertFalse(field("talkingSpace") as Boolean)
        assertFalse("lifting must finish the dictation",
            capture.phase == SpeechPhase.Opening || capture.phase == SpeechPhase.Listening)
    }
}
