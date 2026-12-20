package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The custom engine's doubt-rule control line (hexenglish.cpp's \u001flp line): the raw-softmax
 * log-probability of the end-of-text token at the first decode step, the lowest over the run's pieces.
 * Parsed when present, ignored when absent or malformed, so another model family or an older engine
 * simply leaves the doubt rule off. */
class CustomGreedyLogProbTest {
    @Test fun parsesTheControlLine() {
        val decoded = "Hello world\n0\t400\tHello\n\u001flang\t0\t12\t-1.5\n\u001ftime\t1\t2\t3\n\u001flp\t-7.648088"
        assertEquals(-7.648088, SpeechModel.customGreedyLogProb(decoded)!!, 0.0000001)
    }

    @Test fun absentLineMeansNoValue() {
        assertNull(SpeechModel.customGreedyLogProb("Hello world\n\u001ftime\t1\t2\t3"))
        assertNull(SpeechModel.customGreedyLogProb("Hello world"))
        assertNull(SpeechModel.customGreedyLogProb(""))
    }

    @Test fun malformedLinesAreRejected() {
        assertNull(SpeechModel.customGreedyLogProb("Hi\n\u001flp"))
        assertNull(SpeechModel.customGreedyLogProb("Hi\n\u001flp\t"))
        assertNull(SpeechModel.customGreedyLogProb("Hi\n\u001flp\t-7.5\textra"))
        assertNull(SpeechModel.customGreedyLogProb("Hi\n\u001flp\tabc"))
        assertNull("the old sum-and-count shape is gone", SpeechModel.customGreedyLogProb("Hi\n\u001flp\t-35.5\t12"))
    }

    @Test fun theLastControlLineWins() {
        val decoded = "Hi\n\u001flp\t-1.0\n\u001flp\t-7.5"
        assertEquals(-7.5, SpeechModel.customGreedyLogProb(decoded)!!, 0.0000001)
    }
}
