package com.oddbitlab.hox.typing

import android.content.Context
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Learn new words went away with the new settings layout, but a person who switched it off in an earlier
 * version stays off: the stored false is honoured, so no kept word joins Android's personal dictionary.
 * Unset, the setting defaults to on, today's default. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LearnWordsPreferenceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("typing", Context.MODE_PRIVATE)

    @Before fun cleanBefore() { prefs.edit().clear().commit() }
    @After fun cleanAfter() { prefs.edit().clear().commit() }

    @Test fun aStoredOffIsHonoured() {
        prefs.edit().putBoolean(TypingPreferences.LEARN_WORDS, false).commit()
        assertFalse(TypingPreferences(context).learnWords)
    }

    @Test fun unsetDefaultsToOnAndAStoredOnStaysOn() {
        assertTrue(TypingPreferences(context).learnWords)
        prefs.edit().putBoolean(TypingPreferences.LEARN_WORDS, true).commit()
        assertTrue(TypingPreferences(context).learnWords)
    }
}
