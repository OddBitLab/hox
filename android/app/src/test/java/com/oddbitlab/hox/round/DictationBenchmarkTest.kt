package com.oddbitlab.hox.round

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.oddbitlab.hox.speech.DictationEdits
import com.oddbitlab.hox.speech.DictationFix
import com.oddbitlab.hox.speech.DictationFixes
import com.oddbitlab.hox.speech.DictationText
import com.oddbitlab.hox.speech.VocabularySpelling
import com.oddbitlab.hox.speech.WordReplacement
import com.oddbitlab.hox.speech.WordReplacements
import com.oddbitlab.hox.round.RoundSupport.containsPhrase
import com.oddbitlab.hox.round.RoundSupport.fixingPipeline
import com.oddbitlab.hox.round.RoundSupport.nowMs

/** Held-out EN+FR benchmark for learning from dictation corrections (DictationEdits, DictationFixes,
 * VocabularySpelling, WordReplacements). 100 fix cases (learned from two simulated corrections each, or
 * given as vocabulary / Word replacement config) and 100 normal sentences that must not change.
 *
 * The test only fails below the floors measured on this branch (see companion object), so the integrator
 * can run it on other branches: higher fixed, lower broken/regressed/unstable all pass. Counts are printed
 * to stdout (also captured in the test XML report). */
class DictationBenchmarkTest {
    companion object {
        // Baseline measured on night-fix-tests at 237c0157 (2026-12-19): fixed=93/100 (the 7 misses are
        // fr-numbers-8/9, FR number words fail plausibility, and fr-split-2..6, hyphen-only corrections are
        // invisible to the word diff), broken=0, regressed=0, unstable=0, learned=85/91. Update only with a
        // measured run printed to stdout.
        const val FLOOR_FIXED = 93
        const val CEIL_BROKEN = 0
        const val CEIL_REGRESSED = 0
        const val CEIL_UNSTABLE = 0
        const val FLOOR_LEARNED = 85
    }

    private val fixes = DictationCases.FIX_CASES
    private val keeps = DictationCases.KEEP_CASES
    private val replacements = fixes.filter { it.mech == Mech.REPLACE }.map { WordReplacement(it.heard, it.meant) }
    private val vocabulary = fixes.filter { it.mech == Mech.VOCAB }.map { it.meant }

    /** Learns every LEARN case from its two carriers, the way DictationFixStore.record folds each dictation. */
    private fun learnAll(): Pair<List<DictationFix>, Map<String, String>> {
        var records = emptyList<DictationFix>()
        var at = 1L
        val stage = HashMap<String, String>()
        for (case in fixes.filter { it.mech == Mech.LEARN }) {
            var paired = false
            for (carrier in listOf(case.carrierA, case.carrierB)) {
                val inserted = carrier.format(case.heard)
                val final = carrier.format(case.meant)
                val edit = DictationEdits.classify(inserted, inserted, final)
                if (edit == null) { stage[case.id] = "classify returned null"; continue }
                if (edit.pairs.any { DictationText.phraseKey(it.heard) == DictationText.phraseKey(case.heard) }) paired = true
                records = DictationFixes.merge(records, edit, at++)
            }
            if (!paired) stage[case.id] = "no pair classified for '${case.heard}' -> '${case.meant}'"
        }
        val learnedKeys = DictationFixes.learned(records).map { DictationText.phraseKey(it.heard) }.toSet()
        for (case in fixes.filter { it.mech == Mech.LEARN })
            if (DictationText.phraseKey(case.heard) !in learnedKeys && case.id !in stage)
                stage[case.id] = "pair classified but not learned (count<2, contradicted, or shared heard words)"
        return records to stage
    }

    @Test fun benchmarkDataIsHygienic() {
        // Every heard phrase is unique across cases (learned() requires one meaning per heard words).
        val heardKeys = fixes.filter { it.mech == Mech.LEARN }.map { DictationText.phraseKey(it.heard) }
        assertEquals("duplicate heard phrases: ${heardKeys.groupBy { it }.filter { it.value.size > 1 }.keys}",
            heardKeys.size, heardKeys.toSet().size)
        // Carriers hold exactly one %s, mid-sentence.
        for (case in fixes.filter { it.mech == Mech.LEARN }) {
            for (carrier in listOf(case.carrierA, case.carrierB)) {
                assertEquals("${case.id}: carrier needs exactly one %s", 1, Regex("%s").findAll(carrier).count())
                assertTrue("${case.id}: carrier must not start with %s", !carrier.startsWith("%s"))
                assertTrue("${case.id}: carrier must not end with %s", !carrier.endsWith("%s"))
            }
        }
        // No text may contain another case's heard phrase (kept dictations would contradict that fix, and
        // apply would rewrite it). Each test text may contain only its own case's phrase; a case-only fix
        // (jean->Jean) legitimately keeps its own word keys in the expected text.
        val learnHeard = fixes.filter { it.mech == Mech.LEARN }.map { it.heard }
        val replaceHeard = fixes.filter { it.mech == Mech.REPLACE }.map { it.heard }
        val problems = ArrayList<String>()
        fun checkText(label: String, text: String, own: FixCase?, isExpected: Boolean) {
            val ownHeard = own?.heard
            val caseOnly = own != null && DictationText.phraseKey(own.heard) == DictationText.phraseKey(own.meant)
            for (heard in learnHeard + replaceHeard) {
                if (heard == ownHeard && (!isExpected || caseOnly)) continue
                if (containsPhrase(text, heard)) problems += "$label contains heard phrase '$heard'"
            }
            for (case in fixes.filter { it.mech == Mech.VOCAB }) {
                if (case === own) continue
                if (VocabularySpelling.apply(listOf(case.meant), text) != text)
                    problems += "$label would be respelled by vocabulary term '${case.meant}'"
            }
            for (case in fixes.filter { it.mech == Mech.REPLACE }) {
                if (case === own) continue
                if (WordReplacements.apply(listOf(WordReplacement(case.heard, case.meant)), text) != text)
                    problems += "$label would be rewritten by replacement '${case.heard}'"
            }
        }
        for (case in fixes) {
            checkText("${case.id} testHeard", case.testHeard, case, isExpected = false)
            checkText("${case.id} testExpected", case.testExpected, case, isExpected = true)
            if (case.mech == Mech.LEARN) {
                // The carrier filler words (outside the %s span) must be clean too.
                for (carrier in listOf(case.carrierA, case.carrierB)) {
                    val filled = carrier.format(case.heard)
                    val span = filled.indexOf(case.heard)
                    val rest = filled.removeRange(span, span + case.heard.length)
                    checkText("${case.id} carrier filler", rest, null, isExpected = false)
                }
            }
        }
        for (keep in keeps) checkText("${keep.id} keep", keep.text, null, isExpected = false)
        assertTrue("hygiene problems:\n${problems.joinToString("\n")}", problems.isEmpty())
    }

    @Test fun heldOutDictationBenchmark() {
        val (records0, stage) = learnAll()
        val learnedCount = DictationFixes.learned(records0).size
        val learnCases = fixes.count { it.mech == Mech.LEARN }
        println("== dictation benchmark: ${fixes.size} fix cases ($learnCases learned, ${fixes.count { it.mech == Mech.VOCAB }} vocabulary, ${fixes.count { it.mech == Mech.REPLACE }} replacement), ${keeps.size} keep cases ==")
        println("learned fixes after training: $learnedCount/$learnCases")

        // Phase 2: held-out evaluation of every fix case.
        var fixed = 0
        val missed = ArrayList<String>()
        val evalMs = nowMs()
        for (case in fixes) {
            val out = fixingPipeline(records0, replacements, vocabulary, case.testHeard)
            if (out == case.testExpected) fixed++
            else {
                val why = stage[case.id] ?: "learned but not applied in this context"
                missed += "${case.id} [${case.cat}/${case.lang}/${case.mech}] '${case.heard}'->'${case.meant}': expected [${case.testExpected}] got [$out] ($why)"
            }
        }
        val evalMsTotal = nowMs() - evalMs
        println("fixed: $fixed/${fixes.size}  (eval ${"%.1f".format(evalMsTotal)} ms total, ${"%.2f".format(evalMsTotal / fixes.size)} ms/case)")
        missed.forEach { println("MISSED $it") }

        // Phase 3: every keep case is dictated and kept (folded into the records), then must come out unchanged.
        var records = records0
        var at = 10_000L
        var broken = 0
        val brokenList = ArrayList<String>()
        val keepMs = nowMs()
        for (keep in keeps) {
            val edit = DictationEdits.classify(keep.text, keep.text, keep.text)
            if (edit != null) records = DictationFixes.merge(records, edit, at++)
            val out = fixingPipeline(records, replacements, vocabulary, keep.text)
            if (out != keep.text) { broken++; brokenList += "${keep.id}: [${keep.text}] -> [$out]" }
        }
        val keepMsTotal = nowMs() - keepMs
        println("broken (keep cases changed): $broken/${keeps.size}  (${"%.1f".format(keepMsTotal)} ms total)")
        brokenList.forEach { println("BROKEN $it") }

        // Phase 4: after all that keeping, the fixes must still apply (no regressions), and every expected
        // output must be stable under the pipeline (applying twice changes nothing).
        var regressed = 0
        var unstable = 0
        val missedIds = missed.map { it.substringBefore(' ') }.toSet()
        for (case in fixes) {
            val out = fixingPipeline(records, replacements, vocabulary, case.testHeard)
            if (out != case.testExpected && case.id !in missedIds) {
                regressed++
                println("REGRESSED ${case.id}: expected [${case.testExpected}] got [$out]")
            }
            val again = fixingPipeline(records, replacements, vocabulary, case.testExpected)
            if (again != case.testExpected) {
                unstable++
                println("UNSTABLE ${case.id}: [${case.testExpected}] -> [$again]")
            }
        }
        println("regressed (fixes lost after keeping): $regressed  unstable (expected text not fixed-point): $unstable")
        println("== totals: fixed=$fixed missed=${fixes.size - fixed} broken=$broken regressed=$regressed unstable=$unstable learned=$learnedCount/$learnCases ==")

        assertTrue("fixed $fixed below floor $FLOOR_FIXED", fixed >= FLOOR_FIXED)
        assertTrue("broken $broken above ceiling $CEIL_BROKEN", broken <= CEIL_BROKEN)
        assertTrue("regressed $regressed above ceiling $CEIL_REGRESSED", regressed <= CEIL_REGRESSED)
        assertTrue("unstable $unstable above ceiling $CEIL_UNSTABLE", unstable <= CEIL_UNSTABLE)
        assertTrue("learned $learnedCount below floor $FLOOR_LEARNED", learnedCount >= FLOOR_LEARNED)
    }
}
