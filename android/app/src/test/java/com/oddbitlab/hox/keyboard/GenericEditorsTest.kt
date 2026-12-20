package com.oddbitlab.hox.keyboard

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import androidx.test.core.app.ApplicationProvider
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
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

/** One test group per kind of editor that broke Hox's typing, each through the real [InputConnectionTarget] and a fake
 * InputConnection that answers the way that kind of editor does: a canvas bridge (Google Docs, Sheets, Office), a
 * rich-text EditText that restarts input constantly (Google Keep's checklist items), a WebView contenteditable, a
 * TYPE_NULL terminal and a key-event-only field (a game). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GenericEditorsTest {
    /** A text model behind an InputConnection, with the answers of each editor kind set by flags. */
    private class Editor(initial: String = "", cursor: Int = initial.length) : InputConnectionWrapper(null, false) {
        val text = StringBuilder(initial)
        var start = cursor
        var end = cursor
        var readsText = true
        var readsSelection = true
        var commitAnswer = true      // commitText: false = refused
        var commitTakes = true       // commitText answers true but leaves the text alone
        var composingAnswer = true
        var deleteAnswer = true      // deleteSurroundingText: false = refused
        var deleteTakes = true       // deleteSurroundingText answers true but leaves the text alone
        var keysWork = true
        var batchAnswer = true
        var clipboard = "clip"
        val keys = ArrayList<Int>()
        /** Every key event's code with whether it was a down, in order. */
        val allKeys = ArrayList<Pair<Int, Boolean>>()
        var failKeyEvents = 0
        var commits = 0
        var multiples = 0
        /** An ACTION_MULTIPLE (characters) key event is answered true and dropped, as a view without onKeyMultiple does. */
        var multipleDropped = false
        var pasteWorks = true

        private fun put(value: CharSequence) {
            val lo = minOf(start, end); val hi = maxOf(start, end)
            text.replace(lo, hi, value.toString()); start = lo + value.length; end = start
        }
        private fun backspace() {
            if (start != end) put("") else if (start > 0) { text.delete(start - 1, start); start--; end = start }
        }

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? =
            if (readsText) text.substring(0, minOf(start, end)).takeLast(n) else null
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? =
            if (readsText) text.substring(maxOf(start, end), minOf(text.length, maxOf(start, end) + n)) else null
        override fun getSelectedText(flags: Int): CharSequence? =
            if (readsSelection && start != end) text.substring(minOf(start, end), maxOf(start, end)) else null
        override fun getCursorCapsMode(reqModes: Int) = 0
        override fun commitText(t: CharSequence?, newCursorPosition: Int): Boolean {
            commits++
            if (!commitAnswer) return false
            if (commitTakes && t != null) put(t)
            return true
        }
        override fun setComposingText(t: CharSequence?, newCursorPosition: Int) = composingAnswer && commitText(t, 1)
        override fun finishComposingText() = true
        override fun deleteSurroundingText(before: Int, after: Int): Boolean {
            if (!deleteAnswer) return false
            if (deleteTakes) { val lo = (start - before).coerceAtLeast(0); text.delete(lo, start); start = lo; end = lo }
            return true
        }
        override fun deleteSurroundingTextInCodePoints(before: Int, after: Int) = deleteSurroundingText(before, after)
        override fun beginBatchEdit() = batchAnswer
        override fun endBatchEdit() = batchAnswer
        override fun setSelection(s: Int, e: Int): Boolean { start = s; end = e; return true }
        override fun performEditorAction(actionCode: Int) = false
        override fun performContextMenuAction(id: Int): Boolean {
            if (id != android.R.id.paste || !pasteWorks) return false
            put(clipboard); return true
        }
        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (!keysWork) return false
            if (failKeyEvents > 0 && event.action != KeyEvent.ACTION_MULTIPLE) { failKeyEvents--; allKeys.add(event.keyCode to (event.action == KeyEvent.ACTION_DOWN)); return false }
            if (event.action == KeyEvent.ACTION_MULTIPLE) { multiples++; if (!multipleDropped) put(event.characters ?: ""); return true }
            if (event.action == KeyEvent.ACTION_DOWN) allKeys.add(event.keyCode to true) else allKeys.add(event.keyCode to false)
            if (event.action != KeyEvent.ACTION_DOWN) return true
            keys.add(event.keyCode)
            when (event.keyCode) {
                KeyEvent.KEYCODE_DEL -> backspace()
                KeyEvent.KEYCODE_ENTER -> put("\n")
                KeyEvent.KEYCODE_SPACE -> put(" ")
                KeyEvent.KEYCODE_COMMA -> put(",")
                KeyEvent.KEYCODE_PERIOD -> put(".")
                KeyEvent.KEYCODE_V -> if (event.isCtrlPressed) put(clipboard)
                in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> if (!event.isShiftPressed) put(('a' + (event.keyCode - KeyEvent.KEYCODE_A)).toString())
            }
            return true
        }
        override fun toString() = text.toString()
    }

    private class Harness(
        val editor: Editor,
        val inputType: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
        keyMap: ((CharArray) -> Array<KeyEvent>?)? = null,
    ) {
        val target = if (keyMap == null) InputConnectionTarget({ editor }) else InputConnectionTarget({ editor }, keyEvents = keyMap)
        val engine = KeyboardEngine(
            target = target,
            feedback = TypingPreferences(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("generic", 0))
                .apply { localCurrency = false },
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { SpatialDecoder(model) },
            clock = { 1_000L },
            main = null,
        ).also {
            it.surface = object : KeyboardSurface {
                override fun showPage(page: KeyboardPage) {}
                override fun shown(slots: List<Suggestion?>) {}
                override fun undoDictation(shown: Boolean) {}
            }
        }
        private val grid = layoutGrid()
        private var reportedStart = editor.start
        private var reportedEnd = editor.end
        init { restart(); engine.configureTyping() }

        fun info() = EditorInfo().apply { inputType = this@Harness.inputType; initialSelStart = editor.start; initialSelEnd = editor.end }
        /** The app restarts input in the same field, as an editor that does it on every key. */
        fun restart() { engine.startInput(info()); engine.configureTyping(); reportedStart = editor.start; reportedEnd = editor.end }
        /** The editor reports its selection now (a lagging one reports what it had [behind] reports ago). */
        fun report() {
            engine.updateSelection(reportedStart, reportedEnd, editor.start, editor.end)
            reportedStart = editor.start; reportedEnd = editor.end
        }
        fun tap(word: String) {
            for (ch in word) { val p = grid.centres.getValue(ch); engine.letter(ch.toString(), p.x, p.y, grid) }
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

        /** Google Docs, Sheets, Office: a canvas with its own input bridge. No surrounding text, composing text rejected,
         * a commit refused, deletes accepted and ignored, no selection reports; the key events it takes itself. */
        fun canvas(initial: String = "") = Editor(initial).apply {
            readsText = false; readsSelection = false; commitAnswer = false; composingAnswer = false; deleteTakes = false; batchAnswer = false
        }
    }

    // ---- Canvas editors: Google Docs, Sheets, Office ----

    @Test fun aCanvasEditorTakesTypingBackspaceEnterAndPaste() {
        val sheet = canvas("cell")
        val h = Harness(sheet)
        h.tap("ab"); h.engine.type(","); h.engine.space()
        assertEquals("cellab, ", sheet.toString())
        h.engine.delete(); h.engine.delete()
        assertEquals("cellab", sheet.toString())
        h.engine.enter()
        assertEquals("cellab\n", sheet.toString())
        assertTrue(EditorPaste.text(h.target, "xyz"))
        assertEquals("cellab\nxyz", sheet.toString())
    }

    @Test fun aCanvasEditorTakesDictationAndTheStripsPaste() {
        val doc = canvas("Hi")
        val h = Harness(doc)
        assertTrue(h.engine.insertDictation("hello there", "en"))
        assertTrue(doc.toString().contains("hello there"))
        assertTrue(EditorPaste.clipboard(h.target, keysOnly = false))
        assertTrue(doc.toString().endsWith("clip"))
    }

    @Test fun aCanvasEditorThatTakesNoKeysEitherNeverCrashesAndReportsTheLoss() {
        val dead = canvas().apply { keysWork = false }
        val h = Harness(dead)
        h.engine.type("a"); h.engine.delete(); h.engine.enter(); h.tap("hi")
        assertFalse(h.engine.insertDictation("hello", "en"))
        // The strip's Paste tool still reaches the editor's own paste; a chosen item is not swapped for the clipboard.
        assertFalse(EditorPaste.text(h.target, "x"))
        assertEquals("", dead.toString())
        assertTrue(EditorPaste.clipboard(h.target, keysOnly = false))
        assertEquals("clip", dead.toString())
    }

    @Test fun aCanvasEditorThatReportsNoSelectionStillDeletesWhatIsSelected() {
        // The selection was made inside the editor and never reported: the cached cursor says nothing is selected.
        val doc = Editor("hello world").apply { deleteTakes = false; readsText = false }
        val h = Harness(doc)
        doc.start = 6; doc.end = 11
        h.engine.delete()
        assertEquals("hello ", doc.toString())
        h.engine.delete()
        assertEquals("hello", doc.toString())
    }

    @Test fun aCanvasEditorsLaggingSelectionReportIsNeverTrusted() {
        // The editor reports "everything selected" late, after the selection has gone: Delete removes one character.
        val sheet = Editor("hello")
        val h = Harness(sheet)
        h.engine.updateSelection(5, 5, 0, 5)
        h.engine.delete()
        assertEquals("hell", sheet.toString())
    }

    @Test fun anEditorThatRejectsComposingTextLeavesPhysicalKeysToTheApp() {
        val doc = canvas("")
        val h = Harness(doc)
        assertFalse(h.engine.hardwareLetter("a"))
        assertEquals("", doc.toString())
    }

    // ---- Google Keep: a rich-text EditText that restarts input constantly ----

    @Test fun keepKeepsTypingWhileInputRestartsAndSelectionReportsLag() {
        val keep = Editor("")
        val h = Harness(keep)
        for (word in listOf("milk", "eggs")) {
            for (ch in word) {
                h.tap(ch.toString())
                h.restart()           // a restart after every key,
                h.report()            // and the selection it reports
            }
            h.engine.space(); h.restart(); h.report()
        }
        assertEquals("milk eggs ", keep.toString())
        h.engine.delete(); h.restart()
        h.engine.delete(); h.restart(); h.report()
        assertEquals("milk egg", keep.toString())
        h.engine.enter(); h.restart(); h.report()
        h.tap("s")
        assertEquals("milk egg\ns", keep.toString())
        assertEquals(emptyList<Int>(), keep.keys)
    }

    @Test fun keepNeverCorrectsAWordItsRestartsSplitButLosesNothing() {
        val keep = Editor("")
        val h = Harness(keep)
        for (ch in "teh") { h.tap(ch.toString()); h.restart(); h.report() }
        h.engine.space()
        assertEquals("teh ", keep.toString())
    }

    @Test fun keepBackspaceAfterARestartThatReportsNoCursorStillDeletes() {
        val keep = Editor("item")
        val h = Harness(keep)
        h.engine.startInput(EditorInfo().apply { inputType = h.inputType; initialSelStart = -1; initialSelEnd = -1 })
        h.engine.delete()
        assertEquals("ite", keep.toString())
    }

    // ---- WebView contenteditable ----

    @Test fun contentEditableThatAcceptsDeletesAndIgnoresThemStillBackspaces() {
        val web = Editor("hello world").apply { deleteTakes = false }
        val h = Harness(web)
        // The first two go to the ignored delete (one alone may be a stale read); from the third on it is the key.
        repeat(4) { h.engine.delete(); h.report() }
        assertEquals("hello wor", web.toString())
        assertEquals(2, web.keys.size)
    }

    @Test fun contentEditableTypesAutocorrectsAndPastes() {
        val web = Editor("")
        val h = Harness(web)
        h.tap("teh"); h.engine.space()
        assertEquals("the ", web.toString())
        assertTrue(EditorPaste.text(h.target, "pasted"))
        assertEquals("the pasted", web.toString())
    }

    @Test fun contentEditableThatTakesOnlyItsOwnPasteGetsItFromTheStripOnly() {
        val web = Editor("").apply { commitAnswer = false; keysWork = false; clipboard = "password" }
        val h = Harness(web)
        // A chosen item is never replaced by whatever the system clipboard holds now.
        assertFalse(EditorPaste.text(h.target, "pasted"))
        assertEquals("", web.toString())
        assertTrue(EditorPaste.clipboard(h.target, keysOnly = false))
        assertEquals("password", web.toString())
    }

    // ---- TYPE_NULL terminal ----

    @Test fun aTerminalTakesKeyPressesOnly() {
        val term = Editor().apply { readsText = false; readsSelection = false; commitAnswer = false; deleteAnswer = false }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        h.engine.type("l"); h.engine.type("s"); h.engine.space(); h.engine.type("x")
        h.engine.delete(); h.engine.enter()
        assertEquals("ls \n", term.toString())
        assertEquals(0, term.commits)
    }

    @Test fun aTerminalGetsPasteAsKeyPresses() {
        val term = Editor().apply { commitAnswer = false }
        val h = Harness(term, inputType = InputType.TYPE_NULL)
        assertTrue(EditorPaste.text(h.target, "ls"))
        assertEquals("ls", term.toString())
    }

    // ---- Key-event-only field: a game ----

    @Test fun aKeyOnlyFieldGetsEveryKeyAsAKeyEvent() {
        val game = Editor().apply {
            readsText = false; readsSelection = false; commitAnswer = false; deleteAnswer = false; composingAnswer = false; batchAnswer = false
        }
        val h = Harness(game, inputType = 0)
        h.engine.type("w"); h.engine.type("a"); h.engine.delete(); h.engine.enter()
        assertEquals(listOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER), game.keys)
        assertEquals(0, game.commits)
    }

    // ---- Text with no key, partial key sends, long text, paste, selection ----

    /** getEvents on the virtual keyboard map: null when any character has no key (an accent, an emoji); else lower-case
     * letters, space, and capitals as Shift + the letter, each with its up. */
    private val asciiOnly: (CharArray) -> Array<KeyEvent>? = { chars ->
        if (chars.any { it.code !in 0x20..0x7e }) null else chars.flatMap { ch ->
            val code = if (ch == ' ') KeyEvent.KEYCODE_SPACE else KeyEvent.KEYCODE_A + (ch.lowercaseChar() - 'a')
            val shift = ch.isUpperCase()
            buildList {
                if (shift) add(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT))
                add(KeyEvent(KeyEvent.ACTION_DOWN, code)); add(KeyEvent(KeyEvent.ACTION_UP, code))
                if (shift) add(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT))
            }
        }.toTypedArray()
    }

    private fun terminal() = Editor().apply { readsText = false; readsSelection = false; deleteAnswer = false }

    @Test fun accentedTextInATerminalThatDropsCharacterEventsIsCommitted() {
        // Termux-like: TYPE_NULL, commitText works, an ACTION_MULTIPLE is answered true and dropped.
        val term = terminal().apply { multipleDropped = true }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertTrue(h.engine.insertDictation("café déjà vu, où ça", "fr"))
        assertEquals("café déjà vu, où ça", term.toString().trim())
        assertEquals(0, term.multiples)
        assertEquals(emptyList<Int>(), term.keys)
    }

    @Test fun aTypedAccentInATerminalIsCommittedNotLost() {
        val term = terminal().apply { multipleDropped = true }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        h.engine.type("é"); h.engine.type("ü"); h.engine.type("ø")
        assertEquals("éüø", term.toString())
        assertEquals(0, term.multiples)
    }

    @Test fun plainTextInATerminalIsStillTypedAsKeysWhenEveryCharacterHasOne() {
        val term = terminal().apply { multipleDropped = true }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertTrue(h.engine.insertDictation("ls", "en"))
        assertEquals(0, term.commits)
        assertEquals(listOf(KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_S), term.keys)
    }

    @Test fun anAccentThatNeitherCommitNorKeysTakesIsOnlyTriedAndNeverCountedAsInserted() {
        val term = terminal().apply { multipleDropped = true; commitAnswer = false }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertFalse(h.engine.insertDictation("été", "fr"))
        assertEquals(1, term.multiples)
        assertEquals("", term.toString())
    }

    @Test fun aPartialKeySendNeverLeavesShiftHeldNorTypesTheTextTwice() {
        // The first event (Shift down) is refused: every other event still goes, key-ups included, and the text is
        // not committed on top of the keys that did get through.
        val term = terminal().apply { failKeyEvents = 1 }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertTrue(h.target.typeKeys("A"))
        val downs = term.allKeys.count { it.first == KeyEvent.KEYCODE_SHIFT_LEFT && it.second }
        val ups = term.allKeys.count { it.first == KeyEvent.KEYCODE_SHIFT_LEFT && !it.second }
        assertEquals(1, downs); assertEquals(1, ups)
        assertEquals(4, term.allKeys.size)
        // Through the engine: Shift's down is refused, the text is not committed after the keys that went through.
        val term2 = terminal().apply { failKeyEvents = 1 }
        val h2 = Harness(term2, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertTrue(h2.engine.insertDictation("A", "en"))
        assertEquals(0, term2.commits)
    }

    @Test fun keysThatAllFailFallToACommitOnceOnly() {
        val term = terminal().apply { failKeyEvents = 100 }
        val h = Harness(term, inputType = InputType.TYPE_NULL, keyMap = asciiOnly)
        assertTrue(h.engine.insertDictation("ls", "en"))
        assertEquals(1, term.commits)
        assertEquals("ls", term.toString())
    }

    @Test fun aLongDictationInACanvasEditorThatRefusesTheCommitIsKept() {
        val doc = canvas()
        val h = Harness(doc, keyMap = asciiOnly)
        assertFalse(h.engine.insertDictation("a".repeat(EditorPaste.KEYS_LIMIT + 1), "en"))
        assertEquals(0, doc.allKeys.size)
        assertEquals("", doc.toString())
        assertTrue(h.engine.insertDictation("a".repeat(EditorPaste.KEYS_LIMIT - 20), "en"))
        assertEquals(EditorPaste.KEYS_LIMIT - 20, doc.toString().length)
    }

    @Test fun aCommitThatThrewIsNotTypedAgainAsKeys() {
        val doc = object : InputConnectionWrapper(null, false) {
            val keys = ArrayList<KeyEvent>()
            override fun commitText(t: CharSequence?, p: Int): Boolean = throw IllegalStateException("dying")
            override fun sendKeyEvent(event: KeyEvent): Boolean { keys.add(event); return true }
            override fun beginBatchEdit() = true
            override fun endBatchEdit() = true
        }
        val target = InputConnectionTarget({ doc }, keyEvents = asciiOnly)
        assertFalse(target.commit("hi"))
        assertTrue(target.commitThrew)
        assertFalse(EditorPaste.text(target, "hi"))
        assertEquals(emptyList<KeyEvent>(), doc.keys)
    }

    @Test fun aChosenItemIsNotPastedFromTheSystemClipboardWhenTheEditorRefusesIt() {
        val web = Editor("").apply { commitAnswer = false; keysWork = false; clipboard = "hunter2" }
        val h = Harness(web)
        assertFalse(EditorPaste.text(h.target, "older item"))
        assertEquals("", web.toString())
        assertEquals(emptyList<Pair<Int, Boolean>>(), web.allKeys)
    }

    @Test fun theStripsPasteSendsControlVOnlyWhenTheFieldTakesKeysOnly() {
        val field = Editor("").apply { pasteWorks = false }
        val h = Harness(field)
        assertFalse(EditorPaste.clipboard(h.target, keysOnly = false))
        assertEquals(emptyList<Pair<Int, Boolean>>(), field.allKeys)
        assertTrue(EditorPaste.clipboard(h.target, keysOnly = true))
        assertEquals("clip", field.toString())
    }

    @Test fun aStaleCachedSelectionIsClearedAfterTheDeleteKeyHadToBeSent() {
        // The editor reads no selection and once reported "all selected" late: the first Delete falls back to the key, which
        // leaves no selection. The cached one is gone, so the next Delete is an ordinary one (a surrounding-text delete),
        // not the selection path with the key again.
        val web = Editor("hello").apply { readsSelection = false }
        val h = Harness(web)
        h.engine.updateSelection(5, 5, 0, 5)
        h.engine.delete()
        assertEquals("hell", web.toString())
        h.engine.delete()
        assertEquals("hel", web.toString())
        assertEquals(1, web.keys.size)
    }
}
