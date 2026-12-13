package com.oddbitlab.hox.speech

import kotlin.math.log10
import kotlin.math.max

/** Finds the natural pauses of a dictation while it records, so a finished piece can be transcribed while the person
 * keeps talking. The Android twin of desktop's src/transcription/pause_segmenter.rs with its dictation thresholds; keep
 * the numbers the same.
 *
 * Speech is any 20 ms frame at least 12 dB above an adaptive noise floor and never quieter than -55 dBFS. The floor
 * starts at the first frame, falls at once and rises slowly, so speech between word gaps can't drag it up. A piece ends
 * in the middle of a pause, so both neighbours keep some silence. Dictations under 5 s are never cut. */
internal class PauseSegmenter {
    private val frame = ShortArray(FRAME)
    private var filled = 0
    private var floorDb = Double.NaN
    private var position = 0
    private var pieceStart = 0
    private var silentFrames = 0
    private var heardSpeech = false

    /** The piece being spoken really starts at [at]: the last cut wasn't taken. */
    fun setPieceStart(at: Int) { pieceStart = at.coerceAtMost(position) }

    /** Reads the next samples, [from] until [to] of [pcm], and returns the last cut found in them, counted from the first
     * sample ever pushed, or -1. */
    fun push(pcm: ShortArray, from: Int, to: Int): Int {
        var cut = -1
        var at = from
        while (at < to) {
            val take = minOf(to - at, FRAME - filled)
            pcm.copyInto(frame, filled, at, at + take)
            filled += take; at += take
            if (filled == FRAME) {
                filled = 0
                completeFrame().let { if (it >= 0) cut = it }
            }
        }
        return cut
    }

    private fun completeFrame(): Int {
        position += FRAME
        if (speech()) { silentFrames = 0; heardSpeech = true; return -1 }
        silentFrames++
        val piece = position - pieceStart
        val pause = if (piece >= LONG_PIECE) LONG_PIECE_PAUSE else PAUSE
        if (!heardSpeech || piece < MIN_PIECE || silentFrames * FRAME < pause) return -1
        val cut = position - silentFrames * FRAME / 2
        pieceStart = cut
        silentFrames = 0
        heardSpeech = false
        return cut
    }

    /** The cut the current pause will reach if no frame is speech again, once enough of it is there that the cut's
     * samples already are: 340 ms of silence for the ordinary 650 ms pause (the cut is 330 ms into it), 260 ms for
     * the relaxed 480 ms one after 18 s (the cut is 240 ms into it). The piece's length grows while the pause does,
     * and with it the threshold can relax; the first future frame whose own test would cut decides which. -1 when
     * there is no such prediction yet. */
    fun predictedCut(): Int {
        if (!heardSpeech || silentFrames == 0 || position - pieceStart < MIN_PIECE) return -1
        val pauseStarted = position - silentFrames * FRAME
        val now = silentFrames
        for (frames in now until now + 40) {
            val future = position + (frames - now) * FRAME
            val piece = future - pieceStart
            val pause = if (piece >= LONG_PIECE) LONG_PIECE_PAUSE else PAUSE
            if (piece < MIN_PIECE || frames * FRAME < pause) continue
            val needed = if (pause == LONG_PIECE_PAUSE) PREDICT_LONG_SILENCE else PREDICT_SILENCE
            if (now * FRAME < needed) return -1
            return pauseStarted + frames * FRAME / 2
        }
        return -1
    }

    private fun speech(): Boolean {
        // The zeroed head under Labs › Dictation sounds' start sound isn't the room: the floor starts after it.
        if (floorDb.isNaN() && frame.all { it.toInt() == 0 }) return false
        // Some microphones carry an offset louder than the speech on it, so the mean is taken out.
        var sum = 0.0
        for (s in frame) sum += s
        val mean = sum / FRAME
        var energy = 0.0
        for (s in frame) { val v = (s - mean) / 32768.0; energy += v * v }
        val level = 10 * log10(max(energy / FRAME, 1e-18))
        floorDb = if (level >= floorDb) floorDb + FLOOR_RISE_DB else max(level, LOWEST_FLOOR_DB)
        return level > max(floorDb + SPEECH_MARGIN_DB, MIN_SPEECH_DB)
    }

    companion object {
        /** 20 ms at 16 kHz. */
        const val FRAME = 320
        private const val SPEECH_MARGIN_DB = 12.0
        private const val MIN_SPEECH_DB = -55.0
        private const val LOWEST_FLOOR_DB = -90.0
        /** About 3 dB a second. */
        private const val FLOOR_RISE_DB = 0.06
        private const val MIN_PIECE = 16 * 5_000
        private const val PAUSE = 16 * 650
        private const val LONG_PIECE = 16 * 18_000
        private const val LONG_PIECE_PAUSE = 16 * 480
        private const val PREDICT_SILENCE = 16 * 340
        private const val PREDICT_LONG_SILENCE = 16 * 260
    }
}
