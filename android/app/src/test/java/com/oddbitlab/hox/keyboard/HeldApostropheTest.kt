package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An apostrophe picked from a held key keeps the word whole, as the apostrophe key does. */
class HeldApostropheTest {
    @Test fun aHeldKeysApostropheKeepsTheWord() {
        for (mark in listOf("'", "\u2019")) {
            val h = KeysHarness()
            h.tap("i"); h.hold('c', mark)
            assertTrue(h.offered.toString(), h.offers(Suggestion.Kind.Next).isEmpty())
            h.tap("m "); assertEquals("I${mark}m ", h.text)
            val key = KeysHarness(); key.tap("i'm "); assertEquals("I'm ", key.text)
        }
        val h = KeysHarness()
        h.tap("couldn"); h.hold('c', "'")
        assertTrue(h.offered.toString(), "couldn't" in h.offered)
        h.engine.pickSuggestion("couldn't"); assertEquals("couldn't ", h.text)
    }

    @Test fun thePeriodKeysApostropheDoesToo() {
        val h = KeysHarness(); h.tap("i"); h.engine.type("'"); h.tap("m "); assertEquals("I'm ", h.text)
        val fr = KeysHarness(Spoken.French); fr.tap("aujourd"); fr.engine.type("'")
        assertTrue(fr.offered.toString(), "aujourd'hui" in fr.offered)
    }

    @Test fun smartQuotesLeaveTheOnePickedAndOtherMarksEndTheWord() {
        val h = KeysHarness(); h.prefs.smartQuotes = true
        h.tap("don"); h.hold('c', "'"); h.tap("t"); assertEquals("don't", h.text)
        val at = KeysHarness(); at.tap("teh"); at.hold('a', "@"); at.tap("x"); assertEquals("teh@x", at.text)
        // An elision still ends at its apostrophe, and a quote still opens before a word.
        val fr = KeysHarness(Spoken.French); fr.tap("l"); fr.hold('c', "'"); fr.tap("hpmme "); assertEquals("l'homme ", fr.text)
        val open = KeysHarness(); open.tap("say "); open.hold('c', "'"); open.tap("hi"); assertEquals("say 'hi", open.text)
    }
}
