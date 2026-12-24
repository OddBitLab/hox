package com.oddbitlab.hox.typing

import java.text.Normalizer
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A word that may be two or three typed without their spaces ("seeyoulater"), with what it takes to price them beside
 * its neighbours: the words before and after ([previous], [next], -1 when there is none), what the word itself costs
 * before [next] ([right]) and by its taps ([spatial]). [name]: likely a name, so read as one word only. */
internal class LateGlued(val model: TypingModel, val word: String, val previous: Int, val next: Int, val right: Double,
                         val spatial: Double, val weight: Double, val swears: Boolean, val name: Boolean = false)

/** The late-correction model's readings of a word as two or three. The index behind them is built once per language and
 * belongs to one thread, the model's own: neither building nor reading it ever runs on the typing thread. */
internal class LateSplits {
    private val built = HashMap<TypingModel, SplitIndex>()

    fun index(model: TypingModel): SplitIndex = built.getOrPut(model) { SplitIndex(model) }
    fun clear() = built.clear()

    /** [ask] with the splits of its word among the candidates, when it may be a glued one. */
    fun complete(ask: LateAsk): LateAsk {
        val glued = ask.glued ?: return ask
        val more = candidates(glued, ask.candidates.drop(1).map { it.word })
        return if (more.isEmpty()) ask else ask.with(more)
    }

    /** What [glued] may be besides [others], the single words already found for it. */
    fun candidates(glued: LateGlued, others: List<String> = emptyList()): List<LateCandidate> {
        val model = glued.model
        val unseen = LateWords.unseenPair(model.language)
        fun pairs(a: Int, b: Int) = model.languageCost(a, b) + if (a >= 0 && model.pairCost(a, b) < 0) unseen else 0.0
        val index = index(model)
        // An unknown word is weighed against the single words near it too, on the scale of the splits: "projector" for
        // "proejctor" has to be there when "project or" is.
        val near = if (model.index(glued.word) < 0) index.singles(glued.word, glued.previous, glued.swears) else emptyList()
        // A slip in one word is likelier than the same slip and a lost space: no split that costs as much as a word does.
        val slang = if (model.index(glued.word) < 0) index.slang(glued.word, glued.previous, glued.swears) else emptyList()
        val plain = if (model.index(glued.word) >= 0) Double.POSITIVE_INFINITY else
            minOf(near.minOfOrNull { it.spatial } ?: Double.POSITIVE_INFINITY, slang.minOfOrNull { it.second } ?: Double.POSITIVE_INFINITY,
                index.cheapest(glued.word, others))
        fun priced(text: String, spatial: Double, first: Double, inside: Double, last: Int): LateCandidate {
            val right = if (glued.next < 0) 0.0 else pairs(last, glued.next)
            return LateCandidate(text, glued.spatial + spatial, glued.weight * (first + inside + right),
                glued.next >= 0 && last >= 0 && model.pairCost(last, glued.next) >= 0, if (glued.next < 0) 0.0 else glued.right - right)
        }
        fun read(words: List<Int>, spatial: Double): LateCandidate {
            var inside = 0.0
            for (i in 1 until words.size) inside += INSIDE * pairs(words[i - 1], words[i])
            return priced(words.joinToString(" ") { model.text(it) }, spatial, pairs(glued.previous, words[0]), inside, words.last())
        }
        fun short(text: String, spatial: Double): LateCandidate {
            val word = model.index(text)
            val alone = LateWords.slangCost(model.language)
            return priced(text, spatial, if (word < 0) alone else min(alone, pairs(glued.previous, word)), 0.0, word)
        }
        val slips = LateWords.slips(model.language, glued.word).map { (text, spatial) ->
            if (' ' in text) read(text.split(' ').map(model::index), spatial) else short(text, spatial)
        }
        val splits = if (glued.name) emptyList() else index.splits(glued.word, glued.previous, glued.swears)
        return (splits.filter { it.spatial < plain } + near)
            .map { (words, spatial) -> read(words, spatial) } + slang.map { (text, spatial) -> short(text, spatial) } + slips
    }

    companion object {
        /** A word as costly as this is rare enough to be two glued ones. */
        const val RARE = 12.5
        const val MIN_LETTERS = 3
        const val MAX_LETTERS = 24
        /** How much of the pairs between a split's own words counts. */
        private const val INSIDE = 0.35
    }
}

/** The commonest words of [model] by their letters without accents and apostrophes, whole, with one letter gone and with
 * doubled letters as one, so "szz" finds "see". Hashes and word numbers in flat arrays, about two megabytes. */
internal class SplitIndex(private val model: TypingModel) {
    /** The words of a split, as [model] numbers them, and how far the typed letters are from them. */
    data class Split(val words: List<Int>, val spatial: Double)

    // Per word, the commonest first: its number in the model, its spelling, and which parts it may be.
    private val ids: IntArray
    private val letters: CharArray
    private val starts: IntArray
    private val parts: ByteArray

    private val whole: Table
    private val cut: Table
    private val single: Table
    private val singleCut: Table

    private val distance = KeyDistance(model.language)
    private val seen: IntArray
    private var stamp = 0

    init {
        val ranked = (0 until model.words).sortedBy { model.frequencyCost(it) }
        val alone = ALONE[model.language].orEmpty()
        val always = (alone + ALWAYS[model.language].orEmpty()).map(model::index).filter { it >= 0 }.toSet()
        fun usable(word: Int) = model.text(word).let { text -> (text.length >= 2 || text in alone) && text.all { it.isLetter() || it == '\'' } &&
            text.any { it.isLetter() } }
        val common = ranked.take(COMMON).filter(::usable)
        val split = ranked.take(SPLIT).toHashSet().apply { addAll(always) }
        val starters = ranked.take(STARTERS).toHashSet().apply { addAll(always) }
        ids = (common + always.filter { it !in common.toHashSet() }).toIntArray()
        parts = ByteArray(ids.size) { (ANY or (if (ids[it] in split) IN_SPLIT else 0) or (if (ids[it] in starters) STARTER else 0)).toByte() }
        starts = IntArray(ids.size + 1)
        val all = StringBuilder()
        val wholes = Postings(); val cuts = Postings(); val singles = Postings(); val singleCuts = Postings()
        for (at in ids.indices) {
            val text = model.text(ids[at])
            all.append(text)
            starts[at + 1] = all.length
            val plain = plain(text)
            if (plain.isEmpty()) continue
            wholes.add(hash(plain), at)
            if (plain.length <= LONGEST_CUT) for (i in plain.indices) cuts.add(hash(plain, i), at)
            val once = once(plain)
            singles.add(hash(once), at)
            if (once.length in 2..LONGEST_SINGLE_CUT && parts[at].toInt() and IN_SPLIT != 0)
                for (i in once.indices) singleCuts.add(hash(once, i), at)
        }
        letters = CharArray(all.length) { all[it] }
        whole = wholes.table(10); cut = cuts.table(32); single = singles.table(16); singleCut = singleCuts.table(36)
        seen = IntArray(ids.size)
    }

    /** What the index holds, in bytes. */
    val bytes get() = ids.size * 4L + letters.size * 2L + starts.size * 4L + parts.size + seen.size * 4L +
        listOf(whole, cut, single, singleCut).sumOf { it.bytes }

    /** The words nearest to [segment] on the keys, the likeliest first: numbers in [ids] and distances. */
    private class Near(val words: IntArray, val far: DoubleArray)

    private fun near(segment: String, farthest: Double, limit: Int, part: Int, swears: Boolean): Near? {
        val plain = plain(segment)
        if (plain.isEmpty()) return null
        stamp++
        val best = IntArray(limit)
        val far = DoubleArray(limit)
        val rank = DoubleArray(limit)
        var size = 0
        fun look(table: Table, key: Int) {
            var i = table.first(key)
            while (i < table.keys.size && table.keys[i] == key) {
                val at = table.words[i++].toInt() and 0xffff
                if (seen[at] == stamp) continue
                seen[at] = stamp
                if (parts[at].toInt() and part == 0) continue
                val d = distance.of(segment, letters, starts[at], starts[at + 1], farthest)
                if (d > farthest || model.neverSuggest.blocks(ids[at], swears)) continue
                val r = d * 4.5 + model.unigramCost(ids[at]) * 0.65
                if (size == limit && r >= rank[size - 1]) continue
                var to = if (size < limit) size++ else size - 1
                while (to > 0 && rank[to - 1] > r) { rank[to] = rank[to - 1]; best[to] = best[to - 1]; far[to] = far[to - 1]; to-- }
                rank[to] = r; best[to] = at; far[to] = d
            }
        }
        val key = hash(plain)
        look(whole, key); look(cut, key)
        if (plain.length >= 2) for (i in plain.indices) hash(plain, i).let { look(whole, it); look(cut, it) }
        val once = once(plain)
        val onceKey = hash(once)
        look(single, onceKey)
        if (once.length >= 2) {
            look(singleCut, onceKey)
            for (i in once.indices) hash(once, i).let { look(single, it); look(singleCut, it) }
        }
        return if (size == 0) null else Near(best.copyOf(size), far.copyOf(size))
    }

    /** The single words nearest to [word] (lowercase), the likeliest first. */
    fun singles(word: String, previous: Int, swears: Boolean): List<Split> {
        val near = near(word, 1.85, 8, ANY, swears) ?: return emptyList()
        return near.words.indices.filter { !model.neverSuggest.blocksFollowing(ids[near.words[it]], swears, previous) }
            .map { Split(listOf(ids[near.words[it]]), slip(near.far[it])) }
    }

    private val short = LateWords.slang(model.language)

    /** The slang nearest to [word] (lowercase) and what each costs. */
    fun slang(word: String, previous: Int, swears: Boolean): List<Pair<String, Double>> = short.mapNotNull { text ->
        val far = distance.of(word, text, 1.85)
        if (far > 1.85 || model.neverSuggest.blocks(text, swears, previous)) null else text to slip(far)
    }.sortedBy { it.second }.take(SLANG)

    /** What the nearest of [others] costs as a slip of [word]. */
    fun cheapest(word: String, others: List<String>) = others.minOfOrNull { slip(distance.of(word, it, 3.0)) } ?: Double.POSITIVE_INFINITY

    private fun slip(far: Double) = min(CEILING, 0.8 + 3.4 * far)

    /** [glued] (lowercase) as two or three words after the word numbered [previous], the likeliest first. */
    fun splits(glued: String, previous: Int, swears: Boolean): List<Split> {
        val n = glued.length
        if (n !in LateSplits.MIN_LETTERS..LateSplits.MAX_LETTERS) return emptyList()
        fun blocked(before: Int, word: Int) = model.neverSuggest.blocksFollowing(word, swears, before)
        val twos = Best(TWOS)
        for (k in max(1, n - 15)..min(n - 1, 15)) {
            val left = near(glued.substring(0, k), reach(k), 5, IN_SPLIT, swears) ?: continue
            val right = near(glued.substring(k), reach(n - k), 5, IN_SPLIT, swears) ?: continue
            for (l in left.words.indices) for (r in right.words.indices) {
                val d = left.far[l] + right.far[r]
                if (d > 2.25) continue
                val a = ids[left.words[l]]; val b = ids[right.words[r]]
                if (blocked(previous, a) || blocked(a, b)) continue
                val spatial = min(CEILING, 2.2 + 2.8 * d)
                twos.add(listOf(a, b), spatial, spatial + 0.75 * (model.unigramCost(a) + model.languageCost(a, b)))
            }
        }
        val threes = Best(THREES)
        if (n >= 5) {
            val thirds = arrayOfNulls<Near>(n)
            for (k in max(2, n - 12) until n)
                thirds[k] = near(glued.substring(k), if (n - k == 1) ONE else 1.45, 3, IN_SPLIT, swears)
            for (i in 1..min(n - 3, 10)) {
                val first = near(glued.substring(0, i), if (i == 1) ONE else 1.50, 3, STARTER, swears) ?: continue
                for (k in max(i + 1, n - 12)..min(n - 1, i + 10)) {
                    val third = thirds[k] ?: continue
                    val second = near(glued.substring(i, k), if (k - i == 1) ONE else 1.35, 2, STARTER, swears) ?: continue
                    for (x in first.words.indices) for (y in second.words.indices) {
                        if (first.far[x] + second.far[y] > 1.8) continue
                        val a = ids[first.words[x]]; val b = ids[second.words[y]]
                        if (blocked(previous, a) || blocked(a, b)) continue
                        for (z in third.words.indices) {
                            val d = first.far[x] + second.far[y] + third.far[z]
                            if (d > 2.15) continue
                            val c = ids[third.words[z]]
                            if (blocked(b, c)) continue
                            val spatial = min(CEILING, 2.8 + 2.6 * d)
                            threes.add(listOf(a, b, c), spatial, spatial + 0.70 * 0.72 *
                                (model.unigramCost(a) + model.languageCost(a, b) + model.languageCost(b, c)))
                        }
                    }
                }
            }
        }
        return (twos.found + threes.found).sortedBy { it.second }.map { it.first }
    }

    private fun reach(letters: Int) = if (letters == 1) ONE else if (letters <= 3) 1.55 else 1.85

    /** The [limit] splits of the lowest rank, each once at its best. */
    private class Best(private val limit: Int) {
        val found = ArrayList<Pair<Split, Double>>()
        fun add(words: List<Int>, spatial: Double, rank: Double) {
            if (found.size == limit && rank >= found.last().second) return
            val same = found.indexOfFirst { it.first.words == words }
            if (same >= 0) { if (rank >= found[same].second) return else found.removeAt(same) }
            val at = found.indexOfFirst { it.second > rank }
            found.add(if (at < 0) found.size else at, Split(words, spatial) to rank)
            if (found.size > limit) found.removeAt(limit)
        }
    }

    // The words filed under each hash, by hash and then the commonest first.
    private class Table(val keys: IntArray, val words: ShortArray) {
        val bytes get() = keys.size * 4L + words.size * 2L
        fun first(key: Int): Int {
            var a = 0; var b = keys.size
            while (a < b) { val m = (a + b) ushr 1; if (keys[m] < key) a = m + 1 else b = m }
            return a
        }
    }

    private class Postings {
        private var rows = LongArray(1 shl 15)
        private var size = 0
        fun add(key: Int, word: Int) {
            if (size == rows.size) rows = rows.copyOf(size * 2)
            rows[size++] = (key.toLong() shl 32) or word.toLong()
        }
        /** At most [limit] words a hash. */
        fun table(limit: Int): Table {
            rows.sort(0, size)
            var kept = 0; var same = 0
            for (i in 0 until size) {
                if (i > 0 && rows[i] == rows[i - 1]) continue
                same = if (kept > 0 && (rows[kept - 1] shr 32) == (rows[i] shr 32)) same + 1 else 1
                // The rows kept are a prefix already read, so writing them in place is safe; a duplicate can only follow its own kind.
                if (same <= limit) rows[kept++] = rows[i]
            }
            return Table(IntArray(kept) { (rows[it] shr 32).toInt() }, ShortArray(kept) { rows[it].toInt().toShort() })
        }
    }

    private companion object {
        const val COMMON = 18_000
        const val SPLIT = 7_000
        const val STARTERS = 600
        const val LONGEST_CUT = 18
        const val LONGEST_SINGLE_CUT = 14
        const val TWOS = 5
        const val THREES = 3
        const val SLANG = 4
        const val ONE = 0.35
        const val CEILING = 8.8
        const val IN_SPLIT = 1
        const val STARTER = 2
        const val ANY = 4
        val ALONE = mapOf("en" to setOf("a", "i"), "fr" to setOf("a", "à", "y"))
        // Contractions and elisions that are parts whatever their rank.
        val ALWAYS = mapOf(
            "en" to ("i'm don't can't won't it's you're we're they're i'll i'd i've that's what's there's didn't doesn't isn't " +
                "aren't let's he's she's we'll you'll wouldn't couldn't").split(' '),
            "fr" to ("c'est j'ai n'est s'il d'un d'une qu'il qu'on qu'elle l'on j'en m'a t'a t'as l'a s'est n'a n'ai t'aime m'en " +
                "l'heure l'eau d'accord aujourd'hui").split(' '))

        fun plain(text: String): String {
            if (text.all { it in 'a'..'z' }) return text
            return buildString(text.length) { for (c in text) if (c != '\'' && c != '’') append(KeyDistance.unaccented(c)) }
        }
        fun once(text: String) = buildString(text.length) { for (c in text) if (isEmpty() || last() != c) append(c) }

        /** A hash of [text] without its letter at [skip]. */
        fun hash(text: String, skip: Int = -1): Int {
            var h = -2128831035
            for (i in text.indices) if (i != skip) h = (h xor text[i].code) * 16777619
            return h
        }
    }
}

/** How far apart two spellings are on the keys of [language]: a neighbouring key costs about half a letter, an accent a
 * fifth, an apostrophe a quarter, a doubled letter less than another one. The numbers are those the late-correction model
 * was trained with. Not for two threads at once. */
internal class KeyDistance(language: String) {
    private val swap = DoubleArray(26 * 26) { FAR }
    private var before = DoubleArray(ROW)
    private var last = DoubleArray(ROW)
    private var row = DoubleArray(ROW)

    init {
        val own = if (language == "fr") "fr" else "en"
        for (layout in listOf("en", "fr")) {
            val at = HashMap<Char, Pair<Double, Double>>()
            for ((r, line) in ROWS.getValue(layout).withIndex())
                for ((i, c) in line.withIndex()) at[c] = i + OFFSETS.getValue(layout)[r] to r.toDouble()
            for ((a, p) in at) for ((b, q) in at) {
                val d = hypot(p.first - q.first, p.second - q.second)
                val cost = if (d <= 1.25) (if (layout == own) 0.55 else 0.62) else if (d <= 1.65) (if (layout == own) 0.90 else 0.98) else FAR
                val k = (a - 'a') * 26 + (b - 'a')
                swap[k] = min(swap[k], cost)
            }
        }
    }

    private fun swapped(a: Char, b: Char): Double {
        if (a == b) return 0.0
        val x = base(a); val y = base(b)
        if (x == y) return 0.22
        return if (x in 'a'..'z' && y in 'a'..'z') swap[(x - 'a') * 26 + (y - 'a')] else FAR
    }

    fun of(typed: String, word: String, farthest: Double): Double = of(typed, word.toCharArray(), 0, word.length, farthest)

    /** The distance from [typed] to the letters of [text] from [from] until [to], or more than [farthest] when it is farther. */
    fun of(typed: String, text: CharArray, from: Int, to: Int, farthest: Double): Double {
        val n = typed.length; val m = to - from
        if (n > m + 3 || m > n + 3) return farthest + 1.0
        if (m >= before.size) { before = DoubleArray(m + 1); last = DoubleArray(m + 1); row = DoubleArray(m + 1) }
        before.fill(farthest + 10.0, 0, m + 1)
        last[0] = 0.0
        for (j in 1..m) last[j] = last[j - 1] + if (text[from + j - 1] == '\'') 0.25 else 1.0
        for (i in 1..n) {
            val s = typed[i - 1]
            val drop = if (s == '\'') 0.25 else if (i > 1 && s == typed[i - 2]) 0.65 else 1.0
            row[0] = last[0] + if (s == '\'') 0.25 else 1.0
            var least = row[0]
            for (j in 1..m) {
                val t = text[from + j - 1]
                val add = if (t == '\'') 0.25 else if (j > 1 && t == text[from + j - 2]) 0.65 else 1.0
                var cost = min(last[j - 1] + swapped(s, t), min(last[j] + drop, row[j - 1] + add))
                if (i > 1 && j > 1 && s != t && s == text[from + j - 2] && typed[i - 2] == t) cost = min(cost, before[j - 2] + 0.75)
                row[j] = cost
                if (cost < least) least = cost
            }
            if (least > farthest) return farthest + 1.0
            val free = before
            before = last; last = row; row = free
        }
        return last[m]
    }

    companion object {
        private const val FAR = 1.55
        private const val ROW = 40
        private val ROWS = mapOf("en" to listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"), "fr" to listOf("azertyuiop", "qsdfghjklm", "wxcvbn"))
        private val OFFSETS = mapOf("en" to listOf(0.0, 0.35, 0.85), "fr" to listOf(0.0, 0.25, 0.75))
        private val plain = CharArray(0x250) { Normalizer.normalize(it.toChar().toString(), Normalizer.Form.NFD)[0] }

        /** [c] without its accent. */
        fun unaccented(c: Char) = if (c.code < plain.size) plain[c.code] else c
        private fun base(c: Char) = when (c) { 'œ' -> 'o'; 'æ' -> 'a'; else -> unaccented(c) }
    }
}
