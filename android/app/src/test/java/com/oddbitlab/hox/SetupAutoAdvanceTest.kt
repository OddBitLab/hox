package com.oddbitlab.hox

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** The real activity: back from Android with the microphone allowed, setup shows it and goes on by itself, once. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SetupAutoAdvanceTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun shows(text: String) {
        compose.waitForIdle()
        ShadowLooper.idleMainLooper() // Android lays the new step out.
        compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun allowingTheMicrophoneGoesOnByItselfAndBackStays() {
        app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putInt("page", 1).putLong("noticeAcceptedVersionCode", 1L).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shows("Not allowed")
        controller.pause()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        controller.resume()
        // The step says so first, for a moment.
        shows("Allowed")
        compose.mainClock.advanceTimeBy(2_000)
        shows("Set up the Hox keyboard")
        // Back on it later it stays: nothing changed.
        controller.get().onBackPressedDispatcher.onBackPressed()
        shows("Let Hox hear you")
        controller.pause().resume()
        shows("Allowed")
        compose.mainClock.advanceTimeBy(2_000)
        shows("Let Hox hear you")
    }
}
