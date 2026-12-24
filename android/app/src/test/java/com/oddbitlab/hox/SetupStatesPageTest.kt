package com.oddbitlab.hox

import android.Manifest
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.semantics.SemanticsProperties
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.TypeFiles
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** About and help › Setup: what setup asked for, each row with its state now and a tap to where it is changed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SetupStatesPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()

    private fun open(setup: Setup = Setup(mic = true, enabled = true, chosen = true), type: Boolean = true,
                     page: String = "SetupStates") {
        val activity = compose.activity
        compose.setContent {
            HexTheme {
                HexSettings(setup = setup, speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = { calls += "setup $it" }, startPage = page,
                    changeMicrophone = { calls += "microphone" }, typeInApp = type)
            }
        }
        compose.waitForIdle()
    }

    private fun row(title: String) = compose.onNodeWithText(title)
    private fun tap(title: String) { row(title).performScrollTo().performClick(); compose.waitForIdle() }
    private fun started() = shadowOf(compose.activity).nextStartedActivity?.action
    private fun title() = compose.onNodeWithTag("settings-page-title").fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
    private fun allow(vararg permissions: String) = shadowOf(compose.activity.application).grantPermissions(*permissions)

    @Test fun aboutAndHelpOpensItAndBackReturnsThere() {
        open(page = "AboutHelp")
        tap("Setup")
        assertEquals("Setup", title())
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals("About and help", title())
    }

    @Test fun everythingAllowedSaysSo() {
        allow(Manifest.permission.READ_MEDIA_IMAGES)
        open()
        row("Microphone").assertTextContains("Allowed")
        row("Keyboard").assertTextContains("In use")
        row("Layout").assertTextContains("Automatic")
        row("Photos").assertTextContains("All")
        row("Speech model").assertExists()
        row("Run setup again").assertExists()
    }

    @Test fun nothingAllowedSaysSo() {
        open(Setup())
        row("Microphone").assertTextContains("Not allowed")
        row("Keyboard").assertTextContains("Off")
        row("Photos").assertTextContains("None")
    }

    @Test fun theStatesBetweenAreNamed() {
        allow(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        TypingPreferences(compose.activity).layout = Spoken.French
        open(Setup(mic = true, enabled = true, chosen = false))
        row("Keyboard").assertTextContains("On, not chosen")
        row("Photos").assertTextContains("Some")
        row("Layout").assertTextContains("Français")
    }

    @Test fun eachRowGoesWhereItIsChanged() {
        allow(Manifest.permission.READ_MEDIA_IMAGES)
        open()
        tap("Microphone")
        assertEquals(listOf("microphone"), calls)
        tap("Keyboard")
        assertEquals(Settings.ACTION_INPUT_METHOD_SETTINGS, started())
        // Photos all allowed: only Android's page for Hox can take them back.
        tap("Photos")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started())
        tap("Run setup again")
        assertEquals(listOf("microphone", "setup 1"), calls)
    }

    @Test fun aKeyboardTurnedOnButNotChosenOpensAndroidsSwitcherNotItsList() {
        open(Setup(mic = true, enabled = true, chosen = false))
        tap("Keyboard")
        assertNull(started())
    }

    @Test fun photosNotAllowedAsksForThem() {
        open()
        tap("Photos")
        val asked = shadowOf(compose.activity).nextStartedActivityForResult
        assertTrue(asked.intent.toString(), asked.intent.action.orEmpty().contains("REQUEST_PERMISSIONS"))
    }

    @Test fun aLayoutChosenFromHereComesBackHere() {
        open()
        tap("Layout")
        assertEquals("Layout", title())
        tap("Français")
        assertEquals("Setup", title())
        row("Layout").assertTextContains("Français")
        assertEquals(Spoken.French, TypingPreferences(compose.activity).layout)
    }

    @Test fun backFromTheModelsReturnsHere() {
        open()
        tap("Speech model")
        assertEquals("Speech models", title())
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals("Setup", title())
    }

    /** The pages keep their own way back when they are opened from their usual place, also after a visit from here. */
    @Test fun aLayoutOpenedFromKeyboardStillReturnsToKeyboard() {
        open()
        tap("Layout")
        repeat(3) { compose.onNodeWithContentDescription("Back").performClick(); compose.waitForIdle() }
        assertEquals("Hox", title())
        tap("Keyboard")
        tap("Layout")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals("Keyboard", title())
    }

    @Test fun typeIsTheLateCorrectionSwitch() {
        val typing = TypingPreferences(compose.activity)
        // Type is a download: once it is here, its row is the switch.
        TypeFiles.install(compose.activity)
        open()
        row("Use Type").assertIsOn()
        tap("Use Type")
        row("Use Type").assertIsOff()
        assertFalse(TypingPreferences(compose.activity).lateCorrection)
        typing.lateCorrection = true
        TypeModel.resetForTest(compose.activity)
    }

    @Test fun withoutTypeInTheAppThereIsNoTypeRow() {
        open(type = false)
        compose.onAllNodesWithText("Type").assertCountEquals(0)
        row("Speech model").assertExists()
    }
}
