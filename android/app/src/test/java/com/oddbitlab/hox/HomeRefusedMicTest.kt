package com.oddbitlab.hox

import android.Manifest
import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.tinyBundledOverride
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Home's Dictate with a microphone refused for good says why before Android's app page opens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class HomeRefusedMicTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val hint = "Allow the microphone in Hox"

    @Before fun model() { tinyBundledOverride = true }
    @After fun clean() { tinyBundledOverride = null }

    private fun home(asked: Boolean): org.robolectric.android.controller.ActivityController<MainActivity> {
        app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit()
            .putInt("page", 3).putBoolean("asked", asked).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
        return controller
    }

    private fun dictate() {
        compose.onNodeWithTag("home-dictate-button").performClick()
        compose.waitForIdle()
    }

    @Test fun itSaysWhyAndOffersTheSettings() {
        val controller = home(asked = true)
        dictate()
        compose.onNodeWithText(hint).assertExists()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        compose.onNodeWithText("Settings").performClick()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(controller.get()).nextStartedActivity.action)
        // Allowed there: back on Home the hint is gone.
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        controller.pause().resume()
        compose.waitForIdle()
        compose.onAllNodesWithText(hint).assertCountEquals(0)
    }

    @Test fun aMicrophoneNeverAskedForIsStillAsked() {
        val controller = home(asked = false)
        dictate()
        compose.onAllNodesWithText(hint).assertCountEquals(0)
        assertEquals(listOf(Manifest.permission.RECORD_AUDIO),
            shadowOf(controller.get()).lastRequestedPermission.requestedPermissions.toList())
    }
}
