package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** The keep timer's firing decision: a timer a newer keep() replaced does nothing, one firing while a
 * dictation is in progress defers (that dictation's end arms a fresh keep time), and only the newest timer
 * with nothing dictating frees the model. */
class KeepTimerTest {
    @Test fun aReplacedTimerDoesNothing() {
        assertEquals(KeepTimerDecision.Replaced, keepTimerDecision(mine = 1, generation = 2, dictating = 0))
        assertEquals(KeepTimerDecision.Replaced, keepTimerDecision(mine = 1, generation = 2, dictating = 1))
    }

    @Test fun aTimerFiringDuringADictationDefers() {
        assertEquals(KeepTimerDecision.Dictating, keepTimerDecision(mine = 1, generation = 1, dictating = 1))
        assertEquals(KeepTimerDecision.Dictating, keepTimerDecision(mine = 3, generation = 3, dictating = 2))
    }

    @Test fun theNewestTimerFreesWhenNothingIsDictating() {
        assertEquals(KeepTimerDecision.Free, keepTimerDecision(mine = 2, generation = 2, dictating = 0))
    }
}