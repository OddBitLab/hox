package com.oddbitlab.hox.keyboard

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Words taken by a delete slide or a held Delete are offered back in the strip until something else is typed. */
class RemovedWordsTest {
    private fun slid(text: String, words: Int, type: Int = KeysHarness.MESSAGE) = KeysHarness(initial = text, inputType = type).also {
        it.engine.deleteSlide()?.select(words); it.engine.deleteSelection(); it.report()
    }

    @Test fun aSlideOffersItsWordsBackWithTheirSpaces() {
        for ((text, words) in listOf("see you tomorrow" to 2, "see you tomorrow " to 2, "see you, tomorrow" to 1)) {
            val h = slid(text, words)
            assertTrue(h.text.length < text.length)
            val offer = h.offered.single()
            assertEquals(text.removePrefix(h.text).trim(), offer)
            h.engine.pickSuggestion(offer)
            assertEquals(text, h.text)
            h.tap("x")
            assertEquals(text + "x", h.text)
        }
    }

    @Test fun aHeldDeleteOffersAllItTook() {
        val h = KeysHarness(initial = "one two three four"); h.prefs.deleteWords = true
        repeat(3) { assertTrue(h.engine.deleteWord() > 0); h.report() }
        assertEquals("one ", h.text)
        assertEquals(listOf("two three four"), h.offered)
        h.engine.pickSuggestion("two three four")
        assertEquals("one two three four", h.text)
    }

    @Test fun anythingElseEndsTheOffer() {
        val typed = slid("see you tomorrow", 1); typed.tap("a")
        assertTrue("tomorrow" !in typed.offered)
        typed.engine.pickSuggestion("tomorrow")
        val moved = slid("see you tomorrow", 1); moved.moveTo(3)
        assertTrue("tomorrow" !in moved.offered)
    }

    @Test fun nothingIsOfferedThatCannotBeShownOrRead() {
        assertTrue(slid("one\ntwo", 2).offered.isEmpty())
        assertTrue(slid("a" + " word".repeat(80), 70).offered.isEmpty())
        val password = KeysHarness(initial = "one two", inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        assertNull(password.engine.deleteSlide())
        // Commits refused: the words are still selected, or went as a key press.
        val refusing = KeysHarness(initial = "one two"); refusing.engine.deleteSlide()!!.select(1)
        refusing.editor.commitRefused = true; refusing.engine.deleteSelection()
        assertTrue(refusing.offered.isEmpty())
    }
}
