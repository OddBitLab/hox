package com.oddbitlab.hox

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Setup's five steps and the Setup page as pictures (build/outputs/setup-screenshots). On every one of them the step's
 * buttons are whole on the screen. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetupScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xhdpi")
    fun dark() { steps("en-dark"); states("en-dark"); page("en-dark") }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-xhdpi")
    fun light() { steps("en-light"); page("en-light") }

    @Test @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-night-xhdpi")
    fun french() { steps("fr-dark"); page("fr-dark") }

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w412dp-h892dp-night-xhdpi")
    fun german() { steps("de-dark"); page("de-dark") }

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xhdpi", fontScale = 1.3f)
    fun largerText() { steps("en-dark-1.3"); page("en-dark-1.3") }

    @Test @Config(sdk = [34], qualifiers = "de-rDE-w412dp-h892dp-night-xhdpi", fontScale = 2f)
    fun largestText() { steps("de-dark-2.0"); page("de-dark-2.0") }

    @Test @Config(sdk = [34], qualifiers = "w892dp-h412dp-land-night-xhdpi")
    fun landscape() { steps("en-dark-land"); page("en-dark-land") }

    @Test @Config(sdk = [34], qualifiers = "w360dp-h640dp-night-xhdpi")
    fun smallPhone() { steps("en-dark-small"); page("en-dark-small") }

    private val copying = ModelImportJob.State.Copying(1L, ModelImportJob.Source.Link, "Mox", 118_000_000L, Mox.SIZE_BYTES)

    private fun steps(suffix: String) {
        shot("1-welcome-$suffix") { Step(SetupStep.Welcome) }
        shot("2-microphone-$suffix") { Step(SetupStep.Microphone) }
        shot("3-keyboard-$suffix") { Step(SetupStep.Keyboard, SetupSnapshot(keyboardEnabled = true)) }
        shot("4-models-type-$suffix") { Step(SetupStep.Mox, typeOn = true) }
        shot("4-models-$suffix") { Step(SetupStep.Mox, transfer = copying) }
        shot("5-try-$suffix") { Step(SetupStep.Try, SetupSnapshot(keyboardEnabled = true, keyboardChosen = true)) }
    }

    /** The same steps in their other states. */
    private fun states(suffix: String) {
        shot("2-microphone-allowed-$suffix") { Step(SetupStep.Microphone, SetupSnapshot(microphone = true)) }
        shot("2-microphone-refused-$suffix") { Step(SetupStep.Microphone, SetupSnapshot(microphoneNeedsSettings = true)) }
        shot("3-keyboard-off-$suffix") { Step(SetupStep.Keyboard) }
        shot("4-models-type-downloading-$suffix") { Step(SetupStep.Mox, typeOn = true, transfer = copying) }
        shot("4-models-type-wifi-$suffix") { Step(SetupStep.Mox, typeOn = true,
            transfer = ModelImportJob.State.WaitingForWifi(1L, ModelImportJob.Source.Link, "Mox", Mox.SIZE_BYTES)) }
        shot("4-models-type-ready-$suffix") { Step(SetupStep.Mox, SetupSnapshot(moxInstalled = true), typeOn = true) }
        shot("4-models-stopped-$suffix") { Step(SetupStep.Mox, partial = 118_000_000L) }
        shot("5-try-done-$suffix") { Step(SetupStep.Try, SetupSnapshot(keyboardEnabled = true, keyboardChosen = true), text = "Hello") }
        shot("5-try-no-model-$suffix") { Step(SetupStep.Try, SetupSnapshot(keyboardEnabled = true, keyboardChosen = true), canDictate = false) }
    }

    @Composable private fun Step(step: SetupStep, snapshot: SetupSnapshot = SetupSnapshot(), typeOn: Boolean? = null,
                                 transfer: ModelImportJob.State = ModelImportJob.State.Idle, partial: Long = 0L,
                                 canDictate: Boolean = true, text: String = "") =
        SetupFlowScreen(step = step, snapshot = snapshot, transfer = transfer, partialMoxBytes = partial, canDictate = canDictate,
            typeOn = typeOn, initialTryText = text, onBack = if (step == SetupStep.Welcome) null else ({}), accept = {},
            microphone = {}, openMicSettings = {}, enableKeyboard = {}, chooseKeyboard = {}, downloadMox = {}, mobileData = {},
            cancelMox = {}, done = {}, skip = {})

    private fun page(suffix: String) {
        shadowOf(compose.activity.application).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        for (type in listOf(true, false)) shot("6-setup-page${if (type) "-type" else ""}-$suffix", step = false) {
            HexSettings(setup = Setup(mic = true, enabled = true, chosen = true), speech = SpeechPreferences(compose.activity),
                typing = TypingPreferences(compose.activity), model = ModelStore.State.Available, download = {},
                phase = SpeechPhase.Idle, transcript = "", notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {},
                startPage = "SetupStates", typeInApp = type)
        }
    }

    private fun shot(name: String, step: Boolean = true, content: @Composable () -> Unit) {
        compose.activity.setContent { HexTheme { key(name) { content() } } }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        if (step) compose.onNodeWithTag("setup-primary").assertIsDisplayed()
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val file = File("build/outputs/setup-screenshots", "$name.png")
        file.parentFile!!.mkdirs()
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
    }
}
