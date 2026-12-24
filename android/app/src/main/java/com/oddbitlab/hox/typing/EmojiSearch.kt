package com.oddbitlab.hox.typing

/** Labs › Keyboard › Emoji search: the emoji panel's search over each emoji's name and keywords, as the
 * iPhone panel's (EmojiLibrary.search), from the generated assets ("emoji<TAB>name words|keywords", in the
 * iPhone catalog's order). Nothing typed into it is kept. The English asset's words are pre-folded; the
 * others keep their accents, which [parse] folds for matching while [name] keeps them for TalkBack. */
internal class EmojiSearch private constructor(private val emoji: List<String>, private val names: List<List<String>>,
                                               private val searchNames: List<List<String>>,
                                               private val keywords: List<List<String>>) {
    val size get() = emoji.size

    /** The first [count] emoji in catalog order, the smileys first: what an empty search offers after your recents. */
    fun first(count: Int): List<String> = emoji.take(count)

    /** [value]'s name ("red heart", "cœur rouge"), for TalkBack, or null when it is not in the index. */
    fun name(value: String): String? = index[value]?.let { names[it].joinToString(" ") }

    /** Whether [value] is in the index (an emoji this phone can draw). */
    operator fun contains(value: String) = value in index

    private val index = emoji.withIndex().associate { (i, e) -> e to i }

    /** The emoji [query] finds, best first: each of its words must start a word of the emoji's name or keywords. A
     * whole name word scores 4, a name prefix 3, a whole keyword 3.5 and a keyword prefix 1 — a whole keyword
     * beats a name prefix so an exact word wins ("lol" finds the laugh, not the lollipop) —; among equals a short
     * name the query fills ("red heart") beats a long one it only touches, then [boost] (your use, 0 to 1), then
     * catalog order. The iPhone's ranking, term for term. */
    fun search(query: String, limit: Int = 80, boost: (String) -> Float = { 0f }): List<String> {
        val terms = words(query).sortedByDescending { it.length }
        if (terms.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Int, Float>>()
        for (i in emoji.indices) {
            var total = 0f
            var all = true
            for (term in terms) {
                var best = 0f
                for (word in searchNames[i]) if (word.startsWith(term)) {
                    best = maxOf(best, if (word.length == term.length) 4f else 3f); if (best == 4f) break
                }
                if (best < 3f) for (word in keywords[i]) if (word.startsWith(term)) {
                    best = maxOf(best, if (word.length == term.length) 3.5f else 1f); if (best == 3.5f) break
                }
                if (best == 0f) { all = false; break }
                total += best
            }
            if (!all) continue
            val nameWords = maxOf(1, names[i].size)
            val fill = 0.3f * minOf(terms.size, nameWords) / nameWords
            scored.add(i to total + fill + 0.6f * minOf(1f, boost(emoji[i])))
        }
        scored.sortWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
        return scored.take(limit).map { emoji[it.first] }
    }

    companion object {
        const val ASSET = "emoji/search-en.txt"
        const val ASSET_FR = "emoji/search-fr.txt"
        /** The languages with an index beside English's, by layout code. */
        val LANGUAGES = setOf("de", "es", "fr", "it", "nb", "tr")

        fun asset(language: String) = "emoji/search-$language.txt"

        /** The emoji people send most, roughly (iPhone Hox's EmojiSuggester.defaults): before you have used any they
         * lead an empty search, and among equal matches they rank as half your most used. */
        val EVERYDAY = listOf("😂", "❤️", "👍", "😊", "🙏", "😍", "🎉", "🔥", "😭", "🥰", "😘", "😅")

        /** Reads [lines], skipping comments and blanks; [drawable] keeps only emoji the device can draw (the keyboard
         * passes `Paint.hasGlyph`), and the first line for an emoji wins. The name words are kept as written for
         * [name]; the words [search] matches are folded ([EmojiText.assetWords]), and a list whose words all fold
         * to themselves (the pre-folded English asset) is shared, not copied. */
        fun parse(lines: Sequence<String>, drawable: (String) -> Boolean = { true }): EmojiSearch {
            val emoji = ArrayList<String>(2048); val names = ArrayList<List<String>>(2048)
            val searchNames = ArrayList<List<String>>(2048); val keywords = ArrayList<List<String>>(2048)
            val seen = HashSet<String>()
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.lastIndex) continue
                val e = line.substring(0, tab)
                if (e in seen || !drawable(e)) continue
                seen.add(e)
                val text = line.substring(tab + 1)
                val bar = text.indexOf('|').let { if (it < 0) text.length else it }
                val name = text.substring(0, bar).split(' ').filter { it.isNotEmpty() }
                val foldedName = name.flatMap { EmojiText.assetWords(it) }
                val keywordWords = if (bar < text.length) text.substring(bar + 1).split(' ').filter { it.isNotEmpty() } else emptyList()
                val foldedWords = keywordWords.flatMap { EmojiText.assetWords(it) }
                emoji.add(e)
                names.add(name)
                searchNames.add(if (foldedName == name) name else foldedName)
                keywords.add(if (foldedWords == keywordWords) keywordWords else foldedWords)
            }
            return EmojiSearch(emoji, names, searchNames, keywords)
        }

        /** Folded query words, as the iPhone's EmojiText.words ([EmojiText.words]). */
        fun words(text: String): List<String> = EmojiText.words(text)
    }
}
