package com.oddbitlab.hox.speech

import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.Collections

/** Starting a dictation while another one holds the microphone answers with a short note, not silence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureBusyNoteTest {
    private class Fake : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
    }

    private val notes = Collections.synchronizedList(mutableListOf<String?>())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close()
        ShadowAudioRecord.clearSource()
    }

    @Test fun aSecondStartWhileTheMicrophoneIsHeldSaysSo() {
        val pcm = Utterance().apply { quiet(900) }.say(1_500, 800).pcm()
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
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = false
        val cap = MicCapture(app, Fake(), DictationPlace.Home,
            update = { _, note -> notes += note }, meter = {}, insert = { _, _, _, _ -> },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
        cap.start(options)
        assertNotEquals(SpeechPhase.Idle, cap.phase)
        notes.clear()
        cap.start(options)
        assertTrue("the busy tap answers with a note, not silence", notes.contains(DICTATION_BUSY_NOTE))
        cap.cancel()
    }
}
