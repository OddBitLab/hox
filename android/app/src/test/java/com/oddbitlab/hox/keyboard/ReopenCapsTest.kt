package com.oddbitlab.hox.keyboard

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Chrome keeps a web input focused while the keyboard is only hidden. Showing it again starts the input view
 * without starting input again, so the field's already decided shift state must still be there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReopenCapsTest {
    private class Editor(initial: String = "", cursor: Int = initial.length) : KeyboardTextTarget {
        val text = StringBuilder(initial)
        var start = cursor
        var end = cursor
        var capsReads = 0
        override val connected = true

        override fun before(length: Int) = text.substring(0, start).takeLast(length)
        override fun after(length: Int) = text.substring(end, minOf(text.length, end + length))
        override fun selected() = if (start == end) null else text.substring(minOf(start, end), maxOf(start, end))
        override fun capsMode(mask: Int): Int {
            capsReads++
            val before = before(64)
            return if (before.isEmpty() || before.endsWith(". ") || before.endsWith("\n")) mask else 0
        }
        override fun commit(text: String) = false
        override fun deleteBefore(length: Int) = false
        override fun deleteCodePointsBefore(count: Int) = false
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int) = false
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {}
    }

    private class Harness(
        val editor: Editor = Editor(),
        private val inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
    ) {
        val engine = KeyboardEngine(
            target = editor,
            feedback = TypingPreferences(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("reopen-caps", 0))
                .apply { localCurrency = false },
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { SpatialDecoder(model) },
            clock = { 1_000L },
            main = null,
        ).also {
            it.surface = object : KeyboardSurface {
                override fun showPage(page: KeyboardPage) {}
                override fun shown(slots: List<Suggestion?>) {}
                override fun undoDictation(shown: Boolean) {}
            }
        }

        /** The first opening: onStartInput(restarting = false), then onStartInputView's typing configuration. */
        fun start() {
            engine.startInput(EditorInfo().apply {
                inputType = this@Harness.inputType
                packageName = "com.android.chrome"
                fieldId = -1
                initialSelStart = editor.start
                initialSelEnd = editor.end
            })
            engine.configureTyping()
        }

        /** The second opening of the still-live input: no onStartInput, only the input view starting again. */
        fun reopenWithoutInputStart() {
            engine.leave()
            engine.shownAgain()
            engine.configureTyping()
        }
    }

    private companion object {
        val model: TypingModel by lazy { TypingModel.file(File("src/main/assets/typing/en.hextm"), "en") }
    }

    @Test fun reopeningTheSameLiveInputKeepsTheCapitalItAskedFor() {
        val h = Harness()
        h.start()
        assertTrue("the empty sentence field asks for a capital", h.engine.uppercase)
        assertTrue("the field answered its cursor caps mode", h.editor.capsReads > 0)

        h.reopenWithoutInputStart()

        assertTrue("the same empty field and cursor still ask for that capital", h.engine.uppercase)
    }

    @Test fun reopeningDoesNotInventCapitalsInPasswordEmailOrWebAddressFields() {
        val types = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        for (type in types) {
            val h = Harness(inputType = type)
            h.start()
            h.reopenWithoutInputStart()
            assertFalse("inputType 0x${type.toString(16)}", h.engine.uppercase)
        }
    }

    @Test fun reopeningAfterExistingTextDoesNotInventACapital() {
        val h = Harness(Editor("hello", cursor = 5))
        h.start()
        assertFalse(h.engine.uppercase)

        h.reopenWithoutInputStart()

        assertFalse(h.engine.uppercase)
    }

    @Test fun reopeningAsksTheFieldAgainAfterShiftWasSwitchedOffByHand() {
        val h = Harness()
        h.start()
        h.engine.shiftDown(); h.engine.shiftUp()
        assertFalse(h.engine.uppercase)

        h.reopenWithoutInputStart()

        assertTrue(h.engine.uppercase)
    }

    @Test fun hidingDropsCapsLockAndAShiftStillHeld() {
        val locked = Harness(Editor("hello", cursor = 5))
        locked.start()
        repeat(2) { locked.engine.shiftDown(); locked.engine.shiftUp() }
        assertTrue(locked.engine.uppercase)
        locked.reopenWithoutInputStart()
        assertFalse(locked.engine.uppercase)

        val held = Harness(Editor("hello", cursor = 5))
        held.start()
        held.engine.shiftDown()
        held.reopenWithoutInputStart()
        assertFalse(held.engine.uppercase)
    }

    @Test fun reopeningReadsTextThatChangedWhileTheKeysWereHidden() {
        val h = Harness(Editor("hello", cursor = 5))
        h.start()
        h.engine.leave()
        h.editor.text.setLength(0); h.editor.start = 0; h.editor.end = 0
        h.engine.shownAgain(); h.engine.configureTyping()
        assertTrue(h.engine.uppercase)
    }
}
