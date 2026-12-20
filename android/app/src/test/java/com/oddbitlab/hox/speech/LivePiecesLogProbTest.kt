package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A dictation stopped with several parts joined together is judged as a whole: the joined text keeps
 * the LOWEST piece's first-step end-of-text log-probability (LivePieces.finish), so one part that is
 * clearly speech protects the whole, and the value is missing when any piece's is (a value over only
 * part of the text would judge the wrong thing). */
class LivePiecesLogProbTest {
    /** A recording fed in 40 ms blocks, with a transcription thread that runs only when asked. Each decode
     * answers the next entry of [logs] (null: that piece's engine handed no value over). */
    private class Bench(pcm: ShortArray, private val logs: List<Double?>) {
        val tasks = ArrayDeque<() -> Unit>()
        var decodes = 0
        val live = LivePieces(pcm, { tasks.addLast(it) }, { "mox" }, { _, _ ->
            val i = decodes++
            Heard("Piece $i.", null, null, logs.getOrNull(i))
        })
        private val size = pcm.size
        fun work() { while (tasks.isNotEmpty()) tasks.removeFirst()() }
        fun record() {
            var at = 0
            while (at < size) { at = minOf(at + 640, size); live.heard(at); work() }
        }
        fun finish(): LivePieces.Joined? { work(); return live.finish(size, emptyList(), DictationLanguage.English) }
    }

    private val threeParts = Utterance().say(6_000, 900).say(7_000, 900).say(2_000, 300).pcm()

    @Test fun theJoinedTextKeepsTheLowestPiecesValue() {
        val bench = Bench(threeParts, listOf(-10.0, -20.0, -5.0))
        bench.record()
        val joined = bench.finish()!!
        assertEquals(3, bench.decodes)
        assertEquals("Piece 0. Piece 1. Piece 2.", joined.heard.text)
        assertEquals(-20.0, joined.heard.logProb!!, 0.0001)
    }

    @Test fun aPieceWithoutAValueMakesTheJoinedValueMissing() {
        val bench = Bench(threeParts, listOf(-10.0, null, -5.0))
        bench.record()
        val joined = bench.finish()!!
        assertEquals(3, bench.decodes)
        assertNull("a value over part of the text would judge the wrong thing", joined.heard.logProb)
    }

    @Test fun noValuesAnywhereMeansNoJoinedValue() {
        val bench = Bench(threeParts, listOf(null, null, null))
        bench.record()
        val joined = bench.finish()!!
        assertNull(joined.heard.logProb)
    }
}
