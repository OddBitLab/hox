package com.oddbitlab.hox.round

import com.oddbitlab.hox.speech.DictationFix
import com.oddbitlab.hox.speech.DictationFixes
import com.oddbitlab.hox.speech.DictationText
import com.oddbitlab.hox.speech.VocabularySpelling
import com.oddbitlab.hox.speech.WordReplacement
import com.oddbitlab.hox.speech.WordReplacements

/** Shared helpers for the held-out benchmarks in this package. */
internal object RoundSupport {
    /** The fixing stages of SpokenText.format, mirrored exactly: Word replacements first, then the
     * usable learned fixes (what SpeechOptions puts in `fixes`), then the vocabulary's spellings. */
    fun fixingPipeline(records: List<DictationFix>, replacements: List<WordReplacement>, vocabulary: List<String>, raw: String): String {
        val usable = DictationFixes.usable(records, emptySet())
        val fixed = DictationFixes.apply(WordReplacements.without(usable, replacements), WordReplacements.apply(replacements, raw))
        return VocabularySpelling.apply(vocabulary, fixed)
    }

    /** The word keys of a text, the way DictationFixes matches them. */
    fun wordKeys(text: String): List<String> = DictationText.words(text).map { DictationText.key(it.text) }

    /** Whether [phrase]'s word keys appear as consecutive word keys of [text]. This is the strictest
     * match the machinery can make: keptHeard contradictions compare plain key runs (no spacing
     * rule), so a text that contains the sequence anywhere can contradict a fix. */
    fun containsPhrase(text: String, phrase: String): Boolean {
        val keys = wordKeys(text)
        val want = wordKeys(phrase)
        if (want.isEmpty() || want.size > keys.size) return false
        for (start in 0..keys.size - want.size)
            if (keys.subList(start, start + want.size) == want) return true
        return false
    }

    /** Whether one learned fix, seen twice with no context, would change [text] (the way `apply`
     * decides with count 2 and no doubt). */
    fun fixWouldChange(fix: DictationFix, text: String): Boolean =
        DictationFixes.apply(listOf(fix.copy(count = 2, contradictions = 0, near = emptyMap(), against = emptyMap())), text) != text

    fun nowMs(): Double = System.nanoTime() / 1_000_000.0
}
