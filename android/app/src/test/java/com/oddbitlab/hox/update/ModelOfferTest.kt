package com.oddbitlab.hox.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Mox offer a manifest model becomes: never on a processor Hox itself calls too old (the download button
 * would sit there dead and silent), never what is installed, never a version not newer than the installed one. */
class ModelOfferTest {
    private val variant = ModelVariant("mox-nano", listOf("android"), 1_000,
        "https://huggingface.co/OddBitLab/mox/resolve/main/mox.gguf", 253_146_688, "a".repeat(64))
    private val model = ModelUpdate("mox", "2.1.0", EngineSpec("cohere_v2", 1), "0.0.1",
        emptyList(), emptyList(), listOf(variant))

    @Test fun noOfferOnAProcessorHoxCallsTooOld() {
        assertNull("the download button would be dead on this processor",
            modelOfferFor(model, installedVersion = "2.0.0", ramMb = 8_000, appVersion = "0.3.23",
                supported = false, installedSha256s = emptySet()))
    }

    @Test fun anOfferIsCreatedWhenTheModelIsNewerAndFits() {
        val offer = modelOfferFor(model, installedVersion = "2.0.0", ramMb = 8_000, appVersion = "0.3.23",
            supported = true, installedSha256s = emptySet())
        assertEquals(variant, offer?.variant)
        assertEquals(false, offer?.needsAppUpdate)
    }

    @Test fun noOfferForWhatIsInstalledOrNotNewer() {
        assertNull("the same version is not an update",
            modelOfferFor(model, installedVersion = "2.1.0", ramMb = 8_000, appVersion = "0.3.23",
                supported = true, installedSha256s = emptySet()))
        assertNull("the exact file is already here",
            modelOfferFor(model, installedVersion = "2.0.0", ramMb = 8_000, appVersion = "0.3.23",
                supported = true, installedSha256s = setOf("a".repeat(64))))
        assertNull("no variant fits this RAM",
            modelOfferFor(model, installedVersion = "2.0.0", ramMb = 500, appVersion = "0.3.23",
                supported = true, installedSha256s = emptySet()))
    }

    @Test fun aModelNeedingANewerAppStillOffersTheAppUpdate() {
        val needsApp = model.copy(minAppVersion = "9.9.9")
        val offer = modelOfferFor(needsApp, installedVersion = "2.0.0", ramMb = 8_000, appVersion = "0.3.23",
            supported = true, installedSha256s = emptySet())
        assertTrue(offer?.needsAppUpdate == true)
    }
}