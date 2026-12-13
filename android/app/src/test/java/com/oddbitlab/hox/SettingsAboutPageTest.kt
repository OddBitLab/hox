package com.oddbitlab.hox

import androidx.activity.ComponentActivity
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

    @Test fun settingsHomeShowsAboutWithoutPrivacyAndAboutRowAndAllPrivacySubpagesRemainReachable() {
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
                    systemSettings = {},
                )
            }
        }

        // Settings home keeps only About, not the duplicate "Privacy & about" row.
        compose.onAllNodesWithText("Privacy & about").assertCountEquals(0)
        compose.onNodeWithText("About").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()

        // About page shows the Privacy section with its statement and all links.
        compose.onNodeWithText("Privacy").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your voice and words stay on this phone").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("What Hox keeps on this phone").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Privacy policy").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Open-source licenses").performScrollTo().assertIsDisplayed()

        // What Hox keeps on this phone opens and Back returns to About.
        compose.onNodeWithText("What Hox keeps on this phone").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("What Hox keeps on this phone").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy").performScrollTo().assertIsDisplayed()

        // Privacy policy opens and Back returns to About.
        compose.onNodeWithText("Privacy policy").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy policy").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy").performScrollTo().assertIsDisplayed()

        // Open-source licenses and an individual licence file open, and Back steps back to About.
        compose.onNodeWithText("Open-source licenses").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Open-source licenses").assertIsDisplayed()
        val firstLicence = context.assets.list("licenses").orEmpty().filter { it != "credits.txt" }.sorted().first()
        compose.onNodeWithText(firstLicence).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(firstLicence).assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Open-source licenses").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Privacy").performScrollTo().assertIsDisplayed()
    }
}
