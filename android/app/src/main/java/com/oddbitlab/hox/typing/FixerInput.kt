package com.oddbitlab.hox.typing

import java.util.zip.CRC32

/** What the late-correction model reads besides its tokens, computed exactly as in its training. */
internal object FixerInput {
    const val CANDIDATES = 12
    const val PIECES = 16
    const val GRAMS = 48
    const val FEATURES = 8
    const val CONTEXT = 32
    const val DIST_MIN = -16
    const val DIST_MAX = 8
    private const val BUCKETS = 8192
    private const val WORD_CHARS = 24
    private const val GAP = 9.0

    /** [text]'s words, split at any Unicode space. */
    fun words(text: String): List<String> {
        val out = ArrayList<String>()
        var start = -1
        for (i in text.indices) {
            val c = text[i]
            if (c.isWhitespace() || Character.isSpaceChar(c) || c == '\u0085') {
                if (start >= 0) out += text.substring(start, i)
                start = -1
            } else if (start < 0) start = i
        }
        if (start >= 0) out += text.substring(start)
        return out
    }

    /** Hashed character 3-, 2- and 1-grams of "<word>". */
    fun ngrams(word: String): IntArray {
        val kept = if (word.codePointCount(0, word.length) <= WORD_CHARS) word
            else word.substring(0, word.offsetByCodePoints(0, WORD_CHARS))
        val w = "<$kept>"
        val starts = ArrayList<Int>()
        var at = 0
        while (at < w.length) { starts += at; at += Character.charCount(w.codePointAt(at)) }
        starts += w.length
        val out = ArrayList<Int>(GRAMS)
        val crc = CRC32()
        for (n in 3 downTo 1) for (i in 0..starts.size - 1 - n) {
            if (out.size == GRAMS) break
            crc.reset()
            crc.update(w.substring(starts[i], starts[i + n]).toByteArray(Charsets.UTF_8))
            out += (crc.value % BUCKETS).toInt()
        }
        return out.toIntArray()
    }

    fun features(candidate: LateCandidate, current: Boolean): FloatArray {
        val out = FloatArray(FEATURES)
        out[0] = if (current) 1f else 0f
        out[1] = half(minOf(candidate.spatial, 40.0) / 10.0)
        out[2] = half(minOf(candidate.lm, 80.0) / 40.0)
        out[3] = if (candidate.hasNextPair) 1f else 0f
        out[4] = half(candidate.nextDelta.coerceIn(-40.0, 40.0) / 10.0)
        return out
    }

    /** [x] rounded to 16-bit floating point, as the training data stores its features. */
    fun half(x: Double): Float {
        if (x == 0.0 || x.isNaN()) return x.toFloat()
        val exponent = Math.getExponent(x)
        val step = Math.scalb(1.0, if (exponent < -14) -24 else exponent - 10)
        return (Math.rint(x / step) * step).toFloat()
    }

    /** The candidates the model sees, the typed word (first) always among them. */
    fun prune(candidates: List<LateCandidate>): List<LateCandidate> {
        var keep = candidates.indices.filter { it == 0 || candidates[it].spatial - candidates[0].spatial <= GAP + 1e-9 }
        if (keep.size > CANDIDATES) {
            val best = keep.drop(1).sortedWith(compareBy<Int>({ candidates[it].spatial + candidates[it].lm },
                { candidates[it].spatial }, { it })).take(CANDIDATES - 1)
            keep = listOf(0) + best.sorted()
        }
        return keep.map { candidates[it] }
    }
}
