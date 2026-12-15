package com.oddbitlab.hox.update

import org.json.JSONObject
import java.net.URI

internal const val MANIFEST_URL = "https://oddbitlab.com/update.json"
internal const val FALLBACK_MANIFEST_URL = "https://github.com/OddBitLab/hox/releases/latest/download/update.json"
internal const val UPDATE_PUBLIC_KEY_BASE64 = "C6UVFboQvhuLenla5RLuTwGM0sCFxlFR3pRJbD3jj6o="

internal enum class ChangeKind(val wire: String) {
    New("New"), Better("Better"), Fixed("Fixed"), Changed("Changed"), Worse("Worse or removed")
}

internal data class LocalizedChanges(val en: Map<String, List<String>>, val fr: Map<String, List<String>>) {
    fun language(french: Boolean) = (if (french) fr else en).entries.flatMap { (section, lines) ->
        lines.map { section to it }
    }
}

internal fun changeSections(sections: JSONObject?): Map<String, List<String>> {
    if (sections == null) return emptyMap()
    fun lines(name: String): List<String> {
        val array = sections.optJSONArray(name) ?: return emptyList()
        return List(array.length()) { array.getString(it).take(400) }.filter { it.isNotBlank() }
    }
    val out = linkedMapOf<String, List<String>>()
    fun put(name: String) {
        if (name.isNotBlank() && name !in out) lines(name).takeIf { it.isNotEmpty() }?.let { out[name] = it }
    }
    ChangeKind.entries.forEach { put(it.wire) }
    val keys = sections.keys()
    while (keys.hasNext()) put(keys.next())
    return out
}

internal data class PlatformUpdate(val platform: String, val version: String, val versionCode: Long, val url: String,
                                   val size: Long, val sha256: String, val minOs: String,
                                   val changelog: LocalizedChanges)
internal data class ModelVariant(val name: String, val platforms: List<String>, val minRamMb: Long,
                                 val url: String, val size: Long, val sha256: String)
internal data class EngineSpec(val architecture: String, val version: Int)
internal data class ModelUpdate(val id: String, val version: String, val engine: EngineSpec, val minAppVersion: String,
                                val betterEn: List<String>, val betterFr: List<String>, val variants: List<ModelVariant>)
internal data class UpdateManifest(val platforms: Map<String, PlatformUpdate>, val models: List<ModelUpdate>,
                                val betaPlatforms: Map<String, PlatformUpdate> = emptyMap(), val betaModels: List<ModelUpdate> = emptyList())

internal sealed interface ManifestRead {
    data class Ok(val manifest: UpdateManifest) : ManifestRead
    data object Invalid : ManifestRead
}

internal object UpdateManifestParser {
    @Volatile internal var debugError: Throwable? = null
    private val sha = Regex("[0-9a-f]{64}")
    private val platforms = setOf("android", "windows", "linux")

    fun parseSigned(manifestBytes: ByteArray, signatureText: String, key: ByteArray = Ed25519.publicKey): ManifestRead {
        val signature = runCatching { java.util.Base64.getDecoder().decode(signatureText.trim()) }.getOrNull() ?: return ManifestRead.Invalid
        if (!Ed25519.verify(signature, manifestBytes, key)) return ManifestRead.Invalid
        return parse(manifestBytes.decodeToString())
    }

    fun parse(text: String): ManifestRead = runCatching {
        val root = JSONObject(text)
        if (root.optInt("schema", -1) != 1) return ManifestRead.Invalid
        val platformsOut = linkedMapOf<String, PlatformUpdate>()
        parsePlatforms(root.optJSONObject("platforms"), platformsOut)
        val models = parseModels(root.optJSONArray("models") ?: org.json.JSONArray())
        val betaPlatformsOut = linkedMapOf<String, PlatformUpdate>()
        val betaModelsOut = mutableListOf<ModelUpdate>()
        val beta = root.optJSONObject("beta")
        if (beta != null) {
            parsePlatforms(beta.optJSONObject("platforms"), betaPlatformsOut)
            betaModelsOut.addAll(parseModels(beta.optJSONArray("models") ?: org.json.JSONArray()))
        }
        ManifestRead.Ok(UpdateManifest(platformsOut, models, betaPlatformsOut, betaModelsOut))
    }.onFailure { debugError = it }.getOrNull() ?: ManifestRead.Invalid

    private fun parsePlatforms(obj: JSONObject?, out: MutableMap<String, PlatformUpdate>) {
        if (obj == null) return
        for (platform in platforms) {
            val item = obj.optJSONObject(platform) ?: continue
            val parsed = runCatching {
                val version = item.getString("version")
                val code = item.getLong("version_code")
                val url = item.getString("url")
                val size = item.getLong("size")
                val digest = item.getString("sha256").lowercase()
                val minOs = item.opt("min_os")?.toString() ?: return@runCatching null
                if (version.isBlank() || code <= 0 || size <= 0 || !sha.matches(digest) || !allowedDownloadUrl(url)) null
                else PlatformUpdate(platform, version, code, url, size, digest, minOs, parseChanges(item.optJSONObject("changelog")))
            }.getOrNull()
            if (parsed != null) out[platform] = parsed
        }
    }

    private fun parseModels(array: org.json.JSONArray): MutableList<ModelUpdate> {
        val out = mutableListOf<ModelUpdate>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: return mutableListOf()
            val parsed = runCatching {
                val engine = item.getJSONObject("engine")
                val variantsArray = item.getJSONArray("variants")
                val variants = mutableListOf<ModelVariant>()
                for (v in 0 until variantsArray.length()) {
                    val raw = variantsArray.getJSONObject(v)
                    val ps = mutableListOf<String>()
                    val psArray = raw.getJSONArray("platforms")
                    for (p in 0 until psArray.length()) ps += psArray.getString(p)
                    val url = raw.getString("url")
                    val digest = raw.getString("sha256").lowercase()
                    if (ps.isEmpty() || ps.any { it !in platforms } || raw.getLong("size") <= 0 ||
                        !sha.matches(digest) || !allowedDownloadUrl(url)) return@runCatching null
                    variants += ModelVariant(raw.getString("name"), ps, raw.getLong("min_ram_mb"), url,
                        raw.getLong("size"), digest)
                }
                if (variants.isEmpty()) return@runCatching null
                val better = item.optJSONObject("what_is_better")
                fun betterList(lang: String): List<String> {
                    val value = better?.opt(lang) ?: return emptyList()
                    if (value is org.json.JSONArray) return List(value.length()) { value.getString(it) }
                    if (value is JSONObject) return value.keys().asSequence().flatMap { key ->
                        val lines = value.optJSONArray(key) ?: return@flatMap emptySequence()
                        List(lines.length()) { lines.getString(it) }.asSequence()
                    }.toList()
                    return emptyList()
                }
                val id = item.getString("id")
                if (!validVersion(item.getString("min_app_version"))) return@runCatching null
                ModelUpdate(id, item.getString("version"), EngineSpec(engine.getString("architecture"), engine.getInt("version")),
                    item.getString("min_app_version"), betterList("en"), betterList("fr"), variants)
            }.onFailure { debugError = it }.getOrNull()
            if (parsed != null) out += parsed else return mutableListOf()
        }
        return out
    }

    private fun parseChanges(obj: JSONObject?): LocalizedChanges =
        LocalizedChanges(changeSections(obj?.optJSONObject("en")), changeSections(obj?.optJSONObject("fr")))
}

internal fun validVersion(version: String) = version.matches(Regex("[0-9]+(\\.[0-9]+){0,3}([-+][A-Za-z0-9._-]+)?"))

/** Numeric semver-like comparison, ignoring suffixes after the numeric parts. Positive means [left] is newer. */
internal fun compareVersions(left: String, right: String): Int {
    fun parts(value: String) = value.substringBefore('-').substringBefore('+').split('.').map { it.toLongOrNull() ?: 0L }
    val a = parts(left); val b = parts(right)
    for (index in 0 until maxOf(a.size, b.size)) {
        val diff = (a.getOrElse(index) { 0L }) - (b.getOrElse(index) { 0L })
        if (diff != 0L) return if (diff > 0) 1 else -1
    }
    return 0
}

internal fun allowedDownloadUrl(address: String): Boolean = runCatching {
    val uri = URI(address)
    if (uri.scheme != "https" || uri.userInfo != null || uri.host == null) return@runCatching false
    val host = uri.host.lowercase()
    val path = uri.rawPath.orEmpty()
    when (host) {
        "oddbitlab.com" -> true
        "github.com" -> path.startsWith("/OddBitLab/")
        "huggingface.co" -> path.startsWith("/OddBitLab/")
        else -> false
    }
}.getOrDefault(false)

/** Hosts a GitHub release asset redirect may use after the listed github.com URL. */
internal fun allowedRedirectHost(host: String): Boolean {
    val h = host.lowercase()
    return h == "github.com" || h == "objects.githubusercontent.com" || h == "release-assets.githubusercontent.com" ||
        h == "huggingface.co" || h.endsWith(".huggingface.co") || h == "oddbitlab.com"
}

internal fun normalizeWords(text: String) = text.lowercase()
    .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
    .split(Regex("\\s+")).filter { it.isNotBlank() }

/** Levenshtein word error rate: substitutions + insertions + deletions divided by expected words. */
internal fun wordErrorRate(expected: String, actual: String): Double {
    val a = normalizeWords(expected); val b = normalizeWords(actual)
    if (a.isEmpty()) return if (b.isEmpty()) 0.0 else 1.0
    var previous = IntArray(b.size + 1) { it }
    for (i in 1..a.size) {
        val current = IntArray(b.size + 1)
        current[0] = i
        for (j in 1..b.size) {
            current[j] = minOf(previous[j] + 1, current[j - 1] + 1,
                previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        previous = current
    }
    return previous[b.size].toDouble() / a.size
}

internal fun chooseVariant(model: ModelUpdate, platform: String, ramMb: Long) =
    model.variants.filter { platform in it.platforms && it.minRamMb <= ramMb }.maxByOrNull { it.size }

internal fun modelFit(model: ModelUpdate, appVersion: String, ramMb: Long, platform: String,
                      supportedArchitectures: Set<String>, supportedEngineVersion: Int): ModelFit {
    if (model.engine.architecture !in supportedArchitectures || model.engine.version > supportedEngineVersion ||
        compareVersions(model.minAppVersion, appVersion) > 0) return ModelFit.NeedsAppUpdate
    val variant = chooseVariant(model, platform, ramMb) ?: return ModelFit.NoSuitableVariant
    return ModelFit.CanUse(variant)
}

internal sealed interface ModelFit {
    data class CanUse(val variant: ModelVariant) : ModelFit
    data object NeedsAppUpdate : ModelFit
    data object NoSuitableVariant : ModelFit
}
