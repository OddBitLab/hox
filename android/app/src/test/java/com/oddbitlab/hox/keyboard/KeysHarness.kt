package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.PersonalWords
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File

/** An editor in memory for the key tests: it reads and edits as a text field does, reports its cursor when asked to
 * ([KeysHarness.moveTo]), and keeps the text each editor action found. */
internal class KeysEditor(initial: String = "", var start: Int = initial.length, var end: Int = start) : KeyboardTextTarget {
    val text = StringBuilder(initial)
    /** The text the field held as each action ran, and whether the field takes actions at all. */
    val actions = ArrayList<Pair<Int, String>>()
    var actionAnswer = true
    var deleteRefused = false
    var commitRefused = false
    /** Key presses reach the text only once the editor has answered another call, as a real view's own queue does. */
    private val waiting = ArrayDeque<() -> Unit>()
    var reads = 0
    override val connected = true
    private fun <T> answer(value: T): T { while (waiting.isNotEmpty()) waiting.removeFirst()(); return value }
    /** The field never says what is before the cursor. */
    var beforeUnknown = false
    override fun before(length: Int): String? { reads++; return if (beforeUnknown) null else answer(text.substring(0, minOf(start, end)).takeLast(length)) }
    /** The field never says what is after the cursor. */
    var afterUnknown = false
    override fun after(length: Int): String? { reads++; return if (afterUnknown) null else answer(text.substring(maxOf(start, end)).take(length)) }
    override fun selected() = text.substring(minOf(start, end), maxOf(start, end))
    override fun capsMode(mask: Int): Int {
        val b = text.substring(0, start)
        return if (b.isEmpty() || b.endsWith(". ") || b.endsWith("\n")) mask else 0
    }
    private fun put(value: String) {
        val lo = minOf(start, end)
        text.replace(lo, maxOf(start, end), value); start = lo + value.length; end = start
    }
    override fun commit(text: String): Boolean { if (commitRefused) return false; put(text); return true }
    override fun deleteBefore(length: Int): Boolean {
        if (deleteRefused) return false
        val lo = (start - length).coerceAtLeast(0); text.delete(lo, start); start = lo; end = lo
        return true
    }
    override fun deleteAround(before: Int, after: Int): Boolean {
        if (deleteRefused) return false
        text.delete(start, minOf(text.length, start + after))
        return deleteBefore(before)
    }
    override fun deleteCodePointsBefore(count: Int): Boolean {
        val lo = if (start == 0) 0 else Character.offsetByCodePoints(text, start, -count)
        return deleteBefore(start - lo)
    }
    /** The text each batch edit left. */
    val batches = ArrayList<String>()
    override fun beginBatch() {}
    override fun endBatch() { batches += text.toString() }
    override fun setSelection(start: Int, end: Int): Boolean { this.start = start; this.end = end; return true }
    override fun performEditorAction(id: Int): Boolean { actions += id to text.toString(); return actionAnswer }
    override fun sendKey(code: Int) {
        waiting += { if (code == KeyEvent.KEYCODE_DEL && start > 0) { text.delete(start - 1, start); start--; end = start }
            else if (code == KeyEvent.KEYCODE_ENTER) put("\n") }
    }
    override fun canTypeKeys(text: String) = text.all { it.code in 0x20..0x7e || it == '\n' }
    override fun typeKeys(text: String): Boolean { if (!canTypeKeys(text)) return false; waiting += { put(text) }; return true }
    override fun toString(): String { answer(Unit); return text.toString() }
}

/** The engine typing into a [KeysEditor] with the shipped word lists, its strip and page as last shown. */
internal class KeysHarness(
    val lang: Spoken = Spoken.English,
    val inputType: Int = MESSAGE,
    val imeOptions: Int = EditorInfo.IME_FLAG_NO_ENTER_ACTION,
    initial: String = "",
    cursor: Int = initial.length,
    words: List<String> = emptyList(),
    shortcuts: Map<String, String> = emptyMap(),
    val prefs: TypingPreferences = TypingPreferences(KeysPrefs()).apply { localCurrency = false },
    fixer: LateFixer? = null,
) {
    val editor = KeysEditor(initial, cursor)
    var now = 1_000L
    var strip: List<Suggestion?> = emptyList()
    var page: KeyboardPage? = null
    /** False: no letter keys to read a word again on, so the strip is as it was before it did that. */
    var rereads = true
    val grid = grid(lang.layoutCode)
    val engine = KeyboardEngine(
        target = editor, feedback = prefs, layoutLanguage = { lang }, typingLanguage = { lang.layoutCode },
        loadDecoder = { SpatialDecoder(model(it)) }, readPersonal = { PersonalWords(it, words, shortcuts) },
        clock = { now }, main = null, fixer = fixer,
    ).also {
        it.surface = object : KeyboardSurface {
            override fun showPage(page: KeyboardPage) { this@KeysHarness.page = page }
            override fun shown(slots: List<Suggestion?>) { strip = slots }
            override fun undoDictation(shown: Boolean) {}
            override val letterGrid get() = if (rereads) grid else null
        }
    }
    init { open() }

    fun open(type: Int = inputType, options: Int = imeOptions) {
        engine.startInput(EditorInfo().apply {
            this.inputType = type; this.imeOptions = options; initialSelStart = editor.start; initialSelEnd = editor.end
        })
        engine.configureTyping()
    }

    /** Taps each letter in the middle of its key, capital as shift has it; a space, mark or digit goes in as its key does. */
    fun tap(text: String) {
        for (c in text) {
            val p = grid.centres[c]
            when {
                c == ' ' -> engine.space()
                c == '\'' -> engine.quote(c)
                p == null -> engine.type(c.toString())
                else -> engine.letter(if (engine.uppercase) c.uppercase() else c.toString(), p.x, p.y, grid)
            }
            now += 80
        }
    }
    /** A held key's option, picked at [key]. */
    fun hold(key: Char, option: String) {
        val p = grid.centres.getValue(key)
        engine.letter(option, p.x, p.y, grid, explicit = true); now += 80
    }
    fun space() { engine.space(); now += 2_000 }
    /** The person taps in the text: the editor moves its cursor and says so. */
    fun moveTo(start: Int, end: Int = start) {
        val from = editor.start; val to = editor.end
        editor.setSelection(start, end)
        engine.updateSelection(from, to, start, end)
    }
    /** The editor reports the cursor the last key left. */
    fun report() = engine.updateSelection(-1, -1, editor.start, editor.end)

    val text get() = editor.toString()
    val slots get() = strip.filterNotNull()
    val offered get() = slots.map { it.text }
    fun offers(kind: Suggestion.Kind) = slots.filter { it.kind == kind }.map { it.text }

    companion object {
        const val MESSAGE = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        private val models = HashMap<String, TypingModel>()
        fun model(lang: String) = models.getOrPut(lang) { TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang) }
        fun grid(lang: String): KeyGrid {
            val rows = KeyboardLetters.rows(lang); val columns = rows.maxOf { it.length }
            return KeyGrid(buildMap {
                for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                    if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
            }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
        }
    }
}

internal class KeysPrefs : SharedPreferences {
    private val map = HashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = HashMap(map)
    override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = (map[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String?, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float) = map[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun contains(key: String?) = key in map
    override fun edit() = object : SharedPreferences.Editor {
        private fun put(key: String?, value: Any?) = also { map[key!!] = value }
        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values)
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun remove(key: String?) = also { map.remove(key) }
        override fun clear() = also { map.clear() }
        override fun commit() = true
        override fun apply() {}
    }
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
}
