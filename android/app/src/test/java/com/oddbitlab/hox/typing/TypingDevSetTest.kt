package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import kotlin.math.hypot
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Independent development set built from the shipped EN/FR typing models (no overlap with
 * round/TypingCases by design: uses deterministic sampling directly from en.hextm / fr.hextm,
 * .valid, and .capitals). Measures typo fix rate, wrong fixes, correct-word breakage (with and
 * without personal words), noisy-tap stability, and per-key / per-word latency.
 */
class TypingDevSetTest {
    private data class DevTypo(val lang: String, val cat: String, val typed: String, val expected: String)
    private data class DevCorrect(val lang: String, val cat: String, val word: String, val personal: Boolean)

    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private fun taps(d: SpatialDecoder, g: KeyGrid, word: String): List<SpatialDecoder.Tap> =
        word.map { c ->
            val point = g.centres[c] ?: run {
                val code = d.model.code(c)
                val base = if (code != 0) d.model.bases[code] else 0
                val baseChar = if (base != 0) d.model.character(base) else c
                g.centres[baseChar] ?: error("no key for '$c' in ${d.model.language}")
            }
            d.score(g, point.x, point.y)
        }

    private fun neighbors(g: KeyGrid, d: SpatialDecoder, horizOnly: Boolean): Map<Char, List<Char>> {
        val out = HashMap<Char, List<Char>>()
        for ((c, p) in g.centres) {
            val list = ArrayList<Char>()
            for ((n, np) in g.centres) {
                if (n == c) continue
                val dx = (np.x - p.x) / g.spreadX
                val dy = (np.y - p.y) / g.verticalSpread
                val cost = 0.5 * (dx * dx + dy * dy)
                val dist = hypot((np.x - p.x) / g.pitchX, (np.y - p.y) / g.pitchY)
                if (horizOnly) {
                    if (dy == 0.0 && dist <= 1.05) list.add(n)
                } else {
                    if (dy != 0.0 && cost <= SpatialDecoder.MAX_TAP_COST) list.add(n)
                }
            }
            if (list.isNotEmpty()) out[c] = list
        }
        return out
    }

    private fun readWordList(path: String, maxLines: Int = 50_000): List<String> {
        val file = File(path)
        if (!file.isFile) return emptyList()
        val out = ArrayList<String>()
        file.useLines { lines ->
            for (line in lines) {
                if (out.size >= maxLines) break
                val w = line.substringBefore('\t').trim()
                if (w.length in 3..12 && w.all { it in 'a'..'z' }) out.add(w)
            }
        }
        return out
    }

    private fun syntheticPersonal(rng: Random, count: Int, model: TypingModel): List<String> {
        val onsets = listOf("br", "cl", "dr", "fl", "gr", "kr", "pl", "pr", "qu", "sn", "tr", "vl", "z", "k", "m", "n", "v", "w", "t", "f")
        val vowels = listOf("a", "e", "i", "o", "u", "ai", "oa", "ie", "ou", "el")
        val codas = listOf("x", "z", "k", "n", "r", "v", "ton", "wick", "plex", "dor", "lyn", "vex", "mor", "gan", "lix", "zor")
        val out = LinkedHashSet<String>()
        var attempts = 0
        while (out.size < count && attempts++ < count * 50) {
            val w = onsets.random(rng) + vowels.random(rng) + codas.random(rng)
            if (w.length in 4..11 && model.index(w) < 0 && !model.known(w)) out.add(w)
        }
        return out.toList()
    }

    private fun hasDoubleLetter(w: String): Boolean {
        for (i in 0 until w.length - 1) if (w[i] == w[i + 1]) return true
        return false
    }

    private fun isAsciiLower(w: String) = w.all { it in 'a'..'z' }

    private fun buildDevSet(lang: String, model: TypingModel, grid: KeyGrid, rng: Random): Pair<List<DevTypo>, List<DevCorrect>> {
        val d = SpatialDecoder(model)
        val horiz = neighbors(grid, d, horizOnly = true)
        val vert = neighbors(grid, d, horizOnly = false)
        val common = ArrayList<String>()
        val mid = ArrayList<String>()
        val doubles = ArrayList<String>()
        val accented = ArrayList<String>()
        val contractions = ArrayList<String>()
        val allAscii = ArrayList<String>()

        for (i in 0 until model.words) {
            val w = model.text(i)
            val fc = model.frequencyCost(i)
            if (model.neverSuggest.blocks(i, false)) continue
            if (w.length in 3..12 && isAsciiLower(w)) {
                allAscii.add(w)
                if (fc <= 88) common.add(w)
                else if (fc in 89..112) mid.add(w)
                if (w.length >= 4 && fc <= 105 && hasDoubleLetter(w)) doubles.add(w)
            }
            if (lang == "fr" && w.length in 3..12 && fc <= 102 && '\'' !in w) {
                val folded = SpatialDecoder.foldAccents(w)
                if (folded != w && isAsciiLower(folded) && folded.all { it in grid.centres }) accented.add(w)
            }
            if (lang == "en" && '\'' in w && w.length in 4..10 && w.count { it == '\'' } == 1) {
                val noApos = w.replace("'", "")
                if (fc <= 95 && isAsciiLower(noApos) && model.index(noApos) < 0 && !model.known(noApos)) contractions.add(w)
            }
        }
        common.shuffle(rng); mid.shuffle(rng); doubles.shuffle(rng); accented.shuffle(rng); contractions.shuffle(rng)

        val validPool = readWordList("src/main/assets/typing/$lang.valid", 60_000)
            .filter { model.index(it) < 0 && !model.neverSuggest.blocks(it, false, -1) }
            .shuffled(rng)
        val capPool = readWordList("src/main/assets/typing/$lang.capitals", 40_000)
            .filter { model.index(it) < 0 && (model.capitals?.percent(it) ?: -1) >= 85 && !model.neverSuggest.blocks(it, false, -1) }
            .shuffled(rng)
        val personalPool = syntheticPersonal(rng, 150, model)

        val correct = ArrayList<DevCorrect>()
        common.take(350).forEach { correct.add(DevCorrect(lang, "common", it, false)) }
        mid.take(250).forEach { correct.add(DevCorrect(lang, "mid", it, false)) }
        doubles.take(150).forEach { correct.add(DevCorrect(lang, "double", it, false)) }
        validPool.take(150).forEach { correct.add(DevCorrect(lang, "valid", it, false)) }
        capPool.take(150).forEach { correct.add(DevCorrect(lang, "capitals", it, false)) }
        personalPool.forEach { correct.add(DevCorrect(lang, "personal", it, true)) }

        val typos = ArrayList<DevTypo>()
        val usedTyped = HashSet<String>()
        fun isUnknown(s: String) = s.length >= 2 && s.all { it in grid.centres } &&
            model.index(s) < 0 && !model.known(s) && !model.neverSuggest.blocks(s, false, -1) && s !in usedTyped

        // 1. Horizontal neighbor substitution (not a real word)
        var count = 0
        for (w in common) {
            if (count >= 120) break
            if (w.length < 3) continue
            val pos = rng.nextInt(w.length)
            val ns = horiz[w[pos]] ?: continue
            val mutated = w.substring(0, pos) + ns.random(rng) + w.substring(pos + 1)
            if (mutated != w && isUnknown(mutated)) {
                typos.add(DevTypo(lang, "neighbor-horiz", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 2. Vertical/diagonal neighbor substitution (cost <= MAX_TAP_COST, not a real word)
        count = 0
        for (w in common.drop(120)) {
            if (count >= 100) break
            if (w.length < 3) continue
            val pos = rng.nextInt(w.length)
            val ns = vert[w[pos]] ?: continue
            val mutated = w.substring(0, pos) + ns.random(rng) + w.substring(pos + 1)
            if (mutated != w && isUnknown(mutated)) {
                typos.add(DevTypo(lang, "neighbor-vert", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 3. Adjacent transposition
        count = 0
        for (w in common.drop(220)) {
            if (count >= 120) break
            if (w.length < 3) continue
            val candidates = (0 until w.length - 1).filter { w[it] != w[it + 1] }
            if (candidates.isEmpty()) continue
            val pos = candidates.random(rng)
            val mutated = w.substring(0, pos) + w[pos + 1] + w[pos] + w.substring(pos + 2)
            if (mutated != w && isUnknown(mutated)) {
                typos.add(DevTypo(lang, "swap", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 4. Missing non-double letter
        count = 0
        for (w in common.drop(340)) {
            if (count >= 120) break
            if (w.length < 4) continue
            val pos = rng.nextInt(w.length)
            if ((pos > 0 && w[pos - 1] == w[pos]) || (pos + 1 < w.length && w[pos + 1] == w[pos])) continue
            val mutated = w.removeRange(pos, pos + 1)
            if (isUnknown(mutated)) {
                typos.add(DevTypo(lang, "missing-letter", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 5. Missing letter from a real double letter
        count = 0
        for (w in doubles.drop(150)) {
            if (count >= 100) break
            val pos = (0 until w.length - 1).firstOrNull { w[it] == w[it + 1] } ?: continue
            val mutated = w.removeRange(pos, pos + 1)
            if (isUnknown(mutated)) {
                typos.add(DevTypo(lang, "missing-double", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 6. Extra doubled letter (bounce tap)
        count = 0
        for (w in common.drop(500)) {
            if (count >= 120) break
            if (w.length < 3) continue
            val pos = rng.nextInt(w.length)
            val mutated = w.substring(0, pos + 1) + w[pos] + w.substring(pos + 1)
            if (isUnknown(mutated)) {
                typos.add(DevTypo(lang, "extra-double", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 7. Extra adjacent horizontal key
        count = 0
        for (w in common.drop(650)) {
            if (count >= 100) break
            if (w.length < 3) continue
            val pos = rng.nextInt(w.length)
            val ns = horiz[w[pos]] ?: continue
            val mutated = w.substring(0, pos + 1) + ns.random(rng) + w.substring(pos + 1)
            if (isUnknown(mutated)) {
                typos.add(DevTypo(lang, "extra-neighbor", mutated, w)); usedTyped.add(mutated); count++
            }
        }
        // 8. Missing accent (FR)
        if (lang == "fr") {
            count = 0
            for (w in accented) {
                if (count >= 120) break
                val folded = SpatialDecoder.foldAccents(w)
                val fi = model.index(folded)
                if (fi >= 0 && model.frequencyCost(fi) < 100) continue
                if (folded !in usedTyped && !model.neverSuggest.blocks(folded, false, -1)) {
                    typos.add(DevTypo(lang, "missing-accent", folded, w)); usedTyped.add(folded); count++
                }
            }
        }
        // 9. Missing apostrophe (EN)
        if (lang == "en") {
            count = 0
            for (w in contractions) {
                if (count >= 100) break
                val noApos = w.replace("'", "")
                if (noApos !in usedTyped && noApos.all { it in grid.centres }) {
                    typos.add(DevTypo(lang, "missing-apostrophe", noApos, w)); usedTyped.add(noApos); count++
                }
            }
        }
        // 10. Missed space (real frequent bigrams in the model)
        val shortCommon = common.filter { it.length in 2..6 }.take(600)
        count = 0
        var tries = 0
        while (count < 120 && tries++ < 30_000) {
            val a = shortCommon.random(rng)
            val b = shortCommon.random(rng)
            val ai = model.index(a); val bi = model.index(b)
            if (ai < 0 || bi < 0) continue
            val pc = model.pairCost(ai, bi)
            if (pc < 0 || pc > 7.5) continue
            val joined = a + b
            if (joined.length in 5..14 && isUnknown(joined)) {
                typos.add(DevTypo(lang, "missed-space", joined, "$a $b")); usedTyped.add(joined); count++
            }
        }
        // 11. Neighbor-key typo where the typed string IS a real word (not added to main typos; tested in correct section)
        val realWordSwaps = ArrayList<DevCorrect>()
        count = 0
        for (w in common.drop(800)) {
            if (count >= 60) break
            if (w.length < 3) continue
            val pos = rng.nextInt(w.length)
            val ns = horiz[w[pos]] ?: continue
            val mutated = w.substring(0, pos) + ns.random(rng) + w.substring(pos + 1)
            val mi = model.index(mutated)
            if (mutated != w && mi >= 0 && model.frequencyCost(mi) <= 92 && !model.neverSuggest.blocks(mi, false)) {
                realWordSwaps.add(DevCorrect(lang, "realword-swap", mutated, false)); count++
            }
        }
        correct.addAll(realWordSwaps)

        // 12. Real rare/valid word collisions where a common word gets turned into a typo that happens to be in .valid or high-fc model
        return typos to correct
    }

    @Test fun evaluateDevSet() {
        val enModel = TypingModel.file(File("src/main/assets/typing/en.hextm"), "en")
        val frModel = TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr")
        val enGrid = layout("en")
        val frGrid = layout("fr")
        val enDecoder = SpatialDecoder(enModel)
        val frDecoder = SpatialDecoder(frModel)
        val rng = Random(20261219)

        val (enTypos, enCorrect) = buildDevSet("en", enModel, enGrid, rng)
        val (frTypos, frCorrect) = buildDevSet("fr", frModel, frGrid, rng)
        val allTypos = enTypos + frTypos
        val allCorrect = enCorrect + frCorrect
        println("== DEV SET: ${allTypos.size} typos (${enTypos.size} en, ${frTypos.size} fr), ${allCorrect.size} correct (${enCorrect.size} en, ${frCorrect.size} fr) ==")
        assertTrue(allTypos.size >= 400)
        assertTrue(allCorrect.size >= 1000)

        fun dec(lang: String) = if (lang == "en") enDecoder else frDecoder
        fun gr(lang: String) = if (lang == "en") enGrid else frGrid

        // Phase 1: typos (personal OFF)
        enDecoder.personal = null
        frDecoder.personal = null
        var fixed = 0
        var wrongFix = 0
        var unchanged = 0
        val byCat = LinkedHashMap<String, IntArray>() // [total, fixed, wrong, unchanged]
        val sampleMisses = LinkedHashMap<String, MutableList<String>>()
        val causes = LinkedHashMap<String, Int>()
        fun bump(k: String) { causes[k] = (causes[k] ?: 0) + 1 }
        val searchMethod = SpatialDecoder::class.java.getDeclaredMethod(
            "search", List::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType,
            Lexicon::class.java
        ).apply { isAccessible = true }
        val foundWordField = Class.forName("com.oddbitlab.hox.typing.SpatialDecoder\$Found")
            .getDeclaredField("word").apply { isAccessible = true }
        val foundCostField = Class.forName("com.oddbitlab.hox.typing.SpatialDecoder\$Found")
            .getDeclaredField("cost").apply { isAccessible = true }
        val wrongDoubleSamples = ArrayList<String>()
        for (t in allTypos) {
            val d = dec(t.lang)
            val ts = taps(d, gr(t.lang), t.typed)
            val res = d.decide(t.typed, ts, previous = -1, swears = false)
            val key = "${t.lang}/${t.cat}"
            val stats = byCat.getOrPut(key) { IntArray(4) }
            stats[0]++
            when {
                res.replace == t.expected -> { fixed++; stats[1]++ }
                else -> {
                    if (res.replace != null) { wrongFix++; stats[2]++ } else { unchanged++; stats[3]++ }
                    if (sampleMisses.getOrPut(key) { ArrayList() }.size < 4) {
                        val tag = res.replace?.let { "got '$it'" } ?: "null"
                        sampleMisses[key]!!.add("'${t.typed}'->$tag exp '${t.expected}' top=${res.readings.joinToString { r -> "${r.text}:${"%.1f".format(r.cost)}" }}")
                    }
                    if (' ' in t.expected) {
                        if (res.replace == null) bump("missed-space:margin-or-cost") else bump("missed-space:wrong-word")
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        val raw = (searchMethod.invoke(d, ts, 0, ts.size, 1, false, -1, d.model) as List<Any>)
                            .map { d.model.text(foundWordField.getInt(it)) to foundCostField.getDouble(it) }
                            .sortedWith(compareBy<Pair<String, Double>> { it.second }.thenBy { d.model.index(it.first) })
                        val rank = raw.indexOfFirst { it.first == t.expected }
                        when {
                            rank < 0 -> bump("beam-evicted:${t.cat}")
                            rank >= 5 -> bump("take5-dropped:${t.cat}")
                            else -> {
                                val expSp = raw[rank].second
                                val expIdx = d.model.index(t.expected)
                                val lmW = if (t.lang == "en") 1.5 else 1.25
                                val expTot = expSp + lmW * d.model.languageCost(-1, expIdx)
                                val topTot = res.readings.firstOrNull()?.cost ?: Double.POSITIVE_INFINITY
                                if (res.replace != null && expTot > topTot) {
                                    bump("lm-or-spatial-lost:${t.cat}")
                                    if (t.cat == "extra-double" && wrongDoubleSamples.size < 10) {
                                        wrongDoubleSamples.add("${t.lang} '${t.typed}'->'${res.replace}'(${"%.2f".format(topTot)}) vs '${t.expected}'(sp=${"%.2f".format(expSp)},tot=${"%.2f".format(expTot)})")
                                    }
                                } else {
                                    bump("margin-not-cleared:${t.cat}")
                                }
                            }
                        }
                    }
                }
            }
        }
        println("TYPOS: fixed=$fixed/${allTypos.size} (${"%.1f".format(100.0 * fixed / allTypos.size)}%) wrongFix=$wrongFix unchanged=$unchanged")
        println("-- miss causes --")
        causes.entries.sortedByDescending { it.value }.forEach { (k, v) -> println("  $k: $v") }
        if (wrongDoubleSamples.isNotEmpty()) {
            println("-- extra-double lost to another word --")
            wrongDoubleSamples.forEach { println("  $it") }
        }
        for ((k, s) in byCat) {
            println("  $k: fixed=${s[1]}/${s[0]} (${"%.1f".format(100.0 * s[1] / s[0])}%) wrong=${s[2]} null=${s[3]}")
        }
        println("-- sample misses per category --")
        for ((k, list) in sampleMisses) {
            println("  $k:")
            list.forEach { println("    $it") }
        }

        // Phase 2: correct words with personal OFF and ON
        for (personalOn in listOf(false, true)) {
            if (personalOn) {
                enDecoder.personal = PersonalWords(enModel, enCorrect.filter { it.personal }.map { it.word }, emptyMap())
                frDecoder.personal = PersonalWords(frModel, frCorrect.filter { it.personal }.map { it.word }, emptyMap())
            } else {
                enDecoder.personal = null
                frDecoder.personal = null
            }
            var broken = 0
            val brokenByCat = LinkedHashMap<String, IntArray>()
            val brokenSamples = LinkedHashMap<String, MutableList<String>>()
            for (c in allCorrect) {
                val d = dec(c.lang)
                val ts = taps(d, gr(c.lang), c.word)
                val res = d.decide(c.word, ts, previous = -1, swears = false)
                val key = "${c.lang}/${c.cat}"
                val s = brokenByCat.getOrPut(key) { IntArray(2) }
                s[0]++
                if (res.replace != null) {
                    broken++; s[1]++
                    brokenSamples.getOrPut(key) { ArrayList() }.let {
                        if (it.size < 8) it.add("'${c.word}'->'${res.replace}'")
                    }
                }
            }
            val nonPersonalTotal = allCorrect.count { !it.personal }
            val nonPersonalBroken = allCorrect.count { !it.personal && dec(it.lang).decide(it.word, taps(dec(it.lang), gr(it.lang), it.word), -1, false).replace != null }
            val personalSplitBroken = if (!personalOn) allCorrect.count { it.personal && dec(it.lang).decide(it.word, taps(dec(it.lang), gr(it.lang), it.word), -1, false).replace?.contains(' ') == true } else 0
            println("CORRECT (personal=${if (personalOn) "ON" else "OFF"}): broken=$broken/${allCorrect.size} (non-personal: $nonPersonalBroken/$nonPersonalTotal, personal-splits: $personalSplitBroken)")
            assertTrue("non-personal broken $nonPersonalBroken above 7", nonPersonalBroken <= 7)
            if (personalOn) assertTrue("personal-ON broken $broken above 7", broken <= 7)
            for ((k, s) in brokenByCat) if (s[1] > 0) println("  $k: broken=${s[1]}/${s[0]} samples=${brokenSamples[k]}")
        }

        // Phase 3: noisy taps (slightly off-centre correct common words, jitter sigma=0.35*spreadX/Y)
        enDecoder.personal = null
        frDecoder.personal = null
        var noisyTotal = 0
        var noisyBroken = 0
        val noiseRng = Random(999)
        fun gaussian() = (noiseRng.nextDouble() + noiseRng.nextDouble() + noiseRng.nextDouble() - 1.5) * 1.15
        for (c in allCorrect.filter { it.cat in listOf("common", "double") }.take(400)) {
            val d = dec(c.lang); val g = gr(c.lang)
            val ts = c.word.map { ch ->
                val p = g.centres.getValue(ch)
                d.score(g, p.x + gaussian() * g.spreadX * 0.6, p.y + gaussian() * g.verticalSpread * 0.6)
            }
            noisyTotal++
            if (d.decide(c.word, ts, -1, false).replace != null) noisyBroken++
        }
        println("NOISY CORRECT (0.6 sigma): broken=$noisyBroken/$noisyTotal")
        assertTrue("noisy broken $noisyBroken above 0", noisyBroken == 0)

        // Phase 4: latency benchmark (after warmup)
        val benchWords = (enTypos.take(200) + enCorrect.take(200) + frTypos.take(200) + frCorrect.take(200))
        val benchPairs = allTypos.take(300).map { it.lang to it.typed } + allCorrect.filter { !it.personal }.take(300).map { it.lang to it.word }
        // Warmup
        for ((lang, w) in benchPairs) {
            val d = dec(lang); val g = gr(lang)
            d.decide(w, taps(d, g, w), -1, false)
        }
        var keyCount = 0
        val keyStart = System.nanoTime()
        repeat(5) {
            for ((lang, w) in benchPairs) {
                val d = dec(lang); val g = gr(lang)
                for (ch in w) {
                    val p = g.centres[ch] ?: continue
                    d.score(g, p.x, p.y)
                    keyCount++
                }
            }
        }
        val keyMs = (System.nanoTime() - keyStart) / 1_000_000.0 / keyCount

        val precomputed = benchPairs.map { (lang, w) -> Triple(lang, w, taps(dec(lang), gr(lang), w)) }
        var wordCount = 0
        val wordStart = System.nanoTime()
        repeat(3) {
            for ((lang, w, ts) in precomputed) {
                dec(lang).decide(w, ts, -1, false)
                wordCount++
            }
        }
        val wordMs = (System.nanoTime() - wordStart) / 1_000_000.0 / wordCount
        println("LATENCY: ${"%.4f".format(keyMs)} ms/key ($keyCount keys), ${"%.3f".format(wordMs)} ms/word ($wordCount words)")
        // Unseen compound words (like brand names/usernames) must rarely split.
        println("== COMPOUND GUARD (300 each) ==")
        val compRng = Random(777)
        for (lang in listOf("en", "fr", "de")) {
            val model = when (lang) {
                "en" -> enModel
                "fr" -> frModel
                else -> TypingModel.file(File("src/main/assets/typing/de.hextm"), "de")
            }
            val baseGrid = when (lang) {
                "en" -> enGrid
                "fr" -> frGrid
                else -> layout("de")
            }
            val roots = ArrayList<String>()
            for (i in 0 until model.words) {
                val w = model.text(i)
                if (w.length in 3..6 && isAsciiLower(w) && model.frequencyCost(i) in 55..85 && !model.neverSuggest.blocks(i, false))
                    roots.add(w)
            }
            roots.shuffle(compRng)
            val compounds = LinkedHashSet<String>()
            var tries = 0
            while (compounds.size < 300 && tries++ < 15000) {
                val a = roots.random(compRng); val b = roots.random(compRng)
                val joined = a + b
                if (a != b && model.pairCost(model.index(a), model.index(b)) < 0 && model.index(joined) < 0 && !model.known(joined))
                    compounds.add(joined)
            }
            val d = SpatialDecoder(model)
            val compSplit = compounds.count { d.decide(it, taps(d, baseGrid, it), -1, false).replace?.contains(' ') == true }
            println("  $lang compSplit=$compSplit/${compounds.size} (missedSpaceCost=${"%.3f".format(baseGrid.missedSpaceCost)})")
        }
        // Floors anchored to the measured improvements on this independent dev set.
        assertTrue("dev typos fixed $fixed below 1700", fixed >= 1700)
        assertTrue("benchWords should not be empty", benchWords.isNotEmpty())
    }
}
