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

/** A start that reaches a closed capture must not crash the caller's thread: the recorder submission is the
 * one unguarded executor call in MicCapture, and a framework callback delivered after onDestroy (the speech
 * recognizer service's, say) can arrive after close(). The refused start must also finish its ticket —
 * swallowing the exception alone would leave the surface wedged with `active` set and the phase stuck at
 * Opening, so no later dictation could ever start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureStartAfterCloseTest {
    private class Fake : Recognizer {
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = Heard("All of it.")
    }

    private val notes = Collections.synchronizedList(mutableListOf<String?>())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        capture?.close()
        capture = null
        ShadowAudioRecord.clearSource()
        SpeechModel.resetDictatingForTest()
    }

    @Test fun aStartAfterCloseAnswersWithANoteInsteadOfCrashing() {
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = false
        val cap = MicCapture(app, Fake(), DictationPlace.Recognizer,
            update = { _, note -> notes += note }, meter = {}, insert = { _, _, _, _ -> },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
        cap.close()
        // Before the fix this throws RejectedExecutionException on the caller's thread.
        cap.start(options)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("the refused start answers the tap with a note, not a crash",
            notes.contains("Microphone unavailable. Try again."))
        assertTrue("the surface is not wedged: a later dictation can start", cap.canStart)
        assertEquals(SpeechPhase.Idle, cap.phase)
        assertEquals("the refused start does not leave a dictation counted", 0, SpeechModel.dictatingCount)
    }
}
