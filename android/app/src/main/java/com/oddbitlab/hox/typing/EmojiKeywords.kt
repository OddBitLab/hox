package com.oddbitlab.hox.typing

import com.oddbitlab.hox.speech.Spoken

/** Words that name an emoji (Labs › Keyboard › Emoji suggestions), folded the way the iPhone keyboard folds
 * them. Built from the generated assets, so a lookup is one whole-word, case- and accent-insensitive map
 * read: "smile" -> 😊, "haha" -> 😂, "soleil" -> ☀️, "gateau" -> 🎂. */
internal class EmojiKeywords(private val words: Map<String, String>, private val language: String) {
    /** [word]'s emoji for a typing model in [language], or null. Each bundled list answers only its own
     * language ([Spoken.English.layoutCode] for suggestions-en.txt, French's for suggestions-fr.txt), so
     * another layout's model never offers an emoji for a word that merely looks like its language. The
     * current word is matched whole, never as a prefix, so continuing to type keeps the word. */
    fun match(word: String, language: String): String? =
        if (language == this.language) lookup(word) else null

    private fun lookup(word: String): String? = if (word.isEmpty()) null else words[EmojiText.fold(word)]

    companion object {
        const val ASSET = "emoji/suggestions-en.txt"
        const val ASSET_FR = "emoji/suggestions-fr.txt"

        /** Reads [lines] ("word<TAB>emoji"), skipping comments and blanks. The first spelling wins,
         * so a bad duplicate never changes an established word. [language] is the typing language this
         * list answers ([Spoken.English.layoutCode] by default, French's for the French asset).
         * [drawable] keeps only emoji the device can draw (the keyboard passes `Paint.hasGlyph`); it
         * defaults to keeping all. */
        fun parse(lines: Sequence<String>, language: String = Spoken.English.layoutCode,
                  drawable: (String) -> Boolean = { true }): EmojiKeywords {
            val words = HashMap<String, String>(4096)
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.lastIndex) continue
                val emoji = line.substring(tab + 1)
                if (drawable(emoji)) words.putIfAbsent(line.substring(0, tab), emoji)
            }
            return EmojiKeywords(words, language)
        }
    }
}
