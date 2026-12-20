package com.oddbitlab.hox.keyboard

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real InputConnection-backed target against connections that are missing, answer nothing or throw. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InputConnectionTargetTest {
    /** A connection that records key events and answers every other call as a hostile editor would. */
    private open class Recording : InputConnectionWrapper(null, false) {
        val events = ArrayList<KeyEvent>()
        override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return true }
        override fun beginBatchEdit() = true
        override fun endBatchEdit() = true
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = null
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = null
        override fun getSelectedText(flags: Int): CharSequence? = null
        override fun deleteSurroundingText(before: Int, after: Int) = false
        override fun commitText(text: CharSequence?, newCursorPosition: Int) = false
        override fun performContextMenuAction(id: Int) = false
    }

    private fun target(connection: InputConnection?) = InputConnectionTarget({ connection })

    @Test fun noConnectionAnswersNothingAndNeverThrows() {
        val none = target(null)
        assertFalse(none.connected)
        assertNull(none.before(5)); assertNull(none.after(5)); assertNull(none.selected())
        assertFalse(none.commit("a")); assertFalse(none.deleteBefore(1)); assertFalse(none.typeKeys("a"))
        assertFalse(none.pasteFromEditor()); assertFalse(none.sendChord(KeyEvent.KEYCODE_V, 0))
        none.sendKey(KeyEvent.KEYCODE_DEL)
        assertEquals(0, none.capsMode(1))
    }

    @Test fun aConnectionThatThrowsAnswersNothing() {
        // The wrapper has no target, so every call it doesn't override throws, as a dying editor's binding may.
        val dying = target(InputConnectionWrapper(null, false))
        assertTrue(dying.connected)
        assertNull(dying.before(5)); assertNull(dying.selected())
        assertFalse(dying.commit("a")); assertFalse(dying.deleteBefore(1)); assertFalse(dying.deleteCodePointsBefore(1))
        assertFalse(dying.pasteFromEditor()); assertFalse(dying.typeKeys("a")); assertFalse(dying.setSelection(0, 0))
        dying.sendKey(KeyEvent.KEYCODE_DEL); dying.beginBatch(); dying.endBatch(); dying.finishComposing()
    }

    @Test fun aConnectionLookupThatThrowsIsNoConnection() {
        val broken = InputConnectionTarget({ throw IllegalStateException("no binding") })
        assertFalse(broken.connected)
        assertFalse(broken.commit("a"))
    }

    @Test fun deleteIsADownAndUpOfTheDeleteKey() {
        val ic = Recording()
        target(ic).sendKey(KeyEvent.KEYCODE_DEL)
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), ic.events.map { it.action })
        assertTrue(ic.events.all { it.keyCode == KeyEvent.KEYCODE_DEL })
    }

    @Test fun aChordCarriesItsModifier() {
        val ic = Recording()
        assertTrue(target(ic).sendChord(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON))
        assertTrue(ic.events.all { it.keyCode == KeyEvent.KEYCODE_V && it.isCtrlPressed })
    }

    @Test fun textThatHasKeysIsTypedAsKeyPresses() {
        val ic = Recording()
        assertTrue(target(ic).typeKeys("hi"))
        val letters = ic.events.filter { it.action == KeyEvent.ACTION_DOWN }.map { it.keyCode }
        assertEquals(listOf(KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_I), letters)
    }

    @Test fun typedKeysReportFalseWhenTheEditorTakesNone() {
        val ic = object : Recording() { override fun sendKeyEvent(event: KeyEvent) = false }
        assertFalse(target(ic).typeKeys("hi"))
        assertFalse(target(ic).typeKeys(""))
    }

    @Test fun pasteIsTheEditorsOwnContextMenuAction() {
        var asked = -1
        val ic = object : Recording() {
            override fun performContextMenuAction(id: Int): Boolean { asked = id; return true }
        }
        assertTrue(target(ic).pasteFromEditor())
        assertEquals(android.R.id.paste, asked)
    }

    @Test fun nullAnswersAreNullNotEmpty() {
        val t = target(Recording())
        assertNull(t.before(5)); assertNull(t.after(5)); assertNull(t.selected())
        assertFalse(t.commit("a")); assertFalse(t.deleteBefore(1))
    }

    @Test fun textWithACharacterThatHasNoKeyIsNotSentAsKeysAtAll() {
        val ic = Recording()
        val noAccent = InputConnectionTarget({ ic }, keyEvents = { chars -> if (chars.any { it.code > 0x7f }) null else arrayOf(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_E)) })
        assertFalse(noAccent.typeKeys("é"))
        assertFalse(noAccent.typeKeys("été"))
        assertEquals(0, ic.events.size)
    }

    @Test fun charactersAreOneKeyEventAndTheAnswerIsOnlyTheTransport() {
        val ic = Recording()
        assertTrue(target(ic).sendCharacters("é"))
        assertEquals(listOf(KeyEvent.ACTION_MULTIPLE), ic.events.map { it.action })
        assertEquals("é", ic.events.single().characters)
    }

    @Test fun everyKeyUpIsSentWhateverAnEarlierEventAnswered() {
        val shiftA = arrayOf(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT), KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
            KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A), KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT))
        // The first answer is false, then the connection answers true: all four still go, and a partial send is a delivery.
        var first = true
        val ic = object : Recording() {
            override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return (!first).also { first = false } }
        }
        assertTrue(InputConnectionTarget({ ic }, keyEvents = { shiftA }).typeKeys("A"))
        assertEquals(4, ic.events.size)
        // A connection that throws at the letter's up still gets every other event tried, and the accepted down is a delivery.
        var n = 0
        val dying = object : Recording() {
            override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); if (n++ == 2) throw IllegalStateException("gone"); return true }
        }
        assertTrue(InputConnectionTarget({ dying }, keyEvents = { shiftA }).typeKeys("A"))
        assertEquals(4, dying.events.size)
    }

    @Test fun aChordsUpIsSentAfterADownThatWasRefusedAndComesLater() {
        val ic = object : Recording() {
            override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return event.action != KeyEvent.ACTION_DOWN }
        }
        assertFalse(target(ic).sendChord(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON))
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), ic.events.map { it.action })
        assertTrue(ic.events[1].eventTime >= ic.events[0].eventTime)
        assertEquals(ic.events[0].downTime, ic.events[1].downTime)
    }

    @Test fun anEditorThatThrowsIsRecordedByCallNameOnlyOncePerMinute() {
        val lines = ArrayList<String>()
        val t = InputConnectionTarget({ InputConnectionWrapper(null, false) }, problem = { call, _ -> lines.add(call) })
        repeat(5) { t.before(3); t.commit("secret text") }
        assertEquals(listOf("getTextBeforeCursor", "commitText"), lines)
        assertTrue(t.commitThrew)
        assertTrue(lines.none { it.contains("secret") })
    }

    @Test fun aBatchEditThatThrowsStillSendsTheKeyDownAndUp() {
        val ic = object : Recording() {
            override fun beginBatchEdit(): Boolean = throw IllegalStateException("no batch")
            override fun endBatchEdit(): Boolean = throw IllegalStateException("no batch")
        }
        val t = InputConnectionTarget({ ic }, problem = { _, _ -> })
        assertTrue(t.sendChord(KeyEvent.KEYCODE_DEL, 0))
        t.sendKey(KeyEvent.KEYCODE_ENTER)
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP, KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), ic.events.map { it.action })
        assertTrue(InputConnectionTarget({ ic }, problem = { _, _ -> }).typeKeys("hi"))
    }

    @Test fun aKeyPressNeedsNoBatchOfItsOwn() {
        var batches = 0
        val ic = object : Recording() {
            override fun beginBatchEdit(): Boolean { batches++; return true }
        }
        target(ic).sendKey(KeyEvent.KEYCODE_DEL)
        assertEquals(0, batches)
    }

    @Test fun onlyAnAcceptedDownOfACharactersKeyIsADelivery() {
        val shiftA = arrayOf(
            KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT), KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A),
            KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A), KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT))
        // An editor that refuses downs and accepts ups, or accepts only the Shift down: nothing was typed.
        val upsOnly = object : Recording() {
            override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return event.action == KeyEvent.ACTION_UP }
        }
        assertFalse(InputConnectionTarget({ upsOnly }, keyEvents = { shiftA }).typeKeys("A"))
        assertEquals(4, upsOnly.events.size)
        val shiftOnly = object : Recording() {
            override fun sendKeyEvent(event: KeyEvent): Boolean { events.add(event); return event.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT }
        }
        assertFalse(InputConnectionTarget({ shiftOnly }, keyEvents = { shiftA }).typeKeys("A"))
        assertEquals(4, shiftOnly.events.size)
        assertTrue(InputConnectionTarget({ Recording() }, keyEvents = { shiftA }).typeKeys("A"))
    }

    @Test fun typedKeysCarryTheSoftKeyboardFlagsOfAKeyPress() {
        val ic = Recording()
        assertTrue(target(ic).typeKeys("hi"))
        val soft = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
        assertTrue(ic.events.isNotEmpty())
        assertTrue(ic.events.all { it.flags and soft == soft })
        target(ic).sendKey(KeyEvent.KEYCODE_DEL)
    }

    @Test fun theStoredProblemHoldsTheCallNameAndExceptionClassNeverTheEditorsText() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        com.oddbitlab.hox.problems.HexProblems.clearForTest(context)
        // The recorder needs the application context once; recording with it also makes the target's default sink work.
        com.oddbitlab.hox.problems.HexProblems.record(context, com.oddbitlab.hox.problems.ProblemArea.Keyboard,
            com.oddbitlab.hox.problems.ProblemLevel.Info, "start")
        val leaky = object : Recording() {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
                throw IllegalStateException("user typed: my secret password 1234")
        }
        assertFalse(InputConnectionTarget({ leaky }).commit("my secret password 1234"))
        val stored = com.oddbitlab.hox.problems.HexProblems.entries(context).first()
        assertEquals("editor_call_threw call=commitText", stored.message)
        assertEquals(IllegalStateException::class.java.name, stored.exception)
        val everything = stored.message + stored.exception + stored.frames.joinToString() +
            java.io.File(context.filesDir, "hex-problems.json").takeIf { it.exists() }?.readText().orEmpty()
        assertFalse(everything.contains("secret"))
        assertFalse(everything.contains("1234"))
        com.oddbitlab.hox.problems.HexProblems.clearForTest(context)
    }
}
