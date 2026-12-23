package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Ordinary sentences, English, French and mixed, come out unchanged whichever of the two Hox is set to. */
class SpokenTextOrdinaryMixedTest {
    private val english = listOf(
        "I do not see the point.",
        "That is a very good point.",
        "Your last point was the best one.",
        "What is the point of another meeting.",
        "At some point we will have to talk.",
        "The boiling point of water is well known.",
        "The apostrophe is missing in the title.",
        "My apostrophe key is broken.",
        "The hashtag was popular last year.",
        "The colon is part of the digestive system.",
        "The hum of the fridge kept me awake.",
        "They hum a tune while they work.",
        "I saw ben yesterday at the station.",
        "Big ben is louder than I thought.",
        "We launched a new line of shoes.",
        "The new line cook starts on Monday.",
        "The bullet points on the slide are too small.",
        "She got a quote from the plumber.",
        "He stared at sign posts along the road.",
        "The at sign is above the 2 key.",
        "The combination is on the back of the lock.",
        "Enter the building through the side door.",
        "The dash of the old car is cracked.",
        "Her trial period ends in March.",
        "The dogs are asleep on the porch.",
        "There is no point in waiting any longer.",
        "Our staff works on the new line every night.",
        "You can call the office before noon.",
        "The comma after the name is wrong.",
        "This point matters more than the others.",
        "We hired one more person for the summer.",
    )
    private val french = listOf(
        "Je ne vois pas le point commun entre les deux.",
        "Il a marqué un point dans la dernière minute.",
        "Sur ce nouveau point nous sommes d'accord.",
        "Il est fatigué à tel point que tout le gêne.",
        "Le point de départ est devant la mairie.",
        "Une apostrophe est manquante dans le titre.",
        "Le hashtag est populaire cette semaine.",
        "Ajoute le hashtag au message de demain.",
        "Le côlon est irrité depuis hier.",
        "Je vais voir ben demain après le travail.",
        "Nous passons chez ben ce soir.",
        "La virgule est mal placée dans cette phrase.",
        "La nouvelle ligne de métro ouvre au printemps.",
        "Il attend une nouvelle ligne de crédit.",
        "Le tiret est trop long dans ce titre.",
        "Les guillemets sont mal fermés.",
        "Elle a pris le train de sept heures.",
        "Mon frère arrive à la gare vers midi.",
        "Les enfants jouent dans le jardin.",
        "On mange chez ma mère dimanche.",
        "Le code de la porte est sur la table.",
        "La réunion commence à neuf heures.",
        "Il faut acheter du pain et du lait.",
        "Je t'appelle quand je sors du bureau.",
        "Ce restaurant est fermé le lundi.",
        "Nous avons reçu votre lettre hier matin.",
        "Le chat dort sur le canapé.",
        "Je suis de nouveau malade cette semaine.",
        "Ils ont repeint la cuisine en blanc.",
        "Le médecin a dit que tout va bien.",
        "Tu as oublié ton parapluie dans la voiture.",
    )
    private val mixed = listOf(
        "On se call demain, what is the point.",
        "Good point, on en parle demain.",
        "Le meeting est at noon dans la grande salle.",
        "I will ask ma mère about the recipe.",
        "Le bullet point est trop long pour la slide.",
        "She said merci and left the room.",
        "On a un new line manager depuis lundi.",
        "The team parle du budget tous les jours.",
    )

    @Test fun unchangedInTheEnglishSetting() = unchanged(french = false)
    @Test fun unchangedInTheFrenchSetting() = unchanged(french = true)

    private fun unchanged(french: Boolean) {
        val all = english + this.french + mixed
        assertEquals(all.joinToString("\n"), all.joinToString("\n") { DictatedPairs.format(it, french) })
    }
}
