package com.oddbitlab.hox.speech

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowSystemClock

/** A Wi-Fi-first link download waits on a metered network and starts by itself when an unmetered one arrives,
 * the same behaviour ModelStore's built-in downloads have had all along. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelImportJobWifiTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val url = "https://models.example.org/speech.gguf"
    private val link = ModelLink(url, url, drive = false)

    @After fun clean() {
        ModelImportJob.resetForTest()
        ShadowConnectivityManager.reset()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    private class FakeResponse(
        override val code: Int,
        private val bytes: ByteArray = ByteArray(0),
        override val contentLength: Long? = bytes.size.toLong(),
    ) : LinkHttpResponse {
        override val location: String? = null
        override val contentType: String? = "application/octet-stream"
        override val contentRange: String? = null
        override val contentDisposition: String? = null
        override val body: InputStream = ByteArrayInputStream(bytes)
        override fun close() {}
    }

    private class FakeHttp : LinkHttp {
        val queued = mutableListOf<LinkHttpResponse>()
        override fun open(url: String, rangeStart: Long): LinkHttpResponse =
            queued.removeFirstOrNull() ?: throw IOException("no fake response")
    }

    private fun modelBytes() = gguf("cohere_v2", "cohere-transcribe-2.0-nano") + ByteArray(1024)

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

    private fun awaitTerminal(): ModelImportJob.State {
        val deadline = System.currentTimeMillis() + 5_000
        var state = ModelImportJob.state.value
        while (state is ModelImportJob.State.Copying && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            state = ModelImportJob.state.value
        }
        return state
    }

    private fun callbacks() = Shadows.shadowOf(context.getSystemService(ConnectivityManager::class.java)).networkCallbacks

    @Test fun leavingTheLastScreenGivesTheWifiWatchBackAndComingBackTakesItAgain() {
        val network = activeNetwork(unmetered = false)
        val http = FakeHttp()
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.screenStarted(context)
        ModelImportJob.startLink(context, link, http)
        ModelImportJob.screenStarted(context)
        ModelImportJob.screenStopped()
        assertEquals("another screen is still in front", 1, callbacks().size)
        ModelImportJob.screenStopped()
        assertEquals("nobody is looking: the callback is given back", 0, callbacks().size)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        ModelImportJob.screenStarted(context)
        assertEquals("back on mobile data, the wait watches again", 1, callbacks().size)
        val caps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        callbacks().first().onCapabilitiesChanged(network, caps)
        val state = awaitTerminal()
        assertTrue("Wi-Fi arriving in front still starts it: $state", state is ModelImportJob.State.Done)
    }

    @Test fun aBackgroundedDownloadThatGoesBackToWaitingRegistersNothing() {
        activeNetwork(unmetered = true)
        ModelImportJob.startLink(context, link, FakeHttp())
        assertTrue(awaitTerminal() is ModelImportJob.State.WaitingForWifi)
        assertEquals(0, callbacks().size)
    }

    @Test fun aWaitingDownloadStartsItselfWhenUnmeteredWifiArrivesWithAScreenInFront() {
        val network = activeNetwork(unmetered = false)
        val http = FakeHttp()
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.startLink(context, link, http)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        assertEquals("the wait registers one network callback", 1, Shadows.shadowOf(cm).networkCallbacks.size)
        // A Hox screen in front, still on the metered network: nothing starts yet.
        ModelImportJob.screenStarted(context)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        // Wi-Fi arrives: the registered callback itself starts the download.
        val caps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        Shadows.shadowOf(cm).networkCallbacks.first().onCapabilitiesChanged(network, caps)
        val state = awaitTerminal()
        assertTrue("the download ran to its end: $state", state is ModelImportJob.State.Done)
        assertEquals("the wait's callback is unregistered once the download runs",
            0, Shadows.shadowOf(cm).networkCallbacks.size)
    }

    @Test fun aWaitingDownloadStartsWhenAScreenComesToFrontOnUnmeteredWifi() {
        activeNetwork(unmetered = false)
        val http = FakeHttp()
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.startLink(context, link, http)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        // Wi-Fi arrived while no Hox screen was in front: nothing may start yet.
        activeNetwork(unmetered = true)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
        // The person comes back to Hox: the screen coming to the front checks the network again and starts it.
        ModelImportJob.screenStarted(context)
        val state = awaitTerminal()
        assertTrue("the download ran to its end: $state", state is ModelImportJob.State.Done)
    }

    @Test fun theWifiWatchIsUnregisteredWhenTheWaitEnds() {
        activeNetwork(unmetered = false)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val shadow = Shadows.shadowOf(cm)
        ModelImportJob.startLink(context, link, FakeHttp())
        assertEquals(1, shadow.networkCallbacks.size)
        ModelImportJob.cancel()
        assertEquals("a cancel unregisters it", 0, shadow.networkCallbacks.size)
        ModelImportJob.startLink(context, link, FakeHttp())
        assertEquals(1, shadow.networkCallbacks.size)
        ModelImportJob.useMobileData(context)
        assertEquals("use mobile data ends the wait", 0, shadow.networkCallbacks.size)
        awaitTerminal()
    }

    @Test fun aConnectionFailureWithNoScreenInFrontWaitsAgainInsteadOfFailing() {
        activeNetwork(unmetered = true)
        val http = FakeHttp() // no queued response: open throws IOException, which maps to Connection
        ModelImportJob.startLink(context, link, http)
        val failed = awaitTerminal()
        assertTrue("backgrounded, the connection failure waits again: $failed",
            failed is ModelImportJob.State.WaitingForWifi)
        // Back in front on the same Wi-Fi, with the server answering now: the download runs.
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.screenStarted(context)
        val state = awaitTerminal()
        assertTrue("the restarted download ran to its end: $state", state is ModelImportJob.State.Done)
    }

    @Test fun aDownloadStartedFromAScreenKnowsThatScreenIsInFront() {
        activeNetwork(unmetered = true)
        val screen = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        ModelImportJob.startLink(context, link, FakeHttp())
        val state = awaitTerminal()
        assertTrue("a lost connection in front of the person is a failure with Retry, not an endless wait: $state",
            state is ModelImportJob.State.Failed)
        screen.pause().stop().destroy()
    }

    @Test fun aConnectionFailureWithAScreenInFrontOnWifiShowsTheFailure() {
        activeNetwork(unmetered = true)
        ModelImportJob.screenStarted(context)
        ModelImportJob.startLink(context, link, FakeHttp())
        val state = awaitTerminal()
        assertTrue("in front on Wi-Fi the failure is shown, not retried forever: $state",
            state is ModelImportJob.State.Failed &&
                (state as ModelImportJob.State.Failed).problem == ModelJobProblem.Connection)
    }

    /** A screen in front on mobile data, the person taps Use mobile data, and the connection drops. */
    private fun dropAfterChoosingMobileData(http: FakeHttp) {
        activeNetwork(unmetered = false)
        ModelImportJob.screenStarted(context)
        ModelImportJob.startLink(context, link, http)
        ModelImportJob.useMobileData(context)
        val state = awaitTerminal()
        assertTrue("the drop is a failure with Retry, not another wait: $state",
            state is ModelImportJob.State.Failed && state.problem == ModelJobProblem.Connection)
    }

    @Test fun aRetryRightAfterADropStaysOnMobileData() {
        val http = FakeHttp()
        dropAfterChoosingMobileData(http)
        dropAgain(http)
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.startLink(context, link, http)
        val state = awaitTerminal()
        assertTrue("$state", state is ModelImportJob.State.Done)
    }

    private fun dropAgain(http: FakeHttp) {
        ModelImportJob.startLink(context, link, http)
        assertTrue(awaitTerminal() is ModelImportJob.State.Failed)
    }

    @Test fun aRetryLongAfterADropWaitsForWifi() {
        val http = FakeHttp()
        dropAfterChoosingMobileData(http)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
        ModelImportJob.startLink(context, link, http)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
    }

    @Test fun anotherDownloadAfterADropWaitsForWifi() {
        val http = FakeHttp()
        dropAfterChoosingMobileData(http)
        val other = "https://models.example.org/other.gguf"
        ModelImportJob.startLink(context, ModelLink(other, other, drive = false), http)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
    }

    @Test fun aCancelEndsTheMobileDataChoice() {
        activeNetwork(unmetered = false)
        ModelImportJob.startLink(context, link, FakeHttp())
        ModelImportJob.useMobileData(context) // no screen in front, so the drop waits with the choice still held
        assertTrue(awaitTerminal() is ModelImportJob.State.WaitingForWifi)
        ModelImportJob.cancel()
        ModelImportJob.screenStarted(context)
        ModelImportJob.startLink(context, link, FakeHttp())
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
    }

    @Test fun aDropInTheBackgroundResumesOnMobileDataOnlyForAWhile() {
        activeNetwork(unmetered = false)
        val http = FakeHttp()
        ModelImportJob.startLink(context, link, http)
        ModelImportJob.useMobileData(context) // no screen in front, so the drop waits
        assertTrue(awaitTerminal() is ModelImportJob.State.WaitingForWifi)
        http.queued += FakeResponse(200, modelBytes())
        ModelImportJob.screenStarted(context)
        val state = awaitTerminal()
        assertTrue("$state", state is ModelImportJob.State.Done)
    }

    @Test fun aLongBackgroundWaitAfterADropNeedsWifiAgain() {
        activeNetwork(unmetered = false)
        ModelImportJob.startLink(context, link, FakeHttp())
        ModelImportJob.useMobileData(context)
        assertTrue(awaitTerminal() is ModelImportJob.State.WaitingForWifi)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
        ModelImportJob.screenStarted(context)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi)
    }

    /** A download whose first read hangs, as on a stalled connection, until [end] says how it ends. */
    private class Stalled(private val bytes: ByteArray) : LinkHttpResponse {
        val reading = CountDownLatch(1)
        private val release = CountDownLatch(1)
        private var fails = false
        fun end(failing: Boolean) { fails = failing; release.countDown() }
        override val code = 200
        override val location: String? = null
        override val contentType: String? = "application/octet-stream"
        override val contentLength: Long? = bytes.size.toLong()
        override val contentRange: String? = null
        override val contentDisposition: String? = null
        private val data = ByteArrayInputStream(bytes)
        override val body: InputStream = object : InputStream() {
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reading.countDown()
                release.await()
                if (fails) throw IOException("read timed out")
                return data.read(b, off, len)
            }
        }
        override fun close() {}
    }

    private fun cancelWhileStalled(stalled: Stalled, failing: Boolean) {
        activeNetwork(unmetered = true)
        ModelImportJob.screenStarted(context)
        ModelImportJob.startLink(context, link, FakeHttp().also { it.queued += stalled })
        assertTrue(stalled.reading.await(5, TimeUnit.SECONDS))
        ModelImportJob.cancel()
        assertTrue("shown at once", ModelImportJob.state.value is ModelImportJob.State.Cancelled)
        assertNull("no second writer while the first still holds the part",
            ModelImportJob.startLink(context, link, FakeHttp()))
        stalled.end(failing)
        val deadline = System.currentTimeMillis() + 5_000
        while (ModelImportJob.isActive && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertFalse(ModelImportJob.isActive)
        assertTrue("${ModelImportJob.state.value}", ModelImportJob.state.value is ModelImportJob.State.Cancelled)
    }

    @Test fun cancellingAStalledDownloadShowsAtOnceAndItsTimeoutIsNoError() {
        cancelWhileStalled(Stalled(modelBytes()), failing = true)
    }

    @Test fun bytesArrivingAfterACancelInstallNothing() {
        cancelWhileStalled(Stalled(modelBytes()), failing = false)
        assertTrue(CustomModels.list(context).isEmpty())
    }
}
