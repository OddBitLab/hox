package com.oddbitlab.hox.typing

/** When the late-correction model's favourite is taken: it must beat the typed word by a margin, a larger one for some
 * pairs, and some words never change. The word sets come with the model's assets ("kind, language, word" lines). */
internal class FixerRules(lines: Sequence<String>) {
    private val keep = HashMap<String, HashSet<String>>()
    private val foreign = HashMap<String, HashSet<String>>()
    private val commonShort = HashMap<String, HashSet<String>>()
    private val variants = HashSet<Pair<String, String>>()

    init {
        for (line in lines) {
            val (kind, a, b) = line.split('\t')
            when (kind) {
                "keep" -> keep.getOrPut(a) { HashSet() } += b
                "foreign" -> foreign.getOrPut(a) { HashSet() } += b
                "short" -> commonShort.getOrPut(a) { HashSet() } += b
                "variant" -> variants += a to b
            }
        }
    }

    /** The word to show: [words] has the typed one first, [scores] the model's score of each; [careful] asks for
     * the larger margin whatever the words. */
    fun decide(language: String, words: List<String>, scores: FloatArray, careful: Boolean = false): String {
        val typed = words[0]
        if (words.size < 2) return typed
        var best = 1
        for (i in 2 until words.size) if (scores[i] > scores[best]) best = i
        val from = typed.lowercase()
        val to = words[best].lowercase()
        if (from to to in variants || keep[language]?.contains(from) == true) return typed
        var bar = if (careful) CAREFUL else MARGIN
        if (foreign[language]?.contains(from) == true) bar = maxOf(bar, FOREIGN_TYPED)
        if (foreign[language]?.contains(to) == true) bar = maxOf(bar, FOREIGN_CHOICE)
        // Two or three words for one are more to take back, and more so when their letters are not the ones typed
        // ("kellan" as "me plan"); a missed space alone ("seeyoulater") is likelier.
        if (' ' in to) bar = maxOf(bar, if (letters(to) == letters(from)) CAREFUL else SPLIT)
        // So is an English contraction for a word, whose pairs the lists barely know.
        if (language == "en" && '\'' in to) bar = maxOf(bar, CAREFUL)
        if (from to to in GUARDED) bar = maxOf(bar, CAREFUL)
        // A short word the language rarely writes is often an acronym.
        if (typed.length <= 3 && typed.all { it.code < 128 } && commonShort[language]?.contains(from) != true)
            bar = maxOf(bar, CAREFUL)
        return if (scores[best] - scores[0] > bar) words[best] else typed
    }

    // Accents, apostrophes and ligatures aside.
    private fun letters(text: String) = EmojiText.fold(text).filter { it.isLetter() }

    private companion object {
        const val MARGIN = 2.0f
        const val CAREFUL = 4.0f
        // Between "podvast" as "pp va et" (5.3) and "szzyou" as "see you" (5.5).
        const val SPLIT = 5.4f
        const val FOREIGN_CHOICE = 6.0f
        const val FOREIGN_TYPED = 8.0f
        val GUARDED = setOf("dont" to "donc", "donc" to "dont", "eau" to "au", "au" to "eau")
    }
}
