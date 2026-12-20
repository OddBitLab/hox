package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import com.oddbitlab.hox.keyboard.KeyboardLetters

/** Space itself joins French and Italian elisions typed without their apostrophe, accents included,
 * while ordinary words keep their spelling. */
class ElisionSpaceFixTest {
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

    @Test fun frenchElisionsJoinOnSpace() {
        val keys = layout("fr")
        val w = word("fr")
        for ((typed, fixed) in listOf(
                "largent" to "l'argent", "lavion" to "l'avion", "dentreprise" to "d'entreprise",
                "quelquun" to "quelqu'un", "lhomme" to "l'homme", "lhistoire" to "l'histoire",
                "lautre" to "l'autre", "lechine" to "l'échine", "loeil" to "l'œil",
                "lacces" to "l'accès", "sacheter" to "s'acheter", "mentendre" to "m'entendre",
                "navait" to "n'avait",
                "neleve" to "n'élève", "metre" to "m'être", "dun" to "d'un", "dilion" to "d'ilion",
                "sassoir" to "s'assoir", "sevanouir" to "s'évanouir", "ny" to "n'y",
                "lecole" to "l'école", "lhopital" to "l'hôpital", "luniversite" to "l'université",
                "detre" to "d'être", "lazawad" to "l'azawad", "lorient" to "l'orient", "Lavion" to "L'avion")) {
            w.type(keys, typed)
            assertEquals(typed + " -> " + w.strip(), fixed, w.replacement())
        }
        w.type(keys, "LAVION")
        assertNull("an all-caps word keeps its spelling", w.replacement())
    }

    @Test fun ordinaryFrenchWordsKeepTheirSpelling() {
        val keys = layout("fr")
        val w = word("fr")
        for (typed in listOf("la", "lune", "dune", "mont", "tes", "dont", "sont", "net", "lai", "las",
                "celle", "tarte", "laine", "test", "lever", "laver", "danger", "liste", "litre", "local")) {
            w.type(keys, typed)
            assertNull(typed + " -> " + w.strip(), w.replacement())
        }
    }

    @Test fun italianElisionsJoinOnSpace() {
        val keys = layout("it")
        val w = word("it")
        for ((typed, fixed) in listOf("laltro" to "l'altro", "lho" to "l'ho", "dellanno" to "dell'anno",
                "lacqua" to "l'acqua", "lamico" to "l'amico", "unora" to "un'ora", "unidea" to "un'idea")) {
            w.type(keys, typed)
            assertEquals(typed + " -> " + w.strip(), fixed, w.replacement())
        }
        for (typed in listOf("lago", "della", "dove", "sanno", "duna", "nonce", "lhotel")) {
            w.type(keys, typed)
            val fix = w.replacement()
            assertFalse(typed + " -> " + w.strip(), fix != null && "'" in fix && fix != "non c'è")
        }
    }

    @Test fun englishGetsNoElisionRule() {
        val keys = layout("en")
        val w = word("en")
        w.type(keys, "lheure")
        assertNull(w.replacement())
    }
}
