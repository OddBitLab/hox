package com.oddbitlab.hox.keyboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Password manager suggestions: off clears the field's chips at once; on restarts the open field's input,
 * because Android asks for a field's chips once per field and the setting was off when it asked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PasswordManagerRestartTest {
    private lateinit var ime: HexKeyboard

    @Before fun create() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
    }

    @After fun destroy() {
        runCatching { ime.onDestroy() }
    }

    @Test fun turningPasswordManagerSuggestionsOnRestartsTheOpenField() {
        ime.feedback.passwordManagerSuggestions = true
        var restarts = 0
        ime.passwordManagerSuggestionsChanged { restarts++ }
        assertEquals("on restarts the open field so Android asks for its chips again", 1, restarts)
        ime.feedback.passwordManagerSuggestions = false
        ime.passwordManagerSuggestionsChanged { restarts++ }
        assertEquals("off only clears the chips", 1, restarts)
    }
}
