package com.oddbitlab.hox.speech

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import com.oddbitlab.hox.R
import com.oddbitlab.hox.problems.HexProblems
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelLinkDownloadTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val url = "https://models.example.org/speech.gguf"
    private val link = ModelLink(url, url, drive = false)

    @After fun clean() {
        ModelImportJob.resetForTest()
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
        java.io.File(context.noBackupFilesDir, "custom-models").listFiles().orEmpty()
            .filter { it.name.endsWith(".part") }.forEach { it.delete() }
    }

    private class FakeResponse(
        override val code: Int,
        private val bytes: ByteArray = ByteArray(0),
        override val location: String? = null,
        override val contentType: String? = "application/octet-stream",
        override val contentLength: Long? = bytes.size.toLong(),
        override val contentRange: String? = null,
        override val contentDisposition: String? = null,
    ) : LinkHttpResponse {
        override val body: InputStream = ByteArrayInputStream(bytes)
        var closed = false
        override fun close() { closed = true }
    }

    private class FakeHttp : LinkHttp {
        val requests = mutableListOf<Pair<String, Long>>()
        val queued = mutableListOf<LinkHttpResponse>()
        override fun open(url: String, rangeStart: Long): LinkHttpResponse {
            requests += url to rangeStart
            return queued.removeFirstOrNull() ?: throw IOException("no fake response")
        }
    }

    private fun modelBytes(extra: Int = 1024) = gguf("cohere_v2", "cohere-transcribe-2.0-nano") + ByteArray(extra)
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test fun followsASafeRedirectAndInstallsNoUserDataInTheLog() {
        val bytes = modelBytes()
        val http = FakeHttp()
        http.queued += FakeResponse(302, location = "/download")
        http.queued += FakeResponse(200, bytes, contentDisposition = "attachment; filename=\"speech one.gguf\"")
        val result = ModelLinkDownload(http).download(context, link)
        val done = result as? LinkDownloadResult.Downloaded ?: run { fail("download failed: $result " + HexProblems.entries(context).joinToString { it.message + ":" + it.exception }); return }
        assertEquals(bytes.size.toLong(), done.size)
        assertEquals(sha256(bytes), done.sha256)
        assertEquals("speech one.gguf", done.displayName)
        assertEquals(listOf(url to 0L, "https://models.example.org/download" to 0L), http.requests)
    }

    @Test fun aRedirectToGoogleSignInIsThePrivateFileCase() {
        val http = FakeHttp()
        http.queued += FakeResponse(302, location = "https://accounts.google.com/ServiceLogin", contentType = null)
        val result = ModelLinkDownload(http).download(context, link)
        assertEquals(LinkDownloadResult.Problem(LinkProblem.PrivateFile), result)
        assertFalse(ModelLinkDownload(http).partFile(context, link).exists())
    }

    @Test fun anHtmlAnswerOrHtmlBytesAreThePrivateFileCase() {
        val bytes = "<html><body>sign in</body></html>".toByteArray()
        val typed = FakeHttp()
        typed.queued += FakeResponse(200, bytes, contentType = "text/html; charset=utf-8")
        assertEquals(LinkDownloadResult.Problem(LinkProblem.PrivateFile), ModelLinkDownload(typed).download(context, link))
        val untyped = FakeHttp()
        untyped.queued += FakeResponse(200, bytes, contentType = "application/octet-stream")
        assertEquals(LinkDownloadResult.Problem(LinkProblem.PrivateFile), ModelLinkDownload(untyped).download(context, link))
    }

    @Test fun aRefusedAddressIsAServerProblemNotAConnectionProblem() {
        for (code in listOf(401, 403, 404)) {
            val http = FakeHttp()
            http.queued += FakeResponse(code)
            assertEquals("$code", LinkDownloadResult.Problem(LinkProblem.Server), ModelLinkDownload(http).download(context, link))
        }
    }

    @Test fun aBusyServerIsTriedAgainLikeADroppedConnection() {
        for (code in listOf(408, 429, 500, 503)) {
            val http = FakeHttp()
            http.queued += FakeResponse(code)
            assertEquals("$code", LinkDownloadResult.Problem(LinkProblem.Connection), ModelLinkDownload(http).download(context, link))
        }
    }

    private fun failedJob(link: ModelLink, response: FakeResponse): ModelJobProblem? {
        ModelImportJob.startLink(context, link, FakeHttp().also { it.queued += response })
        if (ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi) ModelImportJob.useMobileData(context)
        val deadline = System.currentTimeMillis() + 5_000
        while (ModelImportJob.state.value is ModelImportJob.State.Copying && System.currentTimeMillis() < deadline) Thread.sleep(20)
        return (ModelImportJob.state.value as? ModelImportJob.State.Failed)?.problem
    }

    private fun page() = FakeResponse(200, "<html></html>".toByteArray(), contentType = "text/html")

    @Test fun aWebPageOrOtherFileFromElsewhereIsNotCalledADriveFile() {
        assertEquals(ModelJobProblem.Server, failedJob(link, page()))
        assertEquals(ModelJobProblem.Server, failedJob(link, FakeResponse(200, "PK not a model".toByteArray())))
        assertEquals(R.string.link_not_model_detail, linkProblemDetailRes(ModelJobProblem.Server))
        assertEquals(R.string.link_problem_detail, linkProblemDetailRes(ModelJobProblem.Connection))
    }

    @Test fun aDriveLinkAndAGoogleSignInKeepTheDriveText() {
        val drive = "https://drive.usercontent.google.com/download?id=abc"
        assertEquals(ModelJobProblem.PrivateFile, failedJob(ModelLink(drive, drive, drive = true), page()))
        assertEquals(ModelJobProblem.PrivateFile, failedJob(ModelLink(drive, drive, drive = false), page()))
        assertEquals(ModelJobProblem.PrivateFile,
            failedJob(link, FakeResponse(302, location = "https://accounts.google.com/ServiceLogin", contentType = null)))
    }

    @Test fun resumesAPartWithARangeRequest() {
        val bytes = modelBytes(extra = 2 * 1024)
        val split = 1024
        val downloader = ModelLinkDownload(FakeHttp())
        downloader.partFile(context, link).apply { parentFile?.mkdirs() }.writeBytes(bytes.copyOf(split))
        val http = FakeHttp()
        http.queued += FakeResponse(206, bytes.copyOfRange(split, bytes.size),
            contentLength = (bytes.size - split).toLong(),
            contentRange = "bytes $split-${bytes.size - 1}/${bytes.size}")
        val result = ModelLinkDownload(http).download(context, link)
        val done = result as? LinkDownloadResult.Downloaded ?: run { fail("resume failed: $result"); return }
        assertEquals(listOf(url to split.toLong()), http.requests)
        assertEquals(bytes.size.toLong(), done.size)
        assertEquals(sha256(bytes), done.sha256)
    }

    @Test fun startsOverWhenTheServerIgnoresARange() {
        val bytes = modelBytes(extra = 2 * 1024)
        val split = 1024
        val first = ModelLinkDownload(FakeHttp())
        first.partFile(context, link).apply { parentFile?.mkdirs() }.writeBytes(bytes.copyOf(split))
        val http = FakeHttp()
        http.queued += FakeResponse(200, bytes)
        val result = ModelLinkDownload(http).download(context, link)
        val done = result as? LinkDownloadResult.Downloaded ?: run { fail("restart failed: $result"); return }
        assertEquals(bytes.size.toLong(), done.size)
        assertEquals(sha256(bytes), done.sha256)
    }

    @Test fun refusesTheSizeLimitBeforeCopyingTheBody() {
        val http = FakeHttp()
        http.queued += FakeResponse(200, ByteArray(0), contentLength = ModelLinkDownload.LIMIT + 1)
        val result = ModelLinkDownload(http).download(context, link)
        assertEquals(LinkDownloadResult.Problem(LinkProblem.TooLarge), result)
        assertFalse(ModelLinkDownload(http).partFile(context, link).exists())
    }

    @Test fun aValidGgufWithAnotherArchitectureIsNotCalledPrivate() {
        val http = FakeHttp()
        http.queued += FakeResponse(200, gguf("whisper", "small"))
        val result = ModelLinkDownload(http).download(context, link)
        assertEquals(LinkDownloadResult.Problem(LinkProblem.WrongArchitecture), result)
    }

    @Test fun cancellingKeepsTheKeyedPartForResume() {
        val bytes = modelBytes(extra = 400 * 1024)
        val http = FakeHttp()
        http.queued += FakeResponse(200, bytes)
        val downloader = ModelLinkDownload(http)
        var progressCalls = 0
        val result = downloader.download(context, link,
            progress = { _, _ -> progressCalls++ }, cancelled = { progressCalls > 1 })
        assertEquals(LinkDownloadResult.Cancelled, result)
        val part = downloader.partFile(context, link)
        assertTrue(part.isFile)
        assertTrue(part.length() in 1 until bytes.size.toLong())
    }


    @Test fun aPinnedDownloadWithTheWrongHashFailsAndIsNotInstalled() {
        val bytes = modelBytes()
        val http = FakeHttp()
        http.queued += FakeResponse(200, bytes)
        val pin = PinnedModel("0".repeat(64), bytes.size.toLong(), "Pinned fake")
        val id = ModelImportJob.startLink(context, link, http, pinned = pin)
        assertTrue(id != null)
        if (ModelImportJob.state.value is ModelImportJob.State.WaitingForWifi) ModelImportJob.useMobileData(context)
        val deadline = System.currentTimeMillis() + 5_000
        var state = ModelImportJob.state.value
        while (state !is ModelImportJob.State.Failed && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            state = ModelImportJob.state.value
        }
        assertEquals(ModelJobProblem.Checksum, (state as? ModelImportJob.State.Failed)?.problem)
        assertTrue(CustomModels.list(context).isEmpty())
        assertFalse(ModelLinkDownload(http).partFile(context, link).exists())
    }

    @Test fun aRedirectToAnIpLiteralIsRefusedBeforeOpeningIt() {
        val http = FakeHttp()
        http.queued += FakeResponse(302, location = "https://127.0.0.1/model.gguf", contentType = null)
        val result = ModelLinkDownload(http).download(context, link)
        assertEquals(LinkDownloadResult.Problem(LinkProblem.Connection), result)
        assertEquals(1, http.requests.size)
    }

    @Test fun aCompletePartLeftByACancelRestartsFromZeroWhenTheServerAnswers416() {
        val bytes = modelBytes()
        // A cancel after the last chunk (or process death before the install) leaves the complete file as the part.
        val downloader = ModelLinkDownload(FakeHttp())
        downloader.partFile(context, link).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        ModelLinkDownload.sizeFile(context.noBackupFilesDir, link.url).apply { parentFile?.mkdirs() }
            .writeText(bytes.size.toString())
        val http = FakeHttp()
        http.queued += FakeResponse(416)            // the range request for the already-complete part
        http.queued += FakeResponse(200, bytes)     // the restart from byte zero
        val result = ModelLinkDownload(http).download(context, link)
        val done = result as? LinkDownloadResult.Downloaded ?: run { fail("restart failed: $result"); return }
        assertEquals(bytes.size.toLong(), done.size)
        assertEquals(sha256(bytes), done.sha256)
        assertEquals("the second attempt starts from byte zero, not from the same finished range",
            listOf(url to bytes.size.toLong(), url to 0L), http.requests)
        assertFalse("the remembered size goes with the discarded part",
            ModelLinkDownload.sizeFile(context.noBackupFilesDir, link.url).exists())
    }

    @Test fun aPartLongerThanTheRemoteFileRestartsFromZero() {
        val oldBytes = modelBytes(extra = 2 * 1024)
        val newBytes = modelBytes(extra = 512)
        val downloader = ModelLinkDownload(FakeHttp())
        downloader.partFile(context, link).apply { parentFile?.mkdirs() }.writeBytes(oldBytes)
        val http = FakeHttp()
        http.queued += FakeResponse(416)            // the remote file shrank: nothing left at the part's length
        http.queued += FakeResponse(200, newBytes)
        val result = ModelLinkDownload(http).download(context, link)
        val done = result as? LinkDownloadResult.Downloaded ?: run { fail("restart failed: $result"); return }
        assertEquals(newBytes.size.toLong(), done.size)
        assertEquals(sha256(newBytes), done.sha256)
        assertEquals(listOf(url to oldBytes.size.toLong(), url to 0L), http.requests)
    }
}
