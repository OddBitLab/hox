package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.typing.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ?123 goes back to the letters after space or Enter once something was typed there, but never inside a number. */
class SymbolPageReturnTest {
    private val KeysHarness.symbols get() = page!!.symbols
    private fun KeysHarness.keys(text: String) { for (c in text) if (c == ' ') space() else engine.type(c.toString()) }

    @Test fun spaceAfterAMarkOrAFigureBringsTheLettersBack() {
        for (typed in listOf("&", "5", "10%", "(", "$5", "?")) for (second in listOf(false, true)) {
            val h = KeysHarness()
            h.tap("at "); h.engine.mode()
            if (second) h.engine.moreSymbols()
            h.keys(typed); assertTrue(typed, h.symbols)
            h.space()
            assertFalse(typed, h.symbols); assertFalse(typed, h.page!!.more)
            h.tap("pm "); assertEquals("at $typed pm ", h.text)
        }
        // The word the page was opened on, ended there by a mark, and next words with the letters.
        val h = KeysHarness(); h.tap("teh"); h.engine.mode(); h.keys("? ")
        assertFalse(h.symbols); assertEquals("the? ", h.text)
        assertEquals(3, h.offers(Suggestion.Kind.Next).size)
    }

    @Test fun aNumberInGroupsIsTypedWithoutAJump() {
        for (number in listOf("06 12 34 56 78", "+33 6 12 34 56 78", "12 500", "1234 5678 9012")) {
            val h = KeysHarness()
            h.engine.mode()
            for (c in number) { h.keys(c.toString()); assertTrue("$number at $c", h.symbols) }
            assertEquals(number, h.text)
            h.keys("!"); h.space(); assertFalse(h.symbols)
        }
    }

    @Test fun enterBringsThemBackToo() {
        for (options in listOf(EditorInfo.IME_FLAG_NO_ENTER_ACTION, EditorInfo.IME_ACTION_SEND)) {
            val h = KeysHarness(imeOptions = options); h.engine.mode(); h.keys("06 12"); h.engine.enter()
            assertFalse(h.symbols)
            val idle = KeysHarness(imeOptions = options); idle.engine.mode(); idle.engine.enter()
            assertTrue(idle.symbols)
        }
    }

    @Test fun withNothingTypedOnThePageItStays() {
        val h = KeysHarness(); h.tap("at"); h.engine.mode(); h.space(); h.space()
        assertTrue(h.symbols)
        // Typed there before, but the page was opened again since.
        val again = KeysHarness(); again.engine.mode(); again.keys("&"); again.engine.mode(); again.engine.mode(); again.space()
        assertTrue(again.symbols)
    }

    @Test fun padsKeepTheirKeys() {
        for (type in listOf(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)) {
            val h = KeysHarness(inputType = type, imeOptions = 0); h.keys("5- "); h.engine.enter()
            assertTrue(h.symbols); assertTrue(h.page!!.pad != null)
        }
        val h = KeysHarness(); h.engine.mode(); h.engine.pad(Pad.Symbols); h.keys("5+ ")
        assertEquals(Pad.Symbols, h.page!!.pad)
    }
}
