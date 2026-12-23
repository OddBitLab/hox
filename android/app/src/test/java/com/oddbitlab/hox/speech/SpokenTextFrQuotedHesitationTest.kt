package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** A hesitation sound inside a quote pair is the word being talked about (« euh »), not a filler;
 * a filler outside quotes still goes. */
class SpokenTextFrQuotedHesitationTest {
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
    private fun clean(text: String) = SpokenCleanup.clean(text, "fr")

    @Test fun quotedHesitationStaysInCleanup() {
        for (prose in listOf(
            "Il a dit « euh » dans sa phrase.",
            "Elle a écrit “ euh ” dans son texte.",
            "Il a dit \" euh \" dans sa phrase.",
            "Il a dit « bonjour euh au revoir » hier.",
            "Le mot « hum » est une hésitation.",
        )) assertEquals(prose, clean(prose))
    }

    @Test fun quotedHesitationStaysInThePipeline() {
        assertEquals("Il a dit « euh » dans sa phrase.", fr("Il a dit « euh » dans sa phrase."))
        assertEquals("Il a dit \" euh \" dans sa phrase.", fr("Il a dit \" euh \" dans sa phrase."))
        assertEquals("Elle a écrit “ euh ” dans son texte.", fr("Elle a écrit “ euh ” dans son texte."))
        assertEquals("Il a dit « bonjour euh au revoir » hier.", fr("Il a dit « bonjour euh au revoir » hier."))
    }

    @Test fun fillerHesitationsOutsideQuotesStillGo() {
        assertEquals("La réunion commence.", clean("Euh, la réunion commence."))
        assertEquals("On y va, demain.", clean("On y va, euh, demain."))
        assertEquals("Il dit et puis il part.", clean("Il dit euh et puis il part."))
        assertEquals("Je pense qu'on devrait y aller.", fr("Euh, je pense qu'on devrait y aller."))
        assertEquals("Oui, on y va demain.", fr("ben oui, euh, on y va hum demain"))
        assertEquals("Je pense que c'est bon.", fr("euh je pense que euh c'est bon"))
    }

    @Test fun attachedQuotesAlreadyProtectedTheSound() {
        assertEquals("Il a dit \"euh\" dans sa phrase.", fr("Il a dit \"euh\" dans sa phrase."))
        assertEquals("Il a dit «euh» dans sa phrase.", clean("Il a dit «euh» dans sa phrase."))
    }

    @Test fun ordinarySentencesStayUnchanged() {
        assertEquals("Il a dit « bonjour » à tout le monde.", fr("Il a dit « bonjour » à tout le monde."))
        for (prose in listOf(
            "Le chien dort dans le panier près de la porte.",
            "Nous avons mangé une tarte aux pommes délicate.",
            "Elle a écrit “ merci ” dans son message.",
            "Le professeur explique la leçon aux enfants.",
            "Nous partons en vacances au mois d'août.",
            "La réunion commence à neuf heures précises.",
        )) assertEquals(prose, fr(prose))
    }
}
