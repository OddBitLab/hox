package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** A spelled-out address whose label carries an accent joins with the accent folded:
 * "compta arobase société point fr" becomes "compta@societe.fr", not a half-converted address. */
class SpokenTextFrAccentedAddressTest {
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

    @Test fun accentedDomainLabelJoinsFolded() {
        assertEquals("Envoie la facture à compta@societe.fr.", fr("Envoie la facture à compta arobase société point fr."))
        assertEquals("Écris à rene@societe.fr.", fr("Écris à rené arobase société point fr."))
        assertEquals("Contacte admin@ecole.fr.", fr("Contacte admin arobase école point fr."))
    }

    @Test fun asciiAddressesStillJoin() {
        assertEquals("Écris-moi à jean.dupont@gmail.com.", fr("Écris-moi à jean point dupont arobase gmail point com."))
        assertEquals("Contactez nous à contact@mairie.fr.", fr("Contactez nous à contact arobase mairie point fr."))
        assertEquals("Mon e-mail : marie.martin@orange.fr.", fr("Mon e-mail : marie point martin arobase orange point fr."))
    }

    @Test fun addressWordsInProseStayWords() {
        for (prose in listOf(
            "Mets un arobase dans le texte.",
            "Mon adresse est jean.dupont@gmail.com.",
            "Il a mis un point à la fin de la phrase.",
            "Le mot arobase s'écrit avec un a.",
            "Envoie la facture à la société par courrier.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun ordinarySentencesStayUnchanged() {
        for (prose in listOf(
            "La société organise une réunion vendredi matin.",
            "Nous envoyons les documents par la poste.",
            "Elle écrit à son correspondant chaque semaine.",
            "Le formulaire demande une adresse électronique.",
            "Il range les papiers dans le tiroir du bureau.",
            "Les enfants jouent dans le jardin derrière la maison.",
        )) assertEquals(prose, fr(prose))
    }
}
