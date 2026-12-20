package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hot-preference cache: one backing read until the key changes, whether the write came from another
 * TypingPreferences instance or through this one. Correction rejection hashes stay dynamic and are never cached. */
class TypingPreferencesCacheTest {
    @Test fun aCachedBooleanReadsOnceUntilItsKeyChanges() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertFalse(typing.smartQuotes)
        assertFalse(typing.smartQuotes)
        assertEquals(1, store.readsByKey[TypingPreferences.SMART_QUOTES])

        store.edit().putBoolean(TypingPreferences.SMART_QUOTES, true).apply()
        assertTrue(typing.smartQuotes)
        assertTrue(typing.smartQuotes)
        assertEquals(2, store.readsByKey[TypingPreferences.SMART_QUOTES])
    }

    @Test fun aWriteThroughTheSameObjectInvalidatesItsCachedValue() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertFalse(typing.smartQuotes)
        typing.smartQuotes = true
        assertTrue(typing.smartQuotes)
        assertTrue(typing.smartQuotes)
        assertEquals(2, store.readsByKey[TypingPreferences.SMART_QUOTES])
    }

    @Test fun aListenerSeesAWriteThroughAnotherInstanceWhenTheCacheListenerRunsFirst() {
        val store = CountingPrefs()
        val writer = TypingPreferences(store)
        val reader = TypingPreferences(store)
        assertFalse(reader.smartQuotes)
        var seen: Boolean? = null
        store.registerOnSharedPreferenceChangeListener { _, key ->
            if (key == TypingPreferences.SMART_QUOTES) seen = reader.smartQuotes
        }

        writer.smartQuotes = true

        assertEquals(true, seen)
    }

    @Test fun aListenerRegisteredFirstSeesAWriteThroughAnotherInstance() {
        val store = CountingPrefs()
        lateinit var writer: TypingPreferences
        lateinit var reader: TypingPreferences
        var seen: Boolean? = null
        store.registerOnSharedPreferenceChangeListener { _, key ->
            if (key == TypingPreferences.SMART_QUOTES) seen = reader.smartQuotes
        }
        writer = TypingPreferences(store)
        reader = TypingPreferences(store)
        assertFalse(reader.smartQuotes)

        writer.smartQuotes = true

        assertEquals(true, seen)
    }

    @Test fun aKeyAPreferenceListenerReactsToIsNeverCached() {
        val store = CountingPrefs()
        lateinit var reader: TypingPreferences
        var seen: Boolean? = null
        store.registerOnSharedPreferenceChangeListener { _, key ->
            if (key == TypingPreferences.NUMBER_ROW) seen = reader.numberRow
        }
        reader = TypingPreferences(store)
        assertFalse(reader.numberRow)
        assertFalse(reader.numberRow)
        assertEquals(2, store.readsByKey[TypingPreferences.NUMBER_ROW])

        store.edit().putBoolean(TypingPreferences.NUMBER_ROW, true).apply()

        assertEquals(true, seen)
        assertTrue(reader.numberRow)
        assertEquals(4, store.readsByKey[TypingPreferences.NUMBER_ROW])
    }

    @Test fun aCachedIntegerReadsOnceUntilItsKeyChanges() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertEquals(KeyClick.DEFAULT, typing.keyClickPercent)
        assertEquals(KeyClick.DEFAULT, typing.keyClickPercent)
        assertEquals(1, store.readsByKey[TypingPreferences.KEY_CLICK_PERCENT])

        store.edit().putInt(TypingPreferences.KEY_CLICK_PERCENT, 75).apply()
        assertEquals(75, typing.keyClickPercent)
        assertEquals(75, typing.keyClickPercent)
        assertEquals(2, store.readsByKey[TypingPreferences.KEY_CLICK_PERCENT])
    }

    @Test fun feedbackDerivedFromTwoCachedKeysFollowsEitherChange() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)
        assertNull(typing.vibrationPercent)

        store.edit().putBoolean(TypingPreferences.KEY_VIBRATION, true).apply()
        assertEquals(KeyVibration.DEFAULT, typing.vibrationPercent)
        store.edit().putInt(TypingPreferences.KEY_VIBRATION_PERCENT, 80).apply()
        assertEquals(80, typing.vibrationPercent)
        assertEquals(2, store.readsByKey[TypingPreferences.KEY_VIBRATION])
        assertEquals(2, store.readsByKey[TypingPreferences.KEY_VIBRATION_PERCENT])
    }

    @Test fun aCachedNullableStringReadsOnceUntilItsKeyChanges() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertNull(typing.lastTypingLanguage)
        assertNull(typing.lastTypingLanguage)
        assertEquals(1, store.readsByKey[TypingPreferences.LAST_TYPING_LANGUAGE])

        store.edit().putString(TypingPreferences.LAST_TYPING_LANGUAGE, "fr").apply()
        assertEquals("fr", typing.lastTypingLanguage)
        assertEquals("fr", typing.lastTypingLanguage)
        assertEquals(2, store.readsByKey[TypingPreferences.LAST_TYPING_LANGUAGE])
    }

    @Test fun aCachedEnumReadsOnceUntilItsKeyChanges() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertEquals(HoldDelay.Default, typing.holdDelay)
        assertEquals(HoldDelay.Default, typing.holdDelay)
        assertEquals(1, store.readsByKey[TypingPreferences.HOLD_DELAY])

        store.edit().putString(TypingPreferences.HOLD_DELAY, HoldDelay.VeryShort.key).apply()
        assertEquals(HoldDelay.VeryShort, typing.holdDelay)
        assertEquals(HoldDelay.VeryShort, typing.holdDelay)
        assertEquals(2, store.readsByKey[TypingPreferences.HOLD_DELAY])
    }

    @Test fun theHoldSpaceChoiceFollowsItsLegacySwitch() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertEquals(HoldSpace.Cursor, typing.holdSpace)
        assertEquals(HoldSpace.Cursor, typing.holdSpace)
        assertEquals(1, store.readsByKey[TypingPreferences.HOLD_SPACE])
        assertEquals(1, store.readsByKey[TypingPreferences.SPACE_HOLD_CURSOR])

        store.edit().putBoolean(TypingPreferences.SPACE_HOLD_CURSOR, false).apply()
        assertEquals(HoldSpace.Languages, typing.holdSpace)
        assertEquals(2, store.readsByKey[TypingPreferences.HOLD_SPACE])
        assertEquals(2, store.readsByKey[TypingPreferences.SPACE_HOLD_CURSOR])
    }

    @Test fun clearingTheStoreDropsEveryCachedValue() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        assertEquals(HoldDelay.Default, typing.holdDelay)
        assertEquals(HoldDelay.Default, typing.holdDelay)
        assertEquals(1, store.readsByKey[TypingPreferences.HOLD_DELAY])

        store.edit().putString(TypingPreferences.HOLD_DELAY, HoldDelay.VeryShort.key).apply()
        assertEquals(HoldDelay.VeryShort, typing.holdDelay)
        assertEquals(2, store.readsByKey[TypingPreferences.HOLD_DELAY])
        store.edit().clear().apply()
        assertEquals(HoldDelay.Default, typing.holdDelay)
        assertEquals(3, store.readsByKey[TypingPreferences.HOLD_DELAY])
    }

    @Test fun correctionRejectionReadsAreNeverCached() {
        val store = CountingPrefs()
        val typing = TypingPreferences(store)

        typing.blocked("en", "teh", "the")
        typing.blocked("en", "teh", "the")
        val rejectionReads = store.readsByKey.values.filter { it == 2 }
        assertEquals("dynamic rejection keys: ${store.readsByKey}", 1, rejectionReads.size)
    }
}
