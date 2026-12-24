package com.oddbitlab.hox

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.oddbitlab.hox.keyboard.KeyCap
import com.oddbitlab.hox.keyboard.KeyboardLetters
import com.oddbitlab.hox.keyboard.KeyboardPreview
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The keyboard shown in setup is left-to-right like the keyboard itself, even under a right-to-left system
 * language: Q stays at the left edge, as on the real keys. It draws the layout it is given, whole. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "ldrtl-w412dp-h892dp-xxhdpi")
class RtlPreviewTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val typing = TypingPreferences(activity)

    private fun preview(layout: Spoken, width: Int = 1_092) = KeyboardPreview(activity, typing, layout, DictationLanguage.English).apply {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun caps(view: View): List<KeyCap> = if (view is KeyCap) listOf(view)
        else (view as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { caps(g.getChildAt(it)) } }.orEmpty()

    private fun KeyboardPreview.left(letter: String) = caps(this).single { it.label?.text?.toString() == letter }.left

    @Test fun thePreviewDoesNotMirrorUnderAnRtlSystem() {
        val board = preview(Spoken.English)
        assertTrue(board.left("Q") < board.left("P"))
        assertEquals(0, board.left("Q"))
    }

    @Test fun theFrenchPreviewKeepsAAtTheLeftEdge() {
        val board = preview(Spoken.French)
        assertEquals(0, board.left("A"))
        assertTrue(board.left("A") < board.left("P"))
    }

    @Test fun everyLetterOfTheLayoutIsDrawn() {
        for (layout in listOf(Spoken.English, Spoken.French, Spoken.German)) {
            val drawn = caps(preview(layout)).mapNotNull { it.label?.text?.toString()?.lowercase() }
            for (c in KeyboardLetters.rows(layout.layoutCode).joinToString("")) assertTrue("$layout $c", c.toString() in drawn)
        }
    }

    @Test fun theNumberRowShowsWhenItIsOn() {
        assertFalse(caps(preview(Spoken.English)).any { it.label?.text?.toString() == "7" })
        val plain = preview(Spoken.English).measuredHeight
        typing.numberRow = true
        assertTrue(caps(preview(Spoken.English)).any { it.label?.text?.toString() == "7" })
        assertTrue(preview(Spoken.English).measuredHeight > plain)
    }

    @Test fun itIsOnlyAPicture() {
        val board = preview(Spoken.English)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, board.importantForAccessibility)
        assertFalse(board.hasFocusable())
        assertFalse(board.dispatchTouchEvent(android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, 50f, 300f, 0)))
        assertFalse(caps(board).any { it.isPressed })
    }

    /** Drawn narrower than the screen it keeps the keyboard's own proportions. */
    @Test fun itShrinksInProportion() {
        val whole = preview(Spoken.English, width = 1_236)
        val small = preview(Spoken.English, width = 618)
        assertEquals(whole.measuredHeight / 2f, small.measuredHeight.toFloat(), 1f)
        assertTrue((whole.getChildAt(0) as ViewGroup).childCount == 5)
        assertTrue(whole.findText("Hox menu"))
    }

    private fun View.findText(text: String): Boolean = (this as? TextView)?.text?.toString() == text ||
        (this as? ViewGroup)?.let { g -> (0 until g.childCount).any { g.getChildAt(it).findText(text) } } == true
}
