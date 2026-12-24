package com.oddbitlab.hox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.speech.DictationLanguage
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

/** Paste with nothing to paste says so, and the Language page opens on the chosen language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h600dp-xxhdpi")
class PasteAndLanguagePageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(page: String) {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle, transcript = "",
                    notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = page)
            }
        }
        compose.waitForIdle()
    }

    private fun paste() {
        open("SpeechLink")
        compose.onNodeWithText("Paste").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun anEmptyClipboardShowsTheInvalidLinkCard() {
        paste()
        compose.onNodeWithText("Use an https link").assertExists()
    }

    @Test fun aCopiedLinkIsPastedWithoutACard() {
        compose.activity.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("link", "https://example.org/model.gguf"))
        paste()
        compose.onNodeWithText("https://example.org/model.gguf").assertExists()
        compose.onAllNodesWithText("Use an https link").assertCountEquals(0)
    }

    @Test fun aLateLanguageIsInViewWhenThePageOpens() {
        val late = DictationLanguage.entries.last()
        SpeechPreferences(compose.activity).language = late
        open("Language")
        compose.onNodeWithText(late.label).assertIsDisplayed()
    }

    @Test fun automaticLeavesThePageAtTheTop() {
        SpeechPreferences(compose.activity).language = null
        open("Language")
        compose.onNodeWithText("Automatic").assertIsDisplayed()
        compose.onNodeWithText(DictationLanguage.entries.last().label).assertIsNotDisplayed()
    }
}
