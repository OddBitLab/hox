package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** TalkBack on Home: the dictate button is a polite live region whose state description carries the
 * keyboard's phase word or the failure note, the notice and transcript lines are live regions, and the
 * screen root speaks the new page title on navigation. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class TalkBackTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun SemanticsNodeInteraction.stateDescription(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun SemanticsNodeInteraction.liveRegion(): LiveRegionMode? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)

    private fun SemanticsNodeInteraction.paneTitle(): String? =
        fetchSemanticsNode().config.getOrNull(SemanticsProperties.PaneTitle)

    private fun settings(activity: ComponentActivity, phase: SpeechPhase, transcript: String, notice: String?) {
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = phase, transcript = transcript, notice = notice,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun theDictateButtonSpeaksThePhase() {
        val phase = mutableStateOf(SpeechPhase.Idle)
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = phase.value, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                )
            }
        }
        compose.waitForIdle()
        val button = compose.onNodeWithTag("home-dictate-button")
        assertEquals(LiveRegionMode.Polite, button.liveRegion())
        assertNull("idle and no note: no state description", button.stateDescription())

        phase.value = SpeechPhase.Listening
        compose.waitForIdle()
        assertEquals("Recording", button.stateDescription())

        phase.value = SpeechPhase.Transcribing
        compose.waitForIdle()
        assertEquals("Transcribing", button.stateDescription())
    }

    @Test fun aFailureIsSpokenThroughTheButtonAndTheNoticeLine() {
        val phase = mutableStateOf(SpeechPhase.Listening)
        val notice = mutableStateOf<String?>(null)
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = phase.value, transcript = "", notice = notice.value,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                )
            }
        }
        compose.waitForIdle()
        notice.value = "No speech heard"
        phase.value = SpeechPhase.Idle
        compose.waitForIdle()
        assertEquals("No speech heard", compose.onNodeWithTag("home-dictate-button").stateDescription())
        assertEquals(LiveRegionMode.Polite, compose.onNodeWithText("No speech heard").liveRegion())
    }

    @Test fun theTranscriptLineIsALiveRegion() {
        settings(compose.activity, SpeechPhase.Idle, "bonjour le monde", null)
        assertEquals(LiveRegionMode.Polite, compose.onNodeWithText("bonjour le monde").liveRegion())
    }

    @Test fun theNewPageTitleIsSpokenOnNavigation() {
        settings(compose.activity, SpeechPhase.Idle, "", null)
        val root = compose.onNodeWithTag("settings-page-title")
        assertEquals("Hox", root.paneTitle())
        // A TalkBack user opens the row through its accessibility OnClick action, the same callback a
        // tap reaches; touch injection into the scrolling column is not reliable under Robolectric.
        compose.onNodeWithText("Dictation").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithText("Speech model").assertExists()
        assertEquals("Dictation", root.paneTitle())
    }
}
