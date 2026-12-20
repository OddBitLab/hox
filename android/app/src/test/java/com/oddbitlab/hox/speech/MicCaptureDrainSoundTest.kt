package com.oddbitlab.hox.speech

import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** The drain after ✓ must zero what the start sound's guard zeroes and feed the enhancer the zeroed
 * samples, exactly as the read loop does — the start sound is never transcribed (DictationSounds.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureDrainSoundTest {
    private class Fake : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
    }

    /** Records what the enhancer is fed — (offset, count, loudest sample) per block — and that flush ran. */
    private class RecordingDenoiser : StreamingDenoiser {
        override val delaySamples = 0
        val fed = Collections.synchronizedList(mutableListOf<Triple<Int, Int, Int>>())
        @Volatile var flushed = false
        override fun process(pcm: ShortArray, offset: Int, count: Int) {
            var loudest = 0
            for (i in 0 until count) loudest = maxOf(loudest, kotlin.math.abs(pcm[offset + i].toInt()))
            fed += Triple(offset, count, loudest)
        }
        override fun flush(pcm: ShortArray, offset: Int): Int { flushed = true; return 0 }
        override fun close() {}
    }

    private val app = RuntimeEnvironment.getApplication()
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close(); capture = null
        ShadowAudioRecord.clearSource()
        SpeechPreferences(app).noiseReduction = true
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    @Test fun theDrainZeroesWhatTheStartSoundsGuardZeroesBeforeFeedingTheEnhancer() {
        SpeechPreferences(app).noiseReduction = true
        val body = Utterance().say(400, 0).pcm()                       // 6,400 samples the loop reads
        val tone = ShortArray(3_200) { if (it % 2 == 0) 20_000 else -20_000 } // the sound's tail, waiting in the recorder
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            var toneAt = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) {
                    if (toneAt >= tone.size) return 0
                    val n = minOf(size, tone.size - toneAt)
                    tone.copyInto(data, offset, toneAt, toneAt + n); toneAt += n
                    return n
                }
                if (at >= body.size) return 0
                if (at >= body.size - 640) { reached.countDown(); release.await(20, TimeUnit.SECONDS) }
                val n = minOf(size, body.size - at)
                body.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val denoiser = RecordingDenoiser()
        val mic = MicCapture(app, Fake(), DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { _, _, _, _ -> },
            power = { SpeculationPower(true, false, 100, true) },
            denoiserFactory = { denoiser }).also { capture = it }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        // The start sound is still pending when ✓ lands (its set never loaded): the loop's guard zeroes
        // everything read from now on, and the drain must too. Set on the ticket directly — Robolectric
        // cannot load and play the sound set — while the recorder holds its last block.
        val ticket = MicCapture::class.java.getDeclaredField("active").apply { isAccessible = true }.get(mic)!!
        ticket.javaClass.getDeclaredField("startPending").apply { isAccessible = true }.setBoolean(ticket, true)
        mic.finish()
        release.countDown()
        // Wait for the drain to finish (the enhancer's flush runs right after it) without idling the main
        // looper: nothing may clear the pending guard before the drain has read.
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!denoiser.flushed && System.nanoTime() < deadline) Thread.sleep(2)
        assertTrue("the drain never ran", denoiser.flushed)
        until("idle") { mic.phase == SpeechPhase.Idle }

        val drained = denoiser.fed.filter { it.first >= body.size }
        assertTrue("the drain fed the enhancer nothing", drained.isNotEmpty())
        assertTrue("the start sound's tail reached the enhancer raw from the drain: $drained",
            drained.all { it.third == 0 })
    }
}
