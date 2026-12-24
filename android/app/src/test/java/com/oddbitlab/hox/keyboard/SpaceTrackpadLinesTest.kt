package com.oddbitlab.hox.keyboard

import android.app.Activity
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The held space bar's up and down, in fields of several lines only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SpaceTrackpadLinesTest {
    private fun held(lines: Boolean) = SpaceGesture(start = 45f, step = 33f, stillSlop = 21f).apply {
        down(500f, 500f, 0); hold(lines)
    }

    @Test fun aClearMoveUpOrDownStepsOneLineEachTwoSteps() {
        val space = held(lines = true)
        assertEquals(0, space.move(505f, 440f, 600))
        assertEquals(0, space.takeLine())
        assertEquals(0, space.move(505f, 433f, 610))
        assertEquals(-1, space.takeLine())
        assertEquals(0, space.takeLine())
        space.move(508f, 367f, 620)
        assertEquals(-1, space.takeLine())
        space.move(508f, 440f, 630)
        assertEquals(1, space.takeLine())
    }

    @Test fun aDriftOfAStepAndAHalfStraightUpMovesNoLine() {
        for (rise in listOf(-49.5f, 49.5f)) {
            val space = held(lines = true)
            for (part in 1..10) {
                assertEquals(0, space.move(500f, 500f + rise * part / 10, 600L + part))
                assertEquals(0, space.takeLine())
            }
        }
    }

    @Test fun aSlantedSidewaysMoveStaysSideways() {
        // Flat, 30, 45 and 60 degrees, up and down, in small and in large movements.
        for (slope in listOf(0f, 0.57f, 1f, 1.73f, -0.57f, -1f, -1.73f)) for (by in listOf(3f, 20f, 70f)) {
            val space = held(lines = true)
            var x = 0f
            var characters = 0
            while (x < 200f) {
                x += by
                characters = space.move(500f + x, 500f + x * slope, 600)!!
                assertEquals("slope $slope by $by at $x", 0, space.takeLine())
            }
            assertEquals((x / 33f).toInt(), characters)
        }
    }

    @Test fun afterALineCharactersCountFromThere() {
        val space = held(lines = true)
        assertEquals(2, space.move(567f, 500f, 600))
        space.move(568f, 433f, 610)
        assertEquals(-1, space.takeLine())
        assertEquals(0, space.move(590f, 433f, 620))
        assertEquals(1, space.move(602f, 433f, 630))
    }

    @Test fun aFieldOfOneLineAndAPlainSlideHaveNoLines() {
        val single = held(lines = false)
        assertEquals(0, single.move(500f, 300f, 600))
        assertEquals(0, single.takeLine())
        assertEquals(2, single.move(567f, 300f, 610))
        val slide = SpaceGesture(start = 45f, step = 33f, stillSlop = 21f)
        slide.down(500f, 500f, 0)
        slide.move(500f, 300f, 300)
        assertEquals(0, slide.takeLine())
        // The press after a trackpad with lines forgets them.
        val again = held(lines = true)
        again.down(500f, 500f, 1000)
        again.move(500f, 300f, 1300)
        assertEquals(0, again.takeLine())
    }

    @Test fun onlyAReadableTextFieldOfSeveralLinesHasLines() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        fun lines(type: Int): Boolean {
            ime.onStartInput(EditorInfo().apply { packageName = "com.example.notes"; inputType = type }, false)
            ime.onStartInputView(EditorInfo().apply { packageName = "com.example.notes"; inputType = type }, false)
            return ime.engine.cursorLines
        }
        val text = InputType.TYPE_CLASS_TEXT
        val multi = InputType.TYPE_TEXT_FLAG_MULTI_LINE
        assertEquals(true, lines(text or multi))
        assertEquals(true, lines(text or multi or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES))
        assertEquals(false, lines(text))
        assertEquals(false, lines(text or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE))
        assertEquals(false, lines(text or multi or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertEquals(false, lines(InputType.TYPE_CLASS_NUMBER))
        assertEquals(false, lines(InputType.TYPE_NULL))
    }

    /** A real multi-line field between two others, driven as the keyboard drives it. */
    private class Field(text: String, cursor: Int) : KeyboardTextTarget {
        val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().visible().get()
        val above = EditText(activity)
        val edit = EditText(activity)
        val below = EditText(activity)
        val sent = ArrayList<Int>()
        val left = ArrayList<Int>()

        init {
            edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            for (view in listOf(above, edit, below)) column.addView(view, LinearLayout.LayoutParams(1000, -2))
            activity.setContentView(column)
            edit.setText(text)
            ShadowLooper.idleMainLooper()
            edit.requestFocus(); edit.setSelection(cursor)
            ShadowLooper.idleMainLooper()
            assertTrue("the field starts with the focus", edit.isFocused)
        }

        val cursor get() = edit.selectionStart
        override val connected = true
        override fun before(length: Int) = edit.text.substring(maxOf(0, edit.selectionStart - length), edit.selectionStart)
        override fun after(length: Int) =
            edit.text.substring(edit.selectionEnd, minOf(edit.length(), edit.selectionEnd + length))
        override fun selected(): String? = null
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String) = false
        override fun deleteBefore(length: Int) = false
        override fun deleteCodePointsBefore(count: Int) = false
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean { edit.setSelection(start, end); return true }
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {
            sent.add(code)
            if (!press(code)) left.add(code)
        }
        /** Whether the field took the arrow key; one it leaves unhandled moves the focus to another view. */
        fun press(code: Int): Boolean {
            val handled = edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            edit.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            ShadowLooper.idleMainLooper()
            return handled
        }
    }

    private fun Field.slide(lines: Boolean = true, readable: Boolean = true) =
        CursorSlide(this, cursor, cursor, readable, lines)

    @Test fun upAndDownMoveALineAndNeverLeaveTheField() {
        val field = Field("one\ntwo\nsix", 5)
        val slide = field.slide()
        assertTrue(slide.moveLine(-1))
        assertTrue("on the first line", field.cursor in 0..3)
        repeat(4) { slide.moveLine(-1) }
        assertEquals(0, field.cursor)
        assertEquals(emptyList<Int>(), field.left)
        repeat(6) { slide.moveLine(1) }
        assertEquals(field.edit.length(), field.cursor)
        assertEquals(emptyList<Int>(), field.left)
    }

    @Test fun anArrowPastAnEndWouldLeaveTheField() {
        // What the checks before each arrow key are there for.
        assertEquals(false, Field("one\ntwo", 0).press(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(false, Field("one\ntwo", 7).press(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(false, Field("one\ntwo", 0).press(KeyEvent.KEYCODE_DPAD_LEFT))
    }

    @Test fun sidewaysAfterALineGoesOnFromTheNewLineAndStopsAtTheEnds() {
        val field = Field("one\ntwo", 5)
        val slide = field.slide()
        slide.moveLine(-1)
        val there = field.cursor
        assertTrue(slide.moveTo(1))
        assertEquals(there + 1, field.cursor)
        slide.moveTo(-20)
        assertEquals(0, field.cursor)
        slide.moveTo(40)
        assertEquals(field.edit.length(), field.cursor)
        assertEquals(emptyList<Int>(), field.left)
    }

    @Test fun rightToLeftTextMovesByLineButNotSidewaysAfterIt() {
        for (word in listOf("\u05E9\u05DC\u05D5\u05DD", "\u0633\u0644\u0627\u0645")) {
            val field = Field("$word\n$word", 7)
            val slide = field.slide()
            assertTrue(slide.moveLine(-1))
            val sent = field.sent.size
            assertEquals(false, slide.moveTo(2))
            assertEquals(false, slide.moveTo(-2))
            assertEquals(sent, field.sent.size)
        }
    }

    @Test fun aFieldOfOneLineOrOfUnreadTextGetsNoUpOrDown() {
        for ((lines, readable) in listOf(false to true, true to false)) {
            val field = Field("one\ntwo", 5)
            val slide = field.slide(lines, readable)
            assertEquals(false, slide.moveLine(-1))
            assertEquals(false, slide.moveLine(1))
            assertEquals(emptyList<Int>(), field.sent)
        }
    }
}
