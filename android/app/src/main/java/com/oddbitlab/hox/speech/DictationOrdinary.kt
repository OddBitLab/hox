package com.oddbitlab.hox.speech

import java.util.Locale

/** Word classes and ordinary-word knowledge for learned dictation fixes. A fix heard on a real, ordinary word
 * of English or French must not rewrite that word everywhere: it applies where the neighbours say so. This file
 * holds the small grammatical classes that decide what a neighbouring word says, and the frequency lookup that
 * tells an ordinary word from a name. Pure and allocation-light: dictation formats text once per result. */
internal object DictationOrdinary {
    /** How a word behaves next to the heard words. [DET] and [PRON] before the heard words mean an ordinary
     * use (a common noun after a determiner, a verb after a subject pronoun); [EDGE] is a sentence boundary. */
    internal enum class WClass { DET, PRON, PREP, CONJ, ADV, NUMBER, OPEN, EDGE }

    /** Classes that generalize to an unseen neighbour: a taught open-class neighbour says the same role as any
     * other open-class word ("ask mark", "call mark" taught, "tell mark" fixed). Determiners, pronouns and
     * sentence edges never generalize: only the exact word was taught there. */
    private val generalizable = setOf(WClass.OPEN, WClass.ADV, WClass.NUMBER, WClass.CONJ)

    fun generalizes(c: WClass) = c in generalizable

    /** Function-word classes: they mark grammatical role rather than content. */
    fun isFunction(c: WClass) = c != WClass.OPEN && c != WClass.EDGE

    /** Classes whose exact match says little alone: a determiner, pronoun or number next to the heard words is
     * an ordinary-use signal first ("the pin", "i will", "one bite"), so it counts fully only when the other
     * side also has evidence. Content words, adverbs, prepositions and conjunctions count fully alone. */
    fun weakExact(c: WClass) = c == WClass.DET || c == WClass.PRON || c == WClass.NUMBER

    /** Function-word classes that complete a weak neighbour's evidence when they sit on the other side: a
     * determiner or preposition after the heard words still says "ordinary phrase", not a name slot. A pronoun
     * does not boost: "on" can begin a name slot as often as close one. */
    private val boostClasses = setOf(WClass.DET, WClass.PREP, WClass.ADV, WClass.CONJ, WClass.NUMBER)

    fun boosts(c: WClass) = c in boostClasses

    /** Determiners, articles and possessives: the word after them is an ordinary noun, not a name. */
    private val determiners = ("a an the this that these those my your his her its our their some any no every each " +
        "another such what which whose either neither " +
        "le la les un une des du de au aux ce cet cette ces mon ma mes ton ta tes son sa ses notre nos votre vos " +
        "leur leurs chaque quelques plusieurs tout tous toutes").split(' ').toSet()

    /** Subject pronouns: the word after them sits in the verb slot ("i will", "il arrive"). */
    private val pronouns = ("i you he she it we they je tu il elle on nous vous ils elles ce cela ça who " +
        "someone somebody everyone everybody nobody qui").split(' ').toSet()

    private val prepositions = ("of in at for with from by to into over under about between through during before " +
        "after against among around off upon via per " +
        "à par pour dans sur sous avec sans en entre vers chez contre pendant depuis avant").split(' ').toSet()

    private val conjunctions = ("and or but so yet because if when while although though since unless until than " +
        "et ou mais donc car si que quand lorsque comme puis alors ni soit").split(' ').toSet()

    /** Common adverbs: they say "manner or time", not "name". Kept small and closed. */
    private val adverbs = ("now today tomorrow tonight yesterday again soon later here there already still just very " +
        "really also too quite rather almost always never often sometimes usually maybe perhaps well not even only " +
        "first twice quickly indeed " +
        "bien aussi vite demain maintenant hier soir matin bientôt tôt tard surtout déjà encore toujours souvent " +
        "parfois ici là").split(' ').toSet()

    /** The grammatical class of a neighbour word key (lowercased, apostrophes straight). "" is a sentence edge. */
    fun wordClass(key: String): WClass {
        if (key.isEmpty()) return WClass.EDGE
        if (key in determiners) return WClass.DET
        if (key in pronouns) return WClass.PRON
        if (key in prepositions) return WClass.PREP
        if (key in conjunctions) return WClass.CONJ
        if (key in adverbs) return WClass.ADV
        if (DictationNumbers.numberLike(key)) return WClass.NUMBER
        return WClass.OPEN
    }

    /** Words that can only be determiners, so a single one of them followed by an open-class word is an article
     * use ("un chat"), never a number or a name. */
    private val pureDeterminers = ("a an the this that these those my your his her its our their le la les un une des " +
        "du ce cet cette ces mon ma mes ton ta tes son sa ses notre votre leur leurs au aux chaque").split(' ').toSet()

    fun isPureDeterminer(key: String) = key in pureDeterminers

    /** A known, reasonably frequent word of the language, or null when the model cannot say. The typing models'
     * cost is -ln P(word) in nats; above [rareCost] a known word is rare enough that a correction of it is
     * probably a name or a nonsense form, which keeps the old global behaviour. */
    private const val rareCost = 12.5

    /** Per-apply cache so a repeated word costs one model lookup, not one per occurrence. */
    internal class Evidence(val frequency: WordFrequency?) {
        private val ordinaryCache = HashMap<String, Boolean>()
        private val classCache = HashMap<String, WClass>()

        fun wordClass(key: String): WClass = classCache.getOrPut(key) { DictationOrdinary.wordClass(key) }

        /** Whether the heard words are real, ordinary words of English or French. With no model loaded we cannot
         * tell an ordinary word from a name, and assuming "not ordinary" would let every learned fix rewrite
         * ordinary words everywhere (the bug this file exists to stop), so unsure words count as ordinary and
         * must prove themselves by context. Records taught only as a whole dictation keep the old global
         * behaviour unless the heard word is a lone closed-class word: one-word dictations are how people teach
         * names, and a lone common word corrected as the whole text still applies only as the whole text. */
        fun ordinaryHeard(fix: DictationFix): Boolean {
            val freq = frequency ?: return ordinaryWithoutModel(fix, DictationText.words(fix.heard))
            return ordinaryCache.getOrPut(fix.heard) {
                val words = DictationText.words(fix.heard)
                words.isNotEmpty() && ordinaryWithModel(words, freq)
            }
        }

        private fun ordinaryWithModel(words: List<DictationWord>, frequency: WordFrequency): Boolean {
            for (word in words) {
                val cost = frequency.unigramCost(DictationText.key(word.text))
                if (cost == null || cost > rareCost) return false
            }
            // A multi-word heard form is ordinary text only when the language actually writes those words
            // together; a split or merged nonsense form ("key board") is a mishearing and stays global.
            for (index in 1 until words.size)
                if (!frequency.hasPair(DictationText.key(words[index - 1].text), DictationText.key(words[index].text)))
                    return false
            return true
        }

        private fun ordinaryWithoutModel(fix: DictationFix, words: List<DictationWord>): Boolean {
            // A heard form with a digit in it ("sara2", "1O") is not an ordinary word of either language.
            if (words.any { word -> word.text.any(Char::isDigit) }) return false
            val allClosed = words.all { word ->
                val key = DictationText.key(word.text)
                DictationText.folded(word.text) in DictationFixes.commonWords || DictationNumbers.numberLike(key)
            }
            if (allClosed && words.size == 1) return true
            // Taught only as the whole dictation (no real neighbour ever seen): a name teaching, global.
            if (!DictationFixes.hasRealContext(fix)) return false
            return true
        }

        /** Whether the meant spelling carries a capital: a name fix, which may apply at a sentence start. */
        fun isNameFix(fix: DictationFix) = fix.meant.any(Char::isUpperCase)
    }

    /** The word frequencies a dictation in [language] can draw on: that language's typing model and the other
     * of English/French, since one dictation can mix both. Null while no model is warm yet; the lookup never
     * opens or waits for a model itself. */
    fun frequencyFor(language: String): WordFrequency? {
        val code = language.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT)
        val own = SpeechWordFrequencies.frequency(code)
        val other = SpeechWordFrequencies.frequency(if (code == "fr") "en" else "fr")
        return combine(own, other)
    }

    /** One lookup over two models: a word is as ordinary as its more common reading in either language. */
    private fun combine(a: WordFrequency?, b: WordFrequency?): WordFrequency? {
        if (a == null) return b
        if (b == null) return a
        return object : WordFrequency {
            override fun unigramCost(word: String): Double? =
                listOfNotNull(a.unigramCost(word), b.unigramCost(word)).minOrNull()
            override fun isKnown(word: String) = a.isKnown(word) || b.isKnown(word)
            override fun pairCost(prev: String, word: String): Double? =
                listOfNotNull(a.pairCost(prev, word), b.pairCost(prev, word)).minOrNull()
            override fun hasPair(prev: String, word: String) = a.hasPair(prev, word) || b.hasPair(prev, word)
        }
    }
}
