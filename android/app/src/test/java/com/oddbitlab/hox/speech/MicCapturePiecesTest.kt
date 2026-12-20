package com.oddbitlab.hox.speech

import android.os.Looper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

/** The recorder with its finished pieces, from the microphone's samples to the text handed over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCapturePiecesTest {
    private class Fake(val pieces: Boolean = true, val failure: Throwable? = null,
                       val pieceFailure: Throwable? = null,
                       val pieceText: (Int) -> String? = { "Part $it." }) : Recognizer {
        val whole: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        val parts: MutableList<ShortArray> = Collections.synchronizedList(mutableListOf())
        @Volatile var pieceCalls = 0
        val aborted: MutableList<Long> = Collections.synchronizedList(mutableListOf())
        /** Held, a piece's decode waits for it. */
        @Volatile var hold: CountDownLatch? = null
        val started = CountDownLatch(1)
        @Volatile private var spent: SpeechModel.Spent? = null
        override fun pieceModel(options: SpeechOptions) = if (pieces) "mox" else null
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            failure?.let { throw it }
            whole += pcm.copyOf(count)
            spent = SpeechModel.Spent(job, System.nanoTime(), System.nanoTime(), 0, null, false)
            return Heard("All of it.")
        }
        override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? {
            pieceCalls++
            pieceFailure?.let { throw it }
            parts += pcm.copyOf(count)
            val n = parts.size
            started.countDown()
            hold?.await(20, TimeUnit.SECONDS)
            spent = SpeechModel.Spent(job, System.nanoTime(), System.nanoTime(), 0, null, false, RanOn.Custom)
            return pieceText(n)?.let { Heard(it) }
        }
        override fun abort(job: Long) { aborted += job; hold?.countDown() }
        override fun spent(job: Long) = spent?.takeIf { it.job == job }
    }

    private val texts = mutableListOf<String>()
    private var capture: MicCapture? = null
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() { capture?.close(); ShadowAudioRecord.clearSource(); SpeechPreferences(RuntimeEnvironment.getApplication()).noiseReduction = true }

    /** The microphone reads [pcm] at once, then nothing, which ends the recording; or, with [open], waits for ✓ or ✕. */
    private fun microphone(pcm: ShortArray, open: () -> Boolean = { false }) {
        // One source for the whole recording: the provider is asked at every read.
        val source = object : ShadowAudioRecord.AudioRecordSource {
            var at = 0
            override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                if (at >= pcm.size) {
                    if (!open()) return 0
                    Thread.sleep(5); data.fill(0, offset, offset + size); return size
                }
                val n = minOf(size, pcm.size - at)
                pcm.copyInto(data, offset, at, at + n); at += n
                return n
            }
        }
        ShadowAudioRecord.setSourceProvider { source }
    }

    private fun capture(recognizer: Recognizer, speculate: Boolean = false,
                        allocatePcm: (Int) -> ShortArray = { ShortArray(it) }): MicCapture {
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = false
        return MicCapture(app, recognizer, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(!speculate, false, 100, true) },
            allocatePcm = allocatePcm).also { capture = it }
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            check(System.nanoTime() < end) { "never: $what" }
            Thread.sleep(2)
        }
    }

    private fun today(pcm: ShortArray): ShortArray {
        val span = speechIn(pcm, 0, pcm.size)!!
        return pcm.copyOfRange(span.first, span.last + 1).let { it.copyOf(maxOf(it.size, 17_600)) }
    }

    @Test fun aShortDictationGivesTheModelTheSameSamplesAsBefore() {
        val pcm = Utterance().apply { quiet(900) }.say(1_500, 800).say(1_100, 600).pcm()
        val takesPieces = Fake(); val takesNone = Fake(pieces = false)
        for (fake in listOf(takesPieces, takesNone)) {
            texts.clear(); microphone(pcm)
            capture(fake).start(options)
            until("text") { texts.isNotEmpty() }
            assertEquals(1, fake.whole.size)
            assertArrayEquals(today(pcm), fake.whole[0])
            assertTrue(fake.parts.isEmpty())
            assertNull(lastDictation.value?.pieces)
        }
    }

    @Test fun aLongDictationArrivesFromItsPieces() {
        val fake = Fake()
        microphone(Utterance().say(6_000, 900).say(7_000, 900).say(2_000, 300).pcm())
        capture(fake).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("Part 1. Part 2. Part 3.", texts.single().trim())
        assertTrue(fake.whole.isEmpty())
        val times = lastDictation.value!!
        assertEquals(RanOn.Custom, times.ran)
        assertEquals(2, times.pieces!!.count)
        assertTrue(times.pieces!!.used)
        assertTrue(times.decodeEndedMs >= times.decodeStartedMs)
    }

    @Test fun aFailedPieceCostsNoWords() {
        val pcm = Utterance().say(6_000, 900).say(7_000, 900).say(2_000, 300).pcm()
        val fake = Fake { if (it == 2) null else "Part $it." }
        microphone(pcm)
        capture(fake).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertArrayEquals(today(pcm), fake.whole.single())
        assertFalse(lastDictation.value!!.pieces!!.used)
    }

    @Test fun theStandardModelStillGetsTheWholeRecording() {
        val pcm = Utterance().say(6_000, 900).say(2_000, 300).pcm()
        val fake = Fake(pieces = false)
        microphone(pcm)
        capture(fake).start(options)
        until("text") { texts.isNotEmpty() }
        assertTrue(fake.parts.isEmpty())
        assertArrayEquals(today(pcm), fake.whole.single())
    }

    @Test fun discardingWhileAPieceRunsStopsItAndTheNextDictationIsItsOwn() {
        val fake = Fake()
        fake.hold = CountDownLatch(1)
        var open = true
        microphone(Utterance().say(6_000, 900).say(1_000, 0).pcm()) { open }
        val mic = capture(fake)
        mic.start(options)
        until("a piece") { fake.started.count == 0L }
        mic.cancelLatest()
        open = false
        assertEquals(1, fake.aborted.size)
        assertTrue(mic.canStart)
        fake.hold = null
        val next = Utterance().say(1_500, 400).pcm()
        microphone(next)
        mic.start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertArrayEquals(today(next), fake.whole.single())
        assertEquals(1, fake.parts.size)
    }

    @Test fun aRecordingThatRunsOutOfMemoryStillGivesTheModelWhatItHeard() {
        val fake = Fake(pieces = false)
        var allocations = 0
        // Past the first chunk, so the next growth is the allocation that runs out.
        microphone(Utterance().say(32_000, 0).pcm())
        capture(fake, allocatePcm = {
            if (++allocations > 1) throw OutOfMemoryError("no room")
            ShortArray(it)
        }).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertEquals(1, fake.whole.size)
        assertEquals(PCM_CHUNK_SECONDS * 16_000, fake.whole.single().size)
    }

    @Test fun aRecordingThatOutgrowsItsFirstChunkLosesNoSamples() {
        // Past the first chunk, so the recording has to grow once and keep everything it read.
        val pcm = Utterance().say(32_000, 0).pcm()
        val fake = Fake(pieces = false)
        microphone(pcm)
        capture(fake).start(options)
        until("text") { texts.isNotEmpty() }
        assertArrayEquals(today(pcm), fake.whole.single())
    }

    @Test fun aRecordingThatCannotReserveItsFirstChunkEndsWithAMicrophoneNote() {
        val fake = Fake(pieces = false)
        microphone(Utterance().say(1_500, 400).pcm())
        capture(fake, allocatePcm = { throw OutOfMemoryError("no room") }).start(options)
        until("idle") { capture!!.phase == SpeechPhase.Idle }
        assertTrue(texts.isEmpty())
        assertTrue(fake.whole.isEmpty())
        assertTrue(fake.parts.isEmpty())
    }

    @Test fun aDecodeThatRunsOutOfMemoryEndsCleanly() {
        val fake = Fake(pieces = false, failure = OutOfMemoryError("no model memory"))
        microphone(Utterance().say(1_500, 400).pcm())
        capture(fake).start(options)
        until("idle") { capture!!.phase == SpeechPhase.Idle }
        assertTrue(texts.isEmpty())
    }

    @Test fun aPieceThatRunsOutOfMemoryStillTranscribesTheWholeRecording() {
        val fake = Fake(pieceFailure = OutOfMemoryError("no piece memory"))
        microphone(Utterance().say(6_000, 900).say(7_000, 900).say(2_000, 300).pcm())
        capture(fake).start(options)
        until("text") { texts.isNotEmpty() }
        assertEquals("All of it.", texts.single().trim())
        assertEquals(1, fake.whole.size)
        assertTrue(fake.parts.isEmpty())
        assertTrue(fake.pieceCalls > 0)
    }
}
