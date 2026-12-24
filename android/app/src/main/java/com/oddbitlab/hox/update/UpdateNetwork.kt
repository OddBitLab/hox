package com.oddbitlab.hox.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.oddbitlab.hox.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal fun hoxUserAgent() = "Hox/${BuildConfig.VERSION_NAME}"

internal object UpdateNetwork {
    private const val MANIFEST_LIMIT = 512 * 1024
    private const val REDIRECTS = 6

    /** The thread the last whole-file hash ran on, recorded for the test that hashing never runs on the
     * main thread. */
    @Volatile internal var lastHashThread: Thread? = null

    /** Fetches the canonical manifest first and the GitHub fallback only when that file itself cannot be fetched. */
    fun fetchManifest(): UpdateManifest? {
        if (!BuildConfig.UPDATES) return null
        var canonicalFetchFailed = false
        for (source in listOf(MANIFEST_URL, FALLBACK_MANIFEST_URL)) {
            if (source == FALLBACK_MANIFEST_URL && !canonicalFetchFailed) return null
            try {
                val body = getBytes(source, MANIFEST_LIMIT)
                val signature = getBytes("$source.sig", MANIFEST_LIMIT).decodeToString()
                when (val read = UpdateManifestParser.parseSigned(body, signature)) {
                    is ManifestRead.Ok -> return read.manifest
                    ManifestRead.Invalid -> return null
                }
            } catch (_: Exception) {
                if (source == MANIFEST_URL) canonicalFetchFailed = true
            }
        }
        return null
    }

    fun getBytes(address: String, limit: Int): ByteArray {
        open(address).use { response ->
            if (response.code != 200) throw IOException("server refused")
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = response.body.read(buffer)
                if (count < 0) break
                if (out.size() + count > limit) throw IOException("too large")
                out.write(buffer, 0, count)
            }
            return out.toByteArray()
        }
    }

    private class Response(val code: Int, val body: InputStream, private val connection: HttpsURLConnection) : AutoCloseable {
        override fun close() = connection.disconnect()
    }

    /** Opens an approved URL, following redirects by hand so every host is validated before it is contacted. */
    private fun open(start: String, rangeStart: Long = 0): Response {
        var target = start
        repeat(REDIRECTS + 1) { step ->
            val uri = URI(target)
            if (!approvedEndpoint(uri)) throw IOException("unapproved host")
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 45_000
            connection.setRequestProperty("User-Agent", hoxUserAgent())
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (rangeStart > 0) connection.setRequestProperty("Range", "bytes=$rangeStart-")
            when (val code = connection.responseCode) {
                200, 206 -> return Response(code, connection.inputStream, connection)
                301, 302, 303, 307, 308 -> {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    if (location == null || step == REDIRECTS) throw IOException("bad redirect")
                    val next = uri.resolve(location)
                    if (!approvedEndpoint(next)) throw IOException("unapproved redirect")
                    target = next.toString()
                }
                else -> {
                    connection.disconnect()
                    throw IOException("server refused")
                }
            }
        }
        throw IOException("too many redirects")
    }

    private fun approvedEndpoint(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.userInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        // Manifest files have fixed approved addresses. Listed downloads may redirect to GitHub or Hugging Face CDNs.
        return allowedDownloadUrl(uri.toString()) || allowedRedirectHost(host)
    }

    /** Resumable file download into [target]. Complete size and SHA-256 must match before it is treated as downloaded.
     * [noSpace] tells that false means the phone has too little room for it. */
    fun downloadFile(url: String, target: File, expectedSize: Long, expectedSha256: String,
                     noSpace: () -> Unit = {}, progress: (done: Long, total: Long) -> Unit = { _, _ -> }, cancelled: () -> Boolean = { false }): Boolean {
        val part = File(target.parentFile, target.name + ".part")
        target.parentFile?.mkdirs()
        var done = if (part.isFile) part.length() else 0L
        if (done > expectedSize) {
            part.delete()
            done = 0
        }
        // A part already at full size has nothing left to ask for (a server answers that range with 416) and needs no
        // more room: its hash decides.
        val response = if (done == expectedSize) null else {
            // The same space precheck the model downloads make, with their margin: a full disk ends the download here
            // rather than halfway through a write.
            if ((target.parentFile?.usableSpace ?: Long.MAX_VALUE) <= expectedSize - done + 8_000_000) {
                noSpace()
                return false
            }
            try {
                open(url, done)
            } catch (_: Exception) {
                return false
            }
        }
        try {
            response?.use {
                if (done > 0 && it.code != 206) {
                    part.delete()
                    done = 0
                    return false
                }
                if (done == 0L && it.code != 200) return false
                java.io.FileOutputStream(part, done > 0).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        if (cancelled()) return false
                        val count = it.body.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        done += count
                        if (done > expectedSize) {
                            part.delete()
                            return false
                        }
                        progress(done, expectedSize)
                    }
                    output.fd.sync()
                }
            }
            if (done != expectedSize) return false
            if (sha256(part) != expectedSha256) {
                part.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) return false
            return true
        } catch (_: IOException) {
            // A dropped connection or a full disk mid-transfer is an ordinary failed download, never a crash: the
            // partial file stays, so the next attempt resumes it. The caller maps false to its Failed state.
            return false
        }
    }

    fun sha256(file: File): String {
        lastHashThread = Thread.currentThread()
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Null when no network state is known, true on an unmetered non-roaming network, false when metered or roaming. */
internal fun freeNetworkForAutomaticUpdates(context: Context): Boolean? {
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return null
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return null
    if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
    val unmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    val notRoaming = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
    return unmetered && notRoaming
}
