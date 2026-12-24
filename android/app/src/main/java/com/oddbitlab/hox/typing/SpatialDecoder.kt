package com.oddbitlab.hox.typing

import java.text.Normalizer
import java.util.Locale

/** Positions are all in the same layout coordinates. The IME supplies measured key centres;
 * the replay supplies the original test layout, not a guessed phone screen size. */
internal data class KeyPoint(val x: Double, val y: Double)
/** The space bar's keycap, in the same coordinates as the key centres. */
internal data class KeyRect(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val centreY get() = (top + bottom) / 2
}
/** `space` is the space bar's keycap, or null when unknown: then a tap on the bottom letter row
 * is never read as a missed space. [plane] is the keys as Labs › Keyboard › Adaptive touch learns them, when the
 * keyboard draws them; [bottomY] stays the drawn bottom row's when Adaptive touch moves the centres. */
internal class KeyGrid @JvmOverloads constructor(val centres: Map<Char, KeyPoint>, val pitchX: Double, val pitchY: Double,
                                                 val space: KeyRect? = null, val plane: TouchPlane? = null,
                                                 val bottomY: Double = centres.values.maxOf { it.y }) {
    /** How far a tap strays sideways from its key's centre, one standard deviation. */
    val spreadX get() = pitchX * .29
    // R1's reference pitch is 39.5 × 56. Scale its split prior with shorter rows down to the
    // Android 2%-omission prior (3.9 nats); 5.0 keeps missed spaces resolvable in EN and FR
    // without over-splitting unseen compounds.
    private val referenceY = pitchX * (56.0 / 39.5)
    val verticalSpread = .26 * maxOf(pitchY, referenceY)
    private val rowScale = minOf(1.0, pitchY / referenceY)
    val missedSpaceCost = maxOf(3.9, 5.0 * rowScale * rowScale)
}
internal class SpatialDecoder(val model: TypingModel) {
    /** Your own words (`PersonalWords`), read beside the model's; null or empty without any. */
    @Volatile var personal: PersonalWords? = null
    /** Keyboard › Swipe typing's reader for this language, made at the first swipe. */
    val swipe by lazy { SwipeReader(this) }
    /** `spaceCost`: what reading this tap as a space the finger missed costs when it landed on
     * the bottom row's upper half, or infinity (`spaceTapCost`). `barCost`: the same for a tap on the bottom row's lower
     * half over the bar, dearer the higher it lands (Labs › Keyboard › Letters over the space bar as spaces). */
    class Tap(val cost: DoubleArray, val choices: IntArray, val belowLetters: Boolean, val missedSpaceCost: Double,
              val spaceCost: Double = Double.POSITIVE_INFINITY, val barCost: Double = Double.POSITIVE_INFINITY)
    data class Reading(val text: String, val cost: Double, val frequency: Int)
    data class Decision(val replace: String?, val readings: List<Reading>)
    // Google Books English has richer word pairs; these are the shared iOS R1 weights.
    internal val lmWeight = if (model.language == "en") 1.5 else 1.25
    // Spanish's many one- and two-letter words ("a", "es", "va") make a letter read as a space too
    // cheap a split ("vaxes" -> "va es"): there, only a tap below the letters is one.
    private val spaceTapCost = if (model.language == "es") Double.POSITIVE_INFINITY else 5.0
    /** The direct-key costs a score derives its accented-letter costs from. They are read only inside one call, so one
     * scratch array per thread replaces the copy every tap used to make; Tap's own arrays stay immutable per call. */
    private val rawScores = object : ThreadLocal<DoubleArray>() {
        override fun initialValue() = DoubleArray(model.alphabet + 1)
    }
    /** A tap at (x, y) on [grid]'s keys. [loosening] widens both spreads (Labs › Keyboard › Looser fast taps, [FastTaps]):
     * 1 reads the tap as always. */
    fun score(grid: KeyGrid, x: Double, y: Double, loosening: Double = 1.0): Tap {
        val costs = DoubleArray(model.alphabet + 1) { Double.POSITIVE_INFINITY }
        val raw = rawScores.get() ?: DoubleArray(model.alphabet + 1).also { rawScores.set(it) }
        raw.fill(Double.POSITIVE_INFINITY)
        val sx = grid.spreadX * loosening
        val sy = grid.verticalSpread * loosening
        for ((c, p) in grid.centres) {
            val code = model.code(c)
            if (code == 0) continue
            val dx = (x - p.x) / sx
            val dy = (y - p.y) / sy
            raw[code] = .5 * (dx * dx + dy * dy)
        }
        val min = raw.min()
        // An accented letter also comes from its base letter's key, even when it has a key of its
        // own (ä from a on QWERTZ, ñ from n): whichever is cheaper, as iOS reads it.
        for (i in 1 until costs.size) {
            val base = model.bases[i]
            if (base != i && raw[base].isFinite()) costs[i] = minOf(raw[i], raw[base] + ACCENT_COST)
            else if (!raw[i].isFinite()) {
                val fallback = when (model.character(i)) {
                    'ß' -> model.code('s')
                    'œ' -> model.code('o')
                    'æ' -> model.code('a')
                    else -> 0
                }
                if (fallback != 0 && raw[fallback].isFinite()) costs[i] = raw[fallback] + ACCENT_COST
            } else costs[i] = raw[i]
        }
        for (i in 1 until costs.size) costs[i] -= min
        var count = 0
        for (i in 1 until costs.size) if (costs[i] <= MAX_TAP_COST) count++
        val choices = IntArray(count)
        var size = 0
        for (i in 1 until costs.size) if (costs[i] <= MAX_TAP_COST) choices[size++] = i
        // At most a handful of keys are close enough; insertion sort keeps the old stable ordering without boxing them.
        for (i in 1 until size) {
            val choice = choices[i]
            val cost = costs[choice]
            var at = i - 1
            while (at >= 0 && costs[choices[at]] > cost) {
                choices[at + 1] = choices[at]
                at--
            }
            choices[at + 1] = choice
        }
        return Tap(costs, choices, y > grid.bottomY, grid.missedSpaceCost, spaceCost(grid, x, y), barCost(grid, x, y))
    }

    // A tap below the bottom letter row's centre, over the space bar, read as a space the thumb missed: the omitted
    // space's cost, and [BAR_WEIGHT] times how much likelier the row than the bar the tap was on top (none at the bar),
    // so a tap just under the key's centre stays its letter and one at its lower edge reads as the space.
    private fun barCost(grid: KeyGrid, x: Double, y: Double): Double {
        val bar = grid.space ?: return Double.POSITIVE_INFINITY
        val slack = grid.pitchX / 2
        if (bar.right <= bar.left || x < bar.left - slack || x > bar.right + slack || y <= grid.bottomY) return Double.POSITIVE_INFINITY
        val toBar = (y - bar.centreY) / grid.verticalSpread
        val toRow = (y - grid.bottomY) / grid.verticalSpread
        return grid.missedSpaceCost + BAR_WEIGHT * maxOf(0.0, .5 * (toBar * toBar - toRow * toRow))
    }

    // A tap on the bottom letter row's upper half, above the space bar, read as a space the
    // finger missed ("ofbthe"): the more likely the row than the bar, the dearer.
    private fun spaceCost(grid: KeyGrid, x: Double, y: Double): Double {
        val bar = grid.space ?: return Double.POSITIVE_INFINITY
        val slack = grid.pitchX / 2
        if (!spaceTapCost.isFinite() || bar.right <= bar.left || x < bar.left - slack || x > bar.right + slack ||
            y <= grid.bottomY - grid.pitchY / 2 || y > grid.bottomY) return Double.POSITIVE_INFINITY
        val toBar = (y - bar.centreY) / grid.verticalSpread
        val toRow = (y - grid.bottomY) / grid.verticalSpread
        return spaceTapCost + SPACE_TAP_WEIGHT * maxOf(0.0, .5 * (toBar * toBar - toRow * toRow))
    }

    /** How much likelier the space bar than the bottom letter row a space tap at (x, y) was, in nats
     * (0 when the row is likelier); infinity when the bar is unknown or the tap isn't above it. */
    fun rowCost(grid: KeyGrid, x: Double, y: Double): Double {
        val bar = grid.space ?: return Double.POSITIVE_INFINITY
        val slack = grid.pitchX / 2
        if (bar.right <= bar.left || x < bar.left - slack || x > bar.right + slack) return Double.POSITIVE_INFINITY
        val toBar = (y - bar.centreY) / grid.verticalSpread
        val toRow = (y - grid.bottomY) / grid.verticalSpread
        return maxOf(0.0, .5 * (toRow * toRow - toBar * toBar))
    }

    /** One word in place of two, where the space between them was tapped for a letter on the row
     * above ("deli ate" -> "delicate"): the likeliest reading of all the taps, the space read as a
     * letter, when it beats the two words as they read by the margin and the space tap was near
     * enough the row (`reach`, from `rowCost`). Null to keep both. Lowercase spellings. */
    fun merge(first: String, firstTaps: List<Tap>, space: Tap, reach: Double, second: String, secondTaps: List<Tap>,
              previous: Int, firstValid: Boolean, secondValid: Boolean, swears: Boolean): String? {
        if (reach > MERGE_REACH || first.isEmpty() || second.isEmpty() || firstTaps.size != first.length ||
            secondTaps.size != second.length || (first + second).any { model.code(it) == 0 || it == '\'' }) return null
        val taps = firstTaps + space + secondTaps
        // Each word as space would leave it: as typed, or its likeliest reading ("i dkdnt" is "I didn't").
        fun reading(spelling: String, from: Int, before: Int, valid: Boolean): Pair<Double, Int> {
            val typed = model.index(spelling)
            var spatial = 0.0
            for (i in spelling.indices) spatial += taps[from + i].cost[model.code(spelling[i])]
            var best = spatial + lmWeight * (if (typed >= 0) model.languageCost(before, typed) else if (valid) 15.0 else 22.0)
            var word = typed
            for (f in search(taps, from, from + spelling.length, 1, swears, before).sortedWith(spatialOrder).take(3)) {
                val cost = f.cost + lmWeight * model.languageCost(before, f.word)
                if (cost < best) { best = cost; word = f.word }
            }
            return best to word
        }
        val (firstCost, firstWord) = reading(first, 0, previous, firstValid)
        val split = firstCost + reading(second, first.length + 1, firstWord, secondValid).first
        if (!split.isFinite()) return null
        var best = -1
        var bestCost = Double.POSITIVE_INFINITY
        for (f in search(taps, 0, taps.size, 1, swears, previous).sortedWith(spatialOrder).take(3)) {
            if (model.length(f.word) <= maxOf(first.length, second.length) ||
                model.neverSuggest.blocksFollowing(f.word, swears, previous)) continue
            val cost = f.cost + lmWeight * model.languageCost(previous, f.word) + reach
            if (cost < bestCost) { best = f.word; bestCost = cost }
        }
        if (best < 0) return null
        return if (split - bestCost >= if (firstValid && secondValid) 7.0 else 2.0) model.text(best) else null
    }

    private class State(val lo: Int, val hi: Int, val tap: Int, val edits: Int, val cost: Double,
                        val adjDel: Boolean = false)
    private data class Found(val word: Int, val cost: Double)
    // Keep at most 48 promising prefixes at each spelling depth. One extra, missing or
    // transposed letter is possible; an untyped apostrophe costs nothing.
    // The words of [lexicon] (the model unless given) the taps from..end read as. Only the model's
    // words are checked against the never-suggest list: your own words are yours to offer.
    // Keep zero-edit paths separate from edited ones so cheap insertions cannot evict
    // diagonal substitutions before they finish. Keep deletions of a tap beside its neighbour
    // key separate too, leaving far-away deletions in the edited beam so elisions stay intact.
    // On cost ties, prefer states further along the taps so skipping a repeated double-tap is
    // not displaced by earlier insertions.
    private fun prune(layer: ArrayList<State>) {
        layer.sortWith(beamOrder)
        var zero = 0
        var edited = 0
        var adjacentDel = 0
        var write = 0
        for (i in 0 until layer.size) {
            val s = layer[i]
            val keep = when {
                s.edits == 0 -> zero < 48
                s.adjDel -> adjacentDel < ADJACENT_DEL_BEAM
                else -> edited < 48
            }
            if (keep) {
                when {
                    s.edits == 0 -> zero++
                    s.adjDel -> adjacentDel++
                    else -> edited++
                }
                layer[write++] = s
            }
        }
        if (write < layer.size) layer.subList(write, layer.size).clear()
    }

    private fun search(taps: List<Tap>, from: Int, end: Int, edits: Int, swears: Boolean, previous: Int,
                       lexicon: Lexicon = model): List<Found> {
        val depthLimit = end - from + edits + 2
        val context = model.neverSuggest.restrictedContext(previous)
        val own = lexicon === model
        val layers = Array(depthLimit + 1) { ArrayList<State>() }
        layers[0].add(State(0, lexicon.size, from, 0, 0.0))
        val found = HashMap<Int, Double>()
        // Dropping a clearly aimed, distinct tap needs more evidence than dropping a repeat or a
        // tap between keys. Accents share their physical key.
        val adjacent = BooleanArray(end - from)
        val extraTap = DoubleArray(end - from) { i ->
            val t = from + i
            val code = taps[t].choices.firstOrNull() ?: return@DoubleArray EDIT_COST
            val key = model.bases[code]
            val prevKey = if (t - 1 >= from && taps[t - 1].choices.isNotEmpty()) model.bases[taps[t - 1].choices[0]] else 0
            val nextKey = if (t + 1 < end && taps[t + 1].choices.isNotEmpty()) model.bases[taps[t + 1].choices[0]] else 0
            if (prevKey == key || nextKey == key) {
                adjacent[i] = true
                return@DoubleArray EDIT_COST
            }
            val nearAdjacent = (prevKey != 0 && taps[t].cost[prevKey] <= ADJACENT_TAP_COST) ||
                (nextKey != 0 && taps[t].cost[nextKey] <= ADJACENT_TAP_COST)
            adjacent[i] = nearAdjacent
            val gap = taps[t].choices.firstOrNull { model.bases[it] != key }?.let { taps[t].cost[it] } ?: MAX_TAP_COST
            EDIT_COST + minOf(if (nearAdjacent) ADJACENT_GAP_CAP else 4.0, gap)
        }
        for (d in 0..depthLimit) {
            val layer = layers[d]
            if (layer.size > 48) prune(layer)
            var i = 0
            while (i < layer.size) {
                val s = layer[i++]
                if (s.tap == end && lexicon.length(s.lo) == d && (!own || !model.neverSuggest.blocks(s.lo, swears, context)) &&
                    s.cost < (found[s.lo] ?: Double.POSITIVE_INFINITY))
                    found[s.lo] = s.cost
                if (d == depthLimit) continue
                fun push(c: Int, next: Int, e: Int, cost: Double, adjDel: Boolean = s.adjDel) {
                    val child = lexicon.child(s.lo, s.hi, d, c)
                    if (child != 0L) layers[d + 1].add(State((child ushr 32).toInt(), child.toInt(), next, e, cost, adjDel))
                }
                val t = s.tap
                if (t < end) for (c in taps[t].choices) push(c, t + 1, s.edits, s.cost + taps[t].cost[c])
                if (d > 0 && model.apostrophe != 0) push(model.apostrophe, t, s.edits, s.cost)
                if (s.edits >= edits) continue
                for (c in 1..model.alphabet) if (c != model.apostrophe) push(c, t, s.edits + 1, s.cost + EDIT_COST, false)
                if (t < end) layer.add(State(s.lo, s.hi, t + 1, s.edits + 1, s.cost + extraTap[t - from], adjacent[t - from]))
                if (t + 1 >= end || d + 2 > depthLimit) continue
                val first = taps[t + 1]; val second = taps[t]
                for (ai in 0 until minOf(3, first.choices.size)) {
                    val a = first.choices[ai]; val r = lexicon.child(s.lo, s.hi, d, a)
                    if (r == 0L) continue
                    for (bi in 0 until minOf(3, second.choices.size)) {
                        val b = second.choices[bi]; if (b == a) continue
                        val child = lexicon.child((r ushr 32).toInt(), r.toInt(), d + 1, b)
                        if (child != 0L) layers[d+2].add(State((child ushr 32).toInt(), child.toInt(), t+2,
                            s.edits+1, s.cost + first.cost[a] + second.cost[b] + 5, s.adjDel))
                    }
                }
            }
        }
        return found.map { Found(it.key, it.value) }
    }

    /** [letterSpaces]: Labs › Keyboard › Letters over the space bar as spaces (#3233), which also reads several bottom-row
     * taps over the bar in one word as spaces, and one ending it ([spaceTapReading]). [shifted]: Labs › Keyboard › Whole
     * word one key off (#3378), the word's taps each moved by one key ([ShiftedHand.taps]), asked for only for a spelling
     * no dictionary knows; null leaves them out. */
    fun decide(typed: String, taps: List<Tap>, previous: Int, swears: Boolean, letterSpaces: Boolean = false,
               shifted: (() -> List<List<Tap>>)? = null): Decision {
        val none = Decision(null, emptyList())
        if (typed.length !in 2..32 || taps.size != typed.length || model.neverSuggest.blocks(typed, swears, previous) ||
            typed.any { model.code(it) == 0 || it == '\'' } || model.kept(typed)) return none
        val literal = model.index(typed)
        val personal = personal?.takeIf { it.size > 0 }
        val yours = personal?.index(typed) ?: -1
        val knownLiteral = literal >= 0 || model.known(typed) || yours >= 0
        // A rare word the books use, outside the model: what it costs by its count, not a known word's.
        val listed = if (literal < 0 && yours < 0) model.validCost(typed) else null
        var lm = when {
            literal >= 0 -> model.languageCost(previous, literal)
            listed != null -> listed
            knownLiteral -> 15.0
            else -> 22.0
        }
        // One of your own words scores as a moderately common one (about the 10,000th).
        if (yours >= 0) lm = minOf(lm, USER_WORD_COST)
        var cost = lmWeight * lm
        for (i in taps.indices) cost += taps[i].cost[model.code(typed[i])]
        if (!cost.isFinite()) return none
        val readings = ArrayList<Reading>()
        // iOS applies the language score only to the five best spatial readings; break exact
        // spatial ties by language cost rather than word index so likelier words stay in the five.
        val bySpatialThenLm = compareBy<Found> { it.cost }.thenBy { model.languageCost(previous, it.word) }.thenBy { it.word }
        for ((w, spatial) in search(taps, 0, taps.size, 1, swears, previous).sortedWith(bySpatialThenLm).take(5)) if (w != literal)
            readings.add(Reading(model.text(w), spatial + lmWeight * model.languageCost(previous, w), model.frequencyCost(w)))
        if (personal != null) for ((w, spatial) in search(taps, 0, taps.size, 1, swears, previous, personal).sortedWith(spatialOrder).take(3))
            if (w != yours) readings.add(Reading(personal.text(w), spatial + lmWeight * USER_WORD_COST, (USER_WORD_COST * 8).toInt()))
        if (taps.size >= 3) {
            fun alone(f: Found) = model.length(f.word) > 1 || model.frequencyCost(f.word) < 56
            fun half(a: Int, b: Int, prev: Int) = search(taps, a, b, 0, swears, prev).sortedWith(spatialOrder)
                .take(3).filter(::alone)
            // Around a tap on the bottom row read as space, each half only as the letters typed, so
            // a name's middle letter ("rima") is never a space with slips around it.
            fun exact(a: Int, b: Int): List<Found> {
                val spelling = typed.substring(a, b)
                val word = model.index(spelling)
                if (word < 0 || model.neverSuggest.blocks(word, swears)) return emptyList()
                var cost = 0.0
                for (i in a until b) cost += taps[i].cost[model.code(typed[i])]
                return listOf(Found(word, cost)).filter(::alone)
            }
            fun pair(left: List<Found>, right: List<Found>, extra: Double) {
                for (l in left) for (r in right) {
                    if (model.neverSuggest.blocksFollowing(r.word, swears, l.word)) continue
                    val lm = model.languageCost(previous, l.word) + model.languageCost(l.word, r.word)
                    readings.add(Reading(model.text(l.word) + " " + model.text(r.word), l.cost + r.cost + extra + lmWeight * lm,
                        model.frequencyCost(l.word) + model.frequencyCost(r.word)))
                }
            }
            for (k in 1 until taps.size) {
                val left = half(0, k, previous)
                if (left.isNotEmpty()) pair(left, half(k, taps.size, -1), taps[k].missedSpaceCost)
                if (k + 1 >= taps.size) continue
                if (taps[k].belowLetters) {
                    if (left.isNotEmpty()) pair(left, half(k + 1, taps.size, -1), taps[k].missedSpaceCost)
                } else if (taps[k].spaceCost.isFinite()) {
                    val exactLeft = exact(0, k)
                    if (exactLeft.isNotEmpty()) pair(exactLeft, exact(k + 1, taps.size), taps[k].spaceCost)
                }
            }
        }
        if (shifted != null && !knownLiteral && typed.length >= ShiftedHand.MIN_LETTERS)
            shiftedReading(shifted(), taps.size, previous, swears)?.let(readings::add)
        // A French spelling nobody knows that is a word but for its accents goes before a cheaper word
        // that accents other letters ("petes" is "pètes", not "pères"), though not before a plain one
        // ("heres" is still "heures").
        val restores = !knownLiteral && model.language == "fr"
        if (restores) accentedListed(typed, taps, previous, swears).forEach { listedForm ->
            if (readings.none { it.text == listedForm.text }) readings.add(listedForm)
        }
        readings.sortWith(compareBy<Reading> { it.cost }.thenBy { it.text })
        if (restores) {
            val own = readings.indexOfFirst { foldAccents(it.text) == typed }
            if (own > 0 && readings[0].text != foldAccents(readings[0].text) && cost - readings[own].cost >= UNKNOWN_MARGIN)
                readings.add(0, readings.removeAt(own))
        }
        val best = readings.firstOrNull()
        var replace = if (best != null && cost - best.cost >= margin(typed, best.text, literal, knownLiteral, listed))
            best.text else null
        var shown = readings.asSequence().filter { it.cost < cost && !it.text.equals(typed, ignoreCase = true) }
            .distinctBy { it.text.lowercase() }.toMutableList()
        // Nothing above read a spelling that is no word at all: a missed space may still explain it,
        // with a slip in the second word or three or more words run together (iOS #2244). Never a
        // known spelling or a likelier reading that only missed the margin; not German, whose model
        // is lowercase and whose nouns take their capital in the one-word path.
        if (replace == null && !knownLiteral && model.language != "de" && typed.length >= 5) {
            missedSpaceReading(taps, typed, previous, swears, cost)?.let { fallback ->
                val likeliest = shown.firstOrNull()
                if (likeliest == null || fallback.cost <= likeliest.cost || likeliest.text.equals(fallback.text, ignoreCase = true)) {
                    replace = fallback.text
                    shown.removeAll { it.text.equals(fallback.text, ignoreCase = true) }
                    shown.add(0, fallback)
                }
            }
        }
        if (letterSpaces && replace == null && !knownLiteral && typed.length >= 4) {
            spaceTapReading(taps, typed, previous, swears, cost)?.let { fallback ->
                val likeliest = shown.firstOrNull()
                if (likeliest == null || fallback.cost <= likeliest.cost || likeliest.text.equals(fallback.text, ignoreCase = true)) {
                    replace = fallback.text
                    shown.removeAll { it.text.equals(fallback.text, ignoreCase = true) }
                    shown.add(0, fallback)
                }
            }
        }
        if (best == null && replace == null) return none
        return Decision(replace, shown.take(3))
    }

    // The spellings with up to three of [typed]'s letters accented that only the validity list has:
    // the search walks the model's words alone, so it never reads them.
    private fun accentedListed(typed: String, taps: List<Tap>, previous: Int, swears: Boolean): List<Reading> {
        val accented = (1..model.alphabet).map { model.character(it) }.groupBy { foldAccents(it.toString()).single() }
        val choices = typed.map { c -> accented[c].orEmpty().filter { it != c } }
        if (choices.count { it.isNotEmpty() } > MAX_ACCENTABLE) return emptyList()
        val found = ArrayList<Reading>()
        val spelling = typed.toCharArray()
        fun put(from: Int, left: Int) {
            for (i in from until spelling.size) for (c in choices[i]) {
                spelling[i] = c
                val word = String(spelling)
                val listed = model.validCost(word)
                if (listed != null && !model.neverSuggest.blocks(word, swears, previous)) {
                    var cost = lmWeight * listed
                    for (k in word.indices) cost += taps[k].cost[model.code(word[k])]
                    if (cost.isFinite()) found.add(Reading(word, cost, ((listed - 0.92) * 8).toInt()))
                }
                if (left > 1) put(i + 1, left - 1)
                spelling[i] = typed[i]
            }
        }
        put(0, 3)
        return found
    }

    // The likeliest word of the same taps each moved by one key, read with no slips, its spatial cost and the word before's
    // as for any reading plus [ShiftedHand.COST] once for the word: the whole word one key off.
    private fun shiftedReading(sets: List<List<Tap>>, size: Int, previous: Int, swears: Boolean): Reading? {
        var best: Reading? = null
        for (set in sets) {
            if (set.size != size) continue
            for ((w, spatial) in search(set, 0, size, 0, swears, previous).sortedWith(spatialOrder).take(3)) {
                if (model.neverSuggest.blocksFollowing(w, swears, previous)) continue
                val cost = spatial + lmWeight * model.languageCost(previous, w) + ShiftedHand.COST
                if (best == null || cost < best.cost) best = Reading(model.text(w), cost, model.frequencyCost(w))
            }
        }
        return best
    }

    // Whether [reading] rewrites [typed] rather than reading it one slip away: two or more of its
    // letters change (accents and apostrophes don't count). A different letter count is an insertion
    // or deletion, the ordinary missing or doubled letter, and stays cheap.
    private fun rewritten(reading: String, typed: String): Boolean {
        val a = foldAccents(reading.lowercase()).filter { it.isLetter() }
        val b = foldAccents(typed).filter { it.isLetter() }
        if (a.length != b.length) return false
        var diffs = 0
        for (i in a.indices) if (a[i] != b[i] && ++diffs >= 2) return true
        return false
    }

    // The margin [reading] must clear to replace [typed]. A listed rare word takes a one-word fix as
    // a spelling nobody knows does, but is split into words only as a known word is. A spelling no
    // dictionary knows is re-read cheaply only as a word one slip away: a reading that rewrites it
    // needs a known word's evidence. A word the books write rarely may be a slip of a commoner one,
    // but it may be meant: it needs more evidence than a common word typed dead-on, which keeps its
    // spelling unless the reading is much likelier. A rare word one slip from a name the books always
    // capitalize keeps the common margin: names get typed a letter off often (paros for Paris), unlike
    // a rare word re-read as a commoner ordinary word (nit for not), which needs the higher margin.
    // An accent-only reading of a common word (cote or côté) needs context-sized evidence too, while
    // the same reading of a rare word stays cheap (etudiant -> étudiant).
    // Whether a two-word split reading of an unknown spelling is implausible in the language: the
    // model has never seen the second word after the first, or the pair is rarely seen and the
    // second word is rare. Such a split needs stronger evidence than UNKNOWN_MARGIN.
    private fun implausibleSplit(reading: String): Boolean {
        val space = reading.indexOf(' ')
        if (space <= 0 || reading.indexOf(' ', space + 1) >= 0) return false
        val left = model.index(reading.substring(0, space))
        val right = model.index(reading.substring(space + 1))
        if (left < 0 || right < 0) return false
        val pair = model.pairCost(left, right)
        return pair < 0.0 || (pair >= IMPLAUSIBLE_PAIR_COST && model.frequencyCost(right) >= IMPLAUSIBLE_SECOND_WORD_COST)
    }

    private fun margin(typed: String, reading: String, literal: Int, knownLiteral: Boolean,
                       listed: Double?): Double {
        val rare = literal < 0 || model.frequencyCost(literal) >= RARE_WORD_COST
        val sameFold = foldAccents(reading.lowercase()) == foldAccents(typed)
        val nameReading = (model.capitals?.percent(reading.lowercase()) ?: -1) >= 95
        return when {
            !knownLiteral && listed == null && ' ' !in reading && rewritten(reading, typed) -> REWRITTEN_MARGIN
            !knownLiteral && listed == null && ' ' in reading && implausibleSplit(reading) -> IMPLAUSIBLE_SPLIT_MARGIN
            !knownLiteral -> UNKNOWN_MARGIN
            sameFold -> if (rare) UNKNOWN_MARGIN else SAME_FOLD_COMMON_MARGIN
            listed != null && ' ' !in reading -> LISTED_MARGIN
            else -> if (rare && !nameReading) RARE_KNOWN_MARGIN else KNOWN_MARGIN
        }
    }

    /** Whether [decide] reading [taps] would put [reading], one word, in place of [typed]: it beats the spelling as
     * typed by the same margin. Null for a reading of two words or more, which only [decide] can tell. Labs › Keyboard ›
     * Adaptive touch asks with the taps read on the drawn keys, so a correction its own centres make is one the keyboard
     * makes without them (iOS TypingDecoder.replaces). */
    fun replaces(reading: String, typed: String, taps: List<Tap>, previous: Int, swears: Boolean): Boolean? {
        if (' ' in reading) return null
        if (typed.length !in 2..32 || taps.size != typed.length || model.neverSuggest.blocks(typed, swears, previous) ||
            typed.any { model.code(it) == 0 || it == '\'' } || model.kept(typed)) return false
        // The spelling as typed, scored as decide scores it.
        val literal = model.index(typed)
        val personal = personal?.takeIf { it.size > 0 }
        val yours = personal?.index(typed) ?: -1
        val knownLiteral = literal >= 0 || model.known(typed) || yours >= 0
        val listed = if (literal < 0 && yours < 0) model.validCost(typed) else null
        var lm = when {
            literal >= 0 -> model.languageCost(previous, literal)
            listed != null -> listed
            knownLiteral -> 15.0
            else -> 22.0
        }
        if (yours >= 0) lm = minOf(lm, USER_WORD_COST)
        var cost = lmWeight * lm
        for (i in taps.indices) cost += taps[i].cost[model.code(typed[i])]
        if (!cost.isFinite()) return false
        // The reading as decide scores it: a word of the model's the never-suggest list lets through after the word
        // before, or one of yours.
        val lower = reading.lowercase()
        val word = model.index(lower)
        var readingLm = if (word >= 0 && !model.neverSuggest.blocks(word, swears, model.neverSuggest.restrictedContext(previous)))
            model.languageCost(previous, word) else Double.POSITIVE_INFINITY
        if ((personal?.index(lower) ?: -1) >= 0) readingLm = minOf(readingLm, USER_WORD_COST)
        if (!readingLm.isFinite()) return false
        val margin = margin(typed, lower, literal, knownLiteral, listed)
        val codes = IntArray(lower.length) { model.code(lower[it]) }
        if (codes.any { it == 0 }) return false
        // One alignment the search also tries usually clears it already: no search then.
        aligned(codes, taps)?.let { if (cost - (it + lmWeight * readingLm) >= margin) return true }
        val spatial = search(taps, 0, taps.size, 1, swears, previous, OneWord(codes)).firstOrNull()?.cost ?: return false
        return cost - (spatial + lmWeight * readingLm) >= margin
    }

    /** The pure tap cost of reading [word] from [taps], with no language score: letter for letter
     * as [aligned] reads it (one letter may be missing), or with one edit as the one-word search
     * finds it, whichever [replaces] would try; infinity when no alignment fits. */
    internal fun spatialCost(word: String, taps: List<Tap>): Double {
        if (taps.isEmpty()) return if (word.isEmpty()) 0.0 else Double.POSITIVE_INFINITY
        val lower = word.lowercase(Locale.ROOT)
        val codes = IntArray(lower.length) { model.code(lower[it]) }
        if (codes.any { it == 0 }) return Double.POSITIVE_INFINITY
        // One edit moves a word at most one letter away from the tap count (apostrophes are free).
        val letters = codes.count { it != model.apostrophe }
        if (letters - taps.size !in -1..1) return Double.POSITIVE_INFINITY
        aligned(codes, taps)?.let { return it }
        return search(taps, 0, taps.size, 1, false, -1, OneWord(codes)).firstOrNull()?.cost
            ?: Double.POSITIVE_INFINITY
    }

    /** The [limit] best single-word spatial readings of [taps] as (text, pure spatial cost), best
     * first: what `search(taps, 0, taps.size, 1, swears, previous)` reads, never-suggest blocked
     * words excluded and the typed spelling itself left out (it is no alternative). */
    internal fun alternatives(typed: String, taps: List<Tap>, previous: Int, swears: Boolean,
                              limit: Int): List<Pair<String, Double>> {
        if (taps.isEmpty() || limit <= 0) return emptyList()
        val context = model.neverSuggest.restrictedContext(previous)
        val out = ArrayList<Pair<String, Double>>(limit)
        for (f in search(taps, 0, taps.size, 1, swears, previous).sortedWith(spatialOrder)) {
            val text = model.text(f.word)
            if (text.equals(typed, ignoreCase = true)) continue
            if (model.neverSuggest.blocks(f.word, swears, context)) continue
            out.add(text to f.cost)
            if (out.size >= limit) break
        }
        return out
    }

    // The cost of [codes] read letter for letter from the taps, or with one letter not typed at its cheapest place: never
    // below what the search finds, so a bound to clear. Null when neither fits (another edit, a tap past MAX_TAP_COST).
    private fun aligned(codes: IntArray, taps: List<Tap>): Double? {
        val letters = ArrayList<Int>(codes.size)
        for ((depth, code) in codes.withIndex()) {
            if (code == model.apostrophe) { if (depth == 0) return null; continue }
            letters.add(code)
        }
        val n = taps.size
        fun tap(i: Int, code: Int) = taps[i].cost[code].takeIf { it <= MAX_TAP_COST }
        if (letters.size == n) {
            var total = 0.0
            for (i in 0 until n) total += tap(i, letters[i]) ?: return null
            return total
        }
        if (letters.size != n + 1) return null
        // The letter not typed goes in before tap k: taps before it read letters 0 until k, the rest one letter on.
        val prefix = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        prefix[0] = 0.0
        for (i in 0 until n) prefix[i + 1] = prefix[i] + (tap(i, letters[i]) ?: Double.POSITIVE_INFINITY)
        val suffix = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        suffix[n] = 0.0
        for (i in n - 1 downTo 0) suffix[i] = suffix[i + 1] + (tap(i, letters[i + 1]) ?: Double.POSITIVE_INFINITY)
        var best = Double.POSITIVE_INFINITY
        for (k in 0..n) best = minOf(best, prefix[k] + suffix[k])
        return if (best.isFinite()) best + EDIT_COST else null
    }

    // One word as a lexicon, for the search to score just it.
    private class OneWord(private val codes: IntArray) : Lexicon {
        override val size get() = 1
        override fun length(word: Int) = codes.size
        override fun child(lo: Int, hi: Int, depth: Int, code: Int): Long =
            if (lo == 0 && hi == 1 && depth < codes.size && codes[depth] == code) 1L else 0L
    }

    // What a missed space can still make of taps nothing else read (iOS missedSpaceReading): the
    // cheaper of a word and a slipped second word, or three to six words spelled as typed, taken only
    // when its words, without the spaces' cost, cost no more than the run nobody knows does.
    private fun missedSpaceReading(taps: List<Tap>, typed: String, previous: Int, swears: Boolean, literalCost: Double): Reading? {
        val space = taps[0].missedSpaceCost
        fun affordable(r: Reading?) = r?.takeIf { it.cost - space * (it.text.count { c -> c == ' ' }) <= literalCost }
        val slipped = affordable(slippedSecondWord(taps, typed, previous, swears))
        val segmented = affordable(exactSegmentation(taps, typed, previous, swears))
        return when {
            slipped != null && segmented != null -> if (segmented.cost < slipped.cost) segmented else slipped
            else -> slipped ?: segmented
        }
    }

    private fun canStandAlone(word: Int) = model.length(word) > 1 || model.frequencyCost(word) < 56

    // Labs › Keyboard › Letters over the space bar as spaces (#3233): taps on the bottom row's lower half over the bar
    // read as the spaces the thumb missed (`barCost`), several in one word ("ichbmanchmalb" -> "ich manchmal") and one
    // ending it before the real space ("hallob" -> "hallo"), each word of four letters or more one slip from a word, a
    // shorter one spelled as typed (a two-letter one only a common word, never "et" or "al"). At most six words, from the
    // [SPACE_TAP_CANDIDATES] cheapest such taps, taken only when they cost [SPACE_TAP_MARGIN] less than the spelling as
    // typed with [SPACE_TAP_WORD] more for each word after the first. The tap ending the word, before the real space, is
    // an extra tap more than a space: it costs [TRAILING_SPACE_COST] and how far above the bar it landed.
    private fun spaceTapReading(taps: List<Tap>, typed: String, previous: Int, swears: Boolean, literalCost: Double): Reading? {
        val n = taps.size
        if (n > 32) return null
        val spaces = (1 until n).filter { taps[it].barCost.isFinite() }
            .sortedBy { taps[it].barCost }.take(SPACE_TAP_CANDIDATES).sorted()
        if (spaces.isEmpty()) return null
        val ends = spaces + n
        val starts = (listOf(0) + spaces.map { it + 1 }).filter { it < n }.distinct()
        // Each stretch between two candidates and its up to three likeliest readings as one word with one slip; under four
        // letters, only the word the letters spell ("benji" is never "be hi"), and of two letters only a common one.
        val words = HashMap<Long, List<Found>>()
        for (s in starts) for (e in ends) if (e > s && e - s <= 20) {
            val read = if (e - s >= 4) search(taps, s, e, 1, swears, if (s == 0) previous else -1).sortedWith(spatialOrder).take(3)
                else exactWord(taps, typed, s, e).filter { e - s > 2 || model.frequencyCost(it.word) <= SHORT_WORD_FREQUENCY }
            val found = read.filter { canStandAlone(it.word) && !model.neverSuggest.blocks(it.word, swears) }
            if (found.isNotEmpty()) words[(s.toLong() shl 32) or e.toLong()] = found
        }
        // [cost] has the spaces' cost in it; [spaces] is how many taps it read as spaces.
        class Partial(val words: List<Int>, val cost: Double, val spaces: Int)
        // Per position, the cheapest path per last word and word count (`key`), so a cheaper path of more words never
        // displaces one of fewer that the six-word cap would still let go on.
        val states = HashMap<Int, HashMap<Long, Partial>>()
        states[0] = hashMapOf(key(-1, 0) to Partial(emptyList(), 0.0, 0))
        var best: Partial? = null
        for (s in starts) {
            val here = states[s] ?: continue
            for (e in ends) {
                val found = words[(s.toLong() shl 32) or e.toLong()] ?: continue
                // Past the stretch: the tap read as a space, the tap ending the word, or the word's end.
                val space = when (e) {
                    n -> 0.0
                    n - 1 -> taps[e].barCost - taps[e].missedSpaceCost + TRAILING_SPACE_COST
                    else -> taps[e].barCost
                }
                for (path in here.values) {
                    if (path.words.size >= 6) continue
                    val before = path.words.lastOrNull() ?: previous
                    for (f in found) {
                        if (model.neverSuggest.blocksFollowing(f.word, swears, before)) continue
                        val next = Partial(path.words + f.word, path.cost + f.cost + lmWeight * model.languageCost(before, f.word) + space,
                            path.spaces + if (e < n) 1 else 0)
                        val at = e + 1
                        if (at >= n) {
                            // At least one tap read as a space: none is the one-word and missed-space readings' job.
                            if (next.spaces > 0 && (best == null || next.cost < best.cost)) best = next
                            continue
                        }
                        val known = states.getOrPut(at) { HashMap() }
                        val k = key(f.word, next.words.size)
                        if ((known[k]?.cost ?: Double.POSITIVE_INFINITY) > next.cost) known[k] = next
                    }
                }
            }
        }
        val reading = best ?: return null
        if (reading.cost > literalCost - SPACE_TAP_MARGIN + lmWeight * SPACE_TAP_WORD * (reading.words.size - 1)) return null
        if (reading.words.size == 1 && model.text(reading.words[0]).equals(typed, ignoreCase = true)) return null
        return Reading(reading.words.joinToString(" ") { model.text(it) }, reading.cost, reading.words.sumOf { model.frequencyCost(it) })
    }

    // The first letters as a word and the rest one slip from a word after it, clearing the margin it
    // would need typed after that first word ("specialchsracter" -> "special character"). A rest that
    // is a word already is the ordinary split's; the first word is two letters or more.
    private fun slippedSecondWord(taps: List<Tap>, typed: String, previous: Int, swears: Boolean): Reading? {
        val n = typed.length
        var best: Reading? = null
        for (k in 2..n - 3) {
            val left = model.index(typed.substring(0, k))
            if (left < 0 || !canStandAlone(left) || model.neverSuggest.blocks(left, swears, previous) || model.index(typed.substring(k)) >= 0) continue
            var leftSpatial = 0.0
            var rightLiteral = 0.0
            for (i in 0 until k) leftSpatial += taps[i].cost[model.code(typed[i])]
            for (i in k until n) rightLiteral += taps[i].cost[model.code(typed[i])]
            rightLiteral += lmWeight * 22.0
            val leftCost = leftSpatial + lmWeight * model.languageCost(previous, left)
            for (f in search(taps, k, n, 1, swears, left).sortedWith(spatialOrder).take(5)) {
                if (model.neverSuggest.blocksFollowing(f.word, swears, left)) continue
                val rightCost = f.cost + lmWeight * model.languageCost(left, f.word)
                if (rightLiteral - rightCost < 2.0) continue
                val cost = leftCost + rightCost + taps[k].missedSpaceCost
                if (best == null || cost < best.cost)
                    best = Reading(model.text(left) + " " + model.text(f.word), cost, model.frequencyCost(left) + model.frequencyCost(f.word))
            }
        }
        return best
    }

    // The word taps from..end spell letter for letter, as a search would find it, or none. Unlike decide's own exact(), it
    // checks neither the never-suggest list nor whether the word can stand alone: spaceTapReading filters both itself.
    private fun exactWord(taps: List<Tap>, typed: String, from: Int, end: Int): List<Found> {
        val word = model.index(typed.substring(from, end))
        if (word < 0) return emptyList()
        var cost = 0.0
        for (i in from until end) cost += taps[i].cost[model.code(typed[i])]
        return listOf(Found(word, cost))
    }

    private class Path(val words: List<Int>, val cost: Double)

    // Three to six words typed with no spaces, each spelled as typed ("seeyoutomorrow" -> "see you
    // tomorrow"): the cheapest path per end, last word and word count, words found by walking the
    // model's list one letter at a time from each start.
    private fun exactSegmentation(taps: List<Tap>, typed: String, previous: Int, swears: Boolean): Reading? {
        val n = typed.length
        if (n !in 5..32) return null
        val spatial = DoubleArray(n + 1)
        for (i in 0 until n) spatial[i + 1] = spatial[i] + taps[i].cost[model.code(typed[i])]
        val states = Array(n + 1) { HashMap<Long, Path>() }
        states[0][key(-1, 0)] = Path(emptyList(), 0.0)
        var best: Path? = null
        for (start in 0 until n) {
            if (states[start].isEmpty()) continue
            val ends = ArrayList<Pair<Int, Int>>()
            var lo = 0; var hi = model.size
            for (end in start + 1..n) {
                val child = model.child(lo, hi, end - start - 1, model.code(typed[end - 1]))
                if (child == 0L) break
                lo = (child ushr 32).toInt(); hi = child.toInt()
                if (model.length(lo) == end - start && canStandAlone(lo) && !model.neverSuggest.blocks(lo, swears)) ends.add(end to lo)
            }
            if (ends.isEmpty()) continue
            for ((k, path) in states[start]) {
                val last = (k shr 8).toInt()
                val before = if (last >= 0) last else previous
                for ((end, word) in ends) {
                    if (model.neverSuggest.blocksFollowing(word, swears, before)) continue
                    val words = path.words + word
                    val cost = path.cost + (spatial[end] - spatial[start]) + lmWeight * model.languageCost(before, word) +
                        (if (path.words.isEmpty()) 0.0 else taps[start].missedSpaceCost)
                    if (end == n) {
                        if (words.size in 3..6 && (best == null || cost < best.cost)) best = Path(words, cost)
                        continue
                    }
                    if (words.size >= 6) continue
                    val next = key(word, words.size)
                    val known = states[end][next]
                    if (known != null && known.cost <= cost) continue
                    states[end][next] = Path(words, cost)
                }
            }
        }
        return best?.let { p -> Reading(p.words.joinToString(" ") { model.text(it) }, p.cost, p.words.sumOf { model.frequencyCost(it) }) }
    }

    private fun key(last: Int, count: Int) = (last.toLong() shl 8) or count.toLong()
    companion object {
        private val spatialOrder = compareBy<Found> { it.cost }.thenBy { it.word }
        private val beamOrder = compareBy<State> { it.cost }.thenByDescending { it.tap }
        // A dead-centre horizontal neighbour is 0.5 / 0.29^2 = 5.95 nats away regardless of key
        // pitch; vertical/diagonal neighbours sit past 7.2 nats and unrelated keys past 9.0.
        // Adjacent extra taps are likelier slips than unrelated keys, so cap their gap at 3.5 nats.
        private const val ADJACENT_TAP_COST = 6.5
        private const val ADJACENT_GAP_CAP = 3.5
        private const val ADJACENT_DEL_BEAM = 16
        const val EDIT_COST = 7.0
        const val MAX_TAP_COST = 9.0
        // Replacement margins, in nats the reading must beat the typed spelling by. A spelling no
        // dictionary knows, a listed one, and an accent-only reading of a rare word are re-read
        // cheaply; a reading that rewrites an unknown spelling needs a known word's evidence; a
        // common word typed dead-on keeps its spelling unless the reading is much likelier, and a
        // rare known word (the books' frequency byte at or above RARE_WORD_COST) needs more still.
        private const val UNKNOWN_MARGIN = 2.0
        private const val IMPLAUSIBLE_SPLIT_MARGIN = 5.0
        private const val IMPLAUSIBLE_PAIR_COST = 8.0
        private const val IMPLAUSIBLE_SECOND_WORD_COST = 95
        private const val REWRITTEN_MARGIN = 7.0
        private const val LISTED_MARGIN = 2.0
        private const val SAME_FOLD_COMMON_MARGIN = 3.0
        private const val KNOWN_MARGIN = 7.0
        private const val RARE_KNOWN_MARGIN = 10.0
        private const val RARE_WORD_COST = 105
        // Above this many letters that take an accent, the accented spellings are too many to try.
        private const val MAX_ACCENTABLE = 12
        // An accented letter typed as its base letter's key (é from e).
        const val ACCENT_COST = 1.0
        const val SPACE_TAP_WEIGHT = .25
        // A space tap reads as a letter only within about the bar's top fifth.
        const val MERGE_REACH = 3.0
        const val USER_WORD_COST = 11.0
        // Labs › Keyboard › Letters over the space bar as spaces: how many taps a word may read as spaces at most, how
        // much cheaper than the spelling as typed its words must be, and what each word after the first may add (several
        // words' language costs add up past an unknown spelling's).
        const val SPACE_TAP_CANDIDATES = 8
        const val SPACE_TAP_MARGIN = 2.0
        const val SPACE_TAP_WORD = 10.0
        // How steeply a tap's cost as a space falls the lower it lands; what the tap ending a word costs as an extra tap
        // before its space; the commonest a two-letter word between such taps must be.
        const val BAR_WEIGHT = 3.0
        const val TRAILING_SPACE_COST = 2.0
        const val SHORT_WORD_FREQUENCY = 60

        fun foldAccents(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).filter { it !in '\u0300'..'\u036f' }
    }
}
