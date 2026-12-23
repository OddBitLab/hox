package com.oddbitlab.hox.speech

import org.junit.Test

/** New line staff, employees and supervisors are people, like line cooks and line managers. */
class SpokenTextEnNewLineStaffTest {
    @Test fun peopleOnTheLineStayWords() = DictatedPairs.check(french = false,
        "we need new line staff for the busy season" to "We need new line staff for the busy season.",
        "the restaurant hired new line employees for summer" to "The restaurant hired new line employees for summer.",
        "the hotel trains new line supervisors every spring" to "The hotel trains new line supervisors every spring.",
    )

    @Test fun otherUsesStayAsTheyWere() = DictatedPairs.check(french = false,
        "we need new line workers" to "We need new line workers.",
        "they hired new line managers" to "They hired new line managers.",
        "the new line cook is good" to "The new line cook is good.",
        "a new line of shoes arrived" to "A new line of shoes arrived.",
        "milk new line eggs" to "Milk.\nEggs.",
    )
}
