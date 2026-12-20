package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import com.oddbitlab.hox.keyboard.KeyboardLetters

/** French and Italian elisions typed without their apostrophe join on space, across every eliding
 * prefix, while ordinary words, names, other languages and all capitals keep their spelling. */
class ElisionWithoutApostropheTest {
    private fun word(language: String): TypingWord {
        val file = File("src/main/assets/typing/$language.hextm")
        return TypingWord(SpatialDecoder(TypingModel.file(file, language)), spatial = true)
    }

    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private fun TypingWord.type(grid: KeyGrid, text: String) = also {
        reset("")
        for (c in text) {
            val p = grid.centres.getValue(c.lowercaseChar())
            letter(c.toString(), p.x, p.y, grid)
        }
    }

    @Test fun frenchElisionsJoinAcrossEveryPrefix() {
        val keys = layout("fr")
        val w = word("fr")
        for ((typed, fixed) in listOf(
                "cest" to "c'est", "cetait" to "c'était", "cetaient" to "c'étaient",
                "dentreprise" to "d'entreprise", "davancer" to "d'avancer", "darmes" to "d'armes",
                "dechange" to "d'échange", "dunir" to "d'unir", "doublier" to "d'oublier",
                "dombre" to "d'ombre", "declater" to "d'éclater", "davoir" to "d'avoir",
                "detres" to "d'êtres", "dappeler" to "d'appeler", "dores" to "d'ores",
                "davoine" to "d'avoine", "derreur" to "d'erreur", "dadaptation" to "d'adaptation",
                "dilion" to "d'ilion", "dun" to "d'un", "detre" to "d'être",
                "jhabite" to "j'habite", "jarrive" to "j'arrive", "jaimais" to "j'aimais",
                "jecris" to "j'écris",
                "largent" to "l'argent", "lavion" to "l'avion", "lattend" to "l'attend",
                "lacces" to "l'accès", "lenlever" to "l'enlever", "lalarme" to "l'alarme",
                "lembrasser" to "l'embrasser", "lanniversaire" to "l'anniversaire",
                "lexplique" to "l'explique", "lequipement" to "l'équipement", "letage" to "l'étage",
                "lechine" to "l'échine", "ladresse" to "l'adresse", "lapprendre" to "l'apprendre",
                "lempeche" to "l'empêche", "lhistoire" to "l'histoire", "loeil" to "l'œil",
                "linterrupteur" to "l'interrupteur", "lintegralite" to "l'intégralité",
                "lecole" to "l'école", "lorient" to "l'orient", "lazawad" to "l'azawad",
                "metre" to "m'être", "mentendre" to "m'entendre", "membeter" to "m'embêter",
                "maimes" to "m'aimes", "minscrire" to "m'inscrire",
                "navait" to "n'avait", "neleve" to "n'élève", "naboie" to "n'aboie",
                "ny" to "n'y", "nas" to "n'as", "nauras" to "n'auras",
                "sacheter" to "s'acheter", "sevanouir" to "s'évanouir", "sassoir" to "s'assoir",
                "sexpose" to "s'expose", "shabilla" to "s'habilla", "saffrontent" to "s'affrontent",
                "temprunter" to "t'emprunter", "ten" to "t'en", "taimer" to "t'aimer",
                "tinquieter" to "t'inquiéter",
                "quelquun" to "quelqu'un", "quaimeriez" to "qu'aimeriez",
                "quoiquil" to "quoiqu'il", "lorsquil" to "lorsqu'il", "lorsquune" to "lorsqu'une",
                "puisquil" to "puisqu'il", "puisquune" to "puisqu'une",
                "jusqualors" to "jusqu'alors", "presquile" to "presqu'île")) {
            w.type(keys, typed)
            assertEquals(typed + " -> " + w.strip(), fixed, w.replacement())
        }
    }

    @Test fun ordinaryFrenchWordsKeepTheirSpelling() {
        val keys = layout("fr")
        val w = word("fr")
        for (typed in listOf("la", "ma", "ta", "tes", "mont", "lune", "dune", "las", "lent", "dont",
                "sont", "lire", "dire", "jeune", "juin", "marche", "carte", "tarte", "notre", "saint",
                "site", "date", "lai", "lot", "des", "net", "tu", "mes", "ses", "cela", "celle",
                "terre", "nord", "dos", "loin", "langue", "lever", "laver", "louer", "danger", "dessous",
                "davantage", "dehors", "monde", "niveau", "sinon", "tapis", "camion", "laine", "liste", "tune",
                "litre", "local", "livre", "ligne", "mode", "sable", "table", "porte", "poste", "route",
                "reste", "texte", "titre", "vitre", "zone", "image", "jambe", "lampe", "plante", "danse",
                "chance", "gauche", "droite", "simple", "propre", "calme", "ferme", "large", "court",
                "lourd", "louvre", "lille", "lyon", "londres", "lamoureux", "laurent", "lancelot",
                "tunis", "davis", "meaux", "laura", "joffre", "cent", "cette", "ceux", "cerise", "cadeau",
                "quand", "quitter", "quinze", "quelque", "quatre", "quotidien",
                // A pronoun never elides before a noun or a name.
                "sami", "tamis", "sexiste", "jongle", "mutile", "taquin", "naine", "jante", "miso")) {
            w.type(keys, typed)
            val fix = w.replacement()
            assertFalse(typed + " -> " + w.strip(), fix?.contains('\'') == true)
        }
    }

    @Test fun theWordsCaseIsKept() {
        val keys = layout("fr")
        val w = word("fr")
        for ((typed, fixed) in listOf("Lavion" to "L'avion", "Largent" to "L'argent",
                "Dentreprise" to "D'entreprise", "Quelquun" to "Quelqu'un",
                "Lorient" to "L'orient")) {
            w.type(keys, typed)
            assertEquals(typed + " -> " + w.strip(), fixed, w.replacement())
        }
        for (typed in listOf("LAVION", "LHOMME", "LHomme")) {
            w.type(keys, typed)
            assertNull(typed + " -> " + w.strip(), w.replacement())
        }
    }

    @Test fun italianElisionsJoinAndTruncationsDoNot() {
        val keys = layout("it")
        val w = word("it")
        for ((typed, fixed) in listOf("laltro" to "l'altro", "lho" to "l'ho", "lha" to "l'ha",
                "lhanno" to "l'hanno", "lacqua" to "l'acqua", "lamico" to "l'amico",
                "quellanno" to "quell'anno", "dellanno" to "dell'anno", "unaltra" to "un'altra",
                "unora" to "un'ora", "unidea" to "un'idea", "unulteriore" to "un'ulteriore",
                "Laltro" to "L'altro")) {
            w.type(keys, typed)
            assertEquals(typed + " -> " + w.strip(), fixed, w.replacement())
        }
        for (typed in listOf("lago", "della", "dove", "sanno", "duna", "nonce", "lhotel", "unanno", "unamico")) {
            w.type(keys, typed)
            val fix = w.replacement()
            // "nonce" reads as the two words "non c'è" ("aSplitFixOffersOnlyItsOwnElision"), never an
            // elision of its own letters.
            assertFalse(typed + " -> " + w.strip(), fix?.let { '\'' in it && ' ' !in it } == true)
        }
    }

    @Test fun englishAndAllCapsGetNoElision() {
        val en = layout("en")
        val w = word("en")
        w.type(en, "lheure")
        assertNull(w.replacement())
    }
}
