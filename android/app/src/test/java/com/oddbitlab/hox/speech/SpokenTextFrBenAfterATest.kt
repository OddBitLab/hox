package com.oddbitlab.hox.speech

import org.junit.Test

/** "à ben" with its accent keeps the name, like "a ben" without. */
class SpokenTextFrBenAfterATest {
    @Test fun benAfterAPrepositionStays() = DictatedPairs.check(french = true,
        "à ben ce soir" to "À ben ce soir.",
        "a ben ce soir" to "A ben ce soir.",
        "au ben ce soir" to "Au ben ce soir.",
        "chez ben ce soir" to "Chez ben ce soir.",
        "je le donne à ben" to "Je le donne à ben.",
    )
}
