package com.oddbitlab.hox.speech

import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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

/** ✓ in the last 200 ms before the recording ceiling must not earn the limit note when the drain
 * fills the remainder — the note says why the recording stopped, and the person tapped ✓, not the limit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureDrainLimitTest {
    private class Fake : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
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

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    @Test fun aTickInTheLast200MsBeforeTheCeilingKeepsNoLimitNote() {
        SpeechPreferences(app).noiseReduction = false
        // Auto-stop is fixed at Off, so the ceiling is the ten-minute safety limit (MicCapture.kt).
        val limit = 16_000 * 60 * RECORDING_SAFETY_MINUTES
        val body = limit - 3_200                                    // ✓ lands 200 ms before the ceiling
        val sample = Utterance().say(1_000, 0).pcm()                 // cycled speech, no pause to cut at
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val nonBlocking = AtomicInteger()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            var pos = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) {
                    if (nonBlocking.get() >= 3_200) return 0
                    val n = minOf(size, 3_200 - nonBlocking.get())
                    for (i in 0 until n) { data[offset + i] = sample[pos]; pos = (pos + 1) % sample.size }
                    nonBlocking.addAndGet(n)
                    return n
                }
                if (at >= body) return 0
                if (at >= body - 640) { reached.countDown(); release.await(20, TimeUnit.SECONDS) }
                val n = minOf(size, body - at)
                for (i in 0 until n) { data[offset + i] = sample[pos]; pos = (pos + 1) % sample.size }
                at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val mic = MicCapture(app, Fake(), DictationPlace.Home,
            update = { _, note -> notes += note }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertEquals("the drain must fill the remainder exactly", 3_200, nonBlocking.get())
        assertEquals("All of it.", texts.single().trim())
        assertTrue("✓ before the ceiling must not earn the limit note: $notes",
            notes.none { it == RECORDING_LIMIT_NOTE })
    }
}
