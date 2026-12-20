package com.oddbitlab.hox

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelLink
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

/** A tap that a running transfer refuses must be answered, not ignored in silence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SpeechModelsBusyTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        ModelImportJob.resetForTest()
        ShadowConnectivityManager.reset()
    }

    /** An active Wi-Fi that Android judges metered: a Wi-Fi-first download waits instead of opening a connection. */
    private fun meteredWifi() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val shadow = Shadows.shadowOf(cm)
        val network = ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI)
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        shadow.setNetworkCapabilities(network, ShadowNetworkCapabilities.newInstance())
    }

    @Test fun aTapOnDownloadMoxWhileAnotherTransferWaitsIsAnswered() {
        meteredWifi()
        val link = ModelLink("https://models.example.org/other.gguf", "https://models.example.org/other.gguf", drive = false)
        ModelImportJob.startLink(context, link)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle,
                    transcript = "", notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {},
                    startPage = "SpeechModels")
            }
        }
        compose.onNodeWithText("Download Mox").assertIsDisplayed()
        compose.onNodeWithText("Mox").performClick()
        compose.onNodeWithText("Another model is copying").assertIsDisplayed()
    }
}
