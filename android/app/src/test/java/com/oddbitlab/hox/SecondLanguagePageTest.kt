package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A second typing language equal to the layout's own language does nothing (the engine ignores it), so it is
 * neither offered on the page nor shown as the row's value; a stored one reads as Off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SecondLanguagePageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theLayoutsOwnLanguageIsNotOfferedAndAStoredOneReadsAsOff() {
        val context = compose.activity
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        WhatsNewStore(context).noteCurrent(info.longVersionCode)
        val typing = TypingPreferences(context)
        typing.layout = Spoken.French
        typing.secondLanguage = Spoken.French
        compose.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(context),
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
        compose.onNodeWithText("Keyboard").performScrollTo().performClick()
        compose.waitForIdle()
        // The Keyboard row shows Off, not a choice that does nothing.
        compose.onNodeWithText("Off").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Second language").performScrollTo().performClick()
        compose.waitForIdle()
        // The page does not offer the layout's own language, and offers the others.
        compose.onAllNodesWithText("Français").assertCountEquals(0)
        compose.onNodeWithText("English").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Deutsch").performScrollTo().assertIsDisplayed()
    }
}
