package com.oddbitlab.hox.speech

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The doubt rule (DoubtRule): a finished dictation Hox is not sure it heard is offered, not typed.
 * One number decides it (Doubt.kt): the raw-softmax log-probability of the end-of-text token at the
 * first decode step after the prompt, above [DoubtRule.EOT_FIRST_MAX]. Measured:
 * invented text wants to stop immediately, real speech does not. */
class DoubtRuleTest {
    @Test fun aboveTheLimitIsDoubtful() {
        assertTrue(DoubtRule.doubtful(-10.9))
        assertTrue(DoubtRule.doubtful(-2.0))
        assertTrue(DoubtRule.doubtful(0.0))
    }

    @Test fun atOrBelowTheLimitIsNotDoubtful() {
        assertFalse("at the limit is not above it", DoubtRule.doubtful(DoubtRule.EOT_FIRST_MAX))
        assertFalse(DoubtRule.doubtful(-11.1))
        assertFalse(DoubtRule.doubtful(-30.0))
    }

    @Test fun aMissingValueIsNotDoubtful() {
        // Another model family or an older engine hands no value over.
        assertFalse(DoubtRule.doubtful(null))
    }
}
