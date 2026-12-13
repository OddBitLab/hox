package com.oddbitlab.hox.speech

import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.io.File
import java.util.Collections
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A dictation's text with speculation on is the text with it off, wherever ✓ falls, and whatever happens meanwhile.
 * The recognizer answers with a hash of the samples it was handed, so one other sample is another text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SpeculationParityTest {
    private class HashFake(val slow: Random? = null) : Recognizer {
        val jobs: MutableList<Long> = Collections.synchronizedList(mutableListOf())
        val aborted: MutableSet<Long> = Collections.synchronizedSet(mutableSetOf())
        /** Set when the recording thread asked about the model: it would wait for a decode there, and lose audio. */
        @Volatile var recorderAsked = false
        @Volatile var key: String? = "mox"
        /** Held, every decode waits for it or for its own abort. */
        @Volatile var hold: CountDownLatch? = null
        @Volatile var broken: (Int) -> Boolean = { false }
        @Volatile private var spent: SpeechModel.Spent? = null
        override fun prepare(options: SpeechOptions) = true
        override fun pieceModel(options: SpeechOptions): String? { asked(); return key }
        override fun pieceModelReady(options: SpeechOptions): Boolean { asked(); return key != null }
        private fun asked() { if (Thread.currentThread().name == "Hex dictation") recorderAsked = true }
        private fun run(pcm: ShortArray, count: Int, job: Long): Heard? {
            jobs += job
            val turn = jobs.size
            slow?.let { if (it.nextInt(3) == 0) Thread.sleep(it.nextInt(4).toLong()) }
            hold?.let { while (job !in aborted && !it.await(2, TimeUnit.MILLISECONDS)) Unit }
            spent = SpeechModel.Spent(job, System.nanoTime(), System.nanoTime(), 0, null, false, RanOn.Custom)
            if (job in aborted || broken(turn)) return null
            var hash = 1125899906842597L
            for (i in 0 until count) hash = hash * 31 + pcm[i]
            return Heard("H" + java.lang.Long.toHexString(hash) + "n$count.")
        }
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = run(pcm, count, job) ?: Heard(null)
        override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) = run(pcm, count, job)
        override fun abort(job: Long) { aborted += job }
        override fun spent(job: Long) = spent?.takeIf { it.job == job }
    }

    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)
    private val texts = mutableListOf<String>()
    private val phases = mutableListOf<SpeechPhase>()
    private var capture: MicCapture? = null

    @After fun end() { capture?.close(); ShadowAudioRecord.clearSource() }

    private fun open(fake: Recognizer, speculate: Boolean = true) = MicCapture(RuntimeEnvironment.getApplication(), fake, DictationPlace.Home,
        update = { phase, _ -> phases += phase }, meter = {}, insert = { text, _, _, _ -> texts += text },
        power = { SpeculationPower(!speculate, false, 100, true) }).also { capture = it }

    /** [pcm] in 40 ms reads, and no more until [go] is set: what was read when ✓ comes is then the same in every run. */
    private class Mic(val pcm: ShortArray, val pace: Random? = null) : ShadowAudioRecord.AudioRecordSource {
        val ended = AtomicBoolean()
        val go = AtomicBoolean()
        var at = 0
        override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
            if (at >= pcm.size) {
                ended.set(true)
                while (!go.get()) Thread.sleep(1)
                return 0
            }
            if (pace != null && pace.nextInt(12) == 0) Thread.sleep(1)
            val n = minOf(size, pcm.size - at)
            pcm.copyInto(data, offset, at, at + n); at += n
            return n
        }
    }

    private fun mic(pcm: ShortArray, pace: Random? = null) = Mic(pcm, pace).also { mic -> ShadowAudioRecord.setSourceProvider { mic } }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("timed out waiting for $what", System.nanoTime() < end)
            Thread.sleep(0, 200_000)
        }
    }

    private fun dictate(pcm: ShortArray, speculate: Boolean, seed: Long): String {
        texts.clear()
        lastDictation.value = null
        val random = Random(seed)
        val fake = HashFake(Random(seed + 1))
        val capture = open(fake, speculate)
        val mic = mic(pcm, random)
        capture.start(options)
        until("the recording's end") { mic.ended.get() }
        if (random.nextBoolean()) Thread.sleep(random.nextInt(6).toLong())
        capture.finish(); mic.go.set(true)
        until("the text") { capture.phase == SpeechPhase.Idle }
        capture.close()
        assertFalse("the recording thread waited for the model", fake.recorderAsked)
        return texts.joinToString("|")
    }

    private var empty = 0
    private val used = sortedMapOf<String, Int>()
    private fun same(name: String, pcm: ShortArray, seed: Long) {
        val off = dictate(pcm, false, seed)
        assertEquals(null, lastDictation.value?.speculation?.used)
        val on = dictate(pcm, true, seed)
        assertEquals(name, off, on)
        if (on.isEmpty()) empty++ else lastDictation.value?.speculation?.used.let { used.merge(it?.name ?: "none", 1, Int::plus) }
    }

    /** [parts] with room noise between them and [after] ms of it before ✓. */
    private fun recording(parts: List<ShortArray>, pauses: List<Int>, after: Int, random: Random): ShortArray {
        fun room(ms: Int) = ShortArray(16 * ms) { (random.nextGaussian() * 6).toInt().toShort() }
        var all = room(250)
        parts.forEachIndexed { i, part -> all += part; if (i < parts.size - 1) all += room(pauses[i]) }
        all += room(after)
        return all.copyOf(minOf(all.size, 16_000 * 60 - 640))
    }

    private val ticks = listOf(0, 100, 300, 400, 520, 600, 660, 1_000, 3_000)

    @Test fun everyTickOfMadeUpDictationsWritesTheSameText() {
        val random = Random(7)
        var cases = 0
        for (round in 0 until 6) for (after in ticks) {
            val parts = List(1 + random.nextInt(4)) { Utterance().say(700 + random.nextInt(6_500), 0).pcm() }
            val pauses = List(parts.size) { 200 + random.nextInt(1_300) }
            same("round $round, $after ms", recording(parts, pauses, after, random), random.nextLong()); cases++
        }
        assertEquals(54, cases)
        assertTrue("nothing was speculated: $used", (used["Whole"] ?: 0) > 0 && (used["Tail"] ?: 0) + (used["Cut"] ?: 0) > 0)
    }

    /** HEX_PUBLIC_CLIPS: a list of 16 kHz mono WAV files of public speech, never part of the repository. */
    @Test fun everyTickOfPublicSpeechWritesTheSameText() {
        val list = System.getenv("HEX_PUBLIC_CLIPS")
        assumeTrue("no HEX_PUBLIC_CLIPS", list != null)
        val clips = File(list!!).readLines().filter { it.isNotBlank() }.map { wav(File(it.trim())) }
        val random = Random(11)
        var cases = 0
        clips.forEachIndexed { i, clip ->
            val next = clips[(i + 1) % clips.size]
            for (after in ticks) {
                val two = random.nextBoolean()
                // A short dictation has no piece: its whole recording is the guess. So has a long one's short end.
                val short = clip.copyOf(minOf(clip.size, 16 * (1_500 + random.nextInt(2_500))))
                same("clip $i cut short, $after ms", recording(if (two) listOf(next, short) else listOf(short),
                    listOf(700 + random.nextInt(900)), after, random), random.nextLong()); cases++
                same("clip $i, $after ms", recording(if (two) listOf(clip, next) else listOf(clip),
                    listOf(250 + random.nextInt(1_400)), after, random), random.nextLong()); cases++
            }
            // ✓ while he speaks again.
            same("clip $i, speaking", recording(listOf(clip, next.copyOf(minOf(next.size, 16 * 700))),
                listOf(520 + random.nextInt(900)), 0, random), random.nextLong()); cases++
        }
        println("SPECULATION PARITY clips=${clips.size} cases=$cases empty=$empty used=$used")
    }

    private fun wav(file: File): ShortArray {
        val bytes = java.nio.ByteBuffer.wrap(file.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var at = 12
        while (bytes.getInt(at) != 0x61746164) at += 8 + bytes.getInt(at + 4)
        return ShortArray(bytes.getInt(at + 4) / 2) { bytes.getShort(at + 8 + 2 * it) }
    }

    private val ended = Utterance().say(2_000, 1_200).pcm()

    /** A dictation whose end is being speculated, held there. */
    private fun heldSpeculation(fake: HashFake, pcm: ShortArray = ended): Pair<MicCapture, Mic> {
        fake.hold = CountDownLatch(1)
        val capture = open(fake)
        val mic = mic(pcm)
        capture.start(options)
        until("a speculation") { fake.jobs.isNotEmpty() && mic.ended.get() }
        return capture to mic
    }

    @Test fun theTickWaitsForTheSpeculationAlreadyRunningAndNeverShowsListeningAgain() {
        val fake = HashFake()
        val (capture, mic) = heldSpeculation(fake)
        phases.clear()
        capture.finish(); mic.go.set(true)
        Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle()
        assertEquals(SpeechPhase.Transcribing, capture.phase)
        fake.hold!!.countDown()
        until("the text") { capture.phase == SpeechPhase.Idle }
        assertEquals(1, fake.jobs.size)
        assertEquals(1, texts.size)
        assertEquals(setOf(SpeechPhase.Transcribing, SpeechPhase.Idle), phases.toSet())
        assertTrue(fake.aborted.isEmpty())
        val times = lastDictation.value!!
        assertTrue(times.speculation!!.runningAtTick)
        assertTrue("stopped ${times.stoppedMs}", times.stoppedMs in 0..20_000)
    }

    @Test fun discardingStopsTheSpeculationAndTheNextDictationIsItsOwn() {
        val fake = HashFake()
        val (capture, mic) = heldSpeculation(fake)
        capture.cancelLatest(); mic.go.set(true)
        assertTrue(fake.jobs.single() in fake.aborted)
        assertEquals(SpeechPhase.Idle, capture.phase)
        fake.hold = null
        val next = mic(Utterance().say(1_500, 900).pcm())
        capture.start(options)
        until("the second recording") { next.ended.get() }
        capture.finish(); next.go.set(true)
        until("the text") { capture.phase == SpeechPhase.Idle }
        val both = texts.single()
        assertEquals(dictate(Utterance().say(1_500, 900).pcm(), false, 1), both)
    }

    @Test fun aSecondDictationWhileTheFirstTranscribesKeepsBothTextsInOrder() {
        val fake = HashFake()
        val (capture, mic) = heldSpeculation(fake)
        capture.finish(); mic.go.set(true)
        until("the microphone") { capture.canStart }
        val other = Utterance().say(1_700, 1_000).pcm()
        val next = mic(other)
        capture.start(options)
        until("the second recording") { next.ended.get() }
        // The thread isn't idle, so nothing is guessed ahead of a real pass.
        assertEquals(1, fake.jobs.size)
        fake.hold!!.countDown()
        capture.finish(); next.go.set(true)
        until("both texts") { texts.size == 2 && capture.phase == SpeechPhase.Idle }
        val got = texts.toList()
        assertEquals(listOf(dictate(ended, false, 1), dictate(other, false, 1)), got)
    }

    @Test fun closingDuringASpeculationStopsItAndInsertsNothing() {
        val fake = HashFake()
        val (capture, mic) = heldSpeculation(fake)
        capture.close(); mic.go.set(true)
        assertTrue(fake.jobs.single() in fake.aborted)
        Thread.sleep(50); shadowOf(Looper.getMainLooper()).idle()
        assertTrue(texts.isEmpty())
    }

    @Test fun anotherModelOrAFailedGuessDecodesAgain() {
        for (change in listOf<(HashFake) -> Unit>({ it.key = "other" }, { it.broken = { turn -> turn == 1 } })) {
            val fake = HashFake()
            val (capture, mic) = heldSpeculation(fake)
            change(fake)
            fake.hold!!.countDown()
            capture.finish(); mic.go.set(true)
            until("the text") { capture.phase == SpeechPhase.Idle }
            capture.close()
            assertEquals(2, fake.jobs.size)
            assertEquals(null, lastDictation.value!!.speculation!!.used)
            val got = texts.single()
            assertEquals(dictate(ended, false, 1), got)
            texts.clear()
        }
    }

    @Test fun guessesStopAfterThreeThrownAway() {
        val many = Utterance().apply { repeat(5) { say(300, 540) } }.pcm()
        // Pieces never cut under 5 s, so each pause is guessed as the end.
        val fake = HashFake(Random(3))
        val capture = open(fake)
        val mic = mic(many, Random(5))
        capture.start(options)
        until("the end") { mic.ended.get() }
        capture.finish(); mic.go.set(true)
        until("the text") { capture.phase == SpeechPhase.Idle }
        val times = lastDictation.value!!.speculation!!
        assertTrue("${times.thrownAway} thrown away", times.thrownAway in 1..3)
        val got = texts.single()
        assertEquals(dictate(many, false, 1), got)
    }
}
