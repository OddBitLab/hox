package com.oddbitlab.hox.typing

import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Reads a finger's path across the letter keys as a word (Keyboard › Swipe typing). A port of iPhone
 * Hox's `SwipeDecoder`, a shape-matching decoder after SHARK2 (Kristensson and Zhai, 2004), with the same
 * parameters, so the two platforms read a path alike:
 * 1. The path is resampled to evenly spaced points in key pitches (the grid's [KeyGrid.pitchX] across and
 *    [KeyGrid.pitchY] down), so a slip of half a key counts the same either way.
 * 2. Words come from the typing model's sorted word list: the words starting on a key near where the finger
 *    went down are one range of it per letter, read in place from the mapped file. Of those, only words
 *    ending on a key near where it lifted, with every key near the path and an ideal path (the polyline
 *    through their keys' centres) about as long, are scored.
 * 3. Each is scored on where its ideal path runs against the gesture (a quick point-by-point pass, then
 *    dynamic time warping for the best 80), on its shape alone, and on how near the finger went down and
 *    lifted to its first and last keys;
 * 4. the best 80 also on how their keys account for where the finger turned and slowed (from the touches'
 *    times): a straight stroke runs over the letters between its ends, so the path alone can't tell "tired"
 *    from "tied"; a pause on r can;
 * 5. and weighed with the model's frequency of the word after the word before.
 * A letter without a key reads through the keys a person swipes for it: ß through s, French œ and æ
 * through o and e, a and e (iPhone drops those words). French also reads an elided word and the word after it
 * as one swipe ("l'armée"), forms the model mostly lacks. Nothing is built ahead or kept between swipes, and a
 * read touches only the mapped model and its own arrays, so it may run off the main thread.
 *
 * With a [SwipeNet] and the points' times, steps 2 to 5 give way to a second path ([netRead]): the network says at
 * each moment which key the finger is on, every word of the list is scored on those probabilities, and the best
 * are weighed with the word model and the spatial score above. */
internal class SwipeDecoder @JvmOverloads constructor(val model: TypingModel, val parameters: Parameters = Parameters(),
                                                      net: SwipeNet? = null) {
    @Volatile var net = net
    /** iPhone's, tuned on synthetic swipes of the autocorrect benchmark's held-out dev sentences (English
     * and Spanish; experiment 2026-11-20-hex-swipe-typing), never its test sentences. */
    data class Parameters(
        /** Points the gesture and each word's ideal path are resampled to. */
        val samples: Int = 32,
        /** Keys this many pitches from where the finger went down (lifted) may start (end) the word. */
        val startRadius: Double = 1.6,
        val endRadius: Double = 2.1,
        val maxStartKeys: Int = 4,
        val maxEndKeys: Int = 8,
        /** Every key of a word passes at most this far from the path (pitches). */
        val nearRadius: Double = 1.5,
        /** How much shorter or longer than the gesture a word's ideal path may be. */
        val minLengthRatio: Double = 0.4,
        val maxLengthRatio: Double = 1.8,
        /** How far from its first and last keys a finger goes down and lifts: most within the first
         * spread, the rest ([stray]) within the wider second. */
        val startSigma: Double = 0.3,
        val endSigma: Double = 0.3,
        val startStraySigma: Double = 0.8,
        val endStraySigma: Double = 0.9,
        val stray: Double = 0.25,
        /** Nats per mean squared pitch between the paths, and between their shapes (each in a unit box). */
        val locationWeight: Double = 30.0,
        val shapeWeight: Double = 60.0,
        /** Weight of the word model's cost, -ln P(word | word before). */
        val lmWeight: Double = 1.0,
        /** Words of the quick pass the aligned pass scores again. */
        val shortlist: Int = 80,
        /** Past this many words, only the likeliest by how near their keys lie to the path get the quick pass. */
        val prefilter: Int = 1500,
        /** How far (a share of the samples) the aligned pass may run ahead or behind. */
        val band: Double = 0.1,
        /** The shortest path read as a swipe (pitches). */
        val minimumLength: Double = 0.6,
        /** A contraction whose first word never follows the word before in the model's pairs costs this much more. */
        val contractionMissingPair: Double = 3.0,
        /** Turns and pauses: the path is read every [evidenceStep] pitches. */
        val evidenceStep: Double = 0.1,
        val turnWindow: Double = 0.2,
        val turnFrom: Double = 35.0,
        val turnFull: Double = 120.0,
        val dwellWindow: Double = 0.1,
        val dwellFrom: Double = 1.3,
        val dwellFull: Double = 4.0,
        val evidenceFloor: Double = 0.1,
        val evidenceSpacing: Double = 0.8,
        val evidenceGuard: Double = 0.7,
        val evidenceSigma: Double = 0.35,
        val evidenceReach: Double = 1.4,
        /** Nats for a full turn or pause no key of the word accounts for, a key the word goes straight
         * through without a pause (only with times), and a key it turns at without a turn or pause. */
        val unexplainedCost: Double = 6.0,
        val straightKeyCost: Double = 2.5,
        val cornerKeyCost: Double = 2.0,
        val straightAngle: Double = 20.0,
        /** French only: read forms such as "l'armée" made of a prefix and a model word. */
        val joinedForms: Boolean = true,
        /** The highest unigram cost of a word so joined. */
        val joinedCostLimit: Double = 13.7,
        /** Nats added to the prefix's cost and the word's, fitted on French text counts (the model counts "l" and
         * "d" far below their use). Too few forms outside the model to fit qu and lorsqu well, none for jusqu;
         * puisqu's constant stands for its own cost too. */
        val lCost: Double = -4.8,
        val dCost: Double = -4.4,
        val quCost: Double = -1.6,
        val jusquCost: Double = 0.0,
        val lorsquCost: Double = -0.8,
        val puisquCost: Double = 12.0,
        /** More for l' before a word that looks plural (l' stands before singulars). Fitted on all such forms' total
         * count in the text against all l' forms': hardly any occurs often enough to fit alone. */
        val lPluralCost: Double = 4.3,
        /** Read with the network when there is one. */
        val useNet: Boolean = true,
        /** Words the network's path weighs again: the best by their network and unigram costs. */
        val netShortlist: Int = 80,
        /** Nats past the best word's network cost beyond which a word, or all with its first letters, is dropped. */
        val netMargin: Double = 11.0,
        /** Weights of the network's cost, the spatial cost without its turns and pauses, and those. Fitted, with
         * [netMargin], on 20,000 English swipes and 2,300 German and Spanish ones, none of them test swipes. */
        val ctcWeight: Double = 0.6,
        val netSpatialWeight: Double = 0.4,
        val netEvidenceWeight: Double = 0.5,
        /** The least the network's probabilities of a key the path goes right across add up to. The network looks for a
         * letter where the finger slows or turns, and a fast swipe does neither at one in the middle of a straight
         * line ("qui" on AZERTY read "si"). Fitted on drawn French swipes at three speeds, with 10,000 English
         * validation swipes unharmed; higher, more and more "si" turn into "qui". */
        val crossedKey: Double = 0.003,
        /** [straightKeyCost] when the network reads: nothing, for its own cost already says how well the path passes
         * such a key, and paying twice read "nous" as "nos" and "vous" as "vos". Real swipes: 10 more right and 4
         * fewer of 10,000 English validation ones, 19 and 1 of 2,483 French. */
        val netStraightKeyCost: Double = 0.0,
    ) {
        /** In [Elision.PREFIXES]' order. */
        fun joinedCost(prefix: Int) = when (prefix) {
            0 -> lCost; 1 -> dCost; 2 -> quCost; 3 -> jusquCost; 4 -> lorsquCost; else -> puisquCost
        }

        /** -ln of a point landing [squared] pitches² from a key's centre under a tight and a stray spread; 0 at the centre. */
        fun cost(squared: Double, sigma: Double, straying: Double): Double {
            val near = (1 - stray) / (sigma * sigma)
            val far = stray / (straying * straying)
            val density = near * exp(-squared / (2 * sigma * sigma)) + far * exp(-squared / (2 * straying * straying))
            return ln((near + far) / max(density, java.lang.Double.MIN_NORMAL))
        }
    }

    /** A reading: the word as the model spells it (lowercase, with its accents), or an extra word as given. */
    data class Candidate(val text: String, val cost: Double)
    data class Reading(val candidates: List<Candidate>, val scored: Int)
    /** For benchmarks: what [netRead] weighed for each word of its shortlist, and where its time went. */
    class NetRow(val text: String, val ctc: Double, val lm: Double, val spatial: Double, val evidence: Double, val cost: Double)
    class NetTrace {
        var networkNanos = 0L
        var walkNanos = 0L
        val rows = ArrayList<NetRow>()
    }

    /** Words read beside the model's, each with its own cost (-ln P): English contractions, which Google
     * Books barely counts ("do n't"), and your own words. */
    class ExtraWords(model: TypingModel, entries: List<Word>) {
        /** A word as you'd see it ("I'm"), its cost, and whether it is a contraction its first word's pairs weigh. */
        data class Word(val text: String, val cost: Double, val contraction: Boolean = false)
        val codes: List<IntArray>
        val texts: List<String>
        val costs: DoubleArray
        /** The model's index of the same word, for its pairs; -1 when it lacks it. */
        val modelIndex: IntArray
        /** A contraction's first word in the model ("i" for "I'm"), whose pairs weigh it after the word before; -1 otherwise. */
        val heads: IntArray
        init {
            val seen = HashSet<String>()
            val c = ArrayList<IntArray>(); val t = ArrayList<String>(); val k = ArrayList<Double>()
            val m = ArrayList<Int>(); val h = ArrayList<Int>()
            for ((word, cost, contraction) in entries) {
                val lower = word.lowercase()
                if (lower.length < 2 || !seen.add(lower)) continue
                val encoded = IntArray(lower.length) { model.code(lower[it]) }
                if (encoded.any { it == 0 }) continue
                c.add(encoded); t.add(word); k.add(cost); m.add(model.index(lower))
                h.add(if (contraction) head(lower)?.let(model::index) ?: -1 else -1)
            }
            codes = c; texts = t; costs = k.toDoubleArray(); modelIndex = m.toIntArray(); heads = h.toIntArray()
        }
        val size get() = texts.size
        companion object {
            /** A contraction's first word: "do" for "don't", "will" for "won't", "i" for "i'm". */
            fun head(contraction: String): String? = when (val lower = contraction.lowercase(java.util.Locale.ROOT).replace('\u2019', '\'')) {
                "won't" -> "will"
                "can't" -> "can"
                "shan't" -> "shall"
                "y'all" -> "you"
                "ain't", "o'clock", "ma'am", "c'mon" -> null
                else -> {
                    if (lower.endsWith("n't")) lower.dropLast(3).takeIf { it.isNotEmpty() }
                    else lower.indexOf('\'').let { if (it > 0) lower.substring(0, it) else null }
                }
            }
        }
    }

    /** Swear words may be read (Keyboard › Suggest swear words); slurs never are. */
    @Volatile var swears = false
    @Volatile var extra: ExtraWords? = null
        set(value) {
            field = value
            extraIndices = value?.modelIndex?.filter { it >= 0 }?.toHashSet() ?: emptySet()
        }
    /** The model's words that [extra] also has, read only as extra words. */
    @Volatile private var extraIndices: Set<Int> = emptySet()

    private val elision = if (model.language == "fr" && parameters.joinedForms) Elision(model, parameters.joinedCostLimit) else null

    /** The French words that join the next with an apostrophe, and which of the model's words may follow each. */
    internal class Elision(val model: TypingModel, val costLimit: Double) {
        /** Each prefix's letters and apostrophe as the model's codes. */
        val codes = PREFIXES.map { p -> IntArray(p.length + 1) { model.code(if (it < p.length) p[it] else '\'') } }
        /** Each prefix's own index in the model, for its cost after the word before; -1 when it lacks it. */
        val heads = IntArray(PREFIXES.size) { if (PREFIXES[it] == "puisqu") -1 else model.index(PREFIXES[it]) }
        /** The letters a joined word may start with: vowels and h (y starts too few). */
        val initials = (1..model.alphabet).filter {
            model.character(it) in "œæ" || model.character(model.bases[it]) in "aeiouh"
        }.toIntArray()
        private val aspirated = indices(ASPIRATED_H + ASPIRATED_H.map { it + "s" })
        private val barred = PREFIXES.map { indices(BARRED[it].orEmpty()) }
        private val onlyAfterJusqu = indices(AFTER_JUSQU)
        private val jusqu = PREFIXES.indexOf("jusqu")

        private val s = model.code('s')
        private val x = model.code('x')

        /** Whether model word [i] ends in s or x and the model has it without that letter, at least as likely. */
        fun looksPlural(i: Int): Boolean {
            val last = model.byte(i, model.length(i) - 1)
            if (last != s && last != x) return false
            val one = model.index(model.text(i).dropLast(1))
            return one >= 0 && model.unigramCost(one) <= model.unigramCost(i)
        }

        private val determiners = indices(DETERMINERS)
        private val one = indices(listOf("un", "une"))

        /** After a determiner no l' or d' form stands ("la l'une"), though "un d'entre eux" does. */
        fun barredAfter(previous: Int, prefix: Int) = prefix < 2 && (previous in determiners || prefix == 0 && previous in one)

        private fun indices(words: List<String>) = words.map(model::index).filter { it >= 0 }.toHashSet()

        /** Whether any prefix may stand before model word [i]. */
        fun joins(i: Int, swears: Boolean) = model.unigramCost(i) <= costLimit && (model.length(i) >= 2 || i in onlyAfterJusqu) &&
            i !in aspirated && !model.neverSuggest.blocks(i, swears)

        fun allows(prefix: Int, i: Int) =
            if (prefix == jusqu) i in onlyAfterJusqu else model.length(i) >= 2 && i !in barred[prefix]

        companion object {
            val PREFIXES = listOf("l", "d", "qu", "jusqu", "lorsqu", "puisqu")
            val BARRED = mapOf(
                // "ait" too: "l'ait" is rare, and it would take the clean swipe of "lait".
                "l" to listOf("il", "ils", "elle", "elles", "et", "ou", "où", "au", "aux", "eux", "ait"),
                "d" to listOf("il", "ils", "et", "est", "ont"),
            )
            val DETERMINERS = "le la les du des au aux ce cet cette ces mon ma mes ton ta tes son sa ses notre votre nos vos leurs".split(' ')
            val AFTER_JUSQU = listOf("à", "au", "aux", "en", "ici", "alors", "où", "hier")
            /** Common words whose h keeps the prefix whole ("le haricot"); their plurals in s count too. */
            val ASPIRATED_H = ("hache haie haine haïr hall halle halte hamac hameau hamster hanche handball handicap hangar hanté " +
                "harassé harcèlement hardi harem hareng hargne haricot harnais harpe hasard hâte hausse haut haute hautain " +
                "hauteur havre hennissement héraut hernie hérisson héros herse hêtre hibou hideux hiérarchie hisser hochet " +
                "hockey hollandais homard hongrois honte honteux horde hors hotte houblon houe houille houle houlette houx " +
                "hublot huche huées huguenot huis huit huitaine huitième huppe hurlement hurler hutte").split(' ')
        }
    }

    /** A reading's word: a model index, -1 - n for extra word n, or past the model's words a prefix and a word. */
    private fun joinedId(prefix: Int, word: Int) = model.words * (prefix + 1) + word
    private fun text(id: Int, extras: ExtraWords?): String = when {
        id < 0 -> extras!!.texts[-1 - id]
        id < model.words -> model.text(id)
        else -> Elision.PREFIXES[id / model.words - 1] + "'" + model.text(id % model.words)
    }

    /** Every joined form a swipe could read as, for benchmarks that ask what is in the list. */
    @JvmName("joinedForms")
    internal fun joinedForms(): List<String> {
        val e = elision ?: return emptyList()
        val forms = ArrayList<String>()
        for (i in 0 until model.words) {
            if (!e.joins(i, swears)) continue
            val word = model.text(i)
            if ('\'' in word || model.code(word[0]) !in e.initials) continue
            for (p in Elision.PREFIXES.indices) if (e.allows(p, i)) {
                val form = Elision.PREFIXES[p] + "'" + word
                if (model.index(form) < 0) forms.add(form)
            }
        }
        return forms
    }

    /** The likeliest words for a swipe along the points ([xs], [ys], the first [count], in [grid]'s
     * coordinates), best first; empty when it can't be read as one. [times] (seconds, each point's) show
     * where the finger paused; without them only its turns count, and the network isn't used. [previous] is the word
     * before, lowercase. */
    @JvmOverloads
    fun read(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, limit: Int = 4,
             trace: NetTrace? = null): Reading {
        val p = parameters
        val none = Reading(emptyList(), 0)
        if (grid.pitchX <= 0 || grid.pitchY <= 0 || count < 2 || limit <= 0 || p.samples < 4) return none
        val keys = Keys(grid)
        if (keys.size < 2 || keys.size > 64) return none
        val gesture = Gesture.of(xs, ys, times, count, grid.pitchX, grid.pitchY, p) ?: return none
        if (gesture.length < p.minimumLength) return none
        val net = net
        // A short path that lifts where it went down may be a tap that slid, which the keyboard tells from a word by
        // how this reading ranks ("été", "non"); the network's ranking would move that line, so such a path keeps
        // the reading by shape.
        val wobble = gesture.length <= WOBBLE_LENGTH &&
            abs(gesture.rawX[gesture.rawCount - 1] - gesture.rawX[0]) <= WOBBLE_END &&
            abs(gesture.rawY[gesture.rawCount - 1] - gesture.rawY[0]) <= WOBBLE_END
        if (net != null && !wobble && p.useNet && times != null && times.size >= count)
            return netRead(net, xs, ys, times, count, grid, keys, gesture, previous, limit, trace)
        val startX = gesture.rawX[0]; val startY = gesture.rawY[0]
        val endX = gesture.rawX[gesture.rawCount - 1]; val endY = gesture.rawY[gesture.rawCount - 1]

        // 1. The keys the word may start and end on, and how near the path passes each key.
        val keyCount = keys.size
        val near = DoubleArray(keyCount) { distanceToPolyline(keys.x[it], keys.y[it], gesture.rawX, gesture.rawY, gesture.rawCount) }
        val startCost = DoubleArray(keyCount) { Double.POSITIVE_INFINITY }
        val endCost = DoubleArray(keyCount) { Double.POSITIVE_INFINITY }
        val starts = nearest(keys, startX, startY, p.startRadius, p.maxStartKeys)
        for ((k, squared) in starts) startCost[k] = p.cost(squared, p.startSigma, p.startStraySigma)
        var endMask = 0L
        for ((k, squared) in nearest(keys, endX, endY, p.endRadius, p.maxEndKeys)) {
            endCost[k] = p.cost(squared, p.endSigma, p.endStraySigma)
            endMask = endMask or (1L shl k)
        }
        if (starts.isEmpty() || endMask == 0L) return none

        // 2. Words that start on a start key, end on an end key, keep near the path and are about as long:
        // their keys (repeats run together, apostrophes left out). Ids as [joinedId] says.
        val words = IntList(); val offsets = IntList().also { it.add(0) }; val sequence = IntList()
        val lengths = DoubleList(); val nearness = DoubleList()
        val scratch = IntArray(64); val codes = IntArray(64)
        val gestureLength = gesture.length
        val swears = swears
        val extras = extra
        val skipped = extraIndices
        fun consider(word: IntArray, size: Int, id: Int) {
            // The last key first: most words end elsewhere.
            var j = size - 1
            while (j > 0 && keys.skips(word[j])) j--
            if (j <= 0) return
            val endKey = keys.last(word[j])
            if (endKey < 0 || endMask and (1L shl endKey) == 0L) return
            var n = 0; var last = -1; var length = 0.0; var squares = 0.0
            for (i in 0 until size) {
                val code = word[i]
                if (keys.skips(code)) continue
                val first = keys.first(code)
                if (first < 0) return
                for (pass in 0..1) {
                    val k = if (pass == 0) first else keys.second(code)
                    if (k < 0 || k == last) continue
                    if (n >= scratch.size || near[k] > p.nearRadius) return
                    if (last >= 0) length += hypot(keys.x[last] - keys.x[k], keys.y[last] - keys.y[k])
                    squares += near[k] * near[k]
                    scratch[n++] = k; last = k
                }
            }
            if (n < 2 || !startCost[scratch[0]].isFinite()) return
            val ratio = length / gestureLength
            if (ratio < p.minLengthRatio || ratio > p.maxLengthRatio) return
            for (i in 0 until n) sequence.add(scratch[i])
            words.add(id); lengths.add(length); offsets.add(sequence.size); nearness.add(squares / n)
        }
        for ((s, _) in starts) for (code in keys.codesOfKey[s]) {
            val lo = model.bound(0, model.words, 0, code)
            val hi = model.bound(lo, model.words, 0, code + 1)
            for (i in lo until hi) {
                if (model.neverSuggest.blocks(i, swears) || i in skipped) continue
                consider(codes, model.codes(i, codes), i)
            }
        }
        if (extras != null) for (n in 0 until extras.size) { val c = extras.codes[n]; if (c.size <= 64) consider(c, c.size, -1 - n) }
        if (elision != null) {
            // The prefixes whose first key may start the swipe and whose keys the path passes.
            val prefixes = elision.codes.indices.filter { at ->
                val prefix = elision.codes[at]
                val first = keys.first(prefix[0])
                first >= 0 && startCost[first].isFinite() &&
                    prefix.all { keys.skips(it) || (keys.first(it) >= 0 && near[keys.first(it)] <= p.nearRadius) }
            }
            val joined = IntArray(64)
            // Whether the path passes a letter's keys; never for the apostrophe, so words with one stay whole.
            val passes = BooleanArray(model.alphabet + 1) { code ->
                val first = if (code == 0) -1 else keys.first(code)
                first >= 0 && near[first] <= p.nearRadius && keys.second(code).let { it < 0 || near[it] <= p.nearRadius }
            }
            // The path already passes the first [checked] letters of word [i].
            fun join(i: Int, checked: Int) {
                if (model.unigramCost(i) > p.joinedCostLimit) return
                val size = model.codes(i, codes)
                // The word's last key is the form's: most end elsewhere.
                val endKey = keys.last(codes[size - 1])
                if (endKey < 0 || endMask and (1L shl endKey) == 0L) return
                for (k in checked until size) if (!passes[codes[k]]) return
                if (!elision.joins(i, swears)) return
                for (at in prefixes) {
                    val prefix = elision.codes[at]
                    if (prefix.size + size > joined.size || !elision.allows(at, i)) continue
                    prefix.copyInto(joined)
                    codes.copyInto(joined, prefix.size, 0, size)
                    consider(joined, prefix.size + size, joinedId(at, i))
                }
            }
            // The words [lo] until [hi] share [depth] letters: a next letter off the path drops all that go on with it.
            fun walk(lo: Int, hi: Int, depth: Int) {
                var at = lo
                while (at < hi && model.length(at) == depth) join(at++, depth)
                while (at < hi) {
                    val code = model.byte(at, depth)
                    val end = model.bound(at, hi, depth, code + 1)
                    if (passes[code]) {
                        if (depth < 2 && end - at > 16) walk(at, end, depth + 1) else for (i in at until end) join(i, depth + 1)
                    }
                    at = end
                }
            }
            if (prefixes.isNotEmpty()) for (code in elision.initials) if (passes[code]) {
                val lo = model.bound(0, model.words, 0, code)
                walk(lo, model.bound(lo, model.words, 0, code + 1), 1)
            }
        }
        if (words.size == 0) return none

        // 3. A quick point-by-point pass over them all, then the aligned pass for the best.
        val samples = p.samples
        val templateX = DoubleArray(samples); val templateY = DoubleArray(samples)
        val vx = DoubleArray(64); val vy = DoubleArray(64)
        val rowA = DoubleArray(samples); val rowB = DoubleArray(samples)
        val evidenceA = DoubleArray(gesture.evidenceCount + 1); val evidenceB = DoubleArray(gesture.evidenceCount + 1)
        val band = max(1, (p.band * samples).toInt())
        fun spatial(c: Int, aligned: Boolean): Double {
            val from = offsets[c]; val to = offsets[c + 1]; val m = to - from
            for (v in from until to) { val k = sequence[v]; vx[v - from] = keys.x[k]; vy[v - from] = keys.y[k] }
            resample(vx, vy, m, lengths[c], templateX, templateY)
            val location = if (aligned) warpedDistance(gesture.pointsX, gesture.pointsY, templateX, templateY, band, rowA, rowB)
                else meanSquaredDistance(gesture.pointsX, gesture.pointsY, templateX, templateY)
            val shape = shapeDistance(gesture.shapeX, gesture.shapeY, templateX, templateY)
            val evidence = if (aligned) evidenceCost(vx, vy, m, gesture, p, evidenceA, evidenceB) else 0.0
            return startCost[sequence[from]] + endCost[sequence[to - 1]] + p.locationWeight * location + p.shapeWeight * shape + evidence
        }
        var pool = IntArray(words.size) { it }
        if (pool.size > p.prefilter) {
            val rough = DoubleArray(pool.size) { c ->
                startCost[sequence[offsets[c]]] + endCost[sequence[offsets[c + 1] - 1]] + p.locationWeight * nearness[c] +
                    p.lmWeight * lmCost(words[c], -1, extras)
            }
            // Only those up to the last kept cost are sorted: a long swipe has many times more.
            val last = rough.copyOf().also { it.sort() }[p.prefilter - 1]
            pool = pool.filter { rough[it] <= last }.sortedWith(compareBy { rough[it] }).take(p.prefilter).toIntArray()
        }
        val quick = DoubleArray(pool.size) { spatial(pool[it], aligned = false) + p.lmWeight * lmCost(words[pool[it]], -1, extras) }
        val order = pool.indices.sortedWith(compareBy { quick[it] })

        val previousWord = previousIndex(previous)
        val scored = ArrayList<Pair<Int, Double>>()
        for (q in order.take(max(limit, p.shortlist))) {
            val c = pool[q]
            val word = words[c]
            if (word in 0 until model.words && model.neverSuggest.blocksFollowing(word, swears, previousWord)) continue
            // A form the model or the extra words already have is read as theirs.
            if (word >= model.words) {
                if (elision!!.barredAfter(previousWord, word / model.words - 1)) continue
                val form = text(word, extras)
                if (model.index(form) >= 0 || extras?.texts?.any { it.equals(form, ignoreCase = true) } == true) continue
            }
            scored.add(word to spatial(c, aligned = true) + p.lmWeight * lmCost(word, previousWord, extras))
        }
        scored.sortBy { it.second }
        val candidates = scored.take(limit).map { (word, cost) -> Candidate(text(word, extras), cost) }
        return Reading(candidates, words.size)
    }

    /** The word before in the model, or -1. */
    private fun previousIndex(previous: String?) = previous?.lowercase()?.let { word ->
        val known = model.index(word)
        // French: after "l'armée", which the model lacks, the pairs are those of "armée".
        if (known >= 0 || elision == null) known else model.index(word.substring(word.indexOfLast { it == '\'' || it == '’' } + 1))
    } ?: -1

    /** The reading by the network: its probabilities for the path once, every word scored on them ([CtcWalk]), and
     * the best [Parameters.netShortlist] by that and their frequency weighed with the word before and the aligned
     * spatial score, here with no key too far to start or end on. */
    private fun netRead(net: SwipeNet, xs: DoubleArray, ys: DoubleArray, times: DoubleArray, count: Int, grid: KeyGrid,
                        keys: Keys, gesture: Gesture, previous: String?, limit: Int, trace: NetTrace?): Reading {
        val p = parameters
        val started = System.nanoTime()
        val probabilities = net.emissions(DoubleArray(count) { xs[it] / grid.pitchX }, DoubleArray(count) { ys[it] / grid.pitchY },
            times, count, keys.x, keys.y, p.crossedKey)
        val networked = System.nanoTime()
        val swears = swears
        val extras = extra
        val previousWord = previousIndex(previous)
        val walk = CtcWalk(probabilities, keys, swears, extraIndices)
        walk.words()
        // Joined forms: the prefix's keys first, then the words that may follow it.
        val joins = elision
        if (joins != null) for (at in joins.codes.indices) if (!joins.barredAfter(previousWord, at)) walk.joined(joins, at)
        if (extras != null) for (n in 0 until extras.size) walk.extra(extras.codes[n], -1 - n)
        if (trace != null) { trace.networkNanos = networked - started; trace.walkNanos = System.nanoTime() - networked }
        val found = walk.ids.size
        if (found == 0) return Reading(emptyList(), 0)

        val rank = DoubleArray(found) { p.ctcWeight * walk.costs[it] + p.lmWeight * lmCost(walk.ids[it], -1, extras) }
        val wanted = max(limit, p.netShortlist)
        val last = rank.copyOf().also { it.sort() }[min(found, wanted) - 1]
        val shortlist = (0 until found).filter { rank[it] <= last }.sortedWith(compareBy { rank[it] }).take(wanted)

        val samples = p.samples
        val templateX = DoubleArray(samples); val templateY = DoubleArray(samples)
        val vx = DoubleArray(64); val vy = DoubleArray(64)
        val rowA = DoubleArray(samples); val rowB = DoubleArray(samples)
        val evidenceA = DoubleArray(gesture.evidenceCount + 1); val evidenceB = DoubleArray(gesture.evidenceCount + 1)
        val band = max(1, (p.band * samples).toInt())
        val codes = IntArray(64); val own = IntArray(64)
        val startX = gesture.rawX[0]; val startY = gesture.rawY[0]
        val endX = gesture.rawX[gesture.rawCount - 1]; val endY = gesture.rawY[gesture.rawCount - 1]
        fun squared(dx: Double, dy: Double) = dx * dx + dy * dy

        val scored = ArrayList<NetRow>()
        for (c in shortlist) {
            val word = walk.ids[c]
            if (word in 0 until model.words && model.neverSuggest.blocksFollowing(word, swears, previousWord)) continue
            // A form the model or the extra words already have is read as theirs.
            if (word >= model.words) {
                val form = text(word, extras)
                if (model.index(form) >= 0 || extras?.texts?.any { it.equals(form, ignoreCase = true) } == true) continue
            }
            // The word's keys, repeats run together and apostrophes left out.
            val size = when {
                word < 0 -> extras!!.codes[-1 - word].also { it.copyInto(codes) }.size
                word < model.words -> model.codes(word, codes)
                else -> {
                    val prefix = elision!!.codes[word / model.words - 1]
                    val n = model.codes(word % model.words, own)
                    prefix.copyInto(codes); own.copyInto(codes, prefix.size, 0, n)
                    prefix.size + n
                }
            }
            var m = 0; var previousKey = -1; var length = 0.0
            for (i in 0 until size) {
                val code = codes[i]
                if (keys.skips(code)) continue
                for (pass in 0..1) {
                    val k = if (pass == 0) keys.first(code) else keys.second(code)
                    if (k < 0 || k == previousKey) continue
                    if (m > 0) length += hypot(keys.x[previousKey] - keys.x[k], keys.y[previousKey] - keys.y[k])
                    vx[m] = keys.x[k]; vy[m] = keys.y[k]; m++; previousKey = k
                }
            }
            resample(vx, vy, m, length, templateX, templateY)
            val spatial = p.cost(squared(vx[0] - startX, vy[0] - startY), p.startSigma, p.startStraySigma) +
                p.cost(squared(vx[m - 1] - endX, vy[m - 1] - endY), p.endSigma, p.endStraySigma) +
                p.locationWeight * warpedDistance(gesture.pointsX, gesture.pointsY, templateX, templateY, band, rowA, rowB) +
                p.shapeWeight * shapeDistance(gesture.shapeX, gesture.shapeY, templateX, templateY)
            val evidence = evidenceCost(vx, vy, m, gesture, p, evidenceA, evidenceB, p.netStraightKeyCost)
            val lm = lmCost(word, previousWord, extras)
            val ctc = walk.costs[c]
            val cost = p.lmWeight * lm + p.ctcWeight * ctc + p.netSpatialWeight * spatial + p.netEvidenceWeight * evidence
            scored.add(NetRow(text(word, extras), ctc, lm, spatial, evidence, cost))
        }
        scored.sortBy { it.cost }
        trace?.rows?.addAll(scored)
        return Reading(scored.take(limit).map { Candidate(it.text, it.cost) }, found)
    }

    /** Words scored by CTC on the network's probabilities: -ln of the probability of all the ways the 64 moments
     * can read as the word's keys in order, with blanks between or not (keys never repeat, as in training).
     * The sorted word list is walked depth first, so words with the same first letters share the work: level d holds,
     * for the first d keys, the probability up to each moment of ending on key d and of ending on the blank after it,
     * scaled to a largest value of 1 with the scale's log kept, so nothing underflows. The probability of entering
     * key d, at any moment, bounds every word that goes on from there: when it is [Parameters.netMargin] nats short
     * of the best word so far, the whole range of the list with those letters is skipped. */
    private inner class CtcWalk(private val probabilities: FloatArray, private val keys: Keys, private val swears: Boolean,
                                private val skipped: Set<Int>) {
        private val steps = SwipeNet.STEPS
        private val width = 1 + keys.size
        private val onKey = ArrayList<DoubleArray>()
        private val onBlank = ArrayList<DoubleArray>()
        private val scale = DoubleArray(DEPTH + 1)
        private val lastKey = IntArray(DEPTH + 1) { -1 }
        private var best = Double.POSITIVE_INFINITY
        /** The words scored, as [joinedId] says, and each one's cost. */
        val ids = IntList()
        val costs = DoubleList()
        private var elision: Elision? = null
        private var prefix = -1

        init {
            // No key yet: the blank all along.
            onKey.add(DoubleArray(steps))
            var all = 1.0
            onBlank.add(DoubleArray(steps) { all *= probabilities[it * width]; all })
        }

        /** Level [level] + 1: the keys of [level] and then [key]. False when no word down there can matter. */
        private fun push(level: Int, key: Int): Boolean {
            if (level >= DEPTH) return false
            if (onKey.size == level + 1) { onKey.add(DoubleArray(steps)); onBlank.add(DoubleArray(steps)) }
            val fromKey = onKey[level]; val fromBlank = onBlank[level]
            val toKey = onKey[level + 1]; val toBlank = onBlank[level + 1]
            var before = if (level == 0) 1.0 else 0.0
            var here = 0.0; var after = 0.0; var entered = 0.0; var peak = 0.0
            var at = 0
            for (t in 0 until steps) {
                val p = probabilities[at + 1 + key].toDouble()
                val enter = p * before
                after = probabilities[at] * (after + here)
                here = p * here + enter
                entered += enter
                before = fromKey[t] + fromBlank[t]
                toKey[t] = here; toBlank[t] = after
                if (here > peak) peak = here
                if (after > peak) peak = after
                at += width
            }
            if (entered <= 0 || peak <= 0 || -(ln(entered) + scale[level]) > best + parameters.netMargin) return false
            val up = 1 / peak
            for (t in 0 until steps) { toKey[t] *= up; toBlank[t] *= up }
            scale[level + 1] = scale[level] + ln(peak)
            lastKey[level + 1] = key
            return true
        }

        /** The level after the letter [code] from [level], or -1 when its words are dropped. */
        private fun step(level: Int, code: Int): Int {
            if (keys.skips(code)) return level
            val first = keys.first(code)
            if (first < 0) return -1
            var at = level
            for (pass in 0..1) {
                val key = if (pass == 0) first else keys.second(code)
                if (key < 0 || key == lastKey[at]) continue
                if (!push(at, key)) return -1
                at++
            }
            return at
        }

        private fun score(level: Int, id: Int) {
            if (level < 2) return
            val end = onKey[level][steps - 1] + onBlank[level][steps - 1]
            if (end <= 0) return
            val cost = -(ln(end) + scale[level])
            if (cost > best + parameters.netMargin) return
            best = min(best, cost)
            ids.add(id); costs.add(cost)
        }

        /** Model word [i], whose letters end at [level]; after the prefix being walked, if one is. */
        private fun word(i: Int, level: Int) {
            val joins = elision
            if (joins == null) {
                if (!model.neverSuggest.blocks(i, swears) && i !in skipped) score(level, i)
            } else if (model.unigramCost(i) <= parameters.joinedCostLimit && joins.joins(i, swears) && joins.allows(prefix, i)) {
                score(level, joinedId(prefix, i))
            }
        }

        /** The words [lo] until [hi] share [depth] letters, read down to [level]. */
        private fun walk(lo: Int, hi: Int, depth: Int, level: Int) {
            var at = lo
            while (at < hi && model.length(at) == depth) word(at++, level)
            while (at < hi) {
                val code = model.byte(at, depth)
                val end = model.bound(at, hi, depth, code + 1)
                // A word with its own apostrophe takes no prefix.
                if (elision == null || code != model.apostrophe) {
                    val next = step(level, code)
                    if (next >= 0) walk(at, end, depth + 1, next)
                }
                at = end
            }
        }

        /** The words starting with the letter [code], read after [level]. */
        private fun initial(code: Int, level: Int) {
            val next = step(level, code)
            if (next < 0) return
            val lo = model.bound(0, model.words, 0, code)
            walk(lo, model.bound(lo, model.words, 0, code + 1), 1, next)
        }

        /** Every word of the list, the likeliest first keys first so the bound is tight early. */
        fun words() {
            val entry = DoubleArray(keys.size) { key ->
                var before = 1.0; var total = 0.0
                for (t in 0 until steps) { total += probabilities[t * width + 1 + key] * before; before = onBlank[0][t] }
                total
            }
            for (key in entry.indices.sortedByDescending { entry[it] }) for (code in keys.codesOfKey[key]) initial(code, 0)
        }

        /** The forms of prefix [at] and a word of the list. */
        fun joined(joins: Elision, at: Int) {
            var level = 0
            for (code in joins.codes[at]) {
                level = step(level, code)
                if (level < 0) return
            }
            elision = joins; prefix = at
            for (code in joins.initials) initial(code, level)
        }

        /** A word beside the list, as [ExtraWords] has it. */
        fun extra(codes: IntArray, id: Int) {
            var level = 0
            for (code in codes) {
                level = step(level, code)
                if (level < 0) return
            }
            score(level, id)
        }
    }

    /** -ln P(word | previous) with the unigram backoff, as the tap decoder's; an extra word's own cost when lower. */
    private fun lmCost(id: Int, previous: Int, extras: ExtraWords?): Double {
        if (id >= model.words) {
            val prefix = id / model.words - 1
            val head = elision!!.heads[prefix]
            val word = id % model.words
            return (if (head >= 0) model.languageCost(previous, head) else 0.0) + model.unigramCost(word) +
                parameters.joinedCost(prefix) + if (prefix == 0 && elision.looksPlural(word)) parameters.lPluralCost else 0.0
        }
        if (id >= 0) return model.languageCost(previous, id)
        val n = -1 - id
        var own = 0.92 + extras!!.costs[n]
        // A contraction is as much likelier after the word before as its first word is.
        val head = extras.heads[n]
        if (head >= 0 && previous >= 0) {
            val alone = 0.92 + model.unigramCost(head)
            val pair = model.pairCost(previous, head)
            own += (if (pair >= 0) pair else alone + parameters.contractionMissingPair) - alone
        }
        val index = extras.modelIndex[n]
        return if (index >= 0) min(own, model.languageCost(previous, index)) else own
    }

    /** The grid's letter keys in pitches, and which keys each of the model's letters types through: its own,
     * else its unaccented letter's (é on e), else the keys a person swipes for it (ß on s, œ on o and e); the
     * apostrophe has none and is skipped. */
    private inner class Keys(grid: KeyGrid) {
        val x: DoubleArray; val y: DoubleArray
        private val firstKey = IntArray(model.alphabet + 1) { MISSING }
        private val secondKey = IntArray(model.alphabet + 1) { -1 }
        val codesOfKey: Array<IntArray>
        init {
            val letters = grid.centres.keys.filter { it != '\'' }.sorted()
            x = DoubleArray(letters.size) { grid.centres.getValue(letters[it]).x / grid.pitchX }
            y = DoubleArray(letters.size) { grid.centres.getValue(letters[it]).y / grid.pitchY }
            val index = HashMap<Char, Int>().apply { letters.forEachIndexed { i, c -> put(c, i) } }
            val byKey = Array(letters.size) { ArrayList<Int>() }
            for (code in 1..model.alphabet) {
                if (code == model.apostrophe) { firstKey[code] = SKIP; continue }
                val c = model.character(code)
                val own = index[c] ?: index[model.character(model.bases[code])]
                val keysOf = if (own != null) listOf(own) else spelled(c).map { index[it] ?: -1 }
                if (keysOf.isEmpty() || keysOf.any { it < 0 }) continue
                firstKey[code] = keysOf[0]
                if (keysOf.size > 1) secondKey[code] = keysOf[1]
                byKey[keysOf[0]].add(code)
            }
            codesOfKey = Array(letters.size) { byKey[it].toIntArray() }
        }
        val size get() = x.size
        fun skips(code: Int) = firstKey[code] == SKIP
        fun first(code: Int) = firstKey[code]
        fun second(code: Int) = secondKey[code]
        fun last(code: Int) = if (secondKey[code] >= 0) secondKey[code] else firstKey[code]
    }

    /** The finger's path in pitches without repeated points, resampled, its shape, and where it turned or paused. */
    private class Gesture(val rawX: DoubleArray, val rawY: DoubleArray, val rawCount: Int, val length: Double,
                          val pointsX: DoubleArray, val pointsY: DoubleArray, val shapeX: DoubleArray, val shapeY: DoubleArray,
                          val evidenceX: DoubleArray, val evidenceY: DoubleArray, val strength: DoubleArray, val timed: Boolean) {
        val evidenceCount get() = strength.size
        companion object {
            fun of(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, pitchX: Double, pitchY: Double, p: Parameters): Gesture? {
                val t = times?.takeIf { it.size >= count }
                val rawX = DoubleArray(count); val rawY = DoubleArray(count); val stamps = DoubleArray(count)
                var n = 0; var length = 0.0
                for (i in 0 until count) {
                    val vx = xs[i] / pitchX; val vy = ys[i] / pitchY
                    if (n > 0) {
                        val step = hypot(vx - rawX[n - 1], vy - rawY[n - 1])
                        if (step <= 1e-4) continue
                        length += step
                    }
                    rawX[n] = vx; rawY[n] = vy
                    // A still finger sends no points: the time it stayed goes to the next one's step.
                    if (t != null) stamps[n] = if (n == 0) t[i] else max(t[i], stamps[n - 1])
                    n++
                }
                if (n < 2 || length <= 0) return null
                val px = DoubleArray(p.samples); val py = DoubleArray(p.samples)
                resample(rawX, rawY, n, length, px, py)
                val (sx, sy) = normalized(px, py)
                val timed = t != null && stamps[n - 1] - stamps[0] > 0.02
                val evidence = evidence(rawX, rawY, n, if (timed) stamps else null, length, p)
                return Gesture(rawX, rawY, n, length, px, py, sx, sy, evidence[0], evidence[1], evidence[2], timed)
            }
        }
    }

    companion object {
        /** A common English contraction's cost (-ln P), about a word ranked 1,500th: Google Books splits them. */
        const val CONTRACTION_COST = 7.5
        /** One of your own words, as the tap decoder scores it. */
        const val OWN_WORD_COST = 11.0
        private val commonestContractions = setOf("i'm", "don't", "it's", "i'll", "can't", "that's", "didn't", "you're", "i've", "doesn't")
        private val commonContractions = setOf("isn't", "there's", "let's", "won't", "what's", "he's", "she's", "wasn't", "i'd", "we're",
            "they're", "haven't", "couldn't", "wouldn't", "aren't", "you'll", "we'll", "shouldn't", "you've")
        /** An English contraction's cost by how often a chat uses it: the commonest like a word ranked about 300th,
         * common ones at [CONTRACTION_COST], the rest ("he'll", "ma'am") about 10,000th. */
        fun costOfContraction(word: String): Double = when (word.lowercase()) {
            in commonestContractions -> CONTRACTION_COST - 1.5
            in commonContractions -> CONTRACTION_COST
            else -> CONTRACTION_COST + 2
        }

        private const val SKIP = -1
        /** The most keys the network's path scores a word on. */
        private const val DEPTH = 63
        /** How near, across and down, a path lifts to where it went down, and how long it is at most (both in key
         * pitches), to be read without the network. */
        private const val WOBBLE_END = 0.6
        private const val WOBBLE_LENGTH = 5.0
        private const val MISSING = -2

        /** The letters a person swipes through for one without a key (iPhone has none for them). */
        private fun spelled(c: Char): List<Char> = when (c) {
            'ß' -> listOf('s')
            'œ' -> listOf('o', 'e')
            'æ' -> listOf('a', 'e')
            else -> Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull()?.takeIf { it != c }?.let(::listOf) ?: emptyList()
        }

        private fun hypot(dx: Double, dy: Double) = sqrt(dx * dx + dy * dy)

        /** The keys within [radius] of the point, nearest first, at most [limit], with their squared
         * distances; the nearest two however far. */
        private fun nearest(keys: Keys, px: Double, py: Double, radius: Double, limit: Int): List<Pair<Int, Double>> {
            val sorted = (0 until keys.size).map { it to (keys.x[it] - px).let { d -> d * d } + (keys.y[it] - py).let { d -> d * d } }
                .sortedBy { it.second }
            val found = sorted.take(limit).filter { it.second <= radius * radius }
            return if (found.size < 2) sorted.take(min(2, limit)) else found
        }

        fun distanceToPolyline(px: Double, py: Double, lx: DoubleArray, ly: DoubleArray, count: Int): Double {
            var best = Double.POSITIVE_INFINITY
            for (i in 1 until count) {
                val ax = lx[i - 1]; val ay = ly[i - 1]
                val dx = lx[i] - ax; val dy = ly[i] - ay
                val span = dx * dx + dy * dy
                var t = if (span > 0) ((px - ax) * dx + (py - ay) * dy) / span else 0.0
                t = t.coerceIn(0.0, 1.0)
                val ex = px - (ax + t * dx); val ey = py - (ay + t * dy)
                best = min(best, ex * ex + ey * ey)
            }
            return sqrt(best)
        }

        /** The first [count] points of a line [length] long, evenly spaced along it into the outputs, first and last included. */
        fun resample(lx: DoubleArray, ly: DoubleArray, count: Int, length: Double, outX: DoubleArray, outY: DoubleArray) {
            val samples = outX.size
            outX[0] = lx[0]; outY[0] = ly[0]
            outX[samples - 1] = lx[count - 1]; outY[samples - 1] = ly[count - 1]
            if (samples <= 2) return
            val step = length / (samples - 1)
            var segment = 0
            var walked = 0.0
            var span = hypot(lx[min(1, count - 1)] - lx[0], ly[min(1, count - 1)] - ly[0])
            for (i in 1 until samples - 1) {
                val target = step * i
                while (walked + span < target && segment < count - 2) {
                    walked += span
                    segment++
                    span = hypot(lx[segment + 1] - lx[segment], ly[segment + 1] - ly[segment])
                }
                val b = min(segment + 1, count - 1)
                val t = if (span > 0) ((target - walked) / span).coerceIn(0.0, 1.0) else 0.0
                outX[i] = lx[segment] + t * (lx[b] - lx[segment]); outY[i] = ly[segment] + t * (ly[b] - ly[segment])
            }
        }

        /** Centroid, and the scale that makes the bounding box's longer side 1. */
        private fun frame(xs: DoubleArray, ys: DoubleArray): DoubleArray {
            var sx = 0.0; var sy = 0.0
            var minX = Double.POSITIVE_INFINITY; var maxX = Double.NEGATIVE_INFINITY
            var minY = Double.POSITIVE_INFINITY; var maxY = Double.NEGATIVE_INFINITY
            for (i in xs.indices) {
                sx += xs[i]; sy += ys[i]
                minX = min(minX, xs[i]); maxX = max(maxX, xs[i]); minY = min(minY, ys[i]); maxY = max(maxY, ys[i])
            }
            val side = max(maxX - minX, maxY - minY)
            return doubleArrayOf(sx / xs.size, sy / xs.size, if (side > 1e-6) 1 / side else 1.0)
        }

        private fun normalized(xs: DoubleArray, ys: DoubleArray): Pair<DoubleArray, DoubleArray> {
            val (cx, cy, scale) = frame(xs, ys).let { Triple(it[0], it[1], it[2]) }
            return DoubleArray(xs.size) { (xs[it] - cx) * scale } to DoubleArray(ys.size) { (ys[it] - cy) * scale }
        }

        /** Mean squared distance between the gesture's normalized shape and the template's. */
        private fun shapeDistance(sx: DoubleArray, sy: DoubleArray, tx: DoubleArray, ty: DoubleArray): Double {
            val f = frame(tx, ty)
            var total = 0.0
            for (i in sx.indices) {
                val dx = sx[i] - (tx[i] - f[0]) * f[2]; val dy = sy[i] - (ty[i] - f[1]) * f[2]
                total += dx * dx + dy * dy
            }
            return total / sx.size
        }

        private fun meanSquaredDistance(ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray): Double {
            var total = 0.0
            for (i in ax.indices) { val dx = ax[i] - bx[i]; val dy = ay[i] - by[i]; total += dx * dx + dy * dy }
            return total / ax.size
        }

        /** Dynamic time warping of two equally long point lists within a band, symmetric steps (a diagonal step
         * counts twice), as a mean squared distance. */
        private fun warpedDistance(ax: DoubleArray, ay: DoubleArray, bx: DoubleArray, by: DoubleArray, band: Int,
                                   rowA: DoubleArray, rowB: DoubleArray): Double {
            val n = ax.size
            var prev = rowA; var cur = rowB
            prev.fill(Double.POSITIVE_INFINITY)
            for (i in 0 until n) {
                cur.fill(Double.POSITIVE_INFINITY)
                val lo = max(0, i - band); val hi = min(n - 1, i + band)
                for (j in lo..hi) {
                    val dx = ax[i] - bx[j]; val dy = ay[i] - by[j]
                    val c = dx * dx + dy * dy
                    var best = if (i == 0 && j == 0) 2 * c else Double.POSITIVE_INFINITY
                    if (i > 0 && j > 0) best = min(best, prev[j - 1] + 2 * c)
                    if (i > 0) best = min(best, prev[j] + c)
                    if (j > 0) best = min(best, cur[j - 1] + c)
                    cur[j] = best
                }
                val swap = prev; prev = cur; cur = swap
            }
            return prev[n - 1] / (2 * n)
        }

        /** The path's turns and pauses in order along it, as [x, y, strength] arrays: the path is read every
         * [Parameters.evidenceStep] pitches; a point scores by how sharply the path turns there and how long the
         * finger took over it against the rest of the swipe; the strongest at least [Parameters.evidenceSpacing]
         * apart, away from the ends, count. */
        private fun evidence(rawX: DoubleArray, rawY: DoubleArray, rawCount: Int, times: DoubleArray?, length: Double, p: Parameters): Array<DoubleArray> {
            val none = arrayOf(DoubleArray(0), DoubleArray(0), DoubleArray(0))
            val count = (length / p.evidenceStep).toInt() + 1
            if (count < 5) return none
            val px = DoubleArray(count); val py = DoubleArray(count)
            resample(rawX, rawY, rawCount, length, px, py)
            val step = length / (count - 1)
            val score = DoubleArray(count)
            val k = max(1, (p.turnWindow / step).roundToInt())
            if (count > 2 * k) for (i in k until count - k) {
                val ax = px[i] - px[i - k]; val ay = py[i] - py[i - k]
                val bx = px[i + k] - px[i]; val by = py[i + k] - py[i]
                val angle = atan2(abs(ax * by - ay * bx), ax * bx + ay * by) * 180 / Math.PI
                score[i] = ((angle - p.turnFrom) / (p.turnFull - p.turnFrom)).coerceIn(0.0, 1.0)
            }
            val guard = ceil(p.evidenceGuard / step).toInt()
            if (count <= 2 * guard + 1) return none
            if (times != null) {
                // The time at each point read, from the raw points' times along the path.
                val at = DoubleArray(count)
                var segment = 0
                var walked = 0.0
                var span = hypot(rawX[1] - rawX[0], rawY[1] - rawY[0])
                for (i in 0 until count) {
                    val target = step * i
                    while (walked + span < target && segment < rawCount - 2) {
                        walked += span
                        segment++
                        span = hypot(rawX[segment + 1] - rawX[segment], rawY[segment + 1] - rawY[segment])
                    }
                    val t = if (span > 0) ((target - walked) / span).coerceIn(0.0, 1.0) else 0.0
                    at[i] = times[segment] + t * (times[min(segment + 1, rawCount - 1)] - times[segment])
                }
                val w = max(1, (p.dwellWindow / step).roundToInt())
                val perPitch = DoubleArray(count) {
                    val lo = max(0, it - w); val hi = min(count - 1, it + w)
                    (at[hi] - at[lo]) / (step * (hi - lo))
                }
                val middle = perPitch.copyOfRange(guard, count - guard).also { it.sort() }
                val median = middle[middle.size / 2]
                if (median > 0) {
                    val from = ln(p.dwellFrom); val full = ln(p.dwellFull)
                    for (i in guard until count - guard) if (perPitch[i] > 0) {
                        val dwell = ((ln(perPitch[i] / median) - from) / (full - from)).coerceIn(0.0, 1.0)
                        score[i] = max(score[i], dwell)
                    }
                }
            }
            // The strongest first, each keeping its neighbours within the spacing out.
            val spacing = max(1, (p.evidenceSpacing / step).roundToInt())
            val order = (guard until count - guard).filter { score[it] >= p.evidenceFloor }
                .sortedWith(compareByDescending<Int> { score[it] }.thenBy { it })
            val taken = ArrayList<Int>()
            for (i in order) if (taken.all { abs(it - i) >= spacing }) taken.add(i)
            taken.sort()
            return arrayOf(DoubleArray(taken.size) { px[taken[it]] }, DoubleArray(taken.size) { py[taken[it]] },
                DoubleArray(taken.size) { score[taken[it]] })
        }

        /** Nats for how well a word's keys (the first [m] of [kx], [ky], in pitches) account for the path's
         * turns and pauses, in order: an edit distance where a key accounts for the ones near it, a turn or
         * pause no key accounts for costs by its strength, and a key with none costs [Parameters.cornerKeyCost]
         * where the word turns, [straightKey] where it goes straight on (when the path has
         * times). The first and last keys cost nothing without one. */
        private fun evidenceCost(kx: DoubleArray, ky: DoubleArray, m: Int, g: Gesture, p: Parameters,
                                 rowA: DoubleArray, rowB: DoubleArray, straightKey: Double = p.straightKeyCost): Double {
            val n = g.evidenceCount
            if (m < 2) return 0.0
            val reach = p.evidenceReach * p.evidenceReach
            val spread = 2 * p.evidenceSigma * p.evidenceSigma
            val straight = cos(p.straightAngle * Math.PI / 180)
            fun missing(i: Int): Double {
                if (i <= 0 || i >= m - 1) return 0.0
                val ax = kx[i] - kx[i - 1]; val ay = ky[i] - ky[i - 1]
                val bx = kx[i + 1] - kx[i]; val by = ky[i + 1] - ky[i]
                val la = hypot(ax, ay); val lb = hypot(bx, by)
                if (la <= 1e-6 || lb <= 1e-6) return 0.0
                val goesStraight = (ax * bx + ay * by) / (la * lb) >= straight
                return if (goesStraight) (if (g.timed) straightKey else 0.0) else p.cornerKeyCost
            }
            fun accounts(i: Int, j: Int): Double {
                val dx = kx[i] - g.evidenceX[j]; val dy = ky[i] - g.evidenceY[j]
                val d = dx * dx + dy * dy
                return if (d <= reach) d / spread else Double.POSITIVE_INFINITY
            }
            fun unexplained(j: Int) = p.unexplainedCost * g.strength[j]
            // Row i: keys 0..i placed; column j: the first j turns and pauses read.
            var prev = rowA; var cur = rowB
            prev[0] = 0.0
            for (j in 0 until n) prev[j + 1] = prev[j] + min(unexplained(j), accounts(0, j))
            for (i in 1 until m) {
                val skip = missing(i)
                cur[0] = prev[0] + skip
                for (j in 0 until n) {
                    val near = accounts(i, j)
                    var best = prev[j + 1] + skip
                    best = min(best, prev[j] + near)
                    best = min(best, cur[j] + min(unexplained(j), near))
                    cur[j + 1] = best
                }
                val swap = prev; prev = cur; cur = swap
            }
            return prev[n]
        }
    }

    private class IntList {
        private var data = IntArray(256)
        var size = 0; private set
        fun add(v: Int) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
        operator fun get(i: Int) = data[i]
    }
    private class DoubleList {
        private var data = DoubleArray(256)
        var size = 0; private set
        fun add(v: Double) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = v }
        operator fun get(i: Int) = data[i]
    }
}

/** What a swipe reads as for one language, as the keyboard offers it: [SwipeDecoder]'s readings of the
 * model, English's contractions and your own words, with the network once it is loaded ([SwipeNet.shared]),
 * ranked with a rare name costing more. [prepare] on the
 * main thread before a swipe; [decode] and [ranked] may then run on any thread. */
internal class SwipeReader(private val spatial: SpatialDecoder) {
    val model get() = spatial.model
    private val decoder = SwipeDecoder(spatial.model)
    private var builtFrom: PersonalWords? = null
    private var built = false

    /** Swear words as Suggest swear words says, and the extra words again when your own words changed. */
    fun prepare(swears: Boolean) {
        decoder.swears = swears
        decoder.net = SwipeNet.shared
        val personal = spatial.personal
        if (built && personal === builtFrom) return
        built = true; builtFrom = personal
        val words = (if (model.language == "en") contractions.map { SwipeDecoder.ExtraWords.Word(it, SwipeDecoder.costOfContraction(it), true) }
            else emptyList()) + personal?.words.orEmpty().map { SwipeDecoder.ExtraWords.Word(it, SwipeDecoder.OWN_WORD_COST) }
        decoder.extra = if (words.isEmpty()) null else SwipeDecoder.ExtraWords(model, words)
    }

    fun decode(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, limit: Int) =
        decoder.read(xs, ys, times, count, grid, previous, limit)

    /** The readings best first once a rare name or abbreviation costs [NAME_COST] more (iPhone's `SwipeTyping.ranked`):
     * the model's lowercase list holds names ("kent", "ut") a loose swipe of a common word could read as, and they
     * would go in capitalised mid-sentence. Common ones ("john", "york") and your own words cost nothing more, and nor
     * does any in English, whose model holds SCOWL's names at their own counts (benchmark/typing/README.md › Swipe typing). */
    fun ranked(candidates: List<SwipeDecoder.Candidate>): List<String> = costed(candidates).map { it.text }

    /** One swipe's readings, best first, and the word list [by] which they were read. */
    class Reading(val words: List<String>, val by: SwipeReader)

    /** What the lift (and the preview) reads. With [other], the second typing language's list, both read the path, and
     * [other]'s words are taken when its best one fits clearly better: a first word can so be in either language. */
    fun read(xs: DoubleArray, ys: DoubleArray, times: DoubleArray?, count: Int, grid: KeyGrid, previous: String?, other: SwipeReader?): Reading {
        fun SwipeReader.costed() = costed(decode(xs, ys, times, count, grid, previous, 8).candidates)
        val mine = costed()
        val theirs = other?.costed()?.takeIf { it.isNotEmpty() && (mine.isEmpty() || it[0].cost + OTHER_LANGUAGE_COST < mine[0].cost) }
        return if (theirs != null) Reading(theirs.map { it.text }, other) else Reading(mine.map { it.text }, this)
    }

    private fun costed(candidates: List<SwipeDecoder.Candidate>): List<SwipeDecoder.Candidate> {
        fun rareName(text: String): Boolean {
            // German's capitals list marks its nouns, not names, and English's names are words at their own counts.
            if (model.language == "de" || model.language == "en") return false
            if (text != text.lowercase() || text.length < 2 || (model.capitals?.percent(text) ?: -1) < 95) return false
            if (spatial.personal?.owns(text) == true) return false
            val i = model.index(text)
            return i < 0 || model.unigramCost(i) > COMMON_NAME_COST
        }
        return candidates.map { if (rareName(it.text)) it.copy(cost = it.cost + NAME_COST) else it }.sortedBy { it.cost }
    }

    /** One of the few thousand words people use most ("non", "été"), not a rare one the model also holds ("ere"). */
    fun common(text: String) = model.cost(text.lowercase(), null)?.let { it <= COMMON_WORD_COST } ?: false

    companion object {
        const val NAME_COST = 4.0
        /** How much better the other language's word must fit, so a word both lists hold never switches. */
        const val OTHER_LANGUAGE_COST = 1.0
        const val COMMON_WORD_COST = 10.0
        /** About the model's 2,500th word. */
        const val COMMON_NAME_COST = 10.0
        /** English contractions the tap decoder fixes or offers (iPhone's `AutocorrectEngine.englishContractions`). */
        val contractions: List<String> = (englishFixes.values.filter { '\'' in it } + TypingWord.suggestOnly.values).distinct().sorted()
    }
}
