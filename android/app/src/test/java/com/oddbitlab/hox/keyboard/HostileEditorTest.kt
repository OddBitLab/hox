package com.oddbitlab.hox.keyboard

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.TouchPlane
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Editors that answer oddly: a canvas or WebView cell editor (Google Sheets), a terminal, an app that rejects
 * commits or restarts its input on every key. Backspace, typing, paste and dictation must still work in every one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HostileEditorTest {
    /** An editor whose answers are set by flags; its own text changes only the way a real one's would. */
    private class Hostile(initial: String = "", cursor: Int = initial.length) : KeyboardTextTarget {
        val text = StringBuilder(initial)
        var start = cursor
        var end = cursor
        /** getTextBeforeCursor, getTextAfterCursor and getSelectedText answer null. */
        var unreadable = false
        /** deleteSurroundingText answers false, changing nothing. */
        var deleteRefused = false
        /** deleteSurroundingText answers true, changing nothing. */
        var deleteIgnored = false
        /** commitText answers false, changing nothing. */
        var commitRefused = false
        /** commitText throws after applying the text, as a dying editor may. */
        var commitThrows = false
        override var commitThrew = false
            private set
        /** The editor takes no key presses at all. */
        var keysIgnored = false
        /** The characters event is accepted (answers true) even while key presses are ignored: it may have been applied. */
        var charactersAccepted = false
        var chordsIgnored = false
        var pasteAvailable = true
        var gone = false
        /** For this many deletes the first read after each still answers the text as it was before that delete (an editor
         * that applies edits a moment later). */
        var staleAfterDeletes = 0
        private var stale: String? = null
        var selectedReads = 0
        val keys = ArrayList<Int>()
        val chords = ArrayList<Pair<Int, Int>>()
        val typedKeys = ArrayList<String>()
        var commits = 0
        var pastes = 0

        override val connected get() = !gone
        override fun before(length: Int): String? {
            if (unreadable) return null
            val old = stale
            if (old != null) { stale = null; return old.takeLast(length) }
            return text.substring(0, start).takeLast(length)
        }
        override fun after(length: Int) = if (unreadable) null else text.substring(end, minOf(text.length, end + length))
        override fun selected(): String? {
            selectedReads++
            return if (unreadable || start == end) null else text.substring(minOf(start, end), maxOf(start, end))
        }
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String): Boolean {
            commits++
            commitThrew = false
            if (commitThrows) {
                commitThrew = true
                if (!gone) put(text)
                return false
            }
            if (commitRefused || gone) return false
            put(text)
            return true
        }
        override fun deleteBefore(length: Int): Boolean {
            if (deleteRefused) return false
            if (!deleteIgnored) {
                if (staleAfterDeletes > 0) { staleAfterDeletes--; stale = text.substring(0, start) }
                val lo = (start - length).coerceAtLeast(0); text.delete(lo, start); start = lo; end = lo
            }
            return true
        }
        override fun deleteCodePointsBefore(count: Int) = deleteBefore(count)
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean { this.start = start; this.end = end; return true }
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {
            keys.add(code)
            if (keysIgnored || gone) return
            when (code) {
                KeyEvent.KEYCODE_DEL -> if (start != end) put("") else if (start > 0) { text.delete(start - 1, start); start--; end = start }
                KeyEvent.KEYCODE_ENTER -> put("\n")
            }
        }
        /** getEvents answers null for a character with no key (an accent): the real target then sends nothing. */
        var unmappable: (Char) -> Boolean = { false }
        val characters = ArrayList<String>()
        override fun typeKeys(text: String): Boolean {
            if (keysIgnored || gone || text.any(unmappable)) return false
            typedKeys.add(text); put(text)
            return true
        }
        // Key-map coverage only, as InputConnectionTarget.canTypeKeys: transport refusal is typeKeys' answer.
        override fun canTypeKeys(text: String) = text.none(unmappable)
        override fun sendCharacters(text: String): Boolean { characters.add(text); return (charactersAccepted || !keysIgnored) && !gone }
        override fun sendChord(code: Int, meta: Int): Boolean {
            chords.add(code to meta)
            return !chordsIgnored
        }
        override fun pasteFromEditor(): Boolean { pastes++; return pasteAvailable }

        private fun put(value: String) {
            val lo = minOf(start, end); val hi = maxOf(start, end)
            text.replace(lo, hi, value)
            start = lo + value.length; end = start
        }
        override fun toString() = text.toString()
    }

    private class Harness(
        val editor: Hostile,
        inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        /** The selection the editor reported when the field started, which a stale one has wrong. */
        reportedStart: Int = editor.start,
        reportedEnd: Int = editor.end,
    ) {
        val engine = KeyboardEngine(
            target = editor,
            feedback = TypingPreferences(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("hostile", 0))
                .apply { localCurrency = false },
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { SpatialDecoder(model) },
            clock = { 1_000L },
            main = null,
        ).also {
            it.surface = object : KeyboardSurface {
                override fun showPage(page: KeyboardPage) {}
                override fun shown(slots: List<com.oddbitlab.hox.typing.Suggestion?>) {}
                override fun undoDictation(shown: Boolean) {}
            }
            it.startInput(EditorInfo().apply {
                this.inputType = inputType
                initialSelStart = reportedStart
                initialSelEnd = reportedEnd
            })
            it.configureTyping()
        }
        private val grid = layoutGrid()
        fun tap(word: String) {
            for (ch in word) {
                val p = grid.centres.getValue(ch)
                engine.letter(ch.toString(), p.x, p.y, grid)
            }
        }
    }

    private companion object {
        val model: TypingModel by lazy { TypingModel.file(File("src/main/assets/typing/en.hextm"), "en") }

        fun layoutGrid(): KeyGrid {
            val rows = KeyboardLetters.rows("en")
            val cols = rows.maxOf { it.length }
            val centres = LinkedHashMap<Char, KeyPoint>()
            val caps = ArrayList<KeyRect>(); val cells = ArrayList<KeyRect>()
            val rowIdx = ArrayList<Int>(); val keys = ArrayList<Char>()
            for ((r, line) in rows.withIndex()) for ((i, c) in line.withIndex()) {
                if (!c.isLetter()) continue
                val cx = ((cols - line.length) / 2.0 + i + 0.5) * 40.0
                val cy = (r + 0.5) * 56.0
                centres[c] = KeyPoint(cx, cy); keys += c
                caps += KeyRect(cx - 17.0, cy - 24.0, cx + 17.0, cy + 24.0)
                cells += KeyRect(cx - 20.0, cy - 28.0, cx + 20.0, cy + 28.0)
                rowIdx += r
            }
            val plane = TouchPlane("38|portrait|", keys.toCharArray(), caps.toTypedArray(), cells.toTypedArray(), rowIdx.toIntArray(), 40.0, 56.0)
            return KeyGrid(centres, 40.0, 56.0, KeyRect(64.0, 212.0, 304.0, 257.0), plane)
        }
    }

    // ---- Backspace ----

    @Test fun backspaceWorksWhenTheEditorAnswersNullForEveryRead() {
        val sheet = Hostile("hello").apply { unreadable = true; deleteIgnored = true }
        val h = Harness(sheet)
        h.engine.delete()
        h.engine.delete()
        assertEquals("hel", sheet.toString())
        assertEquals(listOf(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_DEL), sheet.keys)
    }

    @Test fun backspaceWorksWhenDeleteSurroundingTextAnswersFalse() {
        val sheet = Hostile("hello").apply { deleteRefused = true }
        Harness(sheet).engine.delete()
        assertEquals("hell", sheet.toString())
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), sheet.keys)
    }

    @Test fun backspaceIsStillOneDeleteInAnEditorThatReadsAndDeletes() {
        val note = Hostile("hello")
        Harness(note).engine.delete()
        assertEquals("hell", note.toString())
        assertEquals(emptyList<Int>(), note.keys)
    }

    @Test fun backspaceWorksWhenTheEditorAcceptsTheDeleteAndIgnoresIt() {
        // A contenteditable or canvas bridge: readable text, deleteSurroundingText answers true, nothing changes. One
        // unchanged read may be a stale one, so only the second in a row moves the field to the Delete key.
        val doc = Hostile("hello world").apply { deleteIgnored = true }
        val h = Harness(doc)
        h.engine.delete(); h.engine.delete()
        assertEquals(emptyList<Int>(), doc.keys)
        h.engine.delete(); h.engine.delete()
        assertEquals("hello wor", doc.toString())
        assertEquals(List(2) { KeyEvent.KEYCODE_DEL }, doc.keys)
        // Held-delete words step aside to single deletes there.
        assertEquals(-1, h.engine.deleteWord())
    }

    @Test fun aStaleReadAfterTheFirstDeleteNeverDeletesTwice() {
        // The editor deletes properly, but the next read still shows the old text once. One unchanged read is not
        // enough to doubt the delete, and the Delete key is never sent beside an accepted delete.
        val doc = Hostile("hello world").apply { staleAfterDeletes = 1 }
        val h = Harness(doc)
        h.engine.delete()
        assertEquals("hello worl", doc.toString())
        h.engine.delete(); h.engine.delete(); h.engine.delete()
        assertEquals("hello w", doc.toString())
        assertEquals(emptyList<Int>(), doc.keys)
        // It still counts as a working delete: held Delete may delete words.
        assertTrue(h.engine.deleteWord() != -1)
    }

    @Test fun anEditorThatIsStaleAfterEveryDeleteIsNeverMovedToTheKey() {
        // Each read shows the text as it was before the latest delete: always a step behind, never unchanged twice.
        val doc = Hostile("hello world").apply { staleAfterDeletes = Int.MAX_VALUE }
        val h = Harness(doc)
        repeat(5) { h.engine.delete() }
        assertEquals("hello ", doc.toString())
        assertEquals(emptyList<Int>(), doc.keys)
    }

    @Test fun anEditorThatIgnoresDeletesLosesNoCharacterToTheCheck() {
        // Two presses go to the ignored delete; every later one is the key, and none is ever doubled.
        val doc = Hostile("abcdefgh").apply { deleteIgnored = true }
        val h = Harness(doc)
        repeat(5) { h.engine.delete() }
        assertEquals("abcde", doc.toString())
        assertEquals(3, doc.keys.size)
    }

    @Test fun anEditorThatDeletesProperlyIsNeverSentTheKeyEvenWhenHeld() {
        val note = Hostile("hello world")
        val h = Harness(note)
        repeat(4) { h.engine.delete() }
        assertEquals("hello w", note.toString())
        assertEquals(emptyList<Int>(), note.keys)
    }

    @Test fun anEditorThatIgnoresTheDeleteIsRetriedAfterItRestartsOnTheNextField() {
        val doc = Hostile("abcdef").apply { deleteIgnored = true }
        val h = Harness(doc)
        repeat(3) { h.engine.delete() }
        assertEquals("abcde", doc.toString())
        assertEquals(1, doc.keys.size)
        doc.deleteIgnored = false
        h.engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; initialSelStart = 5; initialSelEnd = 5 })
        h.engine.delete()
        assertEquals("abcd", doc.toString())
        assertEquals(1, doc.keys.size)
    }

    /** What a real editor does after each edit: tells the keyboard where its cursor is now. */
    private fun Harness.reported(doc: Hostile, oldStart: Int, oldEnd: Int) = engine.updateSelection(oldStart, oldEnd, doc.start, doc.end)

    @Test fun anEditorThatReportsItsCursorAfterEveryDeleteIsTrustedAsWorking() {
        // The system reports the selection after each delete: that is not an edit of the person's, so the check still
        // compares the two reads, finds a change and trusts the delete for good (it is never checked or keyed again).
        val doc = Hostile("hello world and more")
        val h = Harness(doc)
        repeat(2) { val s = doc.start; h.engine.delete(); h.reported(doc, s, s) }
        assertEquals("hello world and mo", doc.toString())
        doc.deleteIgnored = true
        repeat(4) { h.engine.delete() }
        assertEquals(emptyList<Int>(), doc.keys)
        assertTrue(h.engine.deleteWord() != -1)
    }

    @Test fun aCursorMovedByTouchBetweenTwoIgnoredDeletesIsNotATrustedDelete() {
        // The second read differs only because the cursor went elsewhere: the delete did nothing, and the field still ends
        // up on the Delete key once two deletes in a row leave the text alone.
        val doc = Hostile("hello world foo bar").apply { deleteIgnored = true }
        val h = Harness(doc)
        h.engine.delete()
        doc.start = 5; doc.end = 5
        h.engine.updateSelection(18, 18, 5, 5)
        h.engine.delete(); h.engine.delete()
        assertEquals(emptyList<Int>(), doc.keys)
        h.engine.delete()
        assertEquals(1, doc.keys.size)
        assertEquals("hell world foo bar", doc.toString())
        assertEquals(-1, h.engine.deleteWord())
    }

    @Test fun aSelectionTheEditorNeverReportedLeavesTheCursorAtItsStartAfterTheDelete() {
        val doc = Hostile("hello world", cursor = 11).apply { start = 6 }
        val h = Harness(doc, reportedStart = 11, reportedEnd = 11)
        h.engine.delete()
        assertEquals("hello ", doc.toString())
        assertEquals(6, h.engine.cachedCaret)
    }

    @Test fun backspaceDeletesTheRealSelectionWhenTheReportedCursorIsStale() {
        // The editor said "everything is selected" at start, but it holds a plain cursor: committing nothing over
        // no selection would do nothing, so Delete would be dead. The key press removes the character before it.
        val sheet = Hostile("hello")
        val h = Harness(sheet, reportedStart = 0, reportedEnd = 5)
        h.engine.delete()
        assertEquals("hell", sheet.toString())
        assertEquals(0, sheet.commits)
    }

    @Test fun backspaceRemovesARealSelection() {
        val note = Hostile("hello world", cursor = 11).apply { start = 6 }
        Harness(note, reportedStart = 6, reportedEnd = 11).engine.delete()
        assertEquals("hello ", note.toString())
    }

    @Test fun backspaceRemovesASelectionWhenTheEditorCannotReadItBack() {
        val sheet = Hostile("hello world").apply { start = 6; unreadable = true }
        Harness(sheet, reportedStart = 6, reportedEnd = 11).engine.delete()
        assertEquals("hello ", sheet.toString())
    }

    @Test fun backspaceInATerminalIsTheKeyPress() {
        val term = Hostile("ls").apply { unreadable = true }
        Harness(term, inputType = InputType.TYPE_NULL).engine.delete()
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), term.keys)
        assertEquals("l", term.toString())
    }

    @Test fun backspaceInAPasswordFieldNeverReadsAndStillDeletes() {
        val pin = Hostile("1234").apply { unreadable = true }
        val h = Harness(pin, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        h.engine.delete()
        assertEquals("123", pin.toString())
        assertEquals(emptyList<Int>(), pin.keys)
        pin.deleteRefused = true
        h.engine.delete()
        assertEquals("12", pin.toString())
    }

    @Test fun deleteWithNoConnectionDoesNothingAndDoesNotCrash() {
        val gone = Hostile("hello").apply { this.gone = true }
        val h = Harness(gone)
        h.engine.delete(); h.engine.type("a"); h.engine.enter()
        assertEquals("hello", gone.toString())
    }

    // ---- Typing ----

    @Test fun typingWorksWhenTheEditorRejectsCommitText() {
        val sheet = Hostile().apply { commitRefused = true; unreadable = true }
        val h = Harness(sheet)
        h.tap("hi")
        h.engine.type(",")
        h.engine.space()
        assertEquals("hi, ", sheet.toString())
        assertEquals(listOf("h", "i", ",", " "), sheet.typedKeys)
    }

    @Test fun typingInATerminalSendsKeyPressesAndNeverCommitsText() {
        val term = Hostile().apply { unreadable = true }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        h.engine.type("l"); h.engine.type("s"); h.engine.space(); h.engine.enter()
        assertEquals("ls \n", term.toString())
        assertEquals(0, term.commits)
        assertEquals(listOf(KeyEvent.KEYCODE_ENTER), term.keys)
    }

    @Test fun typingAfterAFailedReadStillCommitsAndNeverCorrectsBlind() {
        // Reads answer null: no word can be matched, so autocorrect quietly steps aside and the typed text stays.
        val sheet = Hostile().apply { unreadable = true }
        val h = Harness(sheet)
        h.tap("teh")
        h.engine.space()
        assertEquals("teh ", sheet.toString())
        h.tap("ok")
        assertEquals("teh ok", sheet.toString())
    }

    @Test fun autocorrectStillWorksWhereTheEditorReadsFine() {
        val note = Hostile()
        val h = Harness(note)
        h.tap("teh")
        h.engine.space()
        assertEquals("the ", note.toString())
    }

    @Test fun aCorrectionWhoseCommitThrewDoesNotRestoreTheOldWord() {
        // The commit may have applied "the " before it threw: putting "teh" back would double it, and the loss must
        // end the key instead of falling back to a typed space.
        val note = Hostile()
        val h = Harness(note)
        h.tap("teh")
        note.commits = 0
        note.commitThrows = true

        h.engine.space()

        assertEquals("the ", note.toString())
        assertEquals("only the failed correction commit was tried", 1, note.commits)
    }

    @Test fun aCorrectionWhoseCharactersEventWasHandedOverDoesNotRestoreTheOldWord() {
        // The commit is refused and keys do nothing: the characters event is handed over (answering true). It may
        // have been applied, so the old word is not sent after it and the loss ends the key. A refused event (false)
        // reached nothing and the old word is typed back (HostileEditorPortTest).
        val note = Hostile()
        val h = Harness(note)
        h.tap("teh")
        note.commits = 0
        note.characters.clear()
        note.commitRefused = true
        note.keysIgnored = true
        note.charactersAccepted = true

        h.engine.space()

        assertEquals(listOf("the "), note.characters)
        assertEquals(1, note.commits)
        assertEquals("", note.toString())
    }

    @Test fun typingSurvivesAnEditorThatRestartsInputOnEveryKey() {
        // An app that restarts input on each keystroke reports a cursor of 0 again and again (or nothing): keys type anyway.
        val sheet = Hostile()
        val h = Harness(sheet, reportedStart = -1, reportedEnd = -1)
        for (ch in "hello") {
            h.tap(ch.toString())
            h.engine.startInput(EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT; initialSelStart = 0; initialSelEnd = 0
            })
            h.engine.updateSelection(0, 0, 0, 0)
        }
        assertEquals("hello", sheet.toString())
        h.engine.delete()
        assertEquals("hell", sheet.toString())
    }

    @Test fun enterIsAKeyPressWhenTheEditorRejectsALineBreak() {
        val sheet = Hostile("a").apply { commitRefused = true }
        Harness(sheet).engine.enter()
        assertEquals("a\n", sheet.toString())
    }

    // ---- Dictation ----

    @Test fun dictationGoesInWhenTheEditorRejectsCommitText() {
        val sheet = Hostile().apply { commitRefused = true; unreadable = true }
        val h = Harness(sheet)
        assertTrue(h.engine.insertDictation("hello there", "en"))
        assertTrue(sheet.toString().startsWith("hello there"))
    }

    @Test fun dictationReportsWhenNoWayInTookIt() {
        val sheet = Hostile().apply { commitRefused = true; keysIgnored = true }
        assertFalse(Harness(sheet).engine.insertDictation("hello there", "en"))
        assertEquals("", sheet.toString())
    }

    @Test fun dictationInAnEditorThatReadsNothingStillInserts() {
        val sheet = Hostile("abc").apply { unreadable = true }
        assertTrue(Harness(sheet).engine.insertDictation("hello", "en"))
        assertTrue(sheet.toString().contains("hello"))
    }

    // ---- Paste ----

    @Test fun pasteIsACommitOfTheCopiedText() {
        val note = Hostile()
        assertTrue(EditorPaste.text(note, "copied"))
        assertEquals("copied", note.toString())
        assertEquals(0, note.pastes)
    }

    @Test fun pasteTypesTheTextWhenTheEditorRejectsTheCommit() {
        val sheet = Hostile().apply { commitRefused = true }
        assertTrue(EditorPaste.text(sheet, "copied"))
        assertEquals("copied", sheet.toString())
    }

    @Test fun aChosenItemIsNeverReplacedByTheSystemClipboard() {
        // The editor takes neither the text nor key presses: the item is not pasted in a different form, as the
        // clipboard may hold another text by now (a password just copied). Not the editor's paste, not Ctrl+V.
        val sheet = Hostile().apply { commitRefused = true; keysIgnored = true }
        assertFalse(EditorPaste.text(sheet, "copied"))
        assertEquals(0, sheet.pastes)
        assertEquals(emptyList<Pair<Int, Int>>(), sheet.chords)
        assertEquals("", sheet.toString())
    }

    @Test fun aLongChosenItemTheEditorRefusesIsReportedNotPasted() {
        val sheet = Hostile().apply { commitRefused = true }
        assertFalse(EditorPaste.text(sheet, "x".repeat(EditorPaste.KEYS_LIMIT + 1)))
        assertEquals(emptyList<String>(), sheet.typedKeys)
        assertEquals(0, sheet.pastes)
        assertEquals(emptyList<Pair<Int, Int>>(), sheet.chords)
    }

    @Test fun anItemWhoseCharactersHaveNoKeyIsNotTypedAsKeys() {
        val sheet = Hostile().apply { commitRefused = true; unmappable = { it > '\u007f' } }
        assertFalse(EditorPaste.text(sheet, "café"))
        assertEquals("", sheet.toString())
    }

    @Test fun theStripsPasteSendsControlVOnlyToAKeyOnlyEditor() {
        val field = Hostile().apply { pasteAvailable = false }
        assertFalse(EditorPaste.clipboard(field, keysOnly = false))
        assertEquals(emptyList<Pair<Int, Int>>(), field.chords)
        assertTrue(EditorPaste.clipboard(field, keysOnly = true))
        assertEquals(listOf(KeyEvent.KEYCODE_V to KeyEvent.META_CTRL_ON), field.chords)
        field.chordsIgnored = true
        assertFalse(EditorPaste.clipboard(field, keysOnly = true))
        field.pasteAvailable = true
        assertTrue(EditorPaste.clipboard(field, keysOnly = false))
    }

    // ---- Typing text that has no key, a long text, a cached selection ----

    @Test fun accentedTextInATerminalIsCommittedBeforeAnyKeyEvent() {
        val term = Hostile().apply { unreadable = true; unmappable = { it > '\u007f' } }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        assertTrue(h.engine.insertDictation("café", "fr"))
        assertEquals("café", term.toString())
        assertEquals(1, term.commits)
        assertEquals(emptyList<String>(), term.characters)
    }

    @Test fun aCharactersOnlyKeyEventIsNeverCountedAsInserted() {
        // The commit is refused and the text has no keys: the one characters event is only tried, and the dictation is kept.
        val term = Hostile().apply { unreadable = true; commitRefused = true; unmappable = { it > '\u007f' } }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        assertFalse(h.engine.insertDictation("été", "fr"))
        assertEquals(listOf("été"), term.characters)
    }

    @Test fun aLongDictationTheEditorRefusesIsKeptNotTypedAsThousandsOfKeys() {
        val doc = Hostile().apply { commitRefused = true; unreadable = true }
        val h = Harness(doc)
        val long = "word ".repeat(300).trim()
        assertFalse(h.engine.insertDictation(long, "en"))
        assertEquals(emptyList<String>(), doc.typedKeys)
        assertEquals("", doc.toString())
    }

    @Test fun aLongTextInATerminalGoesByCommitNotKeys() {
        val term = Hostile().apply { unreadable = true }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        assertTrue(h.engine.insertDictation("a".repeat(EditorPaste.KEYS_LIMIT + 50), "en"))
        assertEquals(emptyList<String>(), term.typedKeys)
        assertEquals(EditorPaste.KEYS_LIMIT + 50, term.toString().length)
    }

    @Test fun aTextUpToTheLimitStillTypesAsKeysWhenTheCommitIsRefused() {
        val doc = Hostile().apply { commitRefused = true; unreadable = true }
        val h = Harness(doc)
        assertTrue(h.engine.insertDictation("a".repeat(EditorPaste.KEYS_LIMIT - 10), "en"))
        assertEquals(EditorPaste.KEYS_LIMIT - 10, doc.toString().length)
    }

    @Test fun pasteWithNothingToPasteIsNothing() {
        assertFalse(EditorPaste.text(Hostile(), ""))
    }
}
