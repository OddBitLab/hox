package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.VoiceCommand
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voice editing commands as the keyboard runs them, over a fake editor: small steps in one batch,
 * selections respected, password and unreadable fields refused, and everything a command removed offered
 * back on the same Undo chip a dictation uses. */
class VoiceCommandEngineTest {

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
            override fun putString(key: String?, value: String?) = this
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = this
            override fun clear() = this
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    /** A field in memory: text, cursor and selection, with the calls recorded. [lieDeletes] answers yes to
     * every surrounding-text delete and deletes nothing — the editor that must never get an Undo offer. */
    private class FakeEditor(var text: String = "", val lieDeletes: Boolean = false) : KeyboardTextTarget {
        var selStart = text.length
        var selEnd = text.length
        var readable = true
        var acceptDeletes = true
        var batches = 0
        var readCap = Int.MAX_VALUE
        /** Set, commit answers yes, keeps the text and only moves the selection where this says. */
        var lieCommit: ((Int, Int) -> Pair<Int, Int>)? = null
        val deleteCalls = ArrayList<Int>()
        val keys = ArrayList<Int>()
        val chords = ArrayList<Pair<Int, Int>>()

        private val from get() = minOf(selStart, selEnd)
        private val to get() = maxOf(selStart, selEnd)
        override val connected = true
        override fun before(length: Int) =
            if (!readable) null else text.substring(maxOf(0, from - minOf(length, readCap)), from)
        override fun after(length: Int) =
            if (!readable) null else text.substring(to, minOf(text.length, to + minOf(length, readCap)))
        override fun selected() = if (!readable) null else text.substring(from, to)
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String): Boolean {
            lieCommit?.let { val (s, e) = it(from, to); selStart = s; selEnd = e; return true }
            this.text = this.text.substring(0, from) + text + this.text.substring(to)
            selStart = from + text.length; selEnd = selStart
            return true
        }
        override fun deleteBefore(length: Int): Boolean {
            if (!acceptDeletes) return false
            deleteCalls += length
            if (lieDeletes) return true
            val at = (from - length).coerceAtLeast(0)
            text = text.substring(0, at) + text.substring(from)
            selStart = at; selEnd = at
            return true
        }
        override fun deleteCodePointsBefore(count: Int) = deleteBefore(count)
        override fun beginBatch() { batches++ }
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean {
            selStart = start.coerceIn(0, text.length); selEnd = end.coerceIn(0, text.length)
            return true
        }
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {
            keys += code
            if (code == KeyEvent.KEYCODE_DEL) {
                if (selStart != selEnd) commit("")
                else if (from > 0) { text = text.substring(0, from - 1) + text.substring(from); selStart = from - 1; selEnd = selStart }
            }
        }
        override fun sendChord(code: Int, meta: Int): Boolean {
            chords += code to meta
            if (code == KeyEvent.KEYCODE_A && meta == KeyEvent.META_CTRL_ON) { selStart = 0; selEnd = text.length; return true }
            return false
        }
    }

    private fun engine(editor: FakeEditor, password: Boolean = false, cursor: Int = editor.text.length): KeyboardEngine {
        // A fixed clock: the tracker's SystemClock default is not mocked on a plain JVM.
        val engine = KeyboardEngine(editor, TypingPreferences(MemoryPrefs()), { Spoken.English }, { null }, { error("unused") },
            clock = { 0L })
        engine.startInput(EditorInfo().apply {
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
            initialSelStart = cursor; initialSelEnd = cursor
        })
        return engine
    }

    @Test fun deleteLastWordTakesTheWordInOneBatchAndTheChipBringsItBack() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello ", editor.text)
        assertEquals(1, editor.batches)
        assertTrue(editor.deleteCalls.isNotEmpty())
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world", editor.text)
    }

    @Test fun deleteLastWordGoesInSmallSteps() {
        val editor = FakeEditor("Hi " + "x".repeat(100))
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hi ", editor.text)
        assertEquals(1, editor.batches)
        assertTrue("steps, not one giant delete: ${editor.deleteCalls}", editor.deleteCalls.size > 1)
        assertTrue(editor.deleteCalls.all { it <= 64 })
    }

    @Test fun deleteLastWordKeepsEmojiWhole() {
        val editor = FakeEditor("Hi \uD83D\uDC4D\uD83C\uDFFD")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hi ", editor.text)
    }

    @Test fun deleteLastSentenceRespectsAbbreviations() {
        val editor = FakeEditor("Il est parti. M. Dupont est arrivé.")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "fr"))
        assertEquals("Il est parti. ", editor.text)
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Il est parti. M. Dupont est arrivé.", editor.text)
    }

    @Test fun deleteLastSentenceOnOneSentenceTakesItAll() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        assertEquals("", editor.text)
    }

    @Test fun deleteLastSentenceAfterAClosingQuoteTakesOnlyTheLastSentence() {
        val editor = FakeEditor("He said \"Stop.\" Then left.")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        assertEquals("He said \"Stop.\" ", editor.text)
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("He said \"Stop.\" Then left.", editor.text)
    }

    @Test fun deleteLastSentenceOnOneQuotedSentenceStillTakesItAll() {
        val editor = FakeEditor("He said \"Stop.\"")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        assertEquals("", editor.text)
    }

    @Test fun deleteThatWithASelectionDeletesTheSelection() {
        val editor = FakeEditor("Hello brave world")
        editor.selStart = 6; editor.selEnd = 12
        val engine = engine(editor)
        engine.updateSelection(17, 17, 6, 12)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello world", editor.text)
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello brave world", editor.text)
    }

    @Test fun deleteThatOnASelectionTheEditorKeepsOffersNoUndo() {
        // Collapsed to the start, collapsed to the end, or left selected.
        val lies = listOf<(Int, Int) -> Pair<Int, Int>>({ s, _ -> s to s }, { _, e -> e to e }, { s, e -> s to e })
        for (lie in lies) {
            val editor = FakeEditor("Hello world")
            editor.selStart = 6; editor.selEnd = 11
            val engine = engine(editor)
            engine.updateSelection(11, 11, 6, 11)
            editor.lieCommit = lie
            assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
            assertFalse(engine.offersUndoDictation)
            editor.lieCommit = null
            engine.undoDictation()
            assertEquals("Hello world", editor.text)
        }
    }

    @Test fun deleteThatOnASelectionAmongRepeatedWordsStillOffersUndo() {
        for ((from, to) in listOf(0 to 3, 3 to 6, 6 to 8)) {
            val editor = FakeEditor("ha ha ha")
            editor.selStart = from; editor.selEnd = to
            val engine = engine(editor)
            engine.updateSelection(8, 8, from, to)
            assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
            assertTrue(engine.offersUndoDictation)
            engine.undoDictation()
            assertEquals("ha ha ha", editor.text)
        }
    }

    @Test fun deleteThatWithoutASelectionRemovesTheLastDictationAsTheChipDoes() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertEquals("Hello world.", editor.text)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("", editor.text)
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world.", editor.text)
    }

    @Test fun deleteThatWithNothingToRemoveDoesNothing() {
        val editor = FakeEditor("Hello")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello", editor.text)
    }

    @Test fun selectAllSelectsTheWholeField() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
        assertEquals("Hello world", editor.text)
        assertEquals(0, editor.selStart)
        assertEquals(11, editor.selEnd)
    }

    @Test fun selectAllAfterACursorMoveTheEditorNeverReportedStillSelectsEverything() {
        val editor = FakeEditor("Hello world. This is a test.")
        val engine = engine(editor)
        editor.selStart = 12; editor.selEnd = 12
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
        assertEquals(0, editor.selStart)
        assertEquals(28, editor.selEnd)
    }

    @Test fun selectAllOnAnEditorThatCapsItsReadsSelectsEverything() {
        for (cursor in listOf(0, 50, 2500, 5000)) {
            val editor = FakeEditor("x".repeat(5000))
            editor.readCap = 100
            editor.selStart = cursor; editor.selEnd = cursor
            val engine = engine(editor, cursor = cursor)
            assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
            assertEquals("from $cursor", 0, editor.selStart)
            assertEquals("from $cursor", 5000, editor.selEnd)
        }
    }

    @Test fun selectAllFromTheMiddleOfAnHonestFieldNeedsNoChord() {
        val editor = FakeEditor("Hello world")
        editor.selStart = 5; editor.selEnd = 5
        val engine = engine(editor, cursor = 5)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
        assertEquals(0, editor.selStart)
        assertEquals(11, editor.selEnd)
        assertTrue(editor.chords.isEmpty())
    }

    @Test fun deleteEverythingDeletesOnlyWhenTheFieldIsJustTheLastDictation() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteEverything, "en"))
        assertEquals("", editor.text)
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world.", editor.text)
    }

    @Test fun deleteEverythingWithMoreTextOnlySelectsAll() {
        val editor = FakeEditor("Earlier text. ")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        val before = editor.text
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteEverything, "en"))
        assertEquals(before, editor.text)
        assertEquals(0, editor.selStart)
        assertEquals(before.length, editor.selEnd)
    }

    @Test fun deleteEverythingWithoutADictationOnlySelectsAll() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteEverything, "en"))
        assertEquals("Hello world", editor.text)
        assertEquals(0, editor.selStart)
        assertEquals(11, editor.selEnd)
    }

    @Test fun passwordFieldsRefuseCommands() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor, password = true)
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
        assertEquals("Hello world", editor.text)
    }

    @Test fun fieldsThatRefuseTheirTextRefuseCommands() {
        val editor = FakeEditor("Hello world")
        editor.readable = false
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.SelectAll, "en"))
        assertEquals("Hello world", editor.text)
    }

    @Test fun nothingBeforeTheCursorIsNothingToDo() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        val spaces = FakeEditor("   ")
        assertEquals(VoiceCommandResult.Nothing, engine(spaces).voiceCommand(VoiceCommand.DeleteLastWord, "en"))
    }

    @Test fun aFieldThatIgnoresDeletesGetsKeyPresses() {
        val editor = FakeEditor("Hello world")
        editor.acceptDeletes = false
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello ", editor.text)
        assertTrue(editor.keys.contains(KeyEvent.KEYCODE_DEL))
    }

    @Test fun movingTheCursorEndsTheChipOffer() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertTrue(engine.offersUndoDictation)
        editor.selStart = 0; editor.selEnd = 0
        engine.updateSelection(6, 6, 0, 0)
        assertFalse(engine.offersUndoDictation)
    }

    /** The chip's 12 s having passed, without waiting on a clock: a cursor move away ends the visible
     * offer (updateSelection) while the kept record stays — the state the timeout itself leaves. */
    private fun pastTheChip(editor: FakeEditor, engine: KeyboardEngine) {
        val cursor = editor.selStart
        editor.selStart = 0; editor.selEnd = 0
        engine.updateSelection(cursor, cursor, 0, 0)
        editor.selStart = cursor; editor.selEnd = cursor
        engine.updateSelection(0, 0, cursor, cursor)
        assertFalse("the visible offer is gone", engine.offersUndoDictation)
    }

    @Test fun undoThatAfterACommandRemovalPutsTheTextBack() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello ", editor.text)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals("Hello world", editor.text)
    }

    @Test fun undoThatAfterAnOrdinaryDictationRemovesItAsToday() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals("", editor.text)
        // As today: the chip then offers the dictation back.
        assertTrue(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world.", editor.text)
    }

    @Test fun undoThatWithNothingToUndoIsNothing() {
        val editor = FakeEditor("Hello")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals("Hello", editor.text)
    }

    @Test fun deleteThatAfterACommandRemovalHasNothingLeftToDelete() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello ", editor.text)
    }

    @Test fun deleteThatStillWorksAfterTheChipHasGone() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        pastTheChip(editor, engine)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("", editor.text)
        // A fresh removal always re-offers the chip.
        assertTrue(engine.offersUndoDictation)
    }

    @Test fun undoThatStillWorksAfterTheChipHasGone() {
        val editor = FakeEditor("Hello world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        pastTheChip(editor, engine)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals("Hello world", editor.text)
    }

    @Test fun deleteThatAfterAnEditSinceTheDictationIsNothing() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        pastTheChip(editor, engine)
        engine.pasted() // any edit through the keyboard ends the kept record too
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello world.", editor.text)
    }

    @Test fun deleteThatOnAFieldThatNoLongerEndsWithTheDictationIsNothing() {
        val editor = FakeEditor("")
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        pastTheChip(editor, engine)
        editor.text = "Hello world. More."
        editor.selStart = editor.text.length; editor.selEnd = editor.selStart
        engine.updateSelection(12, 12, editor.selStart, editor.selEnd)
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello world. More.", editor.text)
    }

    @Test fun wordAndSentenceCommandsLeaveASelectionAlone() {
        val editor = FakeEditor("Hello brave world")
        editor.selStart = 6; editor.selEnd = 12
        val engine = engine(editor)
        engine.updateSelection(17, 17, 6, 12)
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Nothing, engine.voiceCommand(VoiceCommand.DeleteLastSentence, "en"))
        assertEquals("Hello brave world", editor.text)
        assertEquals(6, editor.selStart)
        assertEquals(12, editor.selEnd)
        // "delete that" is the command that takes a selection.
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello world", editor.text)
    }

    @Test fun twoCommandsOneAfterTheOther() {
        val editor = FakeEditor("Hello brave world")
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello ", editor.text)
        // The second removal is the one the chip and "undo that" hold.
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals("Hello brave ", editor.text)
    }

    @Test fun anEditorThatAnswersYesAndDeletesNothingGetsNoUndo() {
        val editor = FakeEditor("Hello world", lieDeletes = true)
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello world", editor.text)
        assertFalse("no Undo offer for a delete that never happened", engine.offersUndoDictation)
        engine.undoDictation() // the chip must not type the text in over the copy still there
        assertEquals("Hello world", editor.text)
        // Remembered as ignoring surrounding-text deletes: the next command takes the Delete key.
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals("Hello ", editor.text)
        assertTrue(editor.keys.contains(KeyEvent.KEYCODE_DEL))
    }

    @Test fun anEditorThatAnswersYesAndDeletesNothingGetsNoUndoForDeleteThat() {
        val editor = FakeEditor("", lieDeletes = true)
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertEquals("Hello world.", editor.text)
        assertFalse(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world.", editor.text)
    }

    @Test fun deleteEverythingOnAnEditorThatDeletesNothingOffersNoUndo() {
        val editor = FakeEditor("", lieDeletes = true)
        val engine = engine(editor)
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertEquals(VoiceCommandResult.Unavailable, engine.voiceCommand(VoiceCommand.DeleteEverything, "en"))
        assertEquals("Hello world.", editor.text)
        assertFalse(engine.offersUndoDictation)
        engine.undoDictation()
        assertEquals("Hello world.", editor.text)
    }

    @Test fun deleteLastWordInAVeryLongTextWorksAndCanBeUndone() {
        val long = (1..1500).joinToString(" ") { "word$it" }
        val editor = FakeEditor(long)
        val engine = engine(editor)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteLastWord, "en"))
        assertEquals(long.substringBeforeLast(" word1500"), editor.text.trimEnd())
        assertTrue(engine.offersUndoDictation)
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.UndoThat, "en"))
        assertEquals(long, editor.text)
    }

    @Test fun theSameWordsDictatedTwiceGoOneAtATime() {
        val editor = FakeEditor()
        val engine = engine(editor)
        repeat(3) { engine.insertDictation(if (it == 0) "Hello." else " Hello.", "en") }
        val all = editor.text
        assertEquals(VoiceCommandResult.Ran, engine.voiceCommand(VoiceCommand.DeleteThat, "en"))
        assertTrue(editor.text.length < all.length)
        assertTrue(engine.offersUndoDictation)
    }
}
