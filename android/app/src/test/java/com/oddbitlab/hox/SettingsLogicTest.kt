package com.oddbitlab.hox

import com.oddbitlab.hox.speech.DictationLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The new settings layout's joined choices and page map, as pure logic. */
class SettingsLogicTest {

    // Small voice bar: every saved combination shows the strongest one that works.
    @Test fun voiceBarReadsEverySavedCombination() {
        assertEquals(VoiceBarChoice.Off, voiceBarChoice(false, false, false))
        // Open as the voice bar without Voice bar from the Hox menu does nothing today (opensCollapsed
        // reads both), so it shows as Off.
        assertEquals(VoiceBarChoice.Off, voiceBarChoice(false, false, true))
        assertEquals(VoiceBarChoice.FromMenu, voiceBarChoice(false, true, false))
        assertEquals(VoiceBarChoice.AlwaysOpen, voiceBarChoice(false, true, true))
        assertEquals(VoiceBarChoice.SeparateKeyboard, voiceBarChoice(true, false, false))
        assertEquals(VoiceBarChoice.SeparateKeyboard, voiceBarChoice(true, false, true))
        // Voice-only mode is a separate subtype: it wins over the menu bar combinations.
        assertEquals(VoiceBarChoice.SeparateKeyboard, voiceBarChoice(true, true, false))
        assertEquals(VoiceBarChoice.SeparateKeyboard, voiceBarChoice(true, true, true))
    }

    @Test fun voiceBarWritesCompleteCombinations() {
        assertEquals(Triple(false, false, false), voiceBarFlags(VoiceBarChoice.Off))
        assertEquals(Triple(false, true, false), voiceBarFlags(VoiceBarChoice.FromMenu))
        assertEquals(Triple(false, true, true), voiceBarFlags(VoiceBarChoice.AlwaysOpen))
        assertEquals(Triple(true, false, false), voiceBarFlags(VoiceBarChoice.SeparateKeyboard))
        // Every choice round-trips through the read.
        VoiceBarChoice.entries.forEach { choice ->
            val (only, fromMenu, first) = voiceBarFlags(choice)
            assertEquals(choice, voiceBarChoice(only, fromMenu, first))
        }
    }

    @Test fun emojiExtrasIsOnWhileAnyOfTheThreeIsOn() {
        assertFalse(emojiExtrasOn(false, false, false))
        assertTrue(emojiExtrasOn(true, false, false))
        assertTrue(emojiExtrasOn(false, true, false))
        assertTrue(emojiExtrasOn(false, false, true))
        assertTrue(emojiExtrasOn(true, true, true))
    }

    @Test fun letOtherAppsDictateIsOnWhileEitherIsOn() {
        assertFalse(letOtherAppsDictateOn(false, false))
        assertTrue(letOtherAppsDictateOn(true, false))
        assertTrue(letOtherAppsDictateOn(false, true))
        assertTrue(letOtherAppsDictateOn(true, true))
    }

    // The Language page with Mox active: Automatic plus the languages Mox writes.
    @Test fun moxLanguageListIsAutomaticPlusWhatMoxWrites() {
        val choices = moxLanguageChoices(listOf("en", "fr", "de"), saved = null)
        assertEquals(listOf(null, DictationLanguage.English, DictationLanguage.German, DictationLanguage.French), choices)
    }

    @Test fun moxLanguageListKeepsALanguageItCannotWrite() {
        // Spanish was saved from before; Mox cannot write it, so it stays listed, after the writable ones.
        val choices = moxLanguageChoices(listOf("en", "fr"), saved = DictationLanguage.Spanish)
        assertEquals(listOf(null, DictationLanguage.English, DictationLanguage.French, DictationLanguage.Spanish), choices)
        // A saved language Mox can write is not duplicated.
        val kept = moxLanguageChoices(listOf("en", "fr"), saved = DictationLanguage.French)
        assertEquals(listOf(null, DictationLanguage.English, DictationLanguage.French), kept)
    }

    @Test fun moxLanguageListMapsNorwegianSpellings() {
        val choices = moxLanguageChoices(listOf("en", "nb"), saved = null)
        assertEquals(listOf(null, DictationLanguage.English, DictationLanguage.Norwegian), choices)
    }

    @Test fun unknownMoxLanguagesKeepTheFullList() {
        // Mox's languages could not be read: the page falls back to today's full list rather than hiding languages.
        val choices = moxLanguageChoices(emptyList(), saved = DictationLanguage.Italian)
        assertEquals(listOf(null) + DictationLanguage.entries, choices)
    }

    // Back goes to the parent page.
    @Test fun everyPageHasItsParent() {
        val expected = mapOf(
            Page.Dictation to Page.Home, Page.Keyboard to Page.Home, Page.MyWords to Page.Home,
            Page.AboutHelp to Page.Home, Page.Theme to Page.Home,
            Page.Language to Page.Dictation, Page.Styles to Page.Dictation, Page.SpeechModels to Page.Dictation,
            Page.SpeechLink to Page.SpeechModels,
            Page.Layout to Page.Keyboard, Page.Height to Page.Keyboard, Page.SecondLanguage to Page.Keyboard,
            Page.ClipboardSettings to Page.Keyboard, Page.VibrationSound to Page.Keyboard, Page.MoreOptions to Page.Keyboard,
            Page.Models to Page.Keyboard,
            Page.Sounds to Page.Dictation, Page.Signature to Page.Dictation, Page.VoiceBar to Page.Dictation,
            Page.Holds to Page.MoreOptions, Page.HoldDelays to Page.MoreOptions,
            Page.NamesAndTerms to Page.MyWords, Page.Replacements to Page.MyWords,
            Page.LearnedFixes to Page.MyWords, Page.WordsFile to Page.MyWords,
            Page.Problems to Page.AboutHelp, Page.PrivacyKeeps to Page.AboutHelp,
            Page.Licences to Page.AboutHelp, Page.WhatsNew to Page.AboutHelp,
            Page.Policy to Page.PrivacyKeeps, Page.Licence to Page.Licences, Page.Diagnostics to Page.Problems,
        )
        expected.forEach { (page, parent) -> assertEquals("${page.name} parent", parent, page.parent) }
        assertEquals(Page.Home, Page.Home.parent)
    }

    // Deep links and saved names: an old version's page name must not crash.
    @Test fun deepLinksAndOldNamesAreSafe() {
        assertEquals(Page.Keyboard, initialPage(MainActivity.PAGE_KEYBOARD))
        assertEquals(Page.ClipboardSettings, initialPage(MainActivity.PAGE_CLIPBOARD))
        assertEquals(Page.SpeechModels, initialPage(MainActivity.PAGE_SPEECH_MODELS))
        assertEquals("after setup's microphone step", Page.Home, initialPage(MainActivity.PAGE_MICROPHONE))
        assertEquals(if (BuildConfig.DIAGNOSTICS) Page.Diagnostics else Page.Home, initialPage(MainActivity.PAGE_DIAGNOSTICS))
        assertEquals(Page.Home, initialPage(null))
        assertEquals(Page.Home, initialPage("Labs"))
        assertEquals(Page.Home, initialPage("CpuThreads"))
        assertEquals(Page.Home, initialPage("AutoStop"))
        assertEquals(Page.Home, initialPage("KeyColors"))
        assertEquals(Page.Dictation, initialPage("Dictation"))
        assertEquals(Page.MoreOptions, initialPage("MoreOptions"))
    }
}
