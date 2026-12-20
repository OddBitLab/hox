package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCleanupUnitsTest {
    private fun en(text: String) = SpokenCleanup.clean(text, "en")
    private fun fr(text: String) = SpokenCleanup.clean(text, "fr")

    @Test fun englishTitleUnitsReplaceTheWholeName() {
        for ((heard, written) in listOf(
            "I called Dr. Martin, actually no, Dr. Bertrand." to "I called Dr. Bertrand.",
            "I'm meeting the lawyer Mr. Grant, I mean Mr. Perry." to "I'm meeting the lawyer Mr. Perry.",
            "I paid Mrs. Lee, no, Mrs. Kim." to "I paid Mrs. Kim.",
            "I asked Ms. Clark, no, Ms. Doyle about the keys." to "I asked Ms. Doyle about the keys.",
            "We emailed Prof. Reed, no, Prof. Shaw." to "We emailed Prof. Shaw.",
            "I met Mrs. Hill, no, Mrs. Stone." to "I met Mrs. Stone.",
            "The note came from Dr. Adler, no, Dr. Bauer." to "The note came from Dr. Bauer.",
            "I sent the letter to Mr. Fox, I mean Mr. Lane." to "I sent the letter to Mr. Lane.",
            "She called Ms. Young, no, Ms. Bell about the order." to "She called Ms. Bell about the order.",
            "The referral is from Dr. Patel, no, Dr. Nguyen." to "The referral is from Dr. Nguyen.",
            "I thanked Ms. Ford, no, Ms. Hale for the flowers." to "I thanked Ms. Hale for the flowers.",
            "We booked the room with Mr. Cole, no, Mr. Dean." to "We booked the room with Mr. Dean.",
            "The package is for Mrs. Ortiz, no, Mrs. Park." to "The package is for Mrs. Park.",
            "I spoke with Prof. Klein, no, Prof. Weiss." to "I spoke with Prof. Weiss.",
            "The letter goes to Dr. Evans, no, Dr. Turner." to "The letter goes to Dr. Turner.",
            "She asked Mr. Brooks, no, Mr. Hayes." to "She asked Mr. Hayes.",
            "The clinic called Dr. Shah, no, Dr. Rao." to "The clinic called Dr. Rao.",
            "I saw Dr. Kim yesterday, no, Dr. Lee yesterday." to "I saw Dr. Lee yesterday.",
            "I paid Dr. Owen, no, Dr. Price." to "I paid Dr. Price.",
            "We met Dr. Stone, no, Dr. Wells at noon." to "We met Dr. Wells at noon.",
            "They visited Mrs. Ford, no, Mrs. Hale." to "They visited Mrs. Hale.",
            "I sent it to Dr. Smith, no, to Dr. Jones." to "I sent it to Dr. Jones.",
            "I met Maya Chen, no, Jordan Lee." to "I met Jordan Lee.",
            "I met Dr. Maya Chen, no, Dr. Jordan Lee." to "I met Dr. Jordan Lee.",
        )) assertEquals(heard, written, en(heard))
    }

    @Test fun frenchTitleUnitsReplaceTheWholeName() {
        for ((heard, written) in listOf(
            "J'ai appelé M. Martin, non, M. Bertrand." to "J'ai appelé M. Bertrand.",
            "J'ai vu le docteur Martin, non, le docteur Bertrand." to "J'ai vu le docteur Bertrand.",
            "J'ai vu Mme Dupont, non, Mme Durand." to "J'ai vu Mme Durand.",
            "J'ai appelé Mlle Petit, non, Mlle Roux." to "J'ai appelé Mlle Roux.",
            "J'ai reçu Me Leroy, non, Me Moreau." to "J'ai reçu Me Moreau.",
            "J'ai croisé Dr. Bernard, non, Dr. Dubois." to "J'ai croisé Dr. Dubois.",
            "J'ai salué Prof. Simon, non, Prof. Laurent." to "J'ai salué Prof. Laurent.",
            "J'ai téléphoné à M. Girard, non, à M. Lambert." to "J'ai téléphoné à M. Lambert.",
            "J'ai parlé avec Mme Fontaine, non, avec Mme Chevalier." to "J'ai parlé avec Mme Chevalier.",
            "Il a vu le professeur Martin, non, le professeur Durand." to "Il a vu le professeur Durand.",
            "Elle a appelé la directrice Roy, non, la directrice Marchand." to "Elle a appelé la directrice Marchand.",
            "Nous avons reçu le docteur Petit, non, le docteur Grand." to "Nous avons reçu le docteur Grand.",
            "J'ai prévenu M. Robert hier, non, M. Simon hier." to "J'ai prévenu M. Simon hier.",
            "J'ai vu Mme Garnier à midi, non, Mme Faure à midi." to "J'ai vu Mme Faure à midi.",
            "Il a invité Mlle Aubert, non, Mlle Renard." to "Il a invité Mlle Renard.",
            "J'ai contacté M. Perrin, non, M. Vidal pour le devis." to "J'ai contacté M. Vidal pour le devis.",
            "Elle a vu Dr. Marchand, non, Dr. Lemoine." to "Elle a vu Dr. Lemoine.",
            "J'ai appelé le Dr. Roy, non, le Dr. Blanc." to "J'ai appelé le Dr. Blanc.",
            "Nous avons salué le professeur Leroy, non, le professeur Mercier." to "Nous avons salué le professeur Mercier.",
            "J'ai écrit à M. Martin, non, à M. Bertrand." to "J'ai écrit à M. Bertrand.",
            "J'ai parlé au docteur Martin, non, au docteur Bertrand." to "J'ai parlé au docteur Bertrand.",
            "J'ai vu Jean Martin, non, Paul Durand." to "J'ai vu Paul Durand.",
            "J'ai vu M. Jean Martin, non, M. Paul Durand." to "J'ai vu M. Paul Durand.",
        )) assertEquals(heard, written, fr(heard))
    }

    @Test fun englishPlaceUnitsReplaceTheWholePlace() {
        for ((heard, written) in listOf(
            "We'll meet in front of the station, no, in front of the cinema." to "We'll meet in front of the cinema.",
            "He lives on the corner of the street, no, on the corner of the square." to "He lives on the corner of the square.",
            "I put it on top of the fridge, no, on top of the shelf." to "I put it on top of the shelf.",
            "The keys are on top of the table, no, on top of the shelf." to "The keys are on top of the shelf.",
            "We sat in front of the hotel, no, in front of the fountain." to "We sat in front of the fountain.",
            "The shop is next to the bakery, no, next to the bank." to "The shop is next to the bank.",
            "I parked across from the school, no, across from the park." to "I parked across from the park.",
            "She stood in the middle of the room, no, in the middle of the hall." to "She stood in the middle of the hall.",
            "The cat is on top of the cupboard, no, on top of the fridge." to "The cat is on top of the fridge.",
            "He hid in back of the garage, no, in back of the shed." to "He hid in back of the shed.",
            "The label is on the side of the box, no, on the side of the crate." to "The label is on the side of the crate.",
            "The garden is in front of the house, no, in front of the barn." to "The garden is in front of the barn.",
            "The office is at the corner of the street, no, at the corner of the square." to "The office is at the corner of the square.",
            "She lives at the end of the lane, no, at the end of the road." to "She lives at the end of the road.",
            "We waited at the back of the line, no, at the back of the queue." to "We waited at the back of the queue.",
            "The postbox is next to the school, no, next to the library." to "The postbox is next to the library.",
            "The car is across from the cafe, no, across from the church." to "The car is across from the church.",
            "The store is on the corner of the block, no, on the corner of the avenue." to "The store is on the corner of the avenue.",
            "The sign is on the left of the door, no, on the left of the window." to "The sign is on the left of the window.",
            "The number is at the top of the page, no, at the top of the screen." to "The number is at the top of the screen.",
            "The marker is at the bottom of the map, no, at the bottom of the chart." to "The marker is at the bottom of the chart.",
            "The poster is on the front of the fridge, no, on the front of the cupboard." to "The poster is on the front of the cupboard.",
            "The bikes are in back of the store, no, in back of the house." to "The bikes are in back of the house.",
        )) assertEquals(heard, written, en(heard))
    }

    @Test fun frenchPlaceUnitsReplaceTheWholePlace() {
        for ((heard, written) in listOf(
            "On se voit en face de la gare, non, en face du cinéma." to "On se voit en face du cinéma.",
            "Je suis à côté de la poste, non, à côté de la banque." to "Je suis à côté de la banque.",
            "Le magasin est en face de l'école, non, en face de la mairie." to "Le magasin est en face de la mairie.",
            "Le cinéma est à côté de la gare, non, à côté du square." to "Le cinéma est à côté du square.",
            "La boulangerie est au bout de la rue, non, au bout de l'avenue." to "La boulangerie est au bout de l'avenue.",
            "Il habite en face du parc, non, en face de la gare." to "Il habite en face de la gare.",
            "Le bureau est à côté du couloir, non, à côté de la salle." to "Le bureau est à côté de la salle.",
            "La pharmacie est au bout du chemin, non, au bout de la route." to "La pharmacie est au bout de la route.",
            "Le square est en haut de la colline, non, en haut de la rue." to "Le square est en haut de la rue.",
            "Le parking est en bas de l'immeuble, non, en bas de la rue." to "Le parking est en bas de la rue.",
            "La statue est au coin de la place, non, au coin de la rue." to "La statue est au coin de la rue.",
            "Le banc est au milieu du jardin, non, au milieu du parc." to "Le banc est au milieu du parc.",
            "La sortie est à droite de la porte, non, à droite de l'escalier." to "La sortie est à droite de l'escalier.",
            "La cuisine est à gauche du salon, non, à gauche de la chambre." to "La cuisine est à gauche de la chambre.",
            "Le livre est sur le coin de la table, non, sur le coin de l'étagère." to "Le livre est sur le coin de l'étagère.",
            "Le panneau est en face de la poste, non, en face de la banque." to "Le panneau est en face de la banque.",
            "L'entrée est à côté de l'église, non, à côté de l'école." to "L'entrée est à côté de l'école.",
            "La salle est au bout du couloir, non, au bout de la galerie." to "La salle est au bout de la galerie.",
            "Le siège est en haut des escaliers, non, en haut de la tour." to "Le siège est en haut de la tour.",
            "La réserve est en bas du hall, non, en bas de la cave." to "La réserve est en bas de la cave.",
            "Le kiosque est au milieu de la place, non, au milieu du parc." to "Le kiosque est au milieu du parc.",
            "Le magasin est en face d'un parc, non, en face d'une école." to "Le magasin est en face d'une école.",
            "Le magasin est en face de la vieille gare, non, en face de la nouvelle gare." to "Le magasin est en face de la nouvelle gare.",
        )) assertEquals(heard, written, fr(heard))
    }

    @Test fun titlesAndPlacesLeaveOtherProseAlone() {
        for ((lang, prose) in listOf(
            "en" to "He gave it to Mr. Grant, no doubt about it.",
            "en" to "Dr. Martin said no, Dr. Bertrand said yes.",
            "fr" to "Il a vu M. Martin, non sans mal.",
            "fr" to "On est en face de la gare, non loin du cinéma.",
            "en" to "The house in front of the station, no longer in use, is for sale.",
            "en" to "I sent it to Mr. Fox, no doubt about it.",
            "en" to "Ms. Grant said no, Mr. Perry said yes.",
            "en" to "Prof. Reed said no to the offer.",
            "en" to "Mrs. Stone left, no questions asked.",
            "en" to "We asked Dr. Patel, no further questions.",
            "en" to "The lawyer Mr. Dean said no, absolutely not.",
            "en" to "My neighbor Mrs. Hill, no stranger to this, agreed.",
            "en" to "Dr. Young arrived, no worse for wear.",
            "en" to "The shop is in front of the station, no longer open.",
            "en" to "The bench is on top of the hill, no matter the weather.",
            "en" to "The keys are next to the door, no doubt about it.",
            "en" to "We waited at the corner of the street, no further news.",
            "en" to "The house next to the bank, no longer for sale, is empty.",
            "en" to "The sign is on the corner of the square, no questions asked.",
            "en" to "They met in front of the hotel, no harm done.",
            "en" to "The shop across from the park, no longer open, is quiet.",
            "en" to "The box on top of the shelf, no longer needed, is empty.",
            "en" to "The cat is on top of the fridge, no doubt about it.",
            "fr" to "M. Martin a dit non, M. Bertrand a dit oui.",
            "fr" to "J'ai vu M. Martin, non sans difficulté.",
            "fr" to "Le docteur Martin est non loin de la gare.",
            "fr" to "Mme Dupont a répondu non, Mlle Roux a répondu oui.",
            "fr" to "Il a appelé M. Girard non loin du parc.",
            "fr" to "Nous avons vu le professeur Martin, non loin du cinéma.",
            "fr" to "Elle a reçu Mme Fontaine, non sans plaisir.",
            "fr" to "J'ai parlé à M. Lambert, non sans hésiter.",
            "fr" to "Le magasin est en face de la gare, non loin du cinéma.",
            "fr" to "Je suis à côté de la poste, non sans mal.",
            "fr" to "Le magasin est au bout de la rue, non loin de la place.",
            "fr" to "Il habite en face du parc, non sans raison.",
            "fr" to "La maison à côté de la banque, non loin de l'école, est vide.",
            "fr" to "Le cinéma est à côté du marché, non loin de la gare.",
            "fr" to "La pharmacie est au bout du chemin, non sans difficulté.",
            "fr" to "Le banc est au milieu du jardin, non loin de la maison.",
            "fr" to "La sortie est à droite de la porte, non sans raison.",
            "fr" to "La cuisine est à gauche du salon, non loin de la chambre.",
            "fr" to "Le livre est sur le coin de la table, non sans intérêt.",
            "fr" to "L'entrée est à côté de l'église, non sans mal.",
        )) assertEquals(prose, SpokenCleanup.clean(prose, lang))
    }

    @Test fun anOhNoAnswerAtASentenceStartStays() {
        for (text in listOf(
            "Oh, no, Tom, not today.",
            "Would you like to go? Oh, no, Tom, not today.",
            "\"Would you like to go?\" \"Oh, no, Tom, not today.\"",
            "She said, \"Oh, no, Tom, not today.\"",
            "Oh no, I forgot my keys.",
            "Oh, no, I forgot my keys.",
            "Actually, no, Tom, not today.",
            "Oh, actually, no, Tom, not today.",
            "She said, \"Actually, no, Tom, not today.\"",
            "Would you like to go? Oh, actually no, Tom, not today.",
            "No, actually, Tom, not today.",
            "Oh, no, thank you.",
            "Would you like some more? Oh, no, thank you.",
            "\"Oh, no, thank you.\"",
            "\"Oh, no,\" said Tom.",
            "He asked, \"Oh, no, Tom, not today.\"",
        )) assertEquals(text, en(text))
        for (text in listOf(
            "Oh, non, Tom, pas aujourd'hui.",
            "Oh, non, Marie, pas ce soir.",
            "Ah, non, Marie, pas ce soir.",
            "Oh non, Tom, pas aujourd'hui.",
            "Ah non, Marie, pas ce soir.",
            "Non, Tom, pas aujourd'hui.",
            "\"Oh, non, Tom, pas aujourd'hui.\"",
            "\"Oh, non,\" a-t-il dit.",
            "Oh, non, je ne peux pas venir.",
            "Oh, non, ce n'est pas possible.",
            "Ah, non, ce n'est pas possible.",
            "Elle a dit « Oh, non, Marie, pas ce soir. »",
        )) assertEquals(text, fr(text))
    }

    @Test fun anOhNoAfterAWordStillCorrects() {
        for ((heard, written) in listOf(
            "I'll come Monday, oh no, Tuesday." to "I'll come Tuesday.",
            "We meet Friday, oh no, Saturday." to "We meet Saturday.",
            "I'll come Monday, oh no Tuesday." to "I'll come Tuesday.",
            "I sent it to Denver, oh no, Dallas." to "I sent it to Dallas.",
            "The package went to Denver, oh no, Dallas." to "The package went to Dallas.",
            "We meet Friday, oh no, Saturday at noon." to "We meet Saturday at noon.",
            "Book it for Monday, oh no, Tuesday, please." to "Book it for Tuesday, please.",
        )) assertEquals(heard, written, en(heard))
        for ((heard, written) in listOf(
            "Je viens lundi, oh non, mardi." to "Je viens mardi.",
            "On se voit vendredi, oh non, samedi." to "On se voit samedi.",
            "Il en reste quatre, oh non, cinq." to "Il en reste cinq.",
            "Je le prends en rouge, oh non, en bleu." to "Je le prends en bleu.",
            "La réunion est en mars, oh non, en avril." to "La réunion est en avril.",
            "J'arrive lundi, oh non, mardi." to "J'arrive mardi.",
            "On part demain, oh non, après-demain." to "On part après-demain.",
            "Je passe à Paris, oh non, à Lyon." to "Je passe à Lyon.",
        )) assertEquals(heard, written, fr(heard))
    }

    @Test fun noThatIsADeterminerAfterAnOpeningPhraseStays() {
        for (text in listOf(
            "After Monday, no U.S. team may enter the hall.",
            "Before Easter, no U.K. shop sells it.",
            "Before Easter, no U.S. team may enter the hall.",
            "After Monday, no U.K. shop sells it.",
            "Since Easter, no E.U. law applies.",
        )) assertEquals(text, en(text))
    }

    @Test fun repeatedWordsNeverJoinTwoSentences() {
        for (text in listOf(
            "Vous avez un nez... Un nez... Très grand.",
            "Vous avez un nez... Un nez... très grand.",
            "Un nez... Un nez... Très grand.",
        )) assertEquals(text, fr(text))
    }

    @Test fun moreAnswersAtSentenceStartsStay() {
        for (text in listOf(
            "Oh, no, Sam, not tonight.",
            "Oh no, Sam, not tonight.",
            "No, Sam, not tonight.",
            "Would you like to stay? Oh, no, Sam, not tonight.",
            "\"Would you like to stay?\" \"Oh, no, Sam, not tonight.\"",
            "She said, \"Oh, no, Sam, not tonight.\"",
            "Oh, no! I forgot my keys.",
            "Oh, no, no, Sam, not tonight.",
            "Actually, no, Sam, not tonight.",
            "Oh, actually, no, Sam, not tonight.",
        )) assertEquals(text, en(text))
        for (text in listOf(
            "Oh, non, Luc, pas ce soir.",
            "Oh non, Luc, pas ce soir.",
            "Non, Luc, pas ce soir.",
            "Vous voulez venir ? Oh, non, Luc, pas ce soir.",
            "\"Vous voulez venir ?\" \"Oh, non, Luc, pas ce soir.\"",
            "Elle a dit « Oh, non, Luc, pas ce soir. »",
            "Oh, non ! Je ne peux pas venir.",
            "Oh, non non, Luc, pas ce soir.",
            "Oh, non, non, Luc, pas ce soir.",
            "Ah, non, Luc, pas ce soir.",
            "Oh, non, je ne peux pas venir.",
        )) assertEquals(text, fr(text))
    }

    @Test fun answersKeepTheirSentenceMarks() {
        for (text in listOf(
            "Vous avez un nez. Un nez. Très grand.",
            "« Vous avez un nez... Un nez... Très grand. »",
            "Un nez ! Un nez ! Très grand.",
        )) assertEquals(text, fr(text))
    }
}
