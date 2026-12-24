package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Back finds the page where it was left; going forward to a page opens it at the top. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h500dp-xxhdpi")
class SettingsScrollTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(page: String) {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle, transcript = "",
                    notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = page,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun backReturnsToWhereTheParentPageWas() {
        open("Keyboard")
        compose.onNodeWithText("More options").assertIsNotDisplayed()
        tap("More options")
        back()
        compose.onNodeWithText("More options").assertIsDisplayed()
    }

    @Test fun theSystemBackKeepsThePlaceToo() {
        open("Keyboard")
        tap("More options")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithText("More options").assertIsDisplayed()
    }

    @Test fun goingForwardOpensAPageAtTheTop() {
        open("Keyboard")
        tap("More options")
        compose.onNodeWithText("Physical keyboard").performScrollTo()
        back()
        tap("More options")
        compose.onNodeWithText("Hold the space bar").assertIsDisplayed()
        compose.onNodeWithText("Physical keyboard").assertIsNotDisplayed()
    }

    @Test fun aParentReachedForwardAgainIsAtTheTop() {
        open("Keyboard")
        tap("More options")
        back()
        back()
        tap("Keyboard")
        compose.onNodeWithText("Layout").assertIsDisplayed()
        compose.onNodeWithText("More options").assertIsNotDisplayed()
    }
}
