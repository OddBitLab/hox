package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What space does to typed text, through the keyboard's own call path (TypingWord.reset/letter/
 * explicit/apostrophe/finish as KeyboardEngine.onSpace drives them), with the shipped EN and FR
 * models: correctly typed words stay as typed, one-slip typos are still fixed, and space never
 * re-inserts a word it did not change.
 */
class TypingCorrectionsTest {
    private fun model(lang: String) = TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)

    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private val SPACE = KeyPoint(183.93, 234.5)

    /** Types [text] as the keyboard does, word by word with its left context, and returns the text
     * as space and the closing marks left it. [second] is Settings › Keyboard › Second typing
     * language: the other word list stays loaded and the sentence chooses between the two. */
    private fun type(text: String, lang: String, second: String? = null): String {
        val decoders = mapOf("en" to SpatialDecoder(model("en")), "fr" to SpatialDecoder(model("fr")))
        val grids = mapOf("en" to layout("en"), "fr" to layout("fr"))
        var cur = lang
        val w = TypingWord(decoders.getValue(cur), spatial = true)
        if (second != null) w.otherKnows = { s ->
            val other = if (w.decoder.model.language == second) cur else second
            val m = decoders.getValue(other).model
            m.index(s) >= 0 || m.known(s)
        }
        fun spells(l: String, word: String): Boolean {
            val m = decoders.getValue(l).model
            return m.index(word) >= 0 || m.known(word)
        }
        val out = StringBuilder()
        var grid = grids.getValue(cur)
        var tracking = false
        fun finish(ending: Char) {
            val fix = if (ending == ' ') w.finish(' ', SPACE, grid) else w.finish(ending)
            if (fix != null) {
                val idx = out.length - fix.original.length
                check(idx >= 0 && out.substring(idx) == fix.original) { "correction off the text: $fix" }
                out.setLength(idx); out.append(fix.replacement)
            }
        }
        for (c in text) {
            when {
                c == ' ' -> {
                    if (tracking && w.token.isNotEmpty()) finish(' ')
                    out.append(' '); tracking = false; w.reset()
                }
                c.isLetter() -> {
                    if (!tracking) {
                        if (second != null && w.token.isEmpty()) {
                            val other = if (cur == second) lang else second
                            val next = TypingLanguages.choose(out.toString(), cur, other, ::spells)
                            if (next != cur) { w.use(decoders.getValue(next)); cur = next }
                        }
                        w.reset(out.toString())
                        tracking = w.startsWord(out.toString())
                    }
                    if (tracking) {
                        if (c.code < 128) {
                            val p = grid.centres[c.lowercaseChar()]
                            if (p != null) w.letter(c.toString(), p.x, p.y, grid)
                        } else {
                            // A held option (é, à, ç…): the keyboard puts it in the word as typed.
                            w.explicit(c.toString())
                        }
                    }
                    out.append(c)
                }
                c == '\'' -> {
                    if (tracking && w.token.isNotEmpty() && !w.startsWord(out.toString() + "'")) {
                        w.apostrophe("'"); out.append(c)
                    } else {
                        out.append(c); w.reset(); tracking = false
                    }
                }
                TypingWord.endsWord(c) -> {
                    if (tracking && w.token.isNotEmpty()) finish(c)
                    out.append(c); w.reset(); tracking = false
                }
                else -> { out.append(c); w.reset(); tracking = false }
            }
        }
        return out.toString()
    }

    // Correctly typed words space must leave alone: slang, names, school words, brands, units,
    // times, mails, web addresses, code words, French written without its accents where that is
    // the right word, and each language's words inside the other's sentences.
    private val FR_TRAPS = listOf(
        "Mdr tu es trop drôle ce soir lol ",
        "Jsp si le train vient tkt je préviens tout le monde ",
        "Tkt le devoir est facile omg la note est top ",
        "Jsp si le train vient tkt je préviens tout le monde Tkt le devoir est facile omg la note est top ",
        "Elle utilise git commit et git push pour son projet Kotlin ",
        "Le programme public static void main affiche le résultat ",
        "Le professeur dessine un oscilloscope au tableau noir ",
        "La dérivée de cette fonction est une droite simple ",
        "En physique on mesure le sinus de chaque angle droit ",
        "Le pH de cette solution se mesure avec un papier indicateur ",
        "Tu préfères le thé ou le café le matin ",
        "Il a trois chats et elle a deux chiens ",
        "Le chat dort sur le mur du jardin ",
        "Une tache de vin sur la nappe blanche ",
        "Ce jeune homme marche vite le matin ",
        "Le voile de la mariée est très long ",
        "Du pain et du fromage pour le repas du soir ",
        "La cote de ce joueur monte chaque semaine ",
        "Le musée ou la plage pour les vacances ",
        "Le weekend je fais du shopping avec mes potes ",
        "On a un meeting au bureau à 14h ",
        "Ce mail est urgent check la pièce jointe ",
        "Envoie le rapport à alice@example.com avant ce soir ",
        "Le site https://example.com/page est lent ce matin ",
        "Le colis Amazon arrive mardi entre 14h05 et 15h30 ",
        "La recette demande 250 g de farine et 20 cl de lait ",
        "Elle commande ses baskets Nike sur le site de Zalando ",
        "Il regarde un film Netflix sur son téléviseur Samsung ",
        "Sophie appelle Léa et Thomas pour organiser la soirée ",
        "Le chat de Zoé dort toute la journée sur le canapé ",
        "Mon équipe gagne le match grâce à un but de Karim ",
        "Le théâtre municipal présente une pièce de Molière samedi ",
        "La forêt près de chez nous est superbe en automne ",
        "Il est déjà 23h59 et le travail continue encore ",
        "Le côté de la route est fermé pour travaux ",
        "Le serveur est sûr de son fait ce matin ",
        "Cette tâche est difficile mais le marché est proche ",
        "Voilà le résultat du calcul de ce matin ",
        "Le bus ligne 12 passe devant chez moi à 7h pile "
    )

    private val EN_TRAPS = listOf(
        "Omg you are so funny tonight lol ",
        "Tbh idk if the train comes ngl I will text you ",
        "Brb going to grab a coffee with the team ",
        "I prefer tea or coffee in the morning ",
        "He has three cats and she has two dogs ",
        "The cat sleeps on the wall of the garden ",
        "This young man walks fast in the morning ",
        "The recipe needs 250 g of flour and 20 cl of milk ",
        "The meeting starts at 9:30 and ends at 12:15 ",
        "Send the report to alice@example.com before tonight ",
        "The site https://example.com/page is slow this morning ",
        "The program public static void main prints the result ",
        "My Python script reads the json file and calls an api ",
        "She uses git commit and git push for her Kotlin project ",
        "The pH of this solution is measured with indicator paper ",
        "In physics we measure the sine of each right angle ",
        "The teacher draws an oscilloscope on the blackboard ",
        "She orders her Nike sneakers on the Zalando website ",
        "He watches a Netflix film on his Samsung television ",
        "Zoe's cat sleeps all day on the couch ",
        "The number 12 bus passes my house at 7 am sharp ",
        "My laptop is too slow for video games ",
        "The weather forecast announces rain for tomorrow morning ",
        "The word Lycée appears on the sign of the school "
    )

    // Each language's words inside the other's sentences, with both word lists on.
    private val BILINGUAL_TRAPS = listOf(
        Triple("Le weekend je fais du shopping avec mes potes ", "fr", "en"),
        Triple("On a un meeting au bureau à 14h ", "fr", "en"),
        Triple("Ce mail est urgent check la pièce jointe ", "fr", "en"),
        Triple("Tkt le devoir est facile omg la note est top ", "fr", "en"),
        Triple("She says bonjour and merci to everyone ", "en", "fr"),
        Triple("We eat a croissant and drink café au lait ", "en", "fr"),
        Triple("He says voilà and déjà vu with a smile ", "en", "fr"),
        Triple("The word Lycée appears on the sign of the school ", "en", "fr")
    )

    @Test fun correctlyTypedWordsAreLeftAlone() {
        val bad = ArrayList<String>()
        for (s in FR_TRAPS) { val got = type(s, "fr"); if (got != s) bad.add("fr: '$s' -> '$got'") }
        for (s in EN_TRAPS) { val got = type(s, "en"); if (got != s) bad.add("en: '$s' -> '$got'") }
        for ((s, lang, second) in BILINGUAL_TRAPS) {
            val got = type(s, lang, second); if (got != s) bad.add("$lang+$second: '$s' -> '$got'")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    // One realistic slip each, in its sentence: space must still put the right word back.
    @Test fun oneSlipTyposAreStillFixed() {
        val cases = listOf(
            // missing letter
            Triple("Le chat dort sur le mur du jardn ", "Le chat dort sur le mur du jardin ", "fr"),
            Triple("I prefer tea or cofee in the morning ", "I prefer tea or coffee in the morning ", "en"),
            // neighbour key
            Triple("Le professeur dessine un oscilloscope au tableau noit ", "Le professeur dessine un oscilloscope au tableau noir ", "fr"),
            Triple("The cat sleeps on the wall of the garsen ", "The cat sleeps on the wall of the garden ", "en"),
            Triple("Demain jeleve ", "Demain j'élève ", "fr"),
            Triple("Franchement mapprecie ", "Franchement m'apprécie ", "fr"),
            // two letters swapped
            Triple("Le chat dort sur le mur du jradin ", "Le chat dort sur le mur du jardin ", "fr"),
            Triple("The meeting satrts at 9:30 and ends at 12:15 ", "The meeting starts at 9:30 and ends at 12:15 ", "en"),
            // doubled letter
            Triple("La recette demande 250 g de farrine et 20 cl de lait ", "La recette demande 250 g de farine et 20 cl de lait ", "fr"),
            Triple("She orders her Nike sneakerss on the Zalando website ", "She orders her Nike sneakers on the Zalando website ", "en"),
            // extra neighbouring tap
            Triple("Le chat dort sur le murf du jardin ", "Le chat dort sur le mur du jardin ", "fr"),
            // missing space
            Triple("Le chat dortsur le mur du jardin ", "Le chat dort sur le mur du jardin ", "fr"),
            Triple("I prefer tea orcoffee in the morning ", "I prefer tea or coffee in the morning ", "en"),
            // missing accent
            Triple("La derivee de cette fonction est une droite simple ", "La dérivée de cette fonction est une droite simple ", "fr")
        )
        val bad = ArrayList<String>()
        for ((typed, want, lang) in cases) {
            val got = type(typed, lang)
            if (got != want) bad.add("$lang: '$typed' -> '$got', want '$want'")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun spaceDoesNotReinsertAWordItDoesNotChange() {
        // "I" is already the spelling the fixes know: space must leave the text untouched.
        val g = layout("en")
        val w = TypingWord(SpatialDecoder(model("en")), spatial = true)
        w.reset("Tbh idk if the train comes ngl ")
        val p = g.centres.getValue('i')
        w.letter("I", p.x, p.y, g)
        assertNull(w.finish(' ', SPACE, g))
    }

    private val EN_ORDINARY_TRAPS = listOf(
        "what hell is this ",
        "what hell we went through ",
        "when hell freezes over ",
        "where hell begins ",
        "if hell exists ",
        "though hell was near ",
        "because hell is empty ",
        "until hell freezes ",
        "then hell broke loose ",
        "I think its color is blue ",
        "I think its owner left ",
        "I think its price dropped ",
        "they wed last June ",
        "they wed in Paris ",
        "when they wed in spring ",
        "how they wed so young ",
        "a key to lets and sales ",
        "holiday lets by the sea ",
        "short lets in London ",
        "she lets us stay late ",
        "he lets them leave early ",
        "this lets you save time ",
        "that lets me check faster ",
        "what lets them enter ",
        "who lets the dog out ",
        "I feel ill today ",
        "she fell ill yesterday ",
        "he was ill all week ",
        "if ill, stay at home ",
        "no ill will between us ",
        "a hard shell protects it ",
        "the sea shell looks pink ",
        "open a shell window ",
        "my shell script failed ",
        "her shell necklace broke ",
        "all is well here ",
        "get well soon friend ",
        "he did well on the test ",
        "she sings well too ",
        "the deep well ran dry ",
        "dig a well near the barn ",
        "we know its value well ",
        "the cat licked its paw ",
        "the bird built its nest ",
        "every tool has its place ",
        "check the id on the card ",
        "show your id at the gate ",
        "enter the user id first ",
        "each row has an id field ",
        "the id in this file ",
        "is your bag still here ",
        "take your time with this ",
        "put your coat on the hook ",
        "leave your phone on the desk ",
        "over there near the bridge ",
        "stop right there please ",
        "their house is on the hill ",
        "we visited their garden ",
        "read the note then reply ",
        "first wash then dry the pan ",
        "better late than never ",
        "more than ten people came ",
        "she runs faster than him ",
        "we were late for dinner ",
        "they were happy to help ",
        "what hell.",
        "when hell.",
        "think its.",
        "they wed.",
        "to lets.",
    )

    private val FR_ORDINARY_TRAPS = listOf(
        "il a faim ce midi ",
        "elle a raison de venir ",
        "on a besoin de temps ",
        "qui a pris les clés ",
        "tout le monde a compris ",
        "personne a vu le chat ",
        "ce film a duré deux heures ",
        "le train a du retard ",
        "mon frère a vingt ans ",
        "le magasin a fermé tôt ",
        "tu veux du thé ou du café ",
        "lundi ou mardi matin ",
        "rouge ou bleu clair ",
        "un peu ou beaucoup ",
        "ici ou ailleurs ",
        "oui ou non pour demain ",
        "venir ou rester chez soi ",
        "plus ou moins dix euros ",
        "tôt ou tard il viendra ",
        "vrai ou faux sur la feuille ",
        "elle regarde la mer ",
        "ferme la porte avant de sortir ",
        "voici la liste des courses ",
        "je prends la route du nord ",
        "il chante la note juste ",
        "passe par la rue principale ",
        "nous cherchons la bonne clé ",
        "regarde la photo du voyage ",
        "elle aime la musique douce ",
        "la pluie tombe depuis midi ",
        "je bois du lait chaud ",
        "il reste du pain frais ",
        "nous parlons du projet demain ",
        "elle revient du bureau tard ",
        "le bruit du vent dehors ",
        "le prix du billet augmente ",
        "un verre du jus frais ",
        "le bord du lac est calme ",
        "la fin du film approche ",
        "au milieu du parc vert ",
        "le livre est sur la table ",
        "clique sur le lien envoyé ",
        "je compte sur ton aide ",
        "le chat saute sur le mur ",
        "elle écrit sur son cahier ",
        "nous marchons sur le sable ",
        "il pleut sur toute la ville ",
        "regarde sur le site demain ",
        "un rapport sur le climat ",
        "la lampe brille sur le bureau ",
        "donne moi un peu de pain ",
        "merci pour ton message rapide ",
        "bonjour tout le monde ici ",
        "je vais bien merci beaucoup ",
        "rien de neuf pour le moment ",
        "tout va bien par chez nous ",
        "peu importe la couleur choisie ",
        "pas mal comme idée finale ",
        "il met son manteau gris ",
        "elle lit un roman policier ",
        "nous prenons le bus demain ",
        "vous pouvez entrer maintenant ",
        "ils arrivent vers dix heures ",
        "elle travaille dans le salon ",
        "ce matin le ciel est clair ",
        "et la porte reste ouverte ",
        "et la lumière s'allume ",
        "rien du tout ce soir ",
        "pas du tout merci ",
        "il est sur le pont ",
        "elle est sur place ",
        "tu es sur la bonne voie ",
        "c'est sur la droite ",
        "il travaille sur le plan technique ",
        "elle a du mal avec ça ",
    )

    @Test fun ordinaryEnglishAndFrenchPhrasesStayUnchanged() {
        val enBad = ArrayList<String>()
        for (s in EN_ORDINARY_TRAPS) {
            val got = type(s, "en")
            if (got != s) enBad.add("en: '$s' -> '$got'")
        }
        val frBad = ArrayList<String>()
        for (s in FR_ORDINARY_TRAPS) {
            val got = type(s, "fr")
            if (got != s) frBad.add("fr: '$s' -> '$got'")
        }
        val summary = "EN_TRAPS=${EN_ORDINARY_TRAPS.size} failed=${enBad.size}; FR_TRAPS=${FR_ORDINARY_TRAPS.size} failed=${frBad.size}"
        assertTrue("$summary\n" + (enBad + frBad).joinToString("\n"), enBad.isEmpty() && frBad.isEmpty())
    }

    @Test fun shippedSpellingsKeepTheirProperCapitals() {
        // The user-visible path: a name typed lowercase takes its proper spelling on space.
        assertEquals("Ervin ", type("ervin ", "en"))
        // The shipped list itself, entry by entry.
        val spellings = model("en").spellings
        assertEquals("Ervin", spellings?.of("ervin"))
        assertEquals("KKT", spellings?.of("kkt"))
        assertEquals("TelePrompter", spellings?.of("teleprompter"))
    }

    private fun assertTyped(language: String, cases: List<Pair<String, String>>) {
        val bad = cases.mapNotNull { (typed, want) ->
            val got = type(typed, language)
            if (got == want) null else "'$typed' -> '$got', want '$want'"
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun verbFormsMissingOnlyTheirAccentsKeepTheirTense() {
        assertTyped("fr", listOf(
            "vous ecoutiez " to "vous écoutiez ",
            "nous repondions " to "nous répondions ",
            "je reussirais " to "je réussirais ",
            "nous reflechissions " to "nous réfléchissions ",
            "vous prepariez " to "vous prépariez ",
            "les voitures sont fatiguees " to "les voitures sont fatiguées "
        ))
    }

    @Test fun aWordReachedOnlyByItsAccentIsFound() {
        assertTyped("fr", listOf(
            "petes " to "pètes ",
            "Ne petes pas comme ca " to "Ne pètes pas comme ça "
        ))
    }

    @Test fun accentRestorationKeepsWhatAlreadyWorked() {
        assertTyped("fr", listOf(
            "vous etiez " to "vous étiez ",
            "nous etions " to "nous étions ",
            "velo " to "vélo ",
            "vous aviez " to "vous aviez ",
            "vous parliez " to "vous parliez ",
            "nous finissions " to "nous finissions ",
            "nous parlerions " to "nous parlerions ",
            "il cote les actions en bourse " to "il cote les actions en bourse ",
            "le chat dort sur le mur " to "le chat dort sur le mur ",
            "un peti " to "un petit ",
            "a dix huit heres " to "a dix huit heures ",
            "que nousu aimions " to "que nous aimions "
        ))
    }

    @Test fun temuIsKeptAsTyped() {
        assertTyped("fr", listOf("temu " to "temu ", "sur temu " to "sur temu ", "un colis temu " to "un colis temu ",
            "Temu " to "Temu "))
    }

    @Test fun jppIsKeptAsTyped() {
        assertTyped("fr", listOf("jpp " to "jpp ", "jpp de ouf " to "jpp de ouf "))
    }

    @Test fun aCompoundFirstNameTypedInLowercaseIsNotHalfCapitalised() {
        assertTyped("fr", listOf(
            "jean luc " to "jean luc ",
            "marie claude " to "marie claude ",
            "marie france " to "marie france ",
            "jean luc et jean pierre " to "jean luc et jean pierre "
        ))
    }

    @Test fun namesAroundACompoundFirstNameKeepTheirCapitals() {
        assertTyped("fr", listOf(
            "anne sophie " to "Anne Sophie ",
            "Jean luc " to "Jean Luc ",
            "Marie claude " to "Marie Claude ",
            "je vois luc " to "je vois Luc ",
            "Je porte un jean bleu " to "Je porte un jean bleu "
        ))
    }

    @Test fun lhomeIsTheManNotTheEnglishHome() {
        assertTyped("fr", listOf("lhome " to "l'homme ", "lhome est grand " to "l'homme est grand "))
    }

    @Test fun homeAndTheOtherElisionsAreUnchanged() {
        assertTyped("fr", listOf("home " to "home ", "un home " to "un home ", "lhomme " to "l'homme ",
            "lhistoire " to "l'histoire ", "lhotel " to "l'hôtel "))
    }

    @Test fun slangBrandsContractionsAndCommonVerbFormsAreUnchanged() {
        assertTyped("fr", listOf("mdr", "jsp", "tkt", "chui", "wesh", "bsr", "slt", "cc", "bjr", "stp", "svp", "lol",
            "omg", "dsl", "bizz", "tqt", "tjs", "oklm", "dar", "mwa", "xptdr", "mdrr", "leboncoin", "vinted", "shein",
            "nous ferions", "nous serons", "le livre dont je parle est sur la table").map { "$it " to "$it " })
        assertTyped("en", listOf("cant" to "can't", "wont" to "won't", "whys" to "why's", "hows" to "how's",
            "hes" to "he's", "shes" to "she's", "whats" to "what's", "heres" to "here's", "wheres" to "where's")
            .map { (typed, fixed) -> "$typed " to "$fixed " })
    }

    @Test fun dontAfterFrenchWordsStaysOnTheEnglishKeyboard() {
        for ((typed, kept) in listOf("le livre dont " to "dont ", "la façon dont " to "dont ", "ce dont " to "dont ",
            "celui dont " to "dont ", "une chose dont " to "dont ")) {
            val got = type(typed, "en")
            assertTrue("'$typed' -> '$got'", got.endsWith(kept))
        }
    }

    @Test fun dontInEnglishStillGetsItsApostrophe() {
        assertTyped("en", listOf(
            "dont " to "don't ",
            "i dont " to "I don't ",
            "we dont " to "we don't ",
            "please dont " to "please don't ",
            "the one i dont " to "the one I don't ",
            "la la. we dont " to "la la. we don't "
        ))
    }

    @Test fun anArticleRunIntoItsWordSplitsRatherThanElides() {
        assertTyped("fr", listOf(
            "lemail " to "le mail ",
            "je vois lemail ici " to "je vois le mail ici ",
            "levert " to "le vert ",
            "lemois " to "le mois "
        ))
    }

    @Test fun anArticleRunIntoItsWordIsNotARareSurname() {
        assertTyped("fr", listOf(
            "lechat " to "le chat ",
            "je vois lechat ici " to "je vois le chat ici ",
            "lerouge " to "le rouge ",
            "Lechat " to "Lechat "
        ))
    }

    @Test fun splitsElisionsAndRunTogetherWordsKeepWhatAlreadyWorked() {
        assertTyped("fr", listOf(
            "lamaison " to "la maison ",
            "lejardin " to "le jardin ",
            "unevoiture " to "une voiture ",
            "avecelle " to "avec elle ",
            "pourlui " to "pour lui ",
            "jai " to "j'ai ",
            "jesuis " to "je suis ",
            "jetais " to "j'étais ",
            "lecole " to "l'école ",
            "lavion " to "l'avion ",
            "parceque " to "parceque ",
            "ilest " to "ilest ",
            "dela " to "dela ",
            "lamoureux " to "Lamoureux ",
            "leroy " to "Leroy ",
            "selement " to "seulement ",
            "devent " to "devient ",
            "myens " to "moyens ",
            "jaen " to "jean "
        ))
    }
}
