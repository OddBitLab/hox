package com.oddbitlab.hox

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import java.io.FileOutputStream
import com.oddbitlab.hox.keyboard.ClipboardHistory
import com.oddbitlab.hox.keyboard.CopiedImage
import com.oddbitlab.hox.keyboard.CopiedText
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Real Robolectric/native-graphics captures of the actual Compose settings sub-page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClipboardSettingsScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun rendersClipboardSettingsLight() = render(night = false)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun rendersClipboardSettingsDark() = render(night = true)

    private fun render(night: Boolean) {
        val context = RuntimeEnvironment.getApplication()
        seedClipboardFixture()
        compose.setContent {
            HexTheme {
                HexSettings(
                    Setup(mic = true, enabled = true, chosen = true),
                    SpeechPreferences(context), TypingPreferences(context), ModelStore.State.Ready,
                    download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {}, systemSettings = {},
                    startPage = MainActivity.PAGE_CLIPBOARD,
                )
            }
        }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        val view = compose.activity.window.decorView
        assertTrue("window was not laid out", view.width > 0 && view.height > 0)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val output = System.getenv("HOX_CLIPBOARD_SHOT_DIR")?.let(::File) ?: File("build/outputs/clipboard-screenshots")
        output.mkdirs()
        val prefix = System.getenv("HOX_CLIPBOARD_SHOT_PREFIX") ?: "v3"
        val file = File(output, "$prefix-settings-${if (night) "dark" else "light"}.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
        assertTrue("settings capture looks blank", distinctColors(bitmap) > 20)
        seedClipboard(emptyList())
    }

    /** The same shape as the Clipboard-page fixture: three texts, one image, one pinned item. */
    private fun seedClipboardFixture() {
        val now = System.currentTimeMillis()
        val image = CopiedImage("5".repeat(64) + ".png", "image/png")
        seedClipboard(listOf(
            CopiedText("Pickup at 18:30\nNorth entrance", now - 26 * 60 * 60_000L, pinned = true),
            CopiedText("A note with enough text to show a multi-line clipboard tile in the panel", now - 2 * 60_000L),
            CopiedText("", now - 12 * 60_000L, image = image),
            CopiedText("Kitchen table\n2 m linen fabric\nBrass handles", now - 45 * 60_000L),
        ))
    }

    private fun seedClipboard(items: List<CopiedText>) {
        val field = ClipboardHistory::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(ClipboardHistory, items)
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
