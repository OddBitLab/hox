package com.oddbitlab.hox

/** What the two update cards on Home say of a version: a few short lines, and what got worse or was removed. */
internal data class Highlights(val lines: List<String>, val worse: List<String>)

internal const val HIGHLIGHTS = 3

/** At most [HIGHLIGHTS] lines from New, then Better, then Changed; only when those are all empty, from Fixed, and
 * last from sections this version has no name for. Worse or removed items always come along, on top of them. */
internal fun highlights(entry: ChangelogEntry): Highlights {
    fun items(vararg sections: ChangeSection) =
        sections.flatMap { entry.sections[it].orEmpty() }.filter { it.isNotBlank() }
    val lines = items(ChangeSection.New, ChangeSection.Better, ChangeSection.Changed)
        .ifEmpty { items(ChangeSection.Fixed) }
        .ifEmpty { entry.other.values.flatten().filter { it.isNotBlank() } }
    return Highlights(lines.take(HIGHLIGHTS).map(::shortened), items(ChangeSection.Worse).map(::shortened))
}

/** A changelog item in a few words: its own short title ("Fix earlier words: …") or else its first sentence,
 * without the full stop. */
internal fun shortened(item: String): String {
    val sentence = firstSentence(item.trim())
    return leadingTitle(sentence) ?: sentence.withoutFullStop()
}

private val titleEnd = Regex("""[\s  ]*:\s""")
private val spaces = Regex("""[\s  ]+""")

private fun leadingTitle(sentence: String): String? {
    val title = titleEnd.find(sentence)?.let { sentence.substring(0, it.range.first) } ?: return null
    val words = title.split(spaces).filter { word -> word.any { it.isLetterOrDigit() } }.map { it.lowercase() }
    if (words.size !in 2..5 || insideQuotesOrBrackets(title)) return null
    // "In French:", "You can now say:" only lead into what follows.
    if (words.first() in leadingIn || words.last() in leftOpen || (words[0] in subjects && words[1] in helpers)) return null
    return title
}

private val leadingIn = setOf("in", "on", "with", "for", "when", "after", "before", "if", "while", "from", "at", "by",
    "dans", "en", "avec", "pour", "sur", "quand", "après", "avant", "si", "sans", "depuis", "chez")
private val leftOpen = setOf("the", "a", "an", "of", "to", "in", "on", "with", "for", "from", "and", "or", "as", "is", "are",
    "like", "say", "says", "now", "le", "la", "les", "un", "une", "des", "de", "du", "à", "et", "ou", "avec", "pour", "sur",
    "dans", "en", "est", "sont", "comme", "dites", "maintenant", "désormais")
private val subjects = setOf("you", "hox", "it", "vous", "il", "elle")
private val helpers = setOf("can", "now", "also", "pouvez", "peut")

/** Up to the first mark that really ends a sentence: not the dot of an abbreviation, an initial, a version or an
 * address, and none inside quotes or brackets. */
private fun firstSentence(text: String): String {
    for (i in text.indices) {
        if (text[i] !in ".!?…") continue
        var end = i + 1
        while (end < text.length && text[end] in ".!?…\"”’»)]") end++
        // French puts a space before the closing mark: « efface ça. »
        if (end + 1 < text.length && text[end].isWhitespace() && text[end + 1] == '»') end += 2
        if (end >= text.length) break
        if (!text[end].isWhitespace()) continue
        val next = text.substring(end).trimStart().firstOrNull() ?: break
        if (!(next.isUpperCase() || next.isDigit() || next in "\"“«([")) continue
        if (text[i] == '.' && endsInAbbreviation(text.substring(0, i + 1))) continue
        if (insideQuotesOrBrackets(text.substring(0, end))) continue
        return text.substring(0, end)
    }
    return text
}

private val abbreviations = setOf("e.g.", "i.e.", "etc.", "vs.", "cf.", "ex.", "no.", "nos.", "approx.", "min.", "max.", "mr.",
    "mrs.", "ms.", "dr.", "st.", "a.m.", "p.m.", "inc.", "env.", "m.", "mme.", "p.")

private fun endsInAbbreviation(text: String): Boolean {
    val word = text.split(spaces).last().trimStart('(', '[', '"', '“', '«', '\'', '’').lowercase()
    // "U.S.", and the "A." of a name.
    return word in abbreviations || Regex("""(\p{L}\.)+""").matches(word)
}

private fun insideQuotesOrBrackets(text: String) = text.count { it == '"' } % 2 == 1 ||
    listOf('“' to '”', '«' to '»', '(' to ')', '[' to ']').any { (open, close) -> text.count { it == open } > text.count { it == close } }

private fun String.withoutFullStop() =
    if (endsWith('.') && !endsWith("..") && !endsInAbbreviation(this)) dropLast(1) else this

/** A start of [text] that [fits], with "…" for what was left out. It ends with a whole word: before a comma when that
 * keeps at least half of the room, else not on a word like "in" or "and" that waits for the next one. */
internal fun wholeWords(text: String, fits: (String) -> Boolean): String {
    if (fits(text)) return text
    val ends = text.indices.filter { it > 0 && text[it].isWhitespace() && !text[it - 1].isWhitespace() }
    val longest = ends.lastOrNull { fits(cutAt(text, it)) } ?: return text
    val fitting = ends.filter { it <= longest }
    val end = fitting.lastOrNull { text[it - 1] in ",;:" && it >= longest / 2 }
        ?: fitting.lastOrNull { text.substring(0, it).split(spaces).last().lowercase() !in leftOpen }
        ?: longest
    return cutAt(text, end)
}

private fun cutAt(text: String, end: Int) = text.substring(0, end).trimEnd { it.isWhitespace() || it in ",;:" } + "…"
