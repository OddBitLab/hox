package com.oddbitlab.hox.speech

import com.oddbitlab.hox.typing.TypingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** One test per defect found: a learned fix must stay contextual and must
 * never unlearn itself. Every probe runs twice: with no frequency model loaded (the cold-start fallback) and
 * with the shipped English+French typing models (the warm path), because the two paths judge ordinary words
 * differently. Each test also checks the fix was really learned and still applies where it was taught, so no
 * test can pass vacuously. All sentences are invented. */
class DictationLearnedRulesTest {
    private var at = 1L

    private fun teach(records: List<DictationFix>, heard: String, final: String, inserted: String = heard): List<DictationFix> {
        val edit = DictationEdits.classify(heard, inserted, final) ?: return records
        return DictationFixes.merge(records, edit, at++)
    }

    private fun applyTo(records: List<DictationFix>, text: String, frequency: WordFrequency? = null): String =
        DictationFixes.apply(DictationFixes.usable(records, emptySet()), text, frequency)

    /** The warm path: both shipped typing models, combined the way DictationOrdinary combines them. */
    private val warmFrequency by lazy {
        val en = TypingModelWordFrequency(TypingModel.file(File("src/main/assets/typing/en.hextm"), "en"))
        val fr = TypingModelWordFrequency(TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr"))
        object : WordFrequency {
            override fun unigramCost(word: String): Double? =
                listOfNotNull(en.unigramCost(word), fr.unigramCost(word)).minOrNull()
            override fun isKnown(word: String) = en.isKnown(word) || fr.isKnown(word)
            override fun pairCost(prev: String, word: String): Double? =
                listOfNotNull(en.pairCost(prev, word), fr.pairCost(prev, word)).minOrNull()
            override fun hasPair(prev: String, word: String) = en.hasPair(prev, word) || fr.hasPair(prev, word)
        }
    }

    /** Asserts the probe in both the cold (no model) and the warm (both models) path. */
    private fun assertBothWays(records: List<DictationFix>, input: String, expected: String) {
        assertEquals("cold path: $input", expected, applyTo(records, input))
        assertEquals("warm path: $input", expected, applyTo(records, input, warmFrequency))
    }

    // A. An accepted applied fix must count as support (or nothing), never against: when Hox itself applied the
    // fix and the person leaves the text, that is not a kept raw word.
    @Test fun acceptedAppliedFixDoesNotUnlearnItself() {
        var records = emptyList<DictationFix>()
        records = teach(records, "ask brigit today", "ask Brigit today")
        records = teach(records, "call brigit later", "call Brigit later")
        assertBothWays(records, "ask brigit today", "ask Brigit today")
        assertBothWays(records, "ask brigit tomorrow", "ask Brigit tomorrow")
        // Hox applies the fix itself; the person leaves the output untouched.
        records = teach(records, "ask brigit today", "ask Brigit today", inserted = "ask Brigit today")
        records = teach(records, "call brigit later", "call Brigit later", inserted = "call Brigit later")
        val learned = records.single { it.heard == "brigit" }
        assertEquals("an accepted applied fix is not kept evidence", 0, learned.kept)
        assertTrue("an accepted applied fix leaves no against context", learned.against.isEmpty())
        assertBothWays(records, "ask brigit tomorrow", "ask Brigit tomorrow")
        assertBothWays(records, "call brigit tomorrow", "call Brigit tomorrow")
        // The same for a fix whose two sides have the same lower-case words (a hyphen).
        var hyphen = emptyList<DictationFix>()
        hyphen = teach(hyphen, "a long term plan", "a long-term plan")
        hyphen = teach(hyphen, "the long term view", "the long-term view")
        assertBothWays(hyphen, "a long term view", "a long-term view")
        hyphen = teach(hyphen, "a long term plan", "a long-term plan", inserted = "a long-term plan")
        hyphen = teach(hyphen, "the long term view", "the long-term view", inserted = "the long-term view")
        val learnedHyphen = hyphen.single { it.heard == "long term" }
        assertEquals("an accepted applied hyphen fix is not kept evidence", 0, learnedHyphen.kept)
        assertBothWays(hyphen, "a long term view", "a long-term view")
    }

    // B. One sighting of a closed-class word with one matching neighbour is not enough for an ordinary word.
    @Test fun oneSightingWithOneCommonNeighbourIsNotEnough() {
        var records = emptyList<DictationFix>()
        records = teach(records, "i know your right", "i know you're right")
        assertEquals("the fix was learned once", 1, records.single { it.heard == "your" }.count)
        assertBothWays(records, "i know your name", "i know your name")
        var fr = emptyList<DictationFix>()
        fr = teach(fr, "la ville ou j'habite", "la ville où j'habite")
        assertEquals("the fix was learned once", 1, fr.single { it.heard == "ou" }.count)
        assertBothWays(fr, "la ville ou le village", "la ville ou le village")
    }

    // C. No apostrophe bonus at the start of a sentence for a once-taught ordinary word.
    @Test fun noApostropheBonusAtSentenceStart() {
        var records = emptyList<DictationFix>()
        records = teach(records, "je crois quelle vient", "je crois qu'elle vient")
        assertEquals("the fix was learned once", 1, records.single { it.heard == "quelle" }.count)
        assertBothWays(records, "je crois quelle vient", "je crois qu'elle vient")
        assertBothWays(records, "Quelle belle journée", "Quelle belle journée")
        var en = emptyList<DictationFix>()
        en = teach(en, "i think well go", "i think we'll go")
        assertEquals("the fix was learned once", 1, en.single { it.heard == "well" }.count)
        assertBothWays(en, "i think well go", "i think we'll go")
        assertBothWays(en, "Well done", "Well done")
    }

    // D. A number fix keeps its carrier word and its number context.
    @Test fun numberFixKeepsItsCarrierAndContext() {
        var records = emptyList<DictationFix>()
        records = teach(records, "book room for now", "book room 4 now")
        assertBothWays(records, "book room for now", "book room 4 now")
        assertBothWays(records, "reserve a room for tomorrow", "reserve a room for tomorrow")
        var fr = emptyList<DictationFix>()
        fr = teach(fr, "numéro un", "numéro 1")
        fr = teach(fr, "page un", "page 1")
        assertBothWays(fr, "numéro un", "numéro 1")
        assertBothWays(fr, "page un", "page 1")
        assertBothWays(fr, "un chat arrive", "un chat arrive")
    }

    // E. A phrasal form taught at the end of a sentence does not rewrite the same words mid-sentence.
    @Test fun phrasalFormAtSentenceEndStaysContextual() {
        var records = emptyList<DictationFix>()
        records = teach(records, "i did the set up", "i did the setup")
        assertBothWays(records, "i did the set up", "i did the setup")
        assertBothWays(records, "it is already set up", "it is already set up")
    }

    // F. Support and doubt treat an empty edge the same way: kept uses at an edge count against.
    @Test fun keptEdgeUseCountsAgainst() {
        var records = emptyList<DictationFix>()
        records = teach(records, "on to stage", "onto stage")
        records = teach(records, "on to base", "onto base")
        assertBothWays(records, "on to stage", "onto stage")
        repeat(10) { records = teach(records, "on to read", "on to read") }
        val learned = records.single { it.heard == "on to" }
        assertEquals("the kept uses were recorded", 10, learned.kept)
        assertBothWays(records, "on to help", "on to help")
    }

    // G. A sentence-initial correction must not lowercase a taught name spelling.
    @Test fun sentenceInitialCorrectionKeepsTaughtSpelling() {
        var records = emptyList<DictationFix>()
        records = teach(records, "ask cloud", "ask Claude")
        // Hox capitalizes the sentence start; the person corrects the name there.
        records = teach(records, "cloud is fast", "Claude is fast", inserted = "Cloud is fast")
        assertEquals("the taught capital spelling survives", "Claude", records.single { it.heard == "cloud" }.meant)
        assertBothWays(records, "ask cloud", "ask Claude")
        assertBothWays(records, "tell cloud later", "tell Claude later")
    }

    // H. Two ordinary words that do not sound alike are a change of mind, not a mishearing.
    @Test fun styleRewriteIsNotAHearingMistake() {
        var records = emptyList<DictationFix>()
        records = teach(records, "good morning", "good evening")
        records = teach(records, "great morning", "great evening")
        assertEquals("the rewrite was learned", 2, records.single { it.heard == "morning" }.count)
        assertBothWays(records, "this morning works", "this morning works")
        assertBothWays(records, "our morning walk", "our morning walk")
    }

    // I. The mention guard stops at clause punctuation.
    @Test fun mentionGuardStopsAtClausePunctuation() {
        var records = emptyList<DictationFix>()
        records = teach(records, "ask cloud about the plan", "ask Claude about the plan")
        records = teach(records, "call cloud tonight", "call Claude tonight")
        assertBothWays(records, "ask cloud about the plan", "ask Claude about the plan")
        assertBothWays(records, "i sent the letter, cloud replied", "i sent the letter, Claude replied")
        assertBothWays(records, "the word cloud stays", "the word cloud stays")
    }

    // J. A fix taught only as the whole text applies when the whole text is the word again.
    @Test fun wholeTextTaughtFixAppliesToWholeTextAgain() {
        var records = emptyList<DictationFix>()
        repeat(3) { records = teach(records, "l ecole", "l'école") }
        assertEquals("taught three times as the whole text", 3, records.single { it.heard == "l ecole" }.count)
        assertBothWays(records, "l ecole", "l'école")
    }

    // K. After a contradicted meaning, enough later corrections of the newer meaning win.
    @Test fun newerMeaningWinsAfterContradiction() {
        var records = emptyList<DictationFix>()
        records = teach(records, "ask brigit today", "ask Bridget today")
        records = teach(records, "call brigit later", "call Bridget later")
        // The person takes the applied fix back: the name is Brigit, not Bridget.
        records = teach(records, "ask brigit today", "ask brigit today", inserted = "ask Bridget today")
        assertEquals("the take-back was recorded", 1, records.single { it.meant == "Bridget" }.contradictions)
        repeat(5) { records = teach(records, "ask brigit today", "ask Brigit today") }
        assertBothWays(records, "ask brigit today", "ask Brigit today")
        assertBothWays(records, "ask brigit tomorrow", "ask Brigit tomorrow")
    }

    // L. Eviction never drops the record or context just learned.
    @Test fun evictionNeverDropsTheJustLearned() {
        // A 17th context on one side is stored; the weakest older one goes.
        val near = (1..16).associate { "<w$it" to 1 } + mapOf(">tail" to 3)
        var records = listOf(DictationFix("cloud", "Claude", 2, 0, 1, near = near))
        val edit = DictationEdit(DictationOutcome.Edited,
            listOf(DictationEditPair("cloud", "cloud", "Claude").around("w17", "tail")), 3, 1)
        records = DictationFixes.merge(records, edit, 2)
        val stored = records.single().near
        assertEquals("the just-taught context is stored", 1, stored["<w17"] ?: 0)
        assertEquals("a side keeps at most 16 contexts", 16, stored.keys.count { it.startsWith("<") })
        // Kept evidence in a new context is stored too, not dropped at once.
        val against = (1..16).associate { ">k$it" to 1 }
        var kept = listOf(DictationFix("cloud", "Claude", 2, 0, 1, against = against))
        val keptEdit = DictationEdit(DictationOutcome.Kept, emptyList(), 3, 0,
            keptHeard = listOf(listOf("seen", "cloud", "k17")))
        kept = DictationFixes.merge(kept, keptEdit, 2)
        assertEquals("the just-kept context is stored", 1, kept.single().against[">k17"] ?: 0)
        // A new lesson survives when 1000 records exist; the weakest oldest goes.
        val full = (1..1000).map { DictationFix("heard$it", "Meant$it", 1, 0, it.toLong()) }
        val newEdit = DictationEdit(DictationOutcome.Edited,
            listOf(DictationEditPair("brandnew", "brandnew", "BrandNew").around("ask", "today")), 3, 1)
        val merged = DictationFixes.merge(full, newEdit, 1001)
        assertEquals(1000, merged.size)
        assertEquals("the just-learned lesson survives", 1, merged.count { it.heard == "brandnew" })
    }
}
