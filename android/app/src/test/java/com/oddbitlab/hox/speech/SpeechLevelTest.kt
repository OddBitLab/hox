package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class SpeechLevelTest {
    private fun tone(ms: Int, rmsDb: Double): ShortArray {
        val amplitude = 10.0.pow(rmsDb / 20) * sqrt(2.0) * 32768
        return ShortArray(ms * 16) { (sin(2 * PI * 300 * it / 16_000) * amplitude).toInt().toShort() }
    }

    private fun rmsDb(pcm: ShortArray): Double {
        var e = 0.0
        for (s in pcm) e += s.toDouble() * s
        return 20 * log10(sqrt(e / pcm.size) / 32768)
    }

    @Test fun `whisper level speech is raised to the target`() {
        val quiet = tone(2000, -50.0)
        val out = SpeechLevel.levelled(quiet, quiet.size)
        assertEquals(SpeechLevel.TARGET_DB, rmsDb(out), 0.5)
    }

    @Test fun `normal speech goes through untouched`() {
        val loud = tone(2000, -18.0)
        assertSame(loud, SpeechLevel.levelled(loud, loud.size))
    }

    @Test fun `gain stops at the maximum`() {
        val faint = tone(2000, -80.0)
        assertEquals(SpeechLevel.MAX_GAIN_DB, SpeechLevel.gainDb(faint, faint.size), 0.01)
    }

    @Test fun `a click keeps the gain under the clipping point`() {
        val quiet = tone(2000, -50.0)
        quiet[5000] = 16_000
        val out = SpeechLevel.levelled(quiet, quiet.size)
        assertTrue(out.maxOf { abs(it.toInt()) } <= (10.0.pow(SpeechLevel.PEAK_DB / 20) * 32768).toInt() + 1)
    }

    @Test fun `pauses do not count as quiet speech`() {
        val speech = tone(1000, -30.0)
        val withPause = speech + ShortArray(16_000 * 3) + speech
        assertEquals(SpeechLevel.TARGET_DB + 30.0, SpeechLevel.gainDb(withPause, withPause.size), 0.5)
    }

    @Test fun `silence and empty input are left alone`() {
        val silence = ShortArray(16_000)
        assertSame(silence, SpeechLevel.levelled(silence, silence.size))
        assertEquals(0.0, SpeechLevel.gainDb(ShortArray(0), 0), 0.0)
    }

    @Test fun `the input array is never changed and only count samples are used`() {
        val quiet = tone(2000, -50.0)
        val copy = quiet.copyOf()
        val out = SpeechLevel.levelled(quiet, 16_000)
        assertTrue(quiet.contentEquals(copy))
        assertEquals(16_000, out.size)
    }
}
