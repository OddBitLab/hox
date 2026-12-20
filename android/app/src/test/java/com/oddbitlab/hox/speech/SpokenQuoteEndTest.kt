package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** A quote, bracket or guillemet that ends with its own sentence mark takes no extra full stop. */
class SpokenQuoteEndTest {
    private fun polished(text: String, language: DictationLanguage) = SpokenText.format(
        text, SpeechOptions(Style.Polished, language, clean = false, translate = false))

    @Test fun englishQuotesKeepTheirOwnSentenceMark() {
        val unchanged = listOf(
            "He said \"I'm coming.\"",
            "He asked \"Coming?\"",
            "He shouted \"Watch out!\"",
            "He said \"Wait…\"",
            "He said “I'm coming.”",
            "He said ‘I'm coming.’",
            "He said 'I'm coming.'",
            "He said (I'm coming.)",
            "He said « I'm coming. »",
            "He said «I'm coming.»",
        )
        for (sentence in unchanged) assertEquals(sentence, polished(sentence, DictationLanguage.English))
    }

    @Test fun frenchQuotesKeepTheirOwnSentenceMark() {
        for ((heard, written) in listOf(
            "Elle a dit : « Non, je reste. »" to "Elle a dit\u00A0: «\u00A0Non, je reste.\u00A0»",
            "Il a crié : « Attention ! »" to "Il a crié\u00A0: «\u00A0Attention\u202F!\u00A0»",
            "Il a demandé : « Tu viens ? »" to "Il a demandé\u00A0: «\u00A0Tu viens\u202F?\u00A0»",
            "Il a murmuré : « Attends… »" to "Il a murmuré\u00A0: «\u00A0Attends…\u00A0»",
            "Il a crié : « Attention!»" to "Il a crié\u00A0: «\u00A0Attention\u202F!\u00A0»",
            "Il a dit : \"Non, je reste.\"" to "Il a dit\u00A0: \"Non, je reste.\"",
            "Il a dit : “Non, je reste.”" to "Il a dit\u00A0: “Non, je reste.”",
            "Il a dit : ‘Non, je reste.’" to "Il a dit\u00A0: ‘Non, je reste.’",
            "Il a dit : (Non, je reste.)" to "Il a dit\u00A0: (Non, je reste.)",
        )) assertEquals(written, polished(heard, DictationLanguage.French))
    }

    @Test fun noBreakSpacesBeforeTheClosingGuillemetKeepTheirOwnSentenceMark() {
        for (space in listOf('\u00A0', '\u202F')) {
            assertEquals(
                "Il a crié\u00A0: «\u00A0Attention\u202F!\u00A0»",
                polished("Il a crié : « Attention !$space»", DictationLanguage.French),
            )
        }
    }

    @Test fun noBreakSpacesBeforeOtherClosingMarksKeepTheirOwnSentenceMark() {
        for (space in listOf('\u00A0', '\u202F')) {
            val english = listOf(
                "He said \"I'm coming.$space\"",
                "He said “I'm coming.$space”",
                "He said ‘I'm coming.$space’",
                "He said (I'm coming.$space)",
            )
            for (sentence in english) assertEquals(sentence, polished(sentence, DictationLanguage.English))
            for ((heard, written) in listOf(
                "Il a dit : \"Non, je reste.$space\"" to "Il a dit\u00A0: \"Non, je reste.$space\"",
                "Il a dit : “Non, je reste.$space”" to "Il a dit\u00A0: “Non, je reste.$space”",
                "Il a dit : ‘Non, je reste.$space’" to "Il a dit\u00A0: ‘Non, je reste.$space’",
                "Il a dit : (Non, je reste.$space)" to "Il a dit\u00A0: (Non, je reste.$space)",
            )) assertEquals(written, polished(heard, DictationLanguage.French))
        }
    }

    @Test fun aClosingMarkWithoutItsOwnSentenceMarkStillGetsAFullStop() {
        assertEquals("Il a dit «\u00A0non\u00A0».", polished("Il a dit « non »", DictationLanguage.French))
    }
}
