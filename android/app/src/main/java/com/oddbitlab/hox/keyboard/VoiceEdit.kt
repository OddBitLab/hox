package com.oddbitlab.hox.keyboard

import java.text.BreakIterator
import com.oddbitlab.hox.speech.SpokenText

/** What a voice editing command did to the field. [Unavailable] says the field can't be edited (a password,
 * no connection, a text that can't be read), so the caller shows its note; [Nothing] says the command was
 * understood but there was nothing to do. */
internal enum class VoiceCommandResult { Ran, Unavailable, Nothing }

/** Pure logic for the voice editing commands, over the text before the cursor: where the last word or the
 * last sentence starts, and how to take a range out in small steps that never split a character as people
 * see it (a grapheme cluster, so emoji and accents stay whole). No editor is touched here. */
internal object VoiceEdit {
    /** One deletion step: [chars] UTF-16 units to take from before the cursor, [clusters] whole characters
     * as people see them (for the Delete key fallback, which counts characters, not units). */
    internal class Step(val chars: Int, val clusters: Int)

    /** Letters, digits, emoji and the apostrophe inside "don't" belong to a word, as [DeleteSlide] reads
     * them; a combining mark stays with its letter. */
    private fun isWordChar(text: String, end: Int): Boolean {
        val c = text.codePointBefore(end)
        return Character.isLetterOrDigit(c) || c == '_'.code || c == '\''.code || c == '’'.code ||
            Character.getType(c) == Character.OTHER_SYMBOL.toInt() ||
            Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
            Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt() ||
            Character.getType(c) == Character.ENCLOSING_MARK.toInt()
    }

    private fun previous(text: String, i: Int) =
        if (i >= 2 && Character.isLowSurrogate(text[i - 1]) && Character.isHighSurrogate(text[i - 2])) i - 2 else i - 1

    /** Where the last word of [before] (the text before the cursor) starts, or null when there is no word.
     * What a held Delete takes ([DeleteSlide.wordLengths]): the spaces and punctuation right before the
     * cursor go with the word in front of them, but never a line break. */
    fun lastWordStart(before: String): Int? {
        var i = before.length
        while (i > 0 && !isWordChar(before, i)) i = previous(before, i)
        if (i == 0) return null
        while (i > 0 && isWordChar(before, i)) i = previous(before, i)
        return i
    }

    /** Where the last sentence of [before] starts, or null when there is only whitespace. Sentence ends are
     * . ! ? … and line breaks — not the dot of an abbreviation ("M.", "Mme.", "e.g.", "Mr.", "U.S."), of a
     * decimal ("3.5") or of a link ("example.com", "https://…", an address): a mark ends a sentence only at
     * a gap (whitespace or the end), and a link's own dots sit inside its token, followed by more of it. */
    fun lastSentenceStart(before: String, language: String?): Int? {
        var end = before.length
        while (end > 0 && before[end - 1].isWhitespace()) end--
        if (end == 0) return null
        var i = end - 1
        while (i >= 0) {
            if (isSentenceBoundary(before, i, language)) {
                var content = i + 1
                while (content < end && before[content].isWhitespace()) content++
                if (content < end) {
                    // The last sentence starts after this boundary, past the separating spaces (a line
                    // break is itself the boundary, so what follows it starts right away).
                    var start = i + 1
                    while (start < end && (before[start] == ' ' || before[start] == '\t')) start++
                    return start
                }
            }
            i--
        }
        return 0
    }

    private fun gapAfter(before: String, i: Int) = i + 1 >= before.length || before[i + 1].isWhitespace()

    private fun isSentenceBoundary(before: String, i: Int, language: String?): Boolean {
        val c = before[i]
        if (c == '\n' || c == '\r') return true
        if (c == '!' || c == '?' || c == '…' || c == '。' || c == '！' || c == '？') return gapAfter(before, i)
        if (c != '.' || !gapAfter(before, i)) return false
        // Not the dot of a decimal ("3.5").
        if (i > 0 && before[i - 1].isDigit() && i + 1 < before.length && before[i + 1].isDigit()) return false
        // A dot that ends a link's token is the sentence's own period, even when the token is all letters
        // and dots and would otherwise read as an initialism ("Visit www.example.com. Thanks."); the gap
        // rule already keeps a link's inner dots from ending anything.
        if (isLinkToken(before, i)) return true
        // Not the dot of an abbreviation ("M.", "Mme.", "e.g.", "Ph.D.").
        if (SpokenText.isAbbreviationAt(before, i, language)) return false
        return true
    }

    /** Whether the whitespace-delimited token around [i] looks like a link (a scheme, an @ address,
     * "www."). Reached only for a dot at a gap, so the dot ends its token. */
    private fun isLinkToken(before: String, i: Int): Boolean {
        var start = i
        while (start > 0 && !before[start - 1].isWhitespace()) start--
        var end = i + 1
        while (end < before.length && !before[end].isWhitespace()) end++
        val token = before.substring(start, end).lowercase()
        return "://" in token || '@' in token || token.startsWith("www.")
    }

    /** The steps taking [before]'s range from [start] to the cursor out, nearest the cursor first: each step
     * is a whole number of grapheme clusters ([maxClusters] at most), so no emoji or accented letter is ever
     * cut in half. A [start] that falls inside a cluster is snapped forward to its end — less is deleted,
     * never half a character. */
    fun deletionSteps(before: String, start: Int, maxClusters: Int = 32): List<Step> {
        if (start < 0 || start >= before.length) return emptyList()
        val breaks = BreakIterator.getCharacterInstance()
        breaks.setText(before)
        val from = if (start == 0) 0 else breaks.following(start - 1)
        if (from == BreakIterator.DONE) return emptyList()
        val steps = ArrayList<Step>()
        var at = before.length
        while (at > from) {
            var boundary = at
            var clusters = 0
            while (clusters < maxClusters) {
                val prev = breaks.preceding(boundary)
                if (prev == BreakIterator.DONE || prev < from) break
                boundary = prev
                clusters++
            }
            if (boundary == at) break
            steps += Step(at - boundary, clusters)
            at = boundary
        }
        return steps
    }
}
