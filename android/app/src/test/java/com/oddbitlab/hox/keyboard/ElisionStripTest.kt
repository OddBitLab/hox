package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** After "j'" or "l'" the strip waits for the word's first letter. */
class ElisionStripTest {
    @Test fun theStripIsEmptyAfterAnElisionUntilALetter() {
        for ((lang, elision, next) in listOf(Triple(Spoken.French, "j'", "ai"), Triple(Spoken.Italian, "l'", "al"))) {
            val h = KeysHarness(lang)
            h.tap(elision)
            assertTrue(h.offered.toString(), h.offered.isEmpty())
            h.engine.pickSuggestion("et")
            h.tap(next)
            assertTrue(h.offered.isNotEmpty())
        }
        val h = KeysHarness(); h.tap("up to ")
        assertEquals(3, h.offered.size)
    }
}
