package com.oddbitlab.hox

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure decision and lifecycle gate behind MainActivity's focus-refresh skip. */
class FocusRefreshTest {
    @Test fun focusSoonAfterResumeSkipsTheSecondRefresh() {
        assertTrue(skipFocusRefresh(resumeRefreshAt = 1_000, focusAt = 1_300))
    }

    @Test fun focusLongAfterResumeRefreshesAgain() {
        assertFalse(skipFocusRefresh(resumeRefreshAt = 1_000, focusAt = 1_800))
    }

    @Test fun focusWithoutAPriorResumeRefreshes() {
        assertFalse(skipFocusRefresh(resumeRefreshAt = null, focusAt = 1_300))
    }

    @Test fun theFiveHundredMillisecondBoundaryRefreshes() {
        assertTrue(skipFocusRefresh(resumeRefreshAt = 1_000, focusAt = 1_499))
        assertFalse(skipFocusRefresh(resumeRefreshAt = 1_000, focusAt = 1_500))
    }

    @Test fun enablingNeverSkipsTheFocusRefresh() {
        assertFalse(skipFocusRefresh(resumeRefreshAt = 1_000, focusAt = 1_050, enabling = true))
        val gate = FocusRefreshGate()
        gate.onResume(1_000)
        assertTrue(gate.shouldRefreshOnFocus(1_050, enabling = true))
    }

    @Test fun resumeThenFocusLostThenFocusRegainedRefreshesEvenWithin500ms() {
        val gate = FocusRefreshGate()
        gate.onResume(1_000)
        gate.onFocusLost()
        assertTrue(gate.shouldRefreshOnFocus(1_150))
    }

    @Test fun resumeThenPauseThenFocusRegainedRefreshesEvenWithin500ms() {
        val gate = FocusRefreshGate()
        gate.onResume(1_000)
        gate.onPause()
        assertTrue(gate.shouldRefreshOnFocus(1_150))
    }

    @Test fun coldOpenSkipsOnlyTheFirstFocusGainWithin500ms() {
        val gate = FocusRefreshGate()
        gate.onResume(1_000)
        assertFalse(gate.shouldRefreshOnFocus(1_200))
        // The resume mark was consumed, so a later focus gain refreshes.
        assertTrue(gate.shouldRefreshOnFocus(1_250))
    }
}
