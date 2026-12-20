package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Learn from my fixes, by phrase: a fix remembers the words around it, so it applies again in the same phrase
 * after one fix, and a word kept or fixed differently elsewhere stays as it was there. */
class ContextFixTest {
    private fun fixed(heard: String, inserted: String, final: String, records: List<DictationFix> = emptyList(), at: Long = 1) =
        DictationFixes.merge(records, DictationEdits.classify(heard, inserted, final)!!, at)

    private fun usable(records: List<DictationFix>) = DictationFixes.usable(records, emptySet())

    @Test fun aPairKnowsTheWordsAroundIt() {
        val edit = DictationEdits.classify("see you there tomorrow", "See you there tomorrow.", "See you their tomorrow.")!!
        val pair = edit.pairs.single()
        assertEquals("you", pair.before)
        assertEquals("tomorrow", pair.after)
        val edge = DictationEdits.classify("cloud is great", "Cloud is great.", "Claude is great.")!!.pairs.single()
        assertEquals("", edge.before)
        assertEquals("is", edge.after)
    }

    @Test fun oneFixAppliesAgainInTheSamePhraseButNotElsewhere() {
        val records = fixed("ask cloud about it", "Ask cloud about it.", "Ask Claude about it.")
        assertTrue("one fix is not learned for everywhere", DictationFixes.learned(records).isEmpty())
        assertEquals("ask Claude about it", DictationFixes.apply(usable(records), "ask cloud about it"))
        assertEquals("ask Claude to help", DictationFixes.apply(usable(records), "ask cloud to help"))
        assertEquals("the cloud is grey", DictationFixes.apply(usable(records), "the cloud is grey"))
    }

    @Test fun aWordKeptInOnePhraseStaysThereWhileItsFixKeepsWorkingInTheOther() {
        var records = fixed("see you there", "See you there.", "See you their.")
        records = fixed("they went there", "They went there.", "They went there.", records, 2)
        records = fixed("see you there", "See you there.", "See you their.", records, 3)
        assertTrue("a contradicted fix is not learned for everywhere", DictationFixes.learned(records).isEmpty())
        assertEquals("see you their", DictationFixes.apply(usable(records), "see you there"))
        assertEquals("they went there", DictationFixes.apply(usable(records), "they went there"))
        assertEquals("not sure about a new phrase", "over there", DictationFixes.apply(usable(records), "over there"))
    }

    @Test fun aCapitalFollowsThePhraseItWasFixedIn() {
        var records = fixed("buy apple stock", "Buy apple stock.", "Buy Apple stock.")
        records = fixed("buy apple stock", "Buy apple stock.", "Buy Apple stock.", records, 2)
        // Applied, then taken back after "an": that phrase keeps the small letter.
        records = DictationFixes.merge(records, DictationEdits.classify("i ate an apple", "I ate an Apple.", "I ate an apple.")!!, 3)
        assertEquals(1, records.single().contradictions)
        assertEquals("sold Apple stock", DictationFixes.apply(usable(records), "sold apple stock"))
        assertEquals("i ate an apple", DictationFixes.apply(usable(records), "i ate an apple"))
        assertTrue("no forced capital any more", DictationFixes.spellings(DictationFixes.learned(records)).isEmpty())
    }

    @Test fun twoMeaningsAreToldApartByTheirPhrase() {
        var records = fixed("ask cloud now", "Ask cloud now.", "Ask Claude now.")
        records = fixed("a big cloud came", "A big cloud came.", "A big crowd came.", records, 2)
        assertEquals("ask Claude now", DictationFixes.apply(usable(records), "ask cloud now"))
        assertEquals("a big crowd came", DictationFixes.apply(usable(records), "a big cloud came"))
        assertEquals("the cloud", DictationFixes.apply(usable(records), "the cloud"))
    }

    @Test fun choosingNeedsTwoPointsAndBeatsTwiceTheDoubt() {
        val once = DictationFix("cloud", "Claude", 1, 0)
        assertNull(DictationFixes.choose(listOf(once), "the", "is"))
        val twice = DictationFix("cloud", "Claude", 2, 0)
        assertEquals(twice, DictationFixes.choose(listOf(twice), "the", "is"))
        assertNull(DictationFixes.choose(listOf(twice.copy(contradictions = 1)), "the", "is"))
        assertNull("one take-back stops even a repeated fix", DictationFixes.choose(listOf(DictationFix("cloud", "Claude", 3, 1)), "a", "b"))
        assertNull("a tie keeps the words", DictationFixes.choose(listOf(twice, DictationFix("cloud", "crowd", 2, 0)), "x", "y"))
    }

    @Test fun contextsSurviveTheStoreAndOldLinesStillRead() {
        var records = fixed("see you there", "See you there.", "See you their.")
        records = fixed("they went there", "They went there.", "They went there.", records, 2)
        val back = DictationFixes.decode(DictationFixes.encode(records))
        assertEquals(records, back)
        assertEquals(mapOf("<you" to 1, ">" to 1), back.single().near)
        assertEquals(mapOf("<went" to 1, ">" to 1), back.single().against)
        assertEquals("a line without contexts keeps five fields", 5,
            DictationFixes.encode(listOf(DictationFix("cloud", "Claude", 2, 0, 1))).split('\t').size)
        assertEquals(1, DictationFixes.decode("cloud\tClaude\t2\t0\t1").size)
    }

    @Test fun formattingUsesThePhraseFixes() {
        val records = fixed("ask cloud about it", "Ask cloud about it.", "Ask Claude about it.")
        val options = SpeechOptions(Style.Verbatim, DictationLanguage.English, false, false, fixes = usable(records))
        assertEquals("ask Claude about it", SpokenText.format("ask cloud about it", options))
        assertEquals("the cloud is grey", SpokenText.format("the cloud is grey", options))
    }
}
