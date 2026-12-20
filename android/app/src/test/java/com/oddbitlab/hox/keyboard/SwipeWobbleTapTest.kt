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
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.TypingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A wobble between 1.0 and 1.6 key widths, and one a little beyond that comes back to its
 * key, must still type the letter; real swipes of words that start and end on the same letter stay words. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeWobbleTapTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var keys: KeyPlaneView
    /** The key positions as laid out now: the activity lays the keyboard out again after [setUp] measured it. */
    private val grid: KeyGrid get() = KeyPlaneView::class.java.getDeclaredMethod("geometry").apply { isAccessible = true }.invoke(keys) as KeyGrid
    private lateinit var letters: Map<Char, KeyCap>

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.swipe = true
        ime.feedback.autoCapitalize = false
        TypingModel.sharedAsset(ime.assets, "en", ime.noBackupFilesDir)
        edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
            initialSelStart = 0
            initialSelEnd = 0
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
        keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view) as KeyPlaneView
        ShadowLooper.idleMainLooper()
        @Suppress("UNCHECKED_CAST")
        letters = KeyPlaneView::class.java.getDeclaredField("letters").apply { isAccessible = true }.get(keys) as Map<Char, KeyCap>
        assertNotNull(grid)
        assertTrue("swipes must be active", ime.engine.swipes)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    /** Wobbles from [letter]'s centre right by [pitches] key widths and returns to [letter]'s centre before lifting. */
    private fun wobble(letter: Char, pitches: Double) {
        val key = letters.getValue(letter)
        val cx = key.width / 2f
        val cy = key.height / 2f
        val outX = (cx + pitches * grid.pitchX).toFloat()
        key.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, cx, cy, 0))
        key.dispatchTouchEvent(MotionEvent.obtain(0, 30, MotionEvent.ACTION_MOVE, (cx + outX) / 2f, cy, 0))
        key.dispatchTouchEvent(MotionEvent.obtain(0, 60, MotionEvent.ACTION_MOVE, outX, cy, 0))
        key.dispatchTouchEvent(MotionEvent.obtain(0, 90, MotionEvent.ACTION_MOVE, (cx + outX) / 2f, cy, 0))
        key.dispatchTouchEvent(MotionEvent.obtain(0, 120, MotionEvent.ACTION_MOVE, cx, cy, 0))
        key.dispatchTouchEvent(MotionEvent.obtain(0, 140, MotionEvent.ACTION_UP, cx, cy, 0))
        ShadowLooper.idleMainLooper()
    }

    private fun swipePath(word: String) {
        val first = letters.getValue(word.first())
        val firstRow = first.parent as View
        fun inKey(c: Char): Pair<Float, Float> {
            val pt = grid.centres.getValue(c)
            return (pt.x - first.left).toFloat() to (pt.y - firstRow.top).toFloat()
        }
        val pts = word.map(::inKey)
        var t = 0L
        first.dispatchTouchEvent(MotionEvent.obtain(0, t, MotionEvent.ACTION_DOWN, pts[0].first, pts[0].second, 0))
        for (i in 1 until pts.size) {
            val (x0, y0) = pts[i - 1]
            val (x1, y1) = pts[i]
            for (step in 1..4) {
                t += 20
                val f = step / 4f
                first.dispatchTouchEvent(MotionEvent.obtain(0, t, MotionEvent.ACTION_MOVE,
                    x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, 0))
            }
        }
        t += 20
        first.dispatchTouchEvent(MotionEvent.obtain(0, t, MotionEvent.ACTION_UP, pts.last().first, pts.last().second, 0))
        ShadowLooper.idleMainLooper()
    }

    @Test fun wobbleBetween1And1Point6PitchesTypesTheLetter() {
        wobble('a', 1.3)
        assertEquals("a", edit.text.toString())
    }

    @Test fun wobbleSlightlyBeyond1Point6PitchesReturningToKeyStillTypesTheLetter() {
        // Past the old 1.6-pitch reach the lift used to type nothing or a stray word. Now the lift on the
        // origin key types its letter — unless the path genuinely reads as a word that starts and ends on
        // that key, which the startsAndEnds guard has always let through ("lol" on l).
        wobble('a', 1.8)
        val typed = edit.text.toString()
        assertTrue("Wobble of 1.8 pitches back to 'a' must type 'a' or a word starting and ending on 'a' (was '$typed')",
            typed == "a" || typed.length > 1 && typed.first() == 'a' && typed.last() == 'a')

        // 'q' has no word that starts and ends on it, so this wobble must type the letter itself: before the
        // fix the dead zone typed nothing (or a stray word) here.
        edit.setText("")
        edit.setSelection(0)
        wobble('q', 1.8)
        assertEquals("Wobble of 1.8 pitches back to 'q' must type 'q'", "q", edit.text.toString())
    }

    @Test fun realSwipeStartingAndEndingOnSameKeyStillTypesWord() {
        swipePath("dad")
        assertEquals("dad", edit.text.toString())
    }

    /** A real swipe whose lift misses its last key and lands on the key it began on stays a word, never one letter. */
    @Test fun longSwipeThatLiftsOnItsFirstKeyByMistakeIsStillAWord() {
        val t = letters.getValue('t')
        val row = t.parent as View
        fun at(c: Char) = grid.centres.getValue(c).let { (it.x - t.left).toFloat() to (it.y - row.top).toFloat() }
        for (word in listOf("tour", "tiger", "tower", "timer")) {
            edit.setText(""); edit.setSelection(0)
            val points = word.dropLast(1).map(::at) + (t.width * 0.08f to t.height / 2f)
            var time = 0L
            t.dispatchTouchEvent(MotionEvent.obtain(0, time, MotionEvent.ACTION_DOWN, points[0].first, points[0].second, 0))
            for (i in 1 until points.size) for (step in 1..4) {
                time += 20
                val f = step / 4f
                t.dispatchTouchEvent(MotionEvent.obtain(0, time, MotionEvent.ACTION_MOVE,
                    points[i - 1].first + (points[i].first - points[i - 1].first) * f,
                    points[i - 1].second + (points[i].second - points[i - 1].second) * f, 0))
            }
            t.dispatchTouchEvent(MotionEvent.obtain(0, time + 20, MotionEvent.ACTION_UP, points.last().first, points.last().second, 0))
            ShadowLooper.idleMainLooper()
            val typed = edit.text.toString()
            println("swipe $word -> $typed")
            assertTrue("$word became '$typed'", typed.length > 1 && typed.startsWith("t"))
        }
    }
}
