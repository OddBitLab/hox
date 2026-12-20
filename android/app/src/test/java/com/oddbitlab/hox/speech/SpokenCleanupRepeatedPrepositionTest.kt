package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCleanupRepeatedPrepositionTest {
    private fun en(text: String) = SpokenCleanup.clean(text, "en")
    private fun fr(text: String) = SpokenCleanup.clean(text, "fr")

    @Test fun englishRepeatedPrepositionsReplaceTheGroup() {
        for ((heard, written) in listOf(
            "The shop closes at 6, no wait, at 6:30." to "The shop closes at 6:30.",
            "Send it before Tuesday, I mean, before Thursday evening." to "Send it before Thursday evening.",
            "The bus leaves at five o'clock, sorry, at six o'clock today." to "The bus leaves at six o'clock today.",
            "We need six, no, sorry, nine plates for tonight." to "We need nine plates for tonight.",
            "The meeting starts at 9, no, at 9:45 in the blue room." to "The meeting starts at 9:45 in the blue room.",
            "We should book it for Monday, I mean, for Tuesday morning." to "We should book it for Tuesday morning.",
            "She arrives on Friday, no, on Saturday afternoon." to "She arrives on Saturday afternoon.",
            "The parcel is from the shop, no, from the market on the corner." to "The parcel is from the market on the corner.",
            "He works in the kitchen, no, in the garage." to "He works in the garage.",
            "I paid twenty, no, sorry, thirty pounds." to "I paid thirty pounds.",
            "The train departs at 7, I mean, at 7:15 tomorrow." to "The train departs at 7:15 tomorrow.",
            "The tour ends in April, no, in May." to "The tour ends in May.",
            "The keys are under the mat, no, under the rug." to "The keys are under the rug.",
            "Leave it after lunch, no, after dinner." to "Leave it after dinner.",
            "We'll stay until Friday, no, until Saturday." to "We'll stay until Saturday.",
        )) assertEquals(heard, written, en(heard))
    }

    @Test fun englishNewSentencesAfterTheRepairStay() {
        for (text in listOf(
            "It opens at 6, no, at 6 nobody is there.",
            "We have six, no, nine is too many.",
            "Is it at five or rather at six?",
            "We leave from Paris, no flights leave from Lyon.",
            "He sat at the table, no, at the sight of her he stood up.",
            "The shop closes at 6, no, at 6:30 the staff leave.",
            "Send it before Tuesday, I mean, before Thursday the office closes.",
            "We meet at the station, no, at the cafe we waited last time.",
            "The train leaves at 7, I mean, at 7:15 it starts boarding.",
            "She works in the kitchen, no, in the garage the tools are kept.",
            "He drove to the office, no, to the gym he goes every day.",
            "The tour ends in April, no, in May the tickets go on sale.",
            "Meet me by the fountain, no, by the library the benches are new.",
            "We'll stay until Friday, no, until Saturday we have no room.",
            "The parcel is from the shop, no, from the market it was sent.",
        )) assertEquals(text, text, en(text))
    }

    @Test fun frenchRepeatedPrepositionsReplaceTheGroup() {
        for ((heard, written) in listOf(
            "Le magasin ferme à 18h15, non, à 18h45." to "Le magasin ferme à 18h45.",
            "Rends le livre avant mardi, je veux dire, avant jeudi soir." to "Rends le livre avant jeudi soir.",
            "Les travaux finissent fin avril, non, fin mai." to "Les travaux finissent fin mai.",
            "Je pars de Nantes, non pardon, de Rennes demain." to "Je pars de Rennes demain.",
            "Le train part à 8h, non, à 9h." to "Le train part à 9h.",
            "La réunion est dans la salle, non, dans le bureau." to "La réunion est dans le bureau.",
            "Je vais en France, non, en Espagne au printemps." to "Je vais en Espagne au printemps.",
            "Le colis vient de Lyon, non, de Lille demain." to "Le colis vient de Lille demain.",
            "Nous partons pour Paris, non, pour Lyon lundi." to "Nous partons pour Lyon lundi.",
            "Le livre est sur la table, non, sur l'étagère." to "Le livre est sur l'étagère.",
            "Il travaille chez Paul, non, chez Marie." to "Il travaille chez Marie.",
            "La fête est en juin, non, en juillet." to "La fête est en juillet.",
            "Le cours commence à 14h, non, à 14h30." to "Le cours commence à 14h30.",
            "Elle arrive après lundi, non, après mardi matin." to "Elle arrive après mardi matin.",
            "Je pars début juin, non, début juillet." to "Je pars début juillet.",
        )) assertEquals(heard, written, fr(heard))
    }

    @Test fun frenchNewSentencesAfterTheRepairStay() {
        for (text in listOf(
            "Je viens à 18h, non, à 18h je travaille.",
            "Je viens lundi, non, mardi je travaille.",
            "Je viens à 18h, non, à 18h30 je travaille.",
            "Le magasin ferme à 18h15, non, à 18h45 les employés partent.",
            "Je passe à Paris, non, à Lyon je pars demain.",
            "Je pars de Nantes, non, de Rennes demain je travaille.",
            "Le livre est sur la table, non, dans le bureau.",
            "Je passe à Paris, non, à Lyon aussi.",
            "Je ne passe pas à Paris, non, à Lyon.",
            "Je passe à Paris, non, à Lyon je ne sais plus.",
            "C'est à Paris, non, à mon avis c'est à Lyon.",
            "Il part en retard, non, en général il part tôt.",
            "Tu préfères le rouge, ou plutôt le bleu ?",
            "Le magasin est en face de la gare, non loin du cinéma.",
            "Les travaux finissent fin avril, non, fin mai les ouvriers partent.",
        )) assertEquals(text, text, fr(text))
    }

    @Test fun timeWordCorrectionsWorkInBothDirections() {
        for ((heard, written) in listOf(
            "on se voit à midi, non, à 13h" to "on se voit à 13h",
            "On se voit à midi, non, à 13h." to "On se voit à 13h.",
            "Le rendez-vous est à 14h, non, à midi." to "Le rendez-vous est à midi.",
            "On se voit à minuit, non, à 1h." to "On se voit à 1h.",
            "Le train arrive à 23h, non, à minuit." to "Le train arrive à minuit.",
            "On se voit à midi, non, à minuit." to "On se voit à minuit.",
            "On se voit à midi, non, 13h." to "On se voit à 13h.",
            "On se voit à 14h, non, midi." to "On se voit à midi.",
            "On se voit à 14 heures, non, à midi." to "On se voit à midi.",
            "On se voit à midi, non, à 14 heures." to "On se voit à 14 heures.",
        )) assertEquals(heard, written, fr(heard))
        for ((heard, written) in listOf(
            "at noon, no, at 2pm" to "at 2pm",
            "We meet at noon, no, at 2pm." to "We meet at 2pm.",
            "We meet at 2pm, no, at noon." to "We meet at noon.",
            "The shift ends at midnight, no, at 1am." to "The shift ends at 1am.",
            "The train arrives at 11pm, no, at midnight." to "The train arrives at midnight.",
            "We meet at noon, no, at midnight." to "We meet at midnight.",
            "We meet at noon, no, at 2 pm." to "We meet at 2 pm.",
            "We meet at 2 pm, no, at noon." to "We meet at noon.",
            "The bus leaves at five o'clock, sorry, at noon today." to "The bus leaves at noon today.",
            "We meet at noon, no, 2pm." to "We meet at 2pm.",
            "We meet at 2pm, no, noon." to "We meet at noon.",
            "We meet at 3 pm, no, at 4:30." to "We meet at 4:30 pm.",
        )) assertEquals(heard, written, en(heard))
        for (prose in listOf(
            "Il va à Paris, non, à midi.",
            "Il part à midi, non, à pied il vient.",
            "Il a mangé, non, à midi.",
        )) assertEquals(prose, prose, fr(prose))
        for (prose in listOf(
            "We meet at the station, no, at noon.",
            "We leave at noon, no, by bus it is faster.",
        )) assertEquals(prose, prose, en(prose))
    }
}
