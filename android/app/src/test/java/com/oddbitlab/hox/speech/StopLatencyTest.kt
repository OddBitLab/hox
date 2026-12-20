package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stop-to-decode helpers: whole-buffer trimming, skipping a redundant speech measurement, and the VAD warm-up. */
class StopLatencyTest {
    private fun samples(n: Int) = ShortArray(n) { (it % 1000).toShort() }

    @Test fun trimmedSpeechReturnsTheWholeExactBufferWithoutCopying() {
        val pcm = samples(20_000)
        assertSame(pcm, trimmedSpeech(pcm, -1, 0, pcm.size))
    }

    @Test fun trimmedSpeechReturnsTheWholeBufferWhenSpeechMarginsCoverIt() {
        val pcm = samples(20_000)
        assertSame(pcm, trimmedSpeech(pcm, 5_000, 19_999, pcm.size))
    }

    @Test fun trimmedSpeechViewKeepsOnlyCountSamplesOfALongerRecordingBuffer() {
        val pcm = samples(30_000)
        val input = trimmedSpeechInput(pcm, -1, 0, 20_000)
        assertSame(pcm, input.pcm)
        assertEquals(20_000, input.count)
        val copy = trimmedSpeech(pcm, -1, 0, 20_000)
        assertNotSame(pcm, copy)
        assertEquals(20_000, copy.size)
        assertTrue(copy.contentEquals(pcm.copyOf(20_000)))
    }

    @Test fun trimmedSpeechStillPadsWholeShortAudioToElevenHundredMilliseconds() {
        val pcm = samples(10_000)
        val input = trimmedSpeechInput(pcm, -1, 0, pcm.size)
        assertNotSame(pcm, input.pcm)
        assertEquals(17_600, input.count)
        assertEquals(17_600, input.pcm.size)
        assertTrue(input.pcm.copyOfRange(0, pcm.size).contentEquals(pcm))
        assertTrue(input.pcm.copyOfRange(pcm.size, 17_600).all { it == 0.toShort() })
    }

    @Test fun trimmedSpeechStillCopiesAndPadsWhenSpeechIsTrimmed() {
        val pcm = samples(15_000)
        val trimmed = trimmedSpeech(pcm, 100, 1_000, pcm.size)
        val span = speechSpan(100, 1_000, pcm.size)
        val kept = span.last + 1 - span.first
        assertTrue(kept < 17_600)
        assertEquals(17_600, trimmed.size)
        assertTrue(trimmed.copyOfRange(0, kept).contentEquals(pcm.copyOfRange(span.first, span.last + 1)))
        assertTrue(trimmed.copyOfRange(kept, trimmed.size).all { it == 0.toShort() })
    }

    @Test fun trimmedSpeechCopiesWhenTheTrimDropsSamplesFromTheRecording() {
        val pcm = samples(40_000)
        val trimmed = trimmedSpeech(pcm, 20_000, 22_000, pcm.size)
        val span = speechSpan(20_000, 22_000, pcm.size)
        assertNotSame(pcm, trimmed)
        assertEquals(span.last + 1 - span.first, trimmed.size)
        assertTrue(trimmed.contentEquals(pcm.copyOfRange(span.first, span.last + 1)))
    }

    @Test fun speculationInputMatchesOnlyTheDecodedPrefixOfAReusedBuffer() {
        val options = SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false)
        val audio = samples(20_000)
        val speculation = Speculation(SpeculationKind.Whole, audio.copyOf(), audio.size, options, "mox", 1L, audio.size - 1)
        val buffer = audio.copyOf(30_000)
        assertTrue(speculation.inputMatches(buffer, audio.size, options, "mox"))
        buffer[audio.size - 1] = (buffer[audio.size - 1] + 1).toShort()
        assertFalse(speculation.inputMatches(buffer, audio.size, options, "mox"))
    }

    @Test fun speechAfterGateSkipsTheSecondScanWhenNothingChanged() {
        val pcm = samples(20_000)
        val first = measureSpeech(pcm, pcm.size)
        val gate = NoiseGateResult(pcm, speech = true, changed = false, mutedMs = 0, keptMs = 0, segments = 0)
        var scans = 0
        val result = speechAfterGate(first, gate, pcm.size, 16_000) { _, _, _, _ ->
            scans++
            first
        }
        assertSame(first, result)
        assertEquals(0, scans)
    }

    @Test fun speechAfterGateMeasuresTheGatedAudioAgainWhenItChanged() {
        val pcm = samples(20_000)
        val first = measureSpeech(pcm, pcm.size)
        val gated = ShortArray(pcm.size)
        val gate = NoiseGateResult(gated, speech = true, changed = true, mutedMs = 10, keptMs = 0, segments = 1)
        var scans = 0
        var seen: ShortArray? = null
        var seenCount = -1
        var seenThreshold: Double? = null
        val result = speechAfterGate(first, gate, gated.size, 16_000) { audio, count, _, threshold ->
            scans++
            seen = audio
            seenCount = count
            seenThreshold = threshold
            measureSpeech(audio, count, 16_000, threshold)
        }
        assertEquals(1, scans)
        assertSame(gated, seen)
        assertEquals(gated.size, seenCount)
        assertEquals(first.thresholdDb, seenThreshold!!, 0.0)
        assertNotSame(first, result)
        assertEquals(-1, result.edges.first)
    }

    @Test fun vadWarmupRunsTheInjectedCallAtMostOnce() {
        var calls = 0
        val warmup = VadWarmup()
        warmup.warm { calls++ }
        warmup.warm { calls++ }
        assertEquals(1, calls)
    }

    @Test fun vadWarmupSwallowsAFailedCallAndNeverRetries() {
        var calls = 0
        val logs = mutableListOf<String>()
        val warmup = VadWarmup { logs += it }
        warmup.warm {
            calls++
            throw IllegalStateException("no VAD")
        }
        warmup.warm { calls++ }
        assertEquals(1, calls)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("warm-up", ignoreCase = true))
    }
}
