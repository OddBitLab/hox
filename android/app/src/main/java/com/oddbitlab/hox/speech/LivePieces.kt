package com.oddbitlab.hox.speech

import java.util.concurrent.RejectedExecutionException

/** Transcribes the finished pieces of a dictation while it still records, so only its end is left at ✓ (desktop's
 * pause_chunks.rs). [PauseSegmenter] cuts in the middle of a pause; each piece is trimmed as a whole recording is and
 * decoded once. Anything unexpected makes [finish] return null, and the whole recording, which [MicCapture] keeps, is
 * transcribed as it always was: pieces can only save time, never words.
 *
 * [heard] runs on the recording thread and never waits: it copies a piece and hands it to [run], which queues work on
 * the transcription thread. Everything else runs there, [finish] included, so it finds every piece done. */
internal class LivePieces(
    private val pcm: ShortArray,
    private val run: (() -> Unit) -> Unit,
    /** The model that transcribes pieces now, or null when the chosen one only takes whole recordings. */
    private val model: () -> String?,
    /** Text of a piece and its language, or null when it failed, found nothing or was discarded. */
    private val decode: (ShortArray, Int) -> Heard?,
    /** A speculation whose exact samples already decoded, or null. [SpeculationKind.Cut] is a finished piece,
     * [SpeculationKind.Tail] the end [finish] decodes. */
    private val predecoded: (ShortArray, Int, SpeculationKind) -> Predecoded? = { _, _, _ -> null },
    private val rate: Int = 16_000,
    /** The recording's array now; it grows in chunks while the person speaks. Defaults to [pcm] for a fixed one. */
    private val source: () -> ShortArray = { pcm },
) {
    /** A dictation put together from its pieces. [spoken] is the whole text's own language evidence, the
     * longest piece's language when the text decides nothing; [pieces] how many were transcribed while the
     * person spoke, [tail] whether its end still had to be. */
    class Joined(val heard: Heard, val pieces: Int, val tail: Boolean, val tailPredecoded: Predecoded? = null)
    private class Piece(val text: String, val spoken: DictationLanguage?, val samples: Int, val predecoded: Predecoded? = null,
                        val logProb: Double? = null)
    /** A cut piece and the session noise-floor threshold at the moment it was handed over. */
    private class PendingPiece(val audio: ShortArray, val thresholdDb: Double)

    // The recording thread's.
    private val segmenter = PauseSegmenter()
    private var read = 0
    private val voiceFloor = VoiceFloor()
    @Volatile private var floorAt = 0
    /** The recording's sample where the last piece handed over starts, and that cut itself when a prediction is checked. */
    var sealedEnd = 0
        private set
    /** The last cut [PauseSegmenter] returned, whether or not a waiting transcription let it be taken. */
    var lastCut = -1
        private set
    private var sealed = 0
    /** Pieces waiting or being transcribed. */
    private val waiting = java.util.concurrent.atomic.AtomicInteger()
    /** Pieces are out of the question for this dictation: it is transcribed whole. */
    @Volatile private var whole = false

    // The transcription thread's.
    private val done = mutableListOf<Piece>()
    private var key: String? = null
    /** Samples of the recording after the last cut, once [finish] ran. */
    var tailSamples = 0
        private set
    /** Pieces transcribed, and the milliseconds they took, whether or not they were used. */
    val decoded get() = done.size
    var decodeMs = 0L
        private set

    /** Adds every complete 40 ms block now heard to this dictation's noise-floor estimate. */
    private fun feedVoiceFloor(count: Int, includePartial: Boolean = false) {
        val pcm = source()
        val block = rate * VoiceGate.BLOCK_MS / 1000
        while (floorAt < count && (includePartial || floorAt + block <= count)) {
            val end = minOf(count, floorAt + block)
            voiceFloor.addRms(normalizedRms(pcm, floorAt, end))
            floorAt = end
        }
    }

    /** The recording holds [count] samples now. */
    fun heard(count: Int) {
        if (whole || count <= read) return
        feedVoiceFloor(count)
        val pcm = source()
        val cut = segmenter.push(pcm, read, count)
        read = count
        if (cut < 0) return
        lastCut = cut
        // Transcribing is behind: this pause is let go, and the next one or ✓ takes the longer piece.
        if (waiting.get() >= MAX_WAITING) { segmenter.setPieceStart(sealedEnd); return }
        val piece = try {
            PendingPiece(pcm.copyOfRange(sealedEnd, cut), voiceFloor.thresholdDb())
        } catch (_: OutOfMemoryError) {
            whole = true
            return
        }
        waiting.incrementAndGet()
        try {
            run { try { transcribe(piece) } finally { waiting.decrementAndGet() } }
        } catch (_: RejectedExecutionException) {
            whole = true
            return
        }
        sealedEnd = cut
        sealed++
    }

    private fun transcribe(piece: PendingPiece) {
        if (whole) return
        var text: Piece? = null
        try { text = attempt(piece) } finally { if (text == null) whole = true }
        text?.let { done += it }
    }

    private fun attempt(piece: PendingPiece): Piece? {
        val now = model() ?: return null
        if (key == null) key = now else if (now != key) return null
        if (done.lastOrNull()?.let { SeamJoin.asks(it.text) } == true) return null
        val started = System.nanoTime()
        return part(piece.audio, 0, piece.audio.size, SpeculationKind.Cut, piece.thresholdDb)
            .also { decodeMs += (System.nanoTime() - started) / 1_000_000 }
    }

    /** [from] until [to] of [audio] exactly as [part] trims it, or null when there is no speech. */
    private fun trim(audio: ShortArray, from: Int, to: Int, thresholdDb: Double): ShortArray? {
        val span = speechIn(audio, from, to, rate, thresholdDb) ?: return null
        val kept = span.last + 1 - span.first
        val trimmed = ShortArray(maxOf(kept, rate + rate / 10))
        audio.copyInto(trimmed, 0, span.first, span.last + 1)
        return trimmed
    }

    /** This recording's [from] until [to] exactly as a piece or tail handed to the model is trimmed. */
    fun trimmedPiece(from: Int, to: Int): ShortArray? = trim(source(), from, to, voiceFloor.thresholdDb())

    /** The piece the current pause will hand over if it stays quiet, before [PauseSegmenter] has decided it. */
    fun predictedPiece(): PredictedPiece? {
        if (whole) return null
        val cut = segmenter.predictedCut()
        return if (cut > sealedEnd) PredictedPiece(sealedEnd, cut) else null
    }

    /** The text of [from] until [to] of [audio], trimmed to its speech as a whole recording is; null when there is none. */
    private fun part(audio: ShortArray, from: Int, to: Int, kind: SpeculationKind, thresholdDb: Double): Piece? {
        val span = speechIn(audio, from, to, rate, thresholdDb) ?: return null
        val kept = span.last + 1 - span.first
        val trimmed = trim(audio, from, to, thresholdDb) ?: return null
        val ready = predecoded(trimmed, trimmed.size, kind)
        val heard = (ready?.heard ?: decode(trimmed, trimmed.size)) ?: return null
        val text = heard.text?.trim()
        return if (text.isNullOrEmpty()) null else Piece(text, heard.spoken, kept, ready, heard.logProb)
    }

    /** The whole dictation of [count] samples, once recording stopped, or null when it has to be transcribed whole: it was
     * never cut, or something went wrong. [terms] keep their capitals at a seam; [language] is the one spoken when the
     * model doesn't tell. */
    fun finish(count: Int, terms: List<String>, language: DictationLanguage?, finalAudio: ShortArray? = null,
               speechEnd: Int? = null): Joined? {
        feedVoiceFloor(count, includePartial = true)
        val thresholdDb = voiceFloor.thresholdDb()
        tailSamples = count - sealedEnd
        if (whole || sealed == 0 || done.size != sealed || count < sealedEnd || model() != key) return null
        val pcm = finalAudio ?: source()
        // A VAD end is absolute in the recording and already carries Silero's padding. Limiting the tail with it
        // keeps breath or room noise in a thinking pause from becoming a decode; energy trimming still applies inside it.
        val tailEnd = if (speechEnd == null) count else minOf(count, speechEnd + rate * SPEECH_TAIL_MS / 1000)
        val hasTailSpeech = speechEnd?.let { it > sealedEnd } != false &&
            speechIn(pcm, sealedEnd, tailEnd, rate, thresholdDb) != null
        val tail = if (!hasTailSpeech) null else {
            if (SeamJoin.asks(done.last().text)) return null
            part(pcm, sealedEnd, tailEnd, SpeculationKind.Tail, thresholdDb) ?: return null
        }
        val all = if (tail == null) done.toList() else done + tail
        val spoken = joinedLanguage(all)
        val text = SeamJoin.join(all.map { it.text }, terms, spoken ?: language)
        // The joined dictation is judged as a whole: it keeps the lowest piece's value, so one part that is
        // clearly speech protects the whole, and is missing when any piece's is (a value over only part of
        // the text would judge the wrong thing).
        val logs = all.mapNotNull { it.logProb }
        val logProb = if (all.isNotEmpty() && logs.size == all.size) logs.minOrNull() else null
        return Joined(Heard(text, null, spoken, logProb), done.size, tail != null, tail?.predecoded)
    }

    /** The joined dictation's language: the evidence of all the pieces' text together, so a mixed
     * dictation is formatted in the language its words actually are; the longest piece's language only
     * when the joined text decides nothing (a piece's own short text may have had none). */
    private fun joinedLanguage(pieces: List<Piece>): DictationLanguage? {
        val withLanguage = pieces.filter { it.spoken != null }
        if (withLanguage.isEmpty()) return null
        val candidates = withLanguage.map { it.spoken!! }.distinct()
        return writtenLanguageWinner(pieces.joinToString(" ") { it.text }, candidates)
            ?: withLanguage.maxByOrNull { it.samples }?.spoken
    }

    companion object { const val MAX_WAITING = 2 }
}

/** A pause's predicted piece: the recording's samples [from] until [cut] are the exact ones it will hand over. */
internal class PredictedPiece(val from: Int, val cut: Int)

/** Where [from] until [to] of [pcm] holds speech, margins included ([speechSpan]), or null when it holds none. Without
 * an explicit session [thresholdDb], the adaptive threshold is measured over this recording range itself. */
internal fun speechIn(pcm: ShortArray, from: Int, to: Int, rate: Int = 16_000, thresholdDb: Double? = null): IntRange? {
    val levels = blockRms(pcm, from, to, rate)
    val threshold = thresholdDb ?: VoiceGate.thresholdForBlocks(levels)
    val edges = SpeechEdges(rate)
    val block = rate * VoiceGate.BLOCK_MS / 1000
    var at = from
    var index = 0
    while (at < to && index < levels.size) {
        val n = minOf(block, to - at)
        edges.block(at - from, n, isVoice(levels[index], threshold))
        index++
        at += n
    }
    if (edges.first < 0) return null
    val span = speechSpan(edges.first, edges.last, to - from, rate)
    return span.first + from..span.last + from
}
