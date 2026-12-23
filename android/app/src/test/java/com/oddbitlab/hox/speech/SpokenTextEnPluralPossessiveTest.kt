package com.oddbitlab.hox.speech

import org.junit.Test

/** "the dogs apostrophe toy" is "the dogs' toy", with its space. */
class SpokenTextEnPluralPossessiveTest {
    @Test fun thePluralKeepsItsSpace() = DictatedPairs.check(french = false,
        "it is the dogs apostrophe toy on the floor" to "It is the dogs' toy on the floor.",
        "the boys apostrophe room is upstairs" to "The boys' room is upstairs.",
    )

    @Test fun otherApostrophesStayAsTheyWere() = DictatedPairs.check(french = false,
        "mother apostrophe s day" to "Mother's day.",
        "james apostrophe s book" to "James's book.",
        "I don apostrophe t know" to "I don't know.",
    )
}
