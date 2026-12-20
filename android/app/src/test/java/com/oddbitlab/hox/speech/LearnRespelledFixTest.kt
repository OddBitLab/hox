package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Learn from my fixes, for names the recognizer respells by sound ("rake 2", "rig to" for "rig 2"). */
class LearnRespelledFixTest {
    private fun fixed(heard: String, inserted: String, final: String, records: List<DictationFix> = emptyList(), at: Long = 1) =
        DictationFixes.merge(records, DictationEdits.classify(heard, inserted, final)!!, at)

    private fun kept(text: String, records: List<DictationFix>, at: Long) = fixed(text, text, text, records, at)

    private fun apply(records: List<DictationFix>, text: String) =
        DictationFixes.apply(DictationFixes.usable(records, emptySet()), text)

    @Test fun aWordThatSoundsAlikeIsAFix() {
        var records = fixed("turn on rake 2 now", "Turn on rake 2 now.", "Turn on rig 2 now.")
        records = fixed("is rake 2 running", "Is rake 2 running?", "Is rig 2 running?", records, 2)
        assertEquals("shut down rig 2 please", apply(records, "shut down rake 2 please"))
    }

    @Test fun aNumberHeardAsASmallWordIsLearnedWithTheWordBeforeIt() {
        var records = fixed("turn on rig to now", "Turn on rig to now.", "Turn on rig 2 now.")
        records = fixed("is rig to running", "Is rig to running?", "Is rig 2 running?", records, 2)
        // Ordinary uses of "to" must neither unlearn the fix nor be changed by it.
        records = kept("i want to go home", records, 3)
        records = kept("we need to talk", records, 4)
        records = kept("it is time to eat", records, 5)
        assertEquals("shut down rig 2 please", apply(records, "shut down rig to please"))
        assertEquals("i want to go to bed", apply(records, "i want to go to bed"))
    }

    @Test fun bothWordsWrongIsStillAFix() {
        var records = fixed("turn on rake to now", "Turn on rake to now.", "Turn on rig 2 now.")
        records = fixed("is rake to running", "Is rake to running?", "Is rig 2 running?", records, 2)
        assertEquals("shut down rig 2 please", apply(records, "shut down rake to please"))
    }

    @Test fun dictatingAgainTeachesTheSame() {
        val edit = DictationEdits.redictation("turn on rig to now", "Turn on rig to now.", "Turn on rig 2 now.")!!
        assertEquals("rig to", edit.pairs.single().heard)
        assertEquals("rig 2", edit.pairs.single().meant)
    }

    @Test fun otherWordsAreStillNotFixes() {
        assertFalse(DictationEdits.plausible("house", "garden"))
        assertFalse(DictationEdits.plausible("the", "a"))
        assertFalse(DictationEdits.plausible("small", "large"))
        assertTrue(DictationEdits.plausible("rake", "rig"))
    }
}
