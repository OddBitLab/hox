package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCleanupFrenchTest {
    private fun french(text: String) = SpokenCleanup.clean(text, "fr")

    @Test fun requiredFrenchCorrections() {
        for ((heard, written) in listOf(
            "On se voit vendredi, non, plutôt samedi." to "On se voit samedi.",
            "On se voit vendredi non plutôt samedi." to "On se voit samedi.",
            "Le rendez-vous est à 14h, non pardon, à 15h." to "Le rendez-vous est à 15h.",
            "J'en veux deux, euh non, trois." to "J'en veux trois.",
            "Envoie-le à Paul, non, à Marie." to "Envoie-le à Marie.",
            "Prends le rouge, enfin non, le bleu." to "Prends le bleu.",
            "La réunion est en mars, je veux dire en avril." to "La réunion est en avril.",
            "Rendez-vous mardi, ou plutôt mercredi." to "Rendez-vous mercredi.",
        )) assertEquals(written, french(heard))
    }

    @Test fun moreFrenchCorrections() {
        for ((heard, written) in listOf(
            "J'arrive lundi, pardon, mardi." to "J'arrive mardi.",
            "J'arrive lundi pardon mardi." to "J'arrive mardi.",
            "J'en veux deux euh non trois." to "J'en veux trois.",
            "On se voit vendredi non plutot samedi." to "On se voit samedi.",
            "Il en reste quatre, ah non, cinq." to "Il en reste cinq.",
            "Il en reste quatre ah non cinq." to "Il en reste cinq.",
            "Prenez le vert, attends non, le jaune." to "Prenez le jaune.",
            "Prenez le vert, non attends, le jaune." to "Prenez le jaune.",
            "Je passe avant-hier, non non, hier." to "Je passe hier.",
            "Le cours commence à 9h, non, à 10h." to "Le cours commence à 10h.",
            "Le cours commence à 9h non pardon à 10h." to "Le cours commence à 10h.",
            "Choisis la bleue, non plutôt la rouge." to "Choisis la rouge.",
            "Choisis la bleue non plutôt la rouge." to "Choisis la rouge.",
            "On décale le matin non plutôt le soir." to "On décale le soir.",
            "Le train arrive en août, je voulais dire en septembre." to "Le train arrive en septembre.",
            "Le train arrive en aout, je veux dire en septembre." to "Le train arrive en septembre.",
            "La fête est le 12 mars, non, le 13." to "La fête est le 13 mars.",
            "La fête est le 12 mars, non, le 13 mars." to "La fête est le 13 mars.",
            "La réunion est lundi prochain, non, mardi." to "La réunion est mardi prochain.",
            "La réunion est lundi prochain, non, mardi prochain." to "La réunion est mardi prochain.",
            "J'ai réservé pour vingt, non, pour trente." to "J'ai réservé pour trente.",
            "Il faut deux places, non, trois places." to "Il faut trois places.",
            "Il faut deux places, non, trois." to "Il faut trois places.",
            "On se retrouve aujourd'hui, non, demain." to "On se retrouve demain.",
            "On se retrouve aujourd’hui non plutôt demain." to "On se retrouve demain.",
            "Le rendez-vous est à 14h30, non, à 15h." to "Le rendez-vous est à 15h.",
            "Donne-lui le noir, enfin non, le gris." to "Donne-lui le gris.",
            "On part en juillet, non non, en août." to "On part en août.",
            "C'est prévu pour mars, je veux dire pour avril." to "C'est prévu pour avril.",
            "On part demain, non en fait après-demain." to "On part après-demain.",
            "La réunion est prévue en mai, en fait non, en juin." to "La réunion est prévue en juin.",
            "La visite est en octobre, non plutôt en novembre." to "La visite est en novembre.",
            "Je le mets dans le sac rouge, non, dans le sac bleu." to "Je le mets dans le sac bleu.",
            "On écrit à Paul, je veux dire à Marie." to "On écrit à Marie.",
            "On arrive à 8h, non, à 9h30." to "On arrive à 9h30.",
            "La réunion est le 3 avril, non, le 4." to "La réunion est le 4 avril.",
            "La réunion est le 3 avril, non, le 3 mai." to "La réunion est le 3 mai.",
            "Vendredi, non, samedi." to "Samedi.",
            "On se voit vendredi, non, samedi ?" to "On se voit samedi ?",
            "On se voit vendredi, non, samedi à 15h." to "On se voit samedi à 15h.",
            "On se voit vendredi, non, samedi chez Paul." to "On se voit samedi chez Paul.",
            "Il y a deux, non, trois erreurs dans le texte." to "Il y a trois erreurs dans le texte.",
            "On se voit vendredi, non, samedi. Dimanche est libre." to "On se voit samedi. Dimanche est libre.",
            "Bonjour. On se voit vendredi, non, samedi." to "Bonjour. On se voit samedi.",
        )) assertEquals(written, french(heard))
    }

    @Test fun frenchSamePrepositionCorrectionsReplaceTheGroup() {
        for ((heard, written) in listOf(
            "Je passe à Paris, non, à Lyon, la semaine prochaine." to "Je passe à Lyon, la semaine prochaine.",
            "Je cherche le dossier dans le bureau, non, dans l'armoire." to "Je cherche le dossier dans l'armoire.",
            "Le livre est sur la table, non, sur le bureau." to "Le livre est sur le bureau.",
            "J'ai besoin d'un marteau, non, d'un tournevis, pour réparer l'étagère." to "J'ai besoin d'un tournevis, pour réparer l'étagère.",
            "J'ai besoin d'un marteau, non, d'une clé, pour finir." to "J'ai besoin d'une clé, pour finir.",
            "Je vais en France, non, en Espagne, au printemps." to "Je vais en Espagne, au printemps.",
            "Nous attendons devant la gare, non, devant la mairie, à midi." to "Nous attendons devant la mairie, à midi.",
            "Tu peux le mettre au frigo, non, au placard." to "Tu peux le mettre au placard.",
            "Je passe chez Nora, non, chez Yanis, après le travail." to "Je passe chez Yanis, après le travail.",
            "On part avec Lina, non, avec Milo, très tôt." to "On part avec Milo, très tôt.",
            "Il a besoin de pain, non, de riz, pour le repas." to "Il a besoin de riz, pour le repas.",
            "Le chat dort en haut, non, en bas." to "Le chat dort en bas.",
            "Je range le dossier dans les cartons, non, dans les classements." to "Je range le dossier dans les classements.",
            "Le concert est à l'auditorium, non, à l'opéra." to "Le concert est à l'opéra.",
            "Je passe à Paris la semaine prochaine, non, à Lyon." to "Je passe à Lyon la semaine prochaine.",
            "Je vais à Paris en voiture, non, à Lyon." to "Je vais à Lyon en voiture.",
            "« À Paris, non, à Lyon », a-t-il dit." to "« À Lyon », a-t-il dit.",
            "Je passe à Paris, non, à Lyon. Ensuite je rentre." to "Je passe à Lyon. Ensuite je rentre.",
            "Je cherche le dossier dans le bureau la semaine prochaine, non, dans l'armoire." to "Je cherche le dossier dans l'armoire la semaine prochaine.",
            "J'ai besoin d'un marteau pour réparer l'étagère, non, d'un tournevis." to "J'ai besoin d'un tournevis pour réparer l'étagère.",
            "Le livre est sur la table en ce moment, non, sur le bureau." to "Le livre est sur le bureau en ce moment.",
            "Il habite dans le midi, non, dans le nord." to "Il habite dans le nord.",
            "Je cherche le dossier dans le bureau la semaine prochaine, non, dans l'armoire, la semaine prochaine." to "Je cherche le dossier dans l'armoire, la semaine prochaine.",
        )) assertEquals(written, french(heard))
    }

    @Test fun frenchSamePrepositionCorrectionsKeepTheirGuards() {
        for (prose in listOf(
            "Je ne passe pas à Paris, non, à Lyon.",
            "Je passe à Paris, non, à Lyon aussi.",
            "Je passe à Paris, non, à Lyon, je ne sais plus.",
            "Je cherche le dossier dans le bureau non dans l'armoire.",
            "Le livre est sur la table, non, dans le bureau.",
            "Il part à midi, non, à pied il vient.",
            "Je vais à Paris, non, à Lyon je pars demain.",
            "Il en parle, non, en toute honnêteté.",
            "Je vais de la maison de Paul, non, de la maison de Marie.",
        )) assertEquals(prose, french(prose))
    }

    @Test fun frenchNounsAfterCorrectedNumbersAreNotReadAsVerbs() {
        for ((heard, written) in listOf(
            "J'ai envoyé vingt, ah non, trente invitations." to "J'ai envoyé trente invitations.",
            "Nous prévoyons vingt, non, trente permissions." to "Nous prévoyons trente permissions.",
            "Il faut douze, non, quinze documents." to "Il faut quinze documents.",
            "Il y a eu deux, non, trois accidents." to "Il y a eu trois accidents.",
            "Il y a trois, non, quatre hérissons." to "Il y a quatre hérissons.",
        )) assertEquals(written, french(heard))
    }

    @Test fun englishLargerNumberWordsCorrectLikeSmallOnes() {
        for ((heard, written) in listOf(
            "We need twelve, no, fourteen chairs" to "We need fourteen chairs",
            "There are ten, wait no, fifteen seats left" to "There are fifteen seats left",
            "I sent twenty, I mean thirty invitations" to "I sent thirty invitations",
            "thirteen, make that fourteen of us" to "fourteen of us",
            "I need twenty-five, no, thirty-five folders" to "I need thirty-five folders",
            "I need twenty five, no, thirty five folders" to "I need thirty five folders",
            "I need twenty five, no, thirty-five folders" to "I need thirty-five folders",
            "I need twenty five, no, six folders" to "I need six folders",
            "They ordered eighty, no, ninety cups." to "They ordered ninety cups.",
        )) assertEquals(written, SpokenCleanup.clean(heard, "en"))
    }

    @Test fun frenchGuardsLeaveOrdinarySentencesAlone() {
        for (prose in listOf(
            "Non, samedi je travaille.",
            "Il m'a dit non, à lundi alors.",
            "Pardon, je suis en retard.",
            "Je suis en retard, pardon, à demain.",
            "Je veux dire que lundi c'est férié.",
            "Tu viens vendredi, non ? Samedi je ne peux pas.",
            "Mardi ou plutôt mercredi ?",
            "Tu préfères lundi ou plutôt mardi ?",
            "Pas vendredi, non, samedi c'est mieux.",
            "C'est à Paris, non, à mon avis c'est à Lyon.",
            "Je le donne à Paul, non, le donne à Marie.",
            "Je prends le rouge, non, prends le bleu.",
            "Il est parti à Paris, non, est parti à Lyon.",
            "On se voit à Paris, non, on se voit à Lyon.",
            "Je veux que lundi soit libre, non, que mardi soit libre.",
            "J'en parle à Paul, non, en parle à Marie.",
            "Lundi, mardi, non mercredi, je ne sais plus.",
            "Je préfère plutôt le thé ce matin.",
            "En fait, le train part à 14h.",
            "Enfin, nous avons terminé la réunion.",
            "Il a dit non pendant la discussion.",
            "Le non était catégorique.",
            "Pardon est un mot poli.",
            "Je demande pardon à Paul.",
            "Il demande pardon à Marie après son retard.",
            "Je vais à Paris pour demander pardon à Marie.",
            "Je vais à Paris et demande pardon à Marie.",
            "Il écrit à Paul pour demander pardon à Marie.",
            "Je veux dire la vérité.",
            "Hier, je veux dire la vérité.",
            "On parle de vendredi, je veux dire samedi aussi.",
            "Je vais chez Paul, pardon, chez Marie aussi.",
            "Désolé pour vendredi, pardon, samedi sera mieux.",
            "Désolé pour vendredi, pardon, samedi convient mieux.",
            "Désolé pour vendredi, pardon, samedi arrange tout le monde.",
            "Désolé pour vendredi, pardon, samedi a lieu plus tard.",
            "Nous arrivons lundi ou mardi.",
            "Le choix est lundi ou plutôt mardi.",
            "Le cours commence à 9h non à 10h.",
            "Tu viens demain ou après-demain ?",
            "J'en veux un, pas deux.",
            "Il y a trois chaises et deux tables.",
            "Le rendez-vous est à 14h ou à 15h ?",
            "Nous avons parlé de mars et d'avril.",
            "La réunion est lundi prochain.",
            "Le 12 mars est une date importante.",
            "Je ne sais plus quel jour choisir.",
            "Il ne vient ni lundi ni mardi.",
            "Sans lui, rien n'est simple.",
            "Aucun bruit ne vient de la pièce.",
            "C'est plus facile aujourd'hui.",
            "Je ne peux pas venir vendredi.",
            "Nous nous reverrons demain.",
            "Vous vous demandez pourquoi.",
            "On se voit vendredi ?",
            "Paul vient mardi et Marie mercredi.",
            "Je préfère le rouge au bleu.",
            "Le bleu est plus doux que le rouge.",
            "Enfin bref, c'était une bonne soirée.",
            "Plutôt que de sortir, restons ici.",
            "Il est plutôt grand pour son âge.",
            "En fait, je voulais dire autre chose.",
            "Je voulais dire merci pour hier.",
            "Pardon, mais je veux dire que mardi est impossible.",
            "Attends, je suis presque prêt.",
            "Non attends, je réfléchis.",
            "Ah non, ce n'est pas possible.",
            "Ben oui, c'est évident.",
            "Bah oui, c'est ça.",
            "Très très bon, ce repas.",
            "Oui oui, j'ai compris.",
            "Il chante la la la.",
            "Nous nous reverrons et vous vous reposerez.",
        )) assertEquals(prose, french(prose))
    }

    @Test fun frenchStumblesKeepOneSafeCopyOnly() {
        for ((heard, written) in listOf(
            "Je je viens demain." to "Je viens demain.",
            "Je, je viens demain." to "Je viens demain.",
            "Le le chat dort." to "Le chat dort.",
            "Je vois le le chien." to "Je vois le chien.",
            "Il parle de de tout." to "Il parle de tout.",
            "On va à à Paris." to "On va à Paris.",
            "Et et ensuite, on part." to "Et ensuite, on part.",
            "J'aime les les pommes." to "J'aime les pommes.",
            "Il prend des des pommes." to "Il prend des pommes.",
            "C'est pour pour toi." to "C'est pour toi.",
        )) assertEquals(written, french(heard))
        for (prose in listOf("Il chante la la la.", "Nous nous reverrons demain.", "Vous vous demandez pourquoi.",
            "Très très bon, ce repas.", "Oui oui, j'ai compris.", "Non non, je ne viens pas."))
            assertEquals(prose, french(prose))
    }

    @Test fun frenchStumblesCompareWordsWithTheirAccents() {
        for (prose in listOf(
            "Ce qu'il a à dire.",
            "Elle a à peu près mon âge.",
            "De A à Z.",
            "Était là la première.",
            "Des dés.",
            "J'ai mis des dés dans la boîte.",
            "Il y a à la fois un risque et une chance.",
        )) assertEquals(prose, french(prose))
        assertEquals("On va à Paris.", french("On va à à Paris."))
    }

    @Test fun frenchStumblesNeverDropValidLaUnUneOrCapitalizedRepeats() {
        for (prose in listOf(
            "Oh là là.",
            "Ah la la.",
            "C'est là là.",
            "En as-tu un un peu plus petit ?",
            "J'en ai vu une une fois.",
            "Un pour tous, un pour tous.",
            "Le général de De Gaulle.",
            "La la boutique ouvre.",
            "On va à la la maison.",
        )) assertEquals(prose, french(prose))
    }

    @Test fun frenchStumblesWithCommasKeepArticlesAndNumbers() {
        for (prose in listOf(
            "J'en veux un, un seulement.",
            "Il en reste une, une seule.",
            "Le, le second choix convient.",
            "Je garde les, les deux chaises.",
            "Des, des invitations sont parties.",
        )) assertEquals(prose, french(prose))
        assertEquals("Je viens demain.", french("Je, je viens demain."))
    }

    @Test fun frenchHesitationsGoButBenAndBahStayInCleanup() {
        assertEquals("La réunion commence.", french("Euh, la réunion commence."))
        assertEquals("La réunion commence.", french("Heu, la réunion commence."))
        assertEquals("La réunion commence.", french("Hum, la réunion commence."))
        assertEquals("La réunion commence.", french("Hmm, la réunion commence."))
        assertEquals("Non, je ne crois pas.", french("Euh non, je ne crois pas."))
        assertEquals("ben, la réunion commence.", french("ben, la réunion commence."))
        assertEquals("bah, la réunion commence.", french("bah, la réunion commence."))
    }

    @Test fun englishNoActuallyCorrectsOnlyWhenAnchored() {
        assertEquals("We meet Saturday.", SpokenCleanup.clean("We meet Friday, no actually Saturday.", "en"))
        assertEquals("We meet Saturday.", SpokenCleanup.clean("We meet Friday no actually Saturday.", "en"))
        val prose = "There is no actually good answer on Friday."
        assertEquals(prose, SpokenCleanup.clean(prose, "en"))
    }

    @Test fun otherLanguageRulesKeepTheirExistingOutput() {
        for ((lang, heard, written) in listOf(
            Triple("en", "I mean what I say.", "I mean what I say."),
            Triple("en", "No, wait for me at the entrance.", "No, wait for me at the entrance."),
            Triple("en", "Meet at 3pm, actually 4pm?", "Meet at 4pm?"),
            Triple("en", "Actually, can you grab some ice on the way?", "Actually, can you grab some ice on the way?"),
            Triple("es", "Te digo que no puedo ir.", "Te digo que no puedo ir."),
            Triple("es", "El lunes o el martes.", "El lunes o el martes."),
            Triple("es", "¿El martes, perdón, el miércoles?", "¿El miércoles?"),
            Triple("de", "Nein, ich komme nicht.", "Nein, ich komme nicht."),
            Triple("de", "Das ist nicht schlecht.", "Das ist nicht schlecht."),
            Triple("de", "Am Dienstag, ich meine, Mittwoch.", "Am Mittwoch."),
        )) assertEquals(written, SpokenCleanup.clean(heard, lang))
    }

    @Test fun reviewFrenchSentencesLoseNoWords() {
        for (prose in listOf(
            "Il a envoyé le dossier, non, à Marie.",
            "Elle a parlé au prof, non, à la directrice.",
            "Il a mangé, non, à midi.",
            "Paul a vendu la voiture, non, à son frère.",
            "Je suis sûr de moi, non, sur la table.",
            "Marie en parle, non, en toute honnêteté.",
            "Oui pour lundi, non non pour mardi.",
            "Je viens vendredi, non, samedi n'est pas possible.",
            "Je prends le rouge, non, le bleu coûte cher.",
            "Dis-moi si tu préfères le rouge, ou plutôt le bleu.",
            "C'est à Paris, non, à mon avis, c'est à Lyon.",
            "Je suis d'accord avec toi, non, d'après Paul, c'est bon.",
            "J'arrive lundi, pardon. Mardi matin.",
            "Le 12 mars, non, 14h.",
            "Je vais à la banque retirer de l'argent, non, à la poste.",
        )) assertEquals(prose, french(prose))
    }

    @Test fun reviewEnglishSentencesLoseNoWords() {
        for (prose in listOf(
            "I counted twenty, five are broken, no, thirty chairs total today.",
            "He gave a good answer with no actually good reason.",
            "I said no actually I said yes.",
            "We have three dogs, no, two cats live here.",
        )) assertEquals(prose, SpokenCleanup.clean(prose, "en"))
    }

    @Test fun reviewCorrectionsKeepTheirContext() {
        for ((heard, written) in listOf(
            "Je travaille dans le bureau avec mon équipe, non, dans l'atelier." to "Je travaille dans l'atelier avec mon équipe.",
            "Je passe à Paris la semaine prochaine, non, à Lyon, il pleut." to "Je passe à Lyon la semaine prochaine, il pleut.",
            "We ordered one hundred fifty, no, two hundred chairs." to "We ordered two hundred chairs.",
            "I need twenty five, no, fifteen chairs." to "I need fifteen chairs.",
        )) {
            val language = if (heard.first() == 'J') "fr" else "en"
            assertEquals(written, SpokenCleanup.clean(heard, language))
        }
    }

    @Test fun newFrenchOrdinarySentencesCorrectNothing() {
        for (prose in listOf(
            "Non, je ne peux pas venir ce soir.",
            "Elle a répondu non à la question du professeur.",
            "Le non était clair pendant le vote.",
            "Il a dit non parce que la date ne convenait pas.",
            "Oui, non, je plaisante.",
            "Ce n'est pas oui, mais non.",
            "Je ne sais pas si c'est oui ou non.",
            "Pourquoi non, après tout ?",
            "Non seulement le train est en retard, mais il est complet.",
            "La maison est non loin de l'école.",
            "Pardon, je suis en retard au travail.",
            "Je demande pardon à Marie pour mon retard.",
            "Il a présenté ses excuses et demandé pardon.",
            "Pardon est un mot que les enfants apprennent tôt.",
            "Excuse-moi, pardon, je n'ai pas entendu ta question.",
            "Pardon, quelle est l'adresse du cabinet ?",
            "Le professeur demande pardon aux élèves après l'erreur.",
            "Elle a murmuré pardon avant de partir.",
            "Je veux dire que la réunion commence plus tard.",
            "Quand je veux dire quelque chose, je l'écris clairement.",
            "Je veux dire la vérité à mon équipe.",
            "Il veut dire bonjour à sa classe.",
            "Que veux-tu dire par ce message ?",
            "Je veux dire merci pour ton aide hier.",
            "Tu préfères le rouge, ou plutôt le bleu ?",
            "Je me demande si tu préfères le rouge, ou plutôt le bleu.",
            "Elle demande si nous venons lundi, ou plutôt mardi.",
            "Sais-tu si le cours est jeudi, ou plutôt vendredi ?",
            "Il hésite entre Paris, ou plutôt Lyon.",
            "Le choix est difficile, ou plutôt impossible.",
            "Plutôt que de sortir, nous restons à la maison.",
            "Il est plutôt content de son travail.",
            "Prends le rouge ou plutôt le bleu si tu veux.",
            "Je ne sais pas si tu viens lundi ou plutôt mardi.",
            "Dis-moi si tu préfères le rouge, ou plutôt le bleu.",
            "Elle veut savoir si le rendez-vous est à 14h, ou plutôt à 15h.",
            "C'est non pour moi, mais oui pour toi.",
            "Je réponds non à la proposition, car le prix est élevé.",
            "Son non concerne la date, pas le projet.",
            "Pardon, je veux dire que vendredi est impossible.",
            "Je ferme la porte, je veux dire la vérité.",
            "Je vois le tableau, je veux dire le mot.",
        )) assertEquals(prose, french(prose))
    }

    @Test fun newFrenchCorrectionsKeepTheirContext() {
        for ((heard, written) in listOf(
            "Je mets le dossier dans le bureau avec les copies, non, dans l'armoire." to "Je mets le dossier dans l'armoire avec les copies.",
            "Elle envoie la photo à Paul pour le projet, non, à Marie." to "Elle envoie la photo à Marie pour le projet.",
            "Nous installons les chaises dans la salle pour la fête, non, dans le gymnase." to "Nous installons les chaises dans le gymnase pour la fête.",
            "Le professeur range les livres sur la table près de la fenêtre, non, sur le bureau." to "Le professeur range les livres sur le bureau près de la fenêtre.",
            "Je retrouve Lina devant l'école après les cours, non, devant la bibliothèque." to "Je retrouve Lina devant la bibliothèque après les cours.",
            "Tu peux poser la clé sur la table dans l'entrée, non, sur le meuble." to "Tu peux poser la clé sur le meuble dans l'entrée.",
            "Il travaille avec Nora sur le dossier, non, avec Yanis." to "Il travaille avec Yanis sur le dossier.",
            "Je passe chez Emma après le travail, non, chez Noah." to "Je passe chez Noah après le travail.",
            "On se retrouve à Paris en voiture, non, à Lyon." to "On se retrouve à Lyon en voiture.",
            "Elle part en France au printemps, non, en Espagne." to "Elle part en Espagne au printemps.",
            "J'ai réservé pour vingt personnes, non, pour trente." to "J'ai réservé pour trente personnes.",
            "Il faut deux places pour nous, non, trois." to "Il faut trois places pour nous.",
            "J'envoie vingt invitations aux voisins, non, trente." to "J'envoie trente invitations aux voisins.",
            "La réunion commence à 9h dans la salle verte, non, à 10h." to "La réunion commence à 10h dans la salle verte.",
            "Le cours est lundi après le déjeuner, non, mardi." to "Le cours est mardi après le déjeuner.",
            "Je viens vendredi avec Paul, non, samedi." to "Je viens samedi avec Paul.",
            "La fête est en mars pendant les vacances, non, en avril." to "La fête est en avril pendant les vacances.",
            "On part demain avec Lina, non, après-demain." to "On part après-demain avec Lina.",
            "Prends le rouge pour l'affiche, non, le bleu." to "Prends le bleu pour l'affiche.",
            "Choisis la bleue pour la couverture, non, la rouge." to "Choisis la rouge pour la couverture.",
            "Le sac est dans le couloir près de la porte, non, dans la cuisine." to "Le sac est dans la cuisine près de la porte.",
            "Je cherche un marteau pour réparer l'étagère, non, un tournevis." to "Je cherche un tournevis pour réparer l'étagère.",
            "Elle met la photo dans le salon près du canapé, non, dans la chambre." to "Elle met la photo dans la chambre près du canapé.",
            "Nous attendons devant la gare à midi, non, devant la mairie." to "Nous attendons devant la mairie à midi.",
            "Le rendez-vous est le 12 mars avec le dentiste, non, le 13." to "Le rendez-vous est le 13 mars avec le dentiste.",
            "J'ai invité Anne, non, Marie." to "J'ai invité Marie.",
            "J'ai invité Anne, je veux dire Marie." to "J'ai invité Marie.",
            "Voici Anne, non, Marie." to "Voici Marie.",
            "Je vois Marie Curie, non, Anne Martin." to "Je vois Anne Martin.",
        )) assertEquals(written, french(heard))
    }

    @Test fun frenchNumberPhrasesAreReplacedWhole() {
        for ((heard, written) in listOf(
            "Il faut vingt et une chaises, non, trente." to "Il faut trente chaises.",
            "Il faut vingt et un stylos, non, trente." to "Il faut trente stylos.",
            "Il faut quatre-vingt-dix chaises, non, cent." to "Il faut cent chaises.",
            "Il faut deux cents chaises, non, trois cents." to "Il faut trois cents chaises.",
            "Il faut cent vingt chaises, non, deux cents." to "Il faut deux cents chaises.",
            "Il faut quatre vingt dix chaises, non, cent." to "Il faut cent chaises.",
        )) assertEquals(written, french(heard))
    }

    @Test fun frenchStructuralGuardsCoverFixedPhrasesAndBoundaries() {
        for (prose in listOf(
            "Le client a dit non, non merci.",
            "Je viens lundi non non mardi.",
            "Oui, je viens lundi, non, mardi.",
            "Je me demande si tu préfères lundi, ou plutôt mardi.",
            "Je ne sais pas si c'est lundi, ou plutôt mardi.",
            "C'est à Paris, non, en fait c'est à Lyon.",
            "C'est à Paris, non, à vrai dire, c'est à Lyon.",
            "Il part en retard, non, en général il part tôt.",
            "Il est sûr de lui, non, sur la photo.",
            "Il a conduit, non, à vélo.",
            "Le repas est dû, non, du pain.",
            "J'ai compté vingt, cinq sont cassés, non, trente chaises.",
            "J'arrive lundi. Pardon, mardi.",
            "Je viens vendredi, non, samedi c'est impossible.",
        )) assertEquals(prose, french(prose))
        assertEquals("Le rendez-vous est à midi.", french("Le rendez-vous est à 14h, non, à midi."))
        assertEquals("Je viens mardi.", french("Je viens lundi, non non, mardi."))
        assertEquals("J'arrive à 15h.", french("J'arrive à 14h, non, 15h."))
    }
}
