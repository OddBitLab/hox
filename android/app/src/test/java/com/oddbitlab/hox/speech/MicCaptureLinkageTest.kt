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

/** A LinkageError in the main transcribe task must end its ticket (or the dictation queue stays blocked at
 * it for ever), and abort must never throw on the main thread when a native class failed to load. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureLinkageTest {
    private class Fake(@Volatile var failure: Throwable? = null) : Recognizer {
        val whole: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            failure?.let { throw it }
            whole += pcm.copyOf(count)
            return Heard("All of it.")
        }
        override fun abort(job: Long) {}
        override fun spent(job: Long) = null
    }

    private val texts = mutableListOf<String>()
    private val notes = Collections.synchronizedList(mutableListOf<String?>())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close()
        ShadowAudioRecord.clearSource()
        SpeechModel.englishUsed = false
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

    private fun capture(recognizer: Recognizer): MicCapture {
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = false
        return MicCapture(app, recognizer, DictationPlace.Home,
            update = { _, note -> notes += note }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < end) { "never: $what" }
            Thread.sleep(2)
        }
    }

    private fun speech() = Utterance().apply { quiet(900) }.say(1_500, 800).pcm()

    @Test fun aLinkageErrorInTheDecodeEndsTheTicketAndTheQueueStillDrains() {
        val pcm = speech()
        val fake = Fake(failure = NoClassDefFoundError("Could not initialize class com.oddbitlab.hox.speech.Parakeet"))
        microphone(pcm)
        val cap = capture(fake)
        cap.start(options)
        until("the failed dictation's note") { notes.any { it == "Speech model unavailable" } }
        // The queue is not blocked at the dead ticket: a later dictation on the same capture still arrives.
        fake.failure = null
        texts.clear(); notes.clear()
        microphone(pcm)
        cap.start(options)
        until("the second dictation's text") { texts.isNotEmpty() }
        assertEquals(listOf("All of it."), texts)
    }

    @Test fun abortNeverThrowsEvenWhenANativeClassFailedToLoad() {
        // In this JVM the native libraries cannot load, so the Whisper and Parakeet classes are erroneous: every
        // touch throws LinkageError. ✕ calls abort on the main thread, so it must not throw.
        SpeechModel.englishUsed = true
        SpeechModel.abort(4242L)
        SpeechModel.abort(4243L) // the classes are erroneous now, not just on the first touch
    }
}
