package com.oddbitlab.hox.speech

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePiecesTest {
    /** A recording fed in 40 ms blocks, with a transcription thread that runs only when asked. */
    private class Bench(val pcm: ShortArray, val texts: List<String?> = emptyList(), val spoken: List<DictationLanguage?> = emptyList()) {
        var model: String? = "mox"
        var fails: Throwable? = null
        val tasks = ArrayDeque<() -> Unit>()
        val decoded = mutableListOf<ShortArray>()
        val live = LivePieces(pcm, { tasks.addLast(it) }, { model }, { audio, n ->
            fails?.let { throw it }
            decoded += audio.copyOf(n)
            val i = decoded.lastIndex
            (if (i < texts.size) texts[i] else "Piece $i.")?.let { Heard(it, null, spoken.getOrNull(i)) }
        })
        fun work() { while (tasks.isNotEmpty()) tasks.removeFirst()() }
        fun record(to: Int = pcm.size, from: Int = 0, each: (Int) -> Unit = { work() }) {
            var at = from
            while (at < to) { at = minOf(at + 640, to); live.heard(at); each(at) }
        }
        fun finish(count: Int = pcm.size): LivePieces.Joined? { work(); return live.finish(count, emptyList(), DictationLanguage.English) }
    }

    /** What the decoder must get for samples [from] until [to]: today's trimming of a whole recording, on that part. */
    private fun trimmed(pcm: ShortArray, from: Int, to: Int): ShortArray {
        val span = speechIn(pcm, from, to)!!
        return pcm.copyOfRange(span.first, span.last + 1).let { it.copyOf(maxOf(it.size, 17_600)) }
    }

    private val threeParts = Utterance().say(6_000, 900).say(7_000, 900).say(2_000, 300).pcm()
    private val cuts = intArrayOf(6_330 * 16, 14_230 * 16)

    @Test fun shortDictationsAreNeverCut() {
        for (pcm in listOf(Utterance().say(4_000, 800).say(4_000, 0).pcm().copyOf(4_900 * 16), Utterance().say(20_000, 0).pcm())) {
            val bench = Bench(pcm)
            bench.record()
            assertNull(bench.finish())
            assertTrue(bench.decoded.isEmpty())
        }
    }

    @Test fun finishedPiecesAreTranscribedWhileRecordingAndOnlyTheEndIsLeft() {
        val bench = Bench(threeParts)
        var early = 0
        bench.record { bench.work(); early = bench.decoded.size }
        assertEquals(2, early)
        val joined = bench.finish()!!
        assertEquals("Piece 0. Piece 1. Piece 2.", joined.heard.text)
        assertEquals(2, joined.pieces)
        assertTrue(joined.tail)
        // Every sample is in exactly one part, each trimmed as a whole recording is.
        assertEquals(3, bench.decoded.size)
        assertArrayEquals(trimmed(threeParts, 0, cuts[0]), bench.decoded[0])
        assertArrayEquals(trimmed(threeParts, cuts[0], cuts[1]), bench.decoded[1])
        assertArrayEquals(trimmed(threeParts, cuts[1], threeParts.size), bench.decoded[2])
        assertEquals(threeParts.size - cuts[1], bench.live.tailSamples)
    }

    @Test fun aQuietEndIsNotTranscribed() {
        val pcm = Utterance().say(6_000, 2_000).pcm()
        val bench = Bench(pcm, listOf("Is it done?"))
        bench.record()
        // A question at the very end is no seam.
        val joined = bench.finish()!!
        assertEquals("Is it done?", joined.heard.text)
        assertEquals(false, joined.tail)
        assertEquals(1, bench.decoded.size)
    }

    @Test fun aSilentTailWithNoiseIsNotTranscribedWhenTheVadFindsNoSpeech() {
        val speech = Utterance().say(6_000, 2_000).pcm()
        val noise = Utterance().apply { noise(2_500, -20.0) }.pcm()
        val pcm = speech + noise
        val bench = Bench(pcm, listOf("Already heard."))
        bench.record()
        val before = bench.decoded.size
        // The loud tail crosses the plain energy threshold, but Silero found no speech after the piece.
        val joined = bench.live.finish(pcm.size, emptyList(), DictationLanguage.English, speechEnd = 6_000 * 16)!!
        assertEquals("Already heard.", joined.heard.text)
        assertEquals(false, joined.tail)
        assertEquals(before, bench.decoded.size)
    }

    @Test fun speechInTheTailTranscribesOnlyThatTail() {
        val speech = Utterance().say(6_000, 900).say(2_000, 0).pcm()
        val noise = Utterance().apply { noise(2_500, -20.0) }.pcm()
        val pcm = speech + noise
        val bench = Bench(pcm, listOf("First.", "Tail."))
        bench.record()
        val before = bench.decoded.size
        val endOfTailSpeech = (6_000 + 900 + 2_000) * 16
        val joined = bench.live.finish(pcm.size, emptyList(), DictationLanguage.English, speechEnd = endOfTailSpeech)!!
        assertEquals("First. Tail.", joined.heard.text)
        assertTrue(joined.tail)
        assertEquals(before + 1, bench.decoded.size)
    }

    @Test fun stoppedInsideThePauseLeavesTheWholeRecording() {
        // ✓ 500 ms into the pause: too early to cut.
        val bench = Bench(threeParts)
        bench.record(to = 6_500 * 16)
        assertNull(bench.finish(6_500 * 16))
        assertTrue(bench.decoded.isEmpty())
    }

    @Test fun aQuestionBeforeASeamTranscribesTheWhole() {
        val tail = Bench(threeParts, listOf("One.", "Whether it finished?"))
        tail.record(); assertNull(tail.finish()); assertEquals(2, tail.decoded.size)
        // Nothing more is transcribed once the pieces can't be used.
        val middle = Bench(threeParts, listOf("Whether it finished?"))
        middle.record(); assertNull(middle.finish()); assertEquals(1, middle.decoded.size)
    }

    @Test fun anythingThatFailsTranscribesTheWhole() {
        for (texts in listOf(listOf(null), listOf("One.", null), listOf("One.", "Two.", null), listOf("One.", ""))) {
            val bench = Bench(threeParts, texts)
            bench.record()
            assertNull("$texts", bench.finish())
        }
        val thrown = Bench(threeParts).apply { fails = IllegalStateException() }
        thrown.record { runCatching { thrown.work() } }
        assertNull(thrown.finish())
    }

    @Test fun anotherModelTranscribesTheWhole() {
        // Chosen while a piece was still to be transcribed, at the end, and one that takes no pieces at all.
        val between = Bench(threeParts)
        between.record { between.work(); if (between.decoded.size == 1) between.model = "other" }
        assertNull(between.finish())
        val end = Bench(threeParts)
        end.record(); end.model = "other"
        assertNull(end.finish())
        val none = Bench(threeParts).apply { model = null }
        none.record()
        assertNull(none.finish())
        assertTrue(none.decoded.isEmpty())
    }

    @Test fun piecesNeverTranscribedLeaveTheWhole() {
        // ✕ drops the work that waits: the recorder's side alone never makes a text.
        val bench = Bench(threeParts)
        bench.record { }
        bench.tasks.clear()
        assertNull(bench.live.finish(threeParts.size, emptyList(), null))
    }

    @Test fun aSlowDecoderGetsAtMostTwoPiecesAndLosesNothing() {
        val pcm = Utterance().say(6_000, 900).say(6_000, 900).say(6_000, 900).say(6_000, 900).say(2_000, 300).pcm()
        val bench = Bench(pcm)
        var most = 0
        bench.record { most = maxOf(most, bench.tasks.size) }
        assertEquals(LivePieces.MAX_WAITING, most)
        val joined = bench.finish()!!
        assertEquals(2, joined.pieces)
        // The end holds everything after the second cut.
        assertArrayEquals(trimmed(pcm, pcm.size - bench.live.tailSamples, pcm.size), bench.decoded.last())
        assertTrue(bench.live.tailSamples > 15_000 * 16)
    }

    @Test fun theLongestPiecesLanguageIsKept() {
        val bench = Bench(threeParts, spoken = listOf(DictationLanguage.French, DictationLanguage.English, DictationLanguage.French))
        bench.record()
        assertEquals(DictationLanguage.English, bench.finish()!!.heard.spoken)
    }

    @Test fun theJoinedLanguageComesFromAllTheText() {
        // The longest piece read as French on its own short text, but the whole text reads English.
        val bench = Bench(threeParts,
            texts = listOf("see you tomorrow", "call me tomorrow", "thanks"),
            spoken = listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.English))
        bench.record()
        assertEquals(DictationLanguage.English, bench.finish()!!.heard.spoken)
    }

    @Test fun speechIsFoundAsARecordingsIs() {
        val pcm = ShortArray(32_000) + Utterance().say(2_000, 0).pcm() + ShortArray(16_000)
        assertEquals(32_000 - 16 * SPEECH_LEAD_MS..64_000 + 8_000 - 1, speechIn(pcm, 0, pcm.size)!!.let { it.first..it.last })
        assertNull(speechIn(ShortArray(32_000), 0, 32_000))
        assertNotNull(speechIn(pcm, 16_000, 48_000))
    }
}
