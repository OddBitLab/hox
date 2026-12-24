package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a wide screen a swipe beside the centred column scrolls it, and the column stays where it was. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w900dp-h400dp-land-xhdpi")
class WideScreenScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun swipeInTheMargin(x: Float) {
        compose.onRoot().performTouchInput {
            // Above a setup step's bottom buttons.
            swipe(Offset(if (x >= 0) x else width + x, height * 0.6f), Offset(if (x >= 0) x else width + x, height * 0.25f))
        }
        compose.waitForIdle()
    }

    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    private fun settings() {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle, transcript = "",
                    notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = "Keyboard")
            }
        }
        compose.waitForIdle()
    }

    @Test fun aSettingsPageScrollsFromEitherMargin() {
        settings()
        compose.onNodeWithContentDescription("Back").assertLeftPositionInRootIsEqualTo(210.dp)
        val start = top("Layout")
        swipeInTheMargin(10f)
        val once = top("Layout")
        assertTrue("$start then $once", once < start)
        swipeInTheMargin(-10f)
        assertTrue(top("Layout") < once)
    }

    @Test fun aSetupStepScrollsFromTheMargin() {
        compose.activity.setContent {
            HexTheme {
                SetupFlowScreen(step = SetupStep.Mox, typeOn = true,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true),
                    transfer = ModelImportJob.State.Idle, partialMoxBytes = 0L, onBack = {}, accept = {},
                    microphone = {}, openMicSettings = {}, enableKeyboard = {}, chooseKeyboard = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("setup-primary").assertWidthIsEqualTo(472.dp).assertLeftPositionInRootIsEqualTo(214.dp)
        val start = top("Models")
        swipeInTheMargin(10f)
        assertTrue(top("Models") < start)
    }
}
