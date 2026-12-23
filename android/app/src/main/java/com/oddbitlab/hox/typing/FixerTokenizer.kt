package com.oddbitlab.hox.typing

import java.text.Normalizer

/** The late-correction model's tokenizer, one word at a time: SentencePiece's unigram search over the piece table of its
 * assets (one "score, kind, piece" line per id), with the same leading "▁", unknown score and byte fallback. */
internal class FixerTokenizer(lines: Sequence<String>) {
    private val pieces = HashMap<String, Int>(32768)
    private val scores: FloatArray
    private val bytes = IntArray(256)
    private var unknown = 0
    private var longest = 0
    private val unknownScore: Float

    init {
        val list = ArrayList<Float>(16384)
        var lowest = Float.MAX_VALUE
        for (line in lines) {
            val kind = line.indexOf('\t') + 1
            val score = line.substring(0, kind - 1).toFloat()
            val piece = line.substring(kind + 2)
            val id = list.size
            list += score
            when (line[kind]) {
                'n' -> { pieces[piece] = id; longest = maxOf(longest, piece.length); lowest = minOf(lowest, score) }
                'u' -> unknown = id
                'b' -> bytes[piece.substring(3, 5).toInt(16)] = id
            }
        }
        scores = list.toFloatArray()
        unknownScore = lowest - 10f
    }

    fun encode(word: String): IntArray {
        // As the library: its space mark never ends a text.
        val text = ("▁" + Normalizer.normalize(word, Normalizer.Form.NFC)).trimEnd('▁')
        val n = text.length
        val best = FloatArray(n + 1)
        val from = IntArray(n + 1) { -1 }
        val chosen = IntArray(n + 1)
        fun offer(start: Int, end: Int, id: Int, score: Float) {
            if (from[end] >= 0 && score <= best[end]) return
            best[end] = score; from[end] = start; chosen[end] = id
        }
        var start = 0
        while (start < n) {
            val first = start + Character.charCount(text.codePointAt(start))
            var single = false
            var end = first
            while (end - start <= longest) {
                val id = pieces[text.substring(start, end)]
                if (id != null) {
                    offer(start, end, id, best[start] + scores[id])
                    if (end == first) single = true
                }
                if (end == n) break
                end += Character.charCount(text.codePointAt(end))
            }
            if (!single) offer(start, first, unknown, best[start] + unknownScore)
            start = first
        }
        val reversed = ArrayList<Int>()
        var end = n
        while (end > 0) {
            val begin = from[end]
            if (chosen[end] == unknown) {
                val utf8 = text.substring(begin, end).toByteArray(Charsets.UTF_8)
                for (i in utf8.indices.reversed()) reversed += bytes[utf8[i].toInt() and 0xff]
            } else reversed += chosen[end]
            end = begin
        }
        return IntArray(reversed.size) { reversed[reversed.size - 1 - it] }
    }
}
