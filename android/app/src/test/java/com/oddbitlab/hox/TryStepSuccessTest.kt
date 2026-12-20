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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Try step declares "It worked" only when the text came through Hox itself: text typed with another
 * keyboard must not show the success card, light the done badge or turn the primary into Finish. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class TryStepSuccessTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun tryStep(keyboardEnabled: Boolean, keyboardChosen: Boolean,
                        enableKeyboard: () -> Unit = {}, chooseKeyboard: () -> Unit = {},
                        done: (SetupStep) -> Unit = {}) {
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Try,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true,
                        keyboardEnabled = keyboardEnabled, keyboardChosen = keyboardChosen),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = enableKeyboard, chooseKeyboard = chooseKeyboard, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = done, skip = {},
                )
            }
        }
    }

    @Test fun textTypedWithAnotherKeyboardDoesNotDeclareSuccess() {
        var doneStep: SetupStep? = null
        tryStep(keyboardEnabled = true, keyboardChosen = false, done = { doneStep = it })
        compose.onNodeWithTag("setup-try-field").performTextInput("bonjour")
        compose.waitForIdle()
        // No success card, and the primary still offers choosing Hox, never Finish.
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
        compose.onNodeWithText("Choose the Hox keyboard").assertIsDisplayed()
        compose.onAllNodesWithText("Finish").assertCountEquals(0)
        compose.onNodeWithTag("setup-primary").performClick()
        assertFalse("the step cannot be finished with another keyboard's text", doneStep == SetupStep.Try)
    }

    @Test fun textTypedWithAnotherKeyboardKeepsTheDoneBadgeOff() {
        tryStep(keyboardEnabled = true, keyboardChosen = false)
        compose.onNodeWithTag("setup-try-field").performTextInput("bonjour")
        compose.waitForIdle()
        // The hero's check badge is the same claim as the success card: it waits for Hox too.
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
    }

    @Test fun textThroughHoxDeclaresSuccessAndFinishes() {
        var doneStep: SetupStep? = null
        tryStep(keyboardEnabled = true, keyboardChosen = true, done = { doneStep = it })
        compose.onNodeWithTag("setup-try-field").performTextInput("bonjour")
        compose.waitForIdle()
        compose.onNodeWithText("It worked. You can use Hox in any app.").assertIsDisplayed()
        compose.onNodeWithText("Finish").assertIsDisplayed()
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue(doneStep == SetupStep.Try)
    }

    @Test fun noTextWithHoxChosenStillOffersFinishAsBefore() {
        // Unchanged behavior: once Hox is the keyboard in use the step can be finished without typing.
        var doneStep: SetupStep? = null
        tryStep(keyboardEnabled = true, keyboardChosen = true, done = { doneStep = it })
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
        compose.onNodeWithText("Finish").assertIsDisplayed()
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue(doneStep == SetupStep.Try)
    }

    @Test fun textWithHoxNotEnabledOffersEnabling() {
        var enabled = false
        tryStep(keyboardEnabled = false, keyboardChosen = false, enableKeyboard = { enabled = true })
        compose.onNodeWithTag("setup-try-field").performTextInput("bonjour")
        compose.waitForIdle()
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
        compose.onNodeWithText("Open keyboard settings").assertIsDisplayed()
        compose.onNodeWithTag("setup-primary").performClick()
        assertTrue(enabled)
    }
}
