package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsAboutPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun homeShowsAboutAndHelpAndAllItsSubpagesRemainReachable() {
        val context = compose.activity
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        WhatsNewStore(context).noteCurrent(info.longVersionCode)
        val speech = SpeechPreferences(context)
        val typing = TypingPreferences(context)

        compose.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = speech,
                    typing = typing,
                    model = ModelStore.State.Ready,
                    download = {},
                    phase = SpeechPhase.Idle,
                    transcript = "",
                    notice = null,
                    dictate = {},
                    cancel = {},
                    clear = {},
                    setupPage = {},
                )
            }
        }

        // Settings home keeps only About and help, not the old duplicate "Privacy & about" row.
        compose.onAllNodesWithText("Privacy & about").assertCountEquals(0)
        compose.onNodeWithText("About and help").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()

        // About and help shows its rows and the version line.
        compose.onNodeWithText("Updates").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("What’s new").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Setup").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Report a problem").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("What Hox keeps").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Licences").performScrollTo().assertIsDisplayed()

        // What Hox keeps opens with the kept options and the policy link, and Back returns to About and help.
        compose.onNodeWithText("What Hox keeps").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("What Hox keeps").assertIsDisplayed()
        compose.onNodeWithText("Learn from my fixes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Clipboard history").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Report a problem").performScrollTo().assertIsDisplayed()

        // What Hox keeps › Privacy policy opens and Back returns to What Hox keeps.
        compose.onNodeWithText("What Hox keeps").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy policy").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        // Back finds the page where it was left, at its policy link.
        compose.onNodeWithText("Privacy policy").assertIsDisplayed()
        compose.onNodeWithText("What Hox keeps").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()

        // Licences and an individual licence file open, and Back steps back to About and help.
        compose.onNodeWithText("Licences").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Licences").assertIsDisplayed()
        val firstLicence = context.assets.list("licenses").orEmpty().filter { it != "credits.txt" }.sorted().first()
        compose.onNodeWithText(firstLicence).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(firstLicence).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(firstLicence).assertIsDisplayed()
        compose.onNodeWithText("Licences").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Report a problem").performScrollTo().assertIsDisplayed()
    }
}
