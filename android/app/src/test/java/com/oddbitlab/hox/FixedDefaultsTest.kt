package com.oddbitlab.hox

import android.content.Context
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.speech.DictationAutoStop
import com.oddbitlab.hox.speech.DictationEdit
import com.oddbitlab.hox.speech.DictationEditPair
import com.oddbitlab.hox.speech.DictationFixStore
import com.oddbitlab.hox.speech.DictationOutcome
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.AdaptiveTouchStore
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.update.UpdateCenter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The settings the new layout fixed at today's default: the getter returns the default constant whatever
 * is stored, and the stored value is left alone. Plus Forget everything learned and the problem badge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FixedDefaultsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val speechPrefs get() = context.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val typingPrefs get() = context.getSharedPreferences("typing", Context.MODE_PRIVATE)
    private val speech get() = SpeechPreferences(context)
    private val typing get() = TypingPreferences(context)

    @Before fun cleanBefore() {
        speechPrefs.edit().clear().commit()
        typingPrefs.edit().clear().commit()
        context.getSharedPreferences(AdaptiveTouchStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        AdaptiveTouchStore.resetForTest()
        HexProblems.clearForTest(context)
    }

    @After fun cleanAfter() {
        speechPrefs.edit().clear().commit()
        typingPrefs.edit().clear().commit()
        context.getSharedPreferences(AdaptiveTouchStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        AdaptiveTouchStore.resetForTest()
        HexProblems.clearForTest(context)
    }

    @Test fun speechSwitchesReturnTodayDefaultWithAChangedStoredValue() {
        speechPrefs.edit()
            .putBoolean("fastEnglish", true).putBoolean("pickModel", true).putBoolean("translation", true)
            .putBoolean("listenForLanguage", false).putInt("cpuThreads", 6).putInt("autoStopMinutes", 5)
            .putBoolean("lowercase", true).putBoolean("endWithPeriod", false).putBoolean("formatLists", false)
            .putBoolean("customVocabulary", false)
            .commit()
        val p = speech
        assertFalse(p.fastEnglish)
        assertFalse(p.pickModel)
        assertFalse(p.translation)
        assertTrue(p.listenForLanguage)
        assertEquals(0, p.cpuThreads)
        assertEquals(DictationAutoStop.Off, p.autoStop)
        assertFalse(p.lowercase)
        assertTrue(p.endWithPeriod)
        assertTrue(p.formatLists)
        // The vocabulary switch went away: the terms are always active.
        assertTrue(p.customVocabulary)
        // The stored values are left alone.
        assertTrue(speechPrefs.getBoolean("fastEnglish", false))
        assertEquals(6, speechPrefs.getInt("cpuThreads", 0))
        assertFalse(speechPrefs.getBoolean("customVocabulary", true))
    }

    @Test fun typingSwitchesReturnTodayDefaultWithAChangedStoredValue() {
        typingPrefs.edit()
            .putBoolean("spatial", false)
            .putBoolean(TypingPreferences.FAST_TAPS, true)
            .putBoolean(TypingPreferences.LETTER_SPACES, true)
            .putBoolean(TypingPreferences.SHIFTED_WORDS, true)
            .putBoolean(TypingPreferences.MARKS_TAKE_FIX_SPACE, true)
            .putBoolean(TypingPreferences.MARKS_KEEP_SPACE, true)
            .putBoolean(TypingPreferences.CLOSING_QUOTE_TAKES_SPACE, true)
            .putBoolean(TypingPreferences.LOCAL_CURRENCY, false)
            .putBoolean(TypingPreferences.LEARN_WORDS, false)
            .putBoolean(TypingPreferences.ADAPTIVE_TOUCH, false)
            .putBoolean(TypingPreferences.SWIPE_DELETE_LETTERS, true)
            .putBoolean(TypingPreferences.CLIPBOARD_IN_PASSWORDS, true)
            .putBoolean(TypingPreferences.SWIFTKEY_LAYOUT, true)
            .putBoolean(TypingPreferences.COMPACT_GERMAN, true)
            .putBoolean(TypingPreferences.HUNGARIAN_QWERTY, true)
            .putBoolean(TypingPreferences.ARABIC_LAYOUT, true)
            .putBoolean(TypingPreferences.USE_IMPORTED_WORDS, true)
            .putBoolean(TypingPreferences.KEYBOARD_TOOLS, false)
            .putBoolean(TypingPreferences.TOOLS_BETWEEN_WORDS, true)
            .putBoolean(TypingPreferences.VOLUME_IN_MENU, true)
            .putBoolean(TypingPreferences.RECENT_LANGUAGES_FIRST, true)
            .putBoolean(TypingPreferences.KEY_COLORS, true)
            .putBoolean(TypingPreferences.TEST_KEYBOARD_ON_HOME, true)
            .commit()
        val t = typing
        assertTrue(t.spatial)
        assertFalse(t.fastTaps)
        assertFalse(t.letterSpaces)
        assertFalse(t.shiftedWords)
        assertFalse(t.marksTakeFixSpace)
        assertFalse(t.marksKeepSpace)
        assertFalse(t.closingQuoteTakesSpace)
        assertTrue(t.localCurrency)
        assertFalse(t.learnWords)
        assertTrue(t.adaptiveTouch)
        assertFalse(t.swipeDeleteLetters)
        assertFalse(t.clipboardInPasswords)
        assertFalse(t.swiftKeyLayout)
        assertFalse(t.compactGerman)
        assertFalse(t.hungarianQwerty)
        assertFalse(t.arabicLayout)
        assertFalse(t.importedWords)
        assertTrue(t.keyboardTools)
        assertFalse(t.toolsBetweenWords)
        assertFalse(t.volumeInMenu)
        assertFalse(t.recentLanguagesFirst)
        assertFalse(t.keyColors)
        assertFalse(t.testKeyboardOnHome)
        // The stored values are left alone.
        assertTrue(typingPrefs.getBoolean(TypingPreferences.ARABIC_LAYOUT, false))
        assertFalse(typingPrefs.getBoolean(TypingPreferences.KEYBOARD_TOOLS, true))
    }

    @Test fun betaUpdatesAreFixedOff() {
        context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE).edit().putBoolean("beta", true).commit()
        assertFalse(UpdateCenter.beta(context))
    }

    @Test fun forgetEverythingLearnedClearsEveryStore() {
        // Learned fixes.
        val fixes = DictationFixStore(context)
        val edit = DictationEdit(DictationOutcome.Edited,
            listOf(DictationEditPair("cloud", "cloud", "Claude")), wordCount = 5, changedWords = 1)
        repeat(2) { fixes.record(edit) }
        assertTrue(fixes.hasRecords())
        // Refused corrections: the same pair refused twice is blocked.
        val t = typing
        t.undo("en", "teh", "the"); t.undo("en", "teh", "the")
        assertTrue(t.blocked("en", "teh", "the"))
        // Adaptive touch averages and the fast-taps gain.
        AdaptiveTouchStore.get(context).onSave?.invoke(byteArrayOf(1, 2, 3))
        assertTrue(AdaptiveTouchStore.stored(context))
        t.fastTapsGain = 0.5
        assertEquals(0.5, t.fastTapsGain, 0.0)

        forgetEverythingLearned(context, t, fixes)

        assertFalse(fixes.hasRecords())
        assertFalse(t.blocked("en", "teh", "the"))
        assertFalse(AdaptiveTouchStore.stored(context))
        assertEquals(0.2, t.fastTapsGain, 1e-6)
    }

    @Test fun badgeCountsOnlyRealErrors() {
        // Routine events (mic opened, route changed and similar) sit below error and never badge.
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Info, "mic_opened")
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_permission_denied")
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_muted_or_zero_samples")
        assertEquals(0, HexProblems.unreadErrorCount(context))
        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_transcribe_failed")
        assertEquals(1, HexProblems.unreadErrorCount(context))
        HexProblems.markErrorsSeen(context)
        assertEquals(0, HexProblems.unreadErrorCount(context))
    }
}
