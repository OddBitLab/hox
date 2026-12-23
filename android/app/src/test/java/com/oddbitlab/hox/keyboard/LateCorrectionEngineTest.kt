package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TouchPlane
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Late correction (Settings › More options › Fix earlier words, TypingPreferences.lateCorrection) driven
 * through KeyboardEngine itself, with the harness of KeyboardAuditFixesTest: a fake editor, the shipped
 * English model and dead-centre taps. The engine sets TypingWord.lateCorrection from the preference when
 * it creates the word, so these tests cover the wiring, not only the typing model (LateCorrectionTest). */
class LateCorrectionEngineTest {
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

    private class FakeEditor(initial: String = "") : KeyboardTextTarget {
        val text = StringBuilder(initial)
        var cursorStart = initial.length
        var cursorEnd = initial.length
        override val connected = true

        override fun before(length: Int): String? = text.substring(0, cursorStart).takeLast(length)
        override fun after(length: Int): String =
            text.substring(cursorEnd, minOf(text.length, cursorEnd + length))
        override fun selected(): String =
            if (cursorStart == cursorEnd) "" else text.substring(minOf(cursorStart, cursorEnd), maxOf(cursorStart, cursorEnd))
        override fun capsMode(mask: Int): Int {
            val beforeText = before(64) ?: ""
            return if (beforeText.isEmpty() || beforeText.endsWith(". ") || beforeText.endsWith("\n")) mask else 0
        }
        override fun commit(text: String): Boolean {
            val lo = minOf(cursorStart, cursorEnd)
            val hi = maxOf(cursorStart, cursorEnd)
            this.text.replace(lo, hi, text)
            cursorStart = lo + text.length
            cursorEnd = cursorStart
            return true
        }
        override fun deleteBefore(length: Int): Boolean {
            val lo = (cursorStart - length).coerceAtLeast(0)
            text.delete(lo, cursorStart)
            cursorStart = lo
            cursorEnd = lo
            return true
        }
        override fun deleteCodePointsBefore(count: Int): Boolean {
            var idx = cursorStart
            repeat(count) {
                if (idx <= 0) return@repeat
                idx = Character.offsetByCodePoints(text, idx, -1)
            }
            text.delete(idx, cursorStart)
            cursorStart = idx
            cursorEnd = idx
            return true
        }
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean {
            cursorStart = start.coerceIn(0, text.length)
            cursorEnd = end.coerceIn(0, text.length)
            return true
        }
        override fun performEditorAction(id: Int) = true
        override fun sendKey(code: Int) {}
    }

    private class RecordingSurface : KeyboardSurface {
        var lastPage: KeyboardPage? = null
        var lastShown: List<Suggestion?> = emptyList()
        override fun showPage(page: KeyboardPage) { lastPage = page }
        override fun shown(slots: List<Suggestion?>) { lastShown = slots }
        override fun undoDictation(shown: Boolean) {}
    }

    private companion object {
        val loadedModels = HashMap<String, TypingModel>()
        fun model(lang: String): TypingModel = loadedModels.getOrPut(lang) {
            TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)
        }

        fun layoutGrid(lang: String = "en"): KeyGrid {
            val rows = KeyboardLetters.rows(lang)
            val cols = rows.maxOf { it.length }
            val centres = LinkedHashMap<Char, KeyPoint>()
            val caps = ArrayList<KeyRect>()
            val cells = ArrayList<KeyRect>()
            val rowIdx = ArrayList<Int>()
            val keys = ArrayList<Char>()
            for ((r, line) in rows.withIndex()) {
                for ((i, c) in line.withIndex()) {
                    if (!c.isLetter()) continue
                    val cx = ((cols - line.length) / 2.0 + i + 0.5) * 40.0
                    val cy = (r + 0.5) * 56.0
                    centres[c] = KeyPoint(cx, cy)
                    keys += c
                    caps += KeyRect(cx - 17.0, cy - 24.0, cx + 17.0, cy + 24.0)
                    cells += KeyRect(cx - 20.0, cy - 28.0, cx + 20.0, cy + 28.0)
                    rowIdx += r
                }
            }
            val plane = TouchPlane("38|portrait|", keys.toCharArray(), caps.toTypedArray(), cells.toTypedArray(), rowIdx.toIntArray(), 40.0, 56.0)
            return KeyGrid(centres, 40.0, 56.0, KeyRect(64.0, 212.0, 304.0, 257.0), plane)
        }
    }

    /** Hox turns Local currency on by default; it reads android.os.LocaleList, a stub in JVM unit tests. */
    private fun newPrefs(): TypingPreferences = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }

    private class Harness(val prefs: TypingPreferences) {
        val editor = FakeEditor("")
        val surface = RecordingSurface()
        var now = 1_000L
        val grid = layoutGrid("en")
        val engine = KeyboardEngine(
            target = editor,
            feedback = prefs,
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { SpatialDecoder(model(it)) },
            clock = { now },
            main = null,
            adaptiveTouch = { null },
        ).also {
            it.surface = surface
            val info = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                initialSelStart = 0
                initialSelEnd = 0
            }
            it.startInput(info)
            it.configureTyping()
        }

        fun tap(word: String) {
            for (ch in word) {
                val lower = ch.lowercaseChar()
                val p = grid.centres.getValue(lower)
                val s = if (engine.uppercase) ch.uppercaseChar().toString() else ch.toString()
                engine.letter(s, p.x, p.y, grid)
                now += 80
            }
        }

        /** "I came form work ", the sentence late correction's own test fixes, typed key by key. */
        fun typeSentence() {
            for (w in listOf("I", "came", "form", "work")) { tap(w); engine.space() }
        }
    }

    @Test fun settingOnFixesTheWordBeforeWhenTheNextWordShowsIt() {
        // The preference is unset here: on by default, and the engine reads that default into the word.
        val h = Harness(newPrefs())
        h.typeSentence()
        assertEquals("I came from work ", h.editor.text.toString())
    }

    @Test fun settingOffLeavesTheWordAsTyped() {
        val prefs = newPrefs().apply { lateCorrection = false }
        val h = Harness(prefs)
        h.typeSentence()
        assertEquals("I came form work ", h.editor.text.toString())
    }

    @Test fun backspaceRightAfterTheFixPutsTheTypedWordsBackAndTwoRefusalsBlockTheThird() {
        // One store for three fresh sentences, as one person's phone keeps its refused corrections.
        val prefs = newPrefs()
        val first = Harness(prefs)
        first.typeSentence()
        assertEquals("I came from work ", first.editor.text.toString())
        assertTrue(first.engine.canUndoAutocorrection)
        // Backspace right after the correction, the same undo the autocorrection tests use.
        first.engine.delete()
        assertEquals("I came form work", first.editor.text.toString())
        assertFalse("one refusal does not block yet", prefs.blocked("en", "form work", "from work"))

        val second = Harness(prefs)
        second.typeSentence()
        assertEquals("I came from work ", second.editor.text.toString())
        second.engine.delete()
        assertEquals("I came form work", second.editor.text.toString())
        assertTrue("the same pair refused twice is blocked", prefs.blocked("en", "form work", "from work"))

        val third = Harness(prefs)
        third.typeSentence()
        assertEquals("I came form work ", third.editor.text.toString())
    }

    @Test fun aWordPickedFromTheStripIsNeverChangedByTheNextWord() {
        val h = Harness(newPrefs())
        h.tap("I"); h.engine.space()
        h.tap("came"); h.engine.space()
        h.tap("form")
        // "form" offered as typed, tapped in the strip: it goes in with its space and is kept.
        h.engine.pickSuggestion("form")
        assertEquals("I came form ", h.editor.text.toString())
        h.tap("work"); h.engine.space()
        assertEquals("I came form work ", h.editor.text.toString())
    }
}
