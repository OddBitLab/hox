package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** The tu-form mark names ("ouvre guillemets … ferme guillemets", "ouvre parenthèse … ferme
 * parenthèse") convert only when both halves were said; a lone half stays as dictated. */
class SpokenTextFrTuFormMarksTest {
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

    /** French spacing inside « » is a no-break space; the expected strings are written with plain ones. */
    private fun plain(text: String) = text.replace(' ', ' ').replace(' ', ' ')

    private fun check(expected: String, said: String) = assertEquals(expected, plain(fr(said)))

    @Test fun tuFormPairsConvertWhenBothHalvesAreSaid() {
        check("Il dit « bonjour » puis part.", "il dit ouvre guillemets bonjour ferme guillemets puis part")
        check("Met (cinq) ici.", "met ouvre parenthèse cinq ferme parenthèse ici")
        check("« bonjour ».", "ouvre guillemets bonjour ferme guillemets")
        check("« bonjour ».", "ouvrez guillemets bonjour fermez guillemets")
        check("Il dit « bonjour » puis part.", "il dit ouvre guillemet bonjour ferme guillemet puis part")
        check("Il dit « bonjour » puis part.", "il dit ouvre les guillemets bonjour ferme les guillemets puis part")
        check("Il écrit « de rien » sur la carte.", "il écrit ouvre guillemets de rien ferme guillemets sur la carte")
        check("Il signe « bravo » de sa main.", "il signe ouvre guillemets bravo ferme guillemets de sa main")
    }

    @Test fun loneHalvesStayAsDictated() {
        for (said in listOf(
            "Il dit ouvre guillemets bonjour puis part.",
            "Il dit ferme guillemets bonjour puis part.",
            "Il dit ferme guillemets bonjour ouvre guillemets puis part.",
            "Met ouvre parenthèse cinq ici.",
            "Met ferme parenthèse cinq ici.",
            "Il dit ouvre guillemets bonjour guillemets puis part.",
            "Met ouvre parenthèse ferme parenthèse ici.",
            "Il dit ouvre guillemets bonjour ferme parenthèse puis part.",
        )) check(said, said)
    }

    @Test fun onlyTheNearestPairConverts() {
        check("Met ouvre parenthèse un (deux) ici.", "met ouvre parenthèse un ouvre parenthèse deux ferme parenthèse ici")
    }

    @Test fun vousAndOtherFormsStillConvert() {
        check("Il dit « bonjour » puis part.", "il dit ouvrez guillemets bonjour fermez guillemets puis part")
        check("Met (cinq) ici.", "met ouvrez parenthèse cinq fermez parenthèse ici")
        check("Met (cinq) ici.", "met parenthèse ouvrante cinq parenthèse fermante ici")
        check("Il a dit : « bonjour ».", "Il a dit deux points ouvrir les guillemets bonjour fermer les guillemets.")
    }

    @Test fun anAddressAtADomainCalledFermeStillJoins() {
        check("Écris à contact@ferme.fr.", "écris à contact arobase ferme point fr")
        check("Écris à jean.dupont@ouvre.com.", "écris à jean point dupont arobase ouvre point com")
    }

    @Test fun ordinarySentencesStayUnchanged() {
        for (prose in listOf(
            "Ouvre la porte quand tu arrives.",
            "Ferme la fenêtre avant de partir.",
            "Il ouvre le livre à la page dix.",
            "Elle ferme les yeux et écoute la musique.",
            "Le magasin ouvre à neuf heures le matin.",
            "Nous fermons la boutique à midi précise.",
            "La ferme de mon oncle est ouverte le dimanche.",
            "Ouvre les volets puis ferme les rideaux.",
            "Il ouvre la parenthèse sur son enfance puis ferme la parenthèse.",
            "Elle ouvre les guillemets à chaque phrase et ne les ferme jamais.",
            "Il ouvre les guillemets, cite son patron et ferme les guillemets.",
            "J'ouvre une parenthèse avant de continuer.",
            "Ferme les guillemets avant d'envoyer le texte.",
            "Ouvre les guillemets au début de la citation.",
            "Ce logiciel ferme la parenthèse tout seul.",
            "On a visité une ferme près de la rivière.",
            "Ouvre grand les yeux et regarde.",
            "Ferme ton sac avant de monter dans le train.",
            "Le musée ouvre ses portes au mois de juin.",
            "Peux-tu fermer le portail en partant ?",
            "Je vais voir ben demain après le travail.",
            "Appelle ben quand tu arrives à la gare.",
            "Cela représente deux points de plus que prévu.",
            "Il a marqué deux points pendant le match.",
            "C'est un bon point pour notre équipe.",
            "Nous avons atteint un point de non retour.",
            "Fais-moi des bises à toute la famille.",
            "Le mot arobase vient du monde de l'imprimerie.",
            "La société a fermé ses bureaux à Lyon.",
            "Ouvre ta boîte mail et regarde le message.",
            "La boulangerie ferme entre midi et deux.",
            "Il faut que tu ouvres la lettre ce soir.",
            "Mon voisin élève des poules à la ferme.",
        )) check(prose, prose)
    }
}
