package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Lowercase "ben"/"bah" is a name after any word ("voir ben", "chez ben", "parlé à ben") and is only
 * stripped where it is clearly a filler: at the start or between pauses ("ben oui", "oui, ben non"). */
class SpokenTextFrBenNameTest {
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

    @Test fun benAfterAWordStaysAsAName() {
        for (prose in listOf(
            "Je vais voir ben demain.",
            "Appelle ben quand tu arrives.",
            "Je compte sur ben pour le gâteau.",
            "Je me tiens devant ben à la fête.",
            "J'ai parlé à ben hier.",
            "Le professeur a expliqué que ben est un mot familier.",
            "Je passe chez ben ce soir.",
            "Le chien de ben est malade.",
            "Je vais avec ben demain.",
            "On se voit chez ben et marie samedi.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun capitalBenStaysEverywhere() {
        for (prose in listOf(
            "Ben arrive demain.",
            "Ben oui, c'est évident.",
            "Je vais voir Ben demain.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun fillerBenStillGoesAtTheStartOrBetweenPauses() {
        assertEquals("Oui, on y va demain.", fr("ben oui, on y va demain."))
        assertEquals("Oui, on y va demain.", fr("ben oui, euh, on y va hum demain"))
        assertEquals("Oui, non, on y va demain.", fr("Oui, ben non, on y va demain."))
        assertEquals("Il vient, demain.", fr("Il vient, ben, demain."))
    }

    @Test fun ordinarySentencesStayUnchanged() {
        for (prose in listOf(
            "Je vais voir mon frère demain après-midi au parc.",
            "Appelle ta sœur quand tu arrives à la maison.",
            "Je compte sur toi pour le gâteau de samedi.",
            "Le professeur a expliqué que ce mot est familier.",
            "Nous nous voyons chez Marie et Paul samedi soir.",
            "Il a parlé à son voisin hier après la réunion.",
        )) assertEquals(prose, fr(prose))
    }
}
