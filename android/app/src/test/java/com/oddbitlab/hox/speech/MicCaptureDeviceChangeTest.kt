package com.oddbitlab.hox.speech

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** A headset leaving or connecting mid-dictation. The device the recording captures from leaving ends
 * the dictation as ✓ does, with the microphone note and nothing lost; a device appearing changes nothing
 * mid-sentence, and the next dictation picks it up when its microphone opens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureDeviceChangeTest {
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
    private val audioManager get() = app.getSystemService(AudioManager::class.java)!!
    private val texts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val notes: MutableList<String?> = Collections.synchronizedList(mutableListOf())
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
            update = { _, note -> notes += note }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(true, false, 100, true) }).also { capture = it }
    }

    /** A Bluetooth headset input as the framework lists it, built through reflection: the SDK stub hides
     * AudioHandle and AudioDevicePort, which Robolectric's runtime classes do have. */
    private fun btHeadset(id: Int): AudioDeviceInfo {
        fun field(target: Any, name: String, value: Any?) {
            var cls: Class<*>? = target.javaClass
            while (cls != null) {
                try {
                    cls.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
                    return
                } catch (_: NoSuchFieldException) { cls = cls.superclass }
            }
            error("no field $name on ${target.javaClass.name}")
        }
        val handle = Class.forName("android.media.AudioHandle").getDeclaredConstructor().newInstance()
        field(handle, "mId", id)
        val port = Class.forName("android.media.AudioDevicePort").getDeclaredConstructor().newInstance()
        field(port, "mHandle", handle)
        field(port, "mRole", Class.forName("android.media.AudioPort").getField("ROLE_SOURCE").getInt(null))
        // AudioDevicePort.equals dereferences mAddress; two nulls would NPE the shadow's device lists.
        field(port, "mAddress", "02:00:00:00:00:%02x".format(id))
        val internal = AudioDeviceInfo::class.java
            .getDeclaredMethod("convertDeviceTypeToInternalInputDevice", Integer.TYPE)
            .invoke(null, AudioDeviceInfo.TYPE_BLE_HEADSET) as Int
        field(port, "mType", internal)
        return AudioDeviceInfo::class.java.getDeclaredConstructor().newInstance().also {
            field(it, "mPort", port)
            check(it.id == id && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                "device $id reads back id=${it.id} type=${it.type}"
            }
        }
    }

    /** Endless speech: [ready] after [readyBlocks] blocks, [kept] after [keptBlocks] more once [gone] is set. */
    private fun endlessMic(readyBlocks: Int, ready: CountDownLatch, gone: AtomicBoolean, keptBlocks: Int, kept: CountDownLatch) {
        val sample = Utterance().say(1_000, 0).pcm()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var total = 0
            var pos = 0
            var after = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) return 0
                if (gone.get() && ++after == keptBlocks) kept.countDown()
                val n = minOf(size, sample.size)
                for (i in 0 until n) { data[offset + i] = sample[pos]; pos = (pos + 1) % sample.size }
                if (++total == readyBlocks) ready.countDown()
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    @Test fun theCapturedDeviceLeavingFinishesAsTickWithTheMicNoteAndKeepsTheBufferedTail() {
        val device = btHeadset(42)
        shadowOf(audioManager).setAvailableCommunicationDevices(listOf(device))
        shadowOf(audioManager).addInputDevice(device, false)

        val body = Utterance().say(1_200, 0).pcm()      // 19,200 samples the loop reads
        val tail = Utterance().say(160, 0).pcm()         // 2,560 samples waiting in the recorder
        val sample = Utterance().say(1_000, 0).pcm()     // cycled past the body (only an unnoticed removal reads it)
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        val dropped = AtomicBoolean(false)
        val blocksAfterRemoval = AtomicInteger()
        val nonBlocking = AtomicInteger()
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            var tailAt = 0
            var pos = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (!blocking) {
                    if (tailAt >= tail.size) return 0
                    val n = minOf(size, tail.size - tailAt)
                    tail.copyInto(data, offset, tailAt, tailAt + n); tailAt += n
                    nonBlocking.addAndGet(n)
                    return n
                }
                if (at < body.size) {
                    if (at >= body.size - 640) { reached.countDown(); release.await(20, TimeUnit.SECONDS) }
                    val n = minOf(size, body.size - at)
                    body.copyInto(data, offset, at, at + n); at += n
                    return n
                }
                if (dropped.get()) blocksAfterRemoval.incrementAndGet()
                if (blocksAfterRemoval.get() > 200) return 0
                val n = minOf(size, sample.size)
                for (i in 0 until n) { data[offset + i] = sample[pos]; pos = (pos + 1) % sample.size }
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(reached.await(20, TimeUnit.SECONDS))
        dropped.set(true)
        shadowOf(audioManager).removeInputDevice(device, true)
        shadowOf(audioManager).removeAvailableCommunicationDevice(device, true)
        release.countDown()
        until("text") { texts.isNotEmpty() }

        assertEquals("All of it.", texts.single().trim())
        assertTrue("the microphone's loss goes unexplained: $notes",
            notes.contains("Microphone unavailable. Try again."))
        assertTrue("kept reading ${blocksAfterRemoval.get()} blocks after the device left",
            blocksAfterRemoval.get() < 50)
        assertEquals("the buffered tail was not drained", tail.size, nonBlocking.get())
        assertTrue("decoded ${fake.decodedCounts.single()} samples, body+tail is ${body.size + tail.size}",
            fake.decodedCounts.single() >= body.size + tail.size)
    }

    @Test fun aDeviceAppearingMidSentenceChangesNothingAndTheNextDictationUsesIt() {
        val ready = CountDownLatch(1)
        val appeared = AtomicBoolean(false)
        val keptRecording = CountDownLatch(1)
        endlessMic(15, ready, appeared, 20, keptRecording)

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))

        val device = btHeadset(77)
        appeared.set(true)
        shadowOf(audioManager).addInputDevice(device, true)
        shadowOf(audioManager).addAvailableCommunicationDevice(device, true)

        assertTrue("the recording must continue when a headset connects", keptRecording.await(10, TimeUnit.SECONDS))
        assertEquals("a connecting headset must not end the dictation", 0, fake.calls.get())
        assertNull("a connecting headset must not re-route the recording", audioManager.communicationDevice)

        mic.finish()
        until("text") { texts.isNotEmpty() }
        assertTrue(notes.none { it == "Microphone unavailable. Try again." })

        // The next dictation reads the devices again when its microphone opens and picks the headset up.
        mic.start(options)
        until("the new device is routed") { audioManager.communicationDevice == device }
        mic.cancel()
        until("idle") { mic.phase == SpeechPhase.Idle }
    }

    @Test fun anUnrelatedDeviceLeavingKeepsTheRecording() {
        val mine = btHeadset(42)
        shadowOf(audioManager).setAvailableCommunicationDevices(listOf(mine))
        shadowOf(audioManager).addInputDevice(mine, false)

        val ready = CountDownLatch(1)
        val gone = AtomicBoolean(false)
        val keptRecording = CountDownLatch(1)
        endlessMic(15, ready, gone, 20, keptRecording)

        val fake = Fake()
        val mic = newCapture(fake)
        mic.start(options)
        assertTrue(ready.await(20, TimeUnit.SECONDS))
        assertEquals(mine, audioManager.communicationDevice)

        val other = btHeadset(77)
        shadowOf(audioManager).addInputDevice(other, true)
        shadowOf(audioManager).addAvailableCommunicationDevice(other, true)
        gone.set(true)
        shadowOf(audioManager).removeInputDevice(other, true)
        shadowOf(audioManager).removeAvailableCommunicationDevice(other, true)

        assertTrue("another device's removal must not end the dictation", keptRecording.await(10, TimeUnit.SECONDS))
        assertEquals(0, fake.calls.get())
        assertEquals(mine, audioManager.communicationDevice)

        mic.finish()
        until("text") { texts.isNotEmpty() }
        assertTrue(notes.none { it == "Microphone unavailable. Try again." })
    }
}
