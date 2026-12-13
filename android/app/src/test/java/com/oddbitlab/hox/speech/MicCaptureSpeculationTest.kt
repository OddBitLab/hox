package com.oddbitlab.hox.speech

import android.os.Looper
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord

/** End-to-end speculation with the real edges, segmenter, trimming and queue ordering. The fake recognizer's text is
 * a deterministic hash of exactly the samples it was handed, so reused and redone passes are directly comparable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MicCaptureSpeculationTest {
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)
    private val texts = mutableListOf<String>()
    private var capture: MicCapture? = null

    private class HashFake : Recognizer {
        val whole = mutableListOf<ShortArray>()
        val parts = mutableListOf<ShortArray>()
        val partJobs = mutableListOf<Long>()
        val aborts = mutableListOf<Long>()
        private var job = 0L
        override fun prepare(options: SpeechOptions) = true
        override fun pieceModel(options: SpeechOptions) = "mox"
        override fun pieceModelReady(options: SpeechOptions) = true
        private fun text(pcm: ShortArray, count: Int): String {
            var hash = 1125899906842597L
            for (i in 0 until count) hash = (hash * 31 + pcm[i]) and 0xfffffffffffffL
            return "H" + java.lang.Long.toHexString(hash) + "."
        }
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            synchronized(whole) { whole += pcm.copyOf(count) }
            this.job = job
            return Heard(text(pcm, count))
        }
        override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? {
            synchronized(parts) { parts += pcm.copyOf(count); partJobs += job }
            this.job = job
            return Heard(text(pcm, count))
        }
        override fun abort(job: Long) { aborts += job }
        override fun spent(job: Long) = if (job == this.job) SpeechModel.Spent(job, 1, 2, 1, null, true, RanOn.Custom, 1) else null
    }

    private fun capture(fake: Recognizer, speculate: Boolean): MicCapture {
        val app = RuntimeEnvironment.getApplication()
        SpeechPreferences(app).noiseReduction = false
        return MicCapture(app, fake, DictationPlace.Home,
            update = { _, _ -> }, meter = {}, insert = { text, _, _, _ -> texts += text },
            power = { SpeculationPower(!speculate, false, 100, true) }).also { capture = it }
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

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 6_000_000_000L
        while (!ok() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("Timed out waiting for $what", ok())
    }

    private fun run(pcm: ShortArray, speculate: Boolean, fake: HashFake = HashFake()): Pair<HashFake, String> {
        texts.clear(); microphone(pcm)
        capture(fake, speculate).start(options)
        until("text") { texts.isNotEmpty() }
        capture?.close(); capture = null
        return fake to texts.single().trim()
    }

    private fun today(pcm: ShortArray): ShortArray {
        val span = speechIn(pcm, 0, pcm.size)!!
        return pcm.copyOfRange(span.first, span.last + 1).let { it.copyOf(maxOf(it.size, 17_600)) }
    }

    @After fun close() { capture?.close(); capture = null; ShadowAudioRecord.clearSource(); SpeechPreferences(RuntimeEnvironment.getApplication()).noiseReduction = true }

    @Test fun aStableWholeRecordingIsDecodedOnceAndReusedExactly() {
        val pcm = Utterance().apply { quiet(400); say(1_300, 2_000) }.pcm()
        val on = run(pcm, speculate = true)
        val onTimes = lastDictation.value!!
        val off = run(pcm, speculate = false)
        assertEquals(off.second, on.second)
        assertEquals(1, on.first.whole.size)
        assertArrayEquals(today(pcm), on.first.whole.single())
        assertEquals(SpeculationKind.Whole, onTimes.speculation!!.used)
    }

    @Test fun speechAgainThrowsTheOldEndAwayAndTheRealInputStillMatchesExactly() {
        val pcm = Utterance().apply { quiet(300); say(1_000, 800); say(1_000, 900) }.pcm()
        val on = run(pcm, speculate = true)
        val onTimes = lastDictation.value!!
        val off = run(pcm, speculate = false)
        assertEquals(off.second, on.second)
        assertTrue(on.first.whole.size >= 1)
        assertArrayEquals(today(pcm), on.first.whole.last())
        assertTrue(onTimes.speculation!!.thrownAway >= 1)
    }

    @Test fun predictedCutsAndTheTailUseTheirOwnJobsWithoutChangingTheText() {
        val pcm = Utterance().say(6_000, 900).say(6_000, 900).say(1_200, 1_200).pcm()
        val on = run(pcm, speculate = true)
        val off = run(pcm, speculate = false)
        assertEquals(off.second, on.second)
        assertTrue(on.first.partJobs.isNotEmpty())
        assertTrue("speculative jobs must not be the ticket job", on.first.partJobs.toSet().size > 1)
    }
}
