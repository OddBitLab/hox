package com.oddbitlab.hox.speech

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.oddbitlab.hox.HexTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A build without the small built-in model, with another model in use. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SpeechModelsPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<String>()

    private fun mount(whisper: ModelStore.State, importJob: ModelImportJob.State = ModelImportJob.State.Idle,
                      importBusy: Boolean = false, tinyBundled: Boolean = false) = compose.setContent {
        HexTheme {
            Column {
                SpeechModelsPage(emptyList(), ActiveSpeechModel(SpeechModelKind.Custom, "mox"), whisper, tinyBundled,
                    importJob, { events += "mox" }, { kind, _ -> events += "choose $kind" }, { events += "download" },
                    {}, {}, { events += "cancel" }, { _, _ -> }, {},
                    importMobileData = { events += "mobileData" }, importBusy = importBusy)
            }
        }
    }

    @Test fun tappingWhisperSmallBeforeItsDownloadKeepsTheModelInUse() {
        mount(ModelStore.State.Available)
        compose.onNodeWithText("Other models").assertIsDisplayed()
        compose.onAllNodesWithText("Built in", substring = true, ignoreCase = true).assertCountEquals(0)
        compose.onNodeWithText("Whisper small (all languages)", substring = true).performClick()
        assertEquals(listOf("download"), events)
    }

    @Test fun tappingWhisperSmallOnceDownloadedChoosesIt() {
        mount(ModelStore.State.Ready)
        compose.onNodeWithText("Whisper small (all languages)", substring = true).performClick()
        assertEquals(listOf("choose WhisperSmall"), events)
    }

    @Test fun aMoxDownloadShowsProgressAndCancelOnItsRow() {
        mount(ModelStore.State.Available,
            ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 106_573_465L, 253_146_688L))
        compose.onNodeWithText("Downloading, 42%").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Mox").performClick()
        assertEquals(listOf("cancel"), events)
    }

    @Test fun aMoxDownloadWaitingForWifiOffersMobileDataOnItsRow() {
        mount(ModelStore.State.Available,
            ModelImportJob.State.WaitingForWifi(1L, ModelImportJob.Source.Link, "Mox", 253_146_688L))
        compose.onNodeWithText("Waiting for Wi-Fi").assertIsDisplayed()
        compose.onNodeWithText("Use mobile data").assertIsDisplayed()
        compose.onNodeWithText("Mox").performClick()
        assertEquals(listOf("mobileData"), events)
    }

    @Test fun aFailedMoxDownloadShowsTheFailureAndTryAgainOnItsRow() {
        mount(ModelStore.State.Available,
            ModelImportJob.State.Failed(1L, ModelImportJob.Source.Link, ModelJobProblem.Connection, name = "Mox"))
        compose.onNodeWithText("No connection. The download will continue where it stopped when you try again.")
            .assertIsDisplayed()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        compose.onNodeWithText("Mox").performClick()
        assertEquals(listOf("mox"), events)
    }

    @Test fun aPastedLinkDownloadLeavesTheMoxRowAlone() {
        mount(ModelStore.State.Available,
            ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, null, 1_000L, 2_000L))
        compose.onNodeWithText("Download Mox").assertIsDisplayed()
        compose.onNodeWithText("Mox").performClick()
        assertEquals(listOf("mox"), events)
    }

    @Test fun aRefusedTapShowsAnotherModelIsCopying() {
        mount(ModelStore.State.Available, importBusy = true)
        compose.onNodeWithText("Another model is copying").assertIsDisplayed()
        compose.onNodeWithText("Wait for that copy or cancel it, then try this file again.").assertIsDisplayed()
    }

    @Test fun tappingWhisperTinyNeverChoosesIt() {
        mount(ModelStore.State.Ready, tinyBundled = true)
        compose.onNodeWithText("Used when Whisper small is not downloaded").assertIsDisplayed()
        // The row is static text now, so a tap lands on nothing clickable; a touch still proves no choice is written.
        compose.onNodeWithText("Whisper tiny (built-in)").performTouchInput { click() }
        assertEquals("the tiny row cannot take effect, so a tap must not write a choice",
            emptyList<String>(), events)
    }
}
