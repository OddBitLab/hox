package com.oddbitlab.hox.speech

import android.os.Looper
import com.oddbitlab.hox.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioRecord
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Leaving Home during a dictation ends the recording and keeps its text; closing Home discards it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class HomeLeaveDictationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val silence = AtomicInteger()
    private var capture: MicCapture? = null

    @After fun end() {
        capture?.close()
        ShadowAudioRecord.clearSource()
        SpeechPreferences(app).noiseReduction = true
    }

    private fun dictatingHome(): org.robolectric.android.controller.ActivityController<MainActivity> {
        val pcm = Utterance().say(2_000, 800).pcm()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) {
                    silence.incrementAndGet()
                    data.fill(0, offset, offset + size)
                    return size
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        SpeechPreferences(app).noiseReduction = false
        val recognizer = object : Recognizer {
            override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
        }
        val fake = MicCapture(app, recognizer, DictationPlace.Home, update = { _, _ -> }, meter = {},
            insert = { text, _, _, _ -> texts += text }, power = { SpeculationPower(true, false, 100, true) },
            captureSilenced = { false })
        capture = fake
        MainActivity::class.java.getDeclaredField("capture").apply { isAccessible = true }.set(controller.get(), fake)
        fake.start(SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false))
        until("speech read") { silence.get() > 0 }
        return controller
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    @Test fun leavingHomeStopsTheMicrophoneAndKeepsTheText() {
        val controller = dictatingHome()
        controller.pause().stop()
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        val read = silence.get()
        Thread.sleep(100)
        assertEquals("the microphone is no longer read", read, silence.get())
    }

    @Test fun closingHomeDiscards() {
        val controller = dictatingHome()
        controller.get().finish()
        controller.pause().stop()
        until("microphone free") { capture!!.canStart }
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(texts.isEmpty())
    }
}
