package com.oddbitlab.hox.round

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import com.oddbitlab.hox.keyboard.KeyboardLetters
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.LearnedWords
import com.oddbitlab.hox.typing.PersonalWords
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.round.RoundSupport.nowMs

/** Held-out benchmark for typing (TypingModel, SpatialDecoder, LearnedWords, PersonalWords): 150 typos with
 * the expected word, and 100 correct words (common words, names, slang, English words in French text) that
 * must not be changed. Taps land dead centre on the key of each typed letter (the way a slip types), on the
 * layout's own rows; no language-model context is given (previous = -1).
 *
 * The test only fails outside the floors measured on this branch (see companion object), so the integrator
 * can run it on other branches. Counts are printed to stdout (also captured in the test XML report). */
class TypingBenchmarkTest {
    companion object {
        // Baseline measured on night-fix-tests at 237c0157 (2026-12-19): typos fixed=118/150, correct words
        // changed=2/100 without the personal dictionary ("fr"->"for", "yeet"->"yet", both slang the model
        // does not know) and 0/100 with it, learned-words gate agree=155/155 with 0 wrong-learn. Update only
        // with a measured run printed to stdout.
        const val FLOOR_TYPO_FIXED = 118
        const val CEIL_BROKEN_NOPERSONAL = 2
        const val CEIL_BROKEN_PERSONAL = 0
        const val CEIL_WRONG_LEARN = 0
        const val FLOOR_GATE_AGREE = 155
    }

    private val enModel = TypingModel.file(File("src/main/assets/typing/en.hextm"), "en")
    private val frModel = TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr")
    private val enDecoder = SpatialDecoder(enModel)
    private val frDecoder = SpatialDecoder(frModel)

    /** The layout's letter rows as key centres, tapped dead centre (as SecondLanguageTest draws them). */
    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private val enGrid = layout("en")
    private val frGrid = layout("fr")

    private fun decoder(lang: String) = if (lang == "en") enDecoder else frDecoder
    private fun grid(lang: String) = if (lang == "en") enGrid else frGrid

    /** One tap per typed letter, dead centre on its key; an accented letter taps its base letter's key. */
    private fun taps(lang: String, word: String): List<SpatialDecoder.Tap> {
        val d = decoder(lang)
        val g = grid(lang)
        return word.map { c ->
            val point = g.centres[c] ?: run {
                val code = d.model.code(c)
                val base = if (code != 0) d.model.bases[code] else 0
                val baseChar = if (base != 0) d.model.character(base) else c
                g.centres[baseChar] ?: throw IllegalArgumentException("no key for '$c' in $lang")
            }
            d.score(g, point.x, point.y)
        }
    }

    /** The user's personal dictionary for a language: its names, slang and (for fr) English words. */
    private fun personalWords(lang: String): PersonalWords {
        val model = if (lang == "en") enModel else frModel
        val words = TypingCases.CORRECT_CASES.filter { it.lang == lang && it.personal }.map { it.word }
        return PersonalWords(model, words, emptyMap())
    }

    @Test fun heldOutTypingBenchmark() {
        val typos = TypingCases.TYPO_CASES
        val correct = TypingCases.CORRECT_CASES
        println("== typing benchmark: ${typos.size} typos (${typos.count { it.lang == "en" }} en, ${typos.count { it.lang == "fr" }} fr), ${correct.size} correct words ==")

        // Phase 1: typos must be corrected to the expected word.
        enDecoder.personal = null
        frDecoder.personal = null
        var fixed = 0
        val missed = ArrayList<String>()
        val fixedIds = HashSet<String>()
        val typoMs = nowMs()
        for (case in typos) {
            val decision = decoder(case.lang).decide(case.typed, taps(case.lang, case.typed), previous = -1, swears = false)
            if (decision.replace == case.expected) { fixed++; fixedIds += case.id }
            else missed += "${case.id} [${case.cat}/${case.lang}] '${case.typed}' -> expected '${case.expected}' got '${decision.replace}'"
        }
        val typoMsTotal = nowMs() - typoMs
        println("typos fixed: $fixed/${typos.size}  (${"%.1f".format(typoMsTotal)} ms total, ${"%.2f".format(typoMsTotal / typos.size)} ms/word)")
        missed.forEach { println("MISSED $it") }
        val fixedByCat = typos.groupBy { it.cat }.map { (cat, cases) -> "$cat=${cases.count { it.id in fixedIds }}/${cases.size}" }
        println("fixed by category: ${fixedByCat.joinToString(" ")}")

        // Phase 2: correct words must not be changed, with and without the personal dictionary.
        for (config in listOf(false, true)) {
            if (config) {
                enDecoder.personal = personalWords("en")
                frDecoder.personal = personalWords("fr")
            } else {
                enDecoder.personal = null
                frDecoder.personal = null
            }
            var broken = 0
            val brokenList = ArrayList<String>()
            val correctMs = nowMs()
            for (case in correct) {
                val typed = case.word.lowercase()
                val decision = decoder(case.lang).decide(typed, taps(case.lang, typed), previous = -1, swears = false)
                if (decision.replace != null) {
                    broken++
                    brokenList += "${case.id} [${case.cat}/${case.lang}] '${typed}' -> '${decision.replace}'"
                }
            }
            val correctMsTotal = nowMs() - correctMs
            println("correct words changed (personal dictionary ${if (config) "ON" else "OFF"}): $broken/${correct.size}  (${"%.1f".format(correctMsTotal)} ms total)")
            brokenList.forEach { println("BROKEN $it") }
            if (config) {
                assertTrue("broken with personal $broken above ceiling $CEIL_BROKEN_PERSONAL", broken <= CEIL_BROKEN_PERSONAL)
            } else {
                assertTrue("broken without personal $broken above ceiling $CEIL_BROKEN_NOPERSONAL", broken <= CEIL_BROKEN_NOPERSONAL)
            }
        }

        // Phase 3: the LearnedWords gate. Known words (model or personal dictionary) must not be offered for
        // learning; invented words the model does not know should be.
        var wrongLearn = 0
        var gateAgree = 0
        var gateTotal = 0
        val gateMs = nowMs()
        for (lang in listOf("en", "fr")) {
            val model = if (lang == "en") enModel else frModel
            val personal = personalWords(lang)
            val spells: (Char) -> Boolean = { c -> model.code(c) != 0 }
            val knows: (String) -> Boolean = { w -> model.index(w.lowercase()) >= 0 || model.known(w) || personal.owns(w) }
            val before = if (lang == "en") "we say " else "on dit "
            for (case in correct.filter { it.lang == lang }) {
                gateTotal++
                val candidate = LearnedWords.candidate(case.word.lowercase(), before, spells, knows)
                if (candidate != null) {
                    wrongLearn++
                    println("WRONG-LEARN ${case.id}: known word '${case.word}' would be learned as '$candidate'")
                } else gateAgree++
            }
            for ((_, word) in TypingCases.INVENTED_WORDS.filter { it.first == lang }) {
                gateTotal++
                val expected = if (knows(word)) null else word
                val candidate = LearnedWords.candidate(word, before, spells, knows)
                if (candidate == expected) gateAgree++
                else println("GATE-MISMATCH invented '$word': expected $expected got $candidate (knows=${knows(word)})")
            }
        }
        val gateMsTotal = nowMs() - gateMs
        println("learned-words gate: agree $gateAgree/$gateTotal, wrong-learn (known word offered) $wrongLearn  (${"%.1f".format(gateMsTotal)} ms total)")
        println("== totals: typos fixed=$fixed/${typos.size} ==")

        assertTrue("typos fixed $fixed below floor $FLOOR_TYPO_FIXED", fixed >= FLOOR_TYPO_FIXED)
        assertTrue("wrong-learn $wrongLearn above ceiling $CEIL_WRONG_LEARN", wrongLearn <= CEIL_WRONG_LEARN)
        assertTrue("gate agree $gateAgree below floor $FLOOR_GATE_AGREE", gateAgree >= FLOOR_GATE_AGREE)
    }
}
