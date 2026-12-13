package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveModelTest {
    private fun active(custom: String? = null, fast: Boolean = false, englishReady: Boolean = false,
                       smallReady: Boolean = false, tiny: Boolean = false) =
        activeSpeechModel(custom, fast, englishReady, smallReady, tiny)

    @Test fun aSelectedCustomModelWinsOverEverything() {
        assertEquals(ActiveSpeechModel(SpeechModelKind.Custom, "custom-a"),
            active(custom = "custom-a", fast = true, englishReady = true, smallReady = true, tiny = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.Custom, "custom-a"),
            active(custom = "custom-a", fast = true, englishReady = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.Custom, "custom-a"), active(custom = "custom-a"))
    }

    @Test fun parakeetIsActiveWhenSwitchedOnAndReady() {
        assertEquals(ActiveSpeechModel(SpeechModelKind.Parakeet),
            active(fast = true, englishReady = true, smallReady = true, tiny = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.Parakeet), active(fast = true, englishReady = true))
    }

    @Test fun parakeetChosenButNotReadyLeavesWhisperActive() {
        // What the page shows: the Parakeet row keeps its download state and Whisper carries the check mark,
        // because dictation falls back to it until the Parakeet file is ready.
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall),
            active(fast = true, englishReady = false, smallReady = true, tiny = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperTiny),
            active(fast = true, englishReady = false, tiny = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall), active(fast = true, englishReady = false))
    }

    @Test fun whisperSmallIsActiveWhenDownloadedAndFasterEnglishIsOff() {
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall),
            active(fast = false, englishReady = true, smallReady = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall), active(smallReady = true))
    }

    @Test fun theBundledTinyIsActiveWhenWhisperSmallIsNotDownloaded() {
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperTiny), active(tiny = true))
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperTiny), active(fast = true, tiny = true))
    }

    @Test fun whisperSmallIsTheDefaultWhenNothingIsReadyOrBundled() {
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall), active())
        assertEquals(ActiveSpeechModel(SpeechModelKind.WhisperSmall), active(fast = true))
    }

    @Test fun eachChoiceMapsOntoTheExistingSettings() {
        assertEquals(SpeechModelSettings("custom-a", true),
            settingsForModelChoice(SpeechModelKind.Custom, "custom-a", fastEnglish = true))
        assertEquals(SpeechModelSettings("custom-a", false),
            settingsForModelChoice(SpeechModelKind.Custom, "custom-a", fastEnglish = false))
        assertEquals(SpeechModelSettings(null, true),
            settingsForModelChoice(SpeechModelKind.Parakeet, null, fastEnglish = false))
        assertEquals(SpeechModelSettings(null, true),
            settingsForModelChoice(SpeechModelKind.Parakeet, null, fastEnglish = true))
        assertEquals(SpeechModelSettings(null, false),
            settingsForModelChoice(SpeechModelKind.WhisperSmall, null, fastEnglish = true))
        assertEquals(SpeechModelSettings(null, false),
            settingsForModelChoice(SpeechModelKind.WhisperTiny, null, fastEnglish = true))
    }
}
