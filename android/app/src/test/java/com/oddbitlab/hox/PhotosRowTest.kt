package com.oddbitlab.hox

import android.Manifest
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Settings › Clipboard's gallery-access row re-reads the photos permission when Hox returns from
 * Android's own settings, not only after the in-app dialog. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class PhotosRowTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun openClipboardPage() {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                    startPage = MainActivity.PAGE_CLIPBOARD,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun theRowRefreshesWhenHoxReturnsFromAndroidSettings() {
        openClipboardPage()
        compose.onNodeWithText("Not granted").assertExists()
        // The person grants the permission in Android's own settings and comes back.
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("Granted").assertExists()
        compose.onAllNodesWithText("Not granted").assertCountEquals(0)
    }

    @Test fun theRowRefreshesWhenThePermissionIsRevoked() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        openClipboardPage()
        compose.onNodeWithText("Granted").assertExists()
        // Revoked in Android's settings while Hox was in the back stack.
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("Not granted").assertExists()
        compose.onAllNodesWithText("Granted").assertCountEquals(0)
    }
}
