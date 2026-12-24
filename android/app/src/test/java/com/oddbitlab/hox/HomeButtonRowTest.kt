package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.tinyBundledOverride
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home's big button and its Cancel: long words and large text get the room they need. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class HomeButtonRowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun noModel() { tinyBundledOverride = false }
    @After fun clean() { tinyBundledOverride = null }

    private fun home(phase: SpeechPhase, model: ModelStore.State = ModelStore.State.Ready) {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = model, download = {}, phase = phase, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {})
            }
        }
        compose.waitForIdle()
    }

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    private val cancel get() = compose.onNode(hasClickAction() and hasText("Cancel"))

    @Test fun englishAtNormalSizeKeepsItsMeasures() {
        home(SpeechPhase.Listening)
        cancel.assertWidthIsEqualTo(68.dp).assertHeightIsEqualTo(52.dp)
        compose.onNodeWithTag("home-dictate-button").assertHeightIsEqualTo(52.dp)
    }

    @Test @Config(qualifiers = "de-rDE-w360dp-h800dp-xhdpi")
    fun aLongCancelStaysOnOneLine() {
        home(SpeechPhase.Listening)
        assertEquals(1, layout("Abbrechen").lineCount)
    }

    @Test @Config(qualifiers = "es-rES-w360dp-h800dp-xhdpi", fontScale = 2f)
    fun aBigButtonOnTwoLinesIsNotClipped() {
        home(SpeechPhase.Idle, ModelStore.State.Available)
        val label = compose.activity.getString(R.string.home_get_model)
        val text = layout(label)
        assertTrue("expected two lines", text.lineCount > 1)
        assertFalse(text.hasVisualOverflow)
        val button = compose.onNodeWithTag("home-dictate-button").fetchSemanticsNode().size
        assertTrue("${text.size.height} in ${button.height}", text.size.height <= button.height)
    }
}
