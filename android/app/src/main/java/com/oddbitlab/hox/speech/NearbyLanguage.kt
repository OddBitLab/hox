package com.oddbitlab.hox.speech

import java.util.Locale

/** English or French, read from the closest words around a place in the text and not from the keyboard's
 * setting. Only words that belong to one of the two count: "on", "a", "an", "main" or "son" say nothing. */
internal object NearbyLanguage {
    enum class Tongue { English, French }

    private fun words(s: String) = s.split(' ').toSet()

    private val english = words("the this that these those my your his her its our their every each another any some " +
        "what which whose who how when where why i you he she it we they is are was were be been am has have had " +
        "does did will would should could can cannot not no yes and of to in at with from by for about there here " +
        "then than because see saw say said take make made get got give know think want need very too only just " +
        "good great more most last next again yesterday today tomorrow late one two")
    private val french = words("le la les un une des du de au aux ce cet cette ces mes tes ses nos vos notre votre " +
        "leur leurs aucun aucune chaque quel quelle je tu il elle nous vous ils elles que qui dont ne pas et est " +
        "sont ai avons avez ont suis es dans sur avec sans chez vers entre depuis si y en ça ca cela oui non ouais " +
        "voilà voila alors donc puis mais parce quand comment pourquoi combien merci bonjour bonsoir salut bon bien " +
        "bof faut fait va vas vais allez viens attends regarde tiens dis demain hier aujourd'hui enfin moi toi lui " +
        "eux rien tout tous toute toutes trop vraiment peut veux sais")
    private val frenchLetters = "éèêëàâçùûîïôœ"
    private val elision = Regex("(?:[jldcnstm]|qu)'\\p{L}.*")
    private val englishEnding = Regex(".+(?:'s|n't|'re|'ll|'ve|'m|'d)")
    private val gaps = Regex("\\s+")

    private fun of(raw: String): Tongue? {
        val word = raw.trim { !it.isLetterOrDigit() }
        if (word.length > 1 && word.none(Char::isLowerCase)) return null
        val lower = word.lowercase(Locale.ROOT).replace('’', '\'')
        return when {
            lower in english || englishEnding.matches(lower) -> Tongue.English
            lower in french || lower.any { it in frenchLetters } || lower != "c'mon" && elision.matches(lower) -> Tongue.French
            else -> null
        }
    }

    private fun ends(word: String) = word.trimEnd('"', '”', '»', ')').lastOrNull().let { it != null && it in ".!?…" }

    /** The language of the closest telling word, at most three away and in the same sentence. Null when none
     * tells, or when both sides tell different things from the same distance. */
    fun around(before: String, after: String): Tongue? {
        val left = before.takeLast(120).split(gaps).filter(String::isNotEmpty).takeLast(3).reversed().takeWhile { !ends(it) }
        val right = after.take(120).split(gaps).filter(String::isNotEmpty).take(3)
            .let { all -> all.take((all.indexOfFirst(::ends) + 1).takeIf { it > 0 } ?: all.size) }
        for (distance in 0..2) {
            val found = setOfNotNull(left.getOrNull(distance)?.let(::of), right.getOrNull(distance)?.let(::of))
            if (found.size == 1) return found.first()
            if (found.size == 2) return null
        }
        return null
    }

    private val subject = Regex("(?iu)(?:" + SpokenText.FRENCH_SUBJECT + ").*")

    /** Whether a French hesitation [sound] is a word here: "the hum of the fridge", "ben is late". "Ben" and "bah"
     * also stay when no French word is near and no pause follows ("ben nevis", "bah humbug"). */
    fun isWord(sound: String, before: String, after: String): Boolean {
        val word = sound.trim { !it.isLetterOrDigit() }
        if (word.lowercase(Locale.ROOT) !in setOf("hum", "ben", "bah")) return false
        val near = around(before, after)
        val next = after.trimStart()
        if (word.lowercase(Locale.ROOT) == "hum") return near == Tongue.English
        if (subject.matches(next.substringBefore(' '))) return false
        return near == Tongue.English ||
            near == null && ',' !in sound && next.firstOrNull()?.isLetterOrDigit() == true
    }
}
