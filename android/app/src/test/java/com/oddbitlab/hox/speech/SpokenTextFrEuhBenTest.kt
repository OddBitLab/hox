package com.oddbitlab.hox.speech

import org.junit.Test

/** "ben" right after another hesitation, or after "et" and "eh" that open a clause, is still a hesitation. */
class SpokenTextFrEuhBenTest {
    @Test fun benGoesAfterAHesitation() = DictatedPairs.check(french = true,
        "euh ben je sais pas" to "Je sais pas.",
        "je crois que euh ben on verra" to "Je crois que on verra.",
        "et ben je sais pas" to "Et je sais pas.",
        "eh ben on y va" to "Eh on y va.",
        "il est parti et ben je suis resté" to "Il est parti et je suis resté.",
    )

    @Test fun benTheNameStays() = DictatedPairs.check(french = true,
        "je vais voir ben demain" to "Je vais voir ben demain.",
        "je vais voir euh ben demain" to "Je vais voir ben demain.",
        "j'ai vu marie et ben samedi" to "J'ai vu marie et ben samedi.",
        "je passe chez ben ce soir" to "Je passe chez ben ce soir.",
    )
}
