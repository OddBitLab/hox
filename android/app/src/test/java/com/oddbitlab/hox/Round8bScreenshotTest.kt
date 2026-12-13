package com.oddbitlab.hox

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.StoredSpeechModel
import com.oddbitlab.hox.speech.ModelStoragePage
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Round8bScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
    fun setupAndSettingsLight() {
        renderSetup("light", null)
        renderSettings("light")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp-night-xxhdpi")
    fun setupAndSettingsDark() {
        renderSetup("dark", null)
        renderSettings("dark")
    }

    @Test
    @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h915dp-night-xxhdpi")
    fun setupFrenchDark() {
        renderSetup("fr-dark", null)
    }

    private fun renderSetup(suffix: String, defaultLayout: Spoken?) {
        SetupStep.entries.forEachIndexed { index, step ->
            val name = "setup-${index + 1}-${step.name.lowercase()}-$suffix.png"
            shot(name) {
                SetupFlowScreen(
                    step = step,
                    snapshot = setupFixture(step),
                    selectedLayout = defaultLayout,
                    arabicLayout = false,
                    clipboardInPasswords = false,
                    photosDenied = false,
                    transfer = if (step == SetupStep.Mox) {
                        ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 118_000_000L, 253_146_688L)
                    } else ModelImportJob.State.Idle,
                    partialMoxBytes = if (step == SetupStep.Mox) 118_000_000L else 0L,
                    initialTryText = if (step == SetupStep.Try) {
                        if (suffix.startsWith("fr")) "Bonjour Hox, tout marche bien." else "Hello Hox, everything works."
                    } else "",
                    onBack = if (step.ordinal > 0) ({}) else null,
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {}, setClipboardInPasswords = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
    }

    private fun renderSettings(suffix: String) {
        val context = RuntimeEnvironment.getApplication()
        val speech = SpeechPreferences(context)
        val typing = TypingPreferences(context)
        val ready = Setup(mic = true, enabled = true, chosen = true)
        WhatsNewStore(context).noteCurrent(context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode)
        HexProblems.clearForTest(context)
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "copy_skipped reason=sensitive", at = 1_000L)
        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "mic_busy_retrying", at = 2_000L)

        val pages = listOf(
            "home" to null,
            "dictation" to "dictation",
            "keyboard" to "keyboard",
            "layout" to "layout",
            "clipboard" to MainActivity.PAGE_CLIPBOARD,
            "appearance" to "theme",
            "speech-models" to "speech_models",
            "about" to "about",
            "problems" to "problems",
            "feedback" to "feedback",
            "diagnostics" to MainActivity.PAGE_DIAGNOSTICS,
            "labs" to "labs",
        )
        pages.forEach { (label, startPage) ->
            shot("settings-$label-$suffix.png") {
                key(label, suffix) {
                    HexSettings(
                        setup = ready,
                        speech = speech,
                        typing = typing,
                        model = ModelStore.State.Ready,
                        download = {},
                        phase = SpeechPhase.Idle,
                        transcript = "",
                        notice = null,
                        dictate = {},
                        cancel = {},
                        clear = {},
                        setupPage = {},
                        systemSettings = {},
                        startPage = startPage,
                    )
                }
            }
        }

        // Models storage screen with realistic fixtures (active Mox + inactive models + cleanup offer).
        shot("settings-models-$suffix.png") {
            val root = context.noBackupFilesDir
            val models = listOf(
                StoredSpeechModel("mox", "Mox", File(File(root, "custom-models"), "mox.gguf"), 253_146_688L, true, true),
                StoredSpeechModel("whisper-small", "Whisper Small", File(root, "whisper-small"), 190_085_487L, false, false),
                StoredSpeechModel("parakeet", "Parakeet English", File(root, "parakeet"), 135_373_280L, false, false),
            )
            Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    ModelStoragePage(models, models.drop(1), {}, {}, {})
                }
            }
        }

        // What's new card screen.
        val entry = parseChangelog(context.assets.open("changelog/en.txt").bufferedReader().use { it.readText() }).first()
        shot("settings-whats-new-$suffix.png") {
            Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
                    WhatsNewCard(entry) {}
                }
            }
        }
        HexProblems.clearForTest(context)
    }

    private fun setupFixture(step: SetupStep) = SetupSnapshot(
        disclaimerAccepted = step != SetupStep.Welcome,
        manualDone = emptySet(),
        microphone = step.ordinal > SetupStep.Microphone.ordinal,
        keyboardEnabled = step.ordinal >= SetupStep.Keyboard.ordinal,
        keyboardChosen = step.ordinal > SetupStep.Keyboard.ordinal,
        photosAccess = if (step.ordinal > SetupStep.PhotosClipboard.ordinal) ScreenshotRules.Access.Full else ScreenshotRules.Access.None,
        moxInstalled = step == SetupStep.Try,
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.activity.setContent { HexTheme { content() } }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        val view = compose.activity.window.decorView
        assertTrue("window was not laid out", view.width > 0 && view.height > 0)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val output = System.getenv("HOX_ROUND8B_SHOT_DIR")?.let(::File) ?: File("build/outputs/round8b-screenshots")
        output.mkdirs()
        val file = File(output, name)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
    }
}
