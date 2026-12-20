package com.oddbitlab.hox.speech

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Settings › Dictation's stored preferences: the defaults a fresh install gets, and what old or hand-edited
 * values parse into. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechPreferencesDefaultsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val typingPrefs get() = context.getSharedPreferences("typing", Context.MODE_PRIVATE)
    private val preferences get() = SpeechPreferences(context)

    @Before fun cleanBefore() {
        prefs.edit().clear().commit()
        typingPrefs.edit().clear().commit()
    }

    @After fun cleanAfter() {
        prefs.edit().clear().commit()
        typingPrefs.edit().clear().commit()
    }

    @Test fun aFreshInstallGetsTheseDefaults() {
        val p = preferences
        assertEquals(Style.Polished, p.style)
        assertNull(p.language)
        assertEquals(emptyList<DictationLanguage>(), p.recentLanguages)
        assertTrue(p.clean)
        assertTrue(p.noiseReduction)
        assertEquals(DictationAutoStop.Off, p.autoStop)
        assertFalse(p.translation)
        assertFalse(p.lowercase)
        assertTrue(p.endWithPeriod)
        assertTrue(p.formatLists)
        assertTrue(p.spokenPunctuation)
        assertTrue(p.voiceEdit)
        assertTrue(p.customVocabulary) // always active: the switch went away with the new layout
        assertEquals(emptyList<String>(), p.vocabularyTerms)
        assertEquals(emptyList<WordReplacement>(), p.wordReplacements)
        assertEquals(0, p.cpuThreads)
        assertFalse(p.fastEnglish)
        assertFalse(p.fastEnglishOffByHand)
        assertFalse(p.pickModel)
        assertTrue(p.learnFixes) // on by default, unlike the other labs
        assertFalse(p.signature)
        assertEquals(Signature.DEFAULT_TEXT, p.signatureText)
        assertFalse(p.signatureSameLine)
        assertFalse(p.dictationSounds)
        assertEquals(SoundSet.Classic, p.soundSet)
        assertTrue(p.listenForLanguage)
    }

    @Test fun unknownStoredValuesFallBackToTheDefaults() {
        prefs.edit()
            .putString("style", "Bogus")
            .putString("spoken", "xx")
            .putInt("cpuThreads", 99)
            .putString("soundSet", "Bogus")
            .putString("recentLanguages", "en,xx,fr,en,de,es")
            .commit()
        val p = preferences
        assertEquals(Style.Polished, p.style)
        assertNull(p.language)
        assertEquals(0, p.cpuThreads) // fixed at Auto: the choice went away
        assertEquals(SoundSet.Classic, p.soundSet)
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.German),
            p.recentLanguages)
        prefs.edit().putInt("cpuThreads", -3).commit()
        assertEquals(0, preferences.cpuThreads)
    }

    @Test fun norwegianCodesAllReadAsNorwegian() {
        for (code in listOf("no", "nb", "nn")) {
            prefs.edit().putString("spoken", code).commit()
            assertEquals(DictationLanguage.Norwegian, preferences.language)
        }
        prefs.edit().putString("spoken", "EN").commit()
        assertNull(preferences.language)
    }

    @Test fun choosingALanguageAlsoRecordsItAsPicked() {
        preferences.language = DictationLanguage.French
        assertEquals("fr", prefs.getString("spoken", null))
        assertEquals("fr", prefs.getString("picked", null))
        // Back to Automatic: the spoken key goes, the picked memory stays for the listening lab.
        preferences.language = null
        assertNull(prefs.getString("spoken", null))
        assertEquals("fr", prefs.getString("picked", null))
        assertNull(preferences.language)
    }

    @Test fun recentLanguagesRoundTripAndAreCappedOnRead() {
        preferences.recentLanguages = listOf(DictationLanguage.French, DictationLanguage.German)
        assertEquals("fr,de", prefs.getString("recentLanguages", null))
        assertEquals(listOf(DictationLanguage.French, DictationLanguage.German), preferences.recentLanguages)
        preferences.recentLanguages = listOf(DictationLanguage.English, DictationLanguage.French,
            DictationLanguage.German, DictationLanguage.Spanish)
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.German),
            preferences.recentLanguages)
        prefs.edit().putString("recentLanguages", "en,,fr").commit()
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French), preferences.recentLanguages)
    }

    @Test fun vocabularyTermsAreSanitizedOnWriteAndSplitOnRead() {
        preferences.vocabularyTerms = listOf("  Alpha  ", "", "Alpha", "Beta", "x".repeat(65))
        assertEquals(listOf("Alpha", "Beta"), preferences.vocabularyTerms)
        // The reader only drops empty lines; a whitespace-only line hand-edited in survives.
        prefs.edit().putString("vocabularyTerms", "a\n \nb").commit()
        assertEquals(listOf("a", " ", "b"), preferences.vocabularyTerms)
    }

    @Test fun wordReplacementsRefuseMalformedLines() {
        prefs.edit().putString("wordReplacements", "no tab here").commit()
        assertEquals(emptyList<WordReplacement>(), preferences.wordReplacements)
        prefs.edit().putString("wordReplacements", "a\tb\textra").commit()
        assertEquals(emptyList<WordReplacement>(), preferences.wordReplacements)
        prefs.edit().putString("wordReplacements", "a\t").commit() // a blank output deletes words: not allowed yet
        assertEquals(emptyList<WordReplacement>(), preferences.wordReplacements)
        preferences.wordReplacements = listOf(WordReplacement("colour", "color"))
        assertEquals(listOf(WordReplacement("colour", "color")), preferences.wordReplacements)
    }

    @Test fun anInvalidSignatureTextFallsBackToTheDefault() {
        assertEquals(Signature.DEFAULT_TEXT, preferences.signatureText)
        preferences.signatureText = "  My sig  "
        assertEquals("My sig", preferences.signatureText) // read back trimmed
        prefs.edit().putString("signatureText", "bad\nline").commit()
        assertEquals(Signature.DEFAULT_TEXT, preferences.signatureText)
        prefs.edit().putString("signatureText", "x".repeat(Signature.MAX_CHARS + 1)).commit()
        assertEquals(Signature.DEFAULT_TEXT, preferences.signatureText)
        prefs.edit().putString("signatureText", "").commit()
        assertEquals("", preferences.signatureText) // empty is allowed and appends nothing
    }

    @Test fun autoStopReadsOnlyItsOwnMinutes() {
        assertEquals(DictationAutoStop.Off, DictationAutoStop.of(0))
        assertEquals(DictationAutoStop.One, DictationAutoStop.of(1))
        assertEquals(DictationAutoStop.Two, DictationAutoStop.of(2))
        assertEquals(DictationAutoStop.Five, DictationAutoStop.of(5))
        assertEquals(DictationAutoStop.Ten, DictationAutoStop.of(10))
        assertEquals(DictationAutoStop.Off, DictationAutoStop.of(3))
        assertEquals(DictationAutoStop.Off, DictationAutoStop.of(-1))
        assertEquals(DictationAutoStop.Off, DictationAutoStop.of(11))
        prefs.edit().putInt("autoStopMinutes", 5).commit()
        assertEquals(DictationAutoStop.Off, preferences.autoStop) // fixed at Off: the choice went away
    }

    @Test fun theKeyboardLayoutPinDecidesWhatAutomaticDictatesIn() {
        typingPrefs.edit().putString("layout", "de").commit()
        assertEquals(DictationLanguage.German, preferences.automaticLanguage)
        assertEquals(DictationLanguage.German, preferences.spoken)
        typingPrefs.edit().putString("layout", "ru").commit()
        assertEquals(DictationLanguage.Russian, preferences.automaticLanguage)
        // A hand-chosen language wins over the pin.
        preferences.language = DictationLanguage.French
        assertEquals(DictationLanguage.French, preferences.spoken)
    }

    @Test fun candidatesAreEmptyForAHandPickedLanguage() {
        val p = preferences
        assertTrue(p.candidates.isNotEmpty()) // fresh: Automatic listens (the switch is fixed on now)
        assertEquals(p.automaticCandidates, p.candidates)
        p.language = DictationLanguage.French
        assertTrue(p.candidates.isEmpty()) // a hand-picked language listens to nothing
    }

    @Test fun translatableMeansSpanishSomewhereInTheRunningLanguages() {
        val p = preferences
        p.language = DictationLanguage.Spanish
        assertTrue(p.translatable)
        p.language = DictationLanguage.German
        assertFalse(p.translatable)
    }

    @Test fun voiceEditIsOnWithNothingStoredAndOffSurvivesAReload() {
        val p = preferences
        assertTrue("nothing stored means on", p.voiceEdit)
        assertTrue(p.options(null).voiceEdit)
        p.voiceEdit = false
        assertFalse(prefs.getBoolean("voiceEdit", true)) // stored, not only in memory
        // A new reader over the same store, as after a reload, still sees off.
        val reloaded = SpeechPreferences(context)
        assertFalse(reloaded.voiceEdit)
        assertFalse(reloaded.options(null).voiceEdit)
        // The next dictation's options are read when it starts: the new value is the one that counts.
        p.voiceEdit = true
        assertTrue(p.options(null).voiceEdit)
    }

    @Test fun optionsGateTranslationVocabularyAndReplacements() {
        val p = preferences
        val fresh = p.options(null)
        assertFalse(fresh.translate)
        assertTrue(fresh.clean)
        assertTrue(fresh.endWithPeriod)
        assertTrue(fresh.formatLists)
        assertTrue(fresh.spokenPunctuation)
        assertTrue(fresh.voiceEdit)
        assertFalse(fresh.lowercase)
        assertFalse(fresh.fastEnglish)
        assertEquals(emptyList<String>(), fresh.vocabulary)
        assertEquals(emptyList<WordReplacement>(), fresh.replacements)

        // Translation is fixed off: even a stored on never translates.
        p.language = DictationLanguage.Spanish
        p.translation = true
        assertFalse(p.options(null).translate)
        p.language = DictationLanguage.German
        assertFalse(p.options(null).translate)

        // Vocabulary and replacements always apply: their switch went away with the new layout.
        p.language = null
        p.translation = false
        p.vocabularyTerms = listOf("iPhone")
        p.wordReplacements = listOf(WordReplacement("colour", "color"))
        val withTerms = p.options(null)
        assertEquals(listOf("iPhone"), withTerms.vocabulary)
        assertEquals(listOf(WordReplacement("colour", "color")), withTerms.replacements)
        // Off the learning lab, the recognition hints are exactly the vocabulary.
        p.learnFixes = false
        assertEquals(withTerms.vocabulary, p.options(null).recognitionHints)
    }
}
