package com.oddbitlab.hox.speech

import android.os.Looper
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
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** A call or another app taking the microphone turns its samples into exact zeros and marks the capture silenced. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureMicLossTest {
    private class Fake : Recognizer {
        val calls = AtomicInteger()
        val decodedCounts: MutableList<Int> = Collections.synchronizedList(mutableListOf())
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            calls.incrementAndGet()
            decodedCounts += count
            return Heard("All of it.")
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val notes: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close()
        ShadowAudioRecord.clearSource()
        SpeechPreferences(app).apply {
            noiseReduction = true
            autoStop = DictationAutoStop.Off
        }
    }

    /** The microphone reads [pcm], then exact zeros (a muted capture) until something stops the recording. */
    private fun microphone(pcm: ShortArray, zeroBlocks: AtomicInteger) {
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) {
                    zeroBlocks.incrementAndGet()
                    data.fill(0, offset, offset + size)
                    return size
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    /** The microphone reads [pcm], signals [reached] when it runs out, and waits for [release] so the test taps ✓. */
    private fun finiteMicrophone(pcm: ShortArray, reached: CountDownLatch, release: CountDownLatch) {
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) {
                    reached.countDown()
                    release.await(20, TimeUnit.SECONDS)
                    return 0
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    private fun capture(recognizer: Recognizer, silenced: () -> Boolean = { false }): MicCapture {
        SpeechPreferences(app).noiseReduction = false
        return MicCapture(app, recognizer, DictationPlace.Home,
            update = { _, note -> notes += note }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) },
            captureSilenced = { silenced() }).also { capture = it }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    @Test fun aMicrophoneSilencedAfterSpeechStopsAndKeepsTheWords() {
        val zeros = AtomicInteger()
        val checks = AtomicInteger()
        val checkThread = AtomicReference<String>()
        microphone(Utterance().say(2_000, 800).pcm(), zeros)
        // One minute bounds the run if stopping fails.
        SpeechPreferences(app).autoStop = DictationAutoStop.One
        capture(Fake()) {
            checks.incrementAndGet()
            checkThread.set(Thread.currentThread().name)
            true
        }.start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertTrue("read ${zeros.get()} zero blocks", zeros.get() <= 40)
        assertEquals(1, checks.get())
        assertEquals("Hox dictation", checkThread.get())
        assertTrue(notes.none { it == MIC_MUTED_NOTE })
        // The stop is said, not silent.
        until("note") { notes.contains("Microphone unavailable. Try again.") }
    }

    @Test fun fiveSecondsOfZerosWithoutSilencingStaysOneDictation() {
        val first = Utterance().say(1_500, 0).pcm()
        val second = Utterance().say(1_500, 500).pcm()
        val pcm = first + ShortArray(5 * 16_000) + second
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        val checkThread = AtomicReference<String>()
        finiteMicrophone(pcm, reached, release)
        SpeechPreferences(app).autoStop = DictationAutoStop.One
        val fake = Fake()
        val mic = capture(fake) {
            checks.incrementAndGet()
            checkThread.set(Thread.currentThread().name)
            false
        }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertEquals(1, fake.calls.get())
        assertTrue("decoded ${fake.decodedCounts.single()} samples", fake.decodedCounts.single() > 5 * 16_000)
        assertTrue("checked ${checks.get()} times", checks.get() in 2..10)
        assertEquals("Hox dictation", checkThread.get())
        assertTrue(notes.none { it == MIC_MUTED_NOTE })
    }

    @Test fun anOrdinaryDictationNeverChecksSilenced() {
        val pcm = Utterance().say(2_000, 800).pcm()
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        finiteMicrophone(pcm, reached, release)
        val mic = capture(Fake()) {
            checks.incrementAndGet()
            true
        }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertEquals(0, checks.get())
    }

    @Test fun aMicrophoneMutedBeforeAnyAudioStillGivesItsOwnNote() {
        val zeros = AtomicInteger()
        val checks = AtomicInteger()
        microphone(ShortArray(0), zeros)
        SpeechPreferences(app).autoStop = DictationAutoStop.One
        capture(Fake()) {
            checks.incrementAndGet()
            false
        }.start(options)
        until("idle") { capture!!.phase == SpeechPhase.Idle }
        assertTrue(texts.isEmpty())
        assertTrue(notes.contains(MIC_MUTED_NOTE))
        assertEquals(0, checks.get())
    }

    @Test fun anExceptionInTheSilencedCheckChangesNothing() {
        val first = Utterance().say(1_500, 0).pcm()
        val second = Utterance().say(1_500, 500).pcm()
        val pcm = first + ShortArray(2 * 16_000) + second
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val checks = AtomicInteger()
        finiteMicrophone(pcm, reached, release)
        SpeechPreferences(app).autoStop = DictationAutoStop.One
        val fake = Fake()
        val mic = capture(fake) {
            checks.incrementAndGet()
            throw IllegalStateException("unavailable")
        }
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        mic.finish()
        release.countDown()
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertEquals(1, fake.calls.get())
        assertTrue("decoded ${fake.decodedCounts.single()} samples", fake.decodedCounts.single() > 2 * 16_000)
        assertTrue("checked ${checks.get()} times", checks.get() in 1..4)
        assertTrue(notes.none { it == MIC_MUTED_NOTE })
    }

    /** The microphone reads [pcm], then every read fails with [error] — a dead route that errors, not zeros. */
    private fun failingMicrophone(pcm: ShortArray, error: Int) {
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) return error
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    /** The microphone reads [pcm], then every read returns 0 — a route that reports nothing. */
    private fun emptyMicrophone(pcm: ShortArray) {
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

    @Test fun aReadErrorMidDictationKeepsTheWordsAndSaysTheMicStopped() {
        failingMicrophone(Utterance().say(1_500, 0).pcm(), -3)
        capture(Fake()).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertTrue("the microphone's loss goes unexplained: $notes",
            notes.contains("Microphone unavailable. Try again."))
    }

    @Test fun emptyReadsMidDictationKeepTheWordsAndSayTheMicStopped() {
        emptyMicrophone(Utterance().say(1_500, 0).pcm())
        capture(Fake()).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertTrue("the microphone's loss goes unexplained: $notes",
            notes.contains("Microphone unavailable. Try again."))
    }
}
