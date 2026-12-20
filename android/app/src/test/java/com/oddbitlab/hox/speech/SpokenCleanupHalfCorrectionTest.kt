package com.oddbitlab.hox.speech

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCleanupHalfCorrectionTest {
    private fun en(text: String) = SpokenCleanup.clean(text, "en")
    private fun fr(text: String) = SpokenCleanup.clean(text, "fr")

    // A cue after a sentence end introduces only a fragment, so nothing can be corrected safely.
    private val english = listOf(
        "A long trip across Spain... I mean, of Portugal.",
        "I'll start today! I mean, tomorrow.",
        "He plays piano. I mean, guitar.",
        "We fly to Tokyo on Monday. I mean, on Tuesday.",
        "She ordered coffee. I mean, tea.",
        "We booked the small room. I mean, the large room.",
        "The train leaves at noon. I mean, at midnight.",
        "I sent the report to Ana. I mean, to Bruno.",
        "He grew up in Dublin. I mean, in Cork.",
        "The keys are on the table. I mean, on the shelf.",
        "The office is on the third floor. I mean, on the fourth floor.",
        "The movie starts at eight. I mean, at nine.",
        "The shop is next to the bank. I mean, next to the park.",
        "The tour ends in April… I mean, in May.",
        "Dinner is ready. I mean, almost ready.",
        "Fine. Honestly, I mean, of Portugal.",
        "The form goes to Priya. I mean, to Sam.",
        "The race is at the end. I mean, the start.",
        "We follow the schedule. I mean, today's plan.",
        "My sister's house is nearby. I mean, my brother's house.",
        "The project is on track. I mean, the manager's plan.",
        "The label is on that box. I mean, that room.",
        "The form goes to the manager. I mean, the director.",
        "The path leads to the lake. I mean, to the river.",
        "The class is in room ten. I mean, room twelve.",
        "The concert is in May. I mean, in June.",
        "The recipe needs two eggs. I mean, three eggs.",
        "The road goes to the coast. I mean, to the mountains.",
        "The ferry leaves from Dover. I mean, from Calais.",
    )

    private val french = listOf(
        "Un long voyage en Espagne... Je veux dire, du Portugal.",
        "Je commence aujourd'hui ! Je veux dire, demain.",
        "Il joue du piano. Je veux dire, de la guitare.",
        "Nous partons pour Tokyo. Je veux dire, pour Osaka.",
        "La réunion est lundi. Je veux dire, mardi.",
        "Elle a commandé du café. Je veux dire, du thé.",
        "Nous avons réservé la petite salle. Je veux dire, la grande salle.",
        "Le train part à midi. Je veux dire, à minuit.",
        "J'ai envoyé le rapport à Ana. Je veux dire, à Bruno.",
        "Il a grandi à Dublin. Je veux dire, à Cork.",
        "Les clés sont sur la table. Je veux dire, sur l'étagère.",
        "La visite est en mai… Je veux dire, en juin.",
        "Le bureau est au troisième étage. Je veux dire, au quatrième étage.",
        "La visite est en mai. Je veux dire, en juin.",
        "Le film commence à huit heures. Je veux dire, à neuf heures.",
        "La recette demande deux œufs. Je veux dire, trois œufs.",
        "La route va vers la côte. Je veux dire, vers la montagne.",
        "Le magasin ferme à six heures. Je veux dire, à sept heures.",
        "Le tableau est dans le hall. Je veux dire, dans la cuisine.",
        "Le colis part de Lyon. Je veux dire, de Lille.",
        "La fête est en mai. Je veux dire, en juin.",
        "Le document est pour la directrice. Je veux dire, pour le directeur.",
        "Le bus s'arrête près de l'école. Je veux dire, près du parc.",
    )

    private val englishFillers = listOf(
        "He plays piano. Uh, I mean, guitar.",
        "She ordered coffee. Um, I mean, tea.",
    )

    private val frenchFillers = listOf(
        "Il joue du piano. Euh, je veux dire, de la guitare.",
        "Elle a commandé du café. Hum, je veux dire, du thé.",
    )

    @Test fun englishCuesBeforeFragmentsKeepEveryWordAndMark() {
        for (text in english) assertEquals(text, text, en(text))
    }

    @Test fun frenchCuesBeforeFragmentsKeepEveryWordAndMark() {
        for (text in french) assertEquals(text, text, fr(text))
    }

    @Test fun aCueThatOpensAFullSentenceIsStillAFiller() {
        assertEquals("It's fine.", en("I mean, it's fine."))
        assertEquals("Honestly, it could've gone worse.", en("Honestly, I mean, it could've gone worse."))
        assertEquals("We meet Friday. It is Saturday.", en("We meet Friday. I mean, it is Saturday."))
        assertEquals("We meet Friday. What happened?", en("We meet Friday. I mean, what happened?"))
        assertEquals("We meet Friday. The team's ready.", en("We meet Friday. I mean, the team's ready."))
        assertEquals("We meet Friday. John's ready.", en("We meet Friday. I mean, John's ready."))
    }

    @Test fun realFillersMayStillGoWhileTheCueStays() {
        assertEquals("He plays piano. I mean, guitar.", en(englishFillers[0]))
        assertEquals("She ordered coffee. I mean, tea.", en(englishFillers[1]))
        assertEquals("Il joue du piano. Je veux dire, de la guitare.", fr(frenchFillers[0]))
        assertEquals("Elle a commandé du café. Je veux dire, du thé.", fr(frenchFillers[1]))
    }

    // No uncorrected example may lose a word; the only allowed losses are real fillers.
    @Test fun uncorrectedExamplesLoseNoWordButRealFillers() {
        val fillers = setOf("uh", "um", "euh", "hum")
        for ((lang, texts) in listOf("en" to english + englishFillers, "fr" to french + frenchFillers)) {
            for (text in texts) {
                val kept = words(SpokenCleanup.clean(text, lang)).map { key(it) }.toMutableList()
                val missing = mutableListOf<String>()
                for (word in words(text).map { key(it) }) {
                    if (word.isEmpty() || word in fillers) continue
                    if (!kept.remove(word)) missing += word
                }
                assertEquals(text, emptyList<String>(), missing)
            }
        }
    }

    private fun words(text: String) = text.split(Regex("\\s+")).filter(String::isNotBlank)
    private fun key(word: String) = word.trim { !it.isLetterOrDigit() }.lowercase(Locale.ROOT)
}
