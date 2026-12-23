package com.oddbitlab.hox.speech

import org.junit.Test

/** "hum", "ben" and "bah" next to English words are words and names, even with Hox set to French. */
class SpokenTextMixedHumBenTest {
    @Test fun englishWordsStayInTheFrenchSetting() = DictatedPairs.check(french = true,
        "the hum of the fridge" to "The hum of the fridge.",
        "they hum a tune" to "They hum a tune.",
        "i saw ben yesterday" to "I saw ben yesterday.",
        "big ben" to "Big ben.",
        "bah humbug" to "Bah humbug.",
        "ben nevis" to "Ben nevis.",
        "ben hur" to "Ben hur.",
        "ben and jerry" to "Ben and jerry.",
        "ben is late again" to "Ben is late again.",
    )

    @Test fun frenchHesitationsStillGo() = DictatedPairs.check(french = true,
        "ben oui, on y va" to "Oui, on y va.",
        "ben oui, euh, on y va hum demain" to "Oui, on y va demain.",
        "on y va hum demain" to "On y va demain.",
        "hum je ne sais pas" to "Je ne sais pas.",
        "bah on verra" to "On verra.",
        "ben faut voir" to "Faut voir.",
    )

    @Test fun namesStay() {
        DictatedPairs.check(french = true,
            "Ben vient demain" to "Ben vient demain.",
            "je passe chez ben" to "Je passe chez ben.",
            "je vais avec ben demain" to "Je vais avec ben demain.",
        )
        DictatedPairs.check(french = false,
            "the hum of the fridge" to "The hum of the fridge.",
            "i saw ben yesterday" to "I saw ben yesterday.",
        )
    }
}
