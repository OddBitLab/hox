package com.oddbitlab.hox.speech

import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

/** Audio still sitting in AudioRecord's buffer when ✓ is tapped must be drained before stop,
 * bounded to at most about 200 ms, without blocking when the buffer is empty. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureDrainTest {
    private class Fake : Recognizer {
        val decoded: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            decoded += pcm.copyOf(count)
            return Heard("All words.")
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

    private fun newCapture(fake: Fake): MicCapture {
        SpeechPreferences(app).noiseReduction = false
        return MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
    }

    @Test fun drainsBufferedTailAudioWaitingInRecorderAtTick() {
        val body = Utterance().say(1_200, 0).pcm()       // 19,200 samples
        val tail = Utterance().say(160, 0).pcm()         // 2,560 samples waiting in AudioRecord buffer
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val nonBlockingSamples = AtomicInteger()

        val source = object : ShadowAudioRecord.AudioRecordSource {
            var bodyAt = 0
            var tailAt = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (blocking) {
                    if (bodyAt >= body.size) return 0
                    if (bodyAt >= body.size - 640) {
                        reached.countDown()
                        release.await(20, TimeUnit.SECONDS)
                    }
                    val n = minOf(size, body.size - bodyAt)
                    body.copyInto(data, offset, bodyAt, bodyAt + n); bodyAt += n
                    return n
                } else {
                    if (tailAt >= tail.size) return 0
                    val n = minOf(size, tail.size - tailAt)
                    tail.copyInto(data, offset, tailAt, tailAt + n); tailAt += n
                    nonBlockingSamples.addAndGet(n)
                    return n
                }
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertEquals("Must drain the 160 ms tail waiting in AudioRecord", tail.size, nonBlockingSamples.get())
        assertTrue("Decoded audio (${fake.decoded.single().size}) must include the drained tail",
            fake.decoded.single().size >= body.size + tail.size)
    }

    @Test fun drainIsBoundedToAtMost200Ms() {
        val body = Utterance().say(1_200, 0).pcm()
        val hugeTail = Utterance().say(800, 0).pcm()     // 800 ms waiting, far above the 200 ms cap
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val nonBlockingSamples = AtomicInteger()

        val source = object : ShadowAudioRecord.AudioRecordSource {
            var bodyAt = 0
            var tailAt = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (blocking) {
                    if (bodyAt >= body.size) return 0
                    if (bodyAt >= body.size - 640) {
                        reached.countDown()
                        release.await(20, TimeUnit.SECONDS)
                    }
                    val n = minOf(size, body.size - bodyAt)
                    body.copyInto(data, offset, bodyAt, bodyAt + n); bodyAt += n
                    return n
                } else {
                    if (tailAt >= hugeTail.size) return 0
                    val n = minOf(size, hugeTail.size - tailAt)
                    hugeTail.copyInto(data, offset, tailAt, tailAt + n); tailAt += n
                    nonBlockingSamples.addAndGet(n)
                    return n
                }
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertTrue("Expected bounded drain (got ${nonBlockingSamples.get()} samples)",
            nonBlockingSamples.get() in 2_560..3_200)
    }

    @Test fun emptyBufferDrainReturnsImmediatelyWithoutExtraBlockingReads() {
        val body = Utterance().say(1_200, 0).pcm()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockingAfterFinish = AtomicInteger()
        val finished = AtomicBoolean(false)

        val source = object : ShadowAudioRecord.AudioRecordSource {
            var bodyAt = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) return 0
                if (finished.get()) blockingAfterFinish.incrementAndGet()
                if (bodyAt >= body.size) return 0
                if (bodyAt >= body.size - 640) {
                    reached.countDown()
                    release.await(20, TimeUnit.SECONDS)
                }
                val n = minOf(size, body.size - bodyAt)
                body.copyInto(data, offset, bodyAt, bodyAt + n); bodyAt += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        finished.set(true)
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertEquals(0, blockingAfterFinish.get())
    }
}
