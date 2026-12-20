package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** 60 regression traps (32 EN, 28 FR) covering the damage kinds proved by auditing everyday dictations. */
class SpokenTextTrapsTest {
    private fun options(lang: String) = SpeechOptions(
        style = Style.Polished,
        spoken = if (lang == "fr") DictationLanguage.French else DictationLanguage.English,
        clean = true,
        translate = false,
        lowercase = false,
        endWithPeriod = true,
        formatLists = true,
        spokenPunctuation = true,
    )

    private fun en(text: String) = SpokenText.format(text, options("en"))
    private fun fr(text: String) = SpokenText.format(text, options("fr"))

    @Test fun mismatchedPostAndTailStayUntouched() {
        for (prose in listOf(
            "I bought two apples, no, three oranges.",
            "I paid 20 dollars, no, 30 euros.",
            "I went to London yesterday, wait, to Paris tomorrow.",
            "We have two weeks in June, no, three days in July.",
        )) assertEquals(prose, en(prose))
        for (prose in listOf(
            "J'ai acheté deux pommes, non, trois poires.",
            "J'ai payé 20 euros, non, 30 dollars.",
            "J'ai rendez-vous à Lyon lundi, non, à Paris mardi.",
            "Elle a mis le vase sur la table du salon, non, sur l'étagère de la chambre.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun quotedListsAndLineBreaksStayProse() {
        for (prose in listOf(
            "The instructor warned us: \"First check the safety latch, second pull the cord.\"",
            "The book defines a \"new paragraph\" as a unit developing one central idea.",
            "He typed \"new line\" inside the string literal.",
            "He said \"One, milk. Two, bread.\" to the cashier.",
        )) assertEquals(prose, en(prose))
        assertEquals(
            "Le formateur a prévenu\u00A0: «\u00A0Premièrement vérifiez le loquet, deuxièmement tirez\u00A0».",
            fr("Le formateur a prévenu : « Premièrement vérifiez le loquet, deuxièmement tirez »."),
        )
    }

    @Test fun frenchOrdinalPointModifierBeforeColonStaysProse() {
        assertEquals(
            "Premier point important\u00A0: le délai. Second point\u00A0: ne pas dépasser le budget.",
            fr("Premier point important : le délai. Second point : ne pas dépasser le budget."),
        )
        assertEquals(
            "Premier point faible\u00A0: le prix. Second point\u00A0: le délai.",
            fr("Premier point faible : le prix. Second point : le délai."),
        )
    }

    @Test fun modifiedAndObjectLineBreaksStayProse() {
        for (prose in listOf(
            "It's a small new line under the header.",
            "Add a blank line or line break here.",
            "Fix the broken line break in markdown.",
            "Insert new paragraph after the table.",
        )) assertEquals(prose, en(prose))
        for (prose in listOf(
            "Ajoute un double saut de ligne entre les deux sections.",
            "Supprime saut de ligne après le titre principal.",
            "Insérer nouvelle ligne au milieu du tableau.",
            "Éviter retour à la ligne automatique dans la cellule.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun quotedPunctuationNamesStayWords() {
        for (prose in listOf(
            "I put \"question mark\" in quotes because the student forgot to write one.",
            "The error banner literally printed “Invalid quote character at column fourteen.”",
            "He grinned and drew a winky, then underlined the word \"dash\" twice.",
        )) assertEquals(prose, en(prose))
        assertEquals(
            "La bannière d'erreur affichait «\u00A0Guillemets non refermés à la ligne quatorze\u00A0».",
            fr("La bannière d'erreur affichait « Guillemets non refermés à la ligne quatorze »."),
        )
        assertEquals(
            "Le titre du livre est «\u00A0Point virgule\u00A0: manuel pratique de rédaction\u00A0».",
            fr("Le titre du livre est « Point virgule : manuel pratique de rédaction »."),
        )
        assertEquals(
            "Le slogan du magasin dit «\u00A0Des prix bas, point final\u202F!\u00A0» en grosses lettres.",
            fr("Le slogan du magasin dit « Des prix bas, point final ! » en grosses lettres."),
        )
    }

    @Test fun frenchDecimalsNiOrdinalsAndDeuxPointsStayWords() {
        for (prose in listOf(
            "Pi vaut approximativement trois virgule quatorze dans les calculs simples.",
            "La distance est de cinq virgule vingt-cinq kilomètres.",
            "Sans virgule ni point, cette longue phrase devient difficile à comprendre.",
            "J'ai deux points à aborder aujourd'hui avant la clôture de l'exercice.",
        )) assertEquals(prose, fr(prose))
        assertEquals(
            "Premier point de la liste\u00A0: le pain. Deuxième point\u00A0: le lait.",
            fr("Premier point de la liste : le pain. Deuxième point : le lait."),
        )
    }

    @Test fun metalinguisticAndNamePunctuationWordsStayWords() {
        for (prose in listOf(
            "The total was 45 dollar sign per square meter according to the vendor sheet.",
            "I met Comma and Period's owner at the dog park yesterday, funny pet names!",
            "The phrase dot dot dot literally appears in the comic balloon three times.",
            "My dad always mixes up hyphen and dash when reading URLs over the phone.",
        )) assertEquals(prose, en(prose))
        for (prose in listOf(
            "Son chien s'appelle Point et court toujours après les feuilles mortes du parc.",
            "Le mot tiret s'écrit avec un seul t au milieu.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun uhOhAndEmoticonsStayIntact() {
        for (prose in listOf(
            "Uh oh, I think I just spilled coffee right across the printed boarding pass.",
            "Uh oh! My coffee just spilled.",
            "See you there :D!",
        )) assertEquals(prose, en(prose))
        assertEquals("Il a tapé :D et ;) dans le chat.", fr("Il a tapé :D et ;) dans le chat."))
    }

    @Test fun noCapitalAfterAbbreviationsOrQuotedDialogue() {
        for (prose in listOf(
            "I saw Mr. and Mrs. Jenkins watering the roses beside their mailbox.",
            "He arrived in St. Louis before driving to the U.S. border office.",
            "We read the contract, e.g. clause four, i.e. the warranty section, vs. the old draft.",
            "She shouted \"Oh, no, the pancakes are burning!\" from across the kitchen.",
        )) assertEquals(prose, en(prose))
        for (prose in listOf(
            "L'abréviation vol. désigne un volume, et min. la valeur minimale relevée.",
            "Notez que ex. figure souvent avant un exemple chiffré dans le polycopié.",
            "Bonsoir M. et Mme Lambert, nous confirmons la réservation pour quatre personnes.",
            "Tel. 01 42 00 00 00, av. de la République.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun emphasizedRepeatedPhrasesWithCommaStayIntact() {
        for (prose in listOf(
            "I know, I know, we need to leave soon.",
            "Thank you, thank you for helping with the move.",
            "Come on, come on, the train leaves in two minutes.",
        )) assertEquals(prose, en(prose))
    }

    @Test fun stumbledPhrasesAcrossACommaCollapse() {
        assertEquals("I was going to call you.", en("I was, I was going to call you."))
        assertEquals("I think we should go.", en("I think, I think we should go."))
        assertEquals("If you want we can go.", en("If you, if you want we can go."))
    }

    @Test fun guardedCommandsStillWork() {
        assertEquals("First.\nSecond.\nThird.", en("First new line second new line third"))
        assertEquals("The second new line was empty.", en("The second new line was empty."))
        assertEquals("Prends du lait, du pain, des œufs.", fr("Prends du lait virgule du pain virgule des œufs."))
        assertEquals("Voici la liste\u00A0:\nDu pain.", fr("Voici la liste deux points à la ligne du pain."))
        assertEquals("Ajoute une virgule à la ligne suivante.", fr("Ajoute une virgule à la ligne suivante."))
    }

    @Test fun quotedAndCodeCountsStayAsSaid() {
        for (prose in listOf(
            "I wrote \"testing 123\" inside the fixture file to verify the parser.",
            "My keypad reads pound sign and star key, press star one two three to check balance.",
            "Dial one two three four to reach the automated parking desk after hours.",
        )) assertEquals(prose, en(prose))
    }

    @Test fun frenchWritingVerbsAndOuKeepPunctuationWords() {
        for (prose in listOf(
            "Il a tapé point virgule dans le fichier CSV au lieu d'une virgule simple.",
            "La phrase se termine par point d'interrogation ou point d'exclamation.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun spokenPunctuationMarksEnableSelfCorrectionsOnlyWhenPunctuationIsOn() {
        assertEquals("Le train part à 9h.", fr("Le train part à 8h virgule non virgule à 9h"))
        assertEquals("On se voit à 13h.", fr("On se voit à midi virgule non virgule à 13h"))
        assertEquals("See you at 9.", en("See you at 8 comma actually comma at 9"))
        assertEquals("We meet at 2pm.", en("We meet at noon comma sorry comma at 2pm"))
        assertEquals("Ajoute une virgule non obligatoire.", fr("Ajoute une virgule non obligatoire."))
        assertEquals("There is no comma here.", en("There is no comma here."))
        val noPunct = options("fr").copy(spokenPunctuation = false)
        assertEquals(
            "Le train part à 8h virgule non virgule à 9h.",
            SpokenText.format("Le train part à 8h virgule non virgule à 9h", noPunct),
        )
    }

    @Test fun cleanOffLeavesFillersAlone() {
        val enOff = options("en").copy(clean = false)
        val frOff = options("fr").copy(clean = false)
        assertEquals("Um, I think we should go.", SpokenText.format("Um, I think we should go.", enOff))
        assertEquals("um, i think we should go", SpokenText.format("Um, I think we should go.", enOff.copy(style = Style.Casual)))
        assertEquals("Euh, je pense qu'on devrait y aller.", SpokenText.format("Euh, je pense qu'on devrait y aller.", frOff))
        assertEquals("euh, je pense qu'on devrait y aller", SpokenText.format("Euh, je pense qu'on devrait y aller.", frOff.copy(style = Style.Casual)))
        assertEquals("I think we should go.", en("Um, I think we should go."))
        assertEquals("Je pense qu'on devrait y aller.", fr("Euh, je pense qu'on devrait y aller."))
    }

    @Test fun frenchDeuxPointsScoreStaysWordsButIntroducesAQuote() {
        for (prose in listOf(
            "Il a marqué deux points et gagné le match.",
            "Elle a marqué deux points. Je suis contente.",
            "Il a marqué deux points mais il a perdu.",
            "Nous avons marqué deux points puis nous sommes rentrés.",
            "Un point c'est le pain. Deux points c'est le lait.",
            "Je voudrais aborder deux points.",
            "Il nous reste deux points.",
            "J'ai gagné deux points je suis content.",
            "On a parlé de deux points.",
            "Je reviens sur ces deux points.",
            "Ils mènent de deux points.",
            "Il l'emporte par deux points.",
            "Je suis d'accord sur les deux points.",
            "L'exercice est noté sur deux points.",
            "On peut résumer ça en deux points.",
            "Il gagne avec deux points.",
            "J'ai seulement deux points.",
            "Il y en a un ou deux points.",
            "Il me faut deux points.",
            "Je veux deux points.",
            "Chaque question rapporte au moins deux points.",
        )) assertEquals(prose, fr(prose))
        assertEquals("Il a dit\u00A0: je viens demain.", fr("Il a dit deux points je viens demain."))
        assertEquals("Elle a répondu\u00A0: j'arrive.", fr("Elle a répondu deux points j'arrive."))
        assertEquals("Voici la liste\u00A0:", fr("Voici la liste deux points"))
        assertEquals(
            "Il a dit\u00A0: «\u00A0bonjour\u00A0».",
            fr("Il a dit deux points ouvrir les guillemets bonjour fermer les guillemets."),
        )
    }

    @Test fun frenchProchainPointStaysWords() {
        for (prose in listOf(
            "Au prochain point on verra.",
            "Prochain point, les vacances d été.",
            "On passe au prochain point et on verra après.",
        )) assertEquals(prose, fr(prose))
        assertEquals("Passons au prochain point\u00A0: le budget.", fr("Passons au prochain point : le budget."))
        assertEquals("Passons au deuxième point\u00A0: les vacances.", fr("Passons au deuxième point : les vacances."))
    }

    @Test fun frenchPointsDeSuspensionNounStaysWords() {
        assertEquals("Ajoute points de suspension à la fin du texte.", fr("Ajoute points de suspension à la fin du texte."))
        assertEquals("Il a mis des points de suspension à la fin.", fr("Il a mis des points de suspension à la fin."))
        assertEquals("Et puis…", fr("Et puis points de suspension"))
    }

    @Test fun frenchSpelledEmailAddressJoinsOnlyAsAWholeAddress() {
        assertEquals("Écris-moi à jean.dupont@gmail.com.", fr("Écris-moi à jean point dupont arobase gmail point com."))
        assertEquals("Mon e-mail\u00A0: marie.martin@orange.fr.", fr("Mon e-mail : marie point martin arobase orange point fr."))
        assertEquals("Contactez nous à contact@mairie.fr.", fr("Contactez nous à contact arobase mairie point fr."))
        for (prose in listOf(
            "Mon adresse est jean.dupont@gmail.com.",
            "Mets un arobase dans le texte.",
            "Il a mis un point à la fin de la phrase.",
        )) assertEquals(prose, fr(prose))
    }

    @Test fun frenchBenAfterAPersonPrepositionStaysButFillerBenGoes() {
        for (prose in listOf(
            "Je passe chez ben ce soir.",
            "Le chien de ben est malade.",
            "On se voit chez ben et marie samedi.",
            "Je vais avec ben demain.",
        )) assertEquals(prose, fr(prose))
        assertEquals("Oui, on y va demain.", fr("ben oui, euh, on y va hum demain"))
    }

    @Test fun vocabularyCaseVariantDoesNotRecapitaliseAnOrdinaryWordInThePipeline() {
        val us = options("en").copy(vocabulary = listOf("US", "IT"))
        assertEquals("Tell us about your trip.", SpokenText.format("Tell us about your trip", us))
        assertEquals("It's up to us to decide.", SpokenText.format("It's up to us to decide", us))
        assertEquals("We love Sprucebox for notes.",
            SpokenText.format("we love sprucebox for notes", options("en").copy(vocabulary = listOf("Sprucebox"))))
    }

    @Test fun frenchGreetingCommaForEverydayRecipients() {
        assertEquals("Coucou maman,\nJe rentre dimanche matin.", fr("Coucou maman\nJe rentre dimanche matin."))
        assertEquals("Bonjour à tous les deux,\nOn se voit samedi\u202F?", fr("Bonjour à tous les deux\nOn se voit samedi ?"))
        assertEquals("Bonjour tout le monde,\nOn se voit samedi\u202F?", fr("Bonjour tout le monde\nOn se voit samedi ?"))
        assertEquals("Coucou ma mère,\nJe rentre dimanche.", fr("Coucou ma mère\nJe rentre dimanche."))
        assertEquals("Merci pour ton aide.\nÀ bientôt j espère.", fr("Merci pour ton aide\nÀ bientôt j espère."))
    }
}
