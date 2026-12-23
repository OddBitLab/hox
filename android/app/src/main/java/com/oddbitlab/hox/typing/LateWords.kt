package com.oddbitlab.hox.typing

import java.util.Locale

/** Late correction's word lists: spellings a typist means to write but writes another of (homophones,
 * near-homophones, French accents and verb endings). The word after a word can still fix it
 * (TypingWord.lateRevision); these lists say which spellings may replace which. Lowercase. */
internal object LateWords {
    /** The languages late correction runs in. */
    @JvmField internal var enabledLanguages: Set<String> = setOf("en", "fr")
    // Per language, picked on the dev half of the offline bench (fewest wrong changes for the fixes):
    // margin, confusion cost, unseen pair.
    private val tuning = mapOf("en" to doubleArrayOf(6.0, 3.0, 1.0), "fr" to doubleArrayOf(5.0, 2.0, 0.0))
    /** Nats the best candidate must beat the current word by, once the next word is known
     * ([margin]); set, it overrides every language (the benchmark's sweep). */
    @JvmField internal var MARGIN: Double? = null
    /** Nats for "the person meant the other word of a confusion group but typed this one exactly":
     * what a group candidate costs spatially when the taps read the current word dead-on ([confusionCost]). */
    @JvmField internal var CONFUSION_COST: Double? = null
    /** How many of the taps' own spatial readings join the candidates. */
    @JvmField internal var MAX_READINGS = 6
    /** When above [MAX_READINGS] (80 in the app; 0 turns it off): look at this many spatial readings and keep the [MAX_READINGS] that also fit the words
     * around best, instead of the ones closest to the taps ("dams" offers "dans", not only "daims"). */
    @JvmField internal var READING_POOL = 80
    /** Extra nats for a word pair the model does not store after a known word ([unseenPair]): the
     * model's backoff prices "to by" below the stored "to buy", while a missing pair is itself evidence. */
    @JvmField internal var UNSEEN_PAIR: Double? = null

    /** How many lexicon spellings one edit away from the current word and from the typed letters (a letter
     * dropped, added, swapped for another or two swapped round; French also accent-only variants) join the
     * candidates, the cheapest by taps plus word pairs first. 0 turns the source off. */
    @JvmField internal var EDIT_CANDIDATES = 0
    /** With [EDIT_CANDIDATES] on: a word of at least this many letters also reads as the spellings two edits
     * away. 0 turns it off. */
    @JvmField internal var EDIT2_MIN_LEN = 0

    /** Nats an edit spelling costs above its source (the current word or the typed letters) when the taps cannot read it
     * at all; null skips such spellings. */
    @JvmField internal var EDIT_FALLBACK: Double? = null

    /** A word the instant fix changed the letter count of ("that" typed, "hat" written) keeps no taps, so late correction
     * scores it as typed exactly and cannot read what was typed. On: it reads the taps and letters as typed. */
    @JvmField internal var RAW_TAPS = false

    /** Extra sound-alikes per language and word, for the model benchmark; null in the app. */
    @JvmField internal var EXTRA: Map<String, Map<String, List<String>>>? = null

    fun margin(language: String) = MARGIN ?: tuning[language]?.get(0) ?: 6.0
    fun confusionCost(language: String) = CONFUSION_COST ?: tuning[language]?.get(1) ?: 3.0
    fun unseenPair(language: String) = UNSEEN_PAIR ?: tuning[language]?.get(2) ?: 0.0

    private val groupLists = mapOf(
        "en" to listOf(
            listOf("by", "buy", "bye"), listOf("to", "too", "two"), listOf("form", "from"),
            listOf("of", "off"), listOf("were", "where"), listOf("lose", "loose"),
            listOf("quite", "quiet"), listOf("accept", "except"), listOf("affect", "effect"),
            listOf("advice", "advise"), listOf("no", "know"), listOf("new", "knew"),
            listOf("whether", "weather"), listOf("here", "hear"), listOf("right", "write"),
            listOf("peace", "piece"), listOf("week", "weak"), listOf("through", "threw"),
            listOf("though", "thought"), listOf("passed", "past"), listOf("whole", "hole"),
            listOf("our", "are"), listOf("see", "sea"), listOf("meet", "meat"),
            listOf("break", "brake"), listOf("waste", "waist"), listOf("plain", "plane"),
            listOf("aloud", "allowed"), listOf("then", "than"), listOf("there", "their"),
            listOf("your", "you're"), listOf("its", "it's"), listOf("dose", "does"),
            listOf("lead", "led"), listOf("desert", "dessert"), listOf("principal", "principle"),
            listOf("bear", "bare"), listOf("fair", "fare"), listOf("tail", "tale"),
            listOf("hour", "our"), listOf("one", "won"), listOf("sun", "son"),
            listOf("wait", "weight"), listOf("wood", "would"), listOf("mail", "male"),
            listOf("sell", "cell"), listOf("flour", "flower"), listOf("role", "roll"),
            listOf("course", "coarse"), listOf("steal", "steel"), listOf("stair", "stare"),
            listOf("board", "bored"), listOf("heard", "herd"), listOf("made", "maid"),
            listOf("pair", "pear"), listOf("rain", "reign"), listOf("road", "rode"),
            listOf("sail", "sale"), listOf("scene", "seen"), listOf("some", "sum"),
            listOf("way", "weigh"), listOf("which", "witch"), listOf("wore", "war"),
            listOf("dear", "deer"), listOf("knot", "not"), listOf("knows", "nose"),
            listOf("write", "right"), listOf("red", "read"), listOf("won't", "want"),
        ),
        "fr" to listOf(
            listOf("ou", "où"), listOf("a", "à", "as"), listOf("la", "là"), listOf("sa", "ça"),
            listOf("ces", "ses", "sais", "sait", "c'est", "s'est"), listOf("et", "est", "es"),
            listOf("on", "ont"), listOf("son", "sont"), listOf("mais", "mes", "met", "mets"),
            listOf("ce", "se"), listOf("ma", "m'a"), listOf("ta", "t'a"), listOf("mon", "m'ont"),
            listOf("ton", "t'ont"), listOf("peu", "peut", "peux"), listOf("quand", "quant", "qu'en"),
            listOf("leur", "leurs"), listOf("voie", "voix", "vois", "voit"),
            listOf("près", "prêt"), listOf("du", "dû"), listOf("sur", "sûr"),
            listOf("cet", "cette"), listOf("ni", "n'y"), listOf("si", "s'y"),
            listOf("dans", "d'en"), listOf("sans", "s'en", "cent", "sang"),
            listOf("dont", "donc"), listOf("quel", "quelle", "qu'elle"),
            listOf("quelque", "quelques"), listOf("tous", "tout", "toute", "toutes"),
            listOf("au", "aux", "eau", "haut"), listOf("vers", "vert", "verre"),
            listOf("mer", "mère", "maire"), listOf("foi", "fois", "foie"),
            listOf("cou", "coup", "coût"), listOf("fin", "faim"),
            listOf("père", "paire", "perd"),
        ),
    )
    // Every group member, mapped to all the members of the groups it belongs to (a spelling can
    // sit in two groups: "our" in "our are" and "hour our").
    private val members: Map<String, Map<String, Set<String>>> = groupLists.mapValues { (_, list) ->
        val map = HashMap<String, MutableSet<String>>()
        for (group in list) for (word in group) map.getOrPut(word) { LinkedHashSet() }.addAll(group)
        map
    }
    // French verb endings that sound alike: a word ending in one also reads as the same stem with
    // each other ending of its set ("manger" -> "mangé", "mangez", ...; "fin ais" -> "fin ait").
    private val frEndingSets = listOf(
        listOf("é", "er", "ez", "és", "ée", "ées"),
        listOf("ais", "ait", "aient"),
    )

    /** The spellings [word] may still be revised into: the other members of its confusion groups
     * plus the French ending-rule spellings, only those the model knows (`model.index(x) >= 0`).
     * English skips candidates with an apostrophe (ContextWords revises those); French keeps them
     * only when the model knows that exact spelling. The word itself is never a candidate. */
    fun candidates(language: String, word: String, model: TypingModel,
                   extra: Map<String, Map<String, List<String>>>? = EXTRA): List<String> {
        val lower = word.lowercase(Locale.ROOT).replace('\u2019', '\'')
        val out = ArrayList<String>(8)
        for (other in members[language]?.get(lower).orEmpty()) {
            if (other == lower) continue
            if (language == "en" && '\'' in other) continue
            if (model.index(other) < 0) continue
            if (other !in out) out.add(other)
        }
        extra?.get(language)?.get(lower)?.forEach { other ->
            if (other != lower && !(language == "en" && '\'' in other) && model.index(other) >= 0 && other !in out) out.add(other)
        }
        if (language == "fr") {
            for (set in frEndingSets) {
                val ending = set.firstOrNull { lower.endsWith(it) } ?: continue
                val stem = lower.dropLast(ending.length)
                if (stem.isEmpty()) continue
                for (other in set) {
                    if (other == ending) continue
                    val spelled = stem + other
                    if (model.index(spelled) >= 0 && spelled !in out) out.add(spelled)
                }
            }
        }
        return out
    }

    /** The model's spellings within [distance] edits of [source] (lowercase, no apostrophe): a letter dropped,
     * added, put in place of another, or two neighbours swapped, found by walking the lexicon's letter tree so
     * only real prefixes are tried. Apostrophes are never added or swapped in; the source itself is left out. */
    fun edits(model: TypingModel, source: String, distance: Int): Set<String> {
        val src = IntArray(source.length) { model.code(source[it]) }
        if (src.isEmpty() || src.any { it == 0 || it == model.apostrophe }) return emptySet()
        val apostrophe = model.apostrophe
        val out = LinkedHashSet<String>()
        val seen = HashSet<Long>()
        fun walk(lo: Int, hi: Int, depth: Int, i: Int, left: Int) {
            if (!seen.add((lo.toLong() shl 32) or (depth.toLong() shl 16) or (i.toLong() shl 8) or left.toLong())) return
            if (i == src.size && model.length(lo) == depth) out.add(model.text(lo))
            if (i < src.size) {
                val r = model.child(lo, hi, depth, src[i])
                if (r != 0L) walk((r ushr 32).toInt(), r.toInt(), depth + 1, i + 1, left)
            }
            if (left == 0) return
            if (i < src.size) walk(lo, hi, depth, i + 1, left - 1)
            for (c in 1..model.alphabet) {
                if (c == apostrophe) continue
                val r = model.child(lo, hi, depth, c)
                if (r == 0L) continue
                val a = (r ushr 32).toInt(); val b = r.toInt()
                walk(a, b, depth + 1, i, left - 1)
                if (i < src.size && c != src[i]) walk(a, b, depth + 1, i + 1, left - 1)
            }
            if (i + 1 < src.size && src[i] != src[i + 1]) {
                val first = model.child(lo, hi, depth, src[i + 1])
                if (first != 0L) {
                    val second = model.child((first ushr 32).toInt(), first.toInt(), depth + 1, src[i])
                    if (second != 0L) walk((second ushr 32).toInt(), second.toInt(), depth + 2, i + 2, left - 1)
                }
            }
        }
        walk(0, model.size, 0, 0, distance)
        out.remove(source)
        return out
    }

    /** The model's spellings that differ from [source] in accents alone ("ecole" -> "école", "etait" -> "était"). */
    fun accents(model: TypingModel, source: String): Set<String> {
        val src = IntArray(source.length) { model.code(source[it]) }
        if (src.isEmpty() || src.any { it == 0 }) return emptySet()
        val sameBase = (1..model.alphabet).groupBy { model.bases[it] }
        val out = LinkedHashSet<String>()
        fun walk(lo: Int, hi: Int, i: Int) {
            if (i == src.size) { if (model.length(lo) == i) out.add(model.text(lo)); return }
            for (c in sameBase[model.bases[src[i]]].orEmpty()) {
                val r = model.child(lo, hi, i, c)
                if (r != 0L) walk((r ushr 32).toInt(), r.toInt(), i + 1)
            }
        }
        walk(0, model.size, 0)
        out.remove(source)
        return out
    }

    /** The confusion groups of [language], for the benchmark's typist. */
    fun groups(language: String): List<List<String>> = groupLists[language].orEmpty()

    /** The French ending sets, for the benchmark's typist. */
    fun endingSets(): List<List<String>> = frEndingSets
}
