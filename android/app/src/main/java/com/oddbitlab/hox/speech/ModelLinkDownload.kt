package com.oddbitlab.hox.speech

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

internal enum class LinkProblem { Connection, Server, PrivateFile, WrongArchitecture, TooLarge, Space }

internal sealed interface LinkDownloadResult {
    data class Downloaded(val part: File, val info: CustomGgufInfo, val size: Long, val sha256: String,
                          val displayName: String) : LinkDownloadResult
    data class Problem(val why: LinkProblem, val neededBytes: Long? = null) : LinkDownloadResult
    data object Cancelled : LinkDownloadResult
}

/** The small network seam unit tests fake. One call opens one response; redirects are the downloader's own logic. */
internal interface LinkHttp {
    fun open(url: String, rangeStart: Long): LinkHttpResponse
    /** [open] with an `If-Range` validator: the rest of the file only while it is still the file [ifRange] names, else all
     * of the new one. */
    fun open(url: String, rangeStart: Long, ifRange: String?): LinkHttpResponse = open(url, rangeStart)
}

internal interface LinkHttpResponse : AutoCloseable {
    val code: Int
    val location: String?
    val contentType: String?
    val contentLength: Long?
    val contentRange: String?
    val contentDisposition: String?
    val etag: String? get() = null
    val lastModified: String? get() = null
    val body: InputStream
    override fun close()
}

/** HttpsURLConnection with Android's identifying user agent replaced by Hox's fixed one. */
internal object HttpsLinkHttp : LinkHttp {
    override fun open(url: String, rangeStart: Long) = open(url, rangeStart, null)

    override fun open(url: String, rangeStart: Long, ifRange: String?): LinkHttpResponse {
        val connection = URI(url).toURL().openConnection() as HttpsURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15_000
        connection.readTimeout = 45_000
        connection.setRequestProperty("User-Agent", com.oddbitlab.hox.update.hoxUserAgent())
        connection.setRequestProperty("Accept-Encoding", "identity")
        if (rangeStart > 0) {
            connection.setRequestProperty("Range", "bytes=$rangeStart-")
            if (ifRange != null) connection.setRequestProperty("If-Range", ifRange)
        }
        return object : LinkHttpResponse {
            override val code: Int get() = connection.responseCode
            override val location: String? get() = connection.getHeaderField("Location")
            override val contentType: String? get() = connection.getHeaderField("Content-Type")
            override val contentLength: Long? get() = connection.getHeaderField("Content-Length")?.toLongOrNull()
            override val contentRange: String? get() = connection.getHeaderField("Content-Range")
            override val contentDisposition: String? get() = connection.getHeaderField("Content-Disposition")
            override val etag: String? get() = connection.getHeaderField("ETag")
            override val lastModified: String? get() = connection.getHeaderField("Last-Modified")
            override val body: InputStream by lazy {
                runCatching { connection.inputStream }.getOrElse {
                    connection.errorStream ?: ByteArrayInputStream(ByteArray(0))
                }
            }
            override fun close() = connection.disconnect()
        }
    }
}

/** An arbitrary https model download. It writes nothing before the first bytes prove a GGUF header, keeps a keyed
 * partial file for resume, follows only safe https redirects itself, and leaves installation to CustomModels.install. */
internal class ModelLinkDownload(private val http: LinkHttp = HttpsLinkHttp,
                                 private val targetAllowed: (URI) -> Boolean = { ModelLinks.safe(it) }) {
    companion object {
        const val LIMIT = 4_000_000_000L
        internal const val PART_PREFIX = "link-"
        internal const val PART_SUFFIX = ".part"
        internal const val SIZE_SUFFIX = ".len"
        /** Beside a part: which file on the server it is the beginning of ([FileVersion]). */
        internal const val VERSION_SUFFIX = ".ver"
        private const val HEADER_LIMIT = 1024 * 1024
        private const val SPACE_MARGIN = 8_000_000L
        private const val REDIRECTS = 6

        internal fun partFileName(url: String) = "$PART_PREFIX${ModelLinks.partKey(url)}$PART_SUFFIX"
        internal fun sizeFileName(url: String) = "$PART_PREFIX${ModelLinks.partKey(url)}$SIZE_SUFFIX"
        internal fun partFile(noBackupFilesDir: File, url: String) =
            File(ModelStorage.customDirectory(noBackupFilesDir), partFileName(url))
        internal fun sizeFile(noBackupFilesDir: File, url: String) =
            File(ModelStorage.customDirectory(noBackupFilesDir), sizeFileName(url))
        internal fun versionFile(noBackupFilesDir: File, url: String) =
            File(ModelStorage.customDirectory(noBackupFilesDir), "$PART_PREFIX${ModelLinks.partKey(url)}$VERSION_SUFFIX")
        private val STRONG_ETAG = Regex("\"[\\x21\\x23-\\x7e]*\"")
    }

    /** What a server says about the file it sends, kept beside the part so a resume can tell that the file behind the
     * link was replaced. Any of them can be missing; with none, a resume goes on as if nothing changed. */
    private class FileVersion(val etag: String?, val lastModified: String?, val total: Long?) {
        private val strongEtag get() = etag?.takeIf { STRONG_ETAG.matches(it) }

        /** For `If-Range`, which takes no weak ETag. */
        val validator get() = strongEtag ?: lastModified

        fun replacedBy(now: FileVersion): Boolean {
            if (total != null && now.total != null && total != now.total) return true
            if (etag != null && now.etag != null) {
                if (etag != now.etag) return true
                if (strongEtag != null) return false
            }
            return lastModified != null && now.lastModified != null && lastModified != now.lastModified
        }

        fun save(file: File) {
            if (etag == null && lastModified == null && total == null) { file.delete(); return }
            // Losing it only loses the comparison; an earlier file's must never stay.
            runCatching { file.writeText("${etag.orEmpty()}\n${lastModified.orEmpty()}\n${total ?: ""}") }.onFailure { file.delete() }
        }

        companion object {
            /** The version of the part kept for [url]; a part an earlier Hox left has only its size, if that. */
            fun of(noBackupFilesDir: File, url: String): FileVersion {
                val lines = runCatching { versionFile(noBackupFilesDir, url).readLines() }.getOrNull()
                    ?: return FileVersion(null, null,
                        runCatching { sizeFile(noBackupFilesDir, url).readText().toLong().takeIf { it > 0 } }.getOrNull())
                fun line(at: Int) = lines.getOrNull(at)?.takeIf { it.isNotEmpty() }
                return FileVersion(line(0), line(1), line(2)?.toLongOrNull())
            }
        }
    }

    /** Whether a [LinkProblem.PrivateFile] result is about Google: a Drive link, Drive's download address or the sign-in. Any
     * other web page is just not a model file. */
    var aboutGoogle = false
        private set

    private class RestartDownload : Exception()
    private data class Response(val target: String, val http: LinkHttpResponse)

    fun partFile(context: Context, link: ModelLink): File = partFile(context.noBackupFilesDir, link.url)

    fun download(context: Context, link: ModelLink, progress: (copied: Long, total: Long?) -> Unit = { _, _ -> },
                 cancelled: () -> Boolean = { false }): LinkDownloadResult {
        repeat(2) {
            try {
                return transfer(context, link, progress, cancelled)
            } catch (_: RestartDownload) {
                // The server did not honor this resume. Discard only the partial file and try once from byte zero.
                // The other restart paths already deleted the part inside transfer(); a complete part left by a
                // cancel at the last chunk or a 416 on a finished range reaches only this catch, and without the
                // delete every later attempt would ask for the same finished range and fail the same way forever.
                partFile(context, link).delete()
                sizeFile(context.noBackupFilesDir, link.url).delete()
                versionFile(context.noBackupFilesDir, link.url).delete()
            }
        }
        return LinkDownloadResult.Problem(LinkProblem.Server)
    }

    private fun transfer(context: Context, link: ModelLink, progress: (Long, Long?) -> Unit,
                         cancelled: () -> Boolean): LinkDownloadResult {
        val directory = File(context.noBackupFilesDir, "custom-models").apply { mkdirs() }
        val part = partFile(context, link)
        var copied = part.length().coerceAtMost(LIMIT)
        if (part.length() > LIMIT) {
            part.delete()
            copied = 0
        }
        val kept = if (copied > 0) FileVersion.of(context.noBackupFilesDir, link.url) else null
        val opened = try {
            open(link.url, copied, kept?.validator)
        } catch (_: PrivateRedirect) {
            aboutGoogle = true
            return problem(context, LinkProblem.PrivateFile, "link_download_google_sign_in")
        } catch (e: RestartDownload) {
            throw e
        } catch (_: Refused) {
            // The server answered, so this is not the connection: waiting or checking it would not help.
            return problem(context, LinkProblem.Server, "link_download_refused")
        } catch (e: IOException) {
            HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "link_download_open_failed", e)
            return LinkDownloadResult.Problem(LinkProblem.Connection)
        }
        val response = opened.http
        aboutGoogle = link.drive || ModelLinks.isDriveDownload(opened.target)
        try {
            if (response.contentType?.contains("text/html", ignoreCase = true) == true) {
                return problem(context, LinkProblem.PrivateFile, "link_download_html_answer")
            }
            var fresh = copied == 0L
            if (response.code == 200 && copied > 0) {
                part.delete()
                copied = 0
                fresh = true
            }
            var total = totalSize(response, copied)
            if (response.code == 206) {
                val range = parseRange(response.contentRange)
                if (range == null || range.first != copied) {
                    part.delete()
                    throw RestartDownload()
                }
                total = range.second ?: total
                // A server that ignores If-Range sends the rest of whatever file is there now.
                if (kept?.replacedBy(FileVersion(response.etag, response.lastModified, total)) == true) {
                    part.delete()
                    throw RestartDownload()
                }
                fresh = false
            }
            if (total != null && total > LIMIT) {
                part.delete()
                return problem(context, LinkProblem.TooLarge, "link_download_too_large")
            }
            val remaining = total?.minus(copied)
            if (remaining != null && directory.usableSpace <= remaining + SPACE_MARGIN) {
                return problem(context, LinkProblem.Space, "link_download_space_precheck", total + SPACE_MARGIN)
            }

            val digest = MessageDigest.getInstance("SHA-256")
            var info: CustomGgufInfo? = null
            if (copied > 0) {
                val probe = inspectPart(part, digest)
                if (probe !is GgufProbe.Found) {
                    part.delete()
                    throw RestartDownload()
                }
                info = probe.info
                progress(copied, total)
            }
            val disposition = response.contentDisposition
            // Before the first byte, so a part never lies beside another file's version.
            if (copied == 0L) FileVersion(response.etag, response.lastModified, total)
                .save(versionFile(context.noBackupFilesDir, link.url))
            val output = java.io.FileOutputStream(part, copied > 0)
            try {
                val pending = ByteArrayOutputStream()
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    if (cancelled()) return LinkDownloadResult.Cancelled
                    val count = response.body.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    if (fresh && info == null) {
                        pending.write(buffer, 0, count)
                        when (val probe = CustomGguf.inspect(pending.toByteArray())) {
                            is GgufProbe.Found -> {
                                info = probe.info
                                val first = pending.toByteArray()
                                output.write(first)
                                digest.update(first)
                                copied += first.size
                                pending.reset()
                                progress(copied, total)
                            }
                            GgufProbe.Incomplete -> {
                                if (pending.size() >= HEADER_LIMIT) {
                                    return problem(context, LinkProblem.PrivateFile, "link_download_not_gguf")
                                }
                            }
                            GgufProbe.Invalid -> return problem(context, LinkProblem.PrivateFile, "link_download_not_gguf")
                        }
                    } else {
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        copied += count
                        progress(copied, total)
                    }
                    if (copied > LIMIT) {
                        part.delete()
                        return problem(context, LinkProblem.TooLarge, "link_download_over_limit")
                    }
                    if (total != null && copied > total) return problem(context, LinkProblem.Server, "link_download_too_many_bytes")
                }
                output.fd.sync()
            } finally {
                output.close()
            }
            if (info == null) {
                return if (total != null && copied < total) problem(context, LinkProblem.Connection, "link_download_ended_in_header")
                else problem(context, LinkProblem.PrivateFile, "link_download_not_gguf")
            }
            if (total != null && copied < total) return problem(context, LinkProblem.Connection, "link_download_ended_early")
            if (info?.architecture != "cohere_v2") {
                part.delete()
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn,
                    "link_download_wrong_architecture architecture=${info?.architecture ?: "unknown"}")
                return LinkDownloadResult.Problem(LinkProblem.WrongArchitecture)
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val name = ModelLinks.fileName(disposition, opened.target, info!!.variant)
            return LinkDownloadResult.Downloaded(part, info!!, copied, sha256, name)
        } catch (e: RestartDownload) {
            throw e
        } catch (e: IOException) {
            val problem = if (File(context.noBackupFilesDir, "custom-models").usableSpace < 16_000_000) LinkProblem.Space else LinkProblem.Connection
            HexProblems.record(context, if (problem == LinkProblem.Space) ProblemArea.Storage else ProblemArea.SpeechModel,
                if (problem == LinkProblem.Space) ProblemLevel.Error else ProblemLevel.Warn,
                "link_download_io_failed problem=${problem.name}", e)
            return LinkDownloadResult.Problem(problem)
        } catch (e: Exception) {
            HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Error, "link_download_unexpected_failed", e)
            return LinkDownloadResult.Problem(LinkProblem.Server)
        } finally {
            response.close()
        }
    }

    /** Opens [start] at the requested offset, following at most six redirects by hand. A Google sign-in redirect is
     * reported through [PrivateRedirect]; anything outside the safe https shape is refused before a connection opens. */
    private fun open(start: String, rangeStart: Long, ifRange: String?): Response {
        var target = start
        repeat(REDIRECTS + 1) { step ->
            val uri = runCatching { URI(target) }.getOrNull() ?: throw IOException("bad address")
            if (ModelLinks.isGoogleSignIn(uri)) throw PrivateRedirect()
            if (!targetAllowed(uri)) throw IOException("unsafe redirect")
            val response = try {
                http.open(target, rangeStart, ifRange)
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
            when (response.code) {
                200, 206 -> return Response(target, response)
                301, 302, 303, 307, 308 -> {
                    val location = response.location
                    response.close()
                    if (location == null || step == REDIRECTS) throw IOException("bad redirect")
                    val next = runCatching { uri.resolve(location) }.getOrNull() ?: throw IOException("bad redirect")
                    if (ModelLinks.isGoogleSignIn(next)) throw PrivateRedirect()
                    if (!targetAllowed(next)) throw IOException("unsafe redirect")
                    target = next.toString()
                }
                416 -> {
                    response.close()
                    throw RestartDownload()
                }
                else -> {
                    response.close()
                    // A busy or failing server may answer later: that waits and retries like a dropped connection.
                    if (response.code >= 500 || response.code == 408 || response.code == 429) throw IOException("server busy")
                    throw Refused()
                }
            }
        }
        throw IOException("too many redirects")
    }

    private class PrivateRedirect : IOException()
    private class Refused : IOException("server refused")

    private fun totalSize(response: LinkHttpResponse, offset: Long): Long? {
        if (response.code == 200) return response.contentLength
        return parseRange(response.contentRange)?.second ?: response.contentLength?.plus(offset)
    }

    /** The inclusive start and total size of bytes a-b/total. */
    private fun parseRange(value: String?): Pair<Long, Long?>? {
        val match = Regex("bytes (\\d+)-\\d+/(\\d+|\\*)").find(value ?: return null) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        val total = match.groupValues[2].takeIf { it != "*" }?.toLongOrNull()
        return start to total
    }

    /** Validates and hashes a resumable part. Only complete validated parts ever exist, but damage or a failed write is
     * still treated as a reason to restart rather than trusted. */
    private fun inspectPart(part: File, digest: MessageDigest): GgufProbe {
        val prefix = ByteArrayOutputStream()
        part.inputStream().buffered().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
                if (prefix.size() < HEADER_LIMIT) {
                    val keep = minOf(count, HEADER_LIMIT - prefix.size())
                    prefix.write(buffer, 0, keep)
                }
            }
        }
        return CustomGguf.inspect(prefix.toByteArray())
    }

    private fun problem(context: Context, why: LinkProblem, event: String, neededBytes: Long? = null): LinkDownloadResult {
        val area = if (why == LinkProblem.Space) ProblemArea.Storage else ProblemArea.SpeechModel
        val level = if (why == LinkProblem.Space) ProblemLevel.Error else ProblemLevel.Warn
        HexProblems.record(context, area, level, event)
        return LinkDownloadResult.Problem(why, neededBytes)
    }
}
