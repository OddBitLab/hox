package com.oddbitlab.hox.keyboard

/** A slide left from delete, as on Gboard (black box, Pixel 8 emulator, API 36): past [start] the
 * word before the cursor is selected, one more every [step]; sliding back selects fewer, and lifting
 * deletes what is selected, or nothing. A press that moved more than [cancel] left types no delete. */
internal class DeleteGesture(private val start: Float, private val step: Float, private val cancel: Float, private val stillSlop: Float) {
    private var originX = 0f
    private var originY = 0f
    private var farthest = 0f
    private var moved = 0f
    fun down(x: Float, y: Float = 0f) { originX = x; originY = y; farthest = 0f; moved = 0f }
    /** How many words the finger asks for now. [y] counts towards how far the finger has drifted:
     * a press that leaves the key upward stops repeating and is no tap on the lift, as a letter key's does. */
    fun move(x: Float, y: Float = 0f): Int {
        val distance = originX - x
        val drift = maxOf(kotlin.math.abs(distance), kotlin.math.abs(y - originY))
        farthest = maxOf(farthest, drift)
        moved = maxOf(moved, drift)
        return if (distance < start) 0 else ((distance - start) / step).toInt() + 1
    }
    /** Held still enough to repeat (Gboard stops repeating once the finger moves). */
    val still get() = moved < stillSlop
    /** Lifted without selecting: whether it still counts as a tap on delete. */
    val tap get() = farthest < cancel
}

/** Selects whole words back from the cursor while a delete slide runs. Words are what Option-Delete
 * takes on a Mac: the spaces and punctuation before the cursor go with the word in front of them. */
internal class DeleteSlide(private val target: KeyboardTextTarget, cursor: Int, before: String) {
    private val anchor = maxOf(0, cursor, before.length)
    private val lengths = wordLengths(before)
    var words = 0
        private set

    /** Selects [count] words back from the cursor; true when the number of selected words changed. */
    fun select(count: Int): Boolean {
        val next = count.coerceIn(0, lengths.size)
        if (next == words) return false
        words = next
        val from = if (next == 0) anchor else (anchor - lengths[next - 1]).coerceIn(0, anchor)
        target.setSelection(from, anchor)
        return true
    }

    companion object {
        /** BreakIterator is expensive to make and safe to reuse after setText, but not across threads. It is keyed by
         * the default locale it was made for, exactly as a fresh getCharacterInstance() would be. */
        private class CharacterBreaks(val locale: java.util.Locale, val iterator: java.text.BreakIterator)
        private val characterBreaks = object : ThreadLocal<CharacterBreaks>() {
            override fun initialValue(): CharacterBreaks {
                val locale = java.util.Locale.getDefault()
                return CharacterBreaks(locale, java.text.BreakIterator.getCharacterInstance(locale))
            }
        }
        private fun asciiEnding(before: String): Boolean {
            val last = before[before.length - 1]
            return last.code < 128 && (before.length == 1 || before[before.length - 2].code < 128)
        }
        /** The UTF-16 length of the last character of [before] as people see it (a grapheme cluster). */
        fun lastCharacter(before: String): Int {
            if (before.isEmpty()) return 0
            // An ASCII pair never joins backwards, except the one CRLF pair: the common delete needs no iterator.
            val last = before[before.length - 1]
            if (asciiEnding(before)) return if (last == '\n' && before.length > 1 && before[before.length - 2] == '\r') 2 else 1
            val locale = java.util.Locale.getDefault()
            val existing = characterBreaks.get()
            val breaks = if (existing != null && existing.locale == locale) existing
                else CharacterBreaks(locale, java.text.BreakIterator.getCharacterInstance(locale)).also { characterBreaks.set(it) }
            val it = breaks.iterator.apply { setText(before) }
            return before.length - it.preceding(before.length)
        }
        /** [lastCharacter] of at most the last [limit] UTF-16 units of [before]. The ASCII answer needs no copy of them. */
        fun lastCharacter(before: String, limit: Int): Int {
            if (before.length <= limit) return lastCharacter(before)
            val last = before[before.length - 1]
            if (asciiEnding(before)) return if (last == '\n' && before[before.length - 2] == '\r') 2 else 1
            return lastCharacter(before.substring(before.length - limit))
        }
        /** Cumulative UTF-16 lengths of the last words of [before], nearest first. */
        fun wordLengths(before: String): IntArray {
            val out = ArrayList<Int>()
            var i = before.length
            while (i > 0) {
                while (i > 0 && !isWordCharacter(before, i)) i = previous(before, i)
                while (i > 0 && isWordCharacter(before, i)) i = previous(before, i)
                out.add(before.length - i)
            }
            return out.toIntArray()
        }
        private fun previous(text: String, i: Int) = if (i >= 2 && Character.isLowSurrogate(text[i - 1]) && Character.isHighSurrogate(text[i - 2])) i - 2 else i - 1
        /** Letters, digits, emoji and the apostrophe inside "don't" belong to a word. */
        private fun isWordCharacter(text: String, end: Int): Boolean {
            val c = text.codePointBefore(end)
            return Character.isLetterOrDigit(c) || c == '_'.code || c == '\''.code || c == '’'.code ||
                Character.getType(c) == Character.OTHER_SYMBOL.toInt() || Character.getType(c) == Character.NON_SPACING_MARK.toInt()
        }
    }
}

/** Labs › Keyboard › Delete words when held, as SwiftKey's held delete: after the usual hold
 * ([KeyboardMetrics.DELETE_REPEAT_DELAY]) the word before the cursor goes at once, then one more word after the
 * initial delay ([FIRST_GAP] ms by default), each next gap the acceleration ([SPEEDUP]% by default) shorter than the
 * one before, never under [SHORTEST_GAP] ms: 500, 400, 320, 256… ms. Both are the lab's sliders (#3032). A word is
 * what a delete slide takes ([DeleteSlide.wordLengths]). */
internal object HeldDeleteWords {
    const val FIRST_GAP = 500
    const val DELAY_MIN = 200
    const val DELAY_MAX = 1000
    const val DELAY_STEP = 50
    const val SPEEDUP = 20
    const val SPEEDUP_MIN = 0
    const val SPEEDUP_MAX = 50
    const val SPEEDUP_STEP = 5
    const val SHORTEST_GAP = 90L

    fun clampDelay(ms: Int) = ms.coerceIn(DELAY_MIN, DELAY_MAX)
    fun clampSpeedup(percent: Int) = percent.coerceIn(SPEEDUP_MIN, SPEEDUP_MAX)
    /** The gap before the word after one that waited [gap] ms, each [speedup]% shorter. */
    fun next(gap: Long, speedup: Int = SPEEDUP): Long =
        maxOf(SHORTEST_GAP, Math.round(gap * (1 - clampSpeedup(speedup) / 100.0)))
}
