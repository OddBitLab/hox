package com.oddbitlab.hox.round

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.oddbitlab.hox.speech.DictationEdits
import com.oddbitlab.hox.speech.DictationFix
import com.oddbitlab.hox.speech.DictationFixes
import com.oddbitlab.hox.speech.DictationOutcome
import com.oddbitlab.hox.speech.VocabularySpelling
import com.oddbitlab.hox.speech.WordFrequency
import com.oddbitlab.hox.speech.WordReplacement
import com.oddbitlab.hox.speech.WordReplacements
import com.oddbitlab.hox.round.RoundSupport.nowMs

/** Adversarial tests for the dictation learning machinery: corrections that teach a common word the wrong
 * way, contradicting fixes, A->B->A loops, very long text, emoji, all caps, empty text. */
class AdversarialTest {
    private fun learn(vararg corrections: Triple<String, String, String>, records: List<DictationFix> = emptyList()): List<DictationFix> {
        var out = records
        var at = 1L
        for ((heard, inserted, final) in corrections) {
            val edit = DictationEdits.classify(heard, inserted, final)
            assertTrue("no edit classified for $heard -> $final", edit != null)
            out = DictationFixes.merge(out, edit!!, at++)
        }
        return out
    }

    private fun apply(records: List<DictationFix>, text: String): String =
        DictationFixes.apply(DictationFixes.usable(records, emptySet()), text)

    // ---- A correction that teaches a common word the wrong way ----

    /** DESIRED: correcting a one-word dictation "to" to "2" twice must not retarget every "to" in ordinary
     * text. The mid-sentence guard (withNumberedWord) only extends the hunk when a neighbour word exists, so
     * a single-word correction at the sentence start learns the bare pair "to"->"2".
     *
     * CONFIRMED BUG on night-fix-tests @ 237c0157: the pair "to"->"2" is learned and applied, turning
     * "i want to go home" into "i want 2 go home" until some kept dictation contradicts it away. */
    @Test fun aSingleWordCorrectionMustNotRetargetACommonWord() {
        val records = learn(Triple("to", "to", "2"), Triple("to", "to", "2"))
        assertEquals("i want to go home", apply(records, "i want to go home"))
        assertEquals("we need to talk", apply(records, "we need to talk"))
    }

    @Test fun aKeptDictationRetiresAWrongFix() {
        var records = learn(Triple("to", "to", "2"), Triple("to", "to", "2"))
        // The user dictates ordinary text and keeps it: that contradicts the fix and retires it.
        val kept = DictationEdits.classify("i want to go home", "i want to go home", "i want to go home")!!
        records = DictationFixes.merge(records, kept, 3)
        assertTrue("the contradicted fix must not be learned", DictationFixes.learned(records).isEmpty())
        assertEquals("i want to go home", apply(records, "i want to go home"))
        assertEquals("we need to talk", apply(records, "we need to talk"))
    }

    // ---- Two fixes that contradict ----

    @Test fun twoMeaningsForTheSameHeardWordsAreNeverLearned() {
        val records = learn(
            Triple("we saw their car", "we saw their car", "we saw there car"),
            Triple("we saw their car", "we saw their car", "we saw there car"),
            Triple("we saw their car", "we saw their car", "we saw they're car"),
            Triple("we saw their car", "we saw their car", "we saw they're car"),
        )
        assertTrue("two meanings for 'their' must learn nothing", DictationFixes.learned(records).isEmpty())
        assertEquals("we saw their car", apply(records, "we saw their car"))
        assertEquals("their car is red", apply(records, "their car is red"))
    }

    // ---- Loops A->B->A ----

    @Test fun aFixTakenBackRetiresTheOriginalAndConverges() {
        var records = learn(
            Triple("we met sara at noon", "we met sara at noon", "we met Sarah at noon"),
            Triple("we met sara at noon", "we met sara at noon", "we met Sarah at noon"),
        )
        assertEquals(1, DictationFixes.learned(records).size)
        // The user takes the fix back: dictates "Sarah" and corrects it to "sara", twice.
        records = learn(
            Triple("we met Sarah at noon", "we met Sarah at noon", "we met sara at noon"),
            Triple("we met Sarah at noon", "we met Sarah at noon", "we met sara at noon"),
            records = records,
        )
        val learned = DictationFixes.learned(records)
        assertTrue("the retired fix must not be learned", learned.none { it.heard == "sara" })
        assertTrue("the reversal must be learned", learned.any { it.heard == "sarah" && it.meant == "sara" })
        // Applying converges: no oscillation between the two meanings.
        val once = apply(records, "we met sarah at noon")
        val twice = apply(records, once)
        assertEquals("we met sara at noon", once)
        assertEquals(once, twice)
        assertEquals("we met sara at noon", apply(records, "we met sara at noon"))
    }

    // ---- A fix learned in one phrase must stay out of another (context) ----

    @Test fun aFixLearnedInOnePhraseStaysOutOfAnother() {
        var records = learn(
            Triple("we saw there car", "we saw there car", "we saw their car"),
            Triple("we saw there car", "we saw there car", "we saw their car"),
        )
        // The user dictates "we went there yesterday" and keeps it.
        val kept = DictationEdits.classify("we went there yesterday", "we went there yesterday", "we went there yesterday")!!
        records = DictationFixes.merge(records, kept, 3)
        assertEquals("we saw their car", apply(records, "we saw there car"))
        assertEquals("we went there yesterday", apply(records, "we went there yesterday"))
    }

    @Test fun aDisabledFixTakesNoContradiction() {
        var records = learn(
            Triple("we saw there car", "we saw there car", "we saw their car"),
            Triple("we saw there car", "we saw there car", "we saw their car"),
        )
        val id = records.single().id
        val kept = DictationEdits.classify("we went there yesterday", "we went there yesterday", "we went there yesterday")!!
        records = DictationFixes.merge(records, kept, 3, disabled = setOf(id))
        assertEquals(0, records.single().contradictions)
    }

    // ---- A vocabulary term that is a case-variant of an ordinary word ----

    @Test fun aCaseOnlyVocabularyTermDoesNotRecapitaliseAnOrdinaryWord() {
        // Closed-class words are protected even with no frequency model warm.
        assertEquals("Tell us about your trip", VocabularySpelling.apply(listOf("US"), "Tell us about your trip"))
        assertEquals("Give it to me please", VocabularySpelling.apply(listOf("IT"), "Give it to me please"))
        assertEquals("It's up to us to decide", VocabularySpelling.apply(listOf("IT", "US"), "It's up to us to decide"))
        assertEquals("I am happy today", VocabularySpelling.apply(listOf("AM"), "I am happy today"))
        assertEquals("I have no idea", VocabularySpelling.apply(listOf("NO"), "I have no idea"))
        // A term that is not an ordinary word still fixes its spelling.
        assertEquals("i love 🍕 at Zylpha", VocabularySpelling.apply(listOf("Zylpha"), "i love 🍕 at zylpha"))
        assertEquals("we love Sprucebox for notes",
            VocabularySpelling.apply(listOf("Sprucebox"), "we love sprucebox for notes"))
        // With a frequency model, ordinary content words are protected too.
        val fr = object : WordFrequency {
            override fun unigramCost(word: String): Double? =
                mapOf("pierre" to 8.0, "marche" to 9.5, "rose" to 9.8)[word]
            override fun isKnown(word: String) = unigramCost(word) != null
            override fun pairCost(prev: String, word: String): Double? = null
            override fun hasPair(prev: String, word: String) = false
        }
        assertEquals("Il a lancé une pierre dans l'étang.",
            VocabularySpelling.apply(listOf("Pierre"), "Il a lancé une pierre dans l'étang.", "fr", fr))
        assertEquals("Il marche vite", VocabularySpelling.apply(listOf("Marche"), "Il marche vite", "fr", fr))
        assertEquals("une chemise rose", VocabularySpelling.apply(listOf("Rose"), "une chemise rose", "fr", fr))
        // The model's own mid-sentence capital still earns the term's spelling.
        assertEquals("Je vois PIERRE arriver",
            VocabularySpelling.apply(listOf("PIERRE"), "Je vois Pierre arriver", "fr", fr))
        // A term that is clearly not a word still applies.
        assertEquals("mon iPhone est là", VocabularySpelling.apply(listOf("iPhone"), "mon iphone est là", "fr", fr))
        // Multi-word terms are not case-only rewrites of one word.
        assertEquals("la Patisserie Rose fermera demain",
            VocabularySpelling.apply(listOf("Patisserie Rose"), "la patisserie rose fermera demain", "fr", fr))
    }

    // ---- Very long text ----

    @Test fun veryLongTextIsBoundedAndFast() {
        // Far too long to judge: null, quickly.
        val tooLong = (1..401).joinToString(" ") { "word$it" }
        assertNull(DictationEdits.classify(null, tooLong, "word"))
        // 400 words with one fix still classifies, in reasonable time.
        val heard400 = (1..400).joinToString(" ") { if (it == 200) "rake" else "word$it" }
        val final400 = heard400.replace(" rake ", " rig ")
        val t0 = nowMs()
        val edit = DictationEdits.classify(heard400, heard400, final400)
        val classifyMs = nowMs() - t0
        assertEquals(DictationOutcome.Edited, edit?.outcome)
        assertEquals("rake", edit!!.pairs.single().heard)
        println("classify 400 words: ${"%.1f".format(classifyMs)} ms")
        // The diff cell cap: a 400-word dictation redictated as 800 different words takes the single-hunk
        // path instead of a 320k-cell table.
        val a = (1..400).joinToString(" ") { "a$it" }
        val b = (1..800).joinToString(" ") { "b$it" }
        val redone = DictationEdits.redictation(null, a, b)
        assertEquals(DictationOutcome.Redictated, redone?.outcome)
        assertTrue(redone!!.pairs.isEmpty())
        // apply over a very long text with many fixes: correct and fast.
        var records = emptyList<DictationFix>()
        var at = 1L
        for (i in 1..50) {
            val edit = DictationEdits.classify("we met sara$i at noon", "we met sara$i at noon", "we met Sarah$i at noon")!!
            records = DictationFixes.merge(records, edit, at++)
            records = DictationFixes.merge(records, edit, at++)
        }
        val words = List(2500) { i -> if (i % 25 == 0) "sara${(i / 25) % 50 + 1}" else "word$i" }
        val bigText = words.joinToString(" ")
        val expected = words.joinToString(" ") { if (it.startsWith("sara")) "Sarah" + it.removePrefix("sara") else it }
        val t1 = nowMs()
        val out = apply(records, bigText)
        val applyMs = nowMs() - t1
        println("apply ${words.size} words with ${records.size} fixes: ${"%.1f".format(applyMs)} ms")
        assertTrue("apply must stay fast, took ${"%.1f".format(applyMs)} ms", applyMs < 5000)
        assertEquals(expected, out)
        // The record list is capped.
        var many = emptyList<DictationFix>()
        for (i in 1..1100) {
            val edit = DictationEdits.classify("we met sara$i at noon", "we met sara$i at noon", "we met Sarah$i at noon")!!
            many = DictationFixes.merge(many, edit, i.toLong())
        }
        assertTrue("records capped at ${DictationFixes.maxRecords}, got ${many.size}", many.size <= DictationFixes.maxRecords)
    }

    // ---- Emoji ----

    @Test fun emojiPassThroughUnharmed() {
        // An all-emoji dictation has no words: nothing to judge.
        assertNull(DictationEdits.classify("🍕🍕", "🍕🍕", "🍕🍕"))
        // A kept dictation with emoji is kept.
        val kept = DictationEdits.classify("i love pizza 🍕", "i love pizza 🍕", "i love pizza 🍕")
        assertEquals(DictationOutcome.Kept, kept?.outcome)
        // A learned fix applies around emoji without eating them.
        val real = learn(
            Triple("turn on rake now", "turn on rake now", "turn on rig now"),
            Triple("turn on rake now", "turn on rake now", "turn on rig now"),
        )
        assertEquals("turn on rig 🍕 and rig 🍕 again", apply(real, "turn on rake 🍕 and rake 🍕 again"))
        assertEquals("i love 🍕 at Zylpha", VocabularySpelling.apply(listOf("Zylpha"), "i love 🍕 at zylpha"))
        assertEquals("🍕🍕", apply(real, "🍕🍕"))
    }

    // ---- All caps ----

    @Test fun allCapsTextFollowsTheOriginalCase() {
        val records = learn(
            Triple("turn on rake now", "turn on rake now", "turn on rig now"),
            Triple("turn on rake now", "turn on rake now", "turn on rig now"),
        )
        assertEquals("TURN ON RIG NOW", apply(records, "TURN ON RAKE NOW"))
        assertEquals("Turn on rig now", apply(records, "Turn on rake now"))
        assertEquals("turn on rig now", apply(records, "turn on rake now"))
    }

    /** DESIRED: a fix learned FROM an all-caps correction must not force capitals onto lowercase text; the
     * meant spelling should follow the original's case like any other fix.
     *
     * CONFIRMED BUG on night-fix-tests @ 237c0157: the all-caps meant spelling ("RIG") is stored with its
     * capitals and matchCase keeps them everywhere, so lowercase text gets "turn on RIG now". */
    @Test fun aFixLearnedFromAllCapsMustNotForceCaps() {
        val records = learn(
            Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"),
            Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"),
        )
        assertEquals("turn on rig now", apply(records, "turn on rake now"))
        assertEquals("Turn on rig now", apply(records, "Turn on rake now"))
    }

    // ---- Empty text ----

    @Test fun emptyAndBlankInputsAreSafe() {
        assertNull(DictationEdits.classify(null, "", ""))
        assertNull(DictationEdits.classify(null, "   ", "  "))
        assertEquals(DictationOutcome.Deleted, DictationEdits.classify(null, "word", "")?.outcome)
        assertEquals("", DictationFixes.apply(emptyList(), ""))
        assertEquals("text", DictationFixes.apply(emptyList(), "text"))
        assertEquals("", DictationFixes.apply(listOf(DictationFix("a", "b", 2, 0)), ""))
        assertEquals("", VocabularySpelling.apply(listOf("Zylpha"), ""))
        assertEquals("text", VocabularySpelling.apply(emptyList(), "text"))
        assertEquals("", WordReplacements.apply(listOf(WordReplacement("a", "b")), ""))
        assertEquals("text", WordReplacements.apply(emptyList(), "text"))
        assertEquals(emptyList<DictationFix>(), DictationFixes.decode(""))
        assertEquals("", DictationFixes.encode(emptyList()))
        val kept = DictationEdits.classify("hello there", "hello there", "hello there")!!
        assertEquals(emptyList<DictationFix>(), DictationFixes.merge(emptyList(), kept, 1))
        assertEquals(DictationOutcome.Redictated, DictationEdits.redictation(null, "hello there", "")?.outcome)
        // encode/decode round-trips a fix with contexts and escapes.
        val records = learn(Triple("we met sara at noon", "we met sara at noon", "we met Sarah at noon"))
        assertEquals(records, DictationFixes.decode(DictationFixes.encode(records)))
    }

    // ---- Hyphen-only corrections ----

    /** DESIRED: correcting "est ce" to "est-ce" teaches the fix.
     *
     * CONFIRMED BUG on night-fix-tests @ 237c0157: DictationText.words splits on the hyphen on both sides,
     * so inserted and final have identical word lists, the diff is empty and the correction is classified as
     * Kept: nothing is learned (this is also the fr-split-3..6 misses in the dictation benchmark). */
    @Test fun aHyphenOnlyCorrectionIsLearned() {
        val edit = DictationEdits.classify("on demande est ce que il vient", "on demande est ce que il vient", "on demande est-ce que il vient")
        assertEquals(DictationOutcome.Edited, edit?.outcome)
        assertTrue(edit!!.pairs.isNotEmpty())
    }
}
