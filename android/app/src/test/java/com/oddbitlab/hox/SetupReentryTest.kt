package com.oddbitlab.hox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Re-entering setup from Home's "Finish setup" row lands on the step that is actually missing: a skipped
 * microphone, keyboard or Mox step counts as unfinished while its real state is missing, and a skipped
 * manual step stays skipped. */
class SetupReentryTest {

    private fun finishedExceptMicrophoneSkipped() = SetupSnapshot(
        disclaimerAccepted = true,
        manualDone = setOf(SetupStep.KeyboardLayout, SetupStep.PhotosClipboard, SetupStep.Try),
        skipped = setOf(SetupStep.Microphone, SetupStep.Mox),
        microphone = false,
        keyboardEnabled = true,
        keyboardChosen = true,
        moxInstalled = false,
    )

    @Test fun aSkippedMicrophoneStepIsWhatAReentryLandsOn() {
        val state = finishedExceptMicrophoneSkipped()
        // The old landing rule sees nothing left: skipped counts as finished.
        assertNull(state.firstUnfinished)
        // The re-entry rule lands on the missing microphone step.
        assertEquals(SetupStep.Microphone, state.firstUnfinishedOnReentry)
    }

    @Test fun aSkippedKeyboardStepIsWhatAReentryLandsOn() {
        val state = finishedExceptMicrophoneSkipped().copy(
            skipped = setOf(SetupStep.Keyboard, SetupStep.Mox),
            microphone = true,
            keyboardEnabled = true,
            keyboardChosen = false,
        )
        assertNull(state.firstUnfinished)
        assertEquals(SetupStep.Keyboard, state.firstUnfinishedOnReentry)
    }

    @Test fun aRealCompletionWinsOverTheSkipMarkOnReentry() {
        // The person granted the microphone outside setup meanwhile: the step is complete, not landed on.
        val state = finishedExceptMicrophoneSkipped().copy(microphone = true, moxInstalled = true)
        assertNull(state.firstUnfinishedOnReentry)
    }

    @Test fun aSkippedManualStepStaysSkippedOnReentry() {
        // Skipping the layout, photos or Try step was a real choice: a re-entry does not land there.
        val state = SetupSnapshot(
            disclaimerAccepted = true,
            microphone = true,
            keyboardEnabled = true,
            keyboardChosen = true,
            moxInstalled = true,
            skipped = setOf(SetupStep.KeyboardLayout, SetupStep.PhotosClipboard, SetupStep.Try),
        )
        assertNull(state.firstUnfinished)
        assertNull(state.firstUnfinishedOnReentry)
    }

    @Test fun aFreshInstallStillLandsOnWelcome() {
        assertEquals(SetupStep.Welcome, SetupSnapshot().firstUnfinishedOnReentry)
    }

    @Test fun theFirstGenuinelyUnfinishedStepWins() {
        val state = SetupSnapshot(disclaimerAccepted = true, microphone = true)
        assertEquals(SetupStep.Keyboard, state.firstUnfinishedOnReentry)
    }

    @Test fun everyStepHasATitleForTheAnnouncement() {
        SetupStep.entries.forEach { step ->
            val title = setupStepTitle(step)
            assertTrue("step $step has a title", title != 0)
        }
        assertEquals(R.string.setup_welcome_heading, setupStepTitle(SetupStep.Welcome))
        assertEquals(R.string.setup_voice_title, setupStepTitle(SetupStep.Try))
    }
}
