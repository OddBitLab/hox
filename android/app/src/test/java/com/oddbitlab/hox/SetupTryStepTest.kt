package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.Mox
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Try step offers the step that is really missing: the system picker lists only enabled keyboards, so while
 * Hox is not enabled the step must offer enabling it, never a picker that cannot list Hox. And with no model that
 * can run, it offers the download instead of a try that can only fail. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SetupTryStepTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun tryStep(keyboardEnabled: Boolean, keyboardChosen: Boolean,
                        canDictate: Boolean = true,
                        transfer: ModelImportJob.State = ModelImportJob.State.Idle,
                        enableKeyboard: () -> Unit = {}, chooseKeyboard: () -> Unit = {},
                        downloadMox: () -> Unit = {}, mobileData: () -> Unit = {}, cancelMox: () -> Unit = {}) {
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Try,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true,
                        keyboardEnabled = keyboardEnabled, keyboardChosen = keyboardChosen),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = transfer,
                    partialMoxBytes = 0L,
                    canDictate = canDictate,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = enableKeyboard, chooseKeyboard = chooseKeyboard, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = downloadMox, mobileData = mobileData, cancelMox = cancelMox, done = {}, skip = {},
                )
            }
        }
    }

    @Test fun tryStepOffersEnablingWhenHoxIsNotEnabled() {
        var enabled = false
        var chosen = false
        tryStep(keyboardEnabled = false, keyboardChosen = false,
            enableKeyboard = { enabled = true }, chooseKeyboard = { chosen = true })
        compose.onNodeWithText("Open keyboard settings").assertIsDisplayed()
        compose.onAllNodesWithText("Choose the Hox keyboard").assertCountEquals(0)
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue("the primary action enables the keyboard", enabled)
        assertFalse("and never opens a picker that cannot list Hox", chosen)
    }

    @Test fun tryStepOffersThePickerOnceHoxIsEnabled() {
        var enabled = false
        var chosen = false
        tryStep(keyboardEnabled = true, keyboardChosen = false,
            enableKeyboard = { enabled = true }, chooseKeyboard = { chosen = true })
        // One offer only: the primary action, not a duplicate button in the body.
        compose.onAllNodesWithText("Choose the Hox keyboard").assertCountEquals(1)
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue(chosen)
        assertFalse(enabled)
    }

    @Test fun tryStepWithoutAModelOffersTheDownloadInsteadOfATryThatCanOnlyFail() {
        var downloaded = false
        tryStep(keyboardEnabled = true, keyboardChosen = true, canDictate = false,
            downloadMox = { downloaded = true })
        compose.onNodeWithText("Dictation needs a speech model first.").assertIsDisplayed()
        compose.onNodeWithText("Download Mox").assertIsDisplayed()
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue("the primary action starts the download", downloaded)
    }

    @Test fun tryStepWhileTheModelDownloadsOffersPause() {
        var cancelled = false
        tryStep(keyboardEnabled = true, keyboardChosen = true, canDictate = false,
            transfer = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox",
                106_573_465L, Mox.SIZE_BYTES),
            cancelMox = { cancelled = true })
        compose.onNodeWithText("Dictation needs a speech model first.").assertIsDisplayed()
        compose.onNodeWithText("Pause download").assertIsDisplayed()
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue("the primary action pauses the download", cancelled)
    }

    @Test fun tryStepWithoutAModelKeepsNotNowReachableAfterTyping() {
        tryStep(keyboardEnabled = true, keyboardChosen = true, canDictate = false)
        compose.onNodeWithTag("setup-try-field").performTextInput("typed and not dictated")
        // Typed text must not trap the person: the download is offered, and Not now still leaves the step.
        compose.onNodeWithText("Download Mox").assertIsDisplayed()
        compose.onNodeWithText("Not now").assertIsDisplayed()
    }
}
