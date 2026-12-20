package com.oddbitlab.hox.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import com.oddbitlab.hox.speech.LinkHttp
import com.oddbitlab.hox.speech.LinkHttpResponse
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

/** The Mox update download obeys the same Wi-Fi-first rule as every other model download: on a network that
 * charges for data it waits to be asked instead of billing the data plan silently. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelUpdateJobTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        ModelUpdateJob.resetForTest()
        ShadowConnectivityManager.reset()
    }

    /** Fails every open at once, so a started download ends Failed without touching a real network. */
    private object FailingHttp : LinkHttp {
        override fun open(url: String, rangeStart: Long): LinkHttpResponse = throw IOException("no network in tests")
    }

    private fun offer() = UpdateCenter.ModelOffer(
        ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1", emptyList(), emptyList(), emptyList()),
        ModelVariant("mox-nano", listOf("android"), 1, "https://oddbitlab.com/model.gguf", 1_000, "0".repeat(64)))

    /** The active network, metered or not: what unmeteredNetwork(context) answers. */
    private fun activeNetwork(unmetered: Boolean): Network {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val shadow = Shadows.shadowOf(cm)
        val network = ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI)
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (unmetered) Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadow.setNetworkCapabilities(network, caps)
        return network
    }

    private fun awaitTerminal() {
        val deadline = System.currentTimeMillis() + 5_000
        while (ModelUpdateJob.state.value is ModelUpdateJob.State.Downloading && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
    }

    @Test fun aStartOnAMeteredNetworkWaitsInsteadOfDownloading() {
        activeNetwork(unmetered = false)
        ModelUpdateJob.start(context, offer(), FailingHttp)
        assertFalse("on a network that charges for data the update must not start downloading: ${ModelUpdateJob.state.value}",
            ModelUpdateJob.state.value is ModelUpdateJob.State.Downloading)
        assertEquals(ModelUpdateJob.State.WaitingForWifi, ModelUpdateJob.state.value)
        assertFalse("nothing is running while it waits", ModelUpdateJob.isActive)
    }

    @Test fun theWaitingRowStartsOnThePersonsMobileDataChoice() {
        activeNetwork(unmetered = false)
        ModelUpdateJob.start(context, offer(), FailingHttp)
        assertEquals(ModelUpdateJob.State.WaitingForWifi, ModelUpdateJob.state.value)
        ModelUpdateJob.useMobileData(context)
        assertTrue(ModelUpdateJob.state.value is ModelUpdateJob.State.Downloading)
        awaitTerminal()
        assertEquals("the download ran and failed on the fake network", ModelUpdateJob.State.Failed, ModelUpdateJob.state.value)
    }

    @Test fun aStartOnUnmeteredWifiDownloadsAtOnce() {
        activeNetwork(unmetered = true)
        ModelUpdateJob.start(context, offer(), FailingHttp)
        assertTrue(ModelUpdateJob.state.value is ModelUpdateJob.State.Downloading)
        awaitTerminal()
        assertEquals(ModelUpdateJob.State.Failed, ModelUpdateJob.state.value)
    }

    @Test fun aWaitingUpdateCanBeCancelled() {
        activeNetwork(unmetered = false)
        ModelUpdateJob.start(context, offer(), FailingHttp)
        assertEquals(ModelUpdateJob.State.WaitingForWifi, ModelUpdateJob.state.value)
        ModelUpdateJob.cancel()
        assertEquals(ModelUpdateJob.State.Cancelled, ModelUpdateJob.state.value)
        assertFalse(ModelUpdateJob.isActive)
    }
}