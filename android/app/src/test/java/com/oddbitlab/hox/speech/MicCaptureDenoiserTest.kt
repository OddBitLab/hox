package com.oddbitlab.hox.speech

import android.os.Looper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The recording pipeline around the causal enhancer: ordered in-place blocks, its delayed tail, close, and the off path. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureDenoiserTest {
    private class Fake : Recognizer {
        val whole = mutableListOf<ShortArray>()
        override fun pieceModel(options: SpeechOptions): String? = null
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            whole += pcm.copyOf(count)
            return Heard("Heard.")
        }
        override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? = null
    }

    /** A deterministic stand-in with the same streaming contract as GTCRN: half level, 512 samples of latency. */
    private class DelayedHalfDenoiser : StreamingDenoiser {
        override val delaySamples = 512
        private val held = ArrayDeque<Short>().apply { repeat(delaySamples) { add(0) } }
        val blocks = mutableListOf<Pair<Int, Int>>()
        var flushAt = -1
        var flushed = 0
        @Volatile var flushCompleted = false
        var closed = false
        override fun process(pcm: ShortArray, offset: Int, count: Int) {
            blocks += offset to count
            for (i in 0 until count) {
                held.addLast((pcm[offset + i] / 2).toShort())
                pcm[offset + i] = held.removeFirst()
            }
        }
        override fun flush(pcm: ShortArray, offset: Int): Int {
            flushAt = offset
            flushed++
            repeat(delaySamples) { pcm[offset + it] = held.removeFirst() }
            flushCompleted = true
            return delaySamples
        }
        override fun close() { closed = true }
    }

    private val texts = mutableListOf<String>()
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close(); capture = null
        ShadowAudioRecord.clearSource()
        SpeechPreferences(RuntimeEnvironment.getApplication()).noiseReduction = true
    }

    private fun microphone(pcm: ShortArray) {
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) return 0
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    private fun today(pcm: ShortArray): ShortArray {
        val span = speechIn(pcm, 0, pcm.size)!!
        return pcm.copyOfRange(span.first, span.last + 1).let { it.copyOf(maxOf(it.size, 17_600)) }
    }

    private fun capture(
        fake: Fake,
        noiseReduction: Boolean,
        vadWarmup: VadWarmup = VadWarmup(),
        vadWarm: () -> Unit = {},
        denoiser: () -> StreamingDenoiser? = { null },
    ): MicCapture {
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = noiseReduction
        return MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) },
            denoiserFactory = denoiser,
            vadWarmup = vadWarmup,
            vadWarm = vadWarm).also { capture = it }
    }

    @Test fun theWholeModelHearsTheEnhancedStreamIncludingItsFlushedTail() {
        val pcm = Utterance().say(1_500, 800).pcm()
        val fake = Fake()
        val denoiser = DelayedHalfDenoiser()
        microphone(pcm)
        capture(fake, noiseReduction = true) { denoiser }.start(options)
        until("text") { texts.isNotEmpty() }

        assertTrue(denoiser.closed)
        assertEquals(1, denoiser.flushed)
        assertEquals(pcm.size, denoiser.flushAt)
        assertEquals(pcm.size, denoiser.blocks.sumOf { it.second })
        assertTrue(denoiser.blocks.zipWithNext().all { (a, b) -> a.first + a.second == b.first })

        // Expected pipeline: the existing high-pass filter first, then the deterministic causal half-level stream.
        val filtered = pcm.copyOf()
        HighPassFilter().process(filtered, 0, filtered.size)
        val enhanced = ShortArray(filtered.size + denoiser.delaySamples)
        for (i in filtered.indices) enhanced[i + denoiser.delaySamples] = (filtered[i] / 2).toShort()
        assertArrayEquals(today(enhanced), fake.whole.single())
    }

    @Test fun switchingNoiseReductionOffNeverCreatesTheEnhancer() {
        var created = 0
        val pcm = Utterance().say(1_000, 500).pcm()
        val fake = Fake()
        microphone(pcm)
        capture(fake, noiseReduction = false) {
            created++
            DelayedHalfDenoiser()
        }.start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals(0, created)
        assertArrayEquals(today(pcm), fake.whole.single())
    }

    @Test fun theEnhancersTailIsFlushedWhenTheLastChunkEndsJustShortOfIt() {
        // The second chunk grows to 2× the first, leaving less room than the tail; the last full block waits for ✓.
        val pcm = Utterance().say(60_000, 40).pcm()
        val fake = Fake()
        val denoiser = DelayedHalfDenoiser()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) return 0
                // The last block waits for ✓, so the read loop ends before it asks for another chunk.
                if (at >= pcm.size - 640) {
                    reached.countDown()
                    release.await(20, TimeUnit.SECONDS)
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
        val mic = capture(fake, noiseReduction = true) { denoiser }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertEquals(1, denoiser.flushed)
        assertEquals(pcm.size, denoiser.flushAt)
        assertTrue(denoiser.flushCompleted)
    }

    @Test fun vadWarmupRunsForADictationWithNoiseReductionOn() {
        val pcm = Utterance().say(1_000, 500).pcm()
        val fake = Fake()
        microphone(pcm)
        var calls = 0
        capture(fake, noiseReduction = true, vadWarmup = VadWarmup(), vadWarm = { calls++ }) { null }
            .start(options)
        until("vad warm-up") { calls == 1 }
        until("text") { texts.isNotEmpty() }
        assertEquals(1, calls)
    }

    @Test fun vadWarmupRunsEvenWhenNoiseReductionIsOff() {
        // Detection runs always; the switch only changes the sound. This expectation previously
        // pinned the old behaviour (warm-up skipped with the switch off), which was the bug.
        val pcm = Utterance().say(1_000, 500).pcm()
        val fake = Fake()
        microphone(pcm)
        var calls = 0
        capture(fake, noiseReduction = false, vadWarmup = VadWarmup(), vadWarm = { calls++ }) { null }
            .start(options)
        until("vad warm-up") { calls == 1 }
        until("text") { texts.isNotEmpty() }
        assertEquals("noise reduction off still warms the VAD", 1, calls)
    }
}
