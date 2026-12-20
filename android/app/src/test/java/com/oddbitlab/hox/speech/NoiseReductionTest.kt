package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class NoiseReductionTest {
    private fun tone(ms: Int, hz: Double, level: Double, out: MutableList<Short>) {
        repeat(ms * 16) { out += (sin(2 * PI * hz * it / 16_000) * level * 32768).toInt().toShort() }
    }
    private fun noise(ms: Int, level: Double, out: MutableList<Short>) {
        var seed = 11
        repeat(ms * 16) {
            seed = seed * 1_664_525 + 1_013_904_223
            out += ((((seed ushr 8) / 16_777_216.0) * 2 - 1) * level * 32768).toInt().toShort()
        }
    }
    private fun silence(ms: Int, out: MutableList<Short>) = repeat(ms * 16) { out += 0 }
    private fun rms(pcm: ShortArray, from: Int, to: Int): Double {
        var energy = 0.0
        for (i in from until to) energy += pcm[i].toDouble() * pcm[i]
        return sqrt(energy / (to - from)) / 32768
    }

    @Test fun highPassAttenuatesRumbleFarMoreThanSpeech() {
        fun filtered(hz: Double): ShortArray {
            val pcm = ShortArray(48_000) { (sin(2 * PI * hz * it / 16_000) * 10_000).toInt().toShort() }
            HighPassFilter().process(pcm, 0, pcm.size)
            return pcm
        }
        val rumble = filtered(50.0)
        val speech = filtered(1_000.0)
        val tail = 16_000
        val low = rms(rumble, tail, rumble.size)
        val high = rms(speech, tail, speech.size)
        assertTrue("50 Hz $low vs 1 kHz $high", high > low * 4)
    }

    @Test fun highPassBlocksAreOneContinuousFilter() {
        val pcm = ShortArray(4_800) { (sin(2 * PI * 300.0 * it / 16_000) * 12_000).toInt().toShort() }
        val whole = pcm.copyOf()
        val blocks = pcm.copyOf()
        HighPassFilter().process(whole, 0, whole.size)
        val filter = HighPassFilter()
        for (at in blocks.indices step 640) filter.process(blocks, at, minOf(at + 640, blocks.size))
        assertTrue(whole.contentEquals(blocks))
    }

    @Test fun pureNoiseWithNoVadSpeechIsRejected() {
        val audio = mutableListOf<Short>()
        noise(3_000, .02, audio)
        val pcm = audio.toShortArray()
        val result = applyNoiseGate(pcm, pcm.size, intArrayOf())
        assertFalse(result.speech)
        assertFalse(result.changed)
    }

    @Test fun loudTonalAudioTheVadMissedIsNotRejected() {
        val audio = mutableListOf<Short>()
        repeat(2_000 * 16) {
            val sample = sin(2 * PI * 300.0 * it / 16_000) * .018 +
                sin(2 * PI * 600.0 * it / 16_000) * .009 + sin(2 * PI * 900.0 * it / 16_000) * .005
            audio += (sample * 32768).toInt().toShort()
        }
        val pcm = audio.toShortArray()
        val result = applyNoiseGate(pcm, pcm.size, intArrayOf())
        assertTrue(result.speech)
        assertFalse(result.changed)
    }

    @Test fun quietEdgesStayUntouchedSoLivePiecesStayValid() {
        val audio = mutableListOf<Short>()
        silence(1_000, audio)
        tone(1_000, 300.0, .03, audio)
        silence(1_000, audio)
        val pcm = audio.toShortArray()
        val speech = intArrayOf(16_000, 32_000)
        val result = applyNoiseGate(pcm, pcm.size, speech)
        assertTrue(result.speech)
        assertFalse(result.changed)
        assertTrue(result.pcm.contentEquals(pcm))
    }

    @Test fun aLongNoisyTailIsMutedWithoutMovingSpeech() {
        val audio = mutableListOf<Short>()
        silence(500, audio)
        tone(1_000, 300.0, .03, audio)
        noise(1_500, .02, audio)
        val pcm = audio.toShortArray()
        val speech = intArrayOf(8_000, 24_000)
        val result = applyNoiseGate(pcm, pcm.size, speech)
        assertTrue(result.speech)
        assertTrue(result.changed)
        assertEquals(pcm.copyOfRange(8_000, 24_000).toList(), result.pcm.copyOfRange(8_000, 24_000).toList())
        assertTrue(result.pcm.copyOfRange(24_000, 40_000).all { it == 0.toShort() })
    }

    @Test fun quietSpeechInTheSameDictationIsNeverMuted() {
        // This is deliberately conservative: a trailing or whispered user phrase can be far below the loudest one,
        // so a speech-like segment is never dropped merely for its level.
        val audio = mutableListOf<Short>()
        tone(1_000, 250.0, .08, audio)
        silence(800, audio)
        tone(1_000, 350.0, .008, audio)
        val pcm = audio.toShortArray()
        val speech = intArrayOf(0, 16_000, 28_800, 44_800)
        val result = applyNoiseGate(pcm, pcm.size, speech)
        assertTrue(result.speech)
        assertTrue(result.pcm.copyOfRange(28_800, 44_800).contentEquals(pcm.copyOfRange(28_800, 44_800)))
    }

    @Test fun speechAtTheSameLevelIsNeverMuted() {
        val audio = mutableListOf<Short>()
        tone(1_000, 250.0, .03, audio)
        silence(800, audio)
        tone(1_000, 350.0, .03, audio)
        val pcm = audio.toShortArray()
        val speech = intArrayOf(0, 16_000, 28_800, 44_800)
        val result = applyNoiseGate(pcm, pcm.size, speech)
        assertTrue(result.speech)
        assertFalse(result.changed)
        assertTrue(result.pcm.contentEquals(pcm))
    }

    @Test fun anUnchangedGateReturnsTheInputArrayItself() {
        val audio = mutableListOf<Short>()
        silence(1_000, audio)
        tone(1_000, 300.0, .03, audio)
        silence(1_000, audio)
        val pcm = audio.toShortArray()
        val result = applyNoiseGate(pcm, pcm.size, intArrayOf(16_000, 32_000))
        assertTrue(result.speech)
        assertFalse(result.changed)
        assertSame(pcm, result.pcm)
    }

    @Test fun aChangedGateReturnsAnIdenticalGatedCopy() {
        val audio = mutableListOf<Short>()
        silence(500, audio)
        tone(1_000, 300.0, .03, audio)
        noise(1_500, .02, audio)
        val pcm = audio.toShortArray()
        val original = pcm.copyOf()
        val result = applyNoiseGate(pcm, pcm.size, intArrayOf(8_000, 24_000))
        assertTrue(result.changed)
        assertNotSame(pcm, result.pcm)
        assertArrayEquals(original, pcm)
        val expected = original.copyOf()
        expected.fill(0, 24_000, expected.size)
        assertArrayEquals(expected, result.pcm)
    }

    @Test fun harmonicNoiseOutsideTheSegmentsIsMuted() {
        // Measured with the real model: a guard that keeps harmonic stretches outside
        // the VAD segments let the model invent text from pink noise, fans, rings and melodies (14/150 report-half
        // recordings, words timestamped inside the noise stretch) while keeping no additional quiet words, so the
        // gate mutes by loudness only — harmonics alone never protect a stretch outside the segments.
        val audio = mutableListOf<Short>()
        tone(1_000, 300.0, .03, audio)
        for (f in listOf(262.0, 330.0, 392.0, 523.0)) {
            repeat(250 * 16) { i ->
                val s = sin(2 * PI * f * i / 16_000) + sin(2 * PI * 2 * f * i / 16_000) / 2 + sin(2 * PI * 3 * f * i / 16_000) / 3
                audio += (s * .02 * 32768 / 1.8).toInt().toShort()
            }
        }
        val pcm = audio.toShortArray()
        val result = applyNoiseGate(pcm, pcm.size, intArrayOf(0, 16_000))
        assertTrue(result.speech)
        assertTrue(result.changed)
        assertTrue(result.pcm.copyOfRange(0, 16_000).contentEquals(pcm.copyOfRange(0, 16_000)))
        assertTrue(result.pcm.copyOfRange(16_000, pcm.size).all { it == 0.toShort() })
    }
}
