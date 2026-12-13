package com.oddbitlab.hox.typing

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hox's out-of-the-box keyboard defaults: the everyday features moved to Settings > Keyboard are on when unset,
 * including the screenshot offer (still inactive until its photo permission is granted), while unrelated Labs keys
 * are not part of that set. */
class KeyboardDefaultsTest {
    @Test fun everyMovedEverydayToggleDefaultsOn() {
        val keys = listOf("letterSymbols", TypingPreferences.LOCAL_CURRENCY, TypingPreferences.EMOJI_SUGGESTIONS,
            TypingPreferences.EMOJI_SEARCH, TypingPreferences.KEYBOARD_TOOLS, TypingPreferences.DELETE_WORDS,
            TypingPreferences.SPACE_HOLD_CURSOR, TypingPreferences.LEARN_WORDS, TypingPreferences.ADAPTIVE_TOUCH,
            TypingPreferences.CLIPBOARD_HISTORY, TypingPreferences.OFFER_COPIED, TypingPreferences.OFFER_SCREENSHOT,
            TypingPreferences.PASSWORD_MANAGER_SUGGESTIONS)
        keys.forEach { assertTrue("$it default", TypingPreferences.defaultOn(it)) }
        assertTrue(TypingPreferences.HOX_ON)
    }

    @Test fun unrelatedLabsStayOutsideTheDefaultOnSet() {
        listOf(TypingPreferences.NUMBER_ROW, TypingPreferences.SMART_QUOTES, TypingPreferences.SWIFTKEY_LAYOUT,
            TypingPreferences.VOICE_ONLY, TypingPreferences.TOOLS_BETWEEN_WORDS,
            TypingPreferences.CLIPBOARD_IN_PASSWORDS).forEach {
            assertFalse("$it default", TypingPreferences.defaultOn(it))
        }
    }
}
