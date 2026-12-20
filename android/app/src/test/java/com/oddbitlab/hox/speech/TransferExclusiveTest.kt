package com.oddbitlab.hox.speech

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import com.oddbitlab.hox.update.EngineSpec
import com.oddbitlab.hox.update.ModelUpdate
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.ModelVariant
import com.oddbitlab.hox.update.UpdateCenter
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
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

/** One model transfer at a time, whichever channel started it: the update download, the link or file import and
 * the built-in downloads exclude each other, so two space prechecks cannot both pass on a nearly-full phone and
 * two writers cannot append to the same part file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransferExclusiveTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val link = ModelLink("https://models.example.org/speech.gguf", "https://models.example.org/speech.gguf", drive = false)

    @After fun clean() {
        ModelImportJob.resetForTest()
        ModelUpdateJob.resetForTest()
        ModelStore.small.delete(context)
        ShadowConnectivityManager.reset()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    /** A response whose body parks on [gate] until the test opens it, then serves [bytes]. */
    private class GateHttp(private val gate: CountDownLatch, private val bytes: ByteArray) : LinkHttp {
        override fun open(url: String, rangeStart: Long): LinkHttpResponse = object : LinkHttpResponse {
            override val code = 200
            override val location: String? = null
            override val contentType: String? = "application/octet-stream"
            override val contentLength: Long? = bytes.size.toLong()
            override val contentRange: String? = null
            override val contentDisposition: String? = null
            override val body: InputStream = object : InputStream() {
                private var pos = 0
                override fun read(): Int {
                    gate.await(5, TimeUnit.SECONDS)
                    return if (pos < bytes.size) bytes[pos++].toInt() and 0xFF else -1
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    gate.await(5, TimeUnit.SECONDS)
                    if (pos >= bytes.size) return -1
                    val n = minOf(length, bytes.size - pos)
                    System.arraycopy(bytes, pos, buffer, offset, n)
                    pos += n
                    return n
                }
            }
            override fun close() {}
        }
    }

    private fun offer() = UpdateCenter.ModelOffer(
        ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1", emptyList(), emptyList(), emptyList()),
        ModelVariant("mox-nano", listOf("android"), 1, "https://127.0.0.1/model.gguf", 1_000, "0".repeat(64)))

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

    private fun awaitImportTerminal() {
        val deadline = System.currentTimeMillis() + 5_000
        while (ModelImportJob.isActive && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }

    @Test fun aBuiltInDownloadIsRefusedWhileAnImportIsActive() {
        activeNetwork(unmetered = false)   // metered: a built-in download would park on Wi-Fi, never connect
        val gate = CountDownLatch(1)
        ModelImportJob.startLink(context, link, GateHttp(gate, gguf("cohere_v2", "nano")))
        assertTrue(ModelImportJob.isActive)
        ModelStore.small.download(context)
        assertEquals("a second channel must be refused while an import is active",
            ModelStore.State.Available, ModelStore.small.state.value)
        ModelImportJob.cancel()
        gate.countDown()
        awaitImportTerminal()
    }

    @Test fun anUpdateStartIsRefusedWhileAnImportRuns() {
        activeNetwork(unmetered = true)
        val gate = CountDownLatch(1)
        ModelImportJob.startLink(context, link, GateHttp(gate, gguf("cohere_v2", "nano")))
        assertTrue(ModelImportJob.isActive)
        ModelUpdateJob.start(context, offer())
        assertEquals("an update must not start while an import runs",
            ModelUpdateJob.State.Idle, ModelUpdateJob.state.value)
        ModelImportJob.cancel()
        gate.countDown()
        awaitImportTerminal()
    }

    @Test fun anImportIsRefusedWhileTheUpdateDownloadRuns() {
        activeNetwork(unmetered = true)
        val gate = CountDownLatch(1)
        ModelUpdateJob.start(context, offer(), GateHttp(gate, gguf("cohere_v2", "nano")))
        assertTrue(ModelUpdateJob.state.value is ModelUpdateJob.State.Downloading)
        assertNull("a link import must be refused while the update downloads",
            ModelImportJob.startLink(context, link, GateHttp(CountDownLatch(1), gguf("cohere_v2", "nano"))))
        assertNull("a file import must be refused too",
            ModelImportJob.startFile(context, android.net.Uri.parse("content://test/model.gguf"),
                ModelSourceDetails("model.gguf", 100)))
        gate.countDown()
        val deadline = System.currentTimeMillis() + 5_000
        while (ModelUpdateJob.isActive && System.currentTimeMillis() < deadline) Thread.sleep(20)
    }
}