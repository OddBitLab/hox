package com.oddbitlab.hox.typing

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.BufferedReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** One question to the late-correction model: may [word], between [left] and [next], be another of [candidates] (the
 * typed word first)? [cut] says [left] is the end of a longer text, so its first word may be a piece of one. [careful]
 * asks for a clearer lead: [word] is of a kind the model is less sure about, such as one no list knows. [glued] is there
 * when [word] may be two or three: [LateSplits.complete] adds those readings. */
internal class LateAsk(val language: String, val left: String, val word: String, val next: String,
                       val candidates: List<LateCandidate>, val cut: Boolean, val careful: Boolean = false,
                       val glued: LateGlued? = null) {
    /** With [more] to choose among; a word there twice keeps the reading its letters are nearer to. */
    fun with(more: List<LateCandidate>): LateAsk {
        val all = LinkedHashMap<String, LateCandidate>()
        for (c in candidates + more) if (all[c.word].let { it == null || c.spatial < it.spatial }) all[c.word] = c
        return LateAsk(language, left, word, next, all.values.toList(), cut, careful)
    }
}

/** What answers a [LateAsk]. One thread owns it. */
internal interface LateJudge : AutoCloseable {
    /** Sound-alike words the search adds to the candidates, per language. */
    val extra: Map<String, Map<String, List<String>>>

    /** The candidate to show: the typed one when it stays. */
    fun decide(ask: LateAsk): String

    /** Drops the text kept from earlier questions: the next one is about another field. */
    fun forget()

    /** Reads [left] ahead of a question about its last word, until [stop]: that question then has less to read, and the
     * same answer. [cut] as in [LateAsk]. */
    fun readAhead(language: String, left: String, cut: Boolean, stop: () -> Boolean) {}

    /** How many tokens the last decision had to read. */
    val newTokens: Int get() = 0
}

/** The model itself, two ONNX graphs. The encoder reads one token a step over a key/value cache kept from word to word;
 * the decision head scores the candidates against the states of the last [FixerInput.CONTEXT] tokens. */
internal class FixerModel(
    encoderGraph: ByteBuffer,
    headGraph: ByteBuffer,
    private val tokenizer: FixerTokenizer,
    private val rules: FixerRules,
    override val extra: Map<String, Map<String, List<String>>>,
) : LateJudge {
    private val env = OrtEnvironment.getEnvironment()
    private val encoder: OrtSession
    private val head: OrtSession
    private val layers: Long
    private val heads: Long
    private val width: Long
    private val dim: Int

    // The encoded tokens, their states, and the key/value cache over exactly those.
    private val tokens = IntArray(MAX_TOKENS)
    private var size = 0
    private val states: FloatArray
    private var past: Past
    private var window = emptyList<String>()
    override var newTokens = 0
        private set

    private class Past(val keys: OnnxTensor, val values: OnnxTensor, private val owner: AutoCloseable?) : AutoCloseable {
        override fun close() {
            if (owner != null) owner.close() else { keys.close(); values.close() }
        }
    }

    init {
        val sessions = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(1)
            options.setInterOpNumThreads(1)
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            val first = env.createSession(encoderGraph, options)
            first to try {
                env.createSession(headGraph, options)
            } catch (e: Exception) {
                first.close()
                throw e
            }
        }
        encoder = sessions.first
        head = sessions.second
        val shape = (encoder.inputInfo.getValue("past_k").info as TensorInfo).shape
        layers = shape[0]
        heads = shape[2]
        width = shape[4]
        dim = (heads * width).toInt()
        states = FloatArray(MAX_TOKENS * dim)
        past = emptyPast()
    }

    override fun decide(ask: LateAsk): String {
        newTokens = 0
        val candidates = FixerInput.prune(ask.candidates)
        val words = candidates.map { it.word }
        if (words.size < 2) return words[0]
        val scores = scores(ask, candidates) ?: return words[0]
        return rules.decide(ask.language, words, scores, ask.careful)
    }

    /** The head's score of each of [candidates], or null when the text cannot fit the model. */
    fun scores(ask: LateAsk, candidates: List<LateCandidate>): FloatArray? {
        var words = FixerInput.words(ask.left + ask.word + " " + ask.next)
        var row = FixerInput.words(ask.left).size
        if (ask.cut && row > 0) {
            words = words.subList(1, words.size)
            row--
            val earlier = continued(words)
            words = window.subList(0, earlier) + words
            row += earlier
        }
        if (row >= words.size) return null
        val pieces = words.map(tokenizer::encode)
        var total = PREFIX + pieces.sumOf { it.size }
        var from = 0
        if (total > MAX_TOKENS) while (from < minOf(row, words.size - 2) && total > RESTART_TOKENS) total -= pieces[from++].size
        if (total > MAX_TOKENS) return null
        words = words.subList(from, words.size)
        row -= from

        val ids = IntArray(total)
        val wordOf = IntArray(total) { -1 }
        ids[0] = start(ask.language)
        ids[1] = TYPING
        var at = PREFIX
        var readout = 0
        for (i in words.indices) {
            for (id in pieces[from + i]) { ids[at] = id; wordOf[at] = i; at++ }
            if (i == minOf(row + 1, words.lastIndex)) readout = at - 1
        }
        val same = alreadyRead(ids)
        truncate(same)
        for (i in same until total) step(ids[i])
        newTokens = total - same
        window = ArrayList(words)
        return head(candidates, wordOf, row, readout)
    }

    private fun start(language: String) = if (language == "fr") FRENCH else ENGLISH

    private fun alreadyRead(ids: IntArray): Int {
        var same = 0
        while (same < minOf(size, ids.size) && tokens[same] == ids[same]) same++
        return same
    }

    /** Only the cache of read tokens moves. The kept window stays the last question's, so the next one lays out the very
     * tokens it would have without this, and finds more of them read. */
    override fun readAhead(language: String, left: String, cut: Boolean, stop: () -> Boolean) {
        var words = FixerInput.words(left)
        if (cut && words.size > 1) {
            words = words.subList(1, words.size)
            words = window.subList(0, continued(words)) + words
        }
        val ids = intArrayOf(start(language), TYPING) + words.flatMap { tokenizer.encode(it).asList() }
        // The question will start again from its last words.
        if (ids.size >= MAX_TOKENS) return
        val same = alreadyRead(ids)
        if (same == ids.size || stop()) return
        truncate(same)
        for (i in same until ids.size) { if (stop()) return; step(ids[i]) }
    }

    // How many words of the kept window come before [now]: the text the engine no longer shows. The two must agree from
    // there to at least the last two kept words, the only ones a correction may since have changed.
    private fun continued(now: List<String>): Int {
        for (start in window.indices) {
            var same = 0
            while (start + same < window.size && same < now.size && window[start + same] == now[same]) same++
            if (same >= OVERLAP && start + same >= window.size - 2) return start
        }
        return 0
    }

    override fun forget() {
        window = emptyList()
        truncate(0)
    }

    override fun close() {
        past.close()
        encoder.close()
        head.close()
    }

    private fun floats(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private fun emptyPast(): Past {
        val shape = longArrayOf(layers, 1, heads, 0, width)
        return Past(OnnxTensor.createTensor(env, floats(0), shape), OnnxTensor.createTensor(env, floats(0), shape), null)
    }

    private fun truncate(length: Int) {
        if (length == size) return
        val next = if (length == 0) emptyPast() else Past(prefix(past.keys, length), prefix(past.values, length), null)
        past.close()
        past = next
        size = length
    }

    // The first [length] positions of a (layers, 1, heads, size, width) cache.
    private fun prefix(cache: OnnxTensor, length: Int): OnnxTensor {
        val source = cache.floatBuffer
        val blocks = (layers * heads).toInt()
        val hidden = width.toInt()
        val out = floats(blocks * length * hidden)
        for (block in 0 until blocks) {
            val begin = block * size * hidden
            source.limit(begin + length * hidden).position(begin)
            out.put(source)
        }
        out.rewind()
        return OnnxTensor.createTensor(env, out, longArrayOf(layers, 1, heads, length.toLong(), width))
    }

    // One token at a time: the int8 graph scales its activations per tensor, so a batch would not give the same states.
    private fun step(id: Int) {
        OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(id.toLong())), longArrayOf(1, 1)).use { token ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(size.toLong())), longArrayOf(1)).use { position ->
                val result = encoder.run(mapOf("ids" to token, "pos" to position, "past_k" to past.keys, "past_v" to past.values))
                val next = try {
                    (result.get(0) as OnnxTensor).floatBuffer.get(states, size * dim, dim)
                    Past(result.get(1) as OnnxTensor, result.get(2) as OnnxTensor, result)
                } catch (e: Exception) {
                    result.close()
                    throw e
                }
                past.close()
                past = next
                tokens[size++] = id
            }
        }
    }

    private fun head(candidates: List<LateCandidate>, wordOf: IntArray, row: Int, readout: Int): FloatArray {
        val context = FixerInput.CONTEXT
        val ctx = floats(context * dim)
        val ctxMask = FloatArray(context)
        val ctxDist = LongArray(context)
        for (i in 0 until context) {
            val position = readout - (context - 1) + i
            val at = maxOf(position, 0)
            ctx.put(states, at * dim, dim)
            ctxMask[i] = if (position >= 0) 1f else 0f
            ctxDist[i] = ((wordOf[at] - row).coerceIn(FixerInput.DIST_MIN, FixerInput.DIST_MAX) - FixerInput.DIST_MIN).toLong()
        }
        ctx.rewind()
        val k = FixerInput.CANDIDATES
        val p = FixerInput.PIECES
        val g = FixerInput.GRAMS
        val f = FixerInput.FEATURES
        val pieces = LongArray(k * p)
        val pieceMask = FloatArray(k * p)
        val grams = LongArray(k * g)
        val gramMask = FloatArray(k * g)
        val features = FloatArray(k * f)
        val mask = FloatArray(k)
        candidates.forEachIndexed { c, candidate ->
            val ids = tokenizer.encode(candidate.word)
            for (i in 0 until minOf(ids.size, p)) { pieces[c * p + i] = ids[i].toLong(); pieceMask[c * p + i] = 1f }
            val hashed = FixerInput.ngrams(candidate.word)
            for (i in hashed.indices) { grams[c * g + i] = hashed[i].toLong(); gramMask[c * g + i] = 1f }
            FixerInput.features(candidate, c == 0).copyInto(features, c * f)
            mask[c] = 1f
        }
        val inputs = LinkedHashMap<String, OnnxTensor>()
        try {
            fun floats(name: String, data: FloatBuffer, vararg shape: Long) {
                inputs[name] = OnnxTensor.createTensor(env, data, shape)
            }
            fun floats(name: String, data: FloatArray, vararg shape: Long) = floats(name, FloatBuffer.wrap(data), *shape)
            fun longs(name: String, data: LongArray, vararg shape: Long) {
                inputs[name] = OnnxTensor.createTensor(env, LongBuffer.wrap(data), shape)
            }
            floats("ctx", ctx, 1, context.toLong(), dim.toLong())
            floats("ctx_mask", ctxMask, 1, context.toLong())
            longs("ctx_dist", ctxDist, 1, context.toLong())
            longs("cand_pieces", pieces, 1, k.toLong(), p.toLong())
            floats("cand_piece_mask", pieceMask, 1, k.toLong(), p.toLong())
            longs("cand_ngrams", grams, 1, k.toLong(), g.toLong())
            floats("cand_ngram_mask", gramMask, 1, k.toLong(), g.toLong())
            floats("cand_feat", features, 1, k.toLong(), f.toLong())
            floats("cand_mask", mask, 1, k.toLong())
            head.run(inputs).use { result ->
                val scores = FloatArray(candidates.size)
                (result.get(0) as OnnxTensor).floatBuffer.get(scores)
                return scores
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    companion object {
        const val FOLDER = "fixer"
        private const val PREFIX = 2
        private const val ENGLISH = 4
        private const val FRENCH = 5
        private const val TYPING = 6
        private const val MAX_TOKENS = 256
        private const val RESTART_TOKENS = 66
        private const val OVERLAP = 3

        /** [graph] maps a file of the asset folder into memory, [text] opens one for reading. */
        fun load(graph: (String) -> ByteBuffer, text: (String) -> BufferedReader): FixerModel {
            val tokenizer = text("tokenizer.tsv").useLines { FixerTokenizer(it) }
            val rules = text("rules.tsv").useLines { FixerRules(it) }
            val extra = text("extra.tsv").useLines { lines ->
                lines.map { it.split('\t') }.groupBy { it[0] }
                    .mapValues { (_, rows) -> rows.associate { it[1] to it[2].split(' ') } }
            }
            return FixerModel(graph("encoder_step_int8.onnx"), graph("decision_head_int8.onnx"), tokenizer, rules, extra)
        }
    }
}
