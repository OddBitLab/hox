package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Synthetic 16 kHz measurements of the adaptive energy gate. Levels are RMS dBFS, not peak dBFS. */
class VoiceGateTest {
    private fun rmsLevel(db: Double) = 10.0.pow(db / 20.0)

    private fun tone(ms: Int, db: Double, out: MutableList<Short>, hz: Double = 440.0) {
        val amplitude = rmsLevel(db) * sqrt(2.0)
        repeat(ms * 16) {
            out += (sin(2 * PI * hz * it / 16_000) * amplitude * 32768).toInt().toShort()
        }
    }

    private fun noise(ms: Int, db: Double, out: MutableList<Short>) {
        var seed = 17
        val amplitude = rmsLevel(db) * sqrt(3.0)
        repeat(ms * 16) {
            seed = seed * 1_664_525 + 1_013_904_223
            out += ((((seed ushr 8) / 16_777_216.0) * 2 - 1) * amplitude * 32768).toInt().toShort()
        }
    }

    private fun bursts(toneDb: Double, noiseDb: Double): ShortArray {
        val out = mutableListOf<Short>()
        noise(500, noiseDb, out)
        repeat(3) {
            tone(200, toneDb, out)
            noise(300, noiseDb, out)
        }
        noise(500, noiseDb, out)
        return out.toShortArray()
    }

    /** The fixed -48 dBFS gate exactly as it stood before this change. */
    private fun fixedSpeechIn(pcm: ShortArray, from: Int, to: Int, rate: Int = 16_000): IntRange? {
        val edges = SpeechEdges(rate)
        val block = rate / 25
        var at = from
        while (at < to) {
            val n = minOf(block, to - at)
            var energy = 0.0
            for (i in at until at + n) energy += pcm[i].toDouble() * pcm[i]
            edges.block(at - from, n, sqrt(energy / n) / 32768.0 > .004)
            at += n
        }
        if (edges.first < 0) return null
        val span = speechSpan(edges.first, edges.last, to - from, rate)
        return span.first + from..span.last + from
    }

    @Test fun ordinarySpeechOverOrdinaryNoiseKeepsTheSameEdges() {
        val pcm = bursts(toneDb = -25.0, noiseDb = -70.0)
        assertEquals(fixedSpeechIn(pcm, 0, pcm.size), speechIn(pcm, 0, pcm.size))
    }

    @Test fun whisperLevelBurstsOverQuieterNoiseAreVoiceNow() {
        val pcm = bursts(toneDb = -60.0, noiseDb = -80.0)
        assertNull(fixedSpeechIn(pcm, 0, pcm.size))
        assertNotNull(speechIn(pcm, 0, pcm.size))
    }

    @Test fun aLivePieceCanUseTheSessionsNoiseFloor() {
        val session = mutableListOf<Short>()
        noise(1_000, -80.0, session)
        val piece = mutableListOf<Short>()
        tone(240, -60.0, piece)
        noise(160, -80.0, piece)
        val thresholdDb = VoiceGate.thresholdForBlocks(blockRms(session.toShortArray(), 0, session.size))
        assertNull(fixedSpeechIn(piece.toShortArray(), 0, piece.size))
        assertNotNull(speechIn(piece.toShortArray(), 0, piece.size, thresholdDb = thresholdDb))
    }

    @Test fun steadyNoiseIsNotVoice() {
        val out = mutableListOf<Short>()
        noise(3_000, -60.0, out)
        assertNull(speechIn(out.toShortArray(), 0, out.size))
    }

    @Test fun digitalSilenceIsNotVoice() {
        val pcm = ShortArray(32_000)
        assertNull(speechIn(pcm, 0, pcm.size))
    }
}
