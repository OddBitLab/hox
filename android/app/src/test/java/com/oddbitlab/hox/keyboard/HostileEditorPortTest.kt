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

/** Cases first written for the independent hostile-editor fix, adapted to this branch's target and lazy delete check. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HostileEditorPortTest {
    private class Hostile(initial: String = "", cursor: Int = initial.length) : KeyboardTextTarget {
        val text = StringBuilder(initial)
        var start = cursor
        var end = cursor
        var deleteRefused = false
        var deleteIgnored = false
        var commitRefused = false
        /** commitText answers true but leaves the editor unchanged. */
        var commitTakes = true
        var keysIgnored = false
        /** Character key presses are refused while Delete keys still work. */
        var typeKeysRefused = false
        /** The next this many typeKeys calls are refused. */
        var typeKeyFailures = 0
        /** Delete keys remove whole grapheme clusters, as a real text editor does. */
        var keyDeletesGraphemes = false
        var capsAnswer = 0
        var capsReads = 0
        var unmappable: (Char) -> Boolean = { false }
        val keys = ArrayList<Int>()
        val typedKeys = ArrayList<String>()
        val typeKeyAttempts = ArrayList<String>()
        var commits = 0
        var richDeletes = 0
        override val connected = true

        override fun before(length: Int) = text.substring(0, start).takeLast(length)
        override fun after(length: Int) = text.substring(end, minOf(text.length, end + length))
        override fun selected() = if (start == end) null else text.substring(minOf(start, end), maxOf(start, end))
        override fun capsMode(mask: Int): Int { capsReads++; return capsAnswer }
        override fun commit(value: String): Boolean {
            commits++
            if (commitRefused) return false
            if (commitTakes) put(value)
            return true
        }
        override fun deleteBefore(length: Int): Boolean {
            richDeletes++
            if (deleteRefused) return false
            if (!deleteIgnored) {
                val lo = (start - length).coerceAtLeast(0)
                text.delete(lo, start); start = lo; end = lo
            }
            return true
        }
        override fun deleteCodePointsBefore(count: Int) = deleteBefore(count)
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean { this.start = start; this.end = end; return true }
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {
            keys += code
            if (keysIgnored) return
            when (code) {
                KeyEvent.KEYCODE_DEL -> if (start != end) put("") else if (start > 0) {
                    val units = if (!keyDeletesGraphemes) 1 else {
                        val before = text.substring(0, start)
                        val breaks = java.text.BreakIterator.getCharacterInstance().apply { setText(before) }
                        before.length - breaks.preceding(before.length)
                    }
                    val lo = (start - units).coerceAtLeast(0)
                    text.delete(lo, start); start = lo; end = start
                }
                KeyEvent.KEYCODE_ENTER -> put("\n")
            }
        }
        override fun typeKeys(value: String): Boolean {
            typeKeyAttempts += value
            if (keysIgnored || typeKeysRefused || value.any(unmappable)) return false
            if (typeKeyFailures > 0) { typeKeyFailures--; return false }
            typedKeys += value
            put(value)
            return true
        }
        // Key-map coverage only, as InputConnectionTarget.canTypeKeys: whether the editor accepts the events
        // is what typeKeys itself answers.
        override fun canTypeKeys(value: String) = value.none(unmappable)
        override fun sendCharacters(value: String) = false
        override fun sendChord(code: Int, meta: Int) = false
        override fun pasteFromEditor() = false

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
        private val fieldId: Int = 7,
    ) {
        private val inputType = inputType
        val strips = ArrayList<List<String>>()
        val engine = KeyboardEngine(
            target = editor,
            feedback = TypingPreferences(ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("hostile-port", 0))
                .apply { localCurrency = false },
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { SpatialDecoder(model) },
            clock = { 1_000L },
            main = null,
        ).also {
            it.surface = object : KeyboardSurface {
                override fun showPage(page: KeyboardPage) {}
                override fun shown(slots: List<com.oddbitlab.hox.typing.Suggestion?>) {
                    strips += slots.mapNotNull { slot -> slot?.text }
                }
                override fun undoDictation(shown: Boolean) {}
            }
            it.startInput(info())
            it.configureTyping()
        }
        private val grid = layoutGrid()

        fun info() = editorInfo(fieldId, editor.start, editor.end)

        fun editorInfo(id: Int, reportedStart: Int, reportedEnd: Int) = EditorInfo().apply {
            inputType = this@Harness.inputType
            packageName = "example.editor"
            fieldId = id
            initialSelStart = reportedStart
            initialSelEnd = reportedEnd
        }
        /** What the service does for a restart. [keepState] is true only for a positively identified same input. */
        fun restart(keepState: Boolean, reportedStart: Int = editor.start, reportedEnd: Int = editor.end) {
            engine.startInput(editorInfo(fieldId, reportedStart, reportedEnd), keepState = keepState)
            engine.configureTyping(keepWord = keepState)
        }
        /** Another field opening in the same app with the same type and action but its own field id. */
        fun startField(id: Int) {
            engine.startInput(editorInfo(id, editor.start, editor.end))
            engine.configureTyping()
        }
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

    /** This branch deliberately allows one stale read: two unchanged reads in a row prove the rich delete is ignored. */
    private fun reachIgnoredDeleteTrust(h: Harness) {
        h.editor.deleteIgnored = true
        repeat(3) { h.engine.delete() }
        assertTrue("the third delete must already be the Delete key", h.editor.keys.contains(KeyEvent.KEYCODE_DEL))
    }

    @Test fun aCorrectionAfterDeleteDistrustStaysInKeyOrder() {
        val editor = Hostile("filler ")
        val h = Harness(editor)
        reachIgnoredDeleteTrust(h)
        h.engine.space()
        h.tap("teh")
        editor.commits = 0; editor.richDeletes = 0; editor.keys.clear(); editor.typedKeys.clear()

        h.engine.space()

        assertEquals("filler the ", editor.toString())
        assertEquals("a key-mode delete must not be followed by a faster commit channel", 0, editor.commits)
        assertEquals(0, editor.richDeletes)
        assertTrue(editor.typedKeys.contains("the "))
        assertEquals(3, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun aCorrectionWhoseDeleteUsesKeysIsCommittedAsKeysToo() {
        val editor = Hostile()
        val h = Harness(editor)
        h.tap("teh")
        editor.deleteRefused = true
        editor.commits = 0; editor.keys.clear(); editor.typedKeys.clear()

        h.engine.space()

        assertEquals("the ", editor.toString())
        assertEquals("the replacement must stay ordered behind the Delete keys", 0, editor.commits)
        assertTrue(editor.typedKeys.contains("the "))
        assertEquals(3, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun aSelectionInAKeyDeleteEditorIsDeletedByTheKey() {
        val editor = Hostile("alpha beta gamma")
        val h = Harness(editor)
        reachIgnoredDeleteTrust(h)
        editor.start = 0; editor.end = 5
        h.engine.updateSelection(editor.text.length, editor.text.length, 0, 5)
        editor.commitTakes = false
        editor.commits = 0; editor.keys.clear()

        h.engine.delete()

        assertEquals(" beta gamm", editor.toString())
        assertEquals("a commit that only answers true must not be tried once deletes are known to be ignored", 0, editor.commits)
        assertEquals(listOf(KeyEvent.KEYCODE_DEL), editor.keys)
    }

    @Test fun deleteKeyTrustSurvivesAVerifiedRestartOfTheSameField() {
        val editor = Hostile("filler")
        val h = Harness(editor)
        reachIgnoredDeleteTrust(h)
        val rich = editor.richDeletes
        val keys = editor.keys.count { it == KeyEvent.KEYCODE_DEL }

        h.restart(keepState = true)
        h.engine.delete()

        assertEquals(rich, editor.richDeletes)
        assertEquals(keys + 1, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun deleteKeyTrustSurvivesAnUnverifiedRestartOfTheSameField() {
        val editor = Hostile("filler")
        val h = Harness(editor)
        reachIgnoredDeleteTrust(h)
        val rich = editor.richDeletes
        val keys = editor.keys.count { it == KeyEvent.KEYCODE_DEL }

        h.restart(keepState = false)
        h.engine.delete()

        assertEquals("the safe key-delete answer must not be proved again after every restart", rich, editor.richDeletes)
        assertEquals(keys + 1, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun anonymousFieldsDoNotShareDeleteKeyMemory() {
        val editor = Hostile("abcdef")
        val h = Harness(editor, fieldId = 0)
        editor.deleteIgnored = true
        repeat(3) { h.engine.delete() }
        assertTrue(editor.keys.contains(KeyEvent.KEYCODE_DEL))

        // Chrome, WebViews and Compose all report anonymous ids for different fields of the same type. The next
        // anonymous field must prove its own delete behaviour instead of inheriting the first one's.
        editor.deleteIgnored = false
        editor.text.replace(0, editor.text.length, "abcdef")
        editor.start = 6; editor.end = 6
        editor.keys.clear(); editor.richDeletes = 0
        h.startField(0)

        h.engine.delete()

        assertEquals("abcde", editor.toString())
        assertEquals(1, editor.richDeletes)
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aKeptRestartReadsCapsAgain() {
        val editor = Hostile().apply { capsAnswer = 1 }
        val h = Harness(editor, inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        assertTrue(h.engine.uppercase)
        val reads = editor.capsReads

        editor.capsAnswer = 0
        h.restart(keepState = true)

        assertTrue("a restart must not reuse the previous caps answer", editor.capsReads > reads)
        assertFalse(h.engine.uppercase)
    }

    @Test fun aKeptRestartDoesNotCarryHalfFinishedDeleteEvidence() {
        val editor = Hostile("abcdef")
        val h = Harness(editor)
        editor.deleteIgnored = true
        h.engine.delete(); h.engine.delete()
        assertEquals(emptyList<Int>(), editor.keys)

        h.restart(keepState = true)
        h.engine.delete()

        assertEquals("the proof must start over across a restart, not inherit earlier unchanged reads",
            emptyList<Int>(), editor.keys)
    }

    @Test fun aKeptRestartTreatsTheEditorsSelectionAsUnreportedAgain() {
        val editor = Hostile("hello")
        val h = Harness(editor)
        // A selection report in the previous input generation must not disable the unreported-selection path after
        // the restart: this generation has still reported none.
        h.engine.updateSelection(5, 5, 5, 5)
        editor.start = 0; editor.end = 5

        h.restart(keepState = true, reportedStart = 5, reportedEnd = 5)
        h.engine.delete()

        assertEquals("", editor.toString())
    }

    private fun losingCorrection(): Harness {
        val editor = Hostile()
        val h = Harness(editor)
        h.tap("teh")
        editor.deleteRefused = true
        editor.typeKeysRefused = true
        editor.keys.clear(); editor.typedKeys.clear(); editor.typeKeyAttempts.clear()
        return h
    }

    @Test fun aLostCorrectionIsNotFollowedByItsSpace() {
        val h = losingCorrection()

        h.engine.space()

        assertEquals("", h.editor.toString())
        assertEquals("the original word must be typed back on the same key channel when possible",
            listOf("the ", "teh"), h.editor.typeKeyAttempts)
    }

    @Test fun aLostCorrectionIsNotFollowedByItsPunctuation() {
        val h = losingCorrection()

        h.engine.type(",")

        assertEquals("", h.editor.toString())
        assertEquals(listOf("the,", "teh"), h.editor.typeKeyAttempts)
    }

    @Test fun aLostPickClearsTheWordAndStrip() {
        val editor = Hostile()
        val h = Harness(editor)
        h.tap("teh")
        editor.deleteRefused = true
        editor.typeKeysRefused = true

        h.engine.pickSuggestion("the")

        assertEquals("", editor.toString())
        assertEquals("the loss must end the key with an empty strip", emptyList<String>(), h.strips.last())
    }

    @Test fun aFailedCorrectionRetypesTheOriginalWordBeforeTheSpace() {
        val editor = Hostile()
        val h = Harness(editor)
        h.tap("teh")
        editor.deleteRefused = true
        editor.typeKeyFailures = 1
        editor.keys.clear(); editor.typedKeys.clear(); editor.typeKeyAttempts.clear()

        h.engine.space()

        assertEquals("teh ", editor.toString())
        assertEquals(listOf("the ", "teh"), editor.typeKeyAttempts)
        assertEquals(3, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun aFailedInsertionAfterARichDeleteRetypesTheOriginalWord() {
        val editor = Hostile()
        val h = Harness(editor)
        h.tap("teh")
        editor.commitRefused = true
        editor.typeKeyFailures = 1
        editor.keys.clear(); editor.typedKeys.clear(); editor.typeKeyAttempts.clear()

        h.engine.space()

        assertEquals("teh ", editor.toString())
        assertEquals(listOf("the ", "teh", " "), editor.typeKeyAttempts)
        assertEquals("the surrounding-text delete needs no Delete keys", 0, editor.keys.count { it == KeyEvent.KEYCODE_DEL })
    }

    @Test fun keyDeletesDoNotStartWhenTheOriginalCannotBeTypedBack() {
        val editor = Hostile("keep ")
        val h = Harness(editor)
        val dictated = "hey 👋"
        assertTrue(h.engine.insertDictation(dictated, "en"))
        editor.deleteRefused = true
        editor.unmappable = { it.code > 0x7f }
        editor.keys.clear()

        h.engine.undoDictation()

        assertEquals("keep $dictated", editor.toString())
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun undoDictationDeletesGraphemeClustersNotCodePoints() {
        val editor = Hostile("keep ")
        val h = Harness(editor)
        val dictated = "hey 👨‍👩‍👧 é"
        assertTrue(h.engine.insertDictation(dictated, "en"))
        assertEquals("keep $dictated", editor.toString())
        editor.deleteRefused = true
        editor.keyDeletesGraphemes = true
        editor.keys.clear()

        h.engine.undoDictation()

        assertEquals("keep ", editor.toString())
        assertEquals("three letters, two spaces, one family cluster and one combining cluster",
            List(7) { KeyEvent.KEYCODE_DEL }, editor.keys)
    }

    @Test fun undoDictationNeverFloodsMoreThanTheKeyLimit() {
        val editor = Hostile()
        val h = Harness(editor)
        val dictated = "x".repeat(EditorPaste.KEYS_LIMIT + 1)
        assertTrue(h.engine.insertDictation(dictated, "en"))
        editor.deleteRefused = true
        editor.keys.clear()

        h.engine.undoDictation()

        assertEquals(dictated, editor.toString())
        assertEquals(emptyList<Int>(), editor.keys)
    }

    @Test fun aWordSurvivesAVerifiedRestartLongEnoughToAutocorrect() {
        val editor = Hostile()
        val h = Harness(editor)
        for (ch in "teh") {
            h.tap(ch.toString())
            h.restart(keepState = true)
        }

        h.engine.space()

        assertEquals("the ", editor.toString())
    }
}
