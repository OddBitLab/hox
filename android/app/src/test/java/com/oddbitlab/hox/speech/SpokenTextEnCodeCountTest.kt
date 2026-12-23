package com.oddbitlab.hox.speech

import org.junit.Test

/** The numbers of a lock's combination, or numbers to enter, are a code and not a count. */
class SpokenTextEnCodeCountTest {
    @Test fun aCombinationStaysAsSaid() = DictatedPairs.check(french = false,
        "the combination is one two three" to "The combination is one two three.",
        "the locker combination is one two three" to "The locker combination is one two three.",
        "enter one two three four to unlock the door" to "Enter one two three four to unlock the door.",
    )

    @Test fun codesAndCountsStayAsTheyWere() = DictatedPairs.check(french = false,
        "the door code is one two three four" to "The door code is one two three four.",
        "my pin is six one nine four" to "My pin is six one nine four.",
        "the code is one two three" to "The code is one two three.",
        "testing one two three" to "Testing 1, 2, 3.",
    )
}
