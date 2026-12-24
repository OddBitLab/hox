package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Long words with accents are offered from their first letters typed without them, and only offered. */
class AccentFreeCompletionsTest {
    private val models = HashMap<String, TypingModel>()
    private fun word(lang: String) = TypingWord(SpatialDecoder(models.getOrPut(lang) {
        TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang) }), spatial = true)
    private fun grid(lang: String): KeyGrid {
        val rows = KeyboardLetters.rows(lang); val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }
    private fun TypingWord.type(text: String, grid: KeyGrid) = also {
        reset("")
        for (c in text) grid.centres[c]?.let { letter(c.toString(), it.x, it.y, grid) } ?: explicit(c.toString())
    }

    @Test fun accentedWordsAreOfferedEarlyBeforeAndAfterThePause() {
        for ((lang, typed, meant) in listOf(Triple("fr", "telepho", "téléphone"), Triple("fr", "evidem", "évidemment"),
                Triple("fr", "ecol", "école"), Triple("es", "tambi", "también"), Triple("es", "telefo", "teléfono"),
                Triple("pt", "tambe", "também"))) {
            val w = word(lang).type(typed, grid(lang))
            for (strip in listOf(w.strip(autocorrect = false), w.strip(autocorrect = true)))
                assertTrue("$typed: $strip", strip.any { it.text.equals(meant, ignoreCase = true) })
        }
        // An accent that was typed is meant.
        val w = word("fr").type("télepho", grid("fr"))
        assertTrue(w.strip().toString(), w.strip().any { it.text == "téléphone" })
        assertTrue(word("fr").type("ètud", grid("fr")).strip(false).none { it.text.startsWith("étud") })
    }

    @Test fun theyAreNeverPutIn() {
        for ((lang, typed) in listOf("fr" to "telepho", "fr" to "evidem", "es" to "tambi")) {
            val w = word(lang).type(typed, grid(lang))
            val fix = w.replacement()
            assertFalse("$typed -> $fix", fix != null && fix.length > typed.length + 1)
            assertTrue(w.strip().none { it.kind == Suggestion.Kind.Fix && it.text.length > typed.length + 1 })
        }
    }

    @Test fun anElisionWithoutItsApostropheIsCompleted() {
        for ((lang, typed, meant) in listOf(Triple("fr", "lheu", "l'heure"), Triple("fr", "lecol", "l'école"), Triple("it", "lacqu", "l'acqua"))) {
            val w = word(lang).type(typed, grid(lang))
            assertTrue("$typed: ${w.strip()}", w.strip().any { it.text.equals(meant, ignoreCase = true) })
            assertTrue(w.strip().none { it.kind == Suggestion.Kind.Fix && it.text.equals(meant, ignoreCase = true) })
        }
        // An aspirated h, a pronoun, another language.
        for ((lang, typed) in listOf("fr" to "lharico", "fr" to "lhaut", "fr" to "jaime", "en" to "lheu", "es" to "lheu")) {
            val w = word(lang).type(typed, grid(lang))
            assertTrue("$typed: ${w.strip()}", w.strip().none { it.kind == Suggestion.Kind.Word && it.text.startsWith("l'h") })
        }
    }

    @Test fun wordsThatStartAsTypedKeepTheirPlaces() {
        for ((lang, prefixes) in mapOf("fr" to listOf("mais", "bon", "par", "tou", "tel"), "en" to listOf("the", "hel", "tomor", "peo", "som")))
            for (typed in prefixes) {
                val offered = word(lang).type(typed, grid(lang)).strip(autocorrect = false).filter { it.kind == Suggestion.Kind.Word }.map { it.text.lowercase() }
                assertTrue("$lang $typed: $offered", offered.isNotEmpty() && offered.all { it.startsWith(typed) })
            }
        // Nothing to go on with, accents or not, and two letters say too little.
        assertTrue(word("en").type("xqzv", grid("en")).strip(false).none { it.kind == Suggestion.Kind.Word })
        assertTrue(word("fr").type("ev", grid("fr")).strip(false).none { it.text.startsWith("év") })
    }

    @Test fun aLetterCostsUnderAMillisecondMore() {
        val lang = "fr"; val w = word(lang); val keys = grid(lang)
        val times = ArrayList<Long>()
        repeat(6) { round ->
            for (typed in listOf("telephone", "evidemment", "developpement", "etudiants", "mathematiques", "aeroport", "general", "bibliotheque")) {
                w.reset("")
                for (c in typed) {
                    val p = keys.centres.getValue(c); w.letter(c.toString(), p.x, p.y, keys)
                    val started = System.nanoTime(); w.strip(autocorrect = false); if (round > 2) times += System.nanoTime() - started
                }
            }
        }
        times.sort()
        println("accent-free strip, ms: median ${times[times.size / 2] / 1e6}, p95 ${times[times.size * 95 / 100] / 1e6}, max ${times.last() / 1e6}")
        assertTrue("${times[times.size / 2]} ns", times[times.size / 2] < 1_000_000)
    }
}
