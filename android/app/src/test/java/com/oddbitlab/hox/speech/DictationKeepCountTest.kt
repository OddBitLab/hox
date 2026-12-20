package com.oddbitlab.hox.speech

import android.os.Looper
import com.oddbitlab.hox.problems.HexProblems
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** The process-wide dictation count the keep timer reads tracks MicCapture's published phases: a
 * dictation holds the model from its start until its text is in or it is discarded, so the timer cannot free
 * the model mid-dictation and the keep time runs from the last dictation's end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DictationKeepCountTest {
    private class Fake : Recognizer {
        val decodes = AtomicInteger()
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            decodes.incrementAndGet()
            return Heard("All words.")
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var capture: MicCapture? = null
    private lateinit var fake: Fake
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @Before fun resetCount() {
        SpeechModel.resetDictatingForTest()
        HexProblems.clear(app)
    }

    @After fun end() {
        capture?.close(); capture = null
        SpeechModel.resetDictatingForTest()
        ShadowAudioRecord.clearSource()
    }

    private fun diagnostics(): String {
        val problems = HexProblems.entries(app).joinToString(" | ") { it.message }
        val threads = Thread.getAllStackTraces().entries
            .filter { (t, _) -> t.name.contains("Hox") || t.name.contains("pool") }
            .joinToString(" || ") { (t, stack) ->
                "${t.name}: " + stack.take(6).joinToString(" <- ") { it.className.substringAfterLast('.') + "." + it.methodName }
            }
        return "problems=[$problems] decodes=${fake.decodes.get()} threads=[$threads]"
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what; ${diagnostics()}", done())
    }

    private fun newCapture(): MicCapture {
        SpeechPreferences(app).noiseReduction = false
        fake = Fake()
        return MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
    }

    private class Source(private val pcm: ShortArray) : ShadowAudioRecord.AudioRecordSource {
        var at = 0
        @Volatile var served = 0
        override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
            if (pcm.isEmpty()) return 0
            val n = minOf(size, pcm.size - at)
            pcm.copyInto(data, offset, at, at + n); at += n; served += n
            // Loop the utterance: a blocking read must always get data, or the recorder thread parks inside it
            // and never sees the finish flag the loop checks between reads.
            if (at >= pcm.size) at = 0
            return n
        }
    }

    private fun feedAudio(ms: Int): Source {
        val source = Source(Utterance().say(ms, 0).pcm())
        ShadowAudioRecord.setSourceProvider { source }
        return source
    }

    @Test fun theCountHoldsFromStartUntilTheTextIsIn() {
        val source = feedAudio(1_200)
        val mic = newCapture()
        assertEquals(0, SpeechModel.dictatingCount)
        mic.start(options)
        assertEquals("a started dictation counts at once", 1, SpeechModel.dictatingCount)
        until("audio actually flowing") { source.served > 0 }
        mic.finish()
        until("text") { texts.isNotEmpty() }
        until("the count returns to zero once the text is in") { SpeechModel.dictatingCount == 0 }
    }

    @Test fun aDiscardedDictationReleasesTheCount() {
        feedAudio(1_200)
        val mic = newCapture()
        mic.start(options)
        assertEquals(1, SpeechModel.dictatingCount)
        mic.cancelLatest()
        until("the count returns to zero once the dictation is discarded") { SpeechModel.dictatingCount == 0 }
    }
}
