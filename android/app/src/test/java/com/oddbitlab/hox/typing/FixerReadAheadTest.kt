package com.oddbitlab.hox.typing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading ahead changes no answer. The real graphs are not in the repository, so two tiny ones stand in, with the same
 * inputs and outputs: a token's state depends on the token, its place and all before it, and the scores on every state. */
class FixerReadAheadTest {
    /** Just enough of ONNX's file format to write such a graph. */
    private class Proto {
        val out = ByteArrayOutputStream()
        private fun varint(value: Long) {
            var v = value
            while (v and 0x7fL.inv() != 0L) { out.write((v and 0x7f or 0x80).toInt()); v = v ushr 7 }
            out.write(v.toInt())
        }
        fun int(field: Int, value: Long) = apply { varint(field * 8L); varint(value) }
        fun bytes(field: Int, value: ByteArray) = apply { varint(field * 8L + 2); varint(value.size.toLong()); out.write(value) }
        fun text(field: Int, value: String) = bytes(field, value.toByteArray())
        fun sub(field: Int, build: Proto.() -> Unit) = bytes(field, Proto().apply(build).out.toByteArray())
    }

    private class Graph {
        val body = Proto().text(2, "g")
        fun input(name: String, type: Long, vararg shape: Long) = value(11, name, type, shape)
        fun output(name: String, type: Long, vararg shape: Long) = value(12, name, type, shape)
        private fun value(field: Int, name: String, type: Long, shape: LongArray) {
            body.sub(field) { text(1, name); sub(2) { sub(1) { int(1, type); sub(2) {
                for ((i, d) in shape.withIndex()) sub(1) { if (d < 0) text(2, "$name$i") else int(1, d) }
            } } } }
        }
        fun floats(name: String, shape: LongArray, value: (Int) -> Float) = tensor(name, FLOAT, shape,
            ByteBuffer.allocate(4 * shape.fold(1L, Long::times).toInt()).order(ByteOrder.LITTLE_ENDIAN).apply { var i = 0; while (hasRemaining()) putFloat(value(i++)) })
        fun longs(name: String, vararg values: Long) = tensor(name, LONG, longArrayOf(values.size.toLong()),
            ByteBuffer.allocate(8 * values.size).order(ByteOrder.LITTLE_ENDIAN).apply { values.forEach(::putLong) })
        private fun tensor(name: String, type: Long, shape: LongArray, data: ByteBuffer) {
            body.sub(5) { shape.forEach { int(1, it) }; int(2, type); text(8, name); bytes(9, data.array()) }
        }
        fun node(op: String, inputs: List<String>, output: String, vararg attributes: Pair<String, Long>) {
            body.sub(1) {
                inputs.forEach { text(1, it) }; text(2, output); text(4, op)
                for ((name, value) in attributes) sub(5) { text(1, name); int(3, value); int(20, 2) }
            }
        }
        fun model(): ByteBuffer {
            val bytes = Proto().int(1, 7).bytes(7, body.out.toByteArray()).sub(8) { text(1, ""); int(2, 13) }.out.toByteArray()
            return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).apply { rewind() }
        }
    }

    private companion object {
        const val FLOAT = 1L
        const val LONG = 7L
        const val DIM = 4L

        fun encoder() = Graph().apply {
            input("ids", LONG, 1, 1); input("pos", LONG, 1)
            input("past_k", FLOAT, 1, 1, 1, -1, DIM); input("past_v", FLOAT, 1, 1, 1, -1, DIM)
            longs("one", 1, 1, 1, 1, 1); longs("flat", 1, 1, DIM); longs("time", 3)
            val row = longArrayOf(1, 1, 1, 1, DIM)
            floats("a", row) { 0.37f + it * 0.21f }; floats("b", row) { 0.11f + it * 0.07f }; floats("c", row) { 0.53f - it * 0.13f }
            node("Cast", listOf("ids"), "idf", "to" to FLOAT); node("Reshape", listOf("idf", "one"), "id5")
            node("Cast", listOf("pos"), "posf", "to" to FLOAT); node("Reshape", listOf("posf", "one"), "pos5")
            node("ReduceSum", listOf("past_k", "time"), "sum", "keepdims" to 1L)
            node("Mul", listOf("id5", "a"), "x"); node("Mul", listOf("pos5", "b"), "y"); node("Mul", listOf("sum", "c"), "z")
            node("Add", listOf("x", "y"), "xy"); node("Add", listOf("xy", "z"), "xyz"); node("Sin", listOf("xyz"), "k")
            node("Reshape", listOf("k", "flat"), "states")
            node("Concat", listOf("past_k", "k"), "now_k", "axis" to 3L); node("Concat", listOf("past_v", "k"), "now_v", "axis" to 3L)
            output("states", FLOAT, 1, 1, DIM)
            output("now_k", FLOAT, 1, 1, 1, -1, DIM); output("now_v", FLOAT, 1, 1, 1, -1, DIM)
        }.model()

        fun head() = Graph().apply {
            val context = FixerInput.CONTEXT.toLong(); val k = FixerInput.CANDIDATES.toLong()
            val pieces = FixerInput.PIECES.toLong(); val grams = FixerInput.GRAMS.toLong()
            input("ctx", FLOAT, 1, context, DIM); input("ctx_mask", FLOAT, 1, context); input("ctx_dist", LONG, 1, context)
            input("cand_pieces", LONG, 1, k, pieces); input("cand_piece_mask", FLOAT, 1, k, pieces)
            input("cand_ngrams", LONG, 1, k, grams); input("cand_ngram_mask", FLOAT, 1, k, grams)
            input("cand_feat", FLOAT, 1, k, FixerInput.FEATURES.toLong()); input("cand_mask", FLOAT, 1, k)
            floats("w", longArrayOf(1, context, DIM)) { 0.3f + (it % 17) * 0.05f }
            longs("last", 2); longs("both", 1, 2); longs("pair", 1, 1)
            node("Mul", listOf("ctx", "w"), "weighed"); node("ReduceSum", listOf("weighed", "both"), "all", "keepdims" to 0L)
            node("Reshape", listOf("all", "pair"), "read")
            node("Cast", listOf("cand_pieces"), "piecesf", "to" to FLOAT)
            node("ReduceSum", listOf("piecesf", "last"), "spelled", "keepdims" to 0L)
            node("Add", listOf("read", "spelled"), "both_read"); node("Sin", listOf("both_read"), "scores")
            output("scores", FLOAT, 1, k)
        }.model()
    }

    private fun model() = FixerModel(encoder(), head(),
        FixerTokenizer((List(7) { "0\tc\t<$it>" } + "0\tu\t<unk>" + (listOf("▁", "▁th", "ing", "er") + ('a'..'z').map { it.toString() })
            .mapIndexed { i, piece -> "-${i + 1}\tn\t$piece" } + List(256) { "0\tb\t<0x%02X>".format(it) }).asSequence()),
        FixerRules(emptySequence()), emptyMap())

    private val choice = listOf("form", "from", "for").mapIndexed { i, w -> LateCandidate(w, i * 0.5, 3.0 + i, false, 0.0) }
    private fun window(words: List<String>) = words.joinToString("") { "$it " }.takeLast(96)

    // As the engine asks once [words] stands before the cursor: about the word before the last, the last being the next word.
    private fun ask(words: List<String>, language: String): LateAsk {
        val before = window(words.dropLast(1))
        val word = words[words.size - 2]
        return LateAsk(language, before.dropLast(word.length + 1), word, words.last(), choice, before.length >= 96)
    }

    /** Two models read the same typing, one of them ahead as well: fully, cut short, or a text that is not the one asked
     * about later. Every score is the same to the last bit, past the window's edge and the longest text too. */
    @Test fun everyAnswerIsTheSameWithAndWithoutReadingAhead() {
        model().use { plain -> model().use { ahead ->
            for (seed in 1..3) {
                val random = Random(seed)
                val some = listOf("the", "thing", "form", "work", "a", "walker", "never", "é", "home", "and", "seeing", "dog")
                val words = ArrayList<String>()
                plain.forget(); ahead.forget()
                var less = 0; var more = 0
                repeat(170) { at ->
                    val language = if (seed == 3 && at > 80) "fr" else "en"
                    // A correction put another word there since.
                    if (words.size > 3 && random.nextInt(4) == 0) words[words.size - 2] = some.random(random)
                    val stopAfter = when (random.nextInt(4)) { 0 -> random.nextInt(4); else -> Int.MAX_VALUE }
                    var steps = 0
                    val read = if (random.nextInt(5) == 0) words + "other" else words
                    window(read).let { ahead.readAhead(language, it, it.length >= 96) { steps++ >= stopAfter } }
                    words += some.random(random)
                    if (words.size < 2) return@repeat
                    val one = plain.scores(ask(words, language), choice); val other = ahead.scores(ask(words, language), choice)
                    assertArrayEquals("seed $seed, word $at", one, other, 0f)
                    if (ahead.newTokens < plain.newTokens) less++ else if (ahead.newTokens > plain.newTokens) more++
                }
                assertTrue("read less $less times, more $more times", less > 40 && less > 3 * more)
            }
        } }
    }

    @Test fun aTextAlreadyThereIsReadBeforeTheFirstQuestion() {
        val words = "the dog never came home and the walker".split(' ')
        model().use { plain -> model().use { ahead ->
            window(words.dropLast(1)).let { ahead.readAhead("en", it, false) { false } }
            assertArrayEquals(plain.scores(ask(words, "en"), choice), ahead.scores(ask(words, "en"), choice), 0f)
            assertTrue("${plain.newTokens}", plain.newTokens > 20)
            assertTrue("only the next word: ${ahead.newTokens}", ahead.newTokens in 1..7)
        } }
    }

    @Test fun aQuestionStopsTheReadingAtTheNextToken() {
        model().use { model ->
            var asked = 0
            model.readAhead("en", "the dog never came home and the walker ", false) { asked++ == 3 }
            assertEquals("looked before each token", 4, asked)
        }
    }
}
