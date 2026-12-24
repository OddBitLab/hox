package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The readings of a word as two or three that the late-correction model chooses among, and how the choice is weighed.
 * No model is needed here. */
class LateSplitsTest {
    private companion object {
        val models = HashMap<String, TypingModel>()
        fun model(lang: String) = models.getOrPut(lang) { TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang) }
        val splits = LateSplits()
    }

    private fun read(lang: String, word: String, next: String, previous: String? = null, swears: Boolean = false,
                     others: List<String> = emptyList()): List<LateCandidate> {
        val m = model(lang)
        return splits.candidates(LateGlued(m, word, previous?.let(m::context) ?: -1, m.index(next), 12.0, 0.0,
            if (lang == "en") 1.5 else 1.25, swears), others)
    }

    private fun words(lang: String, word: String, next: String, previous: String? = null) = read(lang, word, next, previous).map { it.word }

    @Test fun distancesAreTheTrainingReferences() {
        val rows = mapOf(
            "en" to listOf("szz see 1.24", "gooddzy goodday 0.55", "thz the 0.62", "im i'm 0.25", "proejctor projector 0.75",
                "helo hello 0.65", "helllo hello 0.65", "bdw btw 1.55", "cafe café 0.22", "seea sea 0.65", "wprd word 0.55", "teh the 0.75"),
            "fr" to listOf("czva çava 0.77", "sil s'il 0.25", "plait plaît 0.22", "pèrr père 0.55", "soirér soirée 0.55",
                "jvas jvais 1.0", "qvec avec 0.55", "oeuvre œuvre 1.22", "monde mondz 0.55", "bnjour bonjour 1.0"))
        for ((lang, lines) in rows) {
            val distance = KeyDistance(lang)
            for (line in lines) {
                val (typed, word, far) = line.split(' ')
                assertEquals(line, far.toDouble(), distance.of(typed, word, 3.0), 1e-9)
            }
            assertTrue(distance.of("abc", "xyz", 3.0) > 3.0)
        }
    }

    @Test fun gluedWordsComeApart() {
        assertTrue("see you" in words("en", "szzyou", "tomorrow"))
        assertTrue("good day" in words("en", "gooddzy", "my"))
        assertTrue("see you later" in words("en", "seeyoulater", "then"))
        assertTrue("by the way" in words("en", "bythzway", "i"))
        assertTrue("c'est pas" in words("fr", "cestpas", "grave"))
        assertTrue("je ne sais" in words("fr", "jenesais", "pas"))
        assertTrue("tout le monde" in words("fr", "toutlemondz", "est"))
        assertTrue("s'il te plaît" in words("fr", "silteplait", "on"))
    }

    @Test fun aSplitCostsWhatTheTrainingGaveIt() {
        val m = model("en")
        val c = read("en", "gooddzy", "my").single { it.word == "good day" }
        assertEquals(2.2 + 2.8 * 0.55, c.spatial, 1e-9)
        fun pairs(a: String, b: String): Double {
            val x = m.index(a); val y = m.index(b)
            return m.languageCost(x, y) + if (x >= 0 && m.pairCost(x, y) < 0) LateWords.unseenPair("en") else 0.0
        }
        assertEquals(1.5 * (m.languageCost(-1, m.index("good")) + 0.35 * pairs("good", "day") + pairs("day", "my")), c.lm, 1e-9)
        assertEquals(12.0 - pairs("day", "my"), c.nextDelta, 1e-9)
        assertEquals(m.hasPair("day", "my"), c.hasNextPair)
        assertEquals(2.8 + 2.6 * 0.62, read("en", "bythzway", "i").single { it.word == "by the way" }.spatial, 1e-9)
    }

    @Test fun aSplitThatExplainsNoMoreThanOneWordIsNotOffered() {
        // "projector" is as near as "project or" without a lost space.
        assertTrue(read("en", "proejctor", "and", others = listOf("projector")).none { ' ' in it.word })
        assertTrue(read("en", "onbaording", "went", others = listOf("onboarding")).none { ' ' in it.word })
    }

    @Test fun anUnknownWordIsWeighedAgainstTheWordsNearIt() {
        val near = read("fr", "jeudri", "prochain").single { it.word == "jeudi" }
        assertEquals(0.8 + 3.4 * 1.0, near.spatial, 1e-9)
    }

    @Test fun wordsOfOneOrTwoLettersOrTooManyStayWhole() {
        assertTrue(read("en", "zq", "went").none { ' ' in it.word })
        assertTrue(read("en", "seeyoulaterseeyoulaterseeyou", "went").none { ' ' in it.word })
    }

    @Test fun noPartOfASplitIsAWordNeverSuggested() {
        val m = model("en")
        val flagged = File("src/main/assets/typing/never-suggest.tsv").readLines().filter { !it.startsWith("#") && it.isNotBlank() }
            .map { it.split('\t') }.filter { (it[0] == "en" || it[0] == "*") && ' ' !in it[2] && it[2].length >= 3 && m.index(it[2]) >= 0 }
        assertTrue(flagged.isNotEmpty())
        val single = flagged.map { it[2] }.toSet()
        for ((_, _, word) in flagged) for (glued in listOf(word + "you", "the$word", "the" + word + "day"))
            for (c in read("en", glued, "is")) assertTrue(c.word.split(' ').none { it in single })
    }

    @Test fun theIndexIsSmallAndBuiltOnce() {
        for (lang in listOf("en", "fr")) {
            val index = splits.index(model(lang))
            assertSame(index, splits.index(model(lang)))
            assertTrue("${index.bytes}", index.bytes < 2_500_000)
        }
    }

    @Test fun anAskWithoutAGluedWordIsLeftAsItIs() {
        val ask = LateAsk("en", "I came ", "form", "work", listOf(LateCandidate("form", 0.0, 10.0, false, 0.0)), false)
        assertSame(ask, splits.complete(ask))
    }

    @Test fun aSplitThatChangesLettersNeedsAClearerLead() {
        val rules = FixerRules(emptySequence())
        fun lead(language: String, typed: String, split: String, by: Float) =
            rules.decide(language, listOf(typed, split), floatArrayOf(0f, by))
        for ((language, typed, split) in listOf(Triple("en", "kellan", "me plan"), Triple("en", "carbonara", "carbon area"),
                Triple("en", "chipotle", "chip bottle"), Triple("fr", "podvast", "pp va et"), Triple("en", "szzyou", "see you"))) {
            assertEquals(typed, lead(language, typed, split, 5.3f))
            assertEquals(split, lead(language, typed, split, 5.5f))
        }
        // Only the space, an apostrophe or an accent was missed: the margin of any split.
        for ((language, typed, split) in listOf(Triple("en", "seeyoulater", "see you later"), Triple("fr", "silteplait", "s'il te plaît"),
                Triple("fr", "cestpas", "c'est pas"), Triple("en", "Seeyoulater", "see you later"))) {
            assertEquals(typed, lead(language, typed, split, 3.9f))
            assertEquals(split, lead(language, typed, split, 4.1f))
        }
    }

    @Test fun severalWordsForOneNeedTheLargerMargin() {
        val rules = FixerRules(emptySequence())
        assertEquals("everyday", rules.decide("en", listOf("everyday", "every day"), floatArrayOf(0f, 3.9f)))
        assertEquals("every day", rules.decide("en", listOf("everyday", "every day"), floatArrayOf(0f, 4.1f)))
        assertEquals("from", rules.decide("en", listOf("form", "from"), floatArrayOf(0f, 2.1f)))
        assertFalse(rules.decide("en", listOf("form", "from"), floatArrayOf(0f, 1.9f)) == "from")
    }
}
