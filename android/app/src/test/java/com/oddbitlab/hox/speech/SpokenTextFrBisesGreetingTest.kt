package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** A "Bises" sign-off line gets the greeting comma like "Bisous" does, not a full stop. */
class SpokenTextFrBisesGreetingTest {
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

    @Test fun bisesSignOffGetsTheGreetingComma() {
        assertEquals("Bises,\nÀ dimanche pour le repas.", fr("Bises nouvelle ligne à dimanche pour le repas."))
        assertEquals("Bises,\nSophie.", fr("Bises nouvelle ligne Sophie"))
        assertEquals("Bises,\nOn se voit dimanche.", fr("Bises nouvelle ligne on se voit dimanche."))
    }

    @Test fun otherGreetingsKeepTheirComma() {
        assertEquals("Bisous,\nSophie.", fr("Bisous nouvelle ligne Sophie"))
        assertEquals("Coucou maman,\nJe rentre dimanche matin.", fr("Coucou maman nouvelle ligne je rentre dimanche matin."))
        assertEquals("Cordialement,\nMarc.", fr("Cordialement nouvelle ligne Marc"))
        assertEquals("À bientôt,\nPaul.", fr("À bientôt nouvelle ligne Paul"))
    }

    @Test fun ordinaryLinesKeepTheirFullStop() {
        assertEquals("Bonjour Marc.", fr("Bonjour Marc"))
        assertEquals("Il écrit bises dans sa phrase.\nPuis il part.", fr("Il écrit bises dans sa phrase nouvelle ligne puis il part."))
        assertEquals("Elle termine sa lettre par bises.\nPuis elle signe.", fr("Elle termine sa lettre par bises nouvelle ligne puis elle signe."))
        for (prose in listOf(
            "Nous nous embrassons sur les joues le dimanche.",
            "Les enfants font des bises à leur grand-mère.",
            "La lettre se termine par une formule polie.",
            "Il envoie un message à sa correspondante.",
        )) assertEquals(prose, fr(prose))
    }
}
