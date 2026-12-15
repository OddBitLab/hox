package com.oddbitlab.hox.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateManifestTest {
    private fun signedManifest(body: String): Triple<ByteArray, String, ByteArray> {
        val generator = KeyPairGenerator.getInstance("Ed25519")
        val pair = generator.generateKeyPair()
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(pair.private)
        signer.update(body.toByteArray())
        val rawPublic = pair.public.encoded.copyOfRange(pair.public.encoded.size - 32, pair.public.encoded.size)
        return Triple(body.toByteArray(), Base64.getEncoder().encodeToString(signer.sign()), rawPublic)
    }

    private val baseBody = """
      {"schema":1,"platforms":{"android":{"version":"0.4.0","version_code":34,"url":"https://github.com/OddBitLab/hox/releases/download/v0.4.0/hox.apk","size":1000,"sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","min_os":31,"changelog":{"en":{"New":["One"]},"fr":{"New":["Un"]}}}},
      "models":[{"id":"mox","version":"2.1.0","engine":{"architecture":"cohere_v2","version":1},"min_app_version":"0.3.17","what_is_better":{"en":["Better words"],"fr":["Mieux"]},"variants":[{"name":"phone-q4_0","platforms":["android"],"min_ram_mb":2048,"url":"https://huggingface.co/OddBitLab/mox/resolve/main/mox.gguf","size":2000,"sha256":"abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789"}]}],
      "beta":{"platforms":{"android":{"version":"0.4.1","version_code":35,"url":"https://oddbitlab.com/hox-beta.apk","size":1000,"sha256":"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef","min_os":31}}},"unknown":"ignored"}
    """.trimIndent()

    @Test fun validSignedManifestParsesPlatformsModelsAndBeta() {
        val (body, signature, key) = signedManifest(baseBody)
        val read = UpdateManifestParser.parseSigned(body, signature, key)
        assertTrue(UpdateManifestParser.debugError?.toString() ?: "no parse error", read is ManifestRead.Ok)
        val manifest = (read as ManifestRead.Ok).manifest
        assertEquals("0.4.0", manifest.platforms.getValue("android").version)
        assertEquals(listOf("New" to "One"), manifest.platforms.getValue("android").changelog.language(false))
        assertEquals("mox", manifest.models.single().id)
        assertEquals("phone-q4_0", manifest.models.single().variants.single().name)
        assertEquals(35, manifest.betaPlatforms.getValue("android").versionCode)
    }

    @Test fun badOrMissingSignatureIsRejected() {
        val (body, signature, key) = signedManifest(baseBody)
        assertTrue(UpdateManifestParser.parseSigned(body, signature.dropLast(4) + "AAAA", key) is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parseSigned(body, "not base64", key) is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parseSigned(body, "", key) is ManifestRead.Invalid)
    }

    @Test fun unknownFieldsAreIgnoredAndMalformedManifestRejected() {
        val (body, signature, key) = signedManifest(baseBody.replace("\"schema\":1", "\"schema\":1,\"future\":{\"x\":1}"))
        assertTrue(UpdateManifestParser.parseSigned(body, signature, key) is ManifestRead.Ok)
        assertTrue(UpdateManifestParser.parse("not json") is ManifestRead.Invalid)
        assertTrue(UpdateManifestParser.parse("{\"schema\":2}") is ManifestRead.Invalid)
    }

    @Test fun unknownChangelogSectionsAreKeptForTheUpdateCard() {
        val withUnknown = baseBody.replace("\"New\":[\"One\"]", "\"New\":[\"One\"],\"Future section\":[\"Ahead\"]")
        val read = UpdateManifestParser.parse(withUnknown)
        assertTrue(read is ManifestRead.Ok)
        val changes = (read as ManifestRead.Ok).manifest.platforms.getValue("android").changelog.language(false)
        assertTrue(("Future section" to "Ahead") in changes)
    }

    @Test fun onlyApprovedDownloadHostsAreAccepted() {
        assertTrue(allowedDownloadUrl("https://oddbitlab.com/update.apk"))
        assertTrue(allowedDownloadUrl("https://github.com/OddBitLab/hox/releases/download/v1/x.apk"))
        assertTrue(allowedDownloadUrl("https://huggingface.co/OddBitLab/mox/resolve/main/mox.gguf"))
        assertFalse(allowedDownloadUrl("https://example.com/OddBitLab/hox"))
        assertFalse(allowedDownloadUrl("https://github.com/other/hox/releases/download/v1/x.apk"))
        assertFalse(allowedDownloadUrl("http://oddbitlab.com/update.apk"))
    }

    @Test fun versionsCompareNumerically() {
        assertTrue(compareVersions("0.4.0", "0.3.17") > 0)
        assertTrue(compareVersions("3.8.1", "3.9.0") < 0)
        assertEquals(0, compareVersions("3.9", "3.9.0"))
    }

    @Test fun modelFitChoosesBestVariantAndGatesCapability() {
        val (body, _, _) = signedManifest(baseBody)
        val model = UpdateManifestParser.parse(body.decodeToString()).let { (it as ManifestRead.Ok).manifest.models.single() }
        val fit = modelFit(model, "0.3.17", 4096, "android", setOf("cohere_v2"), 1)
        assertTrue(fit is ModelFit.CanUse)
        assertEquals("phone-q4_0", (fit as ModelFit.CanUse).variant.name)
        assertTrue(modelFit(model, "0.1.0", 4096, "android", setOf("cohere_v2"), 1) is ModelFit.NeedsAppUpdate)
        assertTrue(modelFit(model, "0.3.17", 1024, "android", setOf("cohere_v2"), 1) is ModelFit.NoSuitableVariant)
        assertTrue(modelFit(model, "0.3.17", 4096, "android", setOf("whisper"), 1) is ModelFit.NeedsAppUpdate)
    }

    @Test fun wordErrorRateCountsWordEdits() {
        assertEquals(0.0, wordErrorRate("And so my fellow Americans", "and so, my fellow americans"), 0.0001)
        assertEquals(0.25, wordErrorRate("one two three four", "one two three"), 0.0001)
        assertEquals(0.25, wordErrorRate("one two three four", "one wrong three four"), 0.0001)
    }
    @Test fun redirectHostsAreLimitedToApprovedCdns() {
        assertTrue(allowedRedirectHost("objects.githubusercontent.com"))
        assertTrue(allowedRedirectHost("release-assets.githubusercontent.com"))
        assertTrue(allowedRedirectHost("cdn-lfs.huggingface.co"))
        assertFalse(allowedRedirectHost("example.com"))
    }

    @Test fun modelTrialRequiresTextAccuracyAndTimeBudget() {
        assertTrue(ModelUpdateJob.trialOutcome(ModelUpdateJob.EXPECTED_TEXT, 10_000))
        assertFalse(ModelUpdateJob.trialOutcome("completely different words", 10_000))
        assertFalse(ModelUpdateJob.trialOutcome(ModelUpdateJob.EXPECTED_TEXT, ModelUpdateJob.TIME_BUDGET_MS + 1))
        assertFalse(ModelUpdateJob.trialOutcome(null, 10_000))
    }

}
