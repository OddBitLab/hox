package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.oddbitlab.hox.speech.ModelImportJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SetupFlowScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun stepOneFillsExactlyOneSegmentEvenWhenLaterStepsAreComplete() {
        val snapshot = SetupSnapshot(
            disclaimerAccepted = false,
            microphone = true,
            keyboardEnabled = true,
            keyboardChosen = true,
            moxInstalled = true,
        )
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Welcome,
                    snapshot = snapshot,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = null,
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onNodeWithTag("setup-segment-filled-0").assertExists()
        for (i in 1 until SetupStep.COUNT) {
            compose.onAllNodesWithTag("setup-segment-filled-$i").assertCountEquals(0)
            compose.onNodeWithTag("setup-segment-empty-$i").assertExists()
        }
        compose.onAllNodesWithTag("setup-back").assertCountEquals(0)
        compose.onNodeWithText("I understand, continue").assertIsDisplayed()
    }

    @Test fun tryStepHidesSuccessMessageUntilRealTextArrives() {
        assertEquals(R.drawable.hex_mark, setupTryMicIcon)
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Try,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
        compose.onNodeWithTag("setup-try-field").performTextInput("Hello Hox")
        compose.waitForIdle()
        compose.onNodeWithText("It worked. You can use Hox in any app.").assertIsDisplayed()
    }

    private var typeOn by mutableStateOf<Boolean?>(null)
    private var backTapped = false

    private fun show(step: SetupStep, snapshot: SetupSnapshot = SetupSnapshot(disclaimerAccepted = true)) = compose.setContent {
        HexTheme {
            SetupFlowScreen(step = step, snapshot = snapshot, transfer = ModelImportJob.State.Idle, partialMoxBytes = 0L,
                typeOn = typeOn, onType = { typeOn = it }, onBack = { backTapped = true }, accept = {}, microphone = {},
                openMicSettings = {}, enableKeyboard = {}, chooseKeyboard = {}, downloadMox = {}, mobileData = {},
                cancelMox = {}, done = {}, skip = {})
        }
    }

    @Test fun typeIsASwitchWithNoDownloadOrDelete() {
        typeOn = true
        show(SetupStep.Mox)
        compose.onNodeWithText("Models").assertIsDisplayed()
        val type = compose.onNodeWithText("Type")
        type.assertIsDisplayed().assertIsOn().performClick()
        type.assertIsOff()
        assertEquals(false, typeOn)
        // The one download on the step is Mox's.
        compose.onAllNodesWithText("Download", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("Delete", substring = true).assertCountEquals(0)
    }

    @Test fun withoutTypeInTheAppTheStepNamesOnlyMox() {
        show(SetupStep.Mox)
        compose.onNodeWithText("Speech model").assertIsDisplayed()
        compose.onNodeWithText("Mox").assertIsDisplayed()
        compose.onAllNodesWithText("Type").assertCountEquals(0)
        compose.onAllNodesWithText("Models").assertCountEquals(0)
    }

    @Test fun chooseIsOfferedOnlyOnceHoxIsTurnedOn() {
        show(SetupStep.Keyboard)
        compose.onNodeWithText("Open").assertIsDisplayed()
        compose.onAllNodesWithText("Choose").assertCountEquals(0)
    }

    @Test fun talkBackHearsTheTitleThatIsOnTheScreen() {
        fun spoken() = compose.onNodeWithTag("setup-step-title").fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
        var step by mutableStateOf(SetupStep.Welcome)
        compose.setContent {
            HexTheme {
                SetupFlowScreen(step = step, snapshot = SetupSnapshot(), transfer = ModelImportJob.State.Idle, partialMoxBytes = 0L,
                    typeOn = typeOn, onBack = {}, accept = {}, microphone = {}, openMicSettings = {}, enableKeyboard = {},
                    chooseKeyboard = {}, downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {})
            }
        }
        for (type in listOf(null, true)) for (next in SetupStep.entries) {
            typeOn = type; step = next
            compose.waitForIdle()
            compose.onNodeWithText(spoken()).assertIsDisplayed()
        }
        step = SetupStep.Mox
        compose.waitForIdle()
        assertEquals("Models", spoken())
    }

    @Test fun backArrowGoesBack() {
        show(SetupStep.Microphone)
        compose.onNodeWithTag("setup-back").performClick()
        assertTrue(backTapped)
    }

    @Test fun theMicrophoneRowSaysItsRealState() {
        show(SetupStep.Microphone, SetupSnapshot(disclaimerAccepted = true, microphone = true))
        compose.onNodeWithText("Allowed", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Continue").assertIsDisplayed()
        compose.onAllNodesWithText("Not now").assertCountEquals(0)
    }

    @Test fun theKeyboardPictureIsSilentAndTheNoticeIsWhole() {
        show(SetupStep.Welcome, SetupSnapshot())
        compose.onNodeWithTag("setup-keyboard").assertIsDisplayed()
        val config = compose.onNodeWithTag("setup-keyboard").fetchSemanticsNode()
        assertTrue(config.children.isEmpty())
        assertFalse(config.config.contains(SemanticsProperties.ContentDescription))
        compose.onNodeWithText(compose.activity.getString(R.string.setup_welcome_notice)).assertIsDisplayed()
    }

    /** Where the three do not fit, the picture goes and the notice stays in view, unscrolled. */
    @Test @Config(qualifiers = "w360dp-h560dp-xhdpi")
    fun onASmallScreenTheNoticeWinsOverThePicture() {
        show(SetupStep.Welcome, SetupSnapshot())
        compose.onNodeWithTag("setup-keyboard").assertIsNotDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.setup_welcome_notice)).assertIsDisplayed()
        compose.onAllNodesWithTag("setup-scroll-fade").assertCountEquals(0)
    }
}
