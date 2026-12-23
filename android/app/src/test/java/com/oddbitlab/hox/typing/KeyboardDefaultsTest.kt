package com.oddbitlab.hox.typing

import android.content.SharedPreferences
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
    }

    @Test fun unrelatedLabsStayOutsideTheDefaultOnSet() {
        listOf(TypingPreferences.NUMBER_ROW, TypingPreferences.SMART_QUOTES, TypingPreferences.SWIFTKEY_LAYOUT,
            TypingPreferences.VOICE_ONLY, TypingPreferences.TOOLS_BETWEEN_WORDS,
            TypingPreferences.CLIPBOARD_IN_PASSWORDS).forEach {
            assertFalse("$it default", TypingPreferences.defaultOn(it))
        }
    }

    @Test fun clipboardInPasswordFieldsIsOffByDefaultAndCanBeTurnedOn() {
        val prefs = MemoryPrefs()
        val typing = TypingPreferences(prefs)
        assertFalse("unset means off", typing.clipboardInPasswords)
        typing.clipboardInPasswords = true
        assertTrue(typing.clipboardInPasswords)
        assertTrue("a new reader over the same store", TypingPreferences(prefs).clipboardInPasswords)
        typing.clipboardInPasswords = false
        assertFalse(TypingPreferences(prefs).clipboardInPasswords)
    }

    @Test fun lateCorrectionIsOnByDefaultAndCanBeTurnedOff() {
        val prefs = MemoryPrefs()
        val typing = TypingPreferences(prefs)
        assertTrue("unset means on", typing.lateCorrection)
        typing.lateCorrection = false
        assertFalse(typing.lateCorrection)
        // A new reader over the same store, as after a reload, still sees off.
        assertFalse(TypingPreferences(prefs).lateCorrection)
        typing.lateCorrection = true
        assertTrue(TypingPreferences(prefs).lateCorrection)
    }

    /** A SharedPreferences in memory: TypingPreferences reads and writes it, nothing Android is needed. */
    private class MemoryPrefs : SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val edits = HashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) edits[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) edits[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) edits[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) edits[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) edits[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) edits[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach(map::remove)
                map.putAll(edits)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }
}
