package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The language rules the settings and setup read: which codes name which language, what Automatic dictates
 * in, and which layout the keyboard's typing model follows. */
class SpokenLanguageTest {
    @Test fun matchingMapsTheNorwegianCodesAndRejectsTheRest() {
        assertEquals(Spoken.Norwegian, Spoken.matching("no"))
        assertEquals(Spoken.Norwegian, Spoken.matching("nb"))
        assertEquals(Spoken.Norwegian, Spoken.matching("nn"))
        assertEquals(Spoken.French, Spoken.matching("fr"))
        assertNull(Spoken.matching(null))
        assertNull(Spoken.matching("xx"))
        assertNull(Spoken.matching("FR")) // codes are matched exactly, lower case
        assertEquals(DictationLanguage.Norwegian, DictationLanguage.matching("nb"))
        assertEquals(DictationLanguage.German, DictationLanguage.matching("de"))
        assertNull(DictationLanguage.matching(null))
        assertNull(DictationLanguage.matching("da")) // Danish is not dictated
    }

    @Test fun norwegiansLayoutCodeIsBokmal() {
        assertEquals("nb", Spoken.Norwegian.layoutCode)
        assertEquals("en", Spoken.English.layoutCode)
        assertEquals("no", DictationLanguage.Norwegian.code)
    }

    @Test fun theArabicLayoutIsOfferedOnlyWithItsLabOn() {
        assertFalse(Spoken.available().contains(Spoken.Arabic))
        assertFalse(Spoken.available(arabicLayout = false).contains(Spoken.Arabic))
        assertTrue(Spoken.available(arabicLayout = true).contains(Spoken.Arabic))
        assertEquals(Spoken.entries.size - 1, Spoken.available().size)
        assertEquals(Spoken.entries.size, Spoken.available(arabicLayout = true).size)
    }

    @Test fun automaticFollowsTheKeyboardLayoutThenThePhoneThenEnglish() {
        assertEquals(DictationLanguage.French, DictationLanguage.automatic(Spoken.French, listOf("en")))
        assertEquals(DictationLanguage.German, DictationLanguage.automatic(null, listOf("de", "en")))
        assertEquals(DictationLanguage.French, DictationLanguage.automatic(null, listOf("xx", "fr")))
        assertEquals(DictationLanguage.English, DictationLanguage.automatic(null, emptyList()))
        assertEquals(DictationLanguage.English, DictationLanguage.automatic(null, listOf("xx")))
        assertEquals(DictationLanguage.Norwegian, DictationLanguage.automatic(null, listOf("no")))
        // A layout no dictation language uses falls through to the phone's languages.
        assertEquals(DictationLanguage.Spanish, DictationLanguage.automatic(Spoken.Arabic, listOf("es")))
        assertEquals(DictationLanguage.Russian, DictationLanguage.automatic(Spoken.Russian, listOf("en")))
    }

    @Test fun candidatesLeadWithTheKeyboardsLanguageAndCapAtThree() {
        assertEquals(listOf(DictationLanguage.French, DictationLanguage.English, DictationLanguage.German),
            DictationLanguage.candidates(DictationLanguage.French, listOf("en", "de"), null))
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.German),
            DictationLanguage.candidates(DictationLanguage.English, listOf("fr", "de", "es", "it"), null))
        // Duplicates collapse, and Bokmål and Nynorsk are one language.
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French),
            DictationLanguage.candidates(DictationLanguage.English, listOf("en", "fr"), DictationLanguage.English))
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.Norwegian),
            DictationLanguage.candidates(DictationLanguage.English, listOf("no", "nb", "nn"), null))
        // A language Hox does not dictate never counts.
        assertEquals(listOf(DictationLanguage.English),
            DictationLanguage.candidates(DictationLanguage.English, listOf("da"), null))
        // The last hand-picked language comes last.
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.German),
            DictationLanguage.candidates(DictationLanguage.English, listOf("fr"), DictationLanguage.German))
    }

    @Test fun typingLayoutNeedsALayoutWithItsOwnModel() {
        assertEquals(Spoken.English, typingLayout(null, DictationLanguage.English))
        assertEquals(Spoken.German, typingLayout(Spoken.German, DictationLanguage.English))
        assertNull(typingLayout(null, DictationLanguage.Dutch))   // no layout of its own
        assertNull(typingLayout(null, DictationLanguage.Russian))  // keys, but no typing model yet
        assertNull(typingLayout(Spoken.Russian, DictationLanguage.English))
        assertNull(typingLayout(Spoken.Arabic, DictationLanguage.English))
    }

    @Test fun swipeUnreadableNamesTheLanguageWithoutAModel() {
        assertNull(swipeUnreadableIn(null, DictationLanguage.English))
        assertNull(swipeUnreadableIn(Spoken.German, DictationLanguage.Dutch))
        assertEquals("Nederlands", swipeUnreadableIn(null, DictationLanguage.Dutch))
        assertEquals("Polski", swipeUnreadableIn(null, DictationLanguage.Polish))
        assertEquals("Русский", swipeUnreadableIn(null, DictationLanguage.Russian))
        assertEquals("Русский", swipeUnreadableIn(Spoken.Russian, DictationLanguage.English))
    }

    @Test fun speechOptionsLanguagesAndWrittenLanguage() {
        val automatic = SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false,
            candidates = listOf(DictationLanguage.English, DictationLanguage.French))
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French), automatic.languages)
        val single = SpeechOptions(Style.Polished, DictationLanguage.German, clean = true, translate = false)
        assertEquals(listOf(DictationLanguage.German), single.languages)

        // A dictation heard in another candidate is written in it; only Spanish is translated.
        val spanish = SpeechOptions(Style.Polished, DictationLanguage.Spanish, clean = true, translate = true)
        val heardEnglish = spanish.writtenIn(DictationLanguage.English)
        assertEquals(DictationLanguage.English, heardEnglish.spoken)
        assertFalse(heardEnglish.translate)
        assertTrue(spanish.writtenIn(DictationLanguage.Spanish).translate)
        val untranslated = SpeechOptions(Style.Polished, DictationLanguage.Spanish, clean = true, translate = false)
        assertFalse(untranslated.writtenIn(DictationLanguage.Spanish).translate)
    }

    @Test fun recognitionHintsAreTheVocabularyUnlessTheLabAddsLearnedWords() {
        val terms = listOf("iPhone")
        val hints = listOf("iPhone", "iPhone 15")
        val learning = SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false,
            vocabulary = terms, learnFixes = true, hints = hints)
        assertEquals(hints, learning.recognitionHints)
        assertEquals(terms, learning.copy(translate = true).recognitionHints)
        assertEquals(terms, learning.copy(learnFixes = false).recognitionHints)
    }
}
