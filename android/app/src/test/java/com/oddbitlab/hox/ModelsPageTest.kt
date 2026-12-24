package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.keyboard.LateFixerHost
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.TypeFiles
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Keyboard › Models: Type's whole row, and the way to the speech models. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ModelsPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun clean() {
        LateFixerHost.failedForTest(false)
        TypingPreferences(compose.activity).lateCorrection = true
        TypeModel.resetForTest(compose.activity)
        // The page is still up: what the lines above changed is drawn now, not left posted for the next test.
        compose.waitForIdle()
    }

    private fun menu() { compose.onNodeWithTag("type-menu").performScrollTo().performClick(); compose.waitForIdle() }
    /** A word in the open menu or dialog, which do not scroll. */
    private fun pick(text: String) { compose.onNodeWithText(text).performClick(); compose.waitForIdle() }

    private fun open(page: String = "Models", type: Boolean = true) {
        val activity = compose.activity
        compose.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true), speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity), model = ModelStore.State.Available, download = {},
                    phase = SpeechPhase.Idle, transcript = "", notice = null, dictate = {}, cancel = {}, clear = {},
                    setupPage = {}, startPage = page, typeInApp = type)
            }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }
    private fun back() { compose.onNodeWithContentDescription("Back").performClick(); compose.waitForIdle() }
    private fun title() = compose.onNodeWithTag("settings-page-title").fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
    private fun count(text: String, n: Int) = compose.onAllNodesWithText(text).assertCountEquals(n)
    private fun shows(text: String) = compose.onNodeWithText(text, substring = true).assertExists()

    @Test fun keyboardOpensItAndBackReturnsThere() {
        open("Keyboard")
        tap("Models")
        assertEquals("Models", title())
        back()
        assertEquals("Keyboard", title())
    }

    @Test fun theSpeechModelsOpenFromHereAndComeBackHereAndFromDictationToDictation() {
        open()
        tap("Speech models")
        assertEquals("Speech models", title())
        back()
        assertEquals("Models", title())
        back(); back()
        assertEquals("Hox", title())
        tap("Dictation"); tap("Speech model")
        back()
        assertEquals("Dictation", title())
    }

    @Test fun moreOptionsNoLongerHasTypesRow() {
        open("MoreOptions")
        count("Type", 0)
    }

    @Test fun aBuildWithoutTypeKeepsThePlainSwitchAndHasNoModelsRow() {
        open("Keyboard", type = false)
        count("Models", 0)
        tap("More options")
        compose.onNodeWithText("Type").performScrollTo().assertIsOn()
        tap("Type")
        compose.onNodeWithText("Type").assertIsOff()
        assertFalse(TypingPreferences(compose.activity).lateCorrection)
    }

    @Test fun hereItHasItsSizeItsSwitchAndDelete() {
        TypeFiles.install(compose.activity)
        open()
        shows("Fixes earlier words while you type the next ones, in English and French\n${TypeModel.megabytes} MB")
        compose.onNodeWithText("Use Type").assertIsOn()
        tap("Use Type")
        compose.onNodeWithText("Use Type").assertIsOff()
        assertFalse(TypingPreferences(compose.activity).lateCorrection)
        count("Try again", 0)
        // Behind the dots, as on Mox's row, and there while it is switched off too.
        count("Delete", 0)
        menu()
        count("Download again", 1)
        count("Delete", 1)
        assertTrue("switched off, the files stay", TypeModel.installed(compose.activity))
    }

    @Test fun downloadAgainOnThePageKeepsTheFilesAndCancelEndsIt() {
        TypeFiles.install(compose.activity)
        TypingPreferences(compose.activity).lateCorrection = false
        // Another model's transfer runs, so this one waits its turn and no network is asked.
        ModelStore.small.begin()
        try {
            open()
            menu(); pick("Download again")
            count("Waiting for the other download", 1)
            count("Cancel", 1)
            assertTrue(TypeModel.installed(compose.activity))
            assertFalse("the switch is left as it was", TypingPreferences(compose.activity).lateCorrection)
            menu()
            count("Download again", 0)
            count("Delete", 1)
            pick("Delete"); compose.onNodeWithText("Delete model?").assertExists()
            compose.onAllNodesWithText("Cancel")[1].performClick(); compose.waitForIdle()
            tap("Cancel")
            count("Waiting for the other download", 0)
            assertTrue(TypeModel.installed(compose.activity))
            menu()
            count("Download again", 1)
        } finally {
            ModelStore.small.delete(compose.activity)
        }
    }

    @Test fun switchedOffWithNoFilesTheSwitchIsStillThere() {
        TypingPreferences(compose.activity).lateCorrection = false
        TypeFiles.standIn()
        open()
        count("Download", 1)
        compose.onNodeWithText("Use Type").assertIsOff()
        tap("Use Type")
        count("Use Type", 0)
        assertTrue(TypingPreferences(compose.activity).lateCorrection)
    }

    private fun deleteAsksFirst(page: String) {
        TypeFiles.install(compose.activity)
        open(page)
        menu(); pick("Delete")
        assertTrue("asked, not done", TypeModel.installed(compose.activity))
        pick("Cancel")
        assertTrue(TypeModel.installed(compose.activity))
        menu(); pick("Delete")
        pick("Delete")
        assertFalse(TypeModel.installed(compose.activity))
        count("Download", 1)
        shows("${TypeModel.megabytes} MB")
    }
    @Test fun deleteAsksFirstHere() = deleteAsksFirst("Models")
    @Test fun deleteAsksFirstOnTheSetupPage() = deleteAsksFirst("SetupStates")

    @Test fun aModelThatDidNotStartSaysSoWhileItIsOn() {
        TypeFiles.install(compose.activity)
        LateFixerHost.failedForTest(true)
        open()
        count("Type did not start on this phone.", 1)
        count("Try again", 1)
        assertEquals("Type did not start on this phone.", compose.onNodeWithTag("type-row").fetchSemanticsNode().config
            .getOrNull(SemanticsProperties.StateDescription))
        tap("Use Type")
        count("Type did not start on this phone.", 0)
        tap("Use Type")
        count("Type did not start on this phone.", 1)
        LateFixerHost.failedForTest(false)
        compose.waitForIdle()
        count("Type did not start on this phone.", 0)
        count("Try again", 0)
    }

    /** Every state of the row, with what each word on it does. */
    @Test fun everyStateHasItsWordsAndActions() {
        val calls = mutableListOf<String>()
        val state = mutableStateOf<TypeModel.State>(TypeModel.State.Missing())
        val failed = mutableStateOf(false)
        val again = mutableStateOf<TypeModel.State?>(null)
        compose.setContent {
            HexTheme {
                Column {
                    TypeRow(state.value, true, { calls += "switch $it" }, { calls += "download" }, { calls += "cancel" },
                        { calls += "mobile data" }, { calls += "delete" }, failed.value, { calls += "retry" },
                        again.value, { calls += "download again" })
                }
            }
        }
        val buttons = listOf("Download", "Cancel", "Try again", "Use mobile data", "Delete")
        fun check(now: TypeModel.State, vararg actions: Pair<String, String>, text: String? = null) {
            state.value = now
            compose.waitForIdle()
            shows("French\n${TypeModel.megabytes} MB")
            text?.let(::shows)
            for (button in buttons) count(button, if (actions.any { it.first == button }) 1 else 0)
            for ((button, call) in actions) {
                calls.clear()
                compose.onNodeWithText(button).performClick(); compose.waitForIdle()
                assertEquals("$now", listOf(call), calls)
            }
        }
        check(TypeModel.State.Missing(), "Download" to "download")
        check(TypeModel.State.Missing(40), "Download" to "download", text = "40")
        check(TypeModel.State.Downloading(40), "Cancel" to "cancel", text = "40")
        check(TypeModel.State.Queued, "Cancel" to "cancel", text = "Waiting for the other download")
        check(TypeModel.State.WaitingForWifi, "Use mobile data" to "mobile data", "Cancel" to "cancel", text = "Wi-Fi")
        check(TypeModel.State.Failed(ModelStore.Problem.Connection), "Try again" to "download")
        failed.value = true
        check(TypeModel.State.Missing(), "Download" to "download")
        state.value = TypeModel.State.Ready
        compose.waitForIdle()
        calls.clear()
        compose.onNodeWithText("Try again").performClick(); compose.waitForIdle()
        assertEquals(listOf("retry"), calls)

        // Here, while a Download again is on its way.
        failed.value = false
        fun checkAgain(now: TypeModel.State, vararg actions: Pair<String, String>, text: String) {
            again.value = now
            compose.waitForIdle()
            shows("French\n${TypeModel.megabytes} MB")
            shows(text)
            compose.onNodeWithText("Use Type").assertIsOn()
            for (button in buttons) count(button, if (actions.any { it.first == button }) 1 else 0)
            for ((button, call) in actions) {
                calls.clear()
                compose.onNodeWithText(button).performClick(); compose.waitForIdle()
                assertEquals("$now", listOf(call), calls)
            }
        }
        checkAgain(TypeModel.State.Downloading(40), "Cancel" to "cancel", text = "40")
        checkAgain(TypeModel.State.Queued, "Cancel" to "cancel", text = "Waiting for the other download")
        checkAgain(TypeModel.State.WaitingForWifi, "Use mobile data" to "mobile data", "Cancel" to "cancel", text = "Wi-Fi")
        checkAgain(TypeModel.State.Failed(ModelStore.Problem.Connection), "Try again" to "download again",
            "Cancel" to "cancel", text = "No connection")
    }
}
