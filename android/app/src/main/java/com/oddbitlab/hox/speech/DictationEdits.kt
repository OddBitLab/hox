package com.oddbitlab.hox.speech

import java.text.Normalizer
import java.util.Locale

/** A word as people read it: letters and digits, with apostrophes inside it ("don't"), and where it sits in
 * its text. The dictation side of iPhone Hox's DictationEditInference, kept pure so tests need no keyboard. */
internal class DictationWord(val text: String, val start: Int, val end: Int)

internal object DictationText {
    fun words(text: String): List<DictationWord> {
        val words = ArrayList<DictationWord>()
        var wordStart = -1
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val join = c == '\'' || c == '’'
            // A combining mark belongs to the letter before it ("cafe" + U+0301 is one word, not "cafe" and a mark).
            val word = c.isLetterOrDigit() || (join && wordStart >= 0 && i + 1 < text.length && text[i + 1].isLetter()) ||
                (isMark(c) && wordStart >= 0)
            if (word) { if (wordStart < 0) wordStart = i }
            else if (wordStart >= 0) { words += DictationWord(text.substring(wordStart, i), wordStart, i); wordStart = -1 }
            i++
        }
        if (wordStart >= 0) words += DictationWord(text.substring(wordStart), wordStart, text.length)
        return words
    }

    /** How two words compare: lowercased, with a curly apostrophe made straight. */
    fun key(word: String) = Normalizer.normalize(word, Normalizer.Form.NFC)
        .lowercase(Locale.ROOT).replace('’', '\'')

    /** A phrase's word keys joined by single spaces. */
    fun phraseKey(phrase: String) = words(phrase).joinToString(" ") { key(it.text) }

    /** Letters and digits only, lowercased, so spacing and punctuation don't count. */
    fun letters(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)
        .lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    /** Lowercased and without accents, for sound and number-word comparisons only. */
    fun folded(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD)
        .lowercase(Locale.ROOT).filterNot(::isMark)

    /** The only word separators a learned fix can match again: plain horizontal space, or a hyphen. */
    fun separator(gap: String): String? {
        if (gap.isNotEmpty() && gap.all { it == ' ' || it == '\t' }) return " "
        val inner = gap.trim(' ', '\t')
        return if (inner.length == 1 && inner[0] in "-‐‑‒–—−") "-" else null
    }

    /** A combining mark that continues the word before it, never a word on its own. */
    fun isMark(c: Char) = when (Character.getType(c)) {
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

    fun distance(a: String, b: String): Int {
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1)
            row[0] = i
            for (j in 1..b.length) row[j] = minOf(previous[j] + 1, row[j - 1] + 1,
                previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            previous = row
        }
        return previous[b.length]
    }
}

/** A run of old words replaced by a run of new words; either side may be empty. */
internal class WordHunk(val old: IntRange, val new: IntRange) {
    val oldCount get() = old.last - old.first + 1
    val newCount get() = new.last - new.first + 1
}

/** English and French number words as values, so a formatting correction ("twenty one" to "21")
 * can be a fix without knowing which language produced it. This is a small grammar for cardinal
 * numbers, not a word-specific replacement list. */
internal object DictationNumbers {
    private val englishUnits = mapOf("zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4,
        "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "eleven" to 11, "twelve" to 12, "thirteen" to 13, "fourteen" to 14, "fifteen" to 15,
        "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19)
    private val englishTens = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)
    private val frenchUnits = mapOf("zero" to 0, "un" to 1, "une" to 1, "deux" to 2, "trois" to 3,
        "quatre" to 4, "cinq" to 5, "six" to 6, "sept" to 7, "huit" to 8, "neuf" to 9,
        "dix" to 10, "onze" to 11, "douze" to 12, "treize" to 13, "quatorze" to 14,
        "quinze" to 15, "seize" to 16)
    private val frenchTens = mapOf("vingt" to 20, "trente" to 30, "quarante" to 40,
        "cinquante" to 50, "soixante" to 60)

    /** The value of digits or a cardinal number phrase, or null when the words are not one. */
    fun value(text: String): Int? {
        val trimmed = text.trim()
        if (trimmed.isNotEmpty() && trimmed.all(Char::isDigit)) return trimmed.toIntOrNull()
        val words = DictationText.folded(trimmed)
            .replace('-', ' ').replace('’', ' ').replace('\'', ' ')
            .split(Regex("\\s+")).filter(String::isNotEmpty)
        if (words.isEmpty()) return null
        return english(words) ?: french(words)
    }

    /** Whether a word or phrase is a cardinal number or one of the small homophones a recognizer writes for a digit. */
    fun numberLike(text: String) = value(text) != null || looseDigit(text) != null

    /** Whether two spellings are the same number ("twenty one" and "21", or a small homophone like "for" and "4"). */
    fun equivalent(a: String, b: String): Boolean {
        val x = value(a)
        val y = value(b)
        if (x != null && x == y) return true
        val looseX = looseDigit(a)
        val looseY = looseDigit(b)
        return looseX != null && looseX == looseY
    }

    /** A single digit's loose spoken form, including the common English homophones a recognizer writes. */
    private fun looseDigit(text: String): Int? {
        val word = DictationText.folded(text.trim())
        if (word.length == 1 && word[0].isDigit()) return word[0] - '0'
        val loose = listOf(
            setOf("zero"), setOf("one", "won"), setOf("two", "to", "too"), setOf("three", "tree"),
            setOf("four", "for", "fore"), setOf("five"), setOf("six"), setOf("seven"),
            setOf("eight", "ate"), setOf("nine"))
        return loose.indexOfFirst { word in it }.takeIf { it >= 0 }
    }

    private fun english(words: List<String>): Int? {
        var total = 0
        var current = 0
        var seen = false
        for (word in words) {
            when {
                englishUnits.containsKey(word) -> { current += englishUnits.getValue(word); seen = true }
                englishTens.containsKey(word) -> { current += englishTens.getValue(word); seen = true }
                word == "and" && seen -> {}
                word == "hundred" && seen -> current = maxOf(1, current) * 100
                word == "thousand" && seen -> { total += maxOf(1, current) * 1000; current = 0 }
                else -> return null
            }
            if (total + current > 999_999) return null
        }
        return if (seen) total + current else null
    }

    /** Only the plural spellings of the score and hundred lose their final s; ordinary units such as
     * "trois" keep theirs. */
    private fun frenchPlural(word: String) = when (word) {
        "vingts" -> "vingt"
        "cents" -> "cent"
        else -> word
    }

    private fun french(words: List<String>): Int? {
        var total = 0
        var current = 0
        var seen = false
        var i = 0
        while (i < words.size) {
            val word = frenchPlural(words[i])
            when {
                word == "quatre" && i + 1 < words.size && frenchPlural(words[i + 1]) == "vingt" -> {
                    current += 80; seen = true; i++
                }
                frenchUnits.containsKey(word) -> { current += frenchUnits.getValue(word); seen = true }
                frenchTens.containsKey(word) -> { current += frenchTens.getValue(word); seen = true }
                word == "et" && seen -> {}
                word == "cent" && seen -> current = maxOf(1, current) * 100
                word == "mille" && seen -> { total += maxOf(1, current) * 1000; current = 0 }
                else -> return null
            }
            if (total + current > 999_999) return null
            i++
        }
        return if (seen) total + current else null
    }
}

internal object DictationWordDiff {
    private const val maxCells = 250_000

    /** The changes from [old] to [new], by longest common subsequence of whole words. */
    fun hunks(old: List<String>, new: List<String>): List<WordHunk> {
        var prefix = 0
        while (prefix < old.size && prefix < new.size && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < old.size - prefix && suffix < new.size - prefix &&
            old[old.size - 1 - suffix] == new[new.size - 1 - suffix]) suffix++
        val a = old.subList(prefix, old.size - suffix)
        val b = new.subList(prefix, new.size - suffix)
        if (a.isEmpty() && b.isEmpty()) return emptyList()
        if (a.isEmpty() || b.isEmpty() || a.size * b.size > maxCells)
            return listOf(WordHunk(prefix until prefix + a.size, prefix until prefix + b.size))

        val n = a.size
        val m = b.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0)
            table[i][j] = if (a[i] == b[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])

        val hunks = ArrayList<WordHunk>()
        var i = 0
        var j = 0
        var openI = -1
        var openJ = -1
        while (i < n || j < m) {
            if (i < n && j < m && a[i] == b[j]) {
                if (openI >= 0) { hunks += WordHunk(prefix + openI until prefix + i, prefix + openJ until prefix + j); openI = -1 }
                i++; j++
            } else {
                if (openI < 0) { openI = i; openJ = j }
                if (j >= m || (i < n && table[i + 1][j] >= table[i][j + 1])) i++ else j++
            }
        }
        if (openI >= 0) hunks += WordHunk(prefix + openI until prefix + n, prefix + openJ until prefix + m)
        return hunks
    }
}

internal enum class DictationOutcome { Kept, Edited, Rewritten, Undone, Deleted, Redictated }

/** One word-level change: never more than three words a side. [heard] is the raw transcript's words, or the
 * inserted words when the transcript isn't known; [inserted] went in; [meant] is what the person left. */
internal data class DictationEditPair(val heard: String, val inserted: String, val meant: String) {
    /** The raw words just before and after [heard] (keys, empty at an edge): where the fix was made, so a word fixed
     * in one phrase can stay as it was in another. Not part of equality. */
    var before = ""
        private set
    var after = ""
        private set
    fun around(before: String, after: String) = apply { this.before = before; this.after = after }
}

/** What became of a dictation. [keptHeard] is the raw words the person saw and kept, in runs, so an existing
 * fix can be contradicted; it is never stored. */
internal class DictationEdit(val outcome: DictationOutcome, val pairs: List<DictationEditPair> = emptyList(),
                              val wordCount: Int, val changedWords: Int = 0,
                              val keptHeard: List<List<String>> = emptyList())

internal object DictationEdits {
    const val maxWords = 400
    const val maxPairWords = 3
    /** Spoken cardinal numbers can be longer than ordinary fixes ("two thousand twenty four"). */
    const val maxNumberWords = 6
    /** A punctuation-only compound may be a little longer than an ordinary pair ("state of the art"). */
    private const val maxHyphenWords = 4

    /** iPhone Hox's DictationEditClassifier: kept, edited with plausible word pairs, rewritten, deleted or
     * undone. Null when there is nothing to judge (no words, or far too long). */
    fun classify(heard: String?, inserted: String, final: String, undone: Boolean = false): DictationEdit? {
        val ins = DictationText.words(inserted)
        if (ins.isEmpty() || ins.size > maxWords) return null
        val insertedWords = ins.map { it.text }
        val finalWords = DictationText.words(final)
        if (finalWords.isEmpty()) return DictationEdit(if (undone) DictationOutcome.Undone else DictationOutcome.Deleted,
            wordCount = ins.size, changedWords = ins.size)
        if (finalWords.size > maxWords * 2) return null
        val all = DictationWordDiff.hunks(insertedWords, finalWords.map { it.text })
        // Words typed before or after the dictation are new writing, not a fix of it (iOS trims these edges).
        val hunks = all.filterNot { it.old.isEmpty() && !it.new.isEmpty() &&
            (it.old.first == 0 || it.old.first == insertedWords.size) }
        val parsedHeard = heard?.let(DictationText::words).orEmpty()
        val heardWords = parsedHeard.ifEmpty { ins }
        val heardText = if (parsedHeard.isEmpty()) inserted else heard.orEmpty()
        val alignment = HeardAlignment(heardWords, heardText, ins, inserted)
        val punctuationTouched = BooleanArray(ins.size)
        val learnedPairs = wordPairs(hunks, ins, inserted, finalWords, final, alignment)
        val hyphenPairs = punctuationPairs(hunks, ins, inserted, finalWords, final, alignment, punctuationTouched)
        val pairs = learnedPairs + hyphenPairs
        // The kept words are judged even when nothing changed, so a fix that would have changed them is
        // contradicted by every dictation the person left alone.
        if (hunks.isEmpty() && pairs.isEmpty())
            return DictationEdit(DictationOutcome.Kept, wordCount = ins.size,
                keptHeard = alignment.keptRuns(hunks, ins.size, punctuationTouched))

        val changed = hunks.sumOf { maxOf(it.oldCount, it.newCount) } + hyphenPairs.size
        val plausibleCost = hunks.sumOf { correctionCost(it, ins, inserted, finalWords, final) } + hyphenPairs.size
        if (plausibleCost > maxOf(1, ins.size / 2))
            return DictationEdit(DictationOutcome.Rewritten, wordCount = ins.size, changedWords = changed)
        return DictationEdit(DictationOutcome.Edited, pairs, ins.size, changed, alignment.keptRuns(hunks, ins.size, punctuationTouched))
    }

    /** A dictation removed and dictated again soon after: the second one's words that came out differently, when
     * most of it is the same. */
    fun redictation(previousHeard: String?, previousInserted: String, nextInserted: String): DictationEdit? {
        val old = DictationText.words(previousInserted)
        if (old.isEmpty() || old.size > maxWords) return null
        val oldWords = old.map { it.text }
        val next = DictationText.words(nextInserted)
        if (next.isEmpty() || next.size > maxWords * 2)
            return DictationEdit(DictationOutcome.Redictated, wordCount = old.size, changedWords = old.size)
        val hunks = DictationWordDiff.hunks(oldWords.map(DictationText::key), next.map { DictationText.key(it.text) })
        val parsedHeard = previousHeard?.let(DictationText::words).orEmpty()
        val heardWords = parsedHeard.ifEmpty { old }
        val heardText = if (parsedHeard.isEmpty()) previousInserted else previousHeard.orEmpty()
        val alignment = HeardAlignment(heardWords, heardText, old, previousInserted)
        val learnedPairs = wordPairs(hunks, old, previousInserted, next, nextInserted, alignment)
        val hyphenPairs = punctuationPairs(hunks, old, previousInserted, next, nextInserted, alignment, BooleanArray(old.size))
        val pairs = learnedPairs + hyphenPairs
        val changed = hunks.sumOf { maxOf(it.oldCount, it.newCount) } + hyphenPairs.size
        val plausibleCost = hunks.sumOf { correctionCost(it, old, previousInserted, next, nextInserted) } + hyphenPairs.size
        val pairOutput = if (plausibleCost > maxOf(1, old.size / 2)) emptyList() else pairs
        return DictationEdit(DictationOutcome.Redictated, pairOutput, old.size, changed)
    }

    /** How much a hunk counts in the rewrite guard. A coherent split, merge or number is one correction,
     * however many words its written form folds or unfolds. An accent change inside a hyphen/apostrophe
     * compound costs nothing here: the compound's punctuation pair already carries that one correction, so
     * counting the accent hunk too would double-count it and wrongly flag a short dictation as a rewrite. */
    private fun correctionCost(hunk: WordHunk, old: List<DictationWord>, oldText: String,
                               new: List<DictationWord>, newText: String): Int {
        if (hunk.old.isEmpty() || hunk.new.isEmpty()) return maxOf(hunk.oldCount, hunk.newCount)
        if (accentInChangedCompound(hunk, old, oldText, new, newText)) return 0
        val inserted = surface(old, oldText, hunk.old)
        val meant = surface(new, newText, hunk.new)
        val coherent = hunk.oldCount != hunk.newCount || DictationNumbers.equivalent(inserted, meant) ||
            DictationText.letters(inserted) == DictationText.letters(meant)
        return if (coherent && plausible(inserted, meant)) 1 else maxOf(hunk.oldCount, hunk.newCount)
    }

    /** The plausible word-level corrections inside [hunks]. Adjacent independent fixes are split, while a
     * number or one coherent proper phrase stays together. */
    private fun wordPairs(hunks: List<WordHunk>, old: List<DictationWord>, oldText: String,
                          new: List<DictationWord>, newText: String, alignment: HeardAlignment): List<DictationEditPair> {
        val pairs = ArrayList<DictationEditPair>()
        val startsSentence = old.firstOrNull()?.text?.firstOrNull()?.isUpperCase() == true
        for (change in hunks) {
            val numbered = withNumberedWord(change, old, oldText, new, newText)
            for (hunk in splitIndependent(numbered, old, oldText, new, newText)) {
                if (accentInChangedCompound(hunk, old, oldText, new, newText)) continue
                pairAt(hunk, maxPairWords, old, oldText, new, newText, alignment, startsSentence)?.let(pairs::add)
            }
        }
        return pairs
    }

    /** Corrections that only add or remove hyphens. They leave the folded word sequence unchanged, so the
     * word diff above cannot see them. Adjacent changed gaps are one compound; unrelated insertions, deletions
     * or word fixes elsewhere in the dictation shift positions but do not hide them. */
    private fun punctuationPairs(hunks: List<WordHunk>, old: List<DictationWord>, oldText: String,
                                 new: List<DictationWord>, newText: String, alignment: HeardAlignment,
                                 touchedWords: BooleanArray): List<DictationEditPair> {
        if (old.size < 2 || new.size < 2) return emptyList()
        val foldedHunks = DictationWordDiff.hunks(old.map { DictationText.folded(it.text) }, new.map { DictationText.folded(it.text) })
        val aligned = unchangedWords(foldedHunks, old.size, new.size) ?: return emptyList()
        val changes = ArrayList<GapChange>()
        for (gap in 0 until old.size - 1) {
            val newLeft = aligned[gap]
            val newRight = aligned[gap + 1]
            if (newLeft < 0 || newRight != newLeft + 1) continue
            val before = DictationText.separator(oldText.substring(old[gap].end, old[gap + 1].start))
            val after = DictationText.separator(newText.substring(new[newLeft].end, new[newRight].start))
            if (before != null && after != null && before != after) {
                changes += GapChange(gap, newLeft)
                touchedWords[gap] = true
                touchedWords[gap + 1] = true
            }
        }
        val pairs = ArrayList<DictationEditPair>()
        val startsSentence = old.firstOrNull()?.text?.firstOrNull()?.isUpperCase() == true
        var at = 0
        while (at < changes.size) {
            var last = at
            while (last + 1 < changes.size && changes[last + 1].oldGap == changes[last].oldGap + 1 &&
                changes[last + 1].newGap == changes[last].newGap + 1) last++
            val first = changes[at]
            val end = changes[last]
            val hunk = WordHunk(first.oldGap..(end.oldGap + 1), first.newGap..(end.newGap + 1))
            if (hunk.oldCount <= maxHyphenWords)
                pairAt(hunk, maxHyphenWords, old, oldText, new, newText, alignment, startsSentence)?.let(pairs::add)
            at = last + 1
        }
        return pairs
    }

    private class GapChange(val oldGap: Int, val newGap: Int)

    /** Old word index -> new word index for words whose folded spelling the diff kept. Positions inside changed
     * hunks stay -1. The unchanged segments around each hunk have equal lengths by construction. */
    private fun unchangedWords(hunks: List<WordHunk>, oldCount: Int, newCount: Int): IntArray? {
        val aligned = IntArray(oldCount) { -1 }
        var oldAt = 0
        var newAt = 0
        for (hunk in hunks) {
            val beforeOld = hunk.old.first - oldAt
            val beforeNew = hunk.new.first - newAt
            if (beforeOld < 0 || beforeOld != beforeNew) return null
            for (index in 0 until beforeOld) aligned[oldAt + index] = newAt + index
            oldAt = hunk.old.last + 1
            newAt = hunk.new.last + 1
        }
        val tail = oldCount - oldAt
        if (tail != newCount - newAt) return null
        for (index in 0 until tail) aligned[oldAt + index] = newAt + index
        return aligned
    }

    /** True when a one-word accent or case change is only the inside of a hyphen/apostrophe compound correction
     * ("peut etre" to "peut-être"); the punctuation pair carries it, so no standalone accent fix is learned. */
    private fun accentInChangedCompound(hunk: WordHunk, old: List<DictationWord>, oldText: String,
                                        new: List<DictationWord>, newText: String): Boolean {
        if (hunk.oldCount != 1 || hunk.newCount != 1 || hunk.old.first != hunk.new.first) return false
        val at = hunk.old.first
        if (DictationText.folded(old[at].text) != DictationText.folded(new[at].text) ||
            DictationText.key(old[at].text) == DictationText.key(new[at].text)) return false
        fun gap(left: Boolean): Boolean {
            if (if (left) at == 0 else at + 1 >= old.size || at + 1 >= new.size) return false
            val oldGap = if (left) oldText.substring(old[at - 1].end, old[at].start)
                else oldText.substring(old[at].end, old[at + 1].start)
            val newGap = if (left) newText.substring(new[at - 1].end, new[at].start)
                else newText.substring(new[at].end, new[at + 1].start)
            val before = DictationText.separator(oldGap)
            val after = DictationText.separator(newGap)
            return before != null && after != null && before != after
        }
        return gap(true) || gap(false)
    }

    /** One pair for [hunk], or null when it is an insertion, deletion, too long, or not a plausible respelling. */
    private fun pairAt(hunk: WordHunk, wordLimit: Int, old: List<DictationWord>, oldText: String,
                       new: List<DictationWord>, newText: String, alignment: HeardAlignment,
                       startsSentence: Boolean): DictationEditPair? {
        if (hunk.old.isEmpty() || hunk.new.isEmpty()) return null
        val insertedText = surface(old, oldText, hunk.old)
        var meantText = surface(new, newText, hunk.new)
        val heardText = alignment.heard(hunk.old) ?: insertedText
        val numeric = DictationNumbers.equivalent(heardText, meantText) || DictationNumbers.equivalent(insertedText, meantText)
        val limit = if (numeric) maxNumberWords else wordLimit
        val heardCount = DictationText.words(heardText).size
        val insertedCount = DictationText.words(insertedText).size
        val meantCount = DictationText.words(meantText).size
        if (heardCount > limit || insertedCount > limit || meantCount > limit) return null
        // Alignment can fold a long spoken number ("one hundred and twenty five") onto one formatted word
        // ("125"). Correcting that digit does not mean the spoken words meant another number.
        if (numeric && heardCount > maxPairWords && insertedCount <= maxPairWords) return null
        if (!plausible(insertedText, meantText) && !plausible(heardText, meantText)) return null
        val sentenceStart = if (hunk.new.first == 0) startsSentence else startsSentence(new[hunk.new.first], newText)
        meantText = sentenceCapital(meantText, sentenceStart)
        // Capitals written because the whole surrounding dictation was shouted are presentation, not the
        // word's own spelling. A capital acronym corrected in ordinary mixed-case text keeps its capitals.
        if (allCapsContext(old, hunk.old)) meantText = meantText.lowercase(Locale.ROOT)
        if (meantText == insertedText) return null
        val (before, after) = alignment.around(hunk.old, old.map { it.text })
        return DictationEditPair(heardText, insertedText, meantText).around(before, after)
    }

    /** Whether the words around [range] are all capitals. With no surrounding words (a one-word dictation),
     * the dictation itself is the only case evidence there is. */
    private fun allCapsContext(words: List<DictationWord>, range: IntRange): Boolean {
        fun shouted(letters: String) = letters.length >= 2 && letters == letters.uppercase(Locale.ROOT) &&
            letters != letters.lowercase(Locale.ROOT)
        val outside = words.filterIndexed { index, _ -> index !in range }.joinToString("") { it.text.filter(Char::isLetter) }
        if (outside.isNotEmpty()) return shouted(outside)
        return shouted(words.joinToString("") { it.text.filter(Char::isLetter) })
    }

    /** Split an equal-length hunk when each position is its own plausible correction ("cloud there" to
     * "Claude their"). Case-only phrases (a person's two names) and number conversions stay together. */
    private fun splitIndependent(hunk: WordHunk, old: List<DictationWord>, oldText: String,
                                 new: List<DictationWord>, newText: String): List<WordHunk> {
        if (hunk.old.isEmpty() || hunk.new.isEmpty() || hunk.oldCount != hunk.newCount || hunk.oldCount <= 1 ||
            hunk.oldCount > maxPairWords) return listOf(hunk)
        val wholeOld = surface(old, oldText, hunk.old)
        val wholeNew = surface(new, newText, hunk.new)
        if (DictationNumbers.equivalent(wholeOld, wholeNew)) return listOf(hunk)
        var changesSpelling = false
        for (offset in 0 until hunk.oldCount) {
            val oldPart = surface(old, oldText, (hunk.old.first + offset)..(hunk.old.first + offset))
            val newPart = surface(new, newText, (hunk.new.first + offset)..(hunk.new.first + offset))
            if (DictationNumbers.equivalent(oldPart, newPart) || !plausible(oldPart, newPart)) return listOf(hunk)
            if (DictationText.letters(oldPart) != DictationText.letters(newPart)) changesSpelling = true
        }
        if (!changesSpelling) return listOf(hunk)
        return (0 until hunk.oldCount).map { offset ->
            WordHunk((hunk.old.first + offset)..(hunk.old.first + offset),
                (hunk.new.first + offset)..(hunk.new.first + offset))
        }
    }

    /** The words in [range] as a phrase, preserving hyphens that decide how it is written and reducing other
     * gaps to the plain spaces word-level fixes already used. */
    private fun surface(words: List<DictationWord>, text: String, range: IntRange): String {
        if (range.isEmpty()) return ""
        val out = StringBuilder(words[range.first].text)
        for (index in range.first + 1..range.last) {
            val previous = words[index - 1]
            val word = words[index]
            val separator = DictationText.separator(text.substring(previous.end, word.start)) ?: " "
            out.append(separator).append(word.text)
        }
        return out.toString()
    }

    /** Whether [meant] could be a fix of [heard] rather than different words altogether. */
    fun plausible(heard: String, meant: String): Boolean {
        if (DictationNumbers.equivalent(heard, meant)) return true
        val a = DictationText.letters(heard)
        val b = DictationText.letters(meant)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        return DictationText.distance(a, b) <= maxOf(2, maxOf(a.length, b.length) / 2) || soundsAlike(a, b)
    }

    private val digitSounds = listOf("zero", "won", "to", "tree", "for", "five", "six", "seven", "ate", "nine")

    /** Whether two spellings start with the same sound and share their consonant sounds ("rake 2" and "rig to"), with
     * digits read aloud. At least two consonants, so short words don't all sound alike. */
    private fun soundsAlike(a: String, b: String): Boolean {
        val x = sounds(DictationText.folded(a).filter(Char::isLetterOrDigit))
        return x.count { it != '-' } >= 2 && x == sounds(DictationText.folded(b).filter(Char::isLetterOrDigit))
    }

    /** The first letter's sound, then a class per consonant; vowels, w and y only separate. */
    private fun sounds(letters: String): String {
        val spoken = buildString {
            for (c in letters) when {
                c in '0'..'9' -> append(digitSounds[c - '0'])
                c == 'x' -> append("ks")
                else -> append(c)
            }
        }
        val out = StringBuilder()
        var last = ' '
        for (c in spoken) {
            val sound = when (c) {
                'b', 'p' -> 'b'
                'f', 'v' -> 'f'
                'c', 'g', 'k', 'q' -> 'k'
                'j', 's', 'x', 'z' -> 's'
                'd', 't' -> 't'
                'h', 'l', 'm', 'n', 'r' -> c
                'a', 'e', 'i', 'o', 'u', 'w', 'y' -> ' '
                else -> c
            }
            if (sound != ' ' && sound != last) out.append(sound)
            else if (sound == ' ' && out.isEmpty() && last == ' ') out.append('-')
            last = sound
        }
        return out.toString()
    }

    /** A digit heard as a small word ("rig to" for "rig 2", or the reverse) is learned with the word before it:
     * alone, "to" is kept in nearly every dictation, which would unlearn the fix at once. */
    private fun withNumberedWord(hunk: WordHunk, old: List<DictationWord>, oldText: String,
                                 new: List<DictationWord>, newText: String): WordHunk {
        if (hunk.oldCount != 1 || hunk.newCount != 1 || hunk.old.first == 0 || hunk.new.first == 0) return hunk
        val heard = old[hunk.old.first]
        val meant = new[hunk.new.first]
        // Exact number words ("deux") need no carrier word: the solo-dictation provenance rule already
        // keeps them contextual. Only loose homophones such as "to" still borrow one.
        if (DictationNumbers.value(heard.text) != null && DictationNumbers.value(meant.text) != null) return hunk
        if (!DictationNumbers.equivalent(heard.text, meant.text) || heard.text.length > 4 ||
            (!heard.text.all(Char::isLetter) && !heard.text.all(Char::isDigit))) return hunk
        val oldBefore = old[hunk.old.first - 1]
        val newBefore = new[hunk.new.first - 1]
        if (DictationText.key(oldBefore.text) != DictationText.key(newBefore.text)) return hunk
        if (DictationText.separator(oldText.substring(oldBefore.end, heard.start)) != " " ||
            DictationText.separator(newText.substring(newBefore.end, meant.start)) != " ") return hunk
        return WordHunk(hunk.old.first - 1..hunk.old.last, hunk.new.first - 1..hunk.new.last)
    }

    private fun startsSentence(word: DictationWord, text: String): Boolean {
        var i = word.start
        while (i > 0) {
            i--
            val c = text[i]
            if (c == '\n' || c == '\r') return true
            if (c.isWhitespace() || c in "\"“”'‘’([") continue
            return c in ".!?…"
        }
        return true
    }

    /** A capital that only marks a sentence start isn't part of how the person spells the word. */
    private fun sentenceCapital(meant: String, sentenceStart: Boolean): String {
        val first = meant.firstOrNull() ?: return meant
        if (!sentenceStart || !first.isUpperCase() || meant.drop(1).any(Char::isUpperCase)) return meant
        val firstWord = DictationText.words(meant).firstOrNull()?.let { DictationText.key(it.text) } ?: ""
        if (firstWord in setOf("i", "i'm", "i'll", "i've", "i'd")) return meant
        return first.lowercaseChar() + meant.drop(1)
    }
}

/** Which raw words each inserted word came from, by a case-insensitive diff. */
private class HeardAlignment(private val tokens: List<DictationWord>, private val text: String,
                             private val ins: List<DictationWord>, private val insertedText: String) {
    private val heard = tokens.map { it.text }
    private val inserted = ins.map { it.text }
    private val source = arrayOfNulls<IntRange>(inserted.size)
    private val same = BooleanArray(inserted.size)

    init {
        val hunks = DictationWordDiff.hunks(heard.map(DictationText::key), inserted.map(DictationText::key))
        var h = 0
        var i = 0
        for (hunk in hunks) {
            while (i < hunk.new.first && h < hunk.old.first) {
                source[i] = h until h + 1
                same[i] = true
                h++; i++
            }
            if (!hunk.old.isEmpty()) for (k in hunk.new) source[k] = hunk.old
            h = hunk.old.last + 1
            i = hunk.new.last + 1
        }
        while (i < inserted.size && h < heard.size) {
            source[i] = h until h + 1
            same[i] = true
            h++; i++
        }
    }

    fun heard(range: IntRange): String? {
        if (range.isEmpty()) return null
        var lower = Int.MAX_VALUE
        var upper = Int.MIN_VALUE
        for (index in range) {
            val from = source[index] ?: return null
            lower = minOf(lower, from.first)
            upper = maxOf(upper, from.last)
        }
        if (lower > upper) return null
        val out = StringBuilder(tokens[lower].text)
        for (at in lower + 1..upper) {
            val previous = tokens[at - 1]
            val word = tokens[at]
            out.append(DictationText.separator(text.substring(previous.end, word.start)) ?: " ").append(word.text)
        }
        return out.toString()
    }

    /** The raw words right before and after the ones [range] came from, as keys, or the inserted neighbours when
     * the alignment doesn't know; empty at an edge. */
    fun around(range: IntRange, inserted: List<String>): Pair<String, String> {
        if (range.isEmpty()) return "" to ""
        val lower = range.mapNotNull { source[it]?.first }.minOrNull()
        val upper = range.mapNotNull { source[it]?.last }.maxOrNull()
        val before = if (lower != null) heard.getOrNull(lower - 1) else inserted.getOrNull(range.first - 1)
        val after = if (upper != null) heard.getOrNull(upper + 1) else inserted.getOrNull(range.last + 1)
        return (before?.let(DictationText::key) ?: "") to (after?.let(DictationText::key) ?: "")
    }

    /** Runs of raw keys for inserted words that are exactly as heard and untouched by the edit. A run counts
     * only when the person saw exactly the heard words: same words and same separators. When Hox itself
     * changed the surface — a learned fix applied, a style capital, a hyphen — the person kept the app's
     * output, not the raw words, so the dictation is no evidence against any fix (an accepted fix must never
     * unlearn itself). The one exception is the capital Hox puts on the first letter of a dictation: that
     * presentation change is not a fix, so a run may differ from the heard words in its first letter only. */
    fun keptRuns(hunks: List<WordHunk>, insertedCount: Int, extraTouched: BooleanArray = BooleanArray(0)): List<List<String>> {
        val touched = BooleanArray(insertedCount)
        for (hunk in hunks) for (index in hunk.old) if (index in 0 until insertedCount) touched[index] = true
        val runs = ArrayList<List<String>>()
        var run = ArrayList<String>()
        var runStart = -1    // inserted index where the run starts
        var heardStart = -1  // heard index the run starts at
        var heardNext = -1   // heard index the next word must continue at
        fun flush() {
            if (run.isEmpty()) return
            val insertedSpan = insertedText.substring(ins[runStart].start, ins[runStart + run.size - 1].end)
            val heardSpan = text.substring(tokens[heardStart].start, tokens[heardNext - 1].end)
            if (sameKeptSurface(insertedSpan, heardSpan)) runs += run
            run = ArrayList(); runStart = -1
        }
        for (index in 0 until insertedCount) {
            val from = source[index]
            val punctuation = index < extraTouched.size && extraTouched[index]
            if (!touched[index] && !punctuation && same[index] && from != null) {
                if (run.isEmpty() || from.first != heardNext) {
                    flush()
                    runStart = index; heardStart = from.first
                }
                run += DictationText.key(heard[from.first])
                heardNext = from.first + 1
            } else flush()
        }
        flush()
        return runs
    }

    /** Whether two spans are the same kept words: exactly, or with only their first letter capitalized
     * differently (Hox capitalizes the first word of a dictation). Any other difference — a learned fix
     * applied, a hyphen, a mid-run capital — means the person kept the app's output, not the raw words. */
    private fun sameKeptSurface(inserted: String, heard: String): Boolean {
        if (inserted == heard) return true
        if (inserted.length != heard.length || inserted.isEmpty()) return false
        return inserted[0].lowercaseChar() == heard[0].lowercaseChar() &&
            inserted.substring(1) == heard.substring(1)
    }
}
