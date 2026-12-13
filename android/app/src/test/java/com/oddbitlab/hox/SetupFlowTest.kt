package com.oddbitlab.hox

import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupFlowTest {
    @Test fun stepOrderMatchesTheSevenSteps() {
        assertEquals(7, SetupStep.COUNT)
        assertEquals(
            listOf(
                SetupStep.Welcome,
                SetupStep.Microphone,
                SetupStep.Keyboard,
                SetupStep.KeyboardLayout,
                SetupStep.PhotosClipboard,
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
        assertEquals(SetupStep.KeyboardLayout, bothKeyboard.firstUnfinished)

        val afterLayout = bothKeyboard.copy(manualDone = setOf(SetupStep.KeyboardLayout))
        assertEquals(SetupStep.PhotosClipboard, afterLayout.firstUnfinished)

        val afterPhotos = afterLayout.copy(manualDone = setOf(SetupStep.KeyboardLayout, SetupStep.PhotosClipboard))
        assertEquals(SetupStep.Try, afterPhotos.firstUnfinished)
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
            manualDone = setOf(SetupStep.KeyboardLayout, SetupStep.PhotosClipboard, SetupStep.Try),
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
        assertEquals(SetupStep.Keyboard, previousSetupStep(SetupStep.KeyboardLayout))
        assertEquals(SetupStep.KeyboardLayout, previousSetupStep(SetupStep.PhotosClipboard))
        assertEquals(SetupStep.PhotosClipboard, previousSetupStep(SetupStep.Mox))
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

    @Test fun keyboardLayoutDefaultsAndPreviewsCoverCoreLayouts() {
        assertNull(setupSelectedLayout(pinned = null))
        assertEquals(Spoken.French, setupSelectedLayout(pinned = Spoken.French))
        assertNull(setupSelectedLayout(pinned = Spoken.Arabic, arabicLayout = false))
        assertEquals(Spoken.Arabic, setupSelectedLayout(pinned = Spoken.Arabic, arabicLayout = true))

        assertEquals(Spoken.French, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.French))
        assertEquals(Spoken.English, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.English))
        assertEquals(Spoken.German, defaultKeyboardLayout(pinned = Spoken.German, spoken = DictationLanguage.English))
        assertEquals(Spoken.English, defaultKeyboardLayout(pinned = null, spoken = DictationLanguage.Dutch))

        val layouts = primarySetupLayouts(null)
        assertEquals(listOf(Spoken.English, Spoken.French, Spoken.German), layouts)
        assertEquals(listOf(Spoken.Spanish, Spoken.English, Spoken.French, Spoken.German), primarySetupLayouts(Spoken.Spanish))
        assertEquals("QWERTYUIOP", setupLayoutTopRow(Spoken.English))
        assertEquals("AZERTYUIOP", setupLayoutTopRow(Spoken.French))
        assertEquals("QWERTZUIOPÜ", setupLayoutTopRow(Spoken.German))
        assertEquals("QWERTY", layoutShortName(Spoken.English))
        assertEquals("AZERTY", layoutShortName(Spoken.French))
        assertEquals("QWERTZ", layoutShortName(Spoken.German))
    }
}
