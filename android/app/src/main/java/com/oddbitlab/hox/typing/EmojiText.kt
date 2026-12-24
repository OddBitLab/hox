package com.oddbitlab.hox.typing

import java.text.Normalizer

/** The folding the emoji assets and the typed queries share, as the iPhone's EmojiText.fold: NFD,
 * combining marks dropped, lowercased, curly apostrophes straightened, and the letters NFD leaves whole spelled
 * out (œ, æ, ß, ø, Turkish dotless ı). Accents are optional when searching ("coeur" finds "cœur"), and the
 * assets other than English keep theirs so TalkBack reads the real names. */
internal object EmojiText {
    private val marks = Regex("\\p{Mn}+")
    private val wordSplit = Regex("[^\\p{L}\\p{N}']+")

    fun fold(text: String): String =
        marks.replace(Normalizer.normalize(text.replace('\u2019', '\''), Normalizer.Form.NFD), "")
            .lowercase().replace("œ", "oe").replace("æ", "ae").replace("ß", "ss").replace("ø", "o").replace("ı", "i")

    /** Whether [text] is an emoji: a picture of its own, not a sign that belongs to a word ("Hox™", "20°"). */
    fun isEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        val first = text.codePointAt(0)
        return first >= 0x2300 && Character.getType(first) == Character.OTHER_SYMBOL.toInt()
    }

    /** Folded words, as the iPhone's EmojiText.words: split on anything but letters, digits and
     * apostrophes, an apostrophe's tail dropped ("that's" → "that"). */
    fun words(text: String): List<String> =
        fold(text).split(wordSplit).mapNotNull { part -> part.substringBefore('\'').takeIf { it.isNotEmpty() } }

    /** The same folding for an asset's own words, but an apostrophe separates rather than truncates
     * ("d'union" → "d", "union"), so a French elision still finds its word. */
    fun assetWords(text: String): List<String> =
        fold(text).split(wordSplit).flatMap { part -> part.split('\'') }.filter { it.isNotEmpty() }
}
