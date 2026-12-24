package com.oddbitlab.hox.speech

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.SetupFlowScreen
import com.oddbitlab.hox.SetupSnapshot
import com.oddbitlab.hox.SetupStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TalkBack hears a Mox download wait, fail or finish, on one polite node, and never its percentage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class MoxStateAnnouncedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var job by mutableStateOf<ModelImportJob.State>(ModelImportJob.State.Idle)
    private var installed by mutableStateOf(false)

    private val downloading = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 106_573_465L, Mox.SIZE_BYTES)
    private val waiting = ModelImportJob.State.WaitingForWifi(1L, ModelImportJob.Source.Link, "Mox", Mox.SIZE_BYTES)
    private val failed = ModelImportJob.State.Failed(1L, ModelImportJob.Source.Link, ModelJobProblem.Connection, name = "Mox")

    /** What the polite live regions say as their state. */
    private fun said(): List<String> {
        compose.waitForIdle()
        return compose.onAllNodes(SemanticsMatcher("polite") {
            it.config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite
        }).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun states() {
        job = downloading
        assertEquals(emptyList<String>(), said())
        job = waiting
        assertEquals(listOf(text(com.oddbitlab.hox.R.string.setup_mox_waiting_wifi)), said())
        job = failed
        assertEquals(listOf(text(moxFailureRes(ModelJobProblem.Connection))), said())
    }

    @Test fun setupsModelStep() {
        compose.setContent {
            HexTheme {
                SetupFlowScreen(step = SetupStep.Mox,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, moxInstalled = installed),
                    transfer = job,
                    partialMoxBytes = 0L, onBack = {}, accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, downloadMox = {},
                    mobileData = {}, cancelMox = {}, done = {}, skip = {})
            }
        }
        states()
        job = ModelImportJob.State.Idle
        installed = true
        assertEquals(listOf(text(com.oddbitlab.hox.R.string.setup_mox_ready)), said())
    }

    @Test fun theSpeechModelsPage() {
        compose.setContent {
            HexTheme {
                Column {
                    SpeechModelsPage(emptyList(), ActiveSpeechModel(SpeechModelKind.WhisperSmall, null),
                        ModelStore.State.Available, false, job, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {})
                }
            }
        }
        states()
        job = ModelImportJob.State.Done(1L, ModelImportJob.Source.Link,
            ImportedModel("abc123", "mox.gguf", Mox.DISPLAY_NAME, 253_000_000, Mox.SHA256, "custom-abc123.gguf"), false)
        assertEquals(listOf(text(com.oddbitlab.hox.R.string.setup_mox_ready)), said())
        // Another model's arrival is not Mox's news.
        job = ModelImportJob.State.Done(2L, ModelImportJob.Source.Link,
            ImportedModel("def456", "other.gguf", "other", 1_000, "0".repeat(64), "custom-def456.gguf"), false)
        assertEquals(emptyList<String>(), said())
    }
}
