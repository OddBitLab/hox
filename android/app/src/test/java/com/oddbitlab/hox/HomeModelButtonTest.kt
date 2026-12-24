package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.tinyBundledOverride
import com.oddbitlab.hox.typing.TypingPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Home's big button leads to a speech model while none can dictate, and dictates once one can. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class HomeModelButtonTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var model by mutableStateOf<ModelStore.State>(ModelStore.State.Available)
    private var dictations = 0
    private val job get() = ReflectionHelpers.getField<MutableStateFlow<ModelImportJob.State>>(ModelImportJob, "progress")
    private val button get() = compose.onNodeWithTag("home-dictate-button")

    @Before fun noModel() { tinyBundledOverride = false }

    @After fun clean() {
        tinyBundledOverride = null
        ModelImportJob.resetForTest()
    }

    private fun home() {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = model, download = {}, phase = SpeechPhase.Idle,
                    transcript = "", notice = null, dictate = { dictations++ }, cancel = {}, clear = {}, setupPage = {})
            }
        }
        compose.waitForIdle()
    }

    private fun opensSpeechModels() {
        button.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Speech models").assertExists()
        button.assertDoesNotExist()
        assertEquals(0, dictations)
    }

    @Test fun withoutAModelItLeadsToTheModelsAndNothingSaysItTwice() {
        home()
        button.assertTextEquals("Get a speech model")
        compose.onAllNodesWithText("speech model", substring = true, ignoreCase = true)
            .assertCountEquals(1)
        opensSpeechModels()
    }

    @Test fun aDownloadIsShownNotOfferedAgainAndItsEndTurnsTheButtonIntoDictate() {
        home()
        model = ModelStore.State.Loading(42)
        button.assertTextEquals("Show progress")
        compose.onNodeWithText("Downloading the speech model, 42%").assertExists()
        model = ModelStore.State.WaitingForWifi
        button.assertTextEquals("Show progress")
        model = ModelStore.State.Ready
        button.assertTextEquals("Dictate")
        button.performClick()
        assertEquals(1, dictations)
    }

    @Test fun aMoxDownloadOrACopiedModelCountsToo() {
        home()
        job.value = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 106_573_465L, Mox.SIZE_BYTES)
        button.assertTextEquals("Show progress")
        job.value = ModelImportJob.State.Copying(2L, ModelImportJob.Source.Link, null, 1_000L, 2_000L)
        button.assertTextEquals("Show progress")
        job.value = ModelImportJob.State.Cancelled(2L, ModelImportJob.Source.Link)
        button.assertTextEquals("Get a speech model")
        job.value = ModelImportJob.State.WaitingForWifi(3L, ModelImportJob.Source.Link, "Mox", Mox.SIZE_BYTES)
        button.assertTextEquals("Show progress")
        opensSpeechModels()
    }
}
