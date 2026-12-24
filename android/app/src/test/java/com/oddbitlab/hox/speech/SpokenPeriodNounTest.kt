package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** "period" and "point" that name something stay words. */
class SpokenPeriodNounTest {

    @Test fun englishPeriodsThatAreNouns() {
        for (noun in listOf("exam", "pay", "return", "election", "transfer", "sales", "enrollment", "peak", "trial",
            "grace", "holiday", "time", "free", "class", "first", "second", "third")) {
            val text = "We are in the $noun period."
            assertEquals(text, text, SpokenPunctuation.format(text, "en"))
        }
    }

    @Test fun frenchPointsThatAreNouns() {
        for (text in listOf("Il a eu zéro point.", "C'est un rond point.", "C'est le meilleur point."))
            assertEquals(text, text, SpokenPunctuation.format(text, "fr"))
    }

    @Test fun dictatedMarksStillWork() {
        assertEquals("See you tomorrow.", SpokenPunctuation.format("See you tomorrow period", "en"))
        assertEquals("Je viens demain.", SpokenPunctuation.format("Je viens demain point", "fr"))
    }
}
