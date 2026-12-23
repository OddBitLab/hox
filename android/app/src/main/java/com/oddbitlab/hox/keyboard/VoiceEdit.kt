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

    /** Closing quotes, brackets and guillemets: they close the sentence in front of them, so a start
     * that lands on one steps past it — but a quote that OPENS the last sentence stays with it. */
    private const val CLOSING_MARKS = "\"”’')]»」』）"

    /** Whether the character at [p] is a closing mark that closes: followed by a gap, the end, or
     * another closing mark — not an opening quote that starts what follows. */
    private fun closesAt(before: String, p: Int, end: Int): Boolean =
        before[p] in CLOSING_MARKS && (p + 1 >= end || before[p + 1].isWhitespace() || before[p + 1] in CLOSING_MARKS)

    private const val SENTENCE_MARKS = ".!?…。！？"
    private const val FRENCH_SPACES = "   "

    /** A French space in front of a »: part of the guillemet, also the no-break ones. */
    private fun spaceBeforeGuillemet(before: String, p: Int): Boolean =
        before[p] in FRENCH_SPACES && before.getOrNull(p + 1) == '»'

    /** Whether the closing mark at [p] belongs to the sentence mark before it: it touches it, alone or
     * through other closing marks, or is a » one French space after it. */
    private fun closesSentence(before: String, p: Int, end: Int): Boolean {
        if (!closesAt(before, p, end)) return false
        var j = p
        while (j >= 0 && before[j] in CLOSING_MARKS)
            j -= if (before[j] == '»' && j > 0 && before[j - 1] in FRENCH_SPACES) 2 else 1
        return j >= 0 && before[j] in SENTENCE_MARKS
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
                // Content after the boundary, past the separating whitespace and the closing marks of
                // the sentence before: a boundary with only those left after it (the mark inside the
                // field's last closing quote) ends nothing.
                var content = i + 1
                while (content < end && (before[content].isWhitespace() || spaceBeforeGuillemet(before, content) ||
                        closesSentence(before, content, end))) content++
                if (content < end) {
                    // The last sentence starts after this boundary, past the separating spaces (a line
                    // break is itself the boundary, so what follows it starts right away) and past any
                    // closing mark that closes the sentence before.
                    var start = i + 1
                    while (start < end && (before[start] == ' ' || before[start] == '\t' ||
                            spaceBeforeGuillemet(before, start) || closesAt(before, start, end))) start++
                    // Only loose closing marks are left: they go alone.
                    return if (start < end) start else content
                }
            }
            i--
        }
        return 0
    }

    /** Whether a gap (whitespace or the end) follows [i], looking past any closing marks: a sentence
     * mark inside a closing quote or bracket ("Stop." Then left.) still ends its sentence. */
    private fun gapAfter(before: String, i: Int): Boolean {
        var j = i + 1
        while (j < before.length && (before[j] in CLOSING_MARKS || spaceBeforeGuillemet(before, j))) j++
        return j >= before.length || before[j].isWhitespace()
    }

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
        // A bare domain ("example.com", no scheme, www. or @) ends its sentence like a link does: its
        // own final dot is the sentence's period. "e.g.", "U.S.", "Ph.D." and "B.Sc." stay
        // initialisms, and one part alone ("etc.") an abbreviation.
        if (isBareDomainToken(before, i)) return true
        // Not the dot of a French title, whatever language the command was said in.
        if (isFrenchTitle(before, i)) return false
        // "etc.", a degree or an initial can also close its sentence: before a capital, take it that
        // it does, since that deletes less.
        if (mayCloseSentence(before, i) && capitalFollows(before, i)) return true
        // Not the dot of an abbreviation ("M.", "Mme.", "e.g.", "Ph.D.").
        if (SpokenText.isAbbreviationAt(before, i, language)) return false
        return true
    }

    /** An abbreviation that can be a sentence's last word: "etc." and the like, a dotted initialism or
     * degree other than "e.g.", "i.e." and "p.ex.", or a lone capital after a lower-case word. Never a
     * title, "M." included. */
    private fun mayCloseSentence(before: String, stop: Int): Boolean {
        var start = stop
        while (start > 0 && !before[start - 1].isWhitespace()) start--
        val word = before.substring(start, stop).trimStart { it in "\"“«(¿¡" }
        if (word.lowercase() in setOf("etc", "inc", "ltd", "jr")) return true
        val parts = word.split('.')
        if (parts.size >= 2) {
            return parts.all { it.isNotEmpty() && it.all(Char::isLetter) } &&
                word.lowercase() !in setOf("e.g", "i.e", "p.ex")
        }
        if (word.length != 1 || !word[0].isUpperCase() || word == "M") return false
        val previous = before.substring(0, start).trimEnd().takeLastWhile { !it.isWhitespace() }
        return previous.firstOrNull { it.isLetter() }?.isLowerCase() == true
    }

    private fun capitalFollows(before: String, stop: Int): Boolean {
        var j = stop + 1
        while (j < before.length && (before[j].isWhitespace() || before[j] in CLOSING_MARKS ||
                before[j] in FRENCH_SPACES || before[j] in "“«(¿¡")) j++
        return j < before.length && before[j].isUpperCase()
    }

    /** "Mme.", "Mlle.", or "M." where a sentence begins: elsewhere a lone "M" can end an English
     * sentence ("size M."), and so can the second of two initials, so those stay sentence ends. */
    private fun isFrenchTitle(before: String, stop: Int): Boolean {
        var start = stop
        while (start > 0 && !before[start - 1].isWhitespace()) start--
        val word = before.substring(start, stop).trimStart { it in "\"“«(¿¡" }
        if (word == "Mme" || word == "Mlle") return true
        if (word != "M") return false
        var j = start - 1
        while (j >= 0 && (before[j] == ' ' || before[j] == '\t' || before[j] == ' ' || before[j] == ' ' ||
                before[j] in "“«(¿¡" || before[j] in CLOSING_MARKS)) j--
        if (j < 0 || before[j] == '\n' || before[j] == '\r') return true
        val afterInitial = before[j] == '.' && j >= 1 && before[j - 1].isLetter() && (j == 1 || before[j - 2].isWhitespace())
        return before[j] in ".!?…" && !afterInitial
    }

    /** Whether the whitespace-delimited token around [i] is a bare web domain: dot-separated parts of
     * letters, two or more each, or a shorter one ("x.com", "t.co") when the last is a lower-case ending
     * of two or more. Reached only for a dot at a gap, so the dot ends its token. */
    private fun isBareDomainToken(before: String, i: Int): Boolean {
        var start = i
        while (start > 0 && !before[start - 1].isWhitespace()) start--
        val parts = before.substring(start, i).trimStart { it in "\"“«(¿¡" }.split('.')
        if (parts.size < 2 || !parts.all { it.isNotEmpty() && it.all(Char::isLetter) }) return false
        if (parts.all { it.length >= 2 }) return true
        val last = parts.last()
        // "p.ex." (par exemple) has the shape of an address but is not one.
        return last.length >= 2 && last.all(Char::isLowerCase) && !parts.joinToString(".").equals("p.ex", true)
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
