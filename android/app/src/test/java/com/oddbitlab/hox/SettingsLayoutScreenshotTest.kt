package com.oddbitlab.hox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Every settings page of the new layout, drawn by the real page code, FULL page height (no cut), as
 * visual review artifacts. HOX_SHOTS (env) or hox.shots (system property) chooses the output folder;
 * without it the tests are skipped. Files are <page>-<lang>-<light|dark>-<scale>.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsLayoutScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val pages = listOf(
        "Home", "Dictation", "Keyboard", "MyWords", "AboutHelp", "MoreOptions", "ClipboardSettings",
        "VibrationSound", "Theme", "Language", "Layout", "Height", "SecondLanguage", "Styles",
        "SpeechModels", "SpeechLink", "Sounds", "Signature", "Holds", "HoldDelays", "VoiceBar",
        "NamesAndTerms", "Replacements", "LearnedFixes", "WordsFile", "Problems", "PrivacyKeeps",
        "Policy", "Licences", "WhatsNew", "Models",
    ) + if (BuildConfig.DIAGNOSTICS) listOf("Diagnostics") else emptyList()

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun enLight() = shoot("en", "light", "1.0")

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun enDark() = shoot("en", "dark", "1.0")

    @Test @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-xxhdpi")
    fun frLight() = shoot("fr", "light", "1.0")

    @Test @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-night-xxhdpi")
    fun frDark() = shoot("fr", "dark", "1.0")

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi", fontScale = 1.3f)
    fun enLight13() = shoot("en", "light", "1.3")

    @Test @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi", fontScale = 2.0f)
    fun enLight20() = shoot("en", "light", "2.0")

    @Test @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-xxhdpi", fontScale = 1.3f)
    fun frLight13() = shoot("fr", "light", "1.3")

    @Test @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-xxhdpi", fontScale = 2.0f)
    fun frLight20() = shoot("fr", "light", "2.0")

    private fun shoot(lang: String, light: String, scale: String) {
        val output = shotDir() ?: return assumeTrue("HOX_SHOTS is not set", false)
        val activity = compose.activity
        val current = mutableStateOf(pages.first())
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                    startPage = current.value,
                )
            }
        }
        output.mkdirs()
        for (page in pages) {
            compose.runOnIdle { current.value = page }
            compose.waitForIdle()
            ShadowLooper.idleMainLooper()
            val bitmap = captureFullHeight()
            val file = File(output, "${page.lowercase()}-$lang-$light-$scale.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(file.name, file.length() > 4_000)
            assertTrue("${file.name} looks blank", distinctColors(bitmap) > 5)
        }
        // The single-licence page only opens from the Licences list (it names the file to read), so click
        // through to it rather than naming it as the start page.
        compose.runOnIdle { current.value = "Licences" }
        compose.waitForIdle()
        val licences = activity.assets.list("licenses").orEmpty().sorted()
        if (licences.isNotEmpty()) {
            compose.onNodeWithText(licences.first()).performClick()
            compose.waitForIdle()
            val bitmap = captureFullHeight()
            val file = File(output, "licence-$lang-$light-$scale.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(file.name, file.length() > 4_000)
            assertTrue("${file.name} looks blank", distinctColors(bitmap) > 5)
        }
    }

    /** The whole page, not the screen: measure the content at full height, draw it, then trim the empty
     * tail below the last drawn row. */
    private fun captureFullHeight(): Bitmap {
        val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
        val view = content.getChildAt(0)
        val width = content.width
        assertTrue("window was not laid out", width > 0)
        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(20_000, View.MeasureSpec.EXACTLY)
        view.measure(wSpec, hSpec)
        view.layout(0, 0, width, view.measuredHeight)
        val full = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(full))
        val background = full.getPixel(0, 0)
        var last = full.height - 1
        while (last > 0 && rowIs(full, last, background)) last--
        val height = (last + 25).coerceAtMost(full.height)
        return Bitmap.createBitmap(full, 0, 0, width, height)
    }

    private fun rowIs(bitmap: Bitmap, y: Int, color: Int): Boolean {
        var x = 0
        while (x < bitmap.width) {
            if (bitmap.getPixel(x, y) != color) return false
            x += 7
        }
        return true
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

    private fun shotDir(): File? = (System.getenv("HOX_SHOTS") ?: System.getProperty("hox.shots"))?.let(::File)
}
