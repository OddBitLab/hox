package com.oddbitlab.hox.speech

import org.junit.Test

/** "nouveau" and "tel" keep a mark's name a word only as adjectives before the noun: "un nouveau point",
 * "à tel point que". After "à nouveau", "de nouveau" and "rien de tel" the name is the mark. */
class SpokenTextFrNouveauMarkTest {
    @Test fun marksConvertAfterANouveauAndRienDeTel() = DictatedPairs.check(french = true,
        "merci à nouveau virgule et bonne soirée" to "Merci à nouveau, et bonne soirée.",
        "je te le redis à nouveau point je serai là" to "Je te le redis à nouveau. Je serai là.",
        "il pleut de nouveau point on reste ici" to "Il pleut de nouveau. On reste ici.",
        "rien de tel point" to "Rien de tel.",
        "le vélo est tout nouveau virgule il brille" to "Le vélo est tout nouveau, il brille.",
    )

    @Test fun theNounPointStaysAWord() = DictatedPairs.check(french = true,
        "je suis fatigué à tel point que je ne dors plus" to "Je suis fatigué à tel point que je ne dors plus.",
        "il y a un nouveau point" to "Il y a un nouveau point.",
        "sur ce nouveau point on est tous d'accord" to "Sur ce nouveau point on est tous d'accord.",
        "ajoute une nouvelle virgule ici" to "Ajoute une nouvelle virgule ici.",
    )
}
