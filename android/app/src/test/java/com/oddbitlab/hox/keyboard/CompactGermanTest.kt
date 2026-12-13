package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Test

/** Labs › Keyboard › Compact German layout (#3039): German QWERTZ without the ü, ö and ä keys, which u, o and a hold
 * first instead; off, and on every other layout, the keys are as before. */
class CompactGermanTest {
    private fun page(language: Spoken, compact: Boolean) =
        KeyboardPage(language, symbols = false, more = false, shifted = false, locked = false, enter = EnterKey(null, 0),
            compactGerman = compact)

    @Test fun offGermanKeepsItsUmlautKeys() {
        val off = page(Spoken.German, compact = false)
        assertEquals("de", off.letterLayout)
        assertEquals(listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm"), off.lines)
        assertEquals(listOf("à", "á", "â", "æ", "ã", "å", "ā"), LetterFeedback.holds('a', off.letterLayout, null))
    }

    @Test fun onGermanDropsTheUmlautKeysAndHoldsThemFirst() {
        val on = page(Spoken.German, compact = true)
        assertEquals(listOf("qwertzuiop", "asdfghjkl", "yxcvbnm"), on.lines)
        assertEquals(listOf("ä", "à"), LetterFeedback.holds('a', on.letterLayout, null).take(2))
        // The umlaut is first under the finger, and row 1's digit moves to the end.
        val oHolds = LetterFeedback.holds('o', on.letterLayout, '9')
        assertEquals(listOf("ö", "ô"), oHolds.take(2))
        assertEquals("9", oHolds.last())
        val uHolds = LetterFeedback.holds('u', on.letterLayout, '7')
        assertEquals(listOf("ü", "û"), uHolds.take(2))
        assertEquals("7", uHolds.last())
        // Shift offers the capitals, and s still holds ß (ẞ with shift).
        assertEquals(listOf("Ä", "À"), LetterFeedback.holds('A', on.letterLayout, null).take(2))
        assertEquals(listOf("Ü", "Û"), LetterFeedback.options('U', on.letterLayout).take(2))
        assertEquals(listOf("ß", "ś"), LetterFeedback.options('s', on.letterLayout).take(2))
        assertEquals(listOf("ẞ", "Ś"), LetterFeedback.options('S', on.letterLayout).take(2))
    }

    @Test fun otherLayoutsIgnoreIt() {
        for (language in Spoken.entries.filter { it.layoutCode != "de" }) {
            assertEquals(page(language, compact = false).lines, page(language, compact = true).lines)
            assertEquals(language.layoutCode, page(language, compact = true).letterLayout)
        }
    }
}
