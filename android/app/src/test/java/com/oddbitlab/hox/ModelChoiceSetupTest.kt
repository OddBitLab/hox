package com.oddbitlab.hox

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.tinyBundledOverride
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** The two choices on setup's model step, and what Home and the last step do when both are off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ModelChoiceSetupTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val calls = mutableListOf<String>()
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        tinyBundledOverride = null
        SpeechPreferences(context).mox = true
        TypingPreferences(context).lateCorrection = true
        TypeModel.resetForTest(context)
    }

    private val ready = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true,
        keyboardChosen = true)

    private fun screen(step: SetupStep, moxOn: Boolean, typeOn: Boolean?, moxInstalled: Boolean = false,
                       typeState: TypeModel.State = TypeModel.State.Missing(),
                       transfer: ModelImportJob.State = ModelImportJob.State.Idle) = compose.activity.setContent {
        HexTheme {
            SetupFlowScreen(
                step = step, snapshot = ready.copy(moxInstalled = moxInstalled), transfer = transfer, partialMoxBytes = 0L,
                canDictate = moxInstalled && moxOn, moxOn = moxOn, onMox = { calls += "mox $it" },
                typeOn = typeOn, onType = { calls += "type $it" }, typeState = typeState,
                downloadType = { calls += "download type" }, cancelType = { calls += "cancel type" },
                onBack = {}, accept = {}, microphone = {}, openMicSettings = {}, enableKeyboard = {}, chooseKeyboard = {},
                downloadMox = { calls += "download mox" }, mobileData = {}, cancelMox = { calls += "cancel mox" },
                done = { calls += "done" }, skip = { calls += "skip" },
            )
        }
    }

    private fun primary(text: String) {
        compose.onNodeWithTag("setup-primary").assertTextEquals(text).performClick()
    }

    @Test fun bothOnDownloadsMoxThenType() {
        screen(SetupStep.Mox, moxOn = true, typeOn = true)
        primary("Download (303 MB)")
        assertEquals(listOf("download mox", "download type"), calls)
        compose.onNodeWithText("Not now").assertIsDisplayed()
    }

    @Test fun onlyMoxOn() {
        screen(SetupStep.Mox, moxOn = true, typeOn = false)
        primary("Download (253 MB)")
        assertEquals(listOf("download mox"), calls)
    }

    @Test fun onlyTypeOn() {
        screen(SetupStep.Mox, moxOn = false, typeOn = true)
        primary("Download (50 MB)")
        assertEquals(listOf("download type"), calls)
    }

    @Test fun bothOffGoesOn() {
        screen(SetupStep.Mox, moxOn = false, typeOn = false)
        primary("Continue")
        assertEquals(listOf("done"), calls)
        compose.onAllNodesWithText("Not now").fetchSemanticsNodes().also { assertTrue(it.isEmpty()) }
    }

    @Test fun whatIsAlreadyHereIsNotCounted() {
        screen(SetupStep.Mox, moxOn = true, typeOn = true, moxInstalled = true)
        compose.onNodeWithTag("setup-primary").assertTextEquals("Download (50 MB)")
    }

    @Test fun bothHereGoesOnAndSaysSo() {
        screen(SetupStep.Mox, moxOn = true, typeOn = true, moxInstalled = true, typeState = TypeModel.State.Ready)
        compose.onNodeWithText("Mox is ready on this phone.").assertIsDisplayed()
        compose.onNodeWithText("Type is ready on this phone.").assertIsDisplayed()
        primary("Continue")
        assertEquals(listOf("done"), calls)
    }

    @Test fun moxDownloadingWithTypeWaitingItsTurn() {
        val copying = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 106_573_465L, Mox.SIZE_BYTES)
        screen(SetupStep.Mox, moxOn = true, typeOn = true, typeState = TypeModel.State.Queued, transfer = copying)
        compose.onNodeWithText("Waiting for the other download").assertIsDisplayed()
        primary("Continue")
        compose.onNodeWithText("Pause").performClick()
        assertEquals(listOf("skip", "cancel type", "cancel mox"), calls)
    }

    @Test fun theSwitchesAreReported() {
        screen(SetupStep.Mox, moxOn = true, typeOn = true)
        compose.onNodeWithText("Mox").performClick()
        compose.onNodeWithText("Type").performClick()
        assertEquals(listOf("mox false", "type false"), calls)
    }

    @Test fun withNoMoxByChoiceTheLastStepInvitesToType() {
        screen(SetupStep.Try, moxOn = false, typeOn = false)
        compose.onNodeWithText("Tap the box and type a few words.").assertIsDisplayed()
        compose.onNodeWithText("Type something").assertIsDisplayed()
        compose.onAllNodesWithText("Dictation needs a speech model first.").fetchSemanticsNodes()
            .also { assertTrue(it.isEmpty()) }
        compose.onNodeWithTag("setup-try-field").performScrollTo().performTextInput("hello")
        primary("Finish")
        assertEquals(listOf("done"), calls)
    }

    @Test fun theStepCountsAsFinished() {
        assertTrue(ready.copy(moxOff = true).complete(SetupStep.Mox))
        assertFalse(ready.complete(SetupStep.Mox))
        assertFalse(ready.copy(moxInstalled = true, typeMissing = true).complete(SetupStep.Mox))
        assertTrue(ready.copy(moxInstalled = true).complete(SetupStep.Mox))
    }

    private fun home() = compose.activity.setContent {
        HexTheme {
            HexSettings(setup = Setup(mic = true, enabled = true, chosen = true), speech = SpeechPreferences(compose.activity),
                typing = TypingPreferences(compose.activity), model = ModelStore.State.Available, download = {},
                phase = SpeechPhase.Idle, transcript = "", notice = null, dictate = {}, cancel = {}, clear = {},
                setupPage = { calls += "setup" })
        }
    }

    @Test fun homeWithBothOffSaysMoxIsOffAndDoesNotAskToFinishSetup() {
        tinyBundledOverride = false
        SpeechPreferences(context).mox = false
        TypingPreferences(context).lateCorrection = false
        home()
        compose.onNodeWithText("Turn on Mox").assertIsDisplayed()
        compose.onNodeWithText("Mox is off", substring = true, ignoreCase = false).assertExists()
        compose.onAllNodesWithText("Finish setup", substring = true).fetchSemanticsNodes().also { assertTrue(it.isEmpty()) }
        compose.onAllNodesWithText("Get a speech model").fetchSemanticsNodes().also { assertTrue(it.isEmpty()) }
    }

    /** An update from 0.3.24: its stored settings have no word about either choice, and Type was packed in the app. */
    @Test fun anUpdateStartsNoDownloadByItself() {
        context.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putInt("page", 3)
            .putLong("noticeAcceptedVersionCode", 1L).commit()
        context.getSharedPreferences("typing", Context.MODE_PRIVATE).edit().putBoolean("lateCorrection", true).commit()
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().putBoolean("fastEnglish", false).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            ShadowLooper.idleMainLooper()
            assertTrue("Mox is on unless switched off", SpeechPreferences(context).mox)
            assertFalse(TypeModel.files.any { it.downloading })
            TypeModel.files.forEach { assertEquals(ModelStore.State.Available, it.state.value) }
            assertEquals(TypeModel.State.Missing(), TypeModel.state(context))
            assertNull(context.getSharedPreferences("models", Context.MODE_PRIVATE).all["type.wanted"])
            assertEquals(ModelImportJob.State.Idle, ModelImportJob.state.value)
        } finally { controller.pause().stop().destroy() }
    }
}
