package com.oddbitlab.hox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.KeyboardView
import com.oddbitlab.hox.speech.ActiveSpeechModel
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechModelKind
import com.oddbitlab.hox.speech.SpeechModelsPage
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.UpdateCenter
import com.oddbitlab.hox.update.UpdateCenter.AppTransfer
import com.oddbitlab.hox.updates.UpdatesShared
import java.io.File
import java.io.FileOutputStream
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** Everything seen around an app update, drawn by the real screens at the page's full height. HOX_UPDATE_SHOTS
 * chooses the folder and HOX_UPDATE_SHOT_PREFIX the first word of the file names. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun setUp() = UpdateCenter.resetForTest()
    @After fun tearDown() = UpdateCenter.resetForTest()

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi")
    fun dark() {
        main("dark")
        states("dark")
        modelRows("dark")
        strip("dark")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
    fun light() = main("light")

    @Test
    @Config(sdk = [34], qualifiers = "fr-rFR-w412dp-h892dp-night-xxhdpi")
    fun french() = cards("fr-dark")

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h892dp-night-xxhdpi", fontScale = 1.5f)
    fun largeText() = cards("dark-1.5")

    private fun main(suffix: String) {
        cards(suffix)
        home("whats-new-$suffix", updated = false, startPage = "WhatsNew")
    }

    private fun cards(suffix: String) {
        UpdateCenter.setStateForTest(UpdateFixtures.offer())
        home("home-update-$suffix", updated = false)
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot())
        home("home-updated-$suffix", updated = true)
    }

    private fun states(suffix: String) {
        for ((name, transfer) in listOf(
            "downloading" to AppTransfer.Downloading(12_000_000, UpdateFixtures.SIZE),
            "ready" to AppTransfer.Ready("hox-999050.apk"),
            "failed" to AppTransfer.Failed,
            "no-space" to AppTransfer.NoSpace)) {
            UpdateCenter.setStateForTest(UpdateFixtures.offer(transfer))
            home("home-$name-$suffix", updated = false)
        }
        UpdateCenter.setStateForTest(UpdateFixtures.offer())
        home("about-help-$suffix", updated = false, startPage = "AboutHelp")
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot())
    }

    private fun home(name: String, updated: Boolean, startPage: String? = null) {
        val activity = compose.activity
        val code = activity.packageManager.getPackageInfo(activity.packageName, 0).longVersionCode
        activity.getSharedPreferences("whatsNew", Context.MODE_PRIVATE).edit().clear().commit()
        WhatsNewStore(activity).noteCurrent(if (updated) code - 1 else code)
        shot(name) {
            HexSettings(
                setup = Setup(mic = true, enabled = true, chosen = true),
                speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                model = ModelStore.State.Ready, download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = startPage)
        }
    }

    private fun modelRows(suffix: String) {
        for ((name, job) in listOf(
            "offered" to ModelUpdateJob.State.Idle,
            "downloading" to ModelUpdateJob.State.Downloading(118_000_000, 253_000_000),
            "waiting" to ModelUpdateJob.State.WaitingForWifi,
            "failed" to ModelUpdateJob.State.Failed)) {
            shot("model-$name-$suffix") {
                Box(Modifier.fillMaxSize().background(colorResource(R.color.page))) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        SpeechModelsPage(emptyList(), ActiveSpeechModel(SpeechModelKind.WhisperSmall, null), ModelStore.State.Ready,
                            false, ModelImportJob.State.Idle, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {},
                            modelUpdate = UpdateFixtures.modelOffer, modelUpdateJob = job)
                    }
                }
            }
        }
    }

    private fun strip(suffix: String) {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val view = ime.onCreateInputView() as KeyboardView
            UpdateCenter.setStateForTest(UpdateFixtures.offer())
            UpdatesShared.keyboardShown(ime, secure = false) { view.notice(it) }
            ShadowLooper.idleMainLooper()
            val metrics = compose.activity.resources.displayMetrics
            view.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.AT_MOST))
            view.layout(0, 0, metrics.widthPixels, view.measuredHeight)
            val bitmap = Bitmap.createBitmap(metrics.widthPixels, view.measuredHeight, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            save("keyboard-strip-$suffix", bitmap)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.activity.setContent { HexTheme { key(name) { content() } } }
        compose.waitForIdle()
        ShadowLooper.idleMainLooper()
        save(name, fullHeight())
    }

    /** The whole page: measured far taller than the screen, drawn, and cut below its last drawn row. */
    private fun fullHeight(): Bitmap {
        val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
        val view = content.getChildAt(0)
        val width = content.width
        assertTrue("window was not laid out", width > 0)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(30_000, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, view.measuredHeight)
        val full = Bitmap.createBitmap(width, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(full))
        val background = full.getPixel(0, 0)
        var last = full.height - 1
        while (last > 0 && (0 until width step 7).all { full.getPixel(it, last) == background }) last--
        val screen = compose.activity.resources.displayMetrics.heightPixels
        return Bitmap.createBitmap(full, 0, 0, width, maxOf(last + 72, screen).coerceAtMost(full.height))
    }

    private fun save(name: String, bitmap: Bitmap) {
        val output = System.getenv("HOX_UPDATE_SHOTS")?.let(::File) ?: File("build/outputs/update-screenshots")
        output.mkdirs()
        val file = File(output, (System.getenv("HOX_UPDATE_SHOT_PREFIX") ?: "after") + "-$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.name, file.length() > 4_000)
    }
}
