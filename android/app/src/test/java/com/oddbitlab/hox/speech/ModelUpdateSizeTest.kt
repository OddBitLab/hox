package com.oddbitlab.hox.speech

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.update.EngineSpec
import com.oddbitlab.hox.update.ModelUpdate
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.ModelVariant
import com.oddbitlab.hox.update.UpdateCenter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A model update says its sizes with their unit, as every other size on the page does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ModelUpdateSizeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun mount(offer: UpdateCenter.ModelOffer?, job: ModelUpdateJob.State) = compose.setContent {
        HexTheme {
            Column {
                SpeechModelsPage(emptyList(), ActiveSpeechModel(SpeechModelKind.Custom, "mox"), ModelStore.State.Available,
                    false, ModelImportJob.State.Idle, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {},
                    modelUpdate = offer, modelUpdateJob = job)
            }
        }
    }

    @Test fun anOfferedUpdateNamesMegabytes() {
        mount(UpdateCenter.ModelOffer(
            ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1", emptyList(), emptyList(), emptyList()),
            ModelVariant("mox-nano", listOf("android"), 1, "https://oddbitlab.com/model.gguf", 253_000_000, "0".repeat(64))),
            ModelUpdateJob.State.Idle)
        compose.onNodeWithText("Mox 2.1.0 is available").assertExists()
        compose.onNodeWithText("253 MB to download").assertExists()
        compose.onNodeWithText("Download model").assertHasClickAction()
    }

    @Test fun aRunningUpdateNamesMegabytesAndCanBeCancelled() {
        mount(null, ModelUpdateJob.State.Downloading(12_000_000, 253_000_000))
        compose.onNodeWithText("12 of 253 MB").assertExists()
        compose.onNodeWithText("Cancel").assertHasClickAction()
        compose.onNodeWithText("Download model").assertDoesNotExist()
    }

    @Test fun aModelThatFailedItsTestCanBeKeptOrDeleted() {
        mount(null, ModelUpdateJob.State.ValidationFailed(java.io.File("mox.part"), CustomGgufInfo("cohere", "nano"),
            253_000_000, "0".repeat(64), "Mox 2.1.0"))
        compose.onNodeWithText("Keep file").assertHasClickAction()
        compose.onNodeWithText("Delete file").assertHasClickAction()
    }
}
