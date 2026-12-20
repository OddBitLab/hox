package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.speech.Spoken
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

/** A finger that wobbles on a letter and lifts on (or within touch slop of) the key it started on
 * types that letter, for every letter in English and French, while real swipes of words that start and
 * end on the same key still type the word. The wobble here takes 260 ms and stays within 2.4 pitches,
 * the shape the measure separates from a real swipe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WobbleLetterTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var view: KeyboardView
    private lateinit var keys: KeyPlaneView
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

        view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView
        // onStartInputView already parented the view to the IME window; move it to a shown activity
        // so View.post and postDelayed run instead of waiting in the attach run queue.
        (view.parent as? ViewGroup)?.removeView(view)
        Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
        layoutView()
        assertTrue("swipes must be active", ime.engine.swipes)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    /** Measures and lays the view out and re-reads the keys, after the page changed under it. */
    private fun layoutView() {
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
    }

    private fun clear() {
        edit.setText("")
        edit.setSelection(0)
        ShadowLooper.idleMainLooper()
    }

    /** Out [pitches] to the right in 4 steps of 30 ms, back in 4, a last still MOVE at 260 ms so the
    * stroke's time spans 260 ms, and the lift at [liftDx] from the centre. */
    private fun wobble(letter: Char, pitches: Double, liftDx: Float = 0f) {
        val key = letters.getValue(letter)
        val cx = key.width / 2f
        val cy = key.height / 2f
        val pitch = grid.pitchX.toFloat()
        fun event(t: Long, action: Int, x: Float) =
            key.dispatchTouchEvent(MotionEvent.obtain(0, t, action, x, cy, 0))
        event(0, MotionEvent.ACTION_DOWN, cx)
        for (i in 1..4) event(30L * i, MotionEvent.ACTION_MOVE, cx + pitches.toFloat() * pitch * i / 4f)
        for (i in 3 downTo 0) event(30L * (8 - i), MotionEvent.ACTION_MOVE, cx + pitches.toFloat() * pitch * i / 4f)
        event(260, MotionEvent.ACTION_MOVE, cx)
        event(280, MotionEvent.ACTION_UP, cx + liftDx)
        ShadowLooper.idleMainLooper()
    }

    /** A real swipe through the word's key centres, [stepMs] a step, four steps a leg. */
    private fun swipe(word: String, stepMs: Long = 60L) {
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
                t += stepMs
                val f = step / 4f
                first.dispatchTouchEvent(MotionEvent.obtain(0, t, MotionEvent.ACTION_MOVE,
                    x0 + (x1 - x0) * f, y0 + (y1 - y0) * f, 0))
            }
        }
        t += stepMs
        first.dispatchTouchEvent(MotionEvent.obtain(0, t, MotionEvent.ACTION_UP, pts.last().first, pts.last().second, 0))
        ShadowLooper.idleMainLooper()
    }

    private fun showFrench() {
        // The layout switch the settings write: the typing listener reconfigures the engine, which pushes
        // the French page to the open keys at once (TypingSettingsApplyAtOnceTest's pattern).
        TypingModel.sharedAsset(ime.assets, "fr", ime.noBackupFilesDir)
        ime.feedback.layout = Spoken.French
        val prefs = ime.getSharedPreferences("typing", Context.MODE_PRIVATE)
        val listener = HexKeyboard::class.java.getDeclaredField("typingChanged").apply { isAccessible = true }
            .get(ime) as SharedPreferences.OnSharedPreferenceChangeListener
        listener.onSharedPreferenceChanged(prefs, "layout")
        ShadowLooper.idleMainLooper()
        layoutView()
        assertTrue("French swipes must be active", ime.engine.swipes)
    }

    @Test fun everyEnglishLetterTypesItsLetterOnAWobble() {
        for (c in "qwertyuiopasdfghjklzxcvbnm") {
            clear()
            wobble(c, 1.3)
            assertEquals("Wobble on '$c' must type '$c'", c.toString(), edit.text.toString())
        }
    }

    @Test fun everyFrenchLetterTypesItsLetterOnAWobble() {
        showFrench()
        for (c in "azertyuiopqsdfghjklmwxcvbn") {
            clear()
            wobble(c, 1.3)
            assertEquals("Wobble on '$c' must type '$c'", c.toString(), edit.text.toString())
        }
    }

    @Test fun aWobblePastTheOldReachStillTypesTheLetter() {
        // 2.4 pitches out and back: past the old 2.0-pitch reach, where the lift typed a stray word or nothing.
        for (c in charArrayOf('e', 'q', 'm', 't')) {
            clear()
            wobble(c, 2.4)
            assertEquals("Wobble of 2.4 pitches on '$c' must type '$c'", c.toString(), edit.text.toString())
        }
    }

    @Test fun aWobbleLiftingWithinTouchSlopOfTheKeyTypesTheLetter() {
        // The lift lands past the key's edge but inside touch slop: still the key it started on.
        val key = letters.getValue('e')
        val slop = ViewConfiguration.get(ime).scaledTouchSlop
        clear()
        wobble('e', 1.3, liftDx = key.width / 2f + slop / 2f)
        assertEquals("e", edit.text.toString())
    }

    @Test fun realSwipesStartingAndEndingOnTheSameKeyStillTypeTheWord() {
        for (word in listOf("that", "did", "dad")) {
            clear()
            swipe(word)
            assertEquals(word, edit.text.toString())
        }
        showFrench()
        for (word in listOf("tout", "ses", "elle")) {
            clear()
            swipe(word)
            assertEquals(word, edit.text.toString())
        }
    }

    @Test fun aQuickSwipeOfAnEverydayShortWordIsNotTakenForAWobble() {
        // Two legs of 4 steps at 35 ms: 280 ms and a small path, as a wobble's, but the word is an everyday one.
        showFrench()
        for (word in listOf("ses", "été")) {
            clear()
            swipe(word.replace('é', 'e'), stepMs = 35L)
            assertEquals(word, edit.text.toString())
        }
    }

    @Test fun aFastShortSwipeOfASameKeyWordStillTypesTheWord() {
        // 20 ms a step: quicker than the wobble measure's window, so the word guard decides, as before.
        clear()
        swipe("dad", stepMs = 20L)
        assertEquals("dad", edit.text.toString())
    }
}
