package com.oddbitlab.hox.speech

import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

/** A model address the downloader may try. [url] is the normalized https address, while [original] is only for
 * the person's Open in Drive escape hatch; neither is ever written to the problem log. */
internal data class ModelLink(val original: String, val url: String, val drive: Boolean)

internal enum class LinkReject { NotHttps, BadAddress }
internal sealed interface LinkParse {
    data class Accepted(val link: ModelLink) : LinkParse
    data class Rejected(val why: LinkReject) : LinkParse
}

/** Paste-a-link parsing. Google Drive share forms become their direct download address, Hugging Face blob pages
 * become the file they show, and every other safe https address is tried unchanged. */
internal object ModelLinks {
    private const val DRIVE_DIRECT = "https://drive.usercontent.google.com/download?id=%s&export=download&confirm=t"

    fun parse(text: String): LinkParse {
        val original = text.trim()
        if (original.isEmpty()) return LinkParse.Rejected(LinkReject.BadAddress)
        val uri = runCatching { URI(original) }.getOrNull() ?: return LinkParse.Rejected(LinkReject.BadAddress)
        if (!uri.scheme.equals("https", ignoreCase = true)) return LinkParse.Rejected(LinkReject.NotHttps)
        if (!safe(uri)) return LinkParse.Rejected(LinkReject.BadAddress)
        val host = uri.host.lowercase(Locale.ROOT)
        var url = uri.toString()
        var drive = false
        if (host == "drive.google.com") {
            driveFileId(uri)?.let { id ->
                url = DRIVE_DIRECT.format(id)
                drive = true
            }
        }
        if (host == "huggingface.co") {
            url = url.replaceFirst("/blob/", "/resolve/")
        }
        val normalized = runCatching { URI(url) }.getOrNull() ?: return LinkParse.Rejected(LinkReject.BadAddress)
        if (!safe(normalized)) return LinkParse.Rejected(LinkReject.BadAddress)
        return LinkParse.Accepted(ModelLink(original, url, drive))
    }

    /** Drive's three share spellings. resourcekey stays irrelevant because the direct download form does not need it. */
    private fun driveFileId(uri: URI): String? {
        val path = uri.path.orEmpty()
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size >= 3 && parts[0] == "file" && parts[1] == "d") return parts[2].takeIf(::validDriveId)
        if (parts.firstOrNull() == "open" || parts.firstOrNull() == "uc") {
            return query(uri.rawQuery)["id"]?.takeIf(::validDriveId)
        }
        return null
    }

    private fun validDriveId(id: String) = id.length in 8..128 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

    private fun query(raw: String?): Map<String, String> {
        if (raw == null) return emptyMap()
        return raw.split('&').mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) return@mapNotNull null
            val key = urlDecode(part.substring(0, at))
            val value = urlDecode(part.substring(at + 1))
            if (key.isEmpty()) null else key to value
        }.toMap()
    }

    private fun urlDecode(text: String) = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)

    /** The redirect rule too: https on the default port, no user info, and never a numeric or local-only host. */
    fun safe(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") ?: return false
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) return false
        if (host.contains(':') || host.contains('[') || host.contains(']')) return false
        // Numeric hosts in every spelling (dotted quad, bare decimal, 0x-hex) are refused: all labels numeric
        // or hex-numeric, or a numeric/hex-numeric last label (no real TLD is numeric).
        val labels = host.split('.')
        if (labels.all(::numericLabel)) return false
        if (numericLabel(labels.last())) return false
        return true
    }

    private fun numericLabel(label: String): Boolean {
        if (label.isEmpty()) return false
        if (label.all { it in '0'..'9' }) return true
        if (!label.startsWith("0x")) return false
        val hex = label.substring(2)
        return hex.isNotEmpty() && hex.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /** Whether [address] is on the host a Drive link downloads from. */
    fun isDriveDownload(address: String): Boolean =
        runCatching { URI(address).host.equals(URI(DRIVE_DIRECT.format("")).host, ignoreCase = true) }.getOrDefault(false)

    fun isGoogleSignIn(uri: URI): Boolean =
        uri.host?.lowercase(Locale.ROOT)?.removeSuffix(".") == "accounts.google.com"

    /** A stable, privacy-safe key for the resumable part file. */
    fun partKey(url: String) = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(24)

    /** The model's display name: Content-Disposition first, then the address's last segment or host, then the variant.
     * It is display text only, so path characters and controls are stripped. */
    fun fileName(contentDisposition: String?, address: String, variant: String): String {
        val fromHeader = contentDisposition?.let(::headerName)
        val fromAddress = runCatching {
            val uri = URI(address)
            val last = uri.path.orEmpty().split('/').lastOrNull { it.isNotBlank() }
            val decoded = last?.let { urlDecode(it) }
            decoded
        }.getOrNull()
        return cleanFileName(fromHeader) ?: cleanFileName(fromAddress) ?: cleanFileName(variant) ?: "speech-model.gguf"
    }

    private fun headerName(header: String): String? {
        val star = Regex("(?:^|;)\\s*filename\\*\\s*=\\s*(?:UTF-8'')?\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)
        if (star != null) return urlDecode(star)
        Regex("(?:^|;)\\s*filename\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)?.let { return it }
        return Regex("(?:^|;)\\s*filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE)
            .find(header)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun cleanFileName(raw: String?): String? = raw
        ?.replace('\\', '/')
        ?.substringAfterLast('/')
        ?.replace(Regex("[\\p{C}]"), " ")
        ?.trim()
        ?.take(120)
        ?.ifBlank { null }
}
