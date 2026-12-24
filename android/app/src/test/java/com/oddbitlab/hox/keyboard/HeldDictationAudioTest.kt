package com.oddbitlab.hox.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.DictationPlace
import com.oddbitlab.hox.speech.HELD_AUDIO_MS
import com.oddbitlab.hox.speech.Heard
import com.oddbitlab.hox.speech.Held
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.Recognizer
import com.oddbitlab.hox.speech.SpeculationPower
import com.oddbitlab.hox.speech.SpeechOptions
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.Style
import com.oddbitlab.hox.speech.Utterance
import com.oddbitlab.hox.speech.tinyBundledOverride
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.time.Duration
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** A dictation's audio held in memory for a few seconds, offered once more in the strip. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeldDictationAudioTest {
    private lateinit var ime: HexKeyboard
    private lateinit var capture: MicCapture
    private lateinit var ic: BaseInputConnection
    private lateinit var edit: EditText
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, false, false)
    /** What each decode answers, in order; then the sentence. */
    private val answers: MutableList<String?> = Collections.synchronizedList(mutableListOf())
    private val decoded: MutableList<Int> = Collections.synchronizedList(mutableListOf())
    private val zeros = AtomicInteger()

    @Before fun setUp() {
        tinyBundledOverride = true
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = BaseInputConnection(edit, true)
        SpeechPreferences(ime).noiseReduction = false
        val recognizer = object : Recognizer {
            override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
                decoded += count
                return Heard(if (answers.isEmpty()) "All of it." else answers.removeAt(0))
            }
        }
        member("capture").apply { (get(ime) as MicCapture).close() }
        capture = MicCapture(ime.applicationContext, recognizer, DictationPlace.Keyboard,
            update = { phase, note -> call("showStatus", phase, note) }, meter = {},
            insert = { text, heard, opts, field -> call("commitSpeech", text, heard, opts, field) },
            power = { SpeculationPower(true, false, 100, true) }, captureSilenced = { false },
            held = { why, field -> call("offerHeld", why, field) })
        member("capture").set(ime, capture)
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
        }
        setImsField("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        setImsField("mStartedInputConnection", ic)
        setImsField("mInputEditorInfo", info)
        setImsField("mInputStarted", true)
        ime.onStartInput(info, false)
        setImsField("mDecorViewVisible", true)
        ime.onStartInputView(info, false)
        idle()
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        ShadowAudioRecord.clearSource()
        SpeechPreferences(ime).noiseReduction = true
        tinyBundledOverride = null
    }

    private fun member(name: String) = HexKeyboard::class.java.getDeclaredField(name).apply { isAccessible = true }

    private fun call(name: String, vararg args: Any?) {
        HexKeyboard::class.java.declaredMethods.single { it.name == name }.apply { isAccessible = true }.invoke(ime, *args)
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun view() = member("view").get(ime) as KeyboardView
    private fun text() = ic.editable.toString().trim()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000L
        while (!done() && System.nanoTime() < end) {
            idle()
            Thread.sleep(2)
        }
        assertTrue("never: $what", done())
    }

    private fun hide() {
        setImsField("mDecorViewVisible", false)
        ime.onFinishInputView(false)
        ime.onWindowHidden()
        idle()
    }

    /** Starts a dictation and returns once [millis] of speech were read. */
    private fun speak(millis: Int) {
        val pcm = Utterance().say(millis, 800).pcm()
        zeros.set(0)
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) {
                    zeros.incrementAndGet()
                    data.fill(0, offset, offset + size)
                    return size
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
        capture.start(options, (member("field").get(ime) as DictationField).current)
        until("speech read") { zeros.get() > 0 }
    }

    private fun failOnce() {
        answers += null as String?
        speak(2_000)
        capture.finish()
        until("failed") { decoded.size == 1 && capture.phase == SpeechPhase.Idle }
        idle()
    }

    @Test fun aFailedTranscriptionOffersTheSameAudioAgain() {
        failOnce()
        val notice = view().shownNotice
        assertNotNull(notice)
        assertEquals(ime.getString(R.string.keyboard_retry), notice!!.text)
        assertNull("the note must not cover the offer", view().shownNote)
        notice.tap()
        until("text") { text().isNotEmpty() }
        assertEquals("All of it.", text())
        assertEquals(2, decoded.size)
        assertEquals(decoded[0], decoded[1])
    }

    @Test fun theAudioGoesAfterAFewSeconds() {
        failOnce()
        val notice = view().shownNotice!!
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(HELD_AUDIO_MS))
        assertNull(view().shownNotice)
        notice.tap()
        Thread.sleep(100)
        idle()
        assertEquals(1, decoded.size)
        assertEquals("", text())
    }

    @Test fun aNewDictationDropsTheAudio() {
        failOnce()
        speak(2_000)
        assertNull(view().shownNotice)
        capture.finish()
        until("text") { text().isNotEmpty() }
        assertEquals("All of it.", text())
        assertNull(view().shownNotice)
    }

    @Test fun hidingTheKeyboardDropsTheAudio() {
        failOnce()
        val notice = view().shownNotice!!
        hide()
        notice.tap()
        Thread.sleep(100)
        idle()
        assertEquals(1, decoded.size)
    }

    @Test fun dismissDropsTheAudio() {
        failOnce()
        val notice = view().shownNotice!!
        notice.dismiss()
        notice.tap()
        Thread.sleep(100)
        idle()
        assertEquals(1, decoded.size)
        assertEquals("", text())
    }

    @Test fun aLongDiscardedRecordingCanBeTakenBack() {
        speak(11_000)
        capture.cancelLatest()
        until("offer") { view().shownNotice != null }
        assertEquals(ime.getString(R.string.keyboard_discarded), view().shownNotice!!.text)
        assertEquals("nothing is transcribed before the tap", 0, decoded.size)
        view().shownNotice!!.tap()
        until("text") { text().isNotEmpty() }
        assertEquals("All of it.", text())
    }

    @Test fun aShortDiscardedRecordingIsGone() {
        speak(8_000)
        capture.cancelLatest()
        // The next recording waits for this one's thread, so its end has passed once speech is read again.
        speak(2_000)
        idle()
        assertNull(view().shownNotice)
        assertEquals(0, decoded.size)
    }

    @Test fun aDiscardFollowedByHidingHoldsNothing() {
        speak(11_000)
        capture.cancelLatest()
        hide()
        Thread.sleep(300)
        idle()
        assertNull(view().shownNotice)
        assertEquals(0, decoded.size)
    }

    @Test fun aDictationThatWorkedOrHeardNothingOffersNothing() {
        speak(2_000)
        capture.finish()
        until("text") { text().isNotEmpty() }
        assertNull(view().shownNotice)
        answers += ""
        speak(2_000)
        capture.finish()
        until("decoded") { decoded.size == 2 && capture.phase == SpeechPhase.Idle }
        idle()
        assertNull(view().shownNotice)
    }
}
