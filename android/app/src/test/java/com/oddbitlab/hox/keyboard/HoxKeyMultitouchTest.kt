package com.oddbitlab.hox.keyboard

import android.Manifest
import android.app.Activity
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import java.util.concurrent.TimeUnit
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** The Hox dictation key must track pointer IDs so a second finger cannot leave a hold
 * armed after the first finger lifted, and lifting the holding finger finishes the recording. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HoxKeyMultitouchTest {
    private lateinit var ime: HexKeyboard
    private lateinit var hexKey: View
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
        val ic = BaseInputConnection(edit, true)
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
        // onStartInputView already parented the view to the IME window; move it to a shown activity
        // so View.post and postDelayed run instead of waiting in the attach run queue.
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val strip = KeyboardView::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(view) as StripView
        hexKey = StripView::class.java.getDeclaredField("hexKey").apply { isAccessible = true }.get(strip) as View
        capture = HexKeyboard::class.java.getDeclaredField("capture").apply { isAccessible = true }.get(ime) as MicCapture
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        ShadowAudioRecord.clearSource()
    }

    private fun pointerEvent(downTime: Long, eventTime: Long, action: Int, ids: IntArray, xs: FloatArray, ys: FloatArray): MotionEvent {
        val props = Array(ids.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = ids[i]
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coords = Array(ids.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = xs[i]
                y = ys[i]
                pressure = 1f
                size = 1f
            }
        }
        return MotionEvent.obtain(downTime, eventTime, action, ids.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    @Test fun secondFingerDoesNotStartHoldRecordingAfterFirstFingerLeft() {
        val cx = (hexKey.width / 2f).coerceAtLeast(10f)
        val cy = (hexKey.height / 2f).coerceAtLeast(10f)

        // Finger 0 goes down (arms the 350 ms hold), Finger 1 goes down, Finger 0 lifts at 100 ms.
        hexKey.dispatchTouchEvent(pointerEvent(0, 0, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy)))
        hexKey.dispatchTouchEvent(pointerEvent(0, 50,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(cx, cx + 2f), floatArrayOf(cy, cy)))
        hexKey.dispatchTouchEvent(pointerEvent(0, 100,
            MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(cx, cx + 2f), floatArrayOf(cy, cy)))

        // Wait past the 350 ms hold delay while only finger 1 remains.
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)

        assertEquals("A recording must not start after the first finger left", SpeechPhase.Idle, capture.phase)
        assertFalse("Key must not stay pressed after the first finger left", hexKey.isPressed)

        hexKey.dispatchTouchEvent(pointerEvent(0, 500, MotionEvent.ACTION_UP, intArrayOf(1), floatArrayOf(cx + 2f), floatArrayOf(cy)))
        ShadowLooper.idleMainLooper()
        assertEquals(SpeechPhase.Idle, capture.phase)
    }

    @Test fun liftingHoldingFingerFinishesRecordingWhileSecondFingerRemains() {
        val cx = (hexKey.width / 2f).coerceAtLeast(10f)
        val cy = (hexKey.height / 2f).coerceAtLeast(10f)

        // Finger 0 holds for 400 ms -> push-to-talk recording starts.
        hexKey.dispatchTouchEvent(pointerEvent(0, 0, MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(cx), floatArrayOf(cy)))
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
        assertTrue("Hold should have started recording",
            capture.phase == SpeechPhase.Opening || capture.phase == SpeechPhase.Listening)

        // Finger 1 brushes the key, then Finger 0 lifts: recording must finish right away.
        hexKey.dispatchTouchEvent(pointerEvent(0, 450,
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(cx, cx + 2f), floatArrayOf(cy, cy)))
        hexKey.dispatchTouchEvent(pointerEvent(0, 500,
            MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            intArrayOf(0, 1), floatArrayOf(cx, cx + 2f), floatArrayOf(cy, cy)))
        ShadowLooper.idleMainLooper()

        assertFalse("Key must clear pressed state when the holding finger lifts", hexKey.isPressed)
        assertEquals("Recording must finish when the holding finger lifts", SpeechPhase.Transcribing, capture.phase)
    }
}
