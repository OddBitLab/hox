package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextReplacement
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Signature
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An emptied signature is the default one again, which the field's placeholder shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SignatureEmptiedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun type(vararg lines: String): String {
        val activity = compose.activity
        val speech = SpeechPreferences(activity)
        speech.signature = true
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true), speech = speech,
                    typing = TypingPreferences(activity), model = ModelStore.State.Available, download = {},
                    phase = SpeechPhase.Idle, transcript = "", notice = null, dictate = {}, cancel = {},
                    clear = {}, setupPage = {}, startPage = "Signature")
            }
        }
        for (line in lines) compose.onNode(hasSetTextAction()).performTextReplacement(line)
        compose.waitForIdle()
        return speech.signatureText
    }

    @Test fun anErasedLineIsTheDefaultOne() = assertEquals(Signature.DEFAULT_TEXT, type("Bye", ""))

    @Test fun spacesAloneAreTheDefaultOneToo() = assertEquals(Signature.DEFAULT_TEXT, type("Bye", "   "))

    @Test fun aWrittenLineIsKept() = assertEquals("Bye", type("Bye"))
}
