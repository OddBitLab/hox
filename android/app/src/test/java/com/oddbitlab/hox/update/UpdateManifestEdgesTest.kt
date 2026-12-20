package com.oddbitlab.hox.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Edge cases of the signed update manifest's parsing rules: version strings, download addresses, changelog
 * sections, and the manifest shapes that must be refused or skipped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateManifestEdgesTest {
    private val sha = "0123456789abcdef".repeat(4)

    private fun platform(version: String = "0.4.0", code: Long = 34, url: String = "https://oddbitlab.com/hox.apk",
                         size: Long = 1000, digest: String = sha, minOs: String? = "31"): JSONObject =
        JSONObject().put("version", version).put("version_code", code).put("url", url).put("size", size)
            .put("sha256", digest).apply { if (minOs != null) put("min_os", minOs) }

    private fun variant(name: String = "phone-q4_0", platforms: JSONArray = JSONArray().put("android"),
                        minRamMb: Long = 2048, url: String = "https://huggingface.co/OddBitLab/mox/resolve/main/mox.gguf",
                        size: Long = 2000, digest: String = sha): JSONObject =
        JSONObject().put("name", name).put("platforms", platforms).put("min_ram_mb", minRamMb)
            .put("url", url).put("size", size).put("sha256", digest)

    private fun model(id: String = "mox", version: String = "2.1.0", minApp: String = "0.3.17",
                      architecture: String = "cohere_v2", engineVersion: Int = 1,
                      variants: JSONArray = JSONArray().put(variant())): JSONObject =
        JSONObject().put("id", id).put("version", version)
            .put("engine", JSONObject().put("architecture", architecture).put("version", engineVersion))
            .put("min_app_version", minApp).put("variants", variants)

    private fun manifest(platforms: JSONObject, models: JSONArray = JSONArray(), beta: JSONObject? = null): String =
        JSONObject().put("schema", 1).put("platforms", platforms).put("models", models)
            .apply { if (beta != null) put("beta", beta) }.toString()

    @Test fun validVersionTakesNumericDottedVersionsWithOneSuffix() {
        assertTrue(validVersion("0.3.22"))
        assertTrue(validVersion("1"))
        assertTrue(validVersion("1.2.3.4"))
        assertTrue(validVersion("1.2-rc1"))
        assertTrue(validVersion("1.2+build.5"))
        assertTrue(validVersion("01.2"))
        assertFalse(validVersion(""))
        assertFalse(validVersion("v1"))
        assertFalse(validVersion("1."))
        assertFalse(validVersion(".1"))
        assertFalse(validVersion("1.2.3.4.5"))
        assertFalse(validVersion("1.2-"))
        // One suffix only: a second marker after the first suffix does not match.
        assertFalse(validVersion("1.2-rc.1+build"))
    }

    @Test fun compareVersionsIsNumericAndIgnoresSuffixes() {
        assertTrue(compareVersions("0.3.22", "0.3.9") > 0) // numeric, not lexicographic
        assertTrue(compareVersions("10.0", "9.9") > 0)
        assertEquals(0, compareVersions("1.0-beta", "1.0"))
        assertEquals(0, compareVersions("1.0+build5", "1.0"))
        assertEquals(0, compareVersions("1.0-rc1", "1.0-rc2"))
        assertEquals(0, compareVersions("1", "1.0.0.0"))
        assertTrue(compareVersions("1.2", "1.2.0.1") < 0)
        assertTrue(compareVersions("1.2.0.1", "1.2") > 0)
        assertEquals(0, compareVersions("", ""))
        assertTrue(compareVersions("", "1") < 0)
    }

    @Test fun compareVersionsReadsANonNumericPartAsZero() {
        // Characterization: manifests carry validVersion strings; a non-numeric part would count as 0.
        assertEquals(0, compareVersions("1.x", "1.0"))
        assertTrue(compareVersions("1.x", "1.1") < 0)
    }

    @Test fun downloadUrlsRefuseUserInfoNonHttpsAndUnlistedHosts() {
        assertFalse(allowedDownloadUrl("https://user@oddbitlab.com/hox.apk"))
        assertFalse(allowedDownloadUrl("http://oddbitlab.com/hox.apk"))
        assertFalse(allowedDownloadUrl("ftp://oddbitlab.com/hox.apk"))
        assertFalse(allowedDownloadUrl("https://oddbitlab.com.evil.com/hox.apk"))
        assertFalse(allowedDownloadUrl("https://eviloddbitlab.com/hox.apk"))
        assertFalse(allowedDownloadUrl("https://github.com/other/hox/releases/download/v1/x.apk"))
        assertFalse(allowedDownloadUrl("https://huggingface.co/other/mox.gguf"))
        assertFalse(allowedDownloadUrl("https:///x.apk"))
        assertFalse(allowedDownloadUrl(""))
        assertFalse(allowedDownloadUrl("not a url"))
        // The scheme and host comparison is case-sensitive, so odd casing fails closed.
        assertFalse(allowedDownloadUrl("HTTPS://ODDBITLAB.COM/hox.apk"))
        // No port check: the approved host on its default port is still the approved host.
        assertTrue(allowedDownloadUrl("https://oddbitlab.com:443/hox.apk"))
        // The GitHub rule needs the org path with its trailing slash.
        assertFalse(allowedDownloadUrl("https://github.com/OddBitLab"))
        assertTrue(allowedDownloadUrl("https://github.com/OddBitLab/"))
    }

    @Test fun redirectHostsAreExactNamesOrHuggingFaceSubdomains() {
        assertTrue(allowedRedirectHost("GITHUB.COM"))
        assertTrue(allowedRedirectHost("huggingface.co"))
        assertTrue(allowedRedirectHost("cdn.huggingface.co"))
        assertTrue(allowedRedirectHost("oddbitlab.com"))
        assertFalse(allowedRedirectHost("github.com.evil.com"))
        assertFalse(allowedRedirectHost("notgithub.com"))
        assertFalse(allowedRedirectHost("evilhuggingface.co"))
        assertFalse(allowedRedirectHost(""))
    }

    @Test fun changeSectionsDropsBlankLinesTruncatesAndKeepsUnknownSections() {
        assertEquals(emptyMap<String, List<String>>(), changeSections(null))
        val sections = JSONObject()
            .put("New", JSONArray().put("One").put("").put("   ").put("Two"))
            .put("Fixed", JSONArray().put("x".repeat(500)))
            .put("Future section", JSONArray().put("Ahead"))
            .put("NotAList", "just a string")
        val out = changeSections(sections)
        assertEquals(listOf("One", "Two"), out["New"])
        assertEquals(400, out["Fixed"]?.single()?.length)
        assertEquals(listOf("Ahead"), out["Future section"])
        assertFalse("NotAList" in out)
    }

    @Test fun changeSectionsListsTheKnownKindsFirst() {
        val sections = JSONObject().put("Fixed", JSONArray().put("f")).put("New", JSONArray().put("n"))
        assertEquals(listOf("New", "Fixed"), changeSections(sections).keys.toList())
    }

    @Test fun localizedChangesPickTheRequestedLanguage() {
        val changes = LocalizedChanges(
            en = linkedMapOf("New" to listOf("One"), "Fixed" to listOf("Two")),
            fr = linkedMapOf("New" to listOf("Un")))
        assertEquals(listOf("New" to "One", "Fixed" to "Two"), changes.language(false))
        assertEquals(listOf("New" to "Un"), changes.language(true))
    }

    @Test fun parseSkipsABadPlatformAndKeepsTheOthers() {
        val platforms = JSONObject()
            .put("android", platform())
            .put("windows", platform(digest = "not-a-sha"))
            .put("linux", platform(code = 0))
        val read = UpdateManifestParser.parse(manifest(platforms))
        assertTrue(read is ManifestRead.Ok)
        assertEquals(setOf("android"), (read as ManifestRead.Ok).manifest.platforms.keys)
    }

    @Test fun parseAcceptsAnUppercaseSha256AndStoresItLowercase() {
        val platforms = JSONObject().put("android", platform(digest = sha.uppercase()))
        val read = UpdateManifestParser.parse(manifest(platforms))
        assertTrue(read is ManifestRead.Ok)
        assertEquals(sha, (read as ManifestRead.Ok).manifest.platforms.getValue("android").sha256)
    }

    @Test fun parseSkipsAPlatformWithAMissingMinOs() {
        val platforms = JSONObject().put("android", platform(minOs = null))
        val read = UpdateManifestParser.parse(manifest(platforms))
        assertTrue(read is ManifestRead.Ok)
        assertTrue((read as ManifestRead.Ok).manifest.platforms.isEmpty())
    }

    @Test fun parseDropsEveryModelWhenOneModelIsBad() {
        // Characterization: models are all-or-nothing, unlike platforms, which are skipped one by one.
        val good = model()
        val bad = model(id = "other", variants = JSONArray().put(variant(platforms = JSONArray())))
        val read = UpdateManifestParser.parse(manifest(JSONObject(), JSONArray().put(good).put(bad)))
        assertTrue(read is ManifestRead.Ok)
        assertTrue((read as ManifestRead.Ok).manifest.models.isEmpty())
        val onlyGood = UpdateManifestParser.parse(manifest(JSONObject(), JSONArray().put(good)))
        assertEquals(1, (onlyGood as ManifestRead.Ok).manifest.models.size)
        // A non-object entry in the models array voids the whole list too.
        val mixed = UpdateManifestParser.parse(manifest(JSONObject(), JSONArray().put(good).put("not an object")))
        assertTrue((mixed as ManifestRead.Ok).manifest.models.isEmpty())
    }

    @Test fun parseRefusesModelsWithBadFields() {
        fun modelsOf(vararg models: JSONObject): List<ModelUpdate> {
            val array = JSONArray()
            models.forEach { array.put(it) }
            val read = UpdateManifestParser.parse(manifest(JSONObject(), array))
            assertTrue(read is ManifestRead.Ok)
            return (read as ManifestRead.Ok).manifest.models
        }
        assertEquals(1, modelsOf(model()).size)
        assertTrue(modelsOf(model(minApp = "v0.3")).isEmpty())
        assertTrue(modelsOf(model(variants = JSONArray().put(variant(size = 0)))).isEmpty())
        assertTrue(modelsOf(model(variants = JSONArray().put(variant(url = "https://evil.example/m.gguf")))).isEmpty())
        assertTrue(modelsOf(model(variants = JSONArray().put(variant(platforms = JSONArray().put("ios"))))).isEmpty())
        assertTrue(modelsOf(model(variants = JSONArray())).isEmpty())
    }

    @Test fun parseReadsWhatIsBetterAsLinesOrSections() {
        val lines = model().put("what_is_better",
            JSONObject().put("en", JSONArray().put("Better words")).put("fr", JSONArray().put("Mieux")))
        val sections = model(id = "mox-2").put("what_is_better",
            JSONObject().put("en", JSONObject().put("New", JSONArray().put("One").put("Two"))))
        val plain = model(id = "mox-3").put("what_is_better", "just a string")
        val read = UpdateManifestParser.parse(manifest(JSONObject(), JSONArray().put(lines).put(sections).put(plain)))
        val models = (read as ManifestRead.Ok).manifest.models
        assertEquals(3, models.size)
        assertEquals(listOf("Better words"), models[0].betterEn)
        assertEquals(listOf("Mieux"), models[0].betterFr)
        assertEquals(listOf("One", "Two"), models[1].betterEn)
        assertEquals(emptyList<String>(), models[1].betterFr)
        assertEquals(emptyList<String>(), models[2].betterEn)
    }

    @Test fun parseRejectsMissingSchemaAndNonJson() {
        assertTrue(UpdateManifestParser.parse("") is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parse("not json") is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parse("{}") is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parse("{\"schema\":2}") is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parse("{\"schema\":1}") is ManifestRead.Ok)
    }

    @Test fun parseReadsBetaPlatformsAndModels() {
        val beta = JSONObject()
            .put("platforms", JSONObject().put("android", platform(version = "0.4.1", code = 35)))
            .put("models", JSONArray().put(model(id = "mox-beta")))
        val read = UpdateManifestParser.parse(manifest(JSONObject(), beta = beta))
        val manifest = (read as ManifestRead.Ok).manifest
        assertEquals(35L, manifest.betaPlatforms.getValue("android").versionCode)
        assertEquals(listOf("mox-beta"), manifest.betaModels.map { it.id })
        assertTrue(manifest.platforms.isEmpty())
        assertTrue(manifest.models.isEmpty())
        // No beta section at all: both beta collections stay empty.
        val stable = UpdateManifestParser.parse(manifest(JSONObject().put("android", platform())))
        assertTrue((stable as ManifestRead.Ok).manifest.betaPlatforms.isEmpty())
        assertTrue((stable as ManifestRead.Ok).manifest.betaModels.isEmpty())
    }
}
