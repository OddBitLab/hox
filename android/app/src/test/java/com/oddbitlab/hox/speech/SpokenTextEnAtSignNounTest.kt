package com.oddbitlab.hox.speech

import org.junit.Test

/** "at sign posts" and a sentence about the at sign keep their words; the spoken @ still converts. */
class SpokenTextEnAtSignNounTest {
    @Test fun theNounStays() = DictatedPairs.check(french = false,
        "she stared at sign posts along the highway" to "She stared at sign posts along the highway.",
        "he waved at sign holders outside" to "He waved at sign holders outside.",
        "we looked at sign boards all day" to "We looked at sign boards all day.",
        "kids laughed at sign spinners downtown" to "Kids laughed at sign spinners downtown.",
        "the at sign appears in every email address" to "The at sign appears in every email address.",
        "the at sign is above the 2 key" to "The at sign is above the 2 key.",
        "an at sign in the middle of the address" to "An at sign in the middle of the address.",
        "it works. the at sign is above the 2 key" to "It works. The at sign is above the 2 key.",
    )

    @Test fun theCommandStillConverts() = DictatedPairs.check(french = false,
        "put an at sign here" to "Put an @ here.",
        "Type the at sign, then your name" to "Type the @, then your name.",
        "my email is john at sign gmail dot com" to "My email is john@gmail.com.",
        "the john at sign gmail dot com address works" to "The john@gmail.com address works.",
        "she is good at sign language" to "She is good at sign language.",
        "at the rate of knots" to "At the rate of knots.",
        "write to peter at the rate proton dot com" to "Write to peter@proton.com.",
    )
}
