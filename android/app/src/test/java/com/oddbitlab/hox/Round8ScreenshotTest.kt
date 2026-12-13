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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.speech.ActiveSpeechModel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStoragePage
import com.oddbitlab.hox.speech.SpeechModelKind
import com.oddbitlab.hox.speech.StoredSpeechModel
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
class Round8ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun round8Light() = render(false)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun round8Dark() = render(true)

    private fun render(night: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        val suffix = if (night) "dark" else "light"
        SetupStep.entries.forEachIndexed { index, step ->
            shot("setup-${index + 1}-${step.name.lowercase()}-$suffix.png") {
                SetupFlowScreen(
                    step = step,
                    snapshot = fixtureSnapshot(step),
                    selectedLayout = null,
                    arabicLayout = false,
                    clipboardInPasswords = false,
                    photosDenied = false,
                    transfer = if (step == SetupStep.Mox) ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 118_000_000L, 253_146_688L) else ModelImportJob.State.Idle,
                    partialMoxBytes = if (step == SetupStep.Mox) 80_000_000L else 0L,
                    initialTryText = if (step == SetupStep.Try) "Hello Hox" else "",
                    onBack = if (step.ordinal > 0) ({}) else null,
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {}, setClipboardInPasswords = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        val entry = parseChangelog(context.assets.open("changelog/en.txt").bufferedReader().use { it.readText() }).first()
        shot("whats-new-$suffix.png") {
            ScreenFrame { WhatsNewCard(entry) {} }
        }
        shot("about-$suffix.png") {
            ScreenFrame {
                AboutPage("0.3.17", parseChangelog(context.assets.open("changelog/en.txt").bufferedReader().use { it.readText() }),
                    context.assets.open("licenses/credits.txt").bufferedReader().use { it.readText() })
            }
        }
        shot("models-$suffix.png") {
            val root = context.noBackupFilesDir
            val models = listOf(
                StoredSpeechModel("mox", "Mox", File(File(root, "custom-models"), "mox.gguf"), 253_146_688L, true, true),
                StoredSpeechModel("whisper-small", "Whisper Small", File(root, "whisper-small"), 190_085_487L, false, false),
                StoredSpeechModel("parakeet", "Parakeet English", File(root, "parakeet"), 135_373_280L, false, false))
            ScreenFrame { ModelStoragePage(models, models.drop(1), {}, {}, {}) }
        }
    }

    private fun fixtureSnapshot(step: SetupStep) = SetupSnapshot(
        disclaimerAccepted = step != SetupStep.Welcome,
        manualDone = emptySet(),
        microphone = step.ordinal > SetupStep.Microphone.ordinal,
        keyboardEnabled = step.ordinal > SetupStep.Keyboard.ordinal,
        keyboardChosen = step.ordinal > SetupStep.Keyboard.ordinal,
        photosAccess = if (step.ordinal > SetupStep.PhotosClipboard.ordinal) ScreenshotRules.Access.Full else ScreenshotRules.Access.None,
        moxInstalled = step == SetupStep.Try)

    @Composable private fun ScreenFrame(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) { content() }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.activity.setContent { HexTheme { content() } }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        val view = compose.activity.window.decorView
        assertTrue("window was not laid out", view.width > 0 && view.height > 0)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val output = System.getenv("HOX_ROUND8_SHOT_DIR")?.let(::File) ?: File("build/outputs/round8-screenshots")
        output.mkdirs()
        val file = File(output, name)
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
    }
}
