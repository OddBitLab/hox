package com.oddbitlab.hox

import android.content.Context
import android.view.Choreographer
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlin.coroutines.ContinuationInterceptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

/** Setup had seven steps and stores their names: what an older Hox saved still loads, and goes on at the right step. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SetupStoredStepsTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("setup", Context.MODE_PRIVATE)

    private fun save(done: Set<String> = emptySet(), skipped: Set<String> = emptySet(), awaiting: String? = null, page: Int = 1) =
        prefs.edit().putInt("page", page).putLong("noticeAcceptedVersionCode", 1L).putStringSet("doneSteps", done)
            .putStringSet("skippedSteps", skipped).putString("awaitingStep", awaiting).commit()

    private fun launch() = Robolectric.buildActivity(MainActivity::class.java).setup().get()
    private fun MainActivity.step() = ReflectionHelpers.callInstanceMethod<SetupStep>(this, "getSetupStep")
    private fun MainActivity.shown() = ReflectionHelpers.callInstanceMethod<Int>(this, "getPage")
    private fun MainActivity.leave(step: SetupStep, skipped: Boolean) = ReflectionHelpers.callInstanceMethod<Unit>(this, "advance",
        ClassParameter.from(SetupStep::class.java, step), ClassParameter.from(Boolean::class.java, skipped))

    @Test fun theOldNamesAreReadAsNothingAndTheOthersKept() {
        save(done = setOf("KeyboardLayout", "PhotosClipboard", "Try"), skipped = setOf("PhotosClipboard", "Mox"), awaiting = "KeyboardLayout")
        val store = SetupProgressStore(app)
        assertEquals(setOf(SetupStep.Try), store.manualDone)
        assertEquals(setOf(SetupStep.Mox), store.skipped)
        assertNull(store.awaitingStep)
    }

    @Test fun someoneOnTheOldLayoutStepGoesOnAtTheModels() {
        save(skipped = setOf("Microphone", "Keyboard"))
        assertEquals(SetupStep.Mox, launch().step())
    }

    @Test fun someoneOnTheOldPhotosStepGoesOnAtTheModels() {
        save(done = setOf("KeyboardLayout"), skipped = setOf("Microphone", "Keyboard"))
        assertEquals(SetupStep.Mox, launch().step())
    }

    @Test fun someonePastTheModelsGoesOnAtTheTry() {
        save(done = setOf("KeyboardLayout"), skipped = setOf("Microphone", "Keyboard", "PhotosClipboard", "Mox"))
        assertEquals(SetupStep.Try, launch().step())
    }

    @Test fun aFinishedSetupStaysFinished() {
        save(done = setOf("KeyboardLayout", "PhotosClipboard", "Try"), page = 3)
        assertEquals(3, launch().shown())
    }

    @Test fun theTwoStepsOfAnEvenOlderHoxStillCountAsTheKeyboardStep() {
        save(skipped = setOf("EnableKeyboard", "ChooseKeyboard"))
        assertEquals(setOf(SetupStep.Keyboard), SetupProgressStore(app).skipped)
    }

    /** Compose's main-thread dispatcher lives as long as the test sandbox. An earlier class can leave it waiting for a
     * post that Robolectric's looper reset dropped, and then nothing is ever composed again. Its turn is run by hand. */
    private fun freeComposeDispatcher() {
        val ui = AndroidUiDispatcher.Main[ContinuationInterceptor]!!
        fun field(name: String) = ui.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(ui)
        val turn = field("dispatchCallback")
        (turn as Choreographer.FrameCallback).doFrame(System.nanoTime())
        (turn as Runnable).run()
    }

    @Test fun skippingGoesThroughTheFiveStepsInOrderToHome() {
        freeComposeDispatcher()
        val hox = launch()
        assertEquals(SetupStep.Welcome, hox.step())
        prefs.edit().putLong("noticeAcceptedVersionCode", 1L).commit()
        hox.leave(SetupStep.Welcome, skipped = false)
        assertEquals(SetupStep.Microphone, hox.step())
        hox.leave(SetupStep.Microphone, skipped = true)
        assertEquals(SetupStep.Keyboard, hox.step())
        hox.leave(SetupStep.Keyboard, skipped = true)
        assertEquals(SetupStep.Mox, hox.step())
        hox.leave(SetupStep.Mox, skipped = true)
        assertEquals(SetupStep.Try, hox.step())
        ShadowLooper.idleMainLooper() // The screen is drawn again, and with it whether Back is setup's.
        hox.onBackPressedDispatcher.onBackPressed()
        assertEquals(SetupStep.Mox, hox.step())
        hox.leave(SetupStep.Mox, skipped = true)
        hox.leave(SetupStep.Try, skipped = false)
        assertEquals(3, hox.shown())
        assertEquals(setOf("Try"), prefs.getStringSet("doneSteps", null))
    }
}
