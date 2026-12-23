package com.oddbitlab.hox.speech

import org.junit.Test

/** A phone number said with "oh" or "comma" between its groups is not a count. */
class SpokenTextEnPhoneGroupsTest {
    @Test fun ohAndCommaBelongToTheNumber() = DictatedPairs.check(french = false,
        "dial five five five oh one two three" to "Dial five five five oh one two three.",
        "dial five five five oh one two three four" to "Dial five five five oh one two three four.",
        "call me at five five five comma one two three comma four five six seven" to
            "Call me at five five five comma one two three comma four five six seven.",
    )

    @Test fun countsAndOtherSeparatorsStayAsTheyWere() = DictatedPairs.check(french = false,
        "testing one two three" to "Testing 1, 2, 3.",
        "oh one two three" to "Oh 1, 2, 3.",
        "dial five five five dash one two three" to "Dial five five five – one two three.",
        "dial five five five, then one two three" to "Dial five five five, then one two three.",
    )
}
