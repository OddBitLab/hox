package com.oddbitlab.hox.speech

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.oddbitlab.hox.inter
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.R
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

/** Native-graphics captures of the redesigned Speech models page. HOX_SHOT_DIR chooses the review folder. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpeechModelsScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test @Config(sdk=[34], qualifiers="w370dp-h820dp-xxhdpi") fun lightMenu() = menu("light")
    @Test @Config(sdk=[34], qualifiers="w370dp-h820dp-night-xxhdpi") fun darkMenu() = menu("dark")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-xxhdpi") fun lightRename() = rename("light")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-night-xxhdpi") fun darkRename() = rename("dark")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-xxhdpi") fun lightDelete() = delete("light")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-night-xxhdpi") fun darkDelete() = delete("dark")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-xxhdpi") fun lightEmpty() = empty("light")
    @Test @Config(sdk=[34], qualifiers="w412dp-h892dp-night-xxhdpi") fun darkEmpty() = empty("dark")

    @Test @Config(sdk=[34], qualifiers="fr-rFR-w412dp-h892dp-xxhdpi") fun french() =
        render("speech-models-fr", imported = true, dialog = false) {}

    @Test @Config(sdk=[34], qualifiers="w320dp-h640dp-xxhdpi", fontScale=1.6f) fun largeTextSmallScreen() =
        render("speech-models-large", imported = true, dialog = false) {}

    private fun menu(prefix: String) = render("$prefix-speech-models-menu", imported = true, dialog = false) {
        openMenu()
    }

    private fun rename(prefix: String) = renderRename("$prefix-speech-models-rename")

    private fun delete(prefix: String) = render("$prefix-speech-models-delete", imported = true, dialog = true) {
        openMenu()
        clickText(R.string.speech_model_delete)
    }

    private fun empty(prefix: String) = render("$prefix-speech-models-empty", imported = false, dialog = false) {}

    private fun openMenu() {
        compose.onNodeWithTag("speech-model-menu-custom-d", useUnmergedTree = true).performClick()
        advanceAfterTap()
    }

    private fun clickText(string: Int) {
        compose.onNodeWithText(compose.activity.getString(string), useUnmergedTree = true).performClick()
        advanceAfterTap()
    }

    private fun clickTextWithoutWaiting(string: Int) {
        compose.onNodeWithText(compose.activity.getString(string), useUnmergedTree = true).performClick()
        // A focused text field's cursor blink is a legitimate never-ending animation; Robolectric's Compose
        // idling strategy never settles for it. The dialog has still compositioned after these frames.
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
    }

    private fun advanceAfterTap() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(480)
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
    }

    private fun renderRename(name: String) {
        val out = (System.getenv("HOX_SHOT_DIR") ?: System.getProperty("hox.shots"))?.let(::File)
            ?: return assumeTrue("HOX_SHOT_DIR is not set", false)
        compose.setContent {
            HexTheme {
                Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
                    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SpeechModelsPage(models(true), active(true), ModelStore.State.Ready, 135, ModelStore.State.Ready,
                            true, ModelImportJob.State.Idle, {}, { _, _ -> }, {}, {}, {}, {}, {}, { _, _ -> }, {})
                    }
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0x59000000)),
                        contentAlignment = androidx.compose.ui.Alignment.Center) {
                        val text = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("Mox-phone-model-20261210") }
                        ModelDialogCard(stringResource(R.string.speech_model_rename_title)) {
                            RenameModelDialogContent(text.value, { text.value = it }, {}) {}
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        capture(compose.activity.window.decorView, File(out, "$name.png"))
    }

    private fun render(name: String, imported: Boolean, dialog: Boolean, act: () -> Unit) {
        val out = (System.getenv("HOX_SHOT_DIR") ?: System.getProperty("hox.shots"))?.let(::File)
            ?: return assumeTrue("HOX_SHOT_DIR is not set", false)
        compose.setContent {
            HexTheme {
                Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
                    Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SpeechModelsPage(models(imported), active(imported),
                            ModelStore.State.Ready, 135, ModelStore.State.Ready, true, ModelImportJob.State.Idle,
                            {}, { _, _ -> }, {}, {}, {}, {}, {}, { _, _ -> }, {})
                    }
                }
            }
        }
        compose.waitForIdle()
        act()
        if (!dialog) compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        val view = if (dialog) ShadowDialog.getLatestDialog()?.window?.decorView ?: compose.activity.window.decorView
        else compose.activity.window.decorView
        capture(view, File(out, "$name.png"))
    }

    private fun models(imported: Boolean) = if (!imported) emptyList() else listOf(
        ImportedModel("custom-a", "Smoll-v4_E5_phone_model.gguf", "cohere-transcribe-2.0-nano", 250_000_000, "a", "custom-a.gguf", "Small phone model"),
        ImportedModel("custom-b", "Mox-phone-model-20261210.gguf", "cohere-transcribe-2.0-nano", 335_000_000, "b", "custom-b.gguf"),
        ImportedModel("custom-c", "Mox-v2-phone-253MB-20261210.gguf", "cohere-transcribe-2.0-nano", 253_000_000, "c", "custom-c.gguf"),
        ImportedModel("custom-d", "Mox-v2-phone-253MB-better-20261210.gguf", "cohere-transcribe-2.0-nano", 253_000_000, "d", "custom-d.gguf"))

    private fun active(imported: Boolean) = ActiveSpeechModel(
        if (imported) SpeechModelKind.Custom else SpeechModelKind.WhisperSmall, if (imported) "custom-d" else null)

    private fun capture(view: View, file: File) {
        file.parentFile?.mkdirs()
        val activityView = compose.activity.window.decorView
        assertTrue("window was not laid out", activityView.width > 0 && activityView.height > 0)
        val bitmap = Bitmap.createBitmap(activityView.width, activityView.height, Bitmap.Config.ARGB_8888)
        activityView.draw(Canvas(bitmap))
        // Menus live in their own small window: draw it where Android would put it.
        if (view == activityView) WindowInspector.getGlobalWindowViews().filter { it != activityView && it.width > 0 }.forEach {
            val place = it.layoutParams as WindowManager.LayoutParams
            val popup = Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888)
            it.draw(Canvas(popup))
            println("popup window ${place.x},${place.y} ${it.width}x${it.height}")
            Canvas(bitmap).drawBitmap(popup, place.x.toFloat(), place.y.toFloat(), null)
        }
        if (view != activityView && view.width > 0 && view.height > 0) {
            val dialogBitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(dialogBitmap))
            val canvas = Canvas(bitmap)
            canvas.drawColor(0x59000000)
            canvas.drawBitmap(dialogBitmap, (bitmap.width - dialogBitmap.width) / 2f,
                (bitmap.height - dialogBitmap.height) / 2f, null)
        }
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
        assertTrue("$file looks blank", distinctColors(bitmap) > 20)
    }

    private fun distinctColors(bitmap: Bitmap): Int {
        val colors = HashSet<Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) { colors += bitmap.getPixel(x, y); x += 23 }
            y += 23
        }
        return colors.size
    }
}
