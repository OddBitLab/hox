package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** "deux points" after a counting verb (représente, équivaut, correspond…) is a score, not a dictated
 * colon; the colon name still converts where it announces speech. */
class SpokenTextFrDeuxPointsScoreTest {
    private fun options() = SpeechOptions(
        style = Style.Polished,
        spoken = DictationLanguage.French,
        clean = true,
        translate = false,
        lowercase = false,
        endWithPeriod = true,
        formatLists = true,
        spokenPunctuation = true,
    )

    private fun fr(text: String) = SpokenText.format(text, options())

    @Test fun countingVerbsKeepDeuxPointsAsWords() {
        for (prose in listOf(
            "Cela représente deux points elle gagne le match.",
            "Cela équivaut deux points elle gagne le match.",
            "Cela correspond deux points dans le barème.",
            "Cela symbolise deux points elle gagne le match.",
            "Cela présente deux points elle gagne le match.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun scoreSentencesStayWords() {
        for (prose in listOf(
            "Il a marqué deux points et gagné le match.",
            "J'ai gagné deux points je suis content.",
            "Elle a marqué deux points. Je suis contente.",
            "Chaque question rapporte au moins deux points.",
            "Il nous reste deux points.",
            "On peut résumer ça en deux points.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun colonNameStillIntroducesSpeech() {
        assertEquals("Il a dit : je viens demain.", fr("Il a dit deux points je viens demain."))
        assertEquals("Elle a répondu : j'arrive.", fr("Elle a répondu deux points j'arrive."))
        assertEquals("Voici la liste :", fr("Voici la liste deux points"))
    }

    @Test fun ordinarySentencesStayUnchanged() {
        for (prose in listOf(
            "Le score est de deux points pour cette réponse.",
            "Elle a gagné deux points au jeu de société.",
            "Il manque deux points pour gagner la partie.",
            "La réponse vaut deux points dans le barème.",
            "Nous avons discuté de ce point pendant la réunion.",
            "Le chat grimpe sur le toit de la maison.",
        )) assertEquals(prose, fr(prose))
    }
}
