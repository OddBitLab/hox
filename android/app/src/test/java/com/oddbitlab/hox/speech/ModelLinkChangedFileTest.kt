package com.oddbitlab.hox.speech

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A model link's download is resumed later, and the file behind the link may be another one by then: its end must never
 * be put behind the old file's beginning. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelLinkChangedFileTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val url = "https://models.example.org/changing.gguf"
    private val link = ModelLink(url, url, drive = false)
    private val part get() = ModelLinkDownload().partFile(context, link)
    private val size get() = ModelLinkDownload.sizeFile(context.noBackupFilesDir, url)
    private val version get() = File(part.path.removeSuffix(".part") + ".ver")

    @Before fun start() = clean()
    @After fun clean() { part.delete(); size.delete(); version.delete() }

    private class Response(override val code: Int, bytes: ByteArray, override val contentLength: Long?,
                           override val contentRange: String?, override val etag: String?,
                           override val lastModified: String?) : LinkHttpResponse {
        override val location: String? = null
        override val contentType = "application/octet-stream"
        override val contentDisposition: String? = null
        override val body: InputStream = ByteArrayInputStream(bytes)
        override fun close() {}
    }

    /** A server with one file. [honoursIfRange]: it answers a stale If-Range with the whole new file, as it should; one
     * that doesn't know the header answers with the range. */
    private class Server(var file: ByteArray, var etag: String? = null, var lastModified: String? = null,
                         val tellsTotal: Boolean = true, val honoursIfRange: Boolean = false) : LinkHttp {
        val asked = mutableListOf<Pair<Long, String?>>()
        /** Bytes sent before the connection ends. */
        var cutAt: Int? = null

        override fun open(url: String, rangeStart: Long) = open(url, rangeStart, null)

        override fun open(url: String, rangeStart: Long, ifRange: String?): LinkHttpResponse {
            asked += rangeStart to ifRange
            if (asked.size > 6) throw IOException("asked too often")
            val from = rangeStart.toInt()
            if (from > 0 && honoursIfRange && ifRange != null && ifRange != etag && ifRange != lastModified) return whole()
            if (from == 0) return whole()
            if (from >= file.size) return Response(416, ByteArray(0), 0, null, etag, lastModified)
            val total = if (tellsTotal) "${file.size}" else "*"
            return Response(206, file.copyOfRange(from, file.size), if (tellsTotal) (file.size - from).toLong() else null,
                "bytes $from-${file.size - 1}/$total", etag, lastModified)
        }

        private fun whole() = Response(200, file.copyOf(cutAt ?: file.size), if (tellsTotal) file.size.toLong() else null,
            null, etag, lastModified)
    }

    /** A valid model file whose bytes after the header are all [fill]. */
    private fun model(fill: Int, extra: Int = 400_000) =
        gguf("cohere_v2", "cohere-transcribe-2.0-nano") + ByteArray(extra) { fill.toByte() }

    /** Downloads from [server] until the connection ends early, as a lost network does. */
    private fun interrupted(server: Server) {
        server.cutAt = 200_000
        var copied = 0L
        val result = ModelLinkDownload(server).download(context, link, progress = { n, _ -> copied = n },
            cancelled = { copied >= 200_000 })
        assertEquals(LinkDownloadResult.Cancelled, result)
        assertEquals(200_000L, part.length())
        server.cutAt = null
        server.asked.clear()
    }

    private fun assertDownloads(server: Server, asked: List<Long>) {
        val result = ModelLinkDownload(server).download(context, link)
        assertTrue("$result", result is LinkDownloadResult.Downloaded)
        val got = part.readBytes()
        assertEquals("size", server.file.size, got.size)
        assertArrayEquals("the file is the server's, never a mix of two", server.file, got)
        assertEquals("the ranges asked for", asked, server.asked.map { it.first })
    }

    @Test fun aFileOfTheSameSizeWithAnotherETagStartsOver() {
        val server = Server(model(1), etag = "\"one\"")
        interrupted(server)
        server.file = model(2); server.etag = "\"two\""
        assertDownloads(server, listOf(200_000L, 0L))
    }

    @Test fun aFileOfTheSameSizeWithAnotherDateStartsOver() {
        val server = Server(model(1), lastModified = "Mon, 21 Dec 2026 10:00:00 GMT")
        interrupted(server)
        server.file = model(2); server.lastModified = "Tue, 22 Dec 2026 10:00:00 GMT"
        assertDownloads(server, listOf(200_000L, 0L))
    }

    @Test fun aFileOfAnotherSizeStartsOver() {
        val server = Server(model(1))
        interrupted(server)
        server.file = model(2, extra = 450_000)
        assertDownloads(server, listOf(200_000L, 0L))
    }

    @Test fun aPartFromAnEarlierHoxStartsOverWhenTheRememberedSizeChanged() {
        val server = Server(model(1))
        interrupted(server)
        // Before this version only the size was remembered, by the import job.
        version.delete()
        size.writeText(server.file.size.toString())
        server.file = model(2, extra = 450_000)
        assertDownloads(server, listOf(200_000L, 0L))
    }

    @Test fun theServerIsAskedForTheRestOnlyOfTheSameFile() {
        val server = Server(model(1), etag = "\"one\"", lastModified = "Mon, 21 Dec 2026 10:00:00 GMT", honoursIfRange = true)
        interrupted(server)
        server.file = model(2); server.etag = "\"two\""; server.lastModified = "Tue, 22 Dec 2026 10:00:00 GMT"
        assertDownloads(server, listOf(200_000L))
        assertEquals("the kept part's own version is named", "\"one\"", server.asked.single().second)
    }

    @Test fun aWeakETagIsNeverSentButItsDateIs() {
        val server = Server(model(1), etag = "W/\"one\"", lastModified = "Mon, 21 Dec 2026 10:00:00 GMT")
        interrupted(server)
        assertDownloads(server, listOf(200_000L))
        assertEquals("Mon, 21 Dec 2026 10:00:00 GMT", server.asked.single().second)
    }

    @Test fun aFreshDownloadNamesNoVersion() {
        val server = Server(model(1), etag = "\"one\"")
        assertDownloads(server, listOf(0L))
        assertEquals(null, server.asked.single().second)
    }

    @Test fun theSameFileGoesOnWhereItStopped() {
        val server = Server(model(1), etag = "\"one\"", lastModified = "Mon, 21 Dec 2026 10:00:00 GMT", honoursIfRange = true)
        interrupted(server)
        assertDownloads(server, listOf(200_000L))
    }

    @Test fun aServerThatNamesNoVersionStillResumes() {
        val server = Server(model(1), tellsTotal = false)
        interrupted(server)
        assertDownloads(server, listOf(200_000L))
    }

    @Test fun aPartFromAnEarlierHoxStillResumes() {
        val server = Server(model(1), etag = "\"one\"")
        interrupted(server)
        version.delete()
        size.writeText(server.file.size.toString())
        assertDownloads(server, listOf(200_000L))
    }

    @Test fun aFileShorterThanTheKeptPartStartsOver() {
        val server = Server(model(1), etag = "\"one\"")
        interrupted(server)
        server.file = model(2, extra = 100_000); server.etag = "\"two\""
        assertDownloads(server, listOf(200_000L, 0L))
    }

    @Test fun aFileThatChangesTwiceIsComparedWithTheLastOneKept() {
        val server = Server(model(1), etag = "\"one\"")
        interrupted(server)
        server.file = model(2); server.etag = "\"two\""
        // The restart itself is cut off, then goes on: the version kept must be the second one's.
        server.cutAt = 200_000
        var copied = 0L
        var restarted = false
        val result = ModelLinkDownload(server).download(context, link, progress = { n, _ ->
            copied = n
        }, cancelled = {
            if (server.asked.size == 2 && !restarted) { restarted = true; copied = 0 }
            restarted && copied >= 200_000
        })
        assertEquals(LinkDownloadResult.Cancelled, result)
        server.cutAt = null
        server.asked.clear()
        assertDownloads(server, listOf(200_000L))
    }

    @Test fun theRememberedVersionIsCleanedUpWithItsPart() {
        val root = File(context.cacheDir, "changed-file-cleanup")
        try {
            val noBackup = File(root, "no-backup")
            val custom = ModelStorage.customDirectory(noBackup).apply { mkdirs() }
            val now = 20_000_000_000L
            val day = 24L * 3_600_000L
            fun put(name: String, age: Long) = File(custom, name).apply { writeText("x"); setLastModified(now - age) }
            val kept = listOf(put("link-recent.part", 2 * day), put("link-recent.ver", 2 * day))
            val gone = listOf(put("link-old.part", 15 * day), put("link-old.ver", 15 * day), put("link-orphan.ver", day))
            ModelStorage.cleanLeftoversIn(noBackup, File(root, "cache"), emptySet(), moxInstalledSize = null,
                transferActive = { false }, keepTypingLanguages = emptySet(), now = now)
            kept.forEach { assertTrue(it.name, it.exists()) }
            gone.forEach { assertFalse(it.name, it.exists()) }
        } finally {
            root.deleteRecursively()
        }
    }
}
