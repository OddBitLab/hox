package com.oddbitlab.hox.speech

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomLanguagePreferencesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clean() {
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().apply()
    }

    @Test fun optionsKnowWhetherAutomaticWasChosen() {
        val preferences = SpeechPreferences(context)
        preferences.language = null
        assertTrue(preferences.options(null).automatic)
        preferences.language = DictationLanguage.French
        assertFalse(preferences.options(null).automatic)
    }

    @Test fun automaticAlwaysListensWhateverWasStored() {
        val preferences = SpeechPreferences(context)
        preferences.language = null
        preferences.listenForLanguage = false // a stored off: the switch went away, listening stays on
        val options = preferences.options(null)
        assertTrue(options.automatic)
        assertEquals(preferences.automaticCandidates, options.candidates)
        assertTrue(options.candidates.isNotEmpty())
    }
}
