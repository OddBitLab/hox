package com.oddbitlab.hox.keyboard

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** Key-map cases from the independent hostile-editor fix, adapted to this branch's InputConnectionTarget. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InputConnectionTargetPortTest {
    private class Recording : InputConnectionWrapper(null, false) {
        val events = ArrayList<KeyEvent>()
        override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return true }
        override fun beginBatchEdit() = true
        override fun endBatchEdit() = true
    }

    private fun target(connection: InputConnection, events: Array<KeyEvent>) =
        InputConnectionTarget({ connection }, keyEvents = { events })

    @Test fun aThrowingEditorActionIsRememberedAsAThrow() {
        val throwing = object : InputConnectionWrapper(null, false) {
            override fun performEditorAction(editorAction: Int): Boolean = throw RuntimeException("dead editor")
        }
        val target = target(throwing, emptyArray())

        assertFalse(target.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND))

        assertTrue(target.editorActionThrew)
    }

    @Test fun anUnknownKeyDownIsNotAKeyMappableCharacter() {
        val ic = Recording()
        val placeholder = arrayOf(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_UNKNOWN))

        assertFalse(target(ic, placeholder).typeKeys("é"))
        assertEquals("a placeholder must not be sent as though it were a real key", 0, ic.events.size)
    }

    @Test fun aCharactersEventMixedWithRealKeysStillRejectsTheMapping() {
        val ic = Recording()
        val mixed = arrayOf(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
            KeyEvent(SystemClock.uptimeMillis(), "é", KeyCharacterMap.VIRTUAL_KEYBOARD, 0),
        )

        assertFalse(target(ic, mixed).typeKeys("aé"))
        assertEquals("no part of a mapping that includes character delivery may be sent as keys", 0, ic.events.size)
    }

    @Test fun aCheckedMappingIsTheArrayThatIsSent() {
        val ic = Recording()
        var lookups = 0
        val mapping = arrayOf(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
            KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A))
        val target = InputConnectionTarget({ ic }, keyEvents = { lookups++; mapping })

        assertTrue(target.canTypeKeys("a"))
        assertTrue(target.typeKeys("a"))

        assertEquals(1, lookups)
        assertEquals(2, ic.events.size)
    }

    @Test fun anActionMultiplePlaceholderIsNotSentOnceAsKeysAndAgainAsCharacters() {
        val ic = Recording()
        val placeholder = arrayOf(KeyEvent(SystemClock.uptimeMillis(), "é", KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
        val target = target(ic, placeholder)

        assertFalse(target.typeKeys("é"))
        assertEquals("the key-mapped pass must leave a characters placeholder alone", 0, ic.events.size)
        assertTrue(target.sendCharacters("é"))
        assertEquals(1, ic.events.size)
        assertEquals(KeyEvent.ACTION_MULTIPLE, ic.events.single().action)
    }

    @Test fun repeatedKeySendsAreMappedAgainAndRestamped() {
        val ic = Recording()
        var lookups = 0
        val mapping = arrayOf(
            KeyEvent(1, 1, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, KeyEvent.META_SHIFT_ON,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 9, KeyEvent.FLAG_TRACKING, InputDevice.SOURCE_KEYBOARD),
            KeyEvent(1, 2, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 9, 0, InputDevice.SOURCE_KEYBOARD))
        val target = InputConnectionTarget({ ic }, keyEvents = { lookups++; mapping })

        assertTrue(target.typeKeys("a"))
        val first = ic.events.toList()
        ShadowSystemClock.advanceBy(20, TimeUnit.MILLISECONDS)
        assertTrue(target.typeKeys("a"))
        val second = ic.events.drop(first.size)

        assertEquals(2, lookups)
        assertTrue(second[0].downTime > first[0].downTime)
        assertTrue(second[0].eventTime > first[0].eventTime)
        assertEquals(KeyEvent.META_SHIFT_ON, second[0].metaState)
        assertTrue(second[0].flags and KeyEvent.FLAG_TRACKING != 0)
        val soft = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        assertTrue(second.all { it.flags and soft == soft })
    }

    @Test fun aThrowingKeyLookupIsNotCached() {
        val ic = Recording()
        var lookups = 0
        var failing = true
        val mapping = arrayOf(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
            KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A))
        val target = InputConnectionTarget({ ic }, keyEvents = {
            lookups++
            if (failing) throw IllegalStateException("key map gone") else mapping
        })

        assertFalse(target.typeKeys("a"))
        failing = false
        assertTrue(target.typeKeys("a"))

        assertEquals(2, lookups)
    }
}
