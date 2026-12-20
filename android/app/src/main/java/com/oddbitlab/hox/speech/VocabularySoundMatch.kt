package com.oddbitlab.hox.speech

import com.oddbitlab.hox.typing.TypingModel
import java.util.Locale

/** Word-frequency and neighbour-bigram signal used by [VocabularySoundMatch] to avoid rewriting
 * normal words that already fit their sentence. */
internal interface WordFrequency {
    /** Negative log probability -ln P(word) in nats (smaller = more common), or null if absent. */
    fun unigramCost(word: String): Double?
    /** Whether [word] is a known real word of the language (including attested spellings outside the bigram model). */
    fun isKnown(word: String): Boolean
    /** Negative log probability -ln P(word | prev) in nats, or null if the pair is not stored. */
    fun pairCost(prev: String, word: String): Double?
    /** Whether the model stores an attested bigram ([prev], [word]). */
    fun hasPair(prev: String, word: String): Boolean
}

/** [WordFrequency] backed by the app's existing mapped [TypingModel] (`en.hextm`, `fr.hextm`, ...). */
internal class TypingModelWordFrequency(private val model: TypingModel) : WordFrequency {
    override fun unigramCost(word: String): Double? {
        val idx = model.index(word)
        if (idx >= 0) return model.unigramCost(idx)
        return model.validCost(word)
    }

    override fun isKnown(word: String): Boolean = model.index(word) >= 0 || model.known(word)

    override fun pairCost(prev: String, word: String): Double? {
        val p = model.index(prev)
        val w = model.index(word)
        if (p < 0 || w < 0) return null
        val cost = model.pairCost(p, w)
        return if (cost >= 0.0) cost else null
    }

    override fun hasPair(prev: String, word: String): Boolean = model.hasPair(prev, word)
}

/** Matches misheard spans in a transcript against a user's vocabulary (custom words, personal
 * dictionary, capitalized learned words) using [SoundKey], number alignment, word frequency, and
 * neighbour context. Exact matches remain [VocabularySpelling]'s job and run first.
 *
 * Designed to be conservative: wrong corrections are worse than missed ones. Common words that fit
 * their sentence are left alone. */
internal object VocabularySoundMatch {
    private const val MAX_WINDOW = 4
    private const val MAX_TERM_LENGTH = 64

    // Calibrated against TypingModel's -ln P(word) nats scale (en.hextm / fr.hextm).
    private const val COMMON_UNIGRAM_COST = 10.5
    private const val VERY_COMMON_UNIGRAM_COST = 9.0
    private const val STRONG_BIGRAM_COST = 6.5
    private const val ULTRA_COMMON_TERM_COST = 8.5
    // A known real word is replaced only below this rarity bar ("really rare").
    private const val REALLY_RARE_UNIGRAM_COST = 12.5

    // Strict phonetic distance ceilings.
    private const val MAX_SINGLE_FINE_RATIO = 0.30
    private const val MAX_SINGLE_FOLDED_RATIO = 0.50
    private const val MAX_COMPOUND_FINE_RATIO = 0.34
    private const val MAX_ANCHORED_WORD_FINE_RATIO = 0.38
    private const val MAX_MULTI_FINE_RATIO = 0.32
    private const val TIE_EPSILON = 0.05
    // Known words and ordinary word runs need a nearly identical sound, not just a close one.
    private const val NEARLY_IDENTICAL_FINE_RATIO = 0.06
    private const val ORDINARY_SPAN_FINE_RATIO = 0.10
    // Without a language model the compound ceiling is much tighter: several ordinary words in
    // a row ("the same thing") must never merge into one name on a loose sound.
    private const val FALLBACK_COMPOUND_FINE_RATIO = 0.18

    private val JOINERS = setOf('_', '/', '\\', '@', '#', '&', '+', '=', '~', '*')
    private val QUOTES = setOf('\'', '’', '‘', '"', '“', '”', '`')

    /** French elided articles: the word after them is looked at without the article. */
    private val ELISION_ARTICLES = setOf(
        "l", "d", "qu", "n", "s", "j", "m", "t", "c",
        "lorsqu", "puisqu", "quoiqu", "jusqu", "quelqu",
    )

    /** Optional process-wide provider for [WordFrequency] (e.g., wrapping `TypingModel.sharedAsset`).
     * When null, [apply] falls back to [SpokenText.commonWord] with stricter matching rules. */
    @Volatile var frequencyProvider: ((String) -> WordFrequency?)? = null

    private class Token(
        val start: Int,
        val end: Int,
        val raw: String,
        val lower: String,
        val folded: String,
        val possessive: String?,
        val code: SoundKey.Code,
        val isElision: Boolean = false,
    ) {
        val isDigit: Boolean get() = folded.isNotEmpty() && folded.all { it in '0'..'9' }
    }

    internal class Term(
        val spelling: String,
        val foldedWhole: String,
        val wholeCode: SoundKey.Code,
        val tokens: List<String>,
        val tokenCodes: List<SoundKey.Code>,
        val tokenIsDigit: BooleanArray,
        val hasDigit: Boolean,
        val lengthOkSingle: Boolean,
        val lengthOkCompound: Boolean,
        val isCommonSingle: Boolean,
    )

    internal class CompiledIndex(val language: String, val frequency: WordFrequency?, terms: List<String>) {
        val exactFolded = HashSet<String>()
        val exactTokenLists = HashSet<List<String>>()
        val singleByCoarse = HashMap<String, MutableList<Term>>()
        val singleByFirstLen = HashMap<Int, MutableList<Term>>()
        val compoundByCoarse = HashMap<String, MutableList<Term>>()
        val compoundByFirstLen = HashMap<Int, MutableList<Term>>()
        val multiBySize = HashMap<Int, HashMap<String, MutableList<Term>>>()

        init {
            val seen = HashSet<String>()
            for (raw in terms) {
                val trimmed = raw.trim()
                if (trimmed.length < 2 || trimmed.length > MAX_TERM_LENGTH) continue
                val foldedWhole = SoundKey.fold(trimmed)
                if (foldedWhole.length < 2) continue
                exactFolded += foldedWhole
                if (!seen.add(foldedWhole)) continue

                val parts = splitTermTokens(trimmed)
                if (parts.isEmpty()) continue
                val partFolded = parts.map(SoundKey::fold).filter(String::isNotEmpty)
                if (partFolded.isEmpty()) continue
                if (partFolded.size > 1) exactTokenLists += partFolded
                val partCodes = partFolded.map { SoundKey.encode(it, language) }
                val isDigit = BooleanArray(partFolded.size) { partFolded[it].all { ch -> ch in '0'..'9' } }
                val hasDigit = isDigit.any { it }
                val wholeCode = SoundKey.encode(foldedWhole, language)
                val capitalized = trimmed[0].isUpperCase()
                val isCommonSingle = partFolded.size == 1 && isCommonTerm(partFolded[0], capitalized, language, frequency)

                val term = Term(
                    spelling = trimmed,
                    foldedWhole = foldedWhole,
                    wholeCode = wholeCode,
                    tokens = partFolded,
                    tokenCodes = partCodes,
                    tokenIsDigit = isDigit,
                    hasDigit = hasDigit,
                    lengthOkSingle = partFolded.size == 1 && !hasDigit && foldedWhole.length >= 4 && !isCommonSingle,
                    lengthOkCompound = partFolded.size == 1 && !hasDigit && foldedWhole.length >= 5 && !isCommonSingle,
                    isCommonSingle = isCommonSingle,
                )

                if (term.lengthOkSingle) {
                    singleByCoarse.getOrPut(wholeCode.coarse) { ArrayList() } += term
                    singleByFirstLen.getOrPut(bucketKey(wholeCode.firstClass, wholeCode.coarse.length)) { ArrayList() } += term
                }
                if (term.lengthOkCompound) {
                    compoundByCoarse.getOrPut(wholeCode.coarse) { ArrayList() } += term
                    compoundByFirstLen.getOrPut(bucketKey(wholeCode.firstClass, wholeCode.coarse.length)) { ArrayList() } += term
                }
                if (partFolded.size in 2..MAX_WINDOW) {
                    val byAnchor = multiBySize.getOrPut(partFolded.size) { HashMap() }
                    val added = HashSet<String>()
                    for (k in partFolded.indices) {
                        val key = if (isDigit[k]) "#${partFolded[k]}" else partCodes[k].coarse
                        if (key.isNotEmpty() && added.add(key)) {
                            byAnchor.getOrPut(key) { ArrayList() } += term
                        }
                    }
                }
            }
        }

        private fun bucketKey(first: Char, len: Int): Int = (first.code shl 8) or len
    }

    private class CacheEntry(val language: String, val terms: List<String>, val frequency: WordFrequency?, val index: CompiledIndex)

    private val cacheLock = Any()
    private val cache = ArrayDeque<CacheEntry>(4)

    /** Applies conservative sound-alike matching against [terms] for [language] ("en", "fr", ...).
     * When [frequency] is omitted, uses [frequencyProvider] if set, otherwise [SpokenText.commonWord]. */
    fun apply(
        terms: List<String>,
        text: String,
        language: String,
        frequency: WordFrequency? = frequencyProvider?.invoke(language),
    ): String {
        if (terms.isEmpty() || text.isEmpty()) return text
        val lang = language.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        // Skip languages we don't have sound rules for to avoid unintended rewrites.
        if (lang != "en" && lang != "fr") return text
        val index = getOrBuildIndex(terms, lang, frequency)
        return apply(index, text)
    }

    /** Applies a pre-compiled [CompiledIndex] (useful for benchmarking or repeated calls). */
    fun apply(index: CompiledIndex, text: String): String {
        if (text.isEmpty() || index.exactFolded.isEmpty()) return text
        val tokens = tokenize(text, index.language)
        if (tokens.isEmpty()) return text

        val out = StringBuilder(text.length)
        var copied = 0
        var i = 0
        while (i < tokens.size) {
            val match = bestMatch(index, tokens, text, i)
            if (match == null) {
                i++
                continue
            }
            val last = i + match.count - 1
            out.append(text, copied, tokens[i].start)
                .append(match.term.spelling)
                .append(match.possessive ?: "")
            copied = tokens[last].end
            i = last + 1
        }
        return if (copied == 0) text else out.append(text, copied, text.length).toString()
    }

    /** Pre-compiles [terms] for [language] and [frequency]. */
    fun compile(terms: List<String>, language: String, frequency: WordFrequency? = null): CompiledIndex {
        val lang = language.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        return CompiledIndex(lang, frequency, terms)
    }

    private fun getOrBuildIndex(terms: List<String>, language: String, frequency: WordFrequency?): CompiledIndex {
        synchronized(cacheLock) {
            for (entry in cache) {
                if (entry.language == language && entry.frequency === frequency && entry.terms == terms) {
                    return entry.index
                }
            }
            val built = CompiledIndex(language, frequency, terms)
            if (cache.size >= 4) cache.removeFirst()
            cache.addLast(CacheEntry(language, terms.toList(), frequency, built))
            return built
        }
    }

    private class Match(val count: Int, val term: Term, val score: Double, val possessive: String?)

    private fun bestMatch(index: CompiledIndex, tokens: List<Token>, text: String, i: Int): Match? {
        val maxCount = minOf(MAX_WINDOW, tokens.size - i)
        var best: Match? = null
        for (count in maxCount downTo 1) {
            if (!spanJoinable(tokens, text, i, count)) continue
            if (!spanBounded(tokens, text, i, count)) continue
            // An elided article never takes part in a match; the word after it stands alone.
            if ((i until i + count).any { tokens[it].isElision }) continue
            val end = i + count
            var p = i - 1
            while (p >= 0 && tokens[p].isElision) p--
            val prev = tokens.getOrNull(p)?.takeIf { sameClause(it, tokens[i], text) }
            var q = end
            while (q < tokens.size && tokens[q].isElision) q++
            val next = tokens.getOrNull(q)?.takeIf { sameClause(tokens[end - 1], it, text) }
            val possessive = tokens[end - 1].possessive

            val spanFolded = buildString {
                for (k in i until end) append(tokens[k].folded)
            }
            // Skip spans that VocabularySpelling already matched verbatim.
            if (count == 1 && spanFolded in index.exactFolded) continue
            if (count > 1 && tokens.subList(i, end).map { it.folded } in index.exactTokenLists) continue

            val candidate = when (count) {
                1 -> matchSingle(index, tokens[i], prev, next)
                else -> matchMulti(index, tokens, i, count, prev, next, spanFolded)
            } ?: continue
            val current = Match(count, candidate.first, candidate.second, possessive)
            // Prefer the tighter phonetic score; break near-ties in favor of the longer span.
            if (best == null || current.score < best.score - 0.04) {
                best = current
            }
        }
        return best
    }

    // ---- Single-word term <- Single-word token ----

    private fun matchSingle(index: CompiledIndex, token: Token, prev: Token?, next: Token?): Pair<Term, Double>? {
        if (token.isDigit || token.folded.length < 3 || index.singleByCoarse.isEmpty()) return null
        // Without a language model there is no way to tell a misheard name from a real word that
        // happens to sound like one ("mark" -> "Marc", "devient" -> "Devin", "gueule" -> "Gaëlle"),
        // so a single word is rewritten only when frequencies can prove it unknown or really rare.
        val frequency = index.frequency ?: return null
        // Never overwrite a common word of the language with a single-word term.
        if (shouldProtectSingleWord(token.lower, prev?.lower, next?.lower, index.language, frequency)) return null
        // Never overwrite a word that already exactly matches another vocabulary term.
        if (token.folded in index.exactFolded) return null

        val code = token.code
        val candidates = LinkedHashSet<Term>()
        index.singleByCoarse[code.coarse]?.let(candidates::addAll)
        if (code.coarse.length >= 4) {
            for (len in (code.coarse.length - 1)..(code.coarse.length + 1)) {
                if (len < 3) continue
                val key = (code.firstClass.code shl 8) or len
                index.singleByFirstLen[key]?.let(candidates::addAll)
            }
        }
        if (candidates.isEmpty()) return null

        val known = isKnownWord(token.lower, index.language, frequency)
        val unigram = frequency.unigramCost(token.lower)

        var bestTerm: Term? = null
        var bestScore = Double.MAX_VALUE
        var tied = false
        for (term in candidates) {
            val score = scoreSingle(term, token, known, unigram, prev?.lower, next?.lower, frequency) ?: continue
            if (score < bestScore - TIE_EPSILON) {
                bestTerm = term
                bestScore = score
                tied = false
            } else if (kotlin.math.abs(score - bestScore) <= TIE_EPSILON && bestTerm != null && bestTerm.spelling != term.spelling) {
                tied = true
            }
        }
        return if (bestTerm != null && !tied) bestTerm to bestScore else null
    }

    private fun scoreSingle(
        term: Term,
        token: Token,
        known: Boolean,
        unigram: Double?,
        prev: String?,
        next: String?,
        frequency: WordFrequency,
    ): Double? {
        val tc = term.wholeCode
        val wc = token.code
        if (!SoundKey.compatibleStart(tc, wc)) return null

        val maxLen = maxOf(term.foldedWhole.length, token.folded.length)
        val minLen = minOf(term.foldedWhole.length, token.folded.length)
        val coarseDist = SoundKey.editDistance(tc.coarse, wc.coarse)
        val maxCoarseDist = if (maxOf(tc.coarse.length, wc.coarse.length) >= 5) 1 else 0
        if (coarseDist > maxCoarseDist) return null

        val fineLen = maxOf(tc.fine.length, wc.fine.length)
        if (fineLen == 0) return null
        val fineRatio = SoundKey.fineDistance(tc.fine, wc.fine) / fineLen.toDouble()

        val lenRatio = minLen.toDouble() / maxLen.toDouble()
        val minLenRatio = if (coarseDist == 0 && fineRatio <= 0.12) 0.48 else 0.60
        if (lenRatio < minLenRatio) return null
        val maxLenDiff = if (coarseDist == 0 && fineRatio <= 0.12) 4 else if (maxLen >= 8) 4 else 3
        if (maxLen - minLen > maxLenDiff) return null

        val maxFine = when {
            known -> NEARLY_IDENTICAL_FINE_RATIO
            coarseDist == 0 -> MAX_SINGLE_FINE_RATIO
            else -> 0.24
        }
        if (fineRatio > maxFine) return null

        // A real dictionary word (inflected forms and plurals included) needs much stronger
        // evidence than an unknown spelling: it is replaced only when it is really rare, the
        // sound is nearly identical, and no neighbour attests it in this sentence.
        if (known) {
            if (unigram == null || unigram < REALLY_RARE_UNIGRAM_COST) return null
            if (prev != null && frequency.hasPair(prev, token.lower)) return null
            if (next != null && frequency.hasPair(token.lower, next)) return null
        }

        // Guard against wildly different letter sequences sharing a short skeleton.
        val foldedRatio = SoundKey.editDistance(term.foldedWhole, token.folded).toDouble() / maxLen.toDouble()
        if (foldedRatio > MAX_SINGLE_FOLDED_RATIO && fineRatio > 0.12) return null

        return fineRatio + coarseDist * 0.15
    }

    // ---- Multi-word window <- Multi-word term OR Compound single-word term ----

    private fun matchMulti(
        index: CompiledIndex,
        tokens: List<Token>,
        i: Int,
        count: Int,
        prev: Token?,
        next: Token?,
        spanFolded: String,
    ): Pair<Term, Double>? {
        var bestTerm: Term? = null
        var bestScore = Double.MAX_VALUE
        var tied = false

        fun consider(term: Term, score: Double) {
            if (score < bestScore - TIE_EPSILON) {
                bestTerm = term
                bestScore = score
                tied = false
            } else if (kotlin.math.abs(score - bestScore) <= TIE_EPSILON && bestTerm != null && bestTerm.spelling != term.spelling) {
                tied = true
            }
        }

        // 1) Multi-word term of the exact same token count (e.g. "rake 2" / "rig to" -> "rig 2", "san malo" -> "Saint-Malo").
        index.multiBySize[count]?.let { byAnchor ->
            val candidates = LinkedHashSet<Term>()
            for (k in i until i + count) {
                val tok = tokens[k]
                if (tok.isDigit) {
                    byAnchor["#${tok.folded}"]?.let(candidates::addAll)
                } else {
                    SoundKey.spokenDigit(tok.folded, index.language)?.let { sd ->
                        byAnchor["#${sd.digit}"]?.let(candidates::addAll)
                    }
                    byAnchor[tok.code.coarse]?.let(candidates::addAll)
                }
            }
            for (term in candidates) {
                scoreMultiTerm(term, tokens, i, prev, next, index.language, index.frequency)?.let { consider(term, it) }
            }
        }

        // 2) Compound / single-word term split across multiple words (e.g. "cooper netties" -> "Kubernetes").
        if (index.compoundByCoarse.isNotEmpty() && !spanIsOrdinaryPhrase(tokens, i, count, index.language, index.frequency)) {
            val joinedCode = SoundKey.encode(spanFolded, index.language)
            val candidates = LinkedHashSet<Term>()
            index.compoundByCoarse[joinedCode.coarse]?.let(candidates::addAll)
            if (joinedCode.coarse.length >= 4) {
                for (len in (joinedCode.coarse.length - 1)..(joinedCode.coarse.length + 1)) {
                    if (len < 3) continue
                    val key = (joinedCode.firstClass.code shl 8) or len
                    index.compoundByFirstLen[key]?.let(candidates::addAll)
                }
            }
            for (term in candidates) {
                scoreCompound(term, tokens, i, count, spanFolded, joinedCode, index.language, index.frequency)?.let {
                    consider(term, it)
                }
            }
        }

        return if (bestTerm != null && !tied) bestTerm to bestScore else null
    }

    private fun scoreMultiTerm(
        term: Term,
        tokens: List<Token>,
        start: Int,
        prev: Token?,
        next: Token?,
        language: String,
        frequency: WordFrequency?,
    ): Double? {
        val n = term.tokens.size
        var exactMatches = 0
        var digitExact = 0
        var digitSpoken = 0
        var digitAmbiguous = 0
        var wordChanges = 0
        var totalCost = 0.0

        for (k in 0 until n) {
            val tok = tokens[start + k]
            val tFolded = term.tokens[k]
            val tCode = term.tokenCodes[k]
            val leftTok = if (k > 0) tokens[start + k - 1] else prev
            val rightTok = if (k + 1 < n) tokens[start + k + 1] else next

            if (term.tokenIsDigit[k]) {
                if (tok.folded == tFolded) {
                    digitExact++
                    exactMatches++
                    continue
                }
                val sd = SoundKey.spokenDigit(tok.folded, language) ?: return null
                if (sd.digit != tFolded) return null
                if (sd.ambiguous) {
                    // Ambiguous homophones ("to", "for", "won", "ate") must not break a natural phrase.
                    if (isNaturalAmbiguousPhrase(tok.lower, leftTok?.lower, rightTok?.lower, tFolded, language, frequency)) {
                        return null
                    }
                    digitAmbiguous++
                    totalCost += 0.16
                } else {
                    digitSpoken++
                    totalCost += 0.06
                }
                continue
            }

            // Never turn a different digit into a word.
            if (tok.isDigit) return null

            if (tok.folded == tFolded) {
                exactMatches++
                continue
            }

            // Phonetic word match inside a multi-word term.
            val wCode = tok.code
            if (!SoundKey.compatibleStart(tCode, wCode)) return null
            val maxLen = maxOf(tFolded.length, tok.folded.length)
            val minLen = minOf(tFolded.length, tok.folded.length)
            if (maxLen < 2 || minLen.toDouble() / maxLen.toDouble() < 0.50) return null

            val coarseDist = SoundKey.editDistance(tCode.coarse, wCode.coarse)
            val hasDigitAnchor = term.hasDigit && (digitExact > 0 || (k + 1 < n && term.tokenIsDigit[k + 1] &&
                (tokens[start + k + 1].folded == term.tokens[k + 1] ||
                    SoundKey.spokenDigit(tokens[start + k + 1].folded, language)?.digit == term.tokens[k + 1])))
            val maxCoarse = when {
                hasDigitAnchor && maxOf(tCode.coarse.length, wCode.coarse.length) >= 4 -> 1
                !hasDigitAnchor && maxOf(tCode.coarse.length, wCode.coarse.length) >= 5 -> 1
                else -> 0
            }
            if (coarseDist > maxCoarse) return null

            val fineLen = maxOf(tCode.fine.length, wCode.fine.length)
            if (fineLen == 0) return null
            val fineRatio = SoundKey.fineDistance(tCode.fine, wCode.fine) / fineLen.toDouble()
            val maxFine = if (hasDigitAnchor) MAX_ANCHORED_WORD_FINE_RATIO else MAX_MULTI_FINE_RATIO
            if (fineRatio > maxFine) return null

            // Protect common words that fit their sentence strongly with a neighbour (e.g. "go back 2 minutes").
            val hasRareExactNeighbor = !hasDigitAnchor && (0 until n).any { m ->
                m != k && tokens[start + m].folded == term.tokens[m] &&
                    !isCommonWord(tokens[start + m].lower, language, frequency)
            }
            if (!hasDigitAnchor && !hasRareExactNeighbor) {
                if (shouldProtectSingleWord(tok.lower, leftTok?.lower, rightTok?.lower, language, frequency)) return null
            } else {
                // Even with an anchor, don't rewrite an ultra-common word that forms a strong bigram with `prev`.
                if (isStronglyAnchoredInSentence(tok.lower, leftTok?.lower, language, frequency)) return null
            }

            wordChanges++
            totalCost += fineRatio + coarseDist * 0.12
        }

        // Everything already matched exactly (handled by VocabularySpelling).
        if (wordChanges == 0 && digitSpoken == 0 && digitAmbiguous == 0) return null

        // Number terms ("Poste 2", "rig 2"): when a following word continues the clause, the
        // number may have been heard as an ordinary word ("possède deux radios", "past to
        // reproach") instead of a label, so every changed word must be the term's own word or an
        // unknown/rare one. Without a language model a number heard as a word mid-clause never
        // anchors a rename at all, and a changed word must at least not be a function word.
        if (term.hasDigit && wordChanges > 0 && next != null) {
            val heardAsWord = digitSpoken > 0 || digitAmbiguous > 0
            for (k in 0 until n) {
                val tok = tokens[start + k]
                if (term.tokenIsDigit[k] || tok.folded == term.tokens[k]) continue
                if (frequency == null) {
                    if (heardAsWord) return null
                    if (SpokenText.commonWord(tok.lower, language)) return null
                } else {
                    val uni = frequency.unigramCost(tok.lower)
                    val unknownOrRare = !isKnownWord(tok.lower, language, frequency) ||
                        (uni != null && uni >= COMMON_UNIGRAM_COST)
                    if (!unknownOrRare) return null
                }
            }
        }

        // Must have at least one strong anchor (exact word or exact/unambiguous digit).
        if (exactMatches == 0 && digitSpoken == 0) {
            // Allow "rake to" -> "rig 2" only when the non-digit word is a very tight phonetic match to a rare term word.
            if (term.hasDigit && digitAmbiguous > 0 && wordChanges > 0) {
                val avgCost = totalCost / n.toDouble()
                if (avgCost > 0.25) return null
                // Check that the ambiguous number isn't standing in a normal phrase after the term's word.
                if (frequency != null) {
                    val lastIdx = start + n - 1
                    if (term.tokenIsDigit[n - 1] && frequency.hasPair(term.tokens[n - 2], tokens[lastIdx].lower)) return null
                }
            } else if (wordChanges == n && term.hasDigit) {
                return null
            }
        }
        return totalCost / n.toDouble()
    }

    private fun scoreCompound(
        term: Term,
        tokens: List<Token>,
        start: Int,
        count: Int,
        spanFolded: String,
        joinedCode: SoundKey.Code,
        language: String,
        frequency: WordFrequency?,
    ): Double? {
        // Never absorb leading or trailing function words ("the traffic" must not become "Traefik").
        if (SpokenText.commonWord(tokens[start].lower, language) ||
            SpokenText.commonWord(tokens[start + count - 1].lower, language)) return null
        // Avoid gluing spans that contain digits or unexpected single-letter words ("a", "I").
        // Allow a trailing single letter only when the term itself ends with that exact letter (e.g. "engine x" -> "Nginx").
        for (k in start until start + count) {
            if (tokens[k].isDigit) return null
            if (tokens[k].folded.length < 2) {
                val matchesTrailingLetter = k == start + count - 1 && term.foldedWhole.length >= 4 &&
                    tokens[k].folded == term.foldedWhole.takeLast(1)
                if (!matchesTrailingLetter) return null
            }
        }
        val tc = term.wholeCode
        if (!SoundKey.compatibleStart(tc, joinedCode)) return null

        val maxLen = maxOf(term.foldedWhole.length, spanFolded.length)
        val minLen = minOf(term.foldedWhole.length, spanFolded.length)
        if (minLen.toDouble() / maxLen.toDouble() < 0.65) return null

        val coarseDist = SoundKey.editDistance(tc.coarse, joinedCode.coarse)
        val maxCoarse = if (maxOf(tc.coarse.length, joinedCode.coarse.length) >= 6) 1 else 0
        if (coarseDist > maxCoarse) return null

        val fineLen = maxOf(tc.fine.length, joinedCode.fine.length)
        if (fineLen == 0) return null
        val fineRatio = SoundKey.fineDistance(tc.fine, joinedCode.fine) / fineLen.toDouble()
        // Without a language model the ceiling is much tighter: a span of ordinary words must
        // not merge into one name on a loose sound ("the same thing" -> "Syncthing").
        if (fineRatio > if (frequency == null) FALLBACK_COMPOUND_FINE_RATIO else MAX_COMPOUND_FINE_RATIO) return null
        // A span ending with a single-letter token must match very closely.
        if (tokens[start + count - 1].folded.length == 1 && fineRatio > 0.18) return null

        // Require at least one uncommon/unknown word in the span OR no strong internal bigram.
        val allKnown = (start until start + count).all { isKnownWord(tokens[it].lower, language, frequency) }
        if (allKnown) {
            val allCommon = (start until start + count).all { k ->
                val u = frequency?.unigramCost(tokens[k].lower)
                (u != null && u < COMMON_UNIGRAM_COST) || SpokenText.commonWord(tokens[k].lower, language)
            }
            val hasInternalBigram = frequency != null && (start until start + count - 1).any { k ->
                frequency.hasPair(tokens[k].lower, tokens[k + 1].lower)
            }
            if (allCommon && hasInternalBigram) return null
            if (frequency == null && allCommon) return null
            // Several ordinary words in a row never become one name: a span of known, common,
            // full-length words needs a nearly identical sound, not just a close one.
            val allFullLength = (start until start + count).all { tokens[it].folded.length >= 2 }
            if (allCommon && allFullLength && fineRatio > ORDINARY_SPAN_FINE_RATIO) return null
        }

        // Guard very short multi-word spans where both words are ordinary and unrelated to the term.
        val foldedRatio = SoundKey.editDistance(term.foldedWhole, spanFolded).toDouble() / maxLen.toDouble()
        if (foldedRatio > 0.55 && fineRatio > 0.15) return null

        return fineRatio + coarseDist * 0.14
    }

    // ---- Frequency & neighbour guards ----

    private fun isCommonTerm(folded: String, capitalized: Boolean, language: String, frequency: WordFrequency?): Boolean {
        if (SpokenText.commonWord(folded, language)) return true
        val cost = frequency?.unigramCost(folded) ?: return false
        // A user who explicitly capitalized a proper noun (e.g. "Bordeaux", "Toulouse", "Claude")
        // wants to match mishearings of it; written common words are still protected at match time.
        return if (capitalized) cost < ULTRA_COMMON_TERM_COST else cost < COMMON_UNIGRAM_COST
    }

    private fun isCommonWord(folded: String, language: String, frequency: WordFrequency?): Boolean {
        if (SpokenText.commonWord(folded, language)) return true
        val cost = frequency?.unigramCost(folded) ?: return false
        return cost < COMMON_UNIGRAM_COST
    }

    private fun isKnownWord(lower: String, language: String, frequency: WordFrequency?): Boolean {
        if (SpokenText.commonWord(lower, language)) return true
        return frequency?.isKnown(lower) ?: false
    }

    private fun shouldProtectSingleWord(
        lower: String,
        prev: String?,
        next: String?,
        language: String,
        frequency: WordFrequency?,
    ): Boolean {
        if (SpokenText.commonWord(lower, language)) return true
        if (frequency == null) return false
        val uni = frequency.unigramCost(lower)
        if (uni != null && uni < COMMON_UNIGRAM_COST) return true
        // Even a less common word stays if a neighbour forms a strong bigram with it.
        if (prev != null) {
            val pc = frequency.pairCost(prev, lower)
            if (pc != null && pc < STRONG_BIGRAM_COST) return true
        }
        if (next != null) {
            val nc = frequency.pairCost(lower, next)
            if (nc != null && nc < STRONG_BIGRAM_COST) return true
        }
        return false
    }

    private fun isStronglyAnchoredInSentence(
        lower: String,
        prev: String?,
        language: String,
        frequency: WordFrequency?,
    ): Boolean {
        if (SpokenText.commonWord(lower, language)) return true
        if (frequency == null) return false
        val uni = frequency.unigramCost(lower) ?: return false
        if (uni >= VERY_COMMON_UNIGRAM_COST) return false
        if (prev != null) {
            val pc = frequency.pairCost(prev, lower)
            if (pc != null && pc < STRONG_BIGRAM_COST) return true
        }
        return false
    }

    private fun spanIsOrdinaryPhrase(
        tokens: List<Token>,
        start: Int,
        count: Int,
        language: String,
        frequency: WordFrequency?,
    ): Boolean {
        val end = start + count
        if (frequency == null) {
            return (start until end).all { SpokenText.commonWord(tokens[it].lower, language) }
        }
        var allVeryCommon = true
        for (k in start until end) {
            val w = tokens[k].lower
            val uni = frequency.unigramCost(w)
            if (!SpokenText.commonWord(w, language) && (uni == null || uni >= VERY_COMMON_UNIGRAM_COST)) {
                allVeryCommon = false
                break
            }
        }
        if (!allVeryCommon) return false
        return (start until end - 1).all { frequency.hasPair(tokens[it].lower, tokens[it + 1].lower) }
    }

    private fun isNaturalAmbiguousPhrase(
        homophone: String,
        prev: String?,
        next: String?,
        digit: String,
        language: String,
        frequency: WordFrequency?,
    ): Boolean {
        // Guard "plan for tomorrow", "wait for me", "time to go", "room to rent".
        if (frequency != null) {
            if (prev != null) {
                val pc = frequency.pairCost(prev, homophone)
                if (pc != null && pc < STRONG_BIGRAM_COST) return true
            }
            if (prev != null && next != null &&
                frequency.hasPair(prev, homophone) && frequency.hasPair(homophone, next)) {
                return true
            }
            // "rig to go" / "rig to see" where "to" strongly heads an infinitive verb.
            if (language == "en" && homophone == "to" && next != null) {
                val nc = frequency.pairCost("to", next)
                if (nc != null && nc < 5.5) return true
            }
            if (language == "en" && homophone == "for" && next != null) {
                val nc = frequency.pairCost("for", next)
                if (nc != null && nc < 6.0) return true
            }
            return false
        }
        // Fallback without TypingModel: only allow ambiguous homophones when NOT followed by a common
        // function/object word ("for the", "for me", "to go", "to the", "won the").
        if (next != null && digit in setOf("1", "2", "4") && SpokenText.commonWord(next, language)) return true
        if (language == "en" && homophone == "for" && next != null && next in FALLBACK_FOR_FOLLOWERS) return true
        return false
    }

    private val FALLBACK_FOR_FOLLOWERS = setOf(
        "tomorrow", "today", "tonight", "dinner", "lunch", "breakfast", "work", "home",
        "school", "free", "sure", "now", "later", "ever", "good", "real",
    )

    // ---- Tokenization & boundaries ----

    private fun splitTermTokens(term: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (c in term) {
            if (c.isLetterOrDigit() || c == '\'' || c == '’') {
                sb.append(c)
            } else if (sb.isNotEmpty()) {
                out += sb.toString()
                sb.setLength(0)
            }
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    private fun tokenize(text: String, language: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < text.length) {
            if (!isTokenChar(text[i])) { i++; continue }
            val start = i
            while (i < text.length && isTokenChar(text[i])) i++
            var s = start
            var e = i
            while (s < e && text[s] in QUOTES) s++
            while (e > s && text[e - 1] in QUOTES) e--
            if (s >= e) continue
            // French elision (l'honneur, d'accord, qu'il, lorsqu'un ...): the word is looked at
            // without its article, which stays untouched and never takes part in a match.
            if (language == "fr") {
                var apos = -1
                for (p in s until e) {
                    if (text[p] == '\'' || text[p] == '’') { apos = p; break }
                }
                if (apos > s) {
                    val article = SoundKey.fold(text.substring(s, apos))
                    if (article in ELISION_ARTICLES) {
                        out += Token(s, apos + 1, text.substring(s, apos + 1),
                            text.substring(s, apos).lowercase(Locale.ROOT) + "'", article, null,
                            SoundKey.encode(article, language), isElision = true)
                        s = apos + 1
                        if (s >= e) continue
                    }
                }
            }
            val raw = text.substring(s, e)
            val suffix = listOf("'s", "’s").firstOrNull { raw.endsWith(it) && raw.length > 2 }
            val stem = if (suffix != null) raw.dropLast(suffix.length) else raw
            val lower = stem.lowercase(Locale.ROOT).replace('’', '\'')
            val folded = SoundKey.fold(stem)
            if (folded.isEmpty()) continue
            out += Token(s, e, raw, lower, folded, suffix, SoundKey.encode(folded, language))
        }
        return out
    }

    private fun isTokenChar(c: Char): Boolean {
        if (c.isLetterOrDigit() || c == '\'' || c == '’') return true
        val type = Character.getType(c)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    private fun spanJoinable(tokens: List<Token>, text: String, start: Int, count: Int): Boolean {
        for (k in start + 1 until start + count) {
            val gap = text.substring(tokens[k - 1].end, tokens[k].start)
            if (gap.isEmpty()) return false
            if (gap != "-" && !gap.all { it == ' ' || it == '\t' }) return false
        }
        return true
    }

    private fun sameClause(a: Token, b: Token, text: String): Boolean {
        val gap = text.substring(a.end, b.start)
        return gap.none { it == '.' || it == ',' || it == ';' || it == ':' || it == '!' || it == '?' || it == '\n' }
    }

    private fun spanBounded(tokens: List<Token>, text: String, start: Int, count: Int): Boolean {
        val s = tokens[start].start
        val e = tokens[start + count - 1].end
        if (s > 0 && (text[s - 1] in JOINERS || text[s - 1] == '.')) {
            // Allow leading sentence period? No, sentence period always has whitespace before next word.
            if (text[s - 1] in JOINERS) return false
            if (s > 1 && text[s - 2].isLetterOrDigit()) return false
        }
        if (e < text.length) {
            val next = text[e]
            if (next in JOINERS) return false
            if (next == '.' && e + 1 < text.length && text[e + 1].isLetterOrDigit()) return false
        }
        return true
    }
}
