package com.oddbitlab.hox.speech

import android.media.AudioManager
import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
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

/** When AudioManager's mode changes to IN_CALL or IN_COMMUNICATION during a recording,
 * finish as with ✓; ringing alone or a dictation started while already in a call changes nothing;
 * the listener is always removed when recording ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureCallModeTest {
    private class Fake : Recognizer {
        val calls = AtomicInteger()
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            calls.incrementAndGet()
            return Heard("Spoken before call.")
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val audioManager get() = app.getSystemService(AudioManager::class.java)!!
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @Before fun startNormal() {
        audioManager.mode = AudioManager.MODE_NORMAL
    }

    @After fun end() {
        capture?.close(); capture = null
        ShadowAudioRecord.clearSource()
        audioManager.mode = AudioManager.MODE_NORMAL
        SpeechPreferences(app).apply {
            noiseReduction = true
            autoStop = DictationAutoStop.Off
        }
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
        SpeechPreferences(app).apply {
            noiseReduction = false
            autoStop = DictationAutoStop.One
        }
        return MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
    }

    /** Continuous speech source: counts blocks read, signals [ready] after [readyBlocks] blocks, and pauses briefly per block after [ready]. */
    private fun continuousMic(readyBlocks: Int, ready: CountDownLatch, blocksAfterModeChange: AtomicInteger,
                              modeChanged: () -> Boolean) {
        val sample = Utterance().say(1_000, 0).pcm()
        // One source object for the whole recording: the shadow asks the provider on every read, so a source
        // made inside the lambda would restart its counters on each block.
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var totalBlocks = 0
            var offsetInSample = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) return 0
                if (modeChanged()) {
                    blocksAfterModeChange.incrementAndGet()
                    Thread.sleep(1)
                }
                var written = 0
                while (written < size) {
                    val n = minOf(size - written, sample.size - offsetInSample)
                    sample.copyInto(data, offset + written, offsetInSample, offsetInSample + n)
                    written += n
                    offsetInSample = (offsetInSample + n) % sample.size
                }
                if (++totalBlocks == readyBlocks) ready.countDown()
                return size
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    @Test fun modeChangingToInCallFinishesRecordingAsWithTick() {
        val ready = CountDownLatch(1)
        val afterBlocks = AtomicInteger()
        val switched = AtomicBoolean(false)
        continuousMic(25, ready, afterBlocks) { switched.get() }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))

        switched.set(true)
        audioManager.mode = AudioManager.MODE_IN_CALL
        until("text") { texts.isNotEmpty() }

        assertEquals("Spoken before call.", texts.single().trim())
        assertTrue("Should stop promptly on MODE_IN_CALL, not run to auto-stop (read ${afterBlocks.get()} blocks)",
            afterBlocks.get() < 50)
    }

    @Test fun modeChangingToInCommunicationFinishesRecordingAsWithTick() {
        val ready = CountDownLatch(1)
        val afterBlocks = AtomicInteger()
        val switched = AtomicBoolean(false)
        continuousMic(25, ready, afterBlocks) { switched.get() }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))

        switched.set(true)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        until("text") { texts.isNotEmpty() }

        assertEquals("Spoken before call.", texts.single().trim())
        assertTrue("Should stop promptly on MODE_IN_COMMUNICATION (read ${afterBlocks.get()} blocks)",
            afterBlocks.get() < 50)
    }

    @Test fun ringingAloneDoesNotStopRecording() {
        val ready = CountDownLatch(1)
        val afterRinging = CountDownLatch(1)
        val sample = Utterance().say(1_000, 0).pcm()
        val rang = AtomicBoolean(false)
        val blocksAfterRing = AtomicInteger()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var totalBlocks = 0
            var pos = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) return 0
                if (rang.get()) {
                    if (blocksAfterRing.incrementAndGet() == 20) afterRinging.countDown()
                    Thread.sleep(1)
                }
                for (i in 0 until size) {
                    data[offset + i] = sample[pos]
                    pos = (pos + 1) % sample.size
                }
                if (++totalBlocks == 15) ready.countDown()
                return size
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))
        rang.set(true)
        audioManager.mode = AudioManager.MODE_RINGTONE

        assertTrue("Recording must continue while phone is only ringing", afterRinging.await(10, TimeUnit.SECONDS))
        assertEquals("Ringing must not finish the dictation", 0, fake.calls.get())

        mic.finish()
        until("text") { texts.isNotEmpty() }
    }

    @Test fun dictationStartedWhileAlreadyInCallIsNotStopped() {
        audioManager.mode = AudioManager.MODE_IN_CALL
        val ready = CountDownLatch(1)
        val keptRecording = CountDownLatch(1)
        val sample = Utterance().say(1_000, 0).pcm()
        val nudged = AtomicBoolean(false)
        val blocksAfterNudge = AtomicInteger()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var totalBlocks = 0
            var pos = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) return 0
                if (nudged.get()) {
                    if (blocksAfterNudge.incrementAndGet() == 20) keptRecording.countDown()
                    Thread.sleep(1)
                }
                for (i in 0 until size) {
                    data[offset + i] = sample[pos]
                    pos = (pos + 1) % sample.size
                }
                if (++totalBlocks == 15) ready.countDown()
                return size
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))
        nudged.set(true)
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION

        assertTrue("Dictation started in a call must keep recording", keptRecording.await(10, TimeUnit.SECONDS))
        assertEquals(0, fake.calls.get())

        mic.finish()
        until("text") { texts.isNotEmpty() }
    }

    @Test fun modeChangedListenerIsAlwaysRemovedAfterRecording() {
        val pcm = Utterance().say(1_000, 500).pcm()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking || at >= pcm.size) return 0
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val mic = newCapture(Fake())
        mic.start(options)
        until("idle after text") { texts.isNotEmpty() && mic.phase == SpeechPhase.Idle }

        // Check AudioManager's listener manager holds no leaked listener (API 34 keeps them in
        // CallbackUtil.LazyListenerManager's mListeners list).
        val mgrField = AudioManager::class.java.getDeclaredField("mModeChangedListenerMgr").apply { isAccessible = true }
        val mgr = mgrField.get(audioManager)
        val listenersField = mgr.javaClass.getDeclaredField("mListeners").apply { isAccessible = true }
        val listeners = listenersField.get(mgr) as? List<*> ?: emptyList<Any>()
        assertTrue("Mode changed listener must be removed after recording ends", listeners.isEmpty())
    }
}
