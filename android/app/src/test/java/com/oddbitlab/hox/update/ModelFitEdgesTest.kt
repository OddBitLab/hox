package com.oddbitlab.hox.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Boundaries of the model-offer rules: which variant fits a phone, when the app must update first, and the
 * word error rate the model update trial is judged on. */
class ModelFitEdgesTest {
    private val sha = "0123456789abcdef".repeat(4)

    private fun variant(name: String, platforms: List<String> = listOf("android"), minRamMb: Long = 2048, size: Long = 100) =
        ModelVariant(name, platforms, minRamMb, "https://huggingface.co/OddBitLab/mox/resolve/main/$name.gguf", size, sha)

    private fun model(variants: List<ModelVariant>, architecture: String = "cohere_v2", engineVersion: Int = 1,
                      minAppVersion: String = "0.3.17") =
        ModelUpdate("mox", "2.1.0", EngineSpec(architecture, engineVersion), minAppVersion,
            emptyList(), emptyList(), variants)

    @Test fun chooseVariantTakesTheLargestFileThatFitsThePhone() {
        val small = variant("small", minRamMb = 2048, size = 100)
        val large = variant("large", minRamMb = 4096, size = 200)
        val windows = variant("windows", platforms = listOf("windows"), minRamMb = 0, size = 300)
        val m = model(listOf(small, large, windows))
        assertEquals(large, chooseVariant(m, "android", 4096))
        assertEquals(small, chooseVariant(m, "android", 2048)) // the 4096 Mb variant needs more RAM
        assertEquals(small, chooseVariant(m, "android", 3000))
        assertNull(chooseVariant(m, "android", 1024))
        assertEquals(windows, chooseVariant(m, "windows", 1024))
        assertNull(chooseVariant(m, "linux", 8192))
        // The RAM boundary is inclusive.
        assertEquals(large, chooseVariant(m, "android", 4096))
    }

    @Test fun chooseVariantKeepsTheFirstOfTwoEqualSizes() {
        val first = variant("first", size = 100)
        val second = variant("second", size = 100)
        assertEquals(first, chooseVariant(model(listOf(first, second)), "android", 4096))
    }

    @Test fun modelFitNeedsASupportedEngineAndAppVersionFirst() {
        val m = model(listOf(variant("phone")))
        assertTrue(modelFit(m, "0.3.17", 4096, "android", setOf("cohere_v2"), 1) is ModelFit.CanUse)
        // The engine version boundary is inclusive; one above it needs an app update.
        assertTrue(modelFit(m, "0.3.17", 4096, "android", setOf("cohere_v2"), 0) is ModelFit.NeedsAppUpdate)
        assertTrue(modelFit(m, "0.3.17", 4096, "android", setOf("whisper"), 1) is ModelFit.NeedsAppUpdate)
        // The app version boundary is inclusive too.
        assertTrue(modelFit(model(listOf(variant("phone")), minAppVersion = "0.3.18"),
            "0.3.17", 4096, "android", setOf("cohere_v2"), 1) is ModelFit.NeedsAppUpdate)
        assertTrue(modelFit(model(listOf(variant("phone")), minAppVersion = "0.3.17"),
            "0.3.17", 4096, "android", setOf("cohere_v2"), 1) is ModelFit.CanUse)
    }

    @Test fun modelFitReportsWhenNoVariantFitsThePhone() {
        val m = model(listOf(variant("phone", minRamMb = 4096)))
        assertTrue(modelFit(m, "0.3.17", 2048, "android", setOf("cohere_v2"), 1) is ModelFit.NoSuitableVariant)
        assertTrue(modelFit(m, "0.3.17", 4096, "android", setOf("cohere_v2"), 1) is ModelFit.CanUse)
        assertTrue(modelFit(m, "0.3.17", 4096, "windows", setOf("cohere_v2"), 1) is ModelFit.NoSuitableVariant)
        // The capability gates win over the variant check.
        assertTrue(modelFit(m, "0.1.0", 2048, "windows", setOf("whisper"), 1) is ModelFit.NeedsAppUpdate)
    }

    @Test fun wordErrorRateHandlesEmptyAndPunctuationOnlyInput() {
        assertEquals(0.0, wordErrorRate("", ""), 0.0001)
        assertEquals(1.0, wordErrorRate("", "hello"), 0.0001)
        assertEquals(1.0, wordErrorRate("hello", ""), 0.0001)
        assertEquals(0.0, wordErrorRate("!!!", "???"), 0.0001)
        assertEquals(1.0, wordErrorRate("!!!", "hello"), 0.0001)
    }

    @Test fun wordErrorRateIgnoresCaseAndPunctuationButNotAccents() {
        assertEquals(0.0, wordErrorRate("Hello, World!", "hello world"), 0.0001)
        assertEquals(0.5, wordErrorRate("très bien", "tres bien"), 0.0001)
        assertEquals(0.0, wordErrorRate("call 911", "call 911"), 0.0001)
        assertEquals(0.5, wordErrorRate("call 911", "call 912"), 0.0001)
    }

    @Test fun wordErrorRateCountsEditsAgainstTheExpectedWords() {
        assertEquals(1.0 / 3.0, wordErrorRate("one two three", "one two three four"), 0.0001)
        assertEquals(2.0 / 3.0, wordErrorRate("one two three", "one three four"), 0.0001)
    }
}
