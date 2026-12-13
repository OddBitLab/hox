package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class WordReplacementsTest {
    @Test fun deesseToDsAppliesMidSentenceAndAtSentenceStart() {
        val options = SpeechOptions(Style.Verbatim, DictationLanguage.French, false, false,
            replacements = listOf(WordReplacement("déesse", "DS")))
        assertEquals("la DS est là", SpokenText.format("la déesse est là", options))
        assertEquals("DS est là", SpokenText.format("déesse est là", options))
        assertEquals("Déesse est là", SpokenText.format("Déesse est là", SpeechOptions(Style.Verbatim,
            DictationLanguage.French, false, false)))
    }
}
