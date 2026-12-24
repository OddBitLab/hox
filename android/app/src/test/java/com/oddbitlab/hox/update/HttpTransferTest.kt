package com.oddbitlab.hox.update

import android.content.Context
import android.app.Activity
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.LinkHttp
import com.oddbitlab.hox.speech.LinkHttpResponse
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelLink
import com.oddbitlab.hox.speech.ModelSourceDetails
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.TypeFiles
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.gguf
import com.oddbitlab.hox.typing.TypingPreferences
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import java.net.URLStreamHandlerFactory
import java.security.MessageDigest
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The transfer loops of ModelStore.download (speech/ModelStore.kt) and UpdateNetwork (update/UpdateNetwork.kt) against
 * an in-process fake HTTPS source: resume and partial files, SHA-256 and size mismatches, cancel, and redirect
 * handling. MockWebServer is not a test dependency, and both classes open HttpsURLConnections themselves with pinned
 * hosts, so the fake is a JVM-wide URLStreamHandlerFactory serving scripted replies per URL. The factory can only be
 * installed once per JVM and stays installed, so all fake-HTTP tests live in this one class (one Robolectric sandbox);
 * it answers only "https" and only URLs with a scripted reply, and every other protocol keeps its built-in handler.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HttpTransferTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val dir get() = context.noBackupFilesDir
    private val targetDir get() = File(context.cacheDir, "http-transfer-test").apply { mkdirs() }

    @Before fun setUp() {
        FakeHttp.install()
        FakeHttp.reset()
    }

    @After fun tearDown() {
        FakeHttp.reset()
        targetDir.deleteRecursively()
    }

    // ---------------------------------------------------------------- the fake

    private object FakeHttp {
        class Reply(val code: Int, val headers: Map<String, String> = emptyMap(), val body: ByteArray = ByteArray(0),
                    val chunkSize: Int = 0, val gate: String? = null,
                    /** Bytes to serve before the stream fails with an IOException (a dropped connection); -1: never. */
                    val failAfter: Int = -1)
        data class Request(val url: String, val range: String?)

        private val lock = Any()
        private val replies = HashMap<String, ArrayDeque<Reply>>()
        private val seen = ArrayList<Request>()
        private val gates = HashMap<String, CountDownLatch>()
        private val closed = HashMap<String, CountDownLatch>()
        private var installed = false

        fun install() {
            if (installed) return
            try {
                URL.setURLStreamHandlerFactory(FakeFactory)
                installed = true
            } catch (t: Throwable) {
                throw IllegalStateException("the JVM-wide URL factory was already installed by something else", t)
            }
        }

        fun reply(url: String, reply: Reply) = synchronized(lock) { replies.getOrPut(url) { ArrayDeque() }.addLast(reply) }
        fun take(url: String): Reply? = synchronized(lock) { replies[url]?.removeFirstOrNull() }
        fun record(url: String, range: String?) = synchronized(lock) { seen += Request(url, range) }
        fun requests(): List<Request> = synchronized(lock) { seen.toList() }
        fun gate(name: String): CountDownLatch = synchronized(lock) { gates.getOrPut(name) { CountDownLatch(1) } }
        fun streamClosed(name: String): CountDownLatch = synchronized(lock) { closed.getOrPut(name) { CountDownLatch(1) } }
        fun reset() = synchronized(lock) { replies.clear(); seen.clear(); gates.clear(); closed.clear() }
    }

    private object FakeFactory : URLStreamHandlerFactory {
        override fun createURLStreamHandler(protocol: String): URLStreamHandler? =
            if (protocol == "https") FakeHandler() else null
    }

    private class FakeHandler : URLStreamHandler() {
        override fun openConnection(url: URL): URLConnection {
            val reply = FakeHttp.take(url.toString())
                ?: throw IOException("no fake reply scripted for $url")
            return FakeConnection(url, reply)
        }
        override fun openConnection(url: URL, proxy: Proxy): URLConnection = openConnection(url)
    }

    private class FakeConnection(url: URL, private val reply: FakeHttp.Reply) : HttpsURLConnection(url) {
        private val requestHeaders = LinkedHashMap<String, String>()
        private var recorded = false

        override fun connect() { connected = true }
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getCipherSuite(): String? = null
        override fun getLocalCertificates(): Array<Certificate>? = null
        override fun getServerCertificates(): Array<Certificate>? = null

        override fun setRequestProperty(key: String, value: String) { requestHeaders[key] = value }
        override fun getRequestProperty(key: String): String? = requestHeaders[key]

        override fun getResponseCode(): Int {
            if (!recorded) { recorded = true; FakeHttp.record(url.toString(), requestHeaders["Range"]) }
            return reply.code
        }

        override fun getHeaderField(name: String): String? = reply.headers[name]

        override fun getInputStream(): InputStream {
            if (reply.gate == null && reply.failAfter < 0) return ByteArrayInputStream(reply.body)
            if (reply.gate == null) {
                // A stream that fails after [failAfter] bytes, served in small chunks so the failure lands mid-transfer.
                return object : InputStream() {
                    private var pos = 0
                    override fun read(): Int = throw UnsupportedOperationException("single-byte reads are not scripted")
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (pos >= reply.failAfter) throw IOException("connection dropped")
                        if (pos >= reply.body.size) return -1
                        val n = minOf(len, 1024, reply.body.size - pos, reply.failAfter - pos)
                        System.arraycopy(reply.body, pos, b, off, n)
                        pos += n
                        return n
                    }
                }
            }
            val gateLatch = FakeHttp.gate(reply.gate)
            val closedLatch = FakeHttp.streamClosed(reply.gate)
            val chunk = if (reply.chunkSize > 0) reply.chunkSize else 1024
            return object : InputStream() {
                private var pos = 0
                private var chunks = 0
                override fun read(): Int = throw UnsupportedOperationException("single-byte reads are not scripted")
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos >= reply.body.size) return -1
                    if (chunks > 0) gateLatch.await() // every chunk after the first waits for the test to open the gate
                    val n = minOf(len, chunk, reply.body.size - pos)
                    System.arraycopy(reply.body, pos, b, off, n)
                    pos += n
                    chunks++
                    return n
                }
                override fun close() { closedLatch.countDown() }
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun content(size: Int, seed: Int = 7) = ByteArray(size) { ((it * seed + 13) % 251).toByte() }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** A ModelStore of a few KB, built through its private constructor so the transfer loop runs on test-sized files
     * instead of the pinned 135/190 MB models. No production code is changed; the constructor is only widened here. */
    private fun newStore(name: String, bytes: ByteArray, url: String = "https://huggingface.co/test/$name.bin"): ModelStore {
        val ctor = ModelStore::class.java.declaredConstructors.single { it.parameterCount == 6 }
        ctor.isAccessible = true
        return ctor.newInstance(name, bytes.size.toLong(), sha256(bytes), url, "bin", false) as ModelStore
    }

    private fun partFile(store: ModelStore) = File(dir, store.partFileName)
    private fun installedFile(store: ModelStore) = File(dir, store.fileName)

    private fun awaitState(store: ModelStore, want: ModelStore.State, deadlineMs: Long = 5_000): ModelStore.State {
        val end = System.currentTimeMillis() + deadlineMs
        while (System.currentTimeMillis() < end) {
            val state = store.state.value
            if (state == want && !store.downloading) return state
            Thread.sleep(20)
        }
        return store.state.value
    }

    private fun awaitIdle(store: ModelStore, deadlineMs: Long = 5_000) {
        val end = System.currentTimeMillis() + deadlineMs
        while (store.downloading && System.currentTimeMillis() < end) Thread.sleep(20)
    }

    // ---------------------------------------------------------------- ModelStore.download

    @Test fun aFreshDownloadInstallsTheVerifiedFile() {
        val bytes = content(4096)
        val store = newStore("fresh", bytes)
        val url = "https://huggingface.co/test/fresh.bin"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
        assertFalse(partFile(store).exists())
        assertFalse(store.downloading)
        assertEquals(listOf(FakeHttp.Request(url, null)), FakeHttp.requests())
    }

    @Test fun aPartialFileResumesWithARangeRequest() {
        val bytes = content(4096)
        val split = 1024
        val store = newStore("resume", bytes)
        val url = "https://huggingface.co/test/resume.bin"
        partFile(store).writeBytes(bytes.copyOf(split))
        FakeHttp.reply(url, FakeHttp.Reply(206, headers = mapOf("Content-Range" to "bytes $split-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(split, bytes.size)))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=$split-")), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
        assertFalse(partFile(store).exists())
    }

    @Test fun aWrongContentRangeDiscardsThePartAndStartsOver() {
        val bytes = content(4096)
        val split = 1024
        val store = newStore("bad_range", bytes)
        val url = "https://huggingface.co/test/bad_range.bin"
        partFile(store).writeBytes(bytes.copyOf(split))
        // The server answers 206 but with a Content-Range that does not match the requested offset.
        FakeHttp.reply(url, FakeHttp.Reply(206, headers = mapOf("Content-Range" to "bytes 0-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(split, bytes.size)))
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=$split-"), FakeHttp.Request(url, null)), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
    }

    @Test fun a416WithAPartialFileStartsOver() {
        val bytes = content(4096)
        val split = 1024
        val store = newStore("gone416", bytes)
        val url = "https://huggingface.co/test/gone416.bin"
        partFile(store).writeBytes(bytes.copyOf(split))
        FakeHttp.reply(url, FakeHttp.Reply(416))
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=$split-"), FakeHttp.Request(url, null)), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
    }

    @Test fun aCompletePartAndA416InstallWithoutABody() {
        // The part file already holds every byte: the 416 says nothing is left to send, and the pinned hash of the
        // part is enough to install it.
        val bytes = content(4096)
        val store = newStore("complete", bytes)
        val url = "https://huggingface.co/test/complete.bin"
        partFile(store).writeBytes(bytes)
        FakeHttp.reply(url, FakeHttp.Reply(416))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=${bytes.size}-")), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
        assertFalse(partFile(store).exists())
    }

    @Test fun aChecksumMismatchIsRejectedAndThePartDeleted() {
        val bytes = content(4096)
        val wrong = content(4096, seed = 99)
        val store = newStore("badhash", bytes)
        val url = "https://huggingface.co/test/badhash.bin"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = wrong))

        store.download(context)

        assertEquals(ModelStore.State.Retry(ModelStore.Problem.Server),
            awaitState(store, ModelStore.State.Retry(ModelStore.Problem.Server)))
        assertFalse(installedFile(store).exists())
        assertFalse(partFile(store).exists())
        assertFalse(store.downloading)
    }

    @Test fun aResumedChecksumMismatchIsRefetchedFromTheStart() {
        // The part's prefix is corrupt, so the resumed transfer fails its hash; the store discards it and fetches the
        // whole file once more from byte 0.
        val bytes = content(4096)
        val split = 1024
        val store = newStore("resume_badhash", bytes)
        val url = "https://huggingface.co/test/resume_badhash.bin"
        partFile(store).writeBytes(ByteArray(split) { 0x99.toByte() })
        FakeHttp.reply(url, FakeHttp.Reply(206, headers = mapOf("Content-Range" to "bytes $split-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(split, bytes.size)))
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=$split-"), FakeHttp.Request(url, null)), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
        assertFalse(partFile(store).exists())
    }

    @Test fun anOversizedAnswerIsRejected() {
        val bytes = content(1000)
        val store = newStore("oversized", bytes)
        val url = "https://huggingface.co/test/oversized.bin"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = content(1500)))

        store.download(context)

        assertEquals(ModelStore.State.Retry(ModelStore.Problem.Server),
            awaitState(store, ModelStore.State.Retry(ModelStore.Problem.Server)))
        assertFalse(installedFile(store).exists())
        assertTrue(partFile(store).length() <= bytes.size) // the chunk that would pass the size is never written
        assertFalse(store.downloading)
    }

    @Test fun aShortAnswerKeepsThePartAndTheNextDownloadResumes() {
        val bytes = content(4096)
        val store = newStore("shorty", bytes)
        val url = "https://huggingface.co/test/shorty.bin"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes.copyOf(1000)))

        store.download(context)
        awaitIdle(store)

        // The stream ended early: nothing is installed and the partial file is kept for a later resume. With no Hox
        // screen in front (started == 0) the store waits for one instead of reporting the connection problem, so the
        // state stays Loading; with a screen in front the same path sets Retry(Connection).
        assertFalse(installedFile(store).exists())
        assertEquals(1000L, partFile(store).length())
        assertTrue(store.state.value is ModelStore.State.Loading)

        FakeHttp.reply(url, FakeHttp.Reply(206, headers = mapOf("Content-Range" to "bytes 1000-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(1000, bytes.size)))
        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, null), FakeHttp.Request(url, "bytes=1000-")), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
    }

    @Test fun aDeleteMidTransferCleansThePartialFile() {
        val bytes = content(4096)
        val store = newStore("cancelled", bytes)
        val url = "https://huggingface.co/test/cancelled.bin"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes, chunkSize = 1024, gate = "cancel-gate"))

        store.download(context)
        val end = System.currentTimeMillis() + 5_000
        while (partFile(store).length() < 1024 && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue("the first chunk reached the part file", partFile(store).length() >= 1024)

        store.delete(context) // the person deleted the download mid-transfer
        FakeHttp.gate("cancel-gate").countDown()
        assertTrue("the scripted stream closed", FakeHttp.streamClosed("cancel-gate").await(5, TimeUnit.SECONDS))
        Thread.sleep(100) // let the transfer thread finish unwinding

        assertEquals(ModelStore.State.Available, store.state.value)
        assertFalse(store.downloading)
        assertFalse(partFile(store).exists())
        assertFalse(installedFile(store).exists())
        assertEquals(1, FakeHttp.requests().size)
    }

    @Test fun aRedirectToAnApprovedCdnIsFollowed() {
        val bytes = content(4096)
        val store = newStore("redirect", bytes)
        val url = "https://huggingface.co/test/redirect.bin"
        val cdn = "https://cache.cdn.hf.co/test/redirect.bin"
        FakeHttp.reply(url, FakeHttp.Reply(302, headers = mapOf("Location" to cdn)))
        FakeHttp.reply(cdn, FakeHttp.Reply(200, body = bytes))

        store.download(context)

        assertEquals(ModelStore.State.Ready, awaitState(store, ModelStore.State.Ready))
        assertEquals(listOf(FakeHttp.Request(url, null), FakeHttp.Request(cdn, null)), FakeHttp.requests())
        assertEquals(bytes.toList(), installedFile(store).readBytes().toList())
    }

    @Test fun aRedirectToAnUnapprovedHostIsRefusedBeforeConnecting() {
        val bytes = content(4096)
        val store = newStore("evil_redirect", bytes)
        val url = "https://huggingface.co/test/evil_redirect.bin"
        FakeHttp.reply(url, FakeHttp.Reply(302, headers = mapOf("Location" to "https://evil.example.com/x.bin")))

        store.download(context)

        assertEquals(ModelStore.State.Retry(ModelStore.Problem.Server),
            awaitState(store, ModelStore.State.Retry(ModelStore.Problem.Server)))
        assertEquals(listOf(FakeHttp.Request(url, null)), FakeHttp.requests()) // the redirect target is never opened
        assertFalse(installedFile(store).exists())
        assertFalse(partFile(store).exists())
    }

    // ---------------------------------------------------------------- UpdateNetwork.getBytes

    @Test fun getBytesReturnsTheBodyUnderTheLimit() {
        val url = "https://oddbitlab.com/update.json"
        val body = content(1000)
        FakeHttp.reply(url, FakeHttp.Reply(200, body = body))
        assertEquals(body.toList(), UpdateNetwork.getBytes(url, 2000).toList())
        assertEquals(listOf(FakeHttp.Request(url, null)), FakeHttp.requests())
    }

    @Test fun getBytesRejectsABodyOverTheLimit() {
        val url = "https://oddbitlab.com/update.json"
        FakeHttp.reply(url, FakeHttp.Reply(200, body = content(1000)))
        val e = assertThrows(IOException::class.java) { UpdateNetwork.getBytes(url, 500) }
        assertEquals("too large", e.message)
    }

    @Test fun getBytesRejectsANon200Answer() {
        val url = "https://oddbitlab.com/update.json"
        FakeHttp.reply(url, FakeHttp.Reply(404))
        val e = assertThrows(IOException::class.java) { UpdateNetwork.getBytes(url, 2000) }
        assertEquals("server refused", e.message)
    }

    @Test fun getBytesFollowsARedirectToAnApprovedHost() {
        val start = "https://oddbitlab.com/update.json"
        val next = "https://objects.githubusercontent.com/asset/9"
        val body = content(1000)
        FakeHttp.reply(start, FakeHttp.Reply(302, headers = mapOf("Location" to next)))
        FakeHttp.reply(next, FakeHttp.Reply(200, body = body))
        assertEquals(body.toList(), UpdateNetwork.getBytes(start, 2000).toList())
        assertEquals(listOf(FakeHttp.Request(start, null), FakeHttp.Request(next, null)), FakeHttp.requests())
    }

    @Test fun getBytesResolvesARelativeRedirect() {
        val start = "https://oddbitlab.com/update.json"
        val next = "https://oddbitlab.com/v2/update.json"
        val body = content(1000)
        FakeHttp.reply(start, FakeHttp.Reply(302, headers = mapOf("Location" to "/v2/update.json")))
        FakeHttp.reply(next, FakeHttp.Reply(200, body = body))
        assertEquals(body.toList(), UpdateNetwork.getBytes(start, 2000).toList())
        assertEquals(listOf(FakeHttp.Request(start, null), FakeHttp.Request(next, null)), FakeHttp.requests())
    }

    @Test fun getBytesRejectsARedirectToAnUnapprovedHost() {
        val start = "https://oddbitlab.com/update.json"
        FakeHttp.reply(start, FakeHttp.Reply(302, headers = mapOf("Location" to "https://evil.example.com/x")))
        val e = assertThrows(IOException::class.java) { UpdateNetwork.getBytes(start, 2000) }
        assertEquals("unapproved redirect", e.message)
        assertEquals(listOf(FakeHttp.Request(start, null)), FakeHttp.requests())
    }

    @Test fun getBytesRejectsARedirectWithoutALocation() {
        val start = "https://oddbitlab.com/update.json"
        FakeHttp.reply(start, FakeHttp.Reply(302))
        val e = assertThrows(IOException::class.java) { UpdateNetwork.getBytes(start, 2000) }
        assertEquals("bad redirect", e.message)
    }

    @Test fun getBytesStopsAtTheRedirectCap() {
        // Seven hops: the seventh answer is still a redirect, and the cap surfaces as "bad redirect" (the trailing
        // "too many redirects" throw in open() is unreachable — every exit from the loop throws first).
        val start = "https://oddbitlab.com/update.json"
        val hops = (0..6).map { "https://oddbitlab.com/hop$it.json" }
        FakeHttp.reply(start, FakeHttp.Reply(302, headers = mapOf("Location" to hops[0])))
        for (i in 0 until 6) FakeHttp.reply(hops[i], FakeHttp.Reply(302, headers = mapOf("Location" to hops[i + 1])))
        FakeHttp.reply(hops[6], FakeHttp.Reply(302, headers = mapOf("Location" to "https://oddbitlab.com/never.json")))
        val e = assertThrows(IOException::class.java) { UpdateNetwork.getBytes(start, 2000) }
        assertEquals("bad redirect", e.message)
        assertEquals(7, FakeHttp.requests().size)
    }

    @Test fun getBytesRejectsAnUnapprovedStartWithoutConnecting() {
        assertEquals("unapproved host", assertThrows(IOException::class.java) {
            UpdateNetwork.getBytes("https://evil.example.com/x", 100) }.message)
        assertEquals("unapproved host", assertThrows(IOException::class.java) {
            UpdateNetwork.getBytes("http://oddbitlab.com/update.json", 100) }.message)
        assertEquals("unapproved host", assertThrows(IOException::class.java) {
            UpdateNetwork.getBytes("https://user@oddbitlab.com/update.json", 100) }.message)
        assertEquals(0, FakeHttp.requests().size)
    }

    // ---------------------------------------------------------------- UpdateNetwork.downloadFile

    @Test fun downloadFileInstallsAFreshFile() {
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))
        val target = File(targetDir, "app.apk")
        assertTrue(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(bytes.toList(), target.readBytes().toList())
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertEquals(listOf(FakeHttp.Request(url, null)), FakeHttp.requests())
    }

    @Test fun downloadFileResumesAPart() {
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        val split = 1000
        val target = File(targetDir, "app.apk")
        File(targetDir, "app.apk.part").writeBytes(bytes.copyOf(split))
        FakeHttp.reply(url, FakeHttp.Reply(206, body = bytes.copyOfRange(split, bytes.size)))
        assertTrue(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(listOf(FakeHttp.Request(url, "bytes=$split-")), FakeHttp.requests())
        assertEquals(bytes.toList(), target.readBytes().toList())
        assertFalse(File(targetDir, "app.apk.part").exists())
    }

    @Test fun downloadFileInstallsACompletePartWithoutAskingAgain() {
        // Every byte arrived but the rename did not happen: asking for the rest would only get a 416.
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        val target = File(targetDir, "app.apk")
        File(targetDir, "app.apk.part").writeBytes(bytes)
        FakeHttp.reply(url, FakeHttp.Reply(416))
        assertTrue(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(bytes.toList(), target.readBytes().toList())
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertEquals(0, FakeHttp.requests().size)
    }

    @Test fun downloadFileDeletesACompletePartWithAWrongHashAndFetchesItAgain() {
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        val target = File(targetDir, "app.apk")
        File(targetDir, "app.apk.part").writeBytes(content(3000, seed = 99))
        assertFalse(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertFalse(target.exists())
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))
        assertTrue(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(listOf(FakeHttp.Request(url, null)), FakeHttp.requests())
    }

    @Test fun downloadFileDeletesThePartWhenTheServerIgnoresTheRange() {
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        val target = File(targetDir, "app.apk")
        File(targetDir, "app.apk.part").writeBytes(bytes.copyOf(1000))
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes)) // 200, not 206, to a range request
        assertFalse(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertFalse(target.exists())
    }

    @Test fun downloadFileRejectsAChecksumMismatchAndDeletesThePart() {
        val url = "https://oddbitlab.com/app.apk"
        val target = File(targetDir, "app.apk")
        FakeHttp.reply(url, FakeHttp.Reply(200, body = content(3000, seed = 99)))
        assertFalse(UpdateNetwork.downloadFile(url, target, 3000, sha256(content(3000))))
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertFalse(target.exists())
    }

    @Test fun downloadFileRejectsAnOversizedAnswerAndDeletesThePart() {
        val url = "https://oddbitlab.com/app.apk"
        val target = File(targetDir, "app.apk")
        FakeHttp.reply(url, FakeHttp.Reply(200, body = content(1500)))
        assertFalse(UpdateNetwork.downloadFile(url, target, 1000, sha256(content(1000))))
        assertFalse(File(targetDir, "app.apk.part").exists())
        assertFalse(target.exists())
    }

    @Test fun downloadFileKeepsThePartOnAShortAnswer() {
        // The stream ended before the expected size: false, and the partial file stays so a later call can resume it.
        val url = "https://oddbitlab.com/app.apk"
        val target = File(targetDir, "app.apk")
        FakeHttp.reply(url, FakeHttp.Reply(200, body = content(1000)))
        assertFalse(UpdateNetwork.downloadFile(url, target, 3000, sha256(content(3000))))
        assertEquals(1000L, File(targetDir, "app.apk.part").length())
        assertFalse(target.exists())
    }

    @Test fun downloadFileEndsAsFailedAndKeepsThePartWhenTheConnectionDropsMidTransfer() {
        // A dropped connection (or a full disk on the write) must surface as false, never as an exception that
        // kills the process; the partial file stays so the next attempt resumes it.
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(3000)
        val target = File(targetDir, "app.apk")
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes, failAfter = 1000))
        assertFalse(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(1000L, File(targetDir, "app.apk.part").length())
        assertFalse(target.exists())
        // The next attempt resumes from the kept part and finishes.
        FakeHttp.reply(url, FakeHttp.Reply(206, body = bytes.copyOfRange(1000, bytes.size)))
        assertTrue(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes)))
        assertEquals(bytes.toList(), target.readBytes().toList())
        assertEquals(listOf(FakeHttp.Request(url, null), FakeHttp.Request(url, "bytes=1000-")), FakeHttp.requests())
    }

    @Test fun downloadFileKeepsThePartOnCancel() {
        // Unlike ModelStore.delete (which cleans the part), UpdateNetwork's cancel leaves it for a later resume; the
        // caller treats false as failed and cleanOldApks sweeps stale .part files.
        val url = "https://oddbitlab.com/app.apk"
        val bytes = content(300_000)
        val target = File(targetDir, "app.apk")
        FakeHttp.reply(url, FakeHttp.Reply(200, body = bytes))
        var progressCalls = 0
        assertFalse(UpdateNetwork.downloadFile(url, target, bytes.size.toLong(), sha256(bytes),
            progress = { _, _ -> progressCalls++ }, cancelled = { progressCalls >= 2 }))
        val part = File(targetDir, "app.apk.part")
        assertTrue(part.isFile)
        assertTrue(part.length() in 1 until bytes.size.toLong())
        assertFalse(target.exists())
    }

    // ---------------------------------------------------------------- Type's pair of files

    private val encoderUrl = "https://huggingface.co/test/type-encoder.onnx"
    private val headUrl = "https://huggingface.co/test/type-head.onnx"

    @After fun forgetType() {
        ModelImportJob.resetForTest()
        ModelUpdateJob.resetForTest()
        TypeModel.resetForTest(context)
        ModelStore.small.delete(context)
        ModelStore.english.delete(context)
        ShadowConnectivityManager.reset()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
    }

    /** The active network, metered or not. */
    private fun network(unmetered: Boolean) {
        val shadow = Shadows.shadowOf(context.getSystemService(ConnectivityManager::class.java))
        val network = ShadowNetwork.newInstance(ConnectivityManager.TYPE_WIFI)
        val info = ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI, 0, true, NetworkInfo.State.CONNECTED)
        shadow.addNetwork(network, info)
        shadow.setActiveNetworkInfo(info)
        shadow.setDefaultNetworkActive(true)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (unmetered) Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadow.setNetworkCapabilities(network, caps)
    }

    private fun type(): List<ModelStore> { network(unmetered = true); return TypeFiles.standIn() }
    private fun whole(index: Int) = FakeHttp.Reply(200, body = TypeFiles.bytes(index))
    private fun serveType() { FakeHttp.reply(encoderUrl, whole(0)); FakeHttp.reply(headUrl, whole(1)) }
    private fun asked() = FakeHttp.requests().map { it.url }

    /** The main thread's turns are run while waiting: the second file starts from one. */
    private fun await(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            ShadowLooper.idleMainLooper()
            if (done()) return
            Thread.sleep(20)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("still ${TypeModel.state(context)}", done())
    }

    private fun awaitType(want: TypeModel.State) =
        await { TypeModel.state(context) == want && TypeModel.files.none { it.downloading } }

    @Test fun typeDownloadsBothFilesOneAfterTheOther() {
        type()
        serveType()
        var heard = 0
        TypeModel.listen { heard++ }

        TypeModel.download(context)

        awaitType(TypeModel.State.Ready)
        assertEquals(listOf(encoderUrl, headUrl), asked())
        assertTrue(TypeModel.here)
        assertEquals(1, heard)
        assertEquals(2, TypeModel.verified(context)?.size)
    }

    @Test fun typeWithOneFileHereIsNotHereAndAsksOnlyForTheOther() {
        type()
        TypeFiles.put(context, 0)
        TypeModel.refresh(context)
        assertFalse(TypeModel.here)
        assertEquals(TypeModel.State.Missing(75), TypeModel.state(context))
        FakeHttp.reply(headUrl, whole(1))

        TypeModel.download(context)

        awaitType(TypeModel.State.Ready)
        assertEquals(listOf(headUrl), asked())
    }

    @Test fun typeResumesItsPartialFile() {
        val files = type()
        val bytes = TypeFiles.bytes(0)
        partFile(files[0]).writeBytes(bytes.copyOf(1_000))
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(206,
            headers = mapOf("Content-Range" to "bytes 1000-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(1_000, bytes.size)))
        FakeHttp.reply(headUrl, whole(1))

        TypeModel.download(context)

        awaitType(TypeModel.State.Ready)
        assertEquals("bytes=1000-", FakeHttp.requests().first().range)
    }

    @Test fun aFileThatFailsItsChecksumIsRemovedAndTypeIsOfferedAgain() {
        val files = type()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = ByteArray(TypeFiles.bytes(0).size)))

        TypeModel.download(context)

        awaitType(TypeModel.State.Failed(ModelStore.Problem.Server))
        assertFalse(installedFile(files[0]).exists())
        assertFalse(TypeModel.here)
        TypeModel.pump(context)
        assertEquals("a failure waits for the person", listOf(encoderUrl), asked())
        serveType()
        TypeModel.download(context)
        awaitType(TypeModel.State.Ready)
    }

    @Test fun typeSaysThereIsNoRoom() {
        network(unmetered = true)
        TypeModel.files = listOf(ModelStore("type-encoder", Long.MAX_VALUE / 4, "0".repeat(64), encoderUrl, "onnx"))

        TypeModel.download(context)

        awaitType(TypeModel.State.Failed(ModelStore.Problem.Space))
        assertTrue(asked().isEmpty())
    }

    @Test fun typeDeletedWhileDownloadingLeavesNothing() {
        val files = type()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "type"))
        TypeModel.download(context)
        await { partFile(files[0]).length() > 0 }

        TypeModel.delete(context)
        FakeHttp.gate("type").countDown()

        assertTrue(FakeHttp.streamClosed("type").await(5, TimeUnit.SECONDS))
        awaitType(TypeModel.State.Missing())
        assertFalse(partFile(files[0]).exists())
        assertFalse(installedFile(files[0]).exists())
        assertEquals(listOf(encoderUrl), asked())
    }

    @Test fun aCancelledTypeDownloadKeepsWhatArrivedAndGoesOnFromThere() {
        val files = type()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "type"))
        TypeModel.download(context)
        await { partFile(files[0]).length() == 500L }

        TypeModel.cancel(context)
        FakeHttp.gate("type").countDown()

        assertTrue(FakeHttp.streamClosed("type").await(5, TimeUnit.SECONDS))
        awaitType(TypeModel.State.Missing(12))
        assertEquals(500L, partFile(files[0]).length())
        val bytes = TypeFiles.bytes(0)
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(206,
            headers = mapOf("Content-Range" to "bytes 500-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(500, bytes.size)))
        FakeHttp.reply(headUrl, whole(1))
        TypeModel.download(context)
        awaitType(TypeModel.State.Ready)
    }

    @Test fun typeWaitsForWifiUnlessMobileDataIsChosen() {
        network(unmetered = false)
        TypeFiles.standIn()

        TypeModel.download(context)

        assertEquals(TypeModel.State.WaitingForWifi, TypeModel.state(context))
        assertTrue(asked().isEmpty())
        serveType()
        TypeModel.useMobileData(context)
        awaitType(TypeModel.State.Ready)
    }

    /** An import's answer, held until the test lets it through. */
    private class HeldHttp(private val held: CountDownLatch, private val bytes: ByteArray) : LinkHttp {
        override fun open(url: String, rangeStart: Long): LinkHttpResponse = object : LinkHttpResponse {
            override val code = 200
            override val location: String? = null
            override val contentType: String? = "application/octet-stream"
            override val contentLength: Long? = bytes.size.toLong()
            override val contentRange: String? = null
            override val contentDisposition: String? = null
            override val body: InputStream = object : ByteArrayInputStream(bytes) {
                override fun read(): Int { held.await(5, TimeUnit.SECONDS); return super.read() }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    held.await(5, TimeUnit.SECONDS)
                    return super.read(b, off, len)
                }
            }
            override fun close() {}
        }
    }

    private val link = ModelLink("https://models.example.org/speech.gguf", "https://models.example.org/speech.gguf", drive = false)
    private fun offer() = UpdateCenter.ModelOffer(
        ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1", emptyList(), emptyList(), emptyList()),
        ModelVariant("mox-nano", listOf("android"), 1, "https://huggingface.co/test/model.gguf", 1_000, "0".repeat(64)))

    private fun queuedBehindAnImport(bytes: ByteArray = gguf("cohere_v2", "nano")): CountDownLatch {
        type()
        val held = CountDownLatch(1)
        assertNotNull(ModelImportJob.startLink(context, link, HeldHttp(held, bytes)))
        TypeModel.download(context)
        assertEquals(TypeModel.State.Queued, TypeModel.state(context))
        assertTrue(asked().isEmpty())
        serveType()
        return held
    }

    @Test fun typeStartsByItselfWhenTheTransferBeforeItEnds() {
        queuedBehindAnImport().countDown()
        awaitType(TypeModel.State.Ready)
    }

    @Test fun typeStartsByItselfWhenTheTransferBeforeItFails() {
        queuedBehindAnImport(ByteArray(2_000)).countDown()
        awaitType(TypeModel.State.Ready)
        assertTrue(ModelImportJob.state.value is ModelImportJob.State.Failed)
    }

    @Test fun typeStartsByItselfWhenTheTransferBeforeItIsCancelled() {
        val held = queuedBehindAnImport()
        ModelImportJob.cancel()
        held.countDown()
        awaitType(TypeModel.State.Ready)
    }

    @Test fun typeWaitsBehindAnUpdateAndFollowsIt() {
        type()
        val held = CountDownLatch(1)
        ModelUpdateJob.start(context, offer(), HeldHttp(held, gguf("cohere_v2", "nano")))
        TypeModel.download(context)
        assertEquals(TypeModel.State.Queued, TypeModel.state(context))
        serveType()
        held.countDown()
        awaitType(TypeModel.State.Ready)
    }

    @Test fun typeWaitsBehindTheBuiltInModelsAndFollowsThem() {
        for (other in listOf(ModelStore.small, ModelStore.english)) {
            type()
            other.begin()
            TypeModel.download(context)
            assertEquals(TypeModel.State.Queued, TypeModel.state(context))
            serveType()
            other.delete(context)
            awaitType(TypeModel.State.Ready)
            TypeModel.resetForTest(context)
        }
    }

    @Test fun aQueuedTypeDownloadSurvivesARestart() {
        val held = queuedBehindAnImport()
        // A new process knows of no transfer, only of the download that was asked for.
        ModelImportJob.resetForTest()
        held.countDown()
        Robolectric.buildActivity(Activity::class.java).create().start()
        awaitType(TypeModel.State.Ready)
    }

    @Test fun aQueuedTypeDownloadIsDroppedWhenTypeIsSwitchedOff() {
        val held = queuedBehindAnImport()
        TypingPreferences(context).lateCorrection = false
        TypeModel.cancel(context)
        held.countDown()
        await { !ModelImportJob.isActive }
        ShadowLooper.idleMainLooper()
        assertEquals(TypeModel.State.Missing(), TypeModel.state(context))
        assertTrue(asked().isEmpty())
        TypingPreferences(context).lateCorrection = true
    }

    // ---------------------------------------------------------------- Download again

    /** Type on the phone with a second file that went bad, which Download again is there to replace. */
    private fun typeWithABadHead(): List<ModelStore> {
        val files = type()
        TypeFiles.put(context, 0)
        TypeFiles.put(context, 1, ByteArray(TypeFiles.bytes(1).size))
        TypeModel.refresh(context)
        return files
    }

    private fun theOldPairIsInPlace(files: List<ModelStore>) {
        assertArrayEquals(TypeFiles.bytes(0), installedFile(files[0]).readBytes())
        assertArrayEquals(ByteArray(TypeFiles.bytes(1).size), installedFile(files[1]).readBytes())
    }

    private fun theNewPairIsInPlace(files: List<ModelStore>) {
        files.forEachIndexed { i, file -> assertArrayEquals(TypeFiles.bytes(i), installedFile(file).readBytes()) }
        TypeModel.fresh.forEach { assertFalse(installedFile(it).exists()); assertFalse(partFile(it).exists()) }
        assertFalse(File(dir, TypeModel.SWAP_MARKER).exists())
        assertNull(TypeModel.again(context))
    }

    @Test fun downloadAgainKeepsTheFilesInUseUntilBothNewOnesAreVerified() {
        val files = typeWithABadHead()
        var gone = 0
        TypeModel.listen { if (!TypeModel.here) gone++ }
        FakeHttp.reply(encoderUrl, whole(0))
        FakeHttp.reply(headUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(1), chunkSize = 500, gate = "again"))

        TypeModel.downloadAgain(context)
        await { partFile(TypeModel.fresh[1]).length() == 500L }

        theOldPairIsInPlace(files)
        assertTrue(TypeModel.here)
        assertEquals(TypeModel.State.Ready, TypeModel.state(context))
        assertTrue(TypeModel.again(context) is TypeModel.State.Downloading)
        assertEquals(0, gone)

        FakeHttp.gate("again").countDown()
        await { TypeModel.again(context) == null }

        theNewPairIsInPlace(files)
        assertEquals("the keyboard let go of the old pair once", 1, gone)
        assertTrue(TypeModel.here)
        assertEquals(2, TypeModel.verified(context)?.size)
    }

    @Test fun aFailedDownloadAgainKeepsTheFilesAndTryAgainFinishesIt() {
        val files = typeWithABadHead()
        FakeHttp.reply(encoderUrl, whole(0))
        FakeHttp.reply(headUrl, FakeHttp.Reply(200, body = ByteArray(TypeFiles.bytes(1).size) { 5 }))

        TypeModel.downloadAgain(context)
        await { TypeModel.again(context) == TypeModel.State.Failed(ModelStore.Problem.Server) }

        theOldPairIsInPlace(files)
        assertTrue(TypeModel.here)
        FakeHttp.reply(headUrl, whole(1))
        TypeModel.downloadAgain(context)
        await { TypeModel.again(context) == null }
        theNewPairIsInPlace(files)
        assertEquals("the file that was fine is not fetched twice", listOf(encoderUrl, headUrl, headUrl), asked())
    }

    @Test fun aCancelledDownloadAgainLeavesTheFilesAndNothingElse() {
        val files = typeWithABadHead()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "again"))
        TypeModel.downloadAgain(context)
        await { partFile(TypeModel.fresh[0]).length() == 500L }

        TypeModel.cancel(context)
        FakeHttp.gate("again").countDown()

        assertTrue(FakeHttp.streamClosed("again").await(5, TimeUnit.SECONDS))
        await { !TypeModel.downloading }
        theOldPairIsInPlace(files)
        assertTrue(TypeModel.here)
        assertNull(TypeModel.again(context))
        TypeModel.fresh.forEach { assertFalse(partFile(it).exists()); assertFalse(installedFile(it).exists()) }
        assertEquals(listOf(encoderUrl), asked())
    }

    @Test fun downloadAgainWorksWhileTypeIsSwitchedOff() {
        val files = typeWithABadHead()
        TypingPreferences(context).lateCorrection = false
        serveType()

        TypeModel.downloadAgain(context)
        await { TypeModel.again(context) == null }

        theNewPairIsInPlace(files)
        assertFalse(TypingPreferences(context).lateCorrection)
        TypingPreferences(context).lateCorrection = true
    }

    @Test fun downloadAgainGivesWayToAnotherDownloadWithoutBeingForgotten() {
        val files = typeWithABadHead()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "again"))
        TypeModel.downloadAgain(context)
        await { partFile(TypeModel.fresh[0]).length() == 500L }

        TypeModel.giveWay()
        ModelStore.small.begin()
        FakeHttp.gate("again").countDown()
        assertTrue(FakeHttp.streamClosed("again").await(5, TimeUnit.SECONDS))
        await { !TypeModel.downloading }
        assertEquals(TypeModel.State.Queued, TypeModel.again(context))

        val bytes = TypeFiles.bytes(0)
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(206,
            headers = mapOf("Content-Range" to "bytes 500-${bytes.size - 1}/${bytes.size}"),
            body = bytes.copyOfRange(500, bytes.size)))
        FakeHttp.reply(headUrl, whole(1))
        ModelStore.small.delete(context)
        await { TypeModel.again(context) == null }
        theNewPairIsInPlace(files)
    }

    @Test fun deleteDuringDownloadAgainLeavesNothing() {
        val files = typeWithABadHead()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "again"))
        TypeModel.downloadAgain(context)
        await { partFile(TypeModel.fresh[0]).length() == 500L }

        TypeModel.delete(context)
        FakeHttp.gate("again").countDown()

        assertTrue(FakeHttp.streamClosed("again").await(5, TimeUnit.SECONDS))
        await { !TypeModel.downloading }
        (files + TypeModel.fresh).forEach { assertFalse(installedFile(it).exists()); assertFalse(partFile(it).exists()) }
        assertEquals(TypeModel.State.Missing(), TypeModel.state(context))
    }

    /** The app killed during the swap: before the marker the old pair stays, after it the new one is completed. */
    @Test fun aSwapCutOffHalfWayIsFinishedAtTheNextLook() {
        for (moved in 0..2) {
            val files = typeWithABadHead()
            TypeModel.fresh.forEachIndexed { i, file ->
                installedFile(file).writeBytes(TypeFiles.bytes(i))
            }
            File(dir, TypeModel.SWAP_MARKER).createNewFile()
            for (i in 0 until moved) assertTrue(installedFile(TypeModel.fresh[i]).renameTo(installedFile(files[i])))

            TypeModel.refresh(context)

            theNewPairIsInPlace(files)
            assertTrue(TypeModel.here)
            TypeModel.resetForTest(context)
        }
    }

    @Test fun oneNewFileAloneNeverReplacesAnything() {
        val files = typeWithABadHead()
        installedFile(TypeModel.fresh[0]).writeBytes(TypeFiles.bytes(0))

        TypeModel.refresh(context)

        theOldPairIsInPlace(files)
        assertTrue(installedFile(TypeModel.fresh[0]).exists())
    }

    @Test fun nothingElseStartsWhileTypeDownloads() {
        type()
        FakeHttp.reply(encoderUrl, FakeHttp.Reply(200, body = TypeFiles.bytes(0), chunkSize = 500, gate = "type"))
        TypeModel.download(context)
        try {
            assertNull(ModelImportJob.startLink(context, link, HeldHttp(CountDownLatch(1), gguf("cohere_v2", "nano"))))
            assertNull(ModelImportJob.startFile(context, android.net.Uri.parse("content://test/model.gguf"),
                ModelSourceDetails("model.gguf", 100)))
            ModelUpdateJob.start(context, offer(), HeldHttp(CountDownLatch(1), gguf("cohere_v2", "nano")))
            assertEquals(ModelUpdateJob.State.Idle, ModelUpdateJob.state.value)
            for (other in listOf(ModelStore.small, ModelStore.english)) {
                other.download(context)
                assertEquals(ModelStore.State.Available, other.state.value)
            }
        } finally {
            TypeModel.delete(context)
            FakeHttp.gate("type").countDown()
        }
    }
}
