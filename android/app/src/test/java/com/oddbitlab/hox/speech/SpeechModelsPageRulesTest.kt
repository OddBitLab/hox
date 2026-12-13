package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Display rules for the redesigned Speech models page. */
class SpeechModelsPageRulesTest {
    @Test fun ggufEndingsAreHiddenCaseInsensitively() {
        assertEquals("phone-model", modelTitle("phone-model.gguf"))
        assertEquals("phone-model", modelTitle("phone-model.GGUF"))
        assertEquals("phone-model", modelTitle("phone-model.GgUf"))
        assertEquals("phone-model.bin", modelTitle("phone-model.bin"))
    }

    @Test fun variantsReadAsKindsRatherThanHeaderKeys() {
        assertEquals("Cohere 2.0 Nano", readableVariant("cohere-transcribe-2.0-nano"))
        assertEquals("Mox-\u200Bv2-\u200Bphone_\u200Bbetter", breakable("Mox-v2-phone_better"))
        assertEquals("My model", breakable("My model"))
    }

    @Test fun renameNamesTrimAndStayWithinSixtyCharacters() {
        assertTrue(validModelName("  phone model  "))
        assertTrue(validModelName("x".repeat(60)))
        assertFalse(validModelName("   "))
        assertFalse(validModelName("x".repeat(61)))
    }
}
