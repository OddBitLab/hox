package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow
import kotlin.math.sqrt

/** Synthetic dictations, made as desktop's pause_segmenter.rs tests make them. */
internal class Utterance(private val floorDb: Double = -70.0) {
    private var seed = 7
    private val audio = ArrayList<Short>()
    fun noise(ms: Int, levelDb: Double) = repeat(ms * 16) {
        seed = seed * 1_664_525 + 1_013_904_223
        val amplitude = 10.0.pow(levelDb / 20) * sqrt(3.0)
        audio += (amplitude * ((seed ushr 8) / 16_777_216.0 * 2 - 1) * 32768).toInt().toShort()
    }
    fun quiet(ms: Int) = if (floorDb.isFinite()) noise(ms, floorDb) else repeat(ms * 16) { audio += 0 }
    /** Syllable-like bursts with 60 ms dips to the room's level, then a pause. */
    fun say(speechMs: Int, pauseMs: Int): Utterance {
        var left = speechMs
        while (left > 0) {
            val burst = if (left <= 360) left else 240
            noise(burst, -20.0); left -= burst
            if (left > 0) { quiet(60); left -= 60 }
        }
        quiet(pauseMs)
        return this
    }
    fun pcm() = audio.toShortArray()
}

class PauseSegmenterTest {
    private fun cuts(pcm: ShortArray, chunk: Int = 320): List<Int> {
        val segmenter = PauseSegmenter()
        return (0 until pcm.size step chunk).map { segmenter.push(pcm, it, minOf(it + chunk, pcm.size)) }.filter { it >= 0 }
    }
    private fun ms(vararg parts: Pair<Int, Int>) =
        cuts(Utterance().apply { parts.forEach { say(it.first, it.second) } }.pcm()).map { it / 16 }

    @Test fun shortDictationsStayWholeAndLongOnesAreCut() {
        assertEquals(emptyList<Int>(), ms(4_000 to 800, 4_000 to 0))
        // 650 ms rounds up to 660 ms of frames; the cut keeps half that pause.
        assertEquals(listOf(5_530), ms(5_200 to 800, 2_000 to 0))
        assertEquals(listOf(12_830, 26_630), ms(12_500 to 800, 13_000 to 800, 4_000 to 0))
    }

    @Test fun waitsForClausePausesAndRelaxesAfterEighteenSeconds() {
        assertEquals(emptyList<Int>(), ms(4_000 to 800, 1_000 to 0))
        assertEquals(emptyList<Int>(), ms(5_200 to 600, 1_000 to 0))
        assertEquals(listOf(5_530), ms(5_200 to 660, 1_000 to 0))
        assertEquals(emptyList<Int>(), ms(12_500 to 600, 1_000 to 0))
        assertEquals(listOf(12_830), ms(12_500 to 660, 1_000 to 0))
        assertEquals(emptyList<Int>(), ms(18_500 to 460, 1_000 to 0))
        assertEquals(listOf(18_740), ms(18_500 to 480, 1_000 to 0))
    }

    @Test fun theBlockSizeDoesNotMatter() {
        val pcm = Utterance().say(5_200, 800).say(6_000, 900).say(1_000, 0).pcm()
        assertEquals(cuts(pcm, 320), cuts(pcm, 147))
        assertEquals(cuts(pcm, 320), cuts(pcm, 640))
    }

    @Test fun aNoisyRoomIsCutAtPausesAndNeverOnItsOwn() {
        assertEquals(2, cuts(Utterance(-40.0).say(5_200, 1_000).say(5_200, 1_000).say(500, 0).pcm()).size)
        assertTrue(cuts(Utterance().apply { noise(20_000, -40.0) }.pcm()).isEmpty())
    }

    @Test fun digitalSilenceIsAPauseAndLeadingSilenceNeverCuts() {
        assertEquals(3, cuts(Utterance(Double.NEGATIVE_INFINITY).say(5_200, 1_000).say(5_200, 2_000).say(5_200, 1_000).say(500, 0).pcm()).size)
        assertTrue(cuts(ShortArray(80_000) + Utterance().say(2_000, 0).pcm()).isEmpty())
    }

    /** Labs › Dictation sounds zeroes the recording's head: the room's noise after it must still read as a pause. */
    @Test fun aZeroedHeadIsNotTheRoom() {
        assertEquals(1, cuts(ShortArray(9_600) + Utterance(-45.0).apply { quiet(300) }.say(5_200, 800).say(1_000, 0).pcm()).size)
    }

    @Test fun aCutNotTakenLeavesALongerPiece() {
        val pcm = Utterance().say(5_200, 800).say(2_000, 800).say(1_000, 0).pcm()
        val segmenter = PauseSegmenter()
        val found = mutableListOf<Int>()
        for (at in pcm.indices step 320) segmenter.push(pcm, at, minOf(at + 320, pcm.size)).let {
            if (it >= 0) { found += it / 16; if (found.size == 1) segmenter.setPieceStart(0) }
        }
        assertEquals(listOf(5_530, 8_330), found)
    }
}
