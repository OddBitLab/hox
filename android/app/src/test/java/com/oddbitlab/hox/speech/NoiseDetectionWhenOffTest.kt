package com.oddbitlab.hox.speech

import android.os.Looper
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** Noise-only detection (and VAD warm-up) must run even when Noise reduction is OFF;
 * the switch only controls changing the sound (high-pass, denoiser, suppressor, gate muting). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NoiseDetectionWhenOffTest {
    private class Fake : Recognizer {
        val whole: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        override fun pieceModel(options: SpeechOptions): String? = null
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            whole += pcm.copyOf(count)
            return Heard("Invented.")
        }
        override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? = null
    }

    private val app = RuntimeEnvironment.getApplication()
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val notes: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close(); capture = null
        ShadowAudioRecord.clearSource()
        SpeechPreferences(app).noiseReduction = true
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

    @Test fun vadWarmupStillRunsWhenNoiseReductionIsOff() {
        val pcm = Utterance().say(1_000, 500).pcm()
        val fake = Fake()
        microphone(pcm)
        SpeechPreferences(app).noiseReduction = false
        var calls = 0
        capture = MicCapture(app, fake, DictationPlace.Home,
            update = { _, note -> notes += note }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) },
            denoiserFactory = { null },
            vadWarmup = VadWarmup(),
            vadWarm = { calls++ })
        capture!!.start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("VAD warm-up must run even when Noise reduction is off", 1, calls)
    }
}
