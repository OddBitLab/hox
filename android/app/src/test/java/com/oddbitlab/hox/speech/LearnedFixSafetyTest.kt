package com.oddbitlab.hox.speech

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regressions for the learned-fix rules: solo common-word corrections, shouted capitals,
 * hyphen compounds, number words and frequency wiring. */
class LearnedFixSafetyTest {
    private fun learn(vararg corrections: Triple<String, String, String>): List<DictationFix> {
        var out = emptyList<DictationFix>()
        for ((heard, inserted, final) in corrections) {
            out = DictationFixes.merge(out, DictationEdits.classify(heard, inserted, final)!!, out.size + 1L)
        }
        return out
    }

    private fun apply(records: List<DictationFix>, text: String) =
        DictationFixes.apply(DictationFixes.usable(records, emptySet()), text)

    @Test fun soloCommonWordFixAppliesOnlyAsTheWholeDictation() {
        val records = learn(Triple("to", "to", "2"), Triple("to", "to", "2"))
        assertEquals("2", apply(records, "to"))
        assertEquals("i want to go home", apply(records, "i want to go home"))
        assertEquals("there is more to read", apply(records, "there is more to read"))
        assertTrue(DictationFixes.hints(emptyList(), DictationFixes.learned(records)).isEmpty())
        assertTrue(DictationFixes.spellings(DictationFixes.learned(records)).isEmpty())
    }

    @Test fun everySoloExampleStaysOutOfOrdinarySentences() {
        val examples = listOf(
            Triple("for", "4", "this gift is for you"),
            Triple("there", "their", "we went there yesterday"),
            Triple("deux", "2", "je veux deux pommes"),
            Triple("et", "est", "toi et moi partons"))
        for ((heard, meant, sentence) in examples) {
            val records = learn(Triple(heard, heard, meant), Triple(heard, heard, meant))
            assertEquals(meant, apply(records, heard))
            assertEquals(sentence, apply(records, sentence))
        }
    }

    @Test fun contextOnlyCommonFixesFeedNeitherHintsNorSpellings() {
        val fix = DictationFix("there", "Their", 2, 0, solo = 2)
        assertTrue(DictationFixes.hints(emptyList(), listOf(fix)).isEmpty())
        assertTrue(DictationFixes.spellings(listOf(fix)).isEmpty())
        assertEquals(listOf("custom"), recognitionHints(listOf("custom"), listOf(fix), learning = true, translated = false))
        assertEquals(listOf("custom"), forcedSpellings(listOf("custom"), listOf(fix), learning = true, translated = false))
    }

    @Test fun legacySoloLinesLoadSafelyAndStillWorkAlone() {
        val records = DictationFixes.decode("to\t2\t2\t0\t7")
        assertEquals(1, records.size)
        assertNull(records.single().solo)
        assertEquals("2", apply(records, "to"))
        assertEquals("i want to go home", apply(records, "i want to go home"))
        assertEquals(records, DictationFixes.decode(DictationFixes.encode(records)))
    }

    @Test fun everyStorageWidthStillLoads() {
        val lines = listOf(
            "cloud\tClaude\t2\t0\t7",
            "cloud\tClaude\t2\t0\t7\t1",
            "cloud\tClaude\t2\t0\t7\t<you 1\t>now 1",
            "cloud\tClaude\t2\t0\t7\t1\t<you 1\t>now 1",
            "cloud\tClaude\t2\t0\t7\t1\t<you 1\t>now 1\t0")
        val records = lines.map { line -> DictationFixes.decode(line).single() }
        assertEquals(listOf(0, 1, 0, 1, 1), records.map { it.kept })
        assertEquals(listOf(null, null, null, null, 0), records.map { it.solo })
        assertEquals(1, records[2].near["<you"])
        assertEquals(1, records[2].against[">now"])
        assertEquals(1, records[4].near["<you"])
        assertEquals(1, records[4].against[">now"])
    }

    @Test fun uncommonOneWordCorrectionsStillGeneralize() {
        val records = learn(Triple("zylpha", "zylpha", "Zylpha"), Triple("zylpha", "zylpha", "Zylpha"))
        assertEquals("please send this to Zylpha today", apply(records, "please send this to zylpha today"))
        assertEquals(listOf("Zylpha"), DictationFixes.hints(emptyList(), DictationFixes.learned(records)))
    }

    @Test fun realNeighbourEvidenceCanGeneralizeACommonWord() {
        var records = learn(Triple("to", "to", "2"), Triple("to", "to", "2"))
        repeat(2) {
            val edit = DictationEdits.classify("go to now", "go to now", "go 2 now")!!
            records = DictationFixes.merge(records, edit, 10 + it.toLong())
        }
        assertEquals("go 2 now", apply(records, "go to now"))
    }

    @Test fun sustainedCorrectionsCanOutweighOneKeptContext() {
        val correction = Triple("go cloud now", "go cloud now", "go Claude now")
        var records = learn(correction, correction)
        val kept = DictationEdits.classify("go cloud now", "go cloud now", "go cloud now")!!
        records = DictationFixes.merge(records, kept, 10)
        assertEquals("go cloud now", apply(records, "go cloud now"))
        repeat(6) {
            val edit = DictationEdits.classify(correction.first, correction.second, correction.third)!!
            records = DictationFixes.merge(records, edit, 20 + it.toLong())
        }
        assertEquals("go Claude now", apply(records, "go cloud now"))
    }

    @Test fun allCapsEvidenceDoesNotOwnTheSpelling() {
        val records = learn(Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"),
            Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"))
        assertEquals("rig", records.single().meant)
        assertEquals("turn on rig now", apply(records, "turn on rake now"))
    }

    @Test fun capitalsCorrectedInOrdinaryTextAreKept() {
        val records = learn(Triple("we use nasa data", "we use nasa data", "we use NASA data"),
            Triple("we use nasa data", "we use nasa data", "we use NASA data"))
        assertEquals("NASA", records.single().meant)
        assertEquals("we use NASA data", apply(records, "we use nasa data"))
    }

    @Test fun hyphenCorrectionsLearnBesideNeighboursAndOtherFixes() {
        val edit = DictationEdits.classify("open code dit est ce", "open code dit est ce", "OpenCode dit est-ce")!!
        assertTrue(edit.pairs.any { it.heard == "est ce" && it.meant == "est-ce" })
        assertTrue(edit.pairs.any { it.heard == "open code" && it.meant == "OpenCode" })
        val records = learn(
            Triple("open code dit est ce", "open code dit est ce", "OpenCode dit est-ce"),
            Triple("open code dit est ce", "open code dit est ce", "OpenCode dit est-ce"))
        assertEquals("OpenCode dit est-ce", apply(records, "open code dit est ce"))
        assertEquals("elle demande est-ce maintenant", apply(records, "elle demande est ce maintenant"))
    }

    @Test fun frenchCardinalsZeroThroughNinetyNine() {
        for (number in 0..99) assertEquals(number.toString(), DictationNumbers.value(frenchNumber(number))?.toString())
    }

    @Test fun englishCardinalsZeroThroughNinetyNine() {
        for (number in 0..99) assertEquals(number, DictationNumbers.value(englishNumber(number)))
    }

    @Test fun frequencyLookupIsColdSafeAndUsesRegisteredModels() {
        SpeechWordFrequencies.resetForTest()
        try {
            assertNull(SpeechWordFrequencies.frequency("de"))
            SpeechWordFrequencies.loaded("en", com.oddbitlab.hox.typing.TypingModel.file(File("src/main/assets/typing/en.hextm"), "en"))
            assertNotNull(SpeechWordFrequencies.frequency("en-US"))
        } finally {
            SpeechWordFrequencies.resetForTest()
        }
    }

    @Test fun riskyLearnedFixesLeaveOrdinarySentencesUnchanged() {
        val records = learn(
            Triple("to", "to", "2"), Triple("to", "to", "2"),
            Triple("for", "for", "4"), Triple("for", "for", "4"),
            Triple("deux", "deux", "2"), Triple("deux", "deux", "2"),
            Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"),
            Triple("TURN ON RAKE NOW", "TURN ON RAKE NOW", "TURN ON RIG NOW"))
        val sentences = listOf(
            "i want to go home", "we need to talk before lunch", "this gift is for you",
            "they waited for the train", "i have to finish this today", "there is nothing to fear",
            "she went to the market for bread", "we plan to leave early", "he looked for his keys",
            "please open the window now", "we washed the leaves before dinner",
            "je veux deux pommes", "il y a deux personnes ici", "nous avons deux chats",
            "elle part dans deux minutes", "deux cafes suffisent", "j en ai deux pour toi",
            "il faut deux timbres", "elle a deux soeurs", "nous partons a deux heures",
            "c est pour deux jours", "ils sont deux dans le bureau")
        for (sentence in sentences) assertEquals(sentence, apply(records, sentence))
    }

    private fun englishNumber(n: Int): String {
        val units = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
            "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
        val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
        if (n < 20) return units[n]
        val rest = n % 10
        return tens[n / 10] + if (rest == 0) "" else "-" + units[rest]
    }

    private fun frenchNumber(n: Int): String {
        val units = listOf("zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix",
            "onze", "douze", "treize", "quatorze", "quinze", "seize")
        if (n < 17) return units[n]
        if (n < 20) return "dix-" + units[n - 10]
        if (n < 70) {
            val tens = listOf("", "", "vingt", "trente", "quarante", "cinquante", "soixante")[n / 10]
            val rest = n % 10
            return when (rest) {
                0 -> tens
                1 -> "$tens et un"
                else -> tens + "-" + units[rest]
            }
        }
        if (n < 80) {
            val rest = n - 60
            return if (rest == 11) "soixante et onze" else "soixante-" + frenchNumber(rest)
        }
        val rest = n - 80
        return if (rest == 0) "quatre-vingts" else "quatre-vingt-" + frenchNumber(rest)
    }
}
