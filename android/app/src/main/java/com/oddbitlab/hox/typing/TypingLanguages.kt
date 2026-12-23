package com.oddbitlab.hox.typing

import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.writtenLanguageWinner

/** Settings › Keyboard › Second typing language (Hox): which of two word lists the next word reads with. */
internal object TypingLanguages {
    /** The language ([current] or [other], typing-model codes) the word after [before] is written in.
     * The sentence so far decides when its little words say so clearly ("the", "you" against "le", "je"); else the
     * word just typed, when only one of the two lists spells it ([spells] takes a language and a lowercase word);
     * else the word keeps [current], so a sentence never flips back and forth on words both languages share. */
    fun choose(before: String, current: String, other: String, spells: (String, String) -> Boolean): String {
        if (current == other) return current
        clear(before, current, other)?.let { return it }
        val last = TypingWord.previousWord(before)
        if (last.isNotEmpty() && spells(other, last) && !spells(current, last)) return other
        return current
    }

    /** The one of the two languages the little words of the sentence so far say clearly, or null when they don't. */
    fun clear(before: String, current: String, other: String): String? {
        val sentence = before.takeLastWhile { it !in ".!?…\n" }
        val a = DictationLanguage.matching(current) ?: return null
        val b = DictationLanguage.matching(other) ?: return null
        if (sentence.isBlank()) return null
        return writtenLanguageWinner(sentence, listOf(a, b))?.let { if (it == a) current else other }
    }
}
