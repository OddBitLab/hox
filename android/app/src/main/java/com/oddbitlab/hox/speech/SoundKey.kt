package com.oddbitlab.hox.speech

import java.text.Normalizer
import java.util.Locale

/** Lightweight English and French sound key for matching misheard words and names against a user's
 * vocabulary. Pure Kotlin, no dictionary, no model.
 *
 * Each word yields two keys:
 * - [coarse]: consonant skeleton (vowels and silent letters removed, voiced/unvoiced pairs folded)
 *   for fast candidate bucketing.
 * - [fine]: consonant + coarse vowel class code, preserving voicing and vowel class for weighted
 *   [distance] scoring where voiced/unvoiced swaps and vowel shifts cost less than true consonant
 *   mismatches. */
internal object SoundKey {
    class Code(val folded: String, val fine: String, val coarse: String, val firstClass: Char)

    /** Lowercase, fold ligatures, keep French cedilla as 's', and strip combining marks. */
    fun fold(text: String): String {
        if (text.isEmpty()) return ""
        val lower = text.lowercase(Locale.ROOT)
        val expanded = StringBuilder(lower.length + 2)
        for (c in lower) {
            when (c) {
                'œ' -> expanded.append("oe")
                'æ' -> expanded.append("ae")
                'ß' -> expanded.append("ss")
                'ç' -> expanded.append('s')
                else -> expanded.append(c)
            }
        }
        val nfd = Normalizer.normalize(expanded, Normalizer.Form.NFD)
        val out = StringBuilder(nfd.length)
        for (c in nfd) {
            val type = Character.getType(c)
            if (type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()) continue
            if (c.isLetterOrDigit()) out.append(c)
        }
        return out.toString()
    }

    /** Computes the sound code for one folded or raw word in [language] ("en", "fr", or fallback). */
    fun encode(word: String, language: String): Code {
        val f = fold(word)
        if (f.isEmpty()) return Code("", "", "", '\u0000')
        val fr = language.startsWith("fr")
        val en = language.startsWith("en")
        // Already all digits: preserve verbatim so "2" never collides with "3".
        if (f.all { it in '0'..'9' }) {
            return Code(f, f, f, '#')
        }
        val s = stripTrailingSilent(f, fr)
        val fine = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val next = if (i + 1 < s.length) s[i + 1] else '\u0000'
            val next2 = if (i + 2 < s.length) s[i + 2] else '\u0000'
            val prev = if (i > 0) s[i - 1] else '\u0000'

            if (c in '0'..'9') {
                fine.append(c)
                i++
                continue
            }

            // Three-letter patterns first.
            if (c == 'e' && next == 'a' && next2 == 'u') {
                appendFine(fine, 'O'); i += 3; continue
            }
            if (c == 's' && next == 'c' && next2 == 'h') {
                appendFine(fine, 'X'); i += 3; continue
            }
            if (fr && c == 'i' && next == 'l' && next2 == 'l' && isVowel(prev)) {
                appendFine(fine, 'Y'); i += 3; continue
            }
            if (fr && c == 'a' && next == 'i' && next2 == 'l' && i + 3 == s.length) {
                appendFine(fine, 'A'); appendFine(fine, 'Y'); i += 3; continue
            }
            if (fr && c == 'e' && next == 'u' && next2 == 'i' && i + 3 < s.length) {
                appendFine(fine, 'E'); i += 3; continue
            }

            // Word-initial silent consonant digraphs (EN).
            if (en && i == 0 && ((c == 'k' && next == 'n') || (c == 'g' && next == 'n') || (c == 'p' && next == 'n'))) {
                appendFine(fine, 'N'); i += 2; continue
            }
            if (en && i == 0 && c == 'w' && next == 'r') {
                appendFine(fine, 'R'); i += 2; continue
            }
            if (en && i == 0 && c == 'p' && next == 's') {
                appendFine(fine, 'S'); i += 2; continue
            }

            // Two-letter consonant digraphs.
            if (c == 'p' && next == 'h') {
                appendFine(fine, 'F'); i += 2; continue
            }
            if (c == 's' && next == 'h') {
                appendFine(fine, 'X'); i += 2; continue
            }
            if (c == 'c' && next == 'h') {
                val hard = next2 == 'l' || next2 == 'r' || next2 == 'n'
                appendFine(fine, when {
                    hard -> 'K'
                    fr -> 'X' // French "ch" is /ʃ/
                    else -> 'X'
                })
                i += 2; continue
            }
            if (c == 't' && next == 'h') {
                appendFine(fine, 'T'); i += 2; continue
            }
            if (c == 'w' && next == 'h') {
                appendFine(fine, 'W'); i += 2; continue
            }
            if (c == 'c' && next == 'k') {
                appendFine(fine, 'K'); i += 2; continue
            }
            if (c == 'q' && next == 'u') {
                appendFine(fine, 'K'); i += 2; continue
            }
            if (c == 'g' && next == 'u' && (next2 == 'e' || next2 == 'i' || next2 == 'y')) {
                appendFine(fine, 'G'); i += 2; continue
            }
            if (c == 'g' && next == 'n' && fr) {
                appendFine(fine, 'N'); appendFine(fine, 'Y'); i += 2; continue
            }
            if (c == 'd' && next == 'g' && (next2 == 'e' || next2 == 'i' || next2 == 'y')) {
                appendFine(fine, 'J'); i += 2; continue
            }
            if (c == 's' && next == 's') {
                appendFine(fine, 'S'); i += 2; continue
            }
            if (c == 'c' && next == 'c') {
                appendFine(fine, 'K')
                if (next2 == 'e' || next2 == 'i' || next2 == 'y') appendFine(fine, 'S')
                i += 2; continue
            }
            if (fr && c == 't' && next == 'i' && next2 == 'o') {
                if (prev != 's' && i > 0) {
                    appendFine(fine, 'S'); appendFine(fine, 'I'); i += 2; continue
                }
            }
            if (en && c == 't' && next == 'i' && next2 == 'o') {
                appendFine(fine, 'X'); i += 2; continue
            }

            // Two-letter vowel digraphs.
            if (c == 'o' && next == 'u') {
                appendFine(fine, 'U'); i += 2; continue
            }
            if (c == 'o' && next == 'o') {
                appendFine(fine, 'U'); i += 2; continue
            }
            if (c == 'a' && next == 'u') {
                appendFine(fine, 'O'); i += 2; continue
            }
            if (c == 'o' && next == 'i') {
                appendFine(fine, 'W'); appendFine(fine, 'A'); i += 2; continue
            }
            if (c == 'o' && next == 'a') {
                if (fr) { appendFine(fine, 'W'); appendFine(fine, 'A') } else appendFine(fine, 'O')
                i += 2; continue
            }
            if (c == 'e' && next == 'e') {
                appendFine(fine, 'I'); i += 2; continue
            }
            if (c == 'e' && next == 'a') {
                appendFine(fine, 'I'); i += 2; continue
            }
            if (c == 'i' && next == 'e') {
                appendFine(fine, 'I'); i += 2; continue
            }
            if (c == 'e' && next == 'i') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'a' && next == 'i') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'a' && next == 'y') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'e' && next == 'y') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'e' && next == 'u') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'o' && next == 'e') {
                appendFine(fine, 'E'); i += 2; continue
            }
            if (c == 'a' && next == 'e') {
                appendFine(fine, 'E'); i += 2; continue
            }

            // Single letters.
            when (c) {
                'a' -> appendFine(fine, 'A')
                'e' -> appendFine(fine, 'E')
                'i', 'y' -> appendFine(fine, 'I')
                'o' -> appendFine(fine, 'O')
                'u' -> appendFine(fine, 'U')
                'b' -> appendFine(fine, 'B')
                'p' -> appendFine(fine, 'P')
                'd' -> appendFine(fine, 'D')
                't' -> appendFine(fine, 'T')
                'f' -> appendFine(fine, 'F')
                'v' -> appendFine(fine, 'V')
                'g' -> appendFine(fine, if (next == 'e' || next == 'i' || next == 'y') 'J' else 'G')
                'j' -> appendFine(fine, 'J')
                'c' -> appendFine(fine, if (next == 'e' || next == 'i' || next == 'y') 'S' else 'K')
                'k', 'q' -> appendFine(fine, 'K')
                'l' -> appendFine(fine, 'L')
                'm' -> appendFine(fine, 'M')
                'n' -> appendFine(fine, 'N')
                'r' -> appendFine(fine, 'R')
                's' -> appendFine(fine, if (isVowel(prev) && isVowel(next)) 'Z' else 'S')
                'z' -> appendFine(fine, 'Z')
                'w' -> appendFine(fine, 'W')
                'x' -> {
                    appendFine(fine, 'K')
                    appendFine(fine, 'S')
                }
                'h' -> {} // silent
            }
            i++
        }

        val fineStr = fine.toString()
        val coarse = buildCoarse(fineStr)
        val first = fineStr.firstOrNull { !isFineVowel(it) }?.let(::coarseClass)
            ?: fineStr.firstOrNull()?.let { 'V' } ?: '\u0000'
        return Code(f, fineStr, coarse, first)
    }

    /** Strips silent word-final endings common in EN and FR without altering short words. */
    private fun stripTrailingSilent(f: String, fr: Boolean): String {
        if (f.length <= 3) return f
        if (fr) {
            for (suffix in FR_SILENT_O_SUFFIXES) {
                if (f.length > suffix.length + 1 && f.endsWith(suffix)) {
                    return f.dropLast(suffix.length) + "o"
                }
            }
            if (f.length >= 5 && f.endsWith("es")) return f.dropLast(2)
            if (f.length >= 4 && (f.endsWith("e") || f.endsWith("t") || f.endsWith("d") || f.endsWith("p") || f.endsWith("x"))) {
                return f.dropLast(1)
            }
            // Final 's' after a consonant or vowel in FR names like Maëlys/maelys stays for EN/FR parity,
            // handled softly in fine distance if one side omits it.
            return f
        }
        // English silent final 'e' (unless "ee", "ie", "oe", "ue" handled as digraphs).
        if (f.endsWith('e') && !f.endsWith("ee") && !f.endsWith("ie") && !f.endsWith("oe") && f.length >= 4) {
            return f.dropLast(1)
        }
        return f
    }

    private val FR_SILENT_O_SUFFIXES = listOf("ault", "auld", "aut", "aud", "aux", "eaux", "eau")

    private fun appendFine(sb: StringBuilder, c: Char) {
        if (sb.isEmpty() || sb[sb.length - 1] != c) sb.append(c)
    }

    private fun buildCoarse(fine: String): String {
        val out = StringBuilder(fine.length)
        for (c in fine) {
            if (isFineVowel(c)) continue
            val cls = coarseClass(c)
            if (out.isEmpty() || out[out.length - 1] != cls) out.append(cls)
        }
        // Keep vowel-only words from turning empty.
        return if (out.isNotEmpty()) out.toString() else if (fine.isNotEmpty()) "V" else ""
    }

    /** Folding class for coarse bucketing and initial-sound checks. */
    fun coarseClass(c: Char): Char = when (c) {
        'B', 'P' -> 'P'
        'D', 'T' -> 'T'
        'G', 'K' -> 'K'
        'F', 'V' -> 'F'
        'S', 'Z' -> 'S'
        'J', 'X' -> 'X'
        'M', 'N' -> 'N'
        'W' -> 'W'
        'Y' -> 'Y'
        else -> c
    }

    /** Weighted edit distance between two [Code.fine] strings.
     * Voiced/unvoiced consonant pairs cost 0.35, vowel shifts 0.40, vowel insert/delete 0.35,
     * closely related consonants (M/N, S/X, L/Y, W/U) 0.45-0.55, other mismatches 1.0. */
    fun fineDistance(a: String, b: String): Double {
        if (a == b) return 0.0
        if (a.isEmpty()) return b.sumOf { insDelCost(it) }
        if (b.isEmpty()) return a.sumOf { insDelCost(it) }
        var prev = DoubleArray(b.length + 1)
        for (j in 1..b.length) prev[j] = prev[j - 1] + insDelCost(b[j - 1])
        for (i in 1..a.length) {
            val ca = a[i - 1]
            val curr = DoubleArray(b.length + 1)
            curr[0] = prev[0] + insDelCost(ca)
            for (j in 1..b.length) {
                val cb = b[j - 1]
                val del = prev[j] + insDelCost(ca)
                val ins = curr[j - 1] + insDelCost(cb)
                val sub = prev[j - 1] + subCost(ca, cb)
                curr[j] = minOf(del, ins, sub)
            }
            prev = curr
        }
        return prev[b.length]
    }

    /** Unweighted edit distance on two short strings (coarse skeletons or folded letters). */
    fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val curr = IntArray(b.length + 1)
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            prev = curr
        }
        return prev[b.length]
    }

    private fun insDelCost(c: Char): Double = when {
        isFineVowel(c) -> 0.35
        c == 'W' || c == 'Y' -> 0.45
        else -> 1.0
    }

    private fun subCost(a: Char, b: Char): Double {
        if (a == b) return 0.0
        val va = isFineVowel(a)
        val vb = isFineVowel(b)
        if (va && vb) return 0.40
        if (va || vb) {
            val v = if (va) a else b
            val c = if (va) b else a
            if (c == 'W' && (v == 'U' || v == 'O')) return 0.35
            if (c == 'Y' && (v == 'I' || v == 'E')) return 0.35
            return 0.90
        }
        if (pair(a, b, 'B', 'P') || pair(a, b, 'D', 'T') || pair(a, b, 'G', 'K') ||
            pair(a, b, 'F', 'V') || pair(a, b, 'S', 'Z')) return 0.35
        if (pair(a, b, 'J', 'G') || pair(a, b, 'L', 'Y') || pair(a, b, 'W', 'V')) return 0.45
        if (pair(a, b, 'M', 'N') || pair(a, b, 'S', 'X') || pair(a, b, 'J', 'X') ||
            pair(a, b, 'J', 'Z')) return 0.55
        if (pair(a, b, 'R', 'L')) return 0.75
        return 1.0
    }

    private fun pair(a: Char, b: Char, x: Char, y: Char) = (a == x && b == y) || (a == y && b == x)

    private fun isVowel(c: Char) = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y'
    private fun isFineVowel(c: Char) = c == 'A' || c == 'E' || c == 'I' || c == 'O' || c == 'U'

    /** Whether [a] and [b] begin with compatible sounds (handles silent initial 'h', voicing pairs,
     * and syllabic leading consonants like "Nginx" -> "en-jin-ex"). */
    fun compatibleStart(a: Code, b: Code): Boolean {
        if (a.fine.isEmpty() || b.fine.isEmpty()) return false
        val fa = a.fine[0]
        val fb = b.fine[0]
        if (fa == fb) return true
        if (isFineVowel(fa) && isFineVowel(fb)) return true
        if (!isFineVowel(fa) && !isFineVowel(fb) && coarseClass(fa) == coarseClass(fb)) return true
        if (pair(fa, fb, 'J', 'G') || pair(fa, fb, 'S', 'X') || pair(fa, fb, 'W', 'V')) return true
        if (isFineVowel(fa) && b.fine.length >= 2 && isSyllabicLead(b.fine[0]) && !isFineVowel(b.fine[1]) &&
            a.fine.length >= 2 && coarseClass(a.fine[1]) == coarseClass(b.fine[0])) return true
        if (isFineVowel(fb) && a.fine.length >= 2 && isSyllabicLead(a.fine[0]) && !isFineVowel(a.fine[1]) &&
            b.fine.length >= 2 && coarseClass(b.fine[1]) == coarseClass(a.fine[0])) return true
        return false
    }

    private fun isSyllabicLead(c: Char) = c == 'N' || c == 'M' || c == 'L' || c == 'R' || c == 'S' || c == 'F'

    /** Spoken number lookup result: [digit] string and whether the word is an ambiguous homophone
     * ("to", "for", "won", "ate") that needs an anchored neighbour to match a digit. */
    class SpokenDigit(val digit: String, val ambiguous: Boolean)

    fun spokenDigit(foldedWord: String, language: String): SpokenDigit? {
        val fr = language.startsWith("fr")
        if (fr) {
            return FR_NUMBERS[foldedWord]
        }
        return EN_NUMBERS[foldedWord]
    }

    private val EN_NUMBERS = mapOf(
        "zero" to SpokenDigit("0", false),
        "oh" to SpokenDigit("0", true),
        "one" to SpokenDigit("1", false),
        "won" to SpokenDigit("1", true),
        "two" to SpokenDigit("2", false),
        "too" to SpokenDigit("2", true),
        "to" to SpokenDigit("2", true),
        "three" to SpokenDigit("3", false),
        "tree" to SpokenDigit("3", true),
        "four" to SpokenDigit("4", false),
        "fore" to SpokenDigit("4", true),
        "for" to SpokenDigit("4", true),
        "five" to SpokenDigit("5", false),
        "six" to SpokenDigit("6", false),
        "seven" to SpokenDigit("7", false),
        "eight" to SpokenDigit("8", false),
        "ate" to SpokenDigit("8", true),
        "nine" to SpokenDigit("9", false),
        "ten" to SpokenDigit("10", false),
        "eleven" to SpokenDigit("11", false),
        "twelve" to SpokenDigit("12", false),
        "thirteen" to SpokenDigit("13", false),
        "fourteen" to SpokenDigit("14", false),
        "fifteen" to SpokenDigit("15", false),
        "sixteen" to SpokenDigit("16", false),
        "seventeen" to SpokenDigit("17", false),
        "eighteen" to SpokenDigit("18", false),
        "nineteen" to SpokenDigit("19", false),
        "twenty" to SpokenDigit("20", false),
    )

    // Note: French "un"/"une" and "de" are NOT mapped to digits here because they are ultra-common
    // articles/prepositions that would cause false positives ("poste de travail", "ligne un...").
    private val FR_NUMBERS = mapOf(
        "zero" to SpokenDigit("0", false),
        "deux" to SpokenDigit("2", false),
        "trois" to SpokenDigit("3", false),
        "quatre" to SpokenDigit("4", false),
        "cinq" to SpokenDigit("5", false),
        "six" to SpokenDigit("6", false),
        "sept" to SpokenDigit("7", false),
        "huit" to SpokenDigit("8", false),
        "neuf" to SpokenDigit("9", false),
        "dix" to SpokenDigit("10", false),
        "onze" to SpokenDigit("11", false),
        "douze" to SpokenDigit("12", false),
        "treize" to SpokenDigit("13", false),
        "quatorze" to SpokenDigit("14", false),
        "quinze" to SpokenDigit("15", false),
        "seize" to SpokenDigit("16", false),
        "vingt" to SpokenDigit("20", false),
    )
}
