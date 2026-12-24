package com.oddbitlab.hox.speech

import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/** iOS's VocabularySpelling and CustomVocabularySettings.sanitize. Rewrites words a transcript
 * likely misheard to the vocabulary's spelling, matching across case, spaces, tabs, a single hyphen
 * and possessive apostrophes, and never changing anything outside a matched span. The listed
 * spelling is kept exactly, even at a sentence start. A term that spells its own boundaries
 * ("iPhone 7", "X-ray") matches them exactly, and a compound ("WeChat") also matches the plain
 * phrase ("we chat"). A word with its own apostrophe only matches a term that has one.
 * A term that differs from the heard word only by letter case leaves an ordinary word alone —
 * My words' "Pierre" never capitalizes "une pierre", "US" never capitalizes "us" — unless the
 * model itself wrote a capital or the term is clearly not a word.
 * Characters are grapheme clusters, as in Swift. */
internal object VocabularySpelling {
    const val maxTermCount = 100
    const val maxTermLength = 64
    private const val maxWindow = 4
    private val quotes = setOf("'", "’", "‘", "\"", "“", "”", "`")

    private class Spelling(val text: String, val apostrophe: Boolean, val compound: Boolean)
    private class Word(val start: Int, val end: Int, val key: String, val apostrophe: Boolean,
        val possessive: String?, val stemKey: String?, val stemApostrophe: Boolean)
    private class Match(val count: Int, val spelling: String, val possessive: String?)

    /** Trims each term and drops blanks, terms over 64 characters, terms whose key is shorter
     * than two characters, duplicate keys, and anything past the 100-term limit. */
    fun sanitize(rawTerms: List<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (raw in rawTerms) {
            val term = raw.trim()
            if (term.isEmpty() || length(term) > maxTermLength) continue
            val key = normalize(term)
            if (length(key) < 2 || !seen.add(key)) continue
            result += term
            if (result.size == maxTermCount) break
        }
        return result
    }

    /** Whether [sanitize] drops an entry the person wrote. A repeated one is no loss, and a last line this short
     * may still be being typed. */
    fun leavesOut(rawTerms: List<String>): Boolean {
        val keys = HashSet<String>()
        rawTerms.forEachIndexed { index, raw ->
            val term = raw.trim()
            if (term.isEmpty()) return@forEachIndexed
            if (length(term) > maxTermLength) return true
            val key = normalize(term)
            if (length(key) >= 2) keys += key else if (index != rawTerms.lastIndex) return true
        }
        return keys.size > maxTermCount
    }

    fun apply(terms: List<String>, text: String, language: String? = null, frequency: WordFrequency? = null): String {
        val glued = HashMap<String, Spelling>()
        val phrases = HashMap<List<String>, Spelling>()
        for (term in terms) {
            val key = normalize(term)
            if (length(key) < 2 || key in glued) continue
            val spelling = Spelling(term, graphemes(term).any(::apostrophe), compound(term))
            glued[key] = spelling
            val keys = termWordKeys(term)
            if (keys.size > 1) phrases[keys] = spelling
        }
        if (glued.isEmpty() || text.isEmpty()) return text
        val words = words(text)
        if (words.isEmpty()) return text

        val out = StringBuilder(text.length)
        var copied = 0
        var i = 0
        while (i < words.size) {
            val m = match(i, words, text, glued, phrases, language, frequency)
            if (m == null) { i++; continue }
            val last = i + m.count - 1
            out.append(text, copied, words[i].start).append(m.spelling).append(m.possessive ?: "")
            copied = words[last].end
            i = last + 1
        }
        return out.append(text, copied, text.length).toString()
    }

    private fun match(i: Int, words: List<Word>, text: String,
                      glued: Map<String, Spelling>, phrases: Map<List<String>, Spelling>,
                      language: String?, frequency: WordFrequency?): Match? {
        for (count in minOf(maxWindow, words.size - i) downTo 1) {
            if (!joinable(i, count, words, text)) continue
            val window = words.subList(i, i + count)
            val keys = window.map { it.key }
            val apostrophe = window.any { it.apostrophe }
            val last = window.last()
            val possessive = last.possessive
            val stemKeys = last.stemKey?.let { keys.dropLast(1) + it }
            val stemApostrophe = window.dropLast(1).any { it.apostrophe } || last.stemApostrophe

            // A term that spells its own boundaries matches them exactly, even one-letter words.
            if (count > 1) {
                phrases[keys]?.takeIf { accepts(it, apostrophe, false) }?.let { return Match(count, it.text, null) }
                if (stemKeys != null && possessive != null) phrases[stemKeys]
                    ?.takeIf { accepts(it, stemApostrophe, false) }?.let { return Match(count, it.text, possessive) }
            }
            // A glued match never spans a one-letter word: ordinary speech would match by accident.
            if (count > 1 && keys.any { length(it) < 2 }) continue
            glued[keys.joinToString("")]
                ?.takeIf { accepts(it, apostrophe, count > 1) }
                ?.takeIf { count > 1 || keepsCaseOnlyMatch(it, words[i], text, language, frequency, false) }
                ?.let { return Match(count, it.text, null) }
            if (stemKeys != null && possessive != null) glued[stemKeys.joinToString("")]
                ?.takeIf { accepts(it, stemApostrophe, count > 1) }
                ?.takeIf { count > 1 || keepsCaseOnlyMatch(it, words[i], text, language, frequency, true) }
                ?.let { return Match(count, it.text, possessive) }
        }
        return null
    }

    /** A term that differs from the heard word only by letter case does not recapitalise an ordinary
     * word: My words' "Pierre" never turns "une pierre" into "une Pierre", "US" never turns "us" into
     * "US". The rewrite still happens when the term is clearly not a word ("iPhone", "Next.js"), when
     * the model itself wrote a capital (a name mid-sentence), or when the lowercase form is not an
     * ordinary word ("zylpha"). Multi-word matches are never case-only rewrites of one word. */
    private fun keepsCaseOnlyMatch(s: Spelling, w: Word, text: String, language: String?,
                                   frequency: WordFrequency?, stem: Boolean): Boolean {
        val heard = text.substring(w.start, w.end)
        val said = if (stem) heard.dropLast(w.possessive?.length ?: 0) else heard
        if (s.text.lowercase(Locale.ROOT) != said.lowercase(Locale.ROOT)) return true
        if (s.text == said) return true
        if (s.text.clearlyNotAWord()) return true
        if (modelWroteCapital(said, text, w.start)) return true
        return !isOrdinaryWord(said.lowercase(Locale.ROOT), language, frequency)
    }

    /** Written forms no ordinary word has: a digit or a mark ("Next.js", "McDonald's"), or an internal
     * capital ("iPhone", "eBay"). An all-caps term is just a capitalized word, not this. */
    private fun String.clearlyNotAWord(): Boolean {
        if (any { !it.isLetter() }) return true
        return indices.any { it > 0 && this[it].isUpperCase() && this[it - 1].isLowerCase() }
    }

    /** A capital the sentence start does not explain: an internal capital, all caps, or a capital
     * mid-sentence — the model itself marked the word as a name. */
    private fun modelWroteCapital(word: String, text: String, start: Int): Boolean {
        if (word.none { it.isUpperCase() }) return false
        if (word.drop(1).any { it.isUpperCase() }) return true
        val letters = word.filter { it.isLetter() }
        if (letters.length >= 2 && letters == letters.uppercase(Locale.ROOT)) return true
        var i = start - 1
        while (i >= 0 && (text[i].isWhitespace() || text[i] in "\"”’')]»")) i--
        return i >= 0 && text[i] !in ".!?…\n"
    }

    /** A known, frequent word of the dictation's language, on VocabularySoundMatch's common-word cost
     * scale; with no model warm only the closed-class word lists can say. */
    private fun isOrdinaryWord(word: String, language: String?, frequency: WordFrequency?): Boolean {
        if (SpokenText.commonWord(word, language)) return true
        val cost = frequency?.unigramCost(word) ?: return false
        return cost < ordinaryWordCost
    }

    private const val ordinaryWordCost = 10.5

    // "she'll" never matches "Shell"; a possessive goes through its stem, whose apostrophe is
    // tracked separately. Gluing ordinary words together is only safe for a compound term.
    private fun accepts(s: Spelling, apostrophe: Boolean, needsCompound: Boolean) =
        (!apostrophe || s.apostrophe) && (!needsCompound || s.compound)

    private fun joinable(i: Int, count: Int, words: List<Word>, text: String) = (i + 1 until i + count).all { n ->
        val gap = text.substring(words[n - 1].end, words[n].start)
        gap == "-" || gap.all { it == ' ' || it == '\t' }
    }

    private fun words(text: String): List<Word> {
        val words = ArrayList<Word>()
        val it = BreakIterator.getCharacterInstance().apply { setText(text) }
        var wordStart = -1
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            val g = text.substring(start, end)
            if (letter(g) || number(g) || apostrophe(g)) { if (wordStart < 0) wordStart = start }
            else if (wordStart >= 0) { addWord(text, wordStart, start, words); wordStart = -1 }
            start = end
            end = it.next()
        }
        if (wordStart >= 0) addWord(text, wordStart, text.length, words)
        return words
    }

    private fun addWord(text: String, from: Int, to: Int, words: MutableList<Word>) {
        var s = from
        var e = to
        while (s < e && text[s].toString() in quotes) s++
        while (s < e && text[e - 1].toString() in quotes) e--
        if (s >= e) return
        val word = text.substring(s, e)
        val key = normalize(word)
        if (key.isEmpty()) return
        val suffix = listOf("'s", "’s").firstOrNull(word::endsWith)
        val stem = suffix?.let { word.dropLast(it.length) }
        val stemKey = stem?.let(::normalize)?.takeIf(String::isNotEmpty)
        words += Word(s, e, key, word.any { apostrophe(it.toString()) }, suffix.takeIf { stemKey != null }, stemKey,
            stemKey != null && stem.any { apostrophe(it.toString()) })
    }

    /** Splits a term on its own spaces and hyphens, so "iPhone 7", "Plan B" and "X-ray" match
     * one-letter words exactly where the term puts them. */
    private fun termWordKeys(term: String): List<String> {
        val parts = mutableListOf(StringBuilder())
        for (g in graphemes(term)) if (space(g) || g == "-") parts += StringBuilder() else parts.last().append(g)
        return parts.map { normalize(it.toString()) }.filter(String::isNotEmpty)
    }

    /** Said as one word: a space, a hyphen, a digit, or a capital after a lowercase letter
     * ("OpenCode", "iPhone 17"). */
    private fun compound(term: String): Boolean {
        var previous: String? = null
        for (g in graphemes(term)) {
            if (space(g) || g == "-" || number(g)) return true
            if (previous != null && lowercase(previous) && uppercase(g)) return true
            previous = g
        }
        return false
    }

    // Swift compares strings by canonical equivalence, so keys are NFC.
    private fun normalize(text: String) = Normalizer.normalize(
        graphemes(text.lowercase(Locale.ROOT)).filter { letter(it) || number(it) }.joinToString(""), Normalizer.Form.NFC)

    private fun length(s: String) = graphemes(s).size

    private fun graphemes(s: String): List<String> {
        val it = BreakIterator.getCharacterInstance().apply { setText(s) }
        val out = ArrayList<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) { out += s.substring(start, end); start = end; end = it.next() }
        return out
    }

    private fun letter(g: String) = Character.isAlphabetic(g.codePointAt(0))
    private fun number(g: String) = Character.getType(g.codePointAt(0)).toByte().let {
        it == Character.DECIMAL_DIGIT_NUMBER || it == Character.LETTER_NUMBER || it == Character.OTHER_NUMBER
    }
    private fun space(g: String) = g[0].isWhitespace()
    private fun apostrophe(g: String) = g == "'" || g == "’"
    private fun lowercase(g: String) = g.lowercase(Locale.ROOT) == g && g.uppercase(Locale.ROOT) != g
    private fun uppercase(g: String) = g.uppercase(Locale.ROOT) == g && g.lowercase(Locale.ROOT) != g
}
