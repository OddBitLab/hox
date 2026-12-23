package com.oddbitlab.hox.speech

import android.media.AudioRecord
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** The keyboard, Home, the quick sheet and the speech services each have their own capture in one process: only one
 * of them records at a time, the second one says so, and the microphone is free again however the first one ended. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureOneMicrophoneTest {
    private class Fake : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
    }

    private class Surface(val capture: MicCapture, val texts: MutableList<String>, val notes: MutableList<String?>)

    private val app = RuntimeEnvironment.getApplication()
    private val surfaces = mutableListOf<Surface>()
    /** Recordings that have read all the speech, so ✓ has something to transcribe. */
    private val spoken = AtomicInteger()
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        surfaces.forEach { it.capture.close() }
        idle()
        ShadowAudioRecord.clearSource()
        SpeechPreferences(app).noiseReduction = true
        SpeechModel.resetDictatingForTest()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun surface(place: DictationPlace, allocatePcm: (Int) -> ShortArray = { ShortArray(it) }): Surface {
        SpeechPreferences(app).noiseReduction = false
        val texts = Collections.synchronizedList(mutableListOf<String>())
        val notes = Collections.synchronizedList(mutableListOf<String?>())
        val capture = MicCapture(app, Fake(), place, update = { _, note -> notes += note }, meter = {},
            insert = { text, _, _, _ -> texts += text }, power = { SpeculationPower(true, false, 100, true) },
            allocatePcm = allocatePcm)
        return Surface(capture, texts, notes).also { surfaces += it }
    }

    /** Every recording hears speech, then a quiet room until it is stopped. */
    private fun microphone() {
        val pcm = Utterance().apply { quiet(900) }.say(1_500, 800).pcm()
        // Asked at every read: each recording keeps its own place in the speech.
        val sources = ConcurrentHashMap<AudioRecord, ShadowAudioRecord.AudioRecordSource>()
        ShadowAudioRecord.setSourceProvider { record ->
            sources.getOrPut(record) { object : ShadowAudioRecord.AudioRecordSource {
                var at = 0
                var told = false
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    if (at >= pcm.size) {
                        if (!told) { told = true; spoken.incrementAndGet() }
                        Thread.sleep(1)
                        for (i in 0 until size) data[offset + i] = if (i % 2 == 0) 3 else -3
                        return size
                    }
                    val n = minOf(size, pcm.size - at)
                    pcm.copyInto(data, offset, at, at + n); at += n
                    return n
                }
            } }
        }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done()) {
            idle()
            check(System.nanoTime() < end) { "never: $what" }
            Thread.sleep(2)
        }
    }

    /** Starting on [surface] records (no busy note). */
    private fun assertRecords(surface: Surface) {
        surface.notes.clear()
        surface.capture.start(options)
        assertTrue("busy although nothing records: ${surface.notes}", DICTATION_BUSY_NOTE !in surface.notes)
        assertEquals(SpeechPhase.Opening, surface.capture.phase)
    }

    @Test fun aSecondSurfaceSaysBusyWhileTheFirstRecords() {
        microphone()
        val keyboard = surface(DictationPlace.Keyboard)
        val home = surface(DictationPlace.Home)
        keyboard.capture.start(options)
        home.capture.start(options)
        assertEquals("the second one shows the busy note", listOf<String?>(DICTATION_BUSY_NOTE), home.notes)
        assertEquals("the second one never opens a microphone", SpeechPhase.Idle, home.capture.phase)
        assertEquals("only the first dictation counts", 1, SpeechModel.dictatingCount)
        // The refused one's own cancel and close must not give away the first one's microphone.
        home.capture.cancel()
        home.capture.close()
        val quick = surface(DictationPlace.QuickSettings)
        quick.capture.start(options)
        assertEquals(listOf<String?>(DICTATION_BUSY_NOTE), quick.notes)
        // And the first dictation goes on, undisturbed.
        assertNotEquals(SpeechPhase.Idle, keyboard.capture.phase)
        until("the first one listens") { spoken.get() == 1 && keyboard.capture.phase == SpeechPhase.Listening }
        keyboard.capture.finish()
        until("the first one's text") { keyboard.texts.isNotEmpty() }
        assertEquals(listOf("All of it."), keyboard.texts)
        assertTrue(home.texts.isEmpty() && quick.texts.isEmpty())
    }

    @Test fun theMicrophoneIsFreeAgainOnceTheFirstDictationStoppedRecording() {
        microphone()
        val keyboard = surface(DictationPlace.Keyboard)
        val home = surface(DictationPlace.Home)
        keyboard.capture.start(options)
        until("listening") { spoken.get() == 1 && keyboard.capture.phase == SpeechPhase.Listening }
        keyboard.capture.finish()
        until("text") { keyboard.texts.isNotEmpty() }
        assertRecords(home)
    }

    @Test fun theSameSurfaceMayDictateAgainWhileItsLastOneStillTranscribes() {
        microphone()
        val keyboard = surface(DictationPlace.Keyboard)
        keyboard.capture.start(options)
        until("listening") { spoken.get() == 1 && keyboard.capture.phase == SpeechPhase.Listening }
        keyboard.capture.finish()
        // The very moment the recording handed its audio over, before the microphone has even closed.
        until("the microphone is free") { keyboard.capture.canStart }
        assertRecords(keyboard)
    }

    @Test fun cancellingGivesTheMicrophoneBackAtOnce() {
        microphone()
        val keyboard = surface(DictationPlace.Keyboard)
        val home = surface(DictationPlace.Home)
        keyboard.capture.start(options)
        keyboard.capture.cancelLatest()
        assertRecords(home)
        home.capture.cancel()
        assertRecords(keyboard)
    }

    @Test fun closingTheSurfaceGivesTheMicrophoneBack() {
        microphone()
        val sheet = surface(DictationPlace.QuickSettings)
        val home = surface(DictationPlace.Home)
        sheet.capture.start(options)
        sheet.capture.close()
        assertRecords(home)
    }

    @Test fun aRecordingThatFailsGivesTheMicrophoneBack() {
        microphone()
        val broken = AtomicBoolean(true)
        val keyboard = surface(DictationPlace.Keyboard) { size ->
            if (broken.get()) throw IllegalStateException("no microphone") else ShortArray(size)
        }
        val home = surface(DictationPlace.Home)
        keyboard.capture.start(options)
        until("the failure's note") { "Microphone unavailable. Try again." in keyboard.notes }
        assertRecords(home)
    }

    @Test fun aStartRefusedAfterCloseGivesTheMicrophoneBack() {
        microphone()
        val service = surface(DictationPlace.Recognizer)
        val home = surface(DictationPlace.Home)
        service.capture.close()
        service.capture.start(options)
        idle()
        assertTrue("Microphone unavailable. Try again." in service.notes)
        assertRecords(home)
    }
}
