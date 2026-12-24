package com.oddbitlab.hox

import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFlowTest {
    @Test fun stepOrderMatchesTheFiveSteps() {
        assertEquals(5, SetupStep.COUNT)
        assertEquals(SetupStep.COUNT, SetupStep.entries.size)
        assertEquals(
            listOf(
                SetupStep.Welcome,
                SetupStep.Microphone,
                SetupStep.Keyboard,
                SetupStep.Mox,
                SetupStep.Try,
            ),
            SetupStep.entries,
        )
    }

    @Test fun stepProgressBarFillsExactlyNForStepN() {
        SetupStep.entries.forEachIndexed { index, step ->
            assertEquals(index + 1, step.number)
            assertEquals(index + 1, filledProgressSegments(step))
        }
    }

    @Test fun aFreshInstallStartsAtWelcome() {
        assertEquals(SetupStep.Welcome, SetupSnapshot().firstUnfinished)
    }

    @Test fun realSystemStatesCompleteTheirSteps() {
        val enabledOnly = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true)
        assertFalse(enabledOnly.complete(SetupStep.Keyboard))
        assertEquals(SetupStep.Keyboard, enabledOnly.firstUnfinished)

        val bothKeyboard = enabledOnly.copy(keyboardChosen = true, moxInstalled = true)
        assertTrue(bothKeyboard.complete(SetupStep.Keyboard))
        assertEquals(SetupStep.Try, bothKeyboard.firstUnfinished)
        assertEquals(SetupStep.Mox, bothKeyboard.copy(moxInstalled = false).firstUnfinished)
    }

    @Test fun skippedStepsAreLeftBehindAndSetupResumesAtTheFirstUnfinishedOne() {
        val state = SetupSnapshot(
            disclaimerAccepted = true,
            skipped = setOf(SetupStep.Microphone, SetupStep.Mox),
        )
        assertEquals(SetupStep.Keyboard, state.firstUnfinished)
        assertTrue(state.finished(SetupStep.Microphone))
        assertFalse(state.finished(SetupStep.Keyboard))
    }

    @Test fun aRealCompletionWinsEvenAfterAnEarlierSkip() {
        val state = SetupSnapshot(
            disclaimerAccepted = true,
            microphone = true,
            skipped = setOf(SetupStep.Microphone),
        )
        assertTrue(state.complete(SetupStep.Microphone))
    }

    @Test fun nextAfterTheLastStepIsNullWhenEverythingIsFinished() {
        val all = SetupSnapshot(
            disclaimerAccepted = true,
            manualDone = setOf(SetupStep.Try),
            microphone = true,
            keyboardEnabled = true,
            keyboardChosen = true,
            moxInstalled = true,
        )
        assertNull(all.firstUnfinished)
        assertNull(nextSetupStep(all, SetupStep.Try))
    }

    @Test fun backStepReturnsNullOnWelcomeAndPreviousStepOtherwise() {
        assertNull(previousSetupStep(SetupStep.Welcome))
        assertEquals(SetupStep.Welcome, previousSetupStep(SetupStep.Microphone))
        assertEquals(SetupStep.Microphone, previousSetupStep(SetupStep.Keyboard))
        assertEquals(SetupStep.Keyboard, previousSetupStep(SetupStep.Mox))
        assertEquals(SetupStep.Mox, previousSetupStep(SetupStep.Try))
    }

    @Test fun autoAdvanceTriggersWhenMicOrKeyboardJustCompletedAndNotWhenRevisiting() {
        assertTrue(shouldAutoAdvanceSetup(SetupStep.Microphone, wasComplete = false, isComplete = true, awaitingStep = null))
        assertTrue(shouldAutoAdvanceSetup(SetupStep.Keyboard, wasComplete = false, isComplete = true, awaitingStep = null))
        // Process death recovery: awaitingStep persisted before going to Android settings.
        assertTrue(shouldAutoAdvanceSetup(SetupStep.Microphone, wasComplete = true, isComplete = true, awaitingStep = SetupStep.Microphone))
        assertTrue(shouldAutoAdvanceSetup(SetupStep.Keyboard, wasComplete = true, isComplete = true, awaitingStep = SetupStep.Keyboard))
        // Revisiting an already-complete step via Back does not auto-bounce forward.
        assertFalse(shouldAutoAdvanceSetup(SetupStep.Microphone, wasComplete = true, isComplete = true, awaitingStep = null))
        assertFalse(shouldAutoAdvanceSetup(SetupStep.Keyboard, wasComplete = true, isComplete = true, awaitingStep = null))
        // Incomplete steps never auto-advance.
        assertFalse(shouldAutoAdvanceSetup(SetupStep.Keyboard, wasComplete = false, isComplete = false, awaitingStep = SetupStep.Keyboard))
        // Non-system steps never auto-advance.
        assertFalse(shouldAutoAdvanceSetup(SetupStep.Welcome, wasComplete = false, isComplete = true, awaitingStep = null))
    }

    @Test fun tryStepRequiresRealNonBlankText() {
        assertFalse(hasRealTryText(""))
        assertFalse(hasRealTryText("   \n\t  "))
        assertTrue(hasRealTryText("hello"))
        assertTrue(hasRealTryText("  bonjour  "))
    }

    @Test fun finishedRound8UsersAreNotForcedBackIntoSetup() {
        assertFalse(shouldLaunchSetup(3))
        assertTrue(shouldLaunchSetup(1))
        assertTrue(shouldLaunchSetup(2))
    }

    @Test fun theKeyboardShownIsInTheLayoutTheKeyboardDraws() {
        assertEquals(Spoken.French, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.French))
        assertEquals(Spoken.English, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.English))
        assertEquals(Spoken.German, defaultKeyboardLayout(pinned = Spoken.German, spoken = DictationLanguage.English))
        assertEquals(Spoken.English, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.Dutch))
        // A layout the removed Arabic switch let someone pin is not drawn any more.
        assertEquals(Spoken.English, defaultKeyboardLayout(pinned = Spoken.Arabic, spoken = DictationLanguage.English))
    }

    @Test fun theModelsStepIsNamedForWhatItShows() {
        assertEquals(R.string.setup_models_title, setupStepTitle(SetupStep.Mox, typeInApp = true))
        assertEquals(R.string.model_title, setupStepTitle(SetupStep.Mox, typeInApp = false))
    }
}
