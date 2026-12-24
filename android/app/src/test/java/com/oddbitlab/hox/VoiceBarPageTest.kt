package com.oddbitlab.hox

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Dictation › Small voice bar: re-tapping the ticked row rewrites nothing, so a combination an older
 * version saved keeps its hidden switches; picking a different row writes its complete combination. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class VoiceBarPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun typingPrefs() = compose.activity.getSharedPreferences("typing", Context.MODE_PRIVATE)

    private fun openVoiceBarPage() {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                    startPage = "VoiceBar",
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun retappingTheTickedRowKeepsALegacyCombination() {
        // Saved by an older version: voice-only mode AND the menu bar both on. The page shows the
        // strongest one that works — the separate voice keyboard — with its tick.
        typingPrefs().edit().putBoolean("voiceOnly", true)
            .putBoolean("voiceBarFromMenu", true).putBoolean("voiceBarFirst", false).commit()
        openVoiceBarPage()
        compose.onNodeWithText("As a separate voice keyboard", substring = true)
            .performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(typingPrefs().getBoolean("voiceOnly", false))
        assertTrue("the hidden menu switch survives the re-tap",
            typingPrefs().getBoolean("voiceBarFromMenu", false))
        assertFalse(typingPrefs().getBoolean("voiceBarFirst", true))
    }

    @Test fun pickingADifferentRowWritesItsCompleteCombination() {
        typingPrefs().edit().putBoolean("voiceOnly", true)
            .putBoolean("voiceBarFromMenu", true).putBoolean("voiceBarFirst", false).commit()
        openVoiceBarPage()
        compose.onNodeWithText("From the Hox menu", substring = true)
            .performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(typingPrefs().getBoolean("voiceOnly", true))
        assertTrue(typingPrefs().getBoolean("voiceBarFromMenu", false))
        assertFalse(typingPrefs().getBoolean("voiceBarFirst", true))
        // Back on the page the row is on.
        compose.onNodeWithText("Say the punctuation").assertExists()
    }
}
