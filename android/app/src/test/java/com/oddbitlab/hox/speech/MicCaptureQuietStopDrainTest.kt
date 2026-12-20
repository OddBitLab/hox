package com.oddbitlab.hox.speech

import android.os.Looper
import java.util.Collections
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
import kotlin.math.abs

/** A recording the recognizer service ends by itself — quiet after the speech (SpeechEnd) — stops where
 * the quiet rule decided. The drain must not read up to 200 ms more, or the next sentence's first word is
 * appended, cut mid-word, and returned to the asking app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureQuietStopDrainTest {
    private class Fake : Recognizer {
        val decoded: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            decoded += pcm.copyOf(count)
            return Heard("All of it.")
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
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

    @Test fun aQuietStopReadsNothingPastTheQuietPoint() {
        SpeechPreferences(app).noiseReduction = false
        val head = Utterance().say(1_000, 0).apply { quiet(400) }.pcm()  // speech, then 400 ms of room
        val tone = ShortArray(3_200) { if (it % 2 == 0) 20_000 else -20_000 } // the next sentence, starting
        val nonBlocking = AtomicInteger()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            var toneAt = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) {
                    if (toneAt >= tone.size) return 0
                    val n = minOf(size, tone.size - toneAt)
                    tone.copyInto(data, offset, toneAt, toneAt + n); toneAt += n
                    nonBlocking.addAndGet(n)
                    return n
                }
                if (at >= head.size) return 0
                val n = minOf(size, head.size - at)
                head.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
        mic.start(options, end = SpeechEnd(300, 8_000))
        until("text") { texts.isNotEmpty() }

        assertEquals("All of it.", texts.single().trim())
        assertEquals("a quiet stop must not drain past the quiet point", 0, nonBlocking.get())
        assertTrue("the next sentence's start was drained into the result",
            fake.decoded.single().none { abs(it.toInt()) > 10_000 })
    }
}
