package com.oddbitlab.hox.speech

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.File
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
import com.oddbitlab.hox.R
import com.oddbitlab.hox.keyboard.keyboardIdleHint

/** The download finishes while the person is already in a text field: the next dictation sees the model without
 * restarting the keyboard. The keyboard and the app are one process, and every dictation re-reads the model choice
 * and the model files, so nothing cached may keep saying "no model" once the file lands. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelArrivesMidFieldTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val url = "https://models.example.org/mox.gguf"
    private val link = ModelLink(url, url, drive = false)

    @After fun clean() {
        ModelImportJob.resetForTest()
        ShadowConnectivityManager.reset()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
        File(context.noBackupFilesDir, ModelStore.small.fileName).delete()
    }

    private class FakeResponse(override val code: Int, private val bytes: ByteArray) : LinkHttpResponse {
        override val location: String? = null
        override val contentType: String? = "application/octet-stream"
        override val contentLength: Long? = bytes.size.toLong()
        override val contentRange: String? = null
        override val contentDisposition: String? = null
        override val body: InputStream = ByteArrayInputStream(bytes)
        override fun close() {}
    }

    private class FakeHttp(private val bytes: ByteArray) : LinkHttp {
        override fun open(url: String, rangeStart: Long): LinkHttpResponse =
            if (rangeStart == 0L) FakeResponse(200, bytes) else throw IOException("no resume in the fake")
    }

    private fun modelBytes() = gguf("cohere_v2", "cohere-transcribe-2.0-nano") + ByteArray(1024)

    /** An active Wi-Fi that Android judges unmetered, so a Wi-Fi-first download starts at once. Robolectric's default
     * network is a metered mobile one, which would make the download wait for Wi-Fi instead. */
    private fun unmeteredWifi() {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val shadow = Shadows.shadowOf(cm)
        val network = ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI)
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        val caps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadow.setNetworkCapabilities(network, caps)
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

    @Test fun aFinishedMoxDownloadIsSeenByTheNextDictationInTheSameProcess() {
        unmeteredWifi()
        // Before, in the field: nothing can dictate, and the keyboard's note says so.
        assertNull(CustomModels.selected(context))
        assertEquals(false, canDictateNow(customReady = false, fastEnglish = false, englishReady = false,
            smallReady = ModelStore.small.installed(context) != null, tinyBundled = false))
        assertEquals(R.string.keyboard_hint_no_model,
            keyboardIdleHint(secure = false, micGranted = true, canDictate = false, compactShown = false))
        // The download finishes: the job's own worker installs and selects the model, in this same process.
        ModelImportJob.startLink(context, link, FakeHttp(modelBytes()))
        val finished = awaitTerminal()
        assertTrue("the download ran to its end: $finished", finished is ModelImportJob.State.Done)
        // The next dictation reads the choice and the file fresh: no restart of the keyboard or of anything else.
        val selected = CustomModels.selected(context)
        assertTrue("the finished model is selected", selected != null)
        assertTrue("and its file is there", selected!!.file(context).isFile)
        assertEquals(true, canDictateNow(customReady = true, fastEnglish = false, englishReady = false,
            smallReady = false, tinyBundled = false))
        assertEquals(R.string.keyboard_hint_hold,
            keyboardIdleHint(secure = false, micGranted = true, canDictate = true, compactShown = false))
    }

    @Test fun aFinishedWhisperSmallDownloadIsSeenByTheNextDictationInTheSameProcess() {
        assertNull(ModelStore.small.installed(context))
        assertEquals(false, canDictateNow(customReady = false, fastEnglish = false, englishReady = false,
            smallReady = false, tinyBundled = false))
        // The store's file lands under its pinned name, at exactly the pinned size (the downloader's atomic move).
        val file = File(context.noBackupFilesDir, ModelStore.small.fileName)
        RandomAccessFile(file, "rw").setLength(WHISPER_SMALL_SIZE)
        assertTrue(ModelStore.small.installed(context) != null)
        assertEquals(true, canDictateNow(customReady = false, fastEnglish = false, englishReady = false,
            smallReady = true, tinyBundled = false))
        assertEquals(R.string.keyboard_hint_hold,
            keyboardIdleHint(secure = false, micGranted = true, canDictate = true, compactShown = false))
    }

    private companion object {
        /** Whisper small's pinned size in ModelStore.small; the sparse file above must match it exactly. */
        const val WHISPER_SMALL_SIZE = 190_085_487L
    }
}
