package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Two words that are both meant stay; a stumble still collapses. */
class SpokenCleanupDoubledWordsTest {
    private fun en(text: String) = SpokenCleanup.clean(text, "en")

    @Test fun realDoubledWordsStay() {
        for (text in listOf(
            "I gave her her keys.",
            "Turn the light on on Monday.",
            "Please log in in the morning.",
            "What are you looking for for dinner?",
        )) assertEquals(text, text, en(text))
    }

    @Test fun stumblesStillCollapse() {
        for ((heard, written) in listOf(
            "I I think so." to "I think so.",
            "It is in the the box." to "It is in the box.",
            "We met in in May." to "We met in May.",
            "The book is on on the table." to "The book is on the table.",
            "Turn left, on on Monday." to "Turn left, on Monday.",
            "I am going to to the shop." to "I am going to the shop.",
        )) assertEquals(heard, written, en(heard))
    }
}
