package com.oddbitlab.hox.typing

import java.io.File
import java.util.Locale
import org.junit.Assume
import org.junit.Test

/**
 * The late-correction word-pair model (TypingWord.lateRevision) applied to speech-to-text output,
 * where there are no taps: a candidate's spatial cost is its prior (0 for the word as recognized,
 * LateWords.confusionCost for the LateWords confusion spellings). Runs only when HOX_DICT_BENCH
 * points at a directory holding en.jsonl and fr.jsonl (lines {"id":..,"ref":..,"hyp":..,"sec":..}).
 * Writes out/pair-<lang>.jsonl there ({"id":..,"ref":..,"hyp":..,"fixed":..} per input line) and,
 * when HOX_LATE_DUMP is set, one line per considered word to $HOX_LATE_DUMP/dict-<lang>.jsonl.
 *
 * Each hyp is split into words and separators (words are runs of letters with inner apostrophes and
 * hyphens; everything else stays a separator) and walked left to right with the shipped settings
 * only (LateWords' margin, confusion cost and unseen pair, SpatialDecoder's lmWeight); nothing is
 * tuned on this data. A word is skipped when it holds an apostrophe, hyphen or digit, is all caps,
 * is a capitalized name (not the first word of the text and not after . ! ?), is shorter than two
 * letters in English, has no space-separated next word, or when it or its next word is outside the
 * model. The previous word is the already-fixed one, and only when spaces alone separate them. A
 * word changes only when the cheapest other candidate beats it by LateWords.margin, has a stored
 * pair with the next word, and that pair favours it over the current word (lateRevision's checks);
 * a leading capital is kept. In the dump lines word/prev/next/chosen are the surface forms as they
 * stand in the text, candidates' "w" the lowercase spellings as scored, and "words"/"seps" the
 * hyp's own tokenization.
 */
class DictationFixBenchTest {

    private class Line(val id: Long, val ref: String, val hyp: String)

    /** The hyp split into words and separators: [seps] has one more entry than [words], and
     * seps[0] + words[0] + seps[1] + words[1] + … + seps[last] rebuilds the text unchanged. */
    private class Tokens(val words: List<String>, val seps: List<String>)

    /** One scored candidate: [prior] its spatial cost here, [lm] its word-pair cost, [cost] their
     * sum, [hasNextPair] whether the model stores its pair with the next word, [nextDelta] how much
     * that pair favours it over the current word. */
    private class Cand(val w: String, val prior: Double, val lm: Double, val cost: Double,
                       val hasNextPair: Boolean, val nextDelta: Double)

    /** A minimal JSON reader for the bench's flat input lines: string, number, boolean, null. */
    private class Json(private val s: String) {
        private var i = 0
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun str(): String {
            ws()
            check(i < s.length && s[i] == '"') { "JSON: string expected at $i" }
            i++
            val b = StringBuilder()
            while (i < s.length) {
                when (val c = s[i++]) {
                    '"' -> return b.toString()
                    '\\' -> {
                        check(i < s.length) { "JSON: escape at end of line" }
                        when (val e = s[i++]) {
                            '"' -> b.append('"')
                            '\\' -> b.append('\\')
                            '/' -> b.append('/')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                check(i + 4 <= s.length) { "JSON: bad \\u escape" }
                                b.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> error("JSON: bad escape \\$e")
                        }
                    }
                    else -> b.append(c)
                }
            }
            error("JSON: unterminated string")
        }
        fun obj(): Map<String, Any?> {
            val out = LinkedHashMap<String, Any?>()
            ws()
            check(i < s.length && s[i] == '{') { "JSON: object expected" }
            i++
            ws()
            if (i < s.length && s[i] == '}') return out
            while (true) {
                val key = str()
                ws()
                check(i < s.length && s[i] == ':') { "JSON: ':' expected at $i" }
                i++
                ws()
                check(i < s.length) { "JSON: value expected at $i" }
                out[key] = when {
                    s[i] == '"' -> str()
                    s.startsWith("true", i) -> { i += 4; true }
                    s.startsWith("false", i) -> { i += 5; false }
                    s.startsWith("null", i) -> { i += 4; null }
                    else -> {
                        val start = i
                        while (i < s.length && s[i] in "0123456789+-.eE") i++
                        check(i > start) { "JSON: bad value at $start" }
                        s.substring(start, i).toDouble()
                    }
                }
                ws()
                check(i < s.length) { "JSON: ',' or '}' expected" }
                when (s[i]) {
                    ',' -> i++
                    '}' -> return out
                    else -> error("JSON: ',' or '}' expected at $i")
                }
            }
        }
    }

    /** Words are runs of letters with inner apostrophes (' and ’) and hyphens; everything else
     * (spaces, punctuation, digits) is a separator. */
    private fun tokenize(text: String): Tokens {
        val words = ArrayList<String>()
        val seps = ArrayList<String>()
        val n = text.length
        var i = 0
        fun wordChar(at: Int): Boolean {
            val c = text[at]
            if (c.isLetter()) return true
            if (c != '\'' && c != '\u2019' && c != '-') return false
            return at > 0 && at + 1 < n && text[at - 1].isLetter() && text[at + 1].isLetter()
        }
        val sep = StringBuilder()
        while (i < n) {
            if (wordChar(i)) {
                val start = i
                while (i < n && wordChar(i)) i++
                words.add(text.substring(start, i))
                seps.add(sep.toString())
                sep.setLength(0)
            } else {
                sep.append(text[i])
                i++
            }
        }
        seps.add(sep.toString())
        return Tokens(words, seps)
    }

    private fun rebuild(words: List<String>, seps: List<String>): String = buildString {
        for (k in words.indices) { append(seps[k]); append(words[k]) }
        append(seps[words.size])
    }

    /** Whether the separator before a word ends a sentence (. ! ?, closing quotes and brackets aside). */
    private fun endsSentence(sep: String): Boolean {
        val t = sep.trimEnd { it.isWhitespace() || it in "\"'’”)]»" }
        return t.lastOrNull()?.let { it in ".!?" } == true
    }

    private fun jsonEsc(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }

    private fun jsonNum(d: Double) = if (d.isFinite()) d.toString() else "null"

    private fun jsonStr(s: String?) = if (s == null) "null" else "\"${jsonEsc(s)}\""

    private fun jsonList(items: List<String>) = items.joinToString(",", "[", "]") { jsonStr(it) }

    @Test fun dictationFixBench() {
        val dirEnv = System.getenv("HOX_DICT_BENCH")
        if (dirEnv.isNullOrEmpty() || !File(dirEnv).isDirectory) {
            Assume.assumeTrue("HOX_DICT_BENCH is not set", false)
            return
        }
        val dir = File(dirEnv)
        val langs = listOf("en", "fr")
        val inputs = HashMap<String, List<Line>>()
        for (lang in langs) {
            val f = File(dir, "$lang.jsonl")
            if (!f.isFile) {
                Assume.assumeTrue("missing input $f", false)
                return
            }
            inputs[lang] = f.readLines().filter { it.isNotBlank() }.map { raw ->
                val o = Json(raw).obj()
                Line((o["id"] as? Number)?.toLong() ?: error("line without id: $raw"),
                    o["ref"] as? String ?: "", o["hyp"] as? String ?: error("line without hyp: $raw"))
            }
        }
        val dumpDir = System.getenv("HOX_LATE_DUMP")?.takeIf { it.isNotEmpty() }?.let {
            val f = File(it)
            check(f.mkdirs() || f.isDirectory) { "cannot create $f" }
            f
        }
        val outDir = File(dir, "out")
        check(outDir.mkdirs() || outDir.isDirectory) { "cannot create $outDir" }

        for (lang in langs) {
            val model = TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)
            val lmW = SpatialDecoder(model).lmWeight
            val unseen = LateWords.unseenPair(lang)
            val margin = LateWords.margin(lang)
            val confusion = LateWords.confusionCost(lang)
            val pairOut = StringBuilder()
            val dumpOut = if (dumpDir != null) StringBuilder() else null
            var words = 0
            var considered = 0
            var changed = 0
            var skipMark = 0
            var skipCaps = 0
            var skipName = 0
            var skipShort = 0
            var skipNoNext = 0
            var skipNextUnknown = 0
            var skipWordUnknown = 0
            val examples = ArrayList<String>()

            for (line in inputs.getValue(lang)) {
                val tok = tokenize(line.hyp)
                check(rebuild(tok.words, tok.seps) == line.hyp) { "tokenizer changed the text: ${line.hyp}" }
                val ws = tok.words.toMutableList()
                val n = ws.size
                words += n
                fun spacesOnly(k: Int) = tok.seps[k].isNotEmpty() && tok.seps[k].all { it == ' ' }
                for (i in 0 until n) {
                    val word0 = ws[i]
                    if (word0.any { it == '\'' || it == '\u2019' || it == '-' || it.isDigit() }) { skipMark++; continue }
                    if (word0.all { it.isUpperCase() }) { skipCaps++; continue }
                    if (lang == "en" && word0.count { it.isLetter() } < 2) { skipShort++; continue }
                    if (word0.first().isUpperCase() && i > 0 && !endsSentence(tok.seps[i])) { skipName++; continue }
                    // The next word must exist and be separated by spaces alone: it is the evidence.
                    if (i + 1 >= n || !spacesOnly(i + 1)) { skipNoNext++; continue }
                    val prev = if (i > 0 && spacesOnly(i)) ws[i - 1] else null
                    val next = ws[i + 1]
                    val prevLower = prev?.lowercase(Locale.ROOT)?.replace('\u2019', '\'')
                    val nextLower = next.lowercase(Locale.ROOT).replace('\u2019', '\'')
                    val nextIdx = model.index(nextLower)
                    if (nextIdx < 0) { skipNextUnknown++; continue }
                    val c0 = word0.lowercase(Locale.ROOT)
                    val c0Idx = model.index(c0)
                    if (c0Idx < 0) { skipWordUnknown++; continue }
                    considered++
                    val prevIdx = model.context(prevLower ?: "")
                    // pairs exactly as in lateRevision, unseen pair included.
                    fun pairs(a: Int, b: Int) = model.languageCost(a, b) +
                        if (a >= 0 && model.pairCost(a, b) < 0) unseen else 0.0
                    // Candidates: the word itself first, then its LateWords confusion spellings.
                    val spellings = ArrayList<String>()
                    val priors = ArrayList<Double>()
                    spellings.add(c0); priors.add(0.0)
                    for (c in LateWords.candidates(lang, c0, model)) {
                        if (c == c0) continue
                        spellings.add(c); priors.add(confusion)
                    }
                    val cands = ArrayList<Cand>(spellings.size)
                    for (k in spellings.indices) {
                        val idx = model.index(spellings[k])
                        if (idx < 0) continue
                        val lm = lmW * (pairs(prevIdx, idx) + pairs(idx, nextIdx))
                        cands.add(Cand(spellings[k], priors[k], lm, priors[k] + lm,
                            model.hasPair(spellings[k], nextLower), pairs(c0Idx, nextIdx) - pairs(idx, nextIdx)))
                    }
                    val c0Cost = cands[0].cost
                    var best: Cand? = null
                    for (k in 1 until cands.size) {
                        val c = cands[k]
                        if (best == null || c.cost < best.cost) best = c
                    }
                    // lateRevision's checks: margin, a stored pair with the next word, and that pair
                    // favouring the candidate over the current word.
                    val b = best
                    var chosen: String? = null
                    if (b != null && c0Cost - b.cost >= margin && b.hasNextPair && b.nextDelta > 0) {
                        val result = if (word0.first().isUpperCase())
                            b.w.replaceFirstChar { it.uppercase(Locale.ROOT) } else b.w
                        chosen = result.takeIf { it != word0 }
                    }
                    if (dumpOut != null) {
                        val cb = StringBuilder()
                        cb.append("{\"lang\":").append(jsonStr(lang)).append(",\"id\":").append(line.id)
                            .append(",\"tok\":").append(i)
                            .append(",\"words\":").append(jsonList(tok.words))
                            .append(",\"seps\":").append(jsonList(tok.seps))
                            .append(",\"word\":").append(jsonStr(word0))
                            .append(",\"prev\":").append(jsonStr(prev))
                            .append(",\"next\":").append(jsonStr(next))
                            .append(",\"chosen\":").append(jsonStr(chosen))
                            .append(",\"candidates\":[")
                        cands.forEachIndexed { k, c ->
                            if (k > 0) cb.append(',')
                            cb.append("{\"w\":").append(jsonStr(c.w))
                                .append(",\"prior\":").append(jsonNum(c.prior))
                                .append(",\"lm\":").append(jsonNum(c.lm))
                                .append(",\"hasNextPair\":").append(c.hasNextPair)
                                .append(",\"nextDelta\":").append(jsonNum(c.nextDelta)).append('}')
                        }
                        dumpOut.append(cb.append("]}")).append('\n')
                    }
                    if (chosen != null) {
                        ws[i] = chosen
                        changed++
                        if (examples.size < 10) {
                            val leftCtx = ws.subList(maxOf(0, i - 2), i).joinToString(" ")
                            val rightCtx = ws.subList(i + 1, minOf(n, i + 3)).joinToString(" ")
                            examples.add("id=${line.id} tok=$i: \"$leftCtx\" [$word0 -> $chosen] \"$rightCtx\"")
                        }
                    }
                }
                val fixed = rebuild(ws, tok.seps)
                pairOut.append("{\"id\":").append(line.id)
                    .append(",\"ref\":").append(jsonStr(line.ref))
                    .append(",\"hyp\":").append(jsonStr(line.hyp))
                    .append(",\"fixed\":").append(jsonStr(fixed)).append("}\n")
            }
            val pairFile = File(outDir, "pair-$lang.jsonl")
            pairFile.writeText(pairOut.toString())
            if (dumpDir != null && dumpOut != null) File(dumpDir, "dict-$lang.jsonl").writeText(dumpOut.toString())
            println("dict $lang: words=$words considered=$considered changed=$changed -> $pairFile" +
                " (skipped: mark=$skipMark allCaps=$skipCaps name=$skipName short=$skipShort" +
                " noNext=$skipNoNext nextUnknown=$skipNextUnknown wordUnknown=$skipWordUnknown)")
            for (e in examples) println("  $e")
        }
    }
}
