package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** French list and line-break rules, plus English and Spanish regression cases. */
class SpokenListsFrenchTest {
    private fun fr(text: String) = SpokenLists.format(text, "fr")

    @Test fun frenchTableMatchesAllFrenchCodes() {
        val expected = "1. Le pain\n2. Le lait"
        val text = "Premièrement le pain, deuxièmement le lait."
        assertEquals(expected, SpokenLists.format(text, "fr"))
        assertEquals(expected, SpokenLists.format(text, "fr-FR"))
        assertEquals(expected, SpokenLists.format(text, "fr_CA"))
    }

    @Test fun ordinalsWithLeadInAndTail() {
        assertEquals(
            "Il faut acheter:\n1. Du pain\n2. Du lait\n3. Des œufs\nMerci.",
            fr("Il faut acheter, premièrement du pain, deuxièmement du lait et troisièmement des œufs. Merci."),
        )
    }

    @Test fun ordinalsWithoutPunctuation() {
        assertEquals("1. Le pain\n2. Le lait", fr("premièrement le pain deuxièmement le lait"))
        assertEquals("1. Un\n2. Deux", fr("premièrement un deuxièmement deux"))
    }

    @Test fun oneOrdinalMarkerIsUnchanged() {
        assertEquals("Premièrement, je ne suis pas d'accord.", fr("Premièrement, je ne suis pas d'accord."))
    }

    @Test fun lineBreaks() {
        assertEquals("Bonjour\nje serai en retard.", fr("Bonjour, nouvelle ligne, je serai en retard."))
        assertEquals("Bonjour.\n\nMerci.", fr("Bonjour. Nouveau paragraphe Merci."))
        assertEquals("Bonjour\nMerci.", fr("Bonjour, saut de ligne, Merci."))
        assertEquals("Bonjour\nMerci.", fr("Bonjour, retour à la ligne, Merci."))
        assertEquals("Bonjour\nMerci.", fr("Bonjour, retour a la ligne, Merci."))
    }

    @Test fun lineBreakNounsStayProse() {
        assertEquals("Une nouvelle ligne de métro.", fr("Une nouvelle ligne de métro."))
        assertEquals("La nouvelle ligne est ouverte.", fr("La nouvelle ligne est ouverte."))
        assertEquals("Il y a un nouveau paragraphe dans le contrat.", fr("Il y a un nouveau paragraphe dans le contrat."))
        assertEquals("Pêche à la ligne.", fr("Pêche à la ligne."))
        assertEquals("Point à la ligne.", fr("Point à la ligne."))
        assertEquals("Cette nouvelle ligne me plaît.", fr("Cette nouvelle ligne me plaît."))
        assertEquals("Chaque nouveau paragraphe compte.", fr("Chaque nouveau paragraphe compte."))
        assertEquals("Ma nouvelle ligne préférée.", fr("Ma nouvelle ligne préférée."))
        assertEquals("Le retour à la ligne est automatique.", fr("Le retour à la ligne est automatique."))
        assertEquals("Un saut de ligne suffit.", fr("Un saut de ligne suffit."))
        assertEquals("De nouvelles lignes de bus.", fr("De nouvelles lignes de bus."))
    }

    @Test fun ordinalPhrases() {
        assertEquals("1. Le pain\n2. Le lait", fr("En premier lieu le pain, en deuxième lieu le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("En premier lieu le pain. En second lieu le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premier point: le pain, deuxième point: le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premier point: le pain. Second point: le lait."))
        assertEquals("1. Le pain\n2. Le lait\n3. Les œufs",
            fr("En premier lieu le pain, en deuxième lieu le lait, en troisième lieu les œufs."))
        assertEquals("1. Le pain\n2. Le lait\n3. Les œufs",
            fr("Premier point le pain, deuxième point le lait, troisième point les œufs."))
    }

    @Test fun bareOrdinalsNeedCommaOrColon() {
        assertEquals("1. Le pain\n2. Le lait", fr("Premier, le pain. Deuxième, le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premier: le pain, deuxième: le lait."))
        assertEquals("Le premier jour, le deuxième jour étaient longs.",
            fr("Le premier jour, le deuxième jour étaient longs."))
        assertEquals("C'était la première fois.", fr("C'était la première fois."))
        assertEquals("Le Premier ministre est arrivé.", fr("Le Premier ministre est arrivé."))
        assertEquals("Première fois, deuxième chance.", fr("Première fois, deuxième chance."))
        assertEquals("Le premier, le deuxième et le troisième.", fr("Le premier, le deuxième et le troisième."))
    }

    @Test fun longAdverbs() {
        assertEquals("1. Le pain\n2. La viande\n3. Le lait",
            fr("Premièrement le pain, secondement la viande, troisièmement le lait."))
        assertEquals("1. Un\n2. Deux\n3. Trois\n4. Quatre\n5. Cinq",
            fr("Premièrement un, deuxièmement deux, troisièmement trois, quatrièmement quatre, cinquièmement cinq."))
        assertEquals("1. Le pain\n2. Le lait", fr("1er le pain, 2e le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("1er: le pain, 2ème: le lait."))
        assertEquals("Je suis allé au 1er étage.", fr("Je suis allé au 1er étage."))
        assertEquals("Habite au 2e étage.", fr("Habite au 2e étage."))
    }

    @Test fun keywordsWithNumbers() {
        assertEquals("1. Le pain\n2. Le lait", fr("Numéro un, le pain. Numéro deux, le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Numéro 1, le pain. Numéro 2, le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Point un: le pain. Point deux: le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Étape une: le pain. Étape deux: le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Étape un: le pain. Étape deux: le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Étape 1: le pain. Étape 2: le lait."))
        assertEquals("Numéro de téléphone.", fr("Numéro de téléphone."))
        assertEquals("Au point un du contrat.", fr("Au point un du contrat."))
    }

    @Test fun bareCardinals() {
        assertEquals("1. Le pain\n2. Le lait", fr("Un, le pain. Deux, le lait."))
        assertEquals("Un, deux, trois, partez.", fr("Un, deux, trois, partez."))
        assertEquals("Une, deux, trois.", fr("Une, deux, trois."))
    }

    @Test fun finalsEndLists() {
        assertEquals("1. Le pain\n2. Le lait\n3. Le fromage",
            fr("Premièrement, le pain. Deuxièmement, le lait. Enfin, le fromage."))
        assertEquals("1. Le pain\n2. Le lait\n3. Le fromage",
            fr("Premièrement, le pain. Deuxièmement, le lait. Pour finir, le fromage."))
        assertEquals("1. Le pain\n2. Le lait\n3. Le fromage",
            fr("Premièrement le pain, deuxièmement le lait, finalement le fromage."))
        assertEquals("1. Le pain\n2. Le lait\n3. Le fromage",
            fr("Premièrement, le pain. Deuxièmement, le lait. En dernier lieu, le fromage."))
        assertEquals("1. Le pain\n2. Le lait\n3. Le fromage",
            fr("Premièrement, le pain. Deuxièmement, le lait. Pour terminer, le fromage."))
    }

    @Test fun enfinAsFillerStaysProse() {
        assertEquals("Enfin bref, je suis parti.", fr("Enfin bref, je suis parti."))
        assertEquals("Enfin, bref, je suis parti.", fr("Enfin, bref, je suis parti."))
        assertEquals("Enfin, je suis parti.", fr("Enfin, je suis parti."))
        assertEquals("Enfin, voilà le résultat.", fr("Enfin, voilà le résultat."))
        assertEquals("Enfin, c'est fini.", fr("Enfin, c'est fini."))
        assertEquals("Enfin, j'ai compris.", fr("Enfin, j'ai compris."))
        assertEquals("Il fait enfin beau.", fr("Il fait enfin beau."))
    }

    @Test fun bulletsSaidTwice() {
        assertEquals("- Le pain\n- Le lait", fr("Tiret le pain. Tiret le lait."))
        assertEquals("- Le pain\n- Le lait", fr("Puce le pain. Puce le lait."))
        assertEquals("- Le pain\n- Le lait", fr("Nouvelle puce le pain. Nouvelle puce le lait."))
        assertEquals("- Le pain\n- Le lait", fr("Point suivant: le pain. Point suivant: le lait."))
        assertEquals("- Le pain\n- Le lait", fr("Élément suivant: le pain. Élément suivant: le lait."))
        assertEquals("- Le pain\n- Le lait", fr("Prochain point: le pain. Prochain point: le lait."))
    }

    @Test fun barePuceBeforeItemsMakesAList() {
        val cases = listOf(
            ("Puce gonfler les ballons, puce commander la pizza, puce inviter Léa." to
                "- Gonfler les ballons\n- Commander la pizza\n- Inviter Léa"),
            ("Voici ce qu'il faut pour la fête. Puce gonfler les ballons, puce commander la pizza, puce inviter Léa." to
                "Voici ce qu'il faut pour la fête.\n- Gonfler les ballons\n- Commander la pizza\n- Inviter Léa"),
            ("Puce ferme la porte, puce éteins la lumière, puce n'oublie pas les clés !" to
                "- Ferme la porte\n- Éteins la lumière\n- N'oublie pas les clés !"),
            ("Puce qui conduit ? Puce qui paye l'essence ?" to
                "- Qui conduit ?\n- Qui paye l'essence ?"),
            ("Puce prendre le sac, puce vérifier les clés." to
                "- Prendre le sac\n- Vérifier les clés"),
            ("Pour la rentrée, puce acheter les cahiers, puce couvrir les livres." to
                "Pour la rentrée:\n- Acheter les cahiers\n- Couvrir les livres"),
            ("Puce, le pain. Puce, le lait." to "- Le pain\n- Le lait"),
            ("Puce ouvrir la porte, puce fermer la fenêtre." to "- Ouvrir la porte\n- Fermer la fenêtre"),
            ("Puce envoyer le dossier, puce répondre au mail." to
                "- Envoyer le dossier\n- Répondre au mail"),
            ("Avant de partir. Puce fermer le gaz, puce éteindre les lampes." to
                "Avant de partir.\n- Fermer le gaz\n- Éteindre les lampes"),
            ("Puce où aller, puce quand partir ?" to "- Où aller\n- Quand partir ?"),
            ("Puce pense à Léa, puce appelle Marc." to "- Pense à Léa\n- Appelle Marc"),
            ("Il faut: puce laver les sols, puce ranger les outils." to
                "Il faut:\n- Laver les sols\n- Ranger les outils"),
        )
        assertEquals(13, cases.size)
        val failures = cases.mapNotNull { (input, expected) ->
            val actual = fr(input)
            if (actual == expected) null else "input=<$input> expected=<$expected> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun barePuceProseAndNicknamesStayUnchanged() {
        val sentences = listOf(
            "Puce électronique défectueuse. Le client a appelé hier. Puce GPS absente.",
            "La puce, la nouvelle puce et l'ancienne puce sont là.",
            "Ma puce, viens ici. Ma puce, dépêche-toi.",
            "Puce, viens manger ! Puce, descends !",
            "Le chien a une puce, une puce de plus.",
            "Une puce électronique.",
            "Les puces sautent.",
            "Puce audio défectueuse. Le technicien arrive. Puce vidéo absente.",
            "Puce magnétique absente. Puce optique défectueuse.",
            "La puce du chat contient le numéro 12.",
            "Il s'agit d'une puce électronique et d'une puce RFID.",
            "Cette carte intègre une petite puce audio et une ancienne puce vidéo.",
            "Puce, ferme la porte ! Puce, éteins la lumière !",
            "Puce pour la maison. Puce pour le bureau.",
            "Puce n'est pas électronique. Puce n'est pas chère.",
            "Puce sans fil. Puce sans pile.",
        )
        assertEquals(16, sentences.size)
        val failures = sentences.mapNotNull { sentence ->
            val actual = fr(sentence)
            if (actual == sentence) null else "input=<$sentence> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun spokenBarePuceListsComeOutRightInPolishedStyle() {
        assertEquals(
            "Voici ce qu'il faut pour la fête.\n- Gonfler les ballons.\n- Commander la pizza.\n- Inviter Léa.",
            polishedFrWithPunctuation(
                "Voici ce qu'il faut pour la fête. Puce gonfler les ballons, puce commander la pizza, puce inviter Léa."),
        )
        assertEquals(
            "- Ferme la porte.\n- Éteins la lumière.\n- N'oublie pas les clés\u202f!",
            polishedFrWithPunctuation("Puce ferme la porte, puce éteins la lumière, puce n'oublie pas les clés !"),
        )
        assertEquals(
            "- Qui conduit\u202f?\n- Qui paye l'essence\u202f?",
            polishedFrWithPunctuation("Puce qui conduit ? Puce qui paye l'essence ?"),
        )
    }

    @Test fun bulletNounsAndKeystrokesStayProse() {
        assertEquals("Une puce électronique.", fr("Une puce électronique."))
        assertEquals("La puce du chat.", fr("La puce du chat."))
        assertEquals("Les puces sautent.", fr("Les puces sautent."))
        assertEquals("Tiret du bas.", fr("Tiret du bas."))
        assertEquals("Tiret du 6.", fr("Tiret du 6."))
        assertEquals("Le tiret du bas.", fr("Le tiret du bas."))
    }

    @Test fun connectorsAtItemEndsAreDropped() {
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, deuxièmement le lait et."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, deuxièmement le lait puis."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, deuxièmement le lait ensuite."))
        assertEquals("1. Le pain\n2. Le lait aussi", fr("Premièrement le pain, deuxièmement le lait aussi."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, deuxièmement le lait et puis."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, deuxièmement le lait ou."))
        assertEquals("1. Le pain et le lait\n2. Le fromage",
            fr("Un, le pain et le lait. Deux, le fromage."))
    }

    @Test fun bothApostrophesMatch() {
        assertEquals("1. C’est le pain\n2. C’est le lait",
            fr("Premièrement, c’est le pain, deuxièmement, c’est le lait."))
        assertEquals("1. C'est le pain\n2. C'est le lait",
            fr("Premièrement, c'est le pain, deuxièmement, c'est le lait."))
    }

    @Test fun abbreviationsStayProse() {
        assertEquals("Mme Dupont est là.", fr("Mme Dupont est là."))
        assertEquals("Mlle Martin arrive.", fr("Mlle Martin arrive."))
        assertEquals("Env. 3 euros.", fr("Env. 3 euros."))
    }

    @Test fun ordinaryFrenchSentencesStayUnchanged() {
        val sentences = listOf(
            "Rendez-vous le 1er mai à midi.",
            "Le 2e étage est fermé.",
            "J'ai payé 3,50 euros.",
            "Il est 10:30.",
            "un, deux, trois, partez",
            "La la la, la la la.",
            "D'une part, il fait beau, d'autre part il y a du vent.",
            "Le match s'est terminé deux à un.",
            "Le score est de trois à deux.",
            "Le Premier ministre a parlé.",
            "Premier ministre de l'Économie.",
            "Numéro de téléphone: 06 12 34 56 78.",
            "Au point un du contrat, il est question de délais.",
            "Le premier point du contrat est clair.",
            "Le deuxième point est plus difficile.",
            "Le pain est bon, le lait aussi.",
            "J'ai acheté du pain et du lait.",
            "Il fait très froid aujourd'hui.",
            "Nous irons à la plage demain.",
            "Les élèves ont fini leurs devoirs.",
            "Ma sœur habite à Lyon.",
            "Le train part à huit heures.",
            "Cette recette demande trois œufs.",
            "Le prix est de dix euros.",
            "Bonjour, comment allez-vous?",
            "Je ne sais pas ce que tu veux.",
            "Un point, c'est tout.",
            "À la ligne suivante, il y a une erreur.",
            "Le tiret est un signe de ponctuation.",
            "Une nouvelle puce apparaît.",
            "Le premier jour, le deuxième jour étaient longs.",
            "C'était la première fois.",
            "Il y a un nouveau paragraphe dans le contrat.",
            "Pêche à la ligne.",
            "Point à la ligne.",
            "Enfin, je ne sais pas.",
            "Finalement, il est parti.",
        )
        for (sentence in sentences) assertEquals(sentence, fr(sentence))
    }

    @Test fun aMarkerBeforeASpacedColonLeavesNoColon() {
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement\u00a0: le pain. Deuxièmement\u202f: le lait."))
    }

    @Test fun anItemNeverEndsInQue() {
        val sentence = "Il a dit non parce que, en premier lieu, elle était trop chère et que, en second lieu, elle était trop loin."
        assertEquals(sentence, fr(sentence))
    }

    @Test fun englishSentencesStayUnchanged() {
        val sentences = listOf(
            "I bought apples, bananas and oranges.",
            "The first day was long.",
            "She won first place.",
            "A new line of shoes arrived.",
            "Meet me at 10:30.",
        )
        for (sentence in sentences) assertEquals(sentence, SpokenLists.format(sentence, "en"))
    }

    @Test fun spanishSentencesStayUnchanged() {
        val sentences = listOf(
            "Compré pan, leche y huevos.",
            "Una nueva línea de metro.",
            "El primer día fue largo.",
            "Necesito un número de teléfono.",
            "La viñeta es bonita.",
            "Llegamos a las diez y media.",
        )
        for (sentence in sentences) assertEquals(sentence, SpokenLists.format(sentence, "es"))
    }

    @Test fun bulletsRequireClauseStartAndBlockElidedDeterminers() {
        assertEquals(
            "Il s'agit d'une puce électronique et d'une puce RFID.",
            fr("Il s'agit d'une puce électronique et d'une puce RFID."),
        )
        assertEquals(
            "Il parle d'une nouvelle puce M4 et d'une nouvelle puce M5.",
            fr("Il parle d'une nouvelle puce M4 et d'une nouvelle puce M5."),
        )
        assertEquals(
            "D'une puce de sécurité, d'une puce réseau.",
            fr("D'une puce de sécurité, d'une puce réseau."),
        )
        assertEquals(
            "Il n'a qu'une puce, et elle n'a qu'une nouvelle puce.",
            fr("Il n'a qu'une puce, et elle n'a qu'une nouvelle puce."),
        )
        assertEquals(
            "Apple utilise sa propre puce M4 et Qualcomm sa propre puce Snapdragon.",
            fr("Apple utilise sa propre puce M4 et Qualcomm sa propre puce Snapdragon."),
        )
        assertEquals(
            "Cette carte intègre une petite puce audio et une ancienne puce vidéo.",
            fr("Cette carte intègre une petite puce audio et une ancienne puce vidéo."),
        )
        assertEquals(
            "Le module sans puce coûte moins cher et le capteur avec puce marche mieux.",
            fr("Le module sans puce coûte moins cher et le capteur avec puce marche mieux."),
        )
        assertEquals(
            "On a commandé une deuxième nouvelle puce optique et une autre nouvelle puce thermique.",
            fr("On a commandé une deuxième nouvelle puce optique et une autre nouvelle puce thermique."),
        )
        assertEquals(
            "Liste :\n- Vérifier les câbles\n- Tester le son",
            fr("Liste : puce vérifier les câbles, puce tester le son."),
        )
        assertEquals(
            "Courses :\n- Pain\n- Lait",
            fr("Courses :\nnouvelle puce pain\nnouvelle puce lait"),
        )
    }

    @Test fun connectorOnlyItemsAreNotLists() {
        val sentences = listOf(
            "Premièrement et deuxièmement, il faut relire.",
            "Un, et deux, font trois.",
            "Premièrement puis deuxièmement, on verra demain.",
            "Premièrement et puis deuxièmement, on décide.",
            "Premièrement ou deuxièmement, choisis.",
        )
        for (sentence in sentences) assertEquals(sentence, fr(sentence))
    }

    @Test fun lineBreaksBlockedAfterPrepositionsAndElidedDeterminers() {
        val sentences = listOf(
            "Le texte s'affiche sans saut de ligne.",
            "Le message s'envoie avec retour à la ligne.",
            "Il faut une touche pour nouveau paragraphe.",
            "Les champs sont séparés par saut de ligne.",
            "Ajoute un espace dans nouvelle ligne.",
            "On reste sur nouvelle ligne pour ce bloc.",
            "On passe à retour à la ligne ici.",
            "Regarde sous nouvelle ligne pour la suite.",
            "Il parle d'un saut de ligne.",
            "Il parle d'une nouvelle ligne.",
            "Ce n'est qu'une nouvelle ligne.",
            "Ce n'est qu'un nouveau paragraphe.",
            "Il garde l'un saut de ligne.",
            "Pas d'autre nouvelle ligne.",
        )
        for (sentence in sentences) assertEquals(sentence, fr(sentence))
    }

    @Test fun lineBreaksBlockedInsideQuotesAndAfterColonDescriptions() {
        val unchanged = listOf(
            "Bug : saut de ligne cassé.",
            "Erreur : retour à la ligne impossible.",
            "Option : nouvelle ligne automatique.",
            "Bug: saut de ligne Windows.",
            "Note : nouveau paragraphe.",
            "Il faut dire «\u00a0nouvelle ligne\u00a0».",
            "Il dit \"saut de ligne\" pour continuer.",
            "Il lit “retour à la ligne” dans le guide.",
        )
        for (sentence in unchanged) assertEquals(sentence, fr(sentence))
        assertEquals("Voici le message :\nmerci.", fr("Voici le message : nouvelle ligne, merci."))
        assertEquals("Il dit « bonjour »\nmerci.", fr("Il dit « bonjour » nouvelle ligne merci."))
    }

    @Test fun lineBreaksWorkAfterNonDeterminerApostropheWords() {
        assertEquals("Merci d'avance\nbonne journée.", fr("Merci d'avance nouvelle ligne bonne journée."))
        assertEquals("Je suis d'accord\non commence demain.", fr("Je suis d'accord nouvelle ligne on commence demain."))
        assertEquals("J'arrive\nouvre la porte.", fr("J'arrive nouvelle ligne ouvre la porte."))
        assertEquals(
            "On se retrouve à l'école\n\nn'oublie pas le sac.",
            fr("On se retrouve à l'école nouveau paragraphe n'oublie pas le sac."),
        )
        assertEquals("C'est prêt\ntu peux venir.", fr("C'est prêt saut de ligne tu peux venir."))
    }

    @Test fun subordinateLeadsAndQueItemStartsStayProse() {
        val unchanged = listOf(
            "Je veux que premièrement tu lises et deuxièmement que tu écrives.",
            "Il n'est pas venu parce que, premièrement, il pleuvait et, deuxièmement, il était tard.",
            "Si premièrement tu viens et deuxièmement tu aides, on finira tôt.",
            "Quand premièrement je pars et deuxièmement j'arrive, je t'appelle.",
            "Puisque premièrement tu sais et deuxièmement tu peux, fais-le.",
            "Premièrement, tu lises. Deuxièmement, que tu écrives.",
            "Il faut premièrement qu'il lise et deuxièmement qu'il écrive.",
        )
        for (sentence in unchanged) assertEquals(sentence, fr(sentence))
        assertEquals(
            "1. Décider quand\n2. Décider comment",
            fr("Premièrement, décider quand. Deuxièmement, décider comment."),
        )
        assertEquals(
            "Je ne sais pas quand.\n1. Le pain\n2. Le lait",
            fr("Je ne sais pas quand. Premièrement, le pain. Deuxièmement, le lait."),
        )
    }

    @Test fun digitOrdinalsBeforeNounsAndGenitiveMarkersStayProse() {
        val unchanged = listOf(
            "1er trimestre : 12. 2e trimestre : 14.",
            "1er mai, fête du travail. 2e mai, repos.",
            "1er arrondissement, Louvre. 2e arrondissement, Bourse.",
            "1er groupe : les verbes. 2e groupe : les verbes.",
            "1er set : gagné. 2e set : perdu.",
            "1er semestre : calme. 2e semestre : chargé.",
            "1er degré, 2e degré.",
            "1re année : math. 2e année : physique.",
            "Premier point du contrat : les délais. Deuxième point du contrat : le prix.",
            "Numéro 1 des ventes en France. Numéro 2 en Europe.",
            "Étape 1 du projet : analyse. Étape 2 du projet : code.",
            "Numéro 1 d'origine. Numéro 2 de rechange.",
            "Premier point d'entrée : la porte. Deuxième point d'entrée : le garage.",
            "Point 1 de la réunion. Point 2 de la réunion.",
        )
        for (sentence in unchanged) assertEquals(sentence, fr(sentence))
        assertEquals("1. Le pain\n2. Le lait", fr("1er : le pain. 2e : le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("1ère : le pain. 2ème : le lait."))
        assertEquals("1. Des pommes\n2. Des poires", fr("Numéro 1 : des pommes. Numéro 2 : des poires."))
    }

    @Test fun finalsMustDirectlyContinueTheLastItem() {
        assertEquals(
            "1. Le pain\n2. Le lait\nJ'ai fini les courses. Finalement, le magasin était fermé.",
            fr("Premièrement, le pain. Deuxièmement, le lait. J'ai fini les courses. Finalement, le magasin était fermé."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\n\nFinalement, le magasin était fermé.",
            fr("Premièrement, le pain. Deuxièmement, le lait.\n\nFinalement, le magasin était fermé."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\nTout est prêt. Pour finir, on ferme.",
            fr("Premièrement, le pain. Deuxièmement, le lait. Tout est prêt. Pour finir, on ferme."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\nIl pleut ! Enfin, le soleil.",
            fr("Premièrement, le pain. Deuxièmement, le lait. Il pleut ! Enfin, le soleil."),
        )
        assertEquals(
            "1. Le pain\n2. Acheter par ex. des pommes\n3. Du fromage",
            fr("Premièrement, le pain. Deuxièmement, acheter par ex. des pommes. Finalement, du fromage."),
        )
    }

    @Test fun aussiStaysAtItemEndAndDropsBeforeNextMarker() {
        assertEquals("1. Paul vient\n2. Marie aussi", fr("Premièrement, Paul vient. Deuxièmement, Marie aussi."))
        assertEquals("1. Le pain aussi\n2. Le lait", fr("Premièrement le pain aussi, deuxièmement le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain, aussi deuxièmement le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premièrement le pain. Aussi, deuxièmement le lait."))
    }

    @Test fun lastItemKeepsQuestionExclamationAndClosingGuillemet() {
        assertEquals("1. Le pain\n2. Tu viens ?\nMerci.", fr("Premièrement le pain, deuxièmement tu viens ? Merci."))
        assertEquals(
            "1. Le pain\n2. Fais attention !\nMerci.",
            fr("Premièrement le pain, deuxièmement fais attention ! Merci."),
        )
        assertEquals(
            "1. Le pain\n2. « Tu viens ! »\nMerci.",
            fr("Premièrement le pain, deuxièmement « tu viens ! » Merci."),
        )
        assertEquals(
            "1. Le pain\n2. « Le lait. »\nMerci.",
            fr("Premièrement le pain, deuxièmement « le lait. » Merci."),
        )
        assertEquals(
            "1. Le pain\n2. Tu viens\u00a0?\nMerci.",
            fr("Premièrement le pain, deuxièmement tu viens\u00a0?\u00a0Merci."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\n« Merci. »",
            fr("Premièrement le pain, deuxièmement le lait. « Merci. »"),
        )
        assertEquals(
            "1. Le pain\n2. « Le lait »\nMerci.",
            fr("Premièrement le pain, deuxièmement « le lait ». Merci."),
        )
    }

    @Test fun frenchAbbreviationsDoNotEndSentences() {
        assertEquals(
            "1. Le pain\n2. Acheter par ex. des pommes",
            fr("Premièrement le pain, deuxièmement acheter par ex. des pommes."),
        )
        assertEquals(
            "1. Le pain\n2. Voir tél. 06 et réf. 42",
            fr("Premièrement le pain, deuxièmement voir tél. 06 et réf. 42."),
        )
        assertEquals(
            "1. Lire chap. 2 art. 3 pp. 10\n2. Cf. vol. 4 av. Victor Hugo",
            fr("Premièrement lire chap. 2 art. 3 pp. 10, deuxièmement cf. vol. 4 av. Victor Hugo."),
        )
        assertEquals(
            "1. Attendre 5 min. maximum\n2. Voir bd. Haussmann et Me. Dupont",
            fr("Premièrement attendre 5 min. maximum, deuxièmement voir bd. Haussmann et Me. Dupont."),
        )
        assertEquals(
            "1. Max. trois sacs\n2. Éd. 2 de la sté. Alfa",
            fr("Premièrement max. trois sacs, deuxièmement éd. 2 de la sté. Alfa."),
        )
        assertEquals(
            "1. Lire p. 12\n2. Voir Pr. Martin",
            fr("Premièrement lire p. 12, deuxièmement voir Pr. Martin."),
        )
    }

    @Test fun spacedColonsWorkOnOrdinalsAndCardinals() {
        assertEquals("1. Le pain\n2. Le lait", fr("Premier : le pain. Deuxième : le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Un : le pain. Deux : le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("1 : le pain. 2 : le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Premier\u00a0: le pain. Deuxième\u202f: le lait."))
        assertEquals("1. Le pain\n2. Le lait", fr("Un\u00a0: le pain. Deux\u202f: le lait."))
    }

    @Test fun multiWordFinalsAllowPronounsWhileEnfinStaysCautious() {
        assertEquals(
            "1. Faire le plan\n2. Rédiger le texte\n3. Je relis tout",
            fr("Premièrement faire le plan, deuxièmement rédiger le texte, pour finir, je relis tout."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\n3. On range tout",
            fr("Premièrement le pain, deuxièmement le lait, pour terminer, on range tout."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\n3. C'est prêt",
            fr("Premièrement le pain, deuxièmement le lait, finalement, c'est prêt."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\n3. Tu vérifies",
            fr("Premièrement le pain, deuxièmement le lait, en dernier lieu, tu vérifies."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\nEnfin, je pars.",
            fr("Premièrement le pain, deuxièmement le lait. Enfin, je pars."),
        )
        assertEquals(
            "1. Le pain\n2. Le lait\nEnfin, c'est tout.",
            fr("Premièrement le pain, deuxièmement le lait. Enfin, c'est tout."),
        )
    }

    private fun polishedFr(text: String, lists: Boolean = true, period: Boolean = true, style: Style = Style.Polished) =
        SpokenText.format(text, SpeechOptions(style, DictationLanguage.French, clean = false, translate = false,
            endWithPeriod = period, formatLists = lists))

    @Test fun frenchGreetingsAndSignOffsKeepCommaAtLineBreak() {
        assertEquals("Bonjour Marc,\nJe serai en retard.", polishedFr("Bonjour Marc, nouvelle ligne, je serai en retard."))
        assertEquals("Bonjour Marc,\nJe serai en retard.", polishedFr("Bonjour Marc nouvelle ligne je serai en retard."))
        assertEquals("Bonjour Marc,\n\nJe serai en retard.", polishedFr("Bonjour Marc, nouveau paragraphe, je serai en retard."))
        assertEquals("Salut Paul,\nOn se voit ce soir.", polishedFr("Salut Paul, nouvelle ligne, on se voit ce soir."))
        assertEquals("Coucou,\nTu viens demain\u202f?", polishedFr("Coucou, nouvelle ligne, tu viens demain ?"))
        assertEquals("Madame, Monsieur,\nVoici le dossier.", polishedFr("Madame, Monsieur, nouvelle ligne, voici le dossier."))
        assertEquals("Cher Marc,\nJ'espère que tu vas bien.", polishedFr("Cher Marc, nouvelle ligne, j'espère que tu vas bien."))
        assertEquals("Chère Marie,\nMerci pour le fichier.", polishedFr("Chère Marie, nouvelle ligne, merci pour le fichier."))
        assertEquals("Bonjour à tous,\nLa réunion commence.", polishedFr("Bonjour à tous, nouvelle ligne, la réunion commence."))
        assertEquals("Bonjour M. Dupont,\nVoici le devis.", polishedFr("Bonjour M. Dupont, nouvelle ligne, voici le devis."))
        assertEquals("Cordialement,\nMarc.", polishedFr("Cordialement, nouvelle ligne, Marc"))
        assertEquals("Cordialement,\n\nMarc.", polishedFr("Cordialement nouveau paragraphe Marc"))
        assertEquals("Bien à vous,\nClaire.", polishedFr("Bien à vous, nouvelle ligne, Claire"))
        assertEquals("À bientôt,\nPaul.", polishedFr("À bientôt, nouvelle ligne, Paul"))
        assertEquals("Bisous,\nSophie.", polishedFr("Bisous, nouvelle ligne, Sophie"))
        assertEquals("Bonjour Marc,\nJe serai en retard", polishedFr("Bonjour Marc, nouvelle ligne, je serai en retard.", period = false))
    }

    @Test fun frenchGreetingsKeepExplicitMarksAndOrdinaryLinesKeepFullStop() {
        assertEquals("Bonjour Marc.\nJe serai en retard.", polishedFr("Bonjour Marc. Nouvelle ligne, je serai en retard."))
        assertEquals("Bonjour Marc\u202f!\nJe serai en retard.", polishedFr("Bonjour Marc ! Nouvelle ligne, je serai en retard."))
        assertEquals("Bonjour Marc\u202f?\nJe serai en retard.", polishedFr("Bonjour Marc ? Nouvelle ligne, je serai en retard."))
        assertEquals("Bonjour Marc, je suis là.\nOn commence.", polishedFr("Bonjour Marc, je suis là, nouvelle ligne, on commence."))
        assertEquals("Merci pour ton cadeau.\nJe t'appelle demain.", polishedFr("Merci pour ton cadeau, nouvelle ligne, je t'appelle demain."))
        assertEquals("Bonjour Marc, Paul, Luc, Julie et Emma.\nBienvenue.",
            polishedFr("Bonjour Marc, Paul, Luc, Julie et Emma, nouvelle ligne, bienvenue."))
        assertEquals("Madame a appelé.\nRappelle-la.", polishedFr("Madame a appelé, nouvelle ligne, rappelle-la."))
        assertEquals("Cher.\nLe loyer augmente.", polishedFr("Cher, nouvelle ligne, le loyer augmente."))
        assertEquals("À bientôt à Paris.\nJe pars tôt.", polishedFr("À bientôt à Paris, nouvelle ligne, je pars tôt."))
        assertEquals("Bonjour, c'est Marc.\nRappelle-moi.", polishedFr("Bonjour, c'est Marc, nouvelle ligne, rappelle-moi."))
        assertEquals("Bonjour Marc, rendez-vous demain.\nÀ midi.", polishedFr("Bonjour Marc, rendez-vous demain, nouvelle ligne, à midi."))
        assertEquals("Bonjour Marc.", polishedFr("Bonjour Marc"))
        assertEquals("Bonjour Marc, nouvelle ligne, je serai en retard.",
            polishedFr("Bonjour Marc, nouvelle ligne, je serai en retard.", lists = false))
        assertEquals("salut Paul\nje pars.", polishedFr("Salut Paul, nouvelle ligne, je pars.", style = Style.Casual))
        assertEquals("Salut Paul\nJe pars", polishedFr("Salut Paul, nouvelle ligne, je pars.", style = Style.Notes))
    }

    @Test fun isolatedALaLigneBreaksOnlyWhenSetApartOrAlone() {
        assertEquals("Il pleut\non rentre.", fr("Il pleut, à la ligne, on rentre."))
        assertEquals("Il pleut.\nOn rentre.", polishedFr("Il pleut, à la ligne, on rentre."))
        assertEquals("Il pleut.\nOn rentre.", polishedFr("Il pleut. À la ligne. On rentre."))
        assertEquals("Il pleut\u202f!\nOn rentre.", polishedFr("Il pleut ! À la ligne ! On rentre."))
        assertEquals("Il pleut\u202f?\nOn rentre.", polishedFr("Il pleut ? À la ligne ; on rentre."))
        assertEquals("Bonjour Marc,\nJe serai en retard.", polishedFr("Bonjour Marc, à la ligne, je serai en retard."))
        assertEquals("Il pleut\n", fr("Il pleut, à la ligne."))
        assertEquals("\n", fr("à la ligne"))
        assertEquals("\n", fr("À la ligne."))
        assertEquals("\n", fr("a la ligne"))
    }

    @Test fun aLaLigneInsideASentenceStaysUnchanged() {
        val unchanged = listOf(
            "pêcher à la ligne, c'est long",
            "il faut aller à la ligne.",
            "la pêche, à la ligne ou au filet",
            "point à la ligne",
            "Point à la ligne.",
            "Il dit « , à la ligne, » pour tester.",
            "Il pleut, à la ligne ou au vent.",
        )
        for (sentence in unchanged) assertEquals(sentence, fr(sentence))
    }

    private fun polishedFrWithPunctuation(text: String) =
        SpokenText.format(text, SpeechOptions(Style.Polished, DictationLanguage.French, clean = false, translate = false,
            formatLists = true, spokenPunctuation = true))

    private fun polishedEnWithPunctuation(text: String) =
        SpokenText.format(text, SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false,
            formatLists = true, spokenPunctuation = true))

    @Test fun reviewedOrdinaryFrenchSentencesStayOrdinary() {
        val unchanged = listOf(
            "Étape 1.5 terminée. Étape 2.5 en cours.",
            "Étape 1 terminée. Étape 2 en cours.",
            "Numéro 1 en France, ce film cartonne. Numéro 2 aux États-Unis, il bat des records.",
            "Un, c'est trop peu. Deux, c'est parfait.",
            "Elle est partie sans premièrement prévenir et sans deuxièmement dire au revoir.",
            "Il n'est pas venu car premièrement il pleuvait et deuxièmement il était tard.",
            "Puce électronique défectueuse. Le client a appelé hier. Puce GPS absente.",
            "Nous verrons le deuxième point suivant la réunion et le troisième point suivant le vote.",
            "Appuie sur la touche retour à la ligne.",
            "La commande retour à la ligne ne marche pas.",
            "Ajoute un espace après saut de ligne.",
            "Il pêche, à la ligne, tout l'après-midi.",
        )
        val failures = unchanged.mapNotNull { sentence ->
            val actual = polishedFrWithPunctuation(sentence)
            if (actual == sentence) null else "input=<$sentence> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
        assertEquals("Jean – Paul – Luc.", polishedFrWithPunctuation("Jean, tiret, Paul, tiret, Luc."))
    }

    @Test fun reviewedListsBreaksAndLineEndsComeOutRight() {
        val cases = listOf(
            ("Premièrement le passeport, deuxièmement réserver le vol. Merci." to
                "1. Le passeport.\n2. Réserver le vol.\nMerci."),
            ("Premièrement le pain, deuxièmement le lait. Finalement, je ne vais pas au magasin." to
                "1. Le pain.\n2. Le lait.\nFinalement, je ne vais pas au magasin."),
            ("Premièrement le pain, deuxièmement le lait. Enfin, nous sommes prêts." to
                "1. Le pain.\n2. Le lait.\nEnfin, nous sommes prêts."),
            ("Monsieur Martin absent aujourd'hui, nouvelle ligne, il revient lundi." to
                "Monsieur Martin absent aujourd'hui.\nIl revient lundi."),
            ("Point, à la ligne." to "Point.\n"),
        )
        val failures = cases.mapNotNull { (input, expected) ->
            val actual = polishedFrWithPunctuation(input)
            if (actual == expected) null else "input=<$input> expected=<$expected> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
        assertEquals("\n", polishedFrWithPunctuation("à la ligne"))
        assertEquals("1. Check prod.\n2. Check env.\nThanks.", polishedEnWithPunctuation("First check prod, second check env. Thanks."))
        assertEquals("Hi Mark, it's late.\nGoing home.", polishedEnWithPunctuation("Hi Mark, it's late, new line, going home."))
    }

    private data class PositiveListCase(
        val input: String,
        val lead: String,
        val items: List<String>,
        val tail: String,
        val bullet: Boolean = false,
    )

    private fun positiveListExpected(case: PositiveListCase, french: Boolean): String {
        val colon = if (french) "\u00a0:" else ":"
        val lines = case.items.mapIndexed { index, item ->
            (if (case.bullet) "- " else "${index + 1}. ") + item + "."
        }
        return case.lead + colon + "\n" + lines.joinToString("\n") + "\n" + case.tail
    }

    @Test fun writtenPositiveListsAndLineBreaksKeepTheirTextAndTail() {
        val frenchLists = listOf(
            PositiveListCase(
                "Pour préparer le voyage, premièrement prendre le passeport, deuxièmement réserver le vol. Merci.",
                "Pour préparer le voyage", listOf("Prendre le passeport", "Réserver le vol"), "Merci."),
            PositiveListCase(
                "Courses à faire premièrement acheter du pain deuxièmement appeler Paul. Le reste peut attendre.",
                "Courses à faire", listOf("Acheter du pain", "Appeler Paul"), "Le reste peut attendre."),
            PositiveListCase(
                "Pour le goûter, premièrement des pommes, deuxièmement des noix, troisièmement du jus. Après, on part.",
                "Pour le goûter", listOf("Des pommes", "Des noix", "Du jus"), "Après, on part."),
            PositiveListCase(
                "Pour la fête, premièrement les boissons, deuxièmement le gâteau, finalement les bougies. Ensuite, on décore.",
                "Pour la fête", listOf("Les boissons", "Le gâteau", "Les bougies"), "Ensuite, on décore."),
            PositiveListCase(
                "Pour la fête, premièrement les boissons, deuxièmement le gâteau. Finalement, tout est prêt.",
                "Pour la fête", listOf("Les boissons", "Le gâteau"), "Finalement, tout est prêt."),
            PositiveListCase(
                "Pour être prêts, premièrement fermer les vélos, deuxièmement prendre les lampes. Enfin, nous sommes prêts.",
                "Pour être prêts", listOf("Fermer les vélos", "Prendre les lampes"), "Enfin, nous sommes prêts."),
            PositiveListCase(
                "Au planning, en premier lieu appeler Noah, en deuxième lieu écrire à Inès. Après, je relis.",
                "Au planning", listOf("Appeler Noah", "Écrire à Inès"), "Après, je relis."),
            PositiveListCase(
                "Pour le dossier, premier point: les dates, deuxième point: le budget. Ensuite, on signe.",
                "Pour le dossier", listOf("Les dates", "Le budget"), "Ensuite, on signe."),
            PositiveListCase(
                "Pour organiser, numéro un, le pain. Numéro deux, le lait. Merci.",
                "Pour organiser", listOf("Le pain", "Le lait"), "Merci."),
            PositiveListCase(
                "Pour la recette, étape un: couper les fruits. Étape deux: mixer doucement. Après, on goûte.",
                "Pour la recette", listOf("Couper les fruits", "Mixer doucement"), "Après, on goûte."),
            PositiveListCase(
                "Pour choisir, un, le sac noir. Deux, le sac brun. Ensuite, je paie.",
                "Pour choisir", listOf("Le sac noir", "Le sac brun"), "Ensuite, je paie."),
            PositiveListCase(
                "Devoirs à faire premièrement lire le poème deuxièmement apprendre les verbes. Après, tu peux jouer.",
                "Devoirs à faire", listOf("Lire le poème", "Apprendre les verbes"), "Après, tu peux jouer."),
            PositiveListCase(
                "Pour la réunion, liste: puce vérifier les câbles, puce tester le son. Ensuite, on range.",
                "Pour la réunion, liste", listOf("Vérifier les câbles", "Tester le son"), "Ensuite, on range.", bullet = true),
            PositiveListCase(
                "Courses, nouvelle puce, pain, nouvelle puce, lait. Après, on rentre.",
                "Courses", listOf("Pain", "Lait"), "Après, on rentre.", bullet = true),
            PositiveListCase(
                "À vérifier: point suivant: le pain. Point suivant: le lait. Ensuite, on part.",
                "À vérifier", listOf("Le pain", "Le lait"), "Ensuite, on part.", bullet = true),
            PositiveListCase(
                "Notes: prochain point: relire. Prochain point: envoyer. Après, c'est fini.",
                "Notes", listOf("Relire", "Envoyer"), "Après, c'est fini.", bullet = true),
            PositiveListCase(
                "Notes: élément suivant: imprimer. Élément suivant: signer. Après, on scanne.",
                "Notes", listOf("Imprimer", "Signer"), "Après, on scanne.", bullet = true),
            PositiveListCase(
                "Pour les tâches: tiret, laver. Tiret, ranger. Après, on sort.",
                "Pour les tâches", listOf("Laver", "Ranger"), "Après, on sort.", bullet = true),
            PositiveListCase(
                "Pour les tâches: puce, vérifier. Puce, tester. Ensuite, on note.",
                "Pour les tâches", listOf("Vérifier", "Tester"), "Ensuite, on note.", bullet = true),
            PositiveListCase(
                "Pour le colis: nouvelle puce, ruban. Nouvelle puce, carton. Après, on pèse.",
                "Pour le colis", listOf("Ruban", "Carton"), "Après, on pèse.", bullet = true),
        )
        val failures = frenchLists.mapNotNull { case ->
            val actual = polishedFrWithPunctuation(case.input)
            val expected = positiveListExpected(case, french = true)
            if (actual == expected) null else "input=<${case.input}> expected=<$expected> actual=<$actual>"
        }.toMutableList()

        val frenchBreaks = listOf(
            ("Bonjour Marc, nouvelle ligne, je serai en retard." to "Bonjour Marc,\nJe serai en retard."),
            ("Le compte rendu est prêt, nouvelle ligne, je l'envoie demain." to
                "Le compte rendu est prêt.\nJe l'envoie demain."),
            ("Merci pour tout, nouveau paragraphe, on se voit lundi." to "Merci pour tout.\n\nOn se voit lundi."),
            ("Voici le message: nouvelle ligne, merci pour ton aide." to "Voici le message\u00a0:\nMerci pour ton aide."),
            ("Je suis d'accord nouvelle ligne on commence demain." to "Je suis d'accord.\nOn commence demain."),
            ("C'est prêt saut de ligne tu peux venir." to "C'est prêt.\nTu peux venir."),
            ("On se retrouve à l'école nouveau paragraphe n'oublie pas le sac." to
                "On se retrouve à l'école.\n\nN'oublie pas le sac."),
            ("Bonjour Marc, à la ligne, je serai en retard." to "Bonjour Marc,\nJe serai en retard."),
            ("Il pleut, à la ligne, on rentre." to "Il pleut.\nOn rentre."),
            ("Point, à la ligne, c'est fini." to "Point.\nC'est fini."),
            ("Réunion demain, retour à la ligne, apporte le dossier." to "Réunion demain.\nApporte le dossier."),
            ("Réunion demain, saut de ligne, apporte le dossier." to "Réunion demain.\nApporte le dossier."),
        )
        failures += frenchBreaks.mapNotNull { (input, expected) ->
            val actual = polishedFrWithPunctuation(input)
            if (actual == expected) null else "input=<$input> expected=<$expected> actual=<$actual>"
        }

        val englishLists = listOf(
            PositiveListCase(
                "Before leaving, first check prod, second check env. Thanks.",
                "Before leaving", listOf("Check prod", "Check env"), "Thanks."),
            PositiveListCase(
                "For the morning, first water the plants, second feed the cat. Then leave.",
                "For the morning", listOf("Water the plants", "Feed the cat"), "Then leave."),
            PositiveListCase(
                "Shopping, one, eggs, two, milk. Thanks.",
                "Shopping", listOf("Eggs", "Milk"), "Thanks."),
            PositiveListCase(
                "For setup, number one, cables, number two, power. Then start.",
                "For setup", listOf("Cables", "Power"), "Then start."),
            PositiveListCase(
                "Errands, bullet, post office, bullet, pharmacy. Then home.",
                "Errands", listOf("Post office", "Pharmacy"), "Then home.", bullet = true),
        )
        failures += englishLists.mapNotNull { case ->
            val actual = polishedEnWithPunctuation(case.input)
            val expected = positiveListExpected(case, french = false)
            if (actual == expected) null else "input=<${case.input}> expected=<$expected> actual=<$actual>"
        }
        val englishBreaks = listOf(
            ("Hi Mark, it's late, new line, going home." to "Hi Mark, it's late.\nGoing home."),
            ("The file is ready, new line, check the copy." to "The file is ready.\nCheck the copy."),
            ("Hello team, new paragraph, the meeting moves to noon." to "Hello team,\n\nThe meeting moves to noon."),
        )
        failures += englishBreaks.mapNotNull { (input, expected) ->
            val actual = polishedEnWithPunctuation(input)
            if (actual == expected) null else "input=<$input> expected=<$expected> actual=<$actual>"
        }
        assertEquals(20, frenchLists.size)
        assertEquals(12, frenchBreaks.size)
        assertEquals(5, englishLists.size)
        assertEquals(3, englishBreaks.size)
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun writtenOrdinaryFrenchSentencesStayOrdinary() {
        val sentences = listOf(
            "Le devoir de Claire compte dix points sur vingt.",
            "Nous reprendrons la discussion au point trois après la pause.",
            "L'étape une du manuel explique la mise en route.",
            "Étape 2 du projet commence demain matin.",
            "Numéro 4 de la revue arrive jeudi.",
            "Le numéro un de l'équipe signe des autographes.",
            "Le premier point suivant la réunion concerne le budget.",
            "Nous verrons le deuxième point suivant le vote.",
            "Un, c'est peu pour une classe de trente élèves.",
            "Deux, c'est parfait pour ce petit coffre.",
            "Il a compté un, deux, trois avant de partir.",
            "Le premier jour de printemps était doux.",
            "La deuxième marche grince encore.",
            "Le troisième garçon porte un sac vert.",
            "Elle habite au 2e étage avec sa grand-mère.",
            "Le 1er mai tombe un vendredi cette année.",
            "Premièrement, il pleut souvent dans cette vallée.",
            "Deuxièmement, son raisonnement reste fragile.",
            "Il est arrivé premier au cross, et son frère deuxième.",
            "La nouvelle ligne de bus dessert l'école.",
            "Une ligne fine entoure le dessin.",
            "Le retour à la ligne est automatique dans ce carnet.",
            "La commande retour à la ligne ne répond plus.",
            "L'option retour à la ligne ne répond plus.",
            "Le raccourci retour à la ligne ne marche pas.",
            "La fonction saut de ligne est désactivée.",
            "Le menu saut de ligne reste grisé.",
            "Appuie sur la touche retour à la ligne du clavier.",
            "Ajoute un espace après saut de ligne dans le modèle.",
            "Le saut de ligne dans ce paragraphe semble inutile.",
            "Un nouveau paragraphe commence par une majuscule.",
            "Le paragraphe suivant explique les accents.",
            "Pêcher à la ligne demande beaucoup de patience.",
            "Il pêche, à la ligne, pendant les grandes marées.",
            "La pêche à la ligne occupe nos dimanches.",
            "Le tiret du bas sépare les deux initiales.",
            "Un tiret long relie les noms des villes.",
            "Le tiret cadratin reste rare dans ces notes.",
            "La puce électronique du collier ne répond plus.",
            "Une puce GPS guide le sac depuis ce matin.",
            "Puce audio défectueuse. Le technicien arrive. Puce vidéo absente.",
            "Cette carte utilise une puce sans contact.",
            "La puce du chat contient le numéro 12.",
            "Le point suivant la réunion porte sur les horaires.",
            "Le deuxième point suivant la visite concerne le jardin.",
            "Entre le premier point et le deuxième point du chapitre, tout change.",
            "Le point faible du plan reste le budget.",
            "La fin du point quatre manque dans le compte rendu.",
            "Le point de rendez-vous reste devant la mairie.",
            "La recette demande 2,5 grammes de sel.",
            "L'étape 1,5 est seulement un exemple du guide.",
            "Le point de cuisson arrive après dix minutes.",
            "Verse le lait dans un second saladier.",
            "Pour la pâte, trois œufs suffisent.",
            "L'exercice numéro 2 porte sur les accords.",
            "Le point 3 du cours sera relu jeudi.",
            "La première question vaut deux points.",
            "Le deuxième trimestre commence en janvier.",
            "La ligne quatre du poème est difficile.",
            "Prends la deuxième rue après le pont.",
            "Le numéro 12 se trouve après la boulangerie.",
            "Le score est deux à un à la mi-temps.",
            "Le premier set finit sur six jeux à quatre.",
            "Le numéro trois du catalogue coûte dix euros.",
            "Le premier sac contient du pain.",
            "L'équipe numéro un joue contre Lyon samedi.",
            "Le deuxième point du match arrive après vingt minutes.",
            "La nouvelle ligne droite longe la rivière.",
            "Le professeur souligne le nouveau paragraphe.",
            "La première portion part au four.",
        )
        assertEquals(70, sentences.size)
        val failures = sentences.mapNotNull { sentence ->
            val actual = polishedFrWithPunctuation(sentence)
            if (actual == sentence) null else "input=<$sentence> actual=<$actual>"
        }
        assertEquals("", failures.joinToString("\n"))
    }


    private fun wordSequence(text: String): List<String> =
        Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)?").findAll(text).map { it.value.lowercase() }.toList()

    @Test fun generatedAndWrittenTextNeverLoseWords() {
        val places = listOf("Lyon", "Nantes", "Lille", "Bordeaux", "Annecy")
        val days = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi")
        val generated = (0 until 300).map { index ->
            val number = index % 9 + 1
            val minutes = index % 7 + 3
            val place = places[index % places.size]
            val day = days[index % days.size]
            val letter = 'a' + index % 26
            when (index % 10) {
                0 -> "La ligne $number dessert $place depuis le mois de mars."
                1 -> "Le paragraphe $number explique le point de vue du narrateur."
                2 -> "La puce du capteur $number reste inactive pendant la nuit."
                3 -> "Le tiret du bas suit la lettre $letter dans le code."
                4 -> "L'étape $number du guide demande environ $minutes minutes."
                5 -> "Le premier point du chapitre $number reste facile à relire."
                6 -> "Le deuxième exercice vaut $minutes points pour la classe."
                7 -> "Le numéro $number se trouve près de la boulangerie de $place."
                8 -> "La nouvelle ligne de bus arrive $day à $place."
                else -> "Un nouveau paragraphe commence après la phrase $number."
            }
        }
        val written = listOf(
            "Étape 1.5 terminée. Étape 2.5 en cours.",
            "Numéro 1 en France, ce film cartonne. Numéro 2 aux États-Unis, il bat des records.",
            "Un, c'est trop peu. Deux, c'est parfait.",
            "Elle est partie sans premièrement prévenir et sans deuxièmement dire au revoir.",
            "Il n'est pas venu car premièrement il pleuvait et deuxièmement il était tard.",
            "Puce électronique défectueuse. Le client a appelé hier. Puce GPS absente.",
            "Nous verrons le deuxième point suivant la réunion et le troisième point suivant le vote.",
            "Appuie sur la touche retour à la ligne.",
            "La commande retour à la ligne ne marche pas.",
            "Ajoute un espace après saut de ligne.",
            "Il pêche, à la ligne, tout l'après-midi.",
            "La nouvelle ligne de bus dessert l'école.",
            "Une ligne fine entoure le dessin.",
            "Le retour à la ligne est automatique dans ce carnet.",
            "Le saut de ligne dans ce paragraphe semble inutile.",
            "Un nouveau paragraphe commence par une majuscule.",
            "Pêcher à la ligne demande beaucoup de patience.",
            "Le tiret du bas sépare les deux initiales.",
            "Une puce GPS guide le sac depuis ce matin.",
            "Cette carte utilise une puce sans contact.",
            "Le point suivant la réunion porte sur les horaires.",
            "Le point faible du plan reste le budget.",
            "Le point de rendez-vous reste devant la mairie.",
            "La recette demande 2,5 grammes de sel.",
            "Le point de cuisson arrive après dix minutes.",
            "L'exercice numéro 2 porte sur les accords.",
            "Prends la deuxième rue après le pont.",
            "Le score est deux à un à la mi-temps.",
            "Le premier sac contient du pain.",
            "Le professeur souligne le nouveau paragraphe.",
        )
        val sentences = generated + written
        assertEquals(330, sentences.size)
        val failures = sentences.mapNotNull { input ->
            val output = polishedFrWithPunctuation(input)
            val inputWords = wordSequence(input)
            val outputWords = wordSequence(output)
            if (inputWords == outputWords) null else
                "input=<$input> inputWords=<$inputWords> output=<$output> outputWords=<$outputWords>"
        }
        assertEquals("", failures.joinToString("\n"))
    }

    @Test fun polishedFormattingPerformanceStaysSmall() {
        val listInput = "Pour la réunion, premièrement vérifier le micro, deuxièmement régler le son, " +
            "troisièmement préparer la salle. Ensuite, nouvelle ligne, on accueille les invités."
        val ordinaryInput = "Le point suivant la réunion porte sur le budget, la touche retour à la ligne " +
            "reste grise, et la puce du capteur numéro trois ne répond pas encore."
        fun measure(input: String): Double {
            repeat(200) { polishedFrWithPunctuation(input) }
            val iterations = 1_000
            val start = System.nanoTime()
            var length = 0
            repeat(iterations) { length += polishedFrWithPunctuation(input).length }
            assertTrue(length > 0)
            return (System.nanoTime() - start).toDouble() / iterations / 1_000_000.0
        }
        val listMs = measure(listInput)
        val ordinaryMs = measure(ordinaryInput)
        println("Polished formatting performance: list=$listMs ms, ordinary=$ordinaryMs ms")
        assertTrue("list formatting took $listMs ms", listMs < 1.0)
        assertTrue("ordinary formatting took $ordinaryMs ms", ordinaryMs < 1.0)
    }

}
