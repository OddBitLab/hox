package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.oddbitlab.hox.speech.ModelImportJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TalkBack in setup: the screen root speaks the new step's title on a step change, and a keyboard
 * checklist row speaks the item when it is done. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SetupTalkBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun SemanticsNodeInteraction.liveRegion(): LiveRegionMode? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)

    private fun SemanticsNodeInteraction.paneTitle(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle)

    private fun SemanticsNodeInteraction.description(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")

    private fun setupScreen(step: SetupStep, snapshot: SetupSnapshot) {
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = step,
                    snapshot = snapshot,
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun theNewStepTitleIsSpokenOnAStepChange() {
        val step = mutableStateOf(SetupStep.Welcome)
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = step.value,
                    snapshot = SetupSnapshot(),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = null,
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.waitForIdle()
        val root = compose.onNodeWithTag("setup-step-title")
        assertEquals("Welcome to Hox", root.paneTitle())
        assertNull("the root is no focus stop of its own", root.description())

        step.value = SetupStep.Microphone
        compose.waitForIdle()
        assertEquals("Let Hox hear you", root.paneTitle())
    }

    @Test fun aChecklistItemIsSpokenWhenDone() {
        val snapshot = mutableStateOf(
            SetupSnapshot(disclaimerAccepted = true, microphone = true,
                keyboardEnabled = false, keyboardChosen = false)
        )
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Keyboard,
                    snapshot = snapshot.value,
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.waitForIdle()
        val item1 = compose.onNodeWithTag("setup-checklist-item-1")
        assertEquals(LiveRegionMode.Polite, item1.liveRegion())
        assertNull("not done yet: no done description", item1.description())

        snapshot.value = snapshot.value.copy(keyboardEnabled = true)
        compose.waitForIdle()
        assertEquals("Done: Turn on Hox", item1.description())

        snapshot.value = snapshot.value.copy(keyboardChosen = true)
        compose.waitForIdle()
        assertEquals("Done: Choose Hox", compose.onNodeWithTag("setup-checklist-item-2").description())
    }

    @Test fun everyStepTitleComesFromTheStep() {
        setupScreen(SetupStep.Try, SetupSnapshot(disclaimerAccepted = true, microphone = true,
            keyboardEnabled = true, keyboardChosen = true))
        assertEquals("Try it out", compose.onNodeWithTag("setup-step-title").paneTitle())
    }
}
