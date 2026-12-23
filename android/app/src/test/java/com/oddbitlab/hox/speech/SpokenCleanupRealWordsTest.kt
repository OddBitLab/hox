package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Clean up takes out hesitations and stutters, never a number said twice or a word that looks like a hesitation. */
class SpokenCleanupRealWordsTest {
    private fun whole(text: String, language: DictationLanguage) =
        SpokenText.format(text, SpeechOptions(style = Style.Polished, spoken = language, clean = true, translate = false))
    private fun en(expected: String, text: String) {
        assertEquals(expected, SpokenCleanup.clean(text, "en"))
        assertEquals(expected, whole(text, DictationLanguage.English))
    }
    private fun es(expected: String, text: String) {
        assertEquals(expected, SpokenCleanup.clean(text, "es"))
        assertEquals(expected, whole(text, DictationLanguage.Spanish))
    }

    @Test fun aNumberSaidTwiceStays() {
        for (text in listOf("My code is 12 34 12 34.", "Dial 555 555 now.", "It is 06 12 06 12.", "Take A1 B2 A1 B2.",
            "Press 1 and 1 and 2.")) en(text, text)
        for (text in listOf("My code is one two one two.", "Say twenty-one zero twenty-one zero.",
            "The pin is oh seven oh seven.", "It was five hundred five hundred."))
            assertEquals(text, SpokenCleanup.clean(text, "en"))
    }

    @Test fun aStutterStillGoes() {
        en("I think so.", "I think I think so.")
        en("We can go to the park.", "We can go we can go to the to the park.")
        en("I have 2 dogs.", "I I have 2 dogs.")
    }

    @Test fun theEmergencyRoomStays() {
        for (text in listOf("The ER is full.", "She went to the ER.", "He is in the ER, waiting.", "ER doctors work late."))
            en(text, text)
    }

    @Test fun millimetresStayAfterANumber() {
        for (text in listOf("It is 5 mm wide.", "It is 5.5 mm wide.", "It is 3x5 mm.", "Cut 10 mm, then stop.", "It is 5 MM wide."))
            en(text, text)
        for (text in listOf("It is five mm wide.", "It is twenty-five mm wide.", "It is a hundred mm wide."))
            assertEquals(text, SpokenCleanup.clean(text, "en"))
        es("Mide 5 mm de ancho.", "Mide 5 mm de ancho.")
        es("Mide 2,5 mm.", "Mide 2,5 mm.")
        es("Mide cinco mm de ancho.", "Mide cinco mm de ancho.")
    }

    @Test fun aHesitationStillGoes() {
        en("I think so.", "Er, I think so.")
        en("I think so.", "er, I think so.")
        en("I want to go.", "I want, er, to go.")
        en("Yes.", "mm, yes.")
        en("I agree.", "Mm, I agree.")
        en("We need 5. Yes.", "We need 5. Mm, yes.")
        es("Sí, claro.", "Mm, sí, claro.")
    }
}
