package com.oddbitlab.hox

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.Mox
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** While Mox downloads, setup goes on: Continue leaves the download running, Pause stops it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SetupMoxStepTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val copying = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 106_573_465L, Mox.SIZE_BYTES)
    private val calls = mutableListOf<String>()

    @After fun clean() {
        ReflectionHelpers.setField(ModelImportJob, "cancelId", -1L)
        ReflectionHelpers.setField(ModelImportJob, "currentId", -1L)
        ModelImportJob.resetForTest()
    }

    private fun moxStep(transfer: ModelImportJob.State) = compose.activity.setContent {
        HexTheme {
            SetupFlowScreen(
                step = SetupStep.Mox,
                snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                transfer = transfer, partialMoxBytes = 0L,
                onBack = {}, accept = {}, microphone = {}, openMicSettings = {}, enableKeyboard = {},
                chooseKeyboard = {},
                downloadMox = { calls += "download" }, mobileData = { calls += "mobile data" },
                cancelMox = { calls += "pause" }, done = { calls += "done" }, skip = { calls += "go on" },
            )
        }
    }

    @Test fun whileMoxDownloadsTheBigButtonGoesOnAndTheSmallOnePauses() {
        moxStep(copying)
        compose.onNodeWithTag("setup-primary").assertTextEquals("Continue").performClick()
        assertEquals(listOf("go on"), calls)
        compose.onNodeWithText("Pause").performClick()
        assertEquals(listOf("go on", "pause"), calls)
    }

    @Test fun beforeTheDownloadNothingChanged() {
        moxStep(ModelImportJob.State.Idle)
        compose.onNodeWithTag("setup-primary").assertTextEquals("Download (253 MB)").performClick()
        compose.onNodeWithText("Not now").performClick()
        assertEquals(listOf("download", "go on"), calls)
    }

    /** The real activity: the step after Mox opens, setup ends and its screen closes, and nothing stops the download. */
    @Test fun theDownloadSurvivesLeavingTheStepAndSetup() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit()
            .putInt("page", 1).putLong("noticeAcceptedVersionCode", 1L)
            .putStringSet("skippedSteps", setOf("Microphone", "Keyboard", "KeyboardLayout", "PhotosClipboard")).commit()
        ReflectionHelpers.setField(ModelImportJob, "currentId", 1L)
        ReflectionHelpers.getField<MutableStateFlow<ModelImportJob.State>>(ModelImportJob, "progress").value = copying
        fun untouched(at: String) {
            ShadowLooper.idleMainLooper()
            assertEquals(at, copying, ModelImportJob.state.value)
            assertEquals(at, -1L, ReflectionHelpers.getField<Long>(ModelImportJob, "cancelId"))
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val hox = controller.get()
        fun leave(step: SetupStep) = ReflectionHelpers.callInstanceMethod<Unit>(hox, "advance",
            ClassParameter.from(SetupStep::class.java, step), ClassParameter.from(Boolean::class.java, true))
        assertEquals(SetupStep.Mox, ReflectionHelpers.callInstanceMethod<SetupStep>(hox, "getSetupStep"))
        leave(SetupStep.Mox)
        assertEquals(SetupStep.Try, ReflectionHelpers.callInstanceMethod<SetupStep>(hox, "getSetupStep"))
        untouched("on the Try step")
        leave(SetupStep.Try)
        assertEquals(3, ReflectionHelpers.callInstanceMethod<Int>(hox, "getPage"))
        untouched("on Home")
        controller.pause().stop().destroy()
        untouched("Hox closed")
    }
}
