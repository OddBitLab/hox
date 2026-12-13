package com.oddbitlab.hox

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import com.oddbitlab.hox.files.ModelPageProblem
import com.oddbitlab.hox.files.ModelPageState
import com.oddbitlab.hox.files.ModelOpenSheet
import com.oddbitlab.hox.speech.ImportedModel
import com.oddbitlab.hox.speech.ModelJobProblem
import com.oddbitlab.hox.speech.ModelLinkSheet
import com.oddbitlab.hox.speech.ModelLinkUiState
import com.oddbitlab.hox.speech.ModelSourceDetails
import com.oddbitlab.hox.speech.WordReplacement
import com.oddbitlab.hox.words.WordsLists
import com.oddbitlab.hox.words.WordsMerge
import com.oddbitlab.hox.words.WordsModel
import com.oddbitlab.hox.words.WordsRead
import com.oddbitlab.hox.words.WordsReplacement
import com.oddbitlab.hox.words.WordsSheetActions
import com.oddbitlab.hox.words.WordsSheetContent
import com.oddbitlab.hox.words.WordsTerm
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Native-graphics captures of the opened-file, paste-link and words pages. HOX_SHOT_DIR (or -Dhox.shots) chooses
 * the output folder; without it these tests are skipped because they exist for visual review artifacts. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenedPagesScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun modelStatesLight() = modelStates(false)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun modelStatesDark() = modelStates(true)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun linkStatesLight() = linkStates(false)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun linkStatesDark() = linkStates(true)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun wordsStatesLight() = wordsStates(false)

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun wordsStatesDark() = wordsStates(true)

    @Test
    @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-xxhdpi")
    fun reviewPagesFrench() {
        shotSeries(listOf(
            "fr-model-review" to modelContent(ModelPageState.Review(details, "cohere-transcribe-2.0-nano")),
            "fr-words-review" to wordsContent(reviewState())))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w320dp-h640dp-xxhdpi", fontScale = 1.6f)
    fun reviewPagesLargeTextSmallScreen() {
        shotSeries(listOf(
            "large-model-review" to modelContent(ModelPageState.Review(details, "cohere-transcribe-2.0-nano")),
            "large-words-review" to wordsContent(reviewState())))
    }

    private fun modelStates(dark: Boolean) {
        val model = imported()
        val states = listOf(
            "checking" to ModelPageState.Checking,
            "review" to ModelPageState.Review(details, "cohere-transcribe-2.0-nano"),
            "already" to ModelPageState.Already(details, "cohere-transcribe-2.0-nano", model),
            "copying" to ModelPageState.Copying("speech-model.gguf", 128_000_000, 341_000_000),
            "done" to ModelPageState.Done(model),
            "not-readable" to ModelPageState.Problem(ModelPageProblem.NotReadable),
            "wrong-architecture" to ModelPageState.Problem(ModelPageProblem.WrongArchitecture),
            "not-enough-storage" to ModelPageState.Problem(ModelPageProblem.Space, 349_000_000),
            "read-failed" to ModelPageState.Problem(ModelPageProblem.ReadFailed),
        )
        shotSeries(states.map { (name, state) -> "${if (dark) "dark" else "light"}-model-$name" to modelContent(state) })
    }

    private fun linkStates(dark: Boolean) {
        val states = listOf(
            "empty" to ModelLinkUiState.Empty,
            "downloading" to ModelLinkUiState.Downloading(118_000_000, 341_000_000),
            "private-drive" to ModelLinkUiState.PrivateFile,
            "mobile-data" to ModelLinkUiState.WaitingForWifi(341_000_000),
        )
        shotSeries(states.map { (name, state) -> "${if (dark) "dark" else "light"}-link-$name" to linkContent(state) })
    }

    private fun wordsStates(dark: Boolean) {
        val states = listOf(
            "loading" to null,
            "review-clash" to reviewState(),
            "added" to WordsModel.State.Added(merged()),
            "unsupported" to WordsModel.State.Refused("notHexWords"),
        )
        shotSeries(states.map { (name, state) -> "${if (dark) "dark" else "light"}-words-$name" to wordsContent(state) })
    }

    private fun modelContent(state: ModelPageState): @Composable () -> Unit = {
        ModelOpenSheet(state, addAndUse = {}, useExisting = {}, cancelCopy = {}, tryAgain = {}, close = {}, openSettings = {})
    }

    private fun wordsContent(state: WordsModel.State?): @Composable () -> Unit = {
        WordsSheetContent(state, vocabulary = true, replacements = true, turnOn = false, useTheirs = emptySet(),
            actions = actions, done = {})
    }

    private fun linkContent(state: ModelLinkUiState): @Composable () -> Unit = {
        Box(Modifier.fillMaxSize().background(colorResource(R.color.page)).padding(20.dp)) {
            ModelLinkSheet("https://drive.google.com/file/d/example/view", state,
                changeText = {}, paste = {}, download = {}, useMobileData = {}, cancel = {}, openInDrive = {})
        }
    }

    private val details = ModelSourceDetails("speech-model.gguf", 341_000_000)
    private fun imported() = ImportedModel("abc123", "speech-model.gguf", "cohere-transcribe-2.0-nano", 341_000_000,
        "abc123", "custom-abc123.gguf")

    private fun readFixture() = WordsRead.Read(1, false, "Hox", "0.3.11",
        listOf(WordsTerm("Cohere", listOf("co here")), WordsTerm("Anoma"), WordsTerm("Zoë")),
        listOf(WordsReplacement("hox", "Hox")), emptyList())

    private fun beforeFixture() = WordsLists(listOf("Existing term"), listOf(WordReplacement("hox", "Hex")))
    private fun reviewState() = WordsModel.State.Review(readFixture(), beforeFixture(), customVocabulary = true)
    private fun merged() = WordsMerge.phone(beforeFixture(), readFixture(), useTheirs = emptySet())
    private val actions = WordsSheetActions({}, {}, {}, { _, _ -> }, {}, {}, {})

    private fun shotSeries(pages: List<Pair<String, @Composable () -> Unit>>) {
        val output = shotDir() ?: return assumeTrue("HOX_SHOT_DIR is not set", false)
        val index = mutableIntStateOf(0)
        compose.setContent { HexTheme { pages[index.intValue].second() } }
        for ((at, page) in pages.withIndex()) {
            compose.runOnIdle { index.intValue = at }
            compose.waitForIdle()
            ShadowLooper.idleMainLooper()
            val view = compose.activity.window.decorView
            assertTrue("window was not laid out", view.width > 0 && view.height > 0)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            output.mkdirs()
            val file = File(output, "${page.first}.png")
            FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(file.name, file.length() > 4_000)
            assertTrue("${page.first} looks blank", distinctColors(bitmap) > 5)
        }
    }

    private fun shotDir(): File? = (System.getenv("HOX_SHOT_DIR") ?: System.getProperty("hox.shots"))?.let(::File)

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
