package com.oddbitlab.hox.speech

import org.junit.Test

/** "point" with a determiner shortly before it and "que", "qui", "dont" or "où" right after is the noun. */
class SpokenTextFrPointQueTest {
    @Test fun pointBeforeARelativeStaysAWord() = DictatedPairs.check(french = true,
        "c'est un important point que tu as soulevé" to "C'est un important point que tu as soulevé.",
        "le principal point que je retiens est clair" to "Le principal point que je retiens est clair.",
        "nouvelle règle point que je veux" to "Nouvelle règle point que je veux.",
        "voilà un autre point qui me gêne" to "Voilà un autre point qui me gêne.",
        "il y a un autre point dont on doit parler" to "Il y a un autre point dont on doit parler.",
        "c'est le seul vrai point où je doute" to "C'est le seul vrai point où je doute.",
        "l'autre point qu'elle a cité est juste" to "L'autre point qu'elle a cité est juste.",
    )

    @Test fun theSpokenFullStopStillConverts() = DictatedPairs.check(french = true,
        "je suis fatigué point que fais-tu" to "Je suis fatigué. Que fais-tu.",
        "j'ai fini point on y va" to "J'ai fini. On y va.",
        "voici la liste point je pars" to "Voici la liste. Je pars.",
    )
}
