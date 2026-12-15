package com.oddbitlab.hox.speech

import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.sqrt

/** Energy voice-gate constants and arithmetic, shared by recording, live pieces, noise reduction and sentence-end
 * pauses. The fixed -48 dBFS test this replaces was measured on a test phone with the Mox model throwing away a
 * whispered clip (peak -47.5 dBFS, RMS -62 dBFS) which the model itself transcribed perfectly, even 30 dB quieter.
 *
 * The noise floor is the 10th percentile of nonzero 40 ms block RMS levels in dBFS. Voice must be [SPEECH_MARGIN_DB]
 * above it, the gate never goes below [LOWEST_THRESHOLD_DB], and [STRICTEST_THRESHOLD_DB] keeps it no stricter than
 * the old fixed test. Exact-zero blocks are digital muting or padding, not the room, so they never lower the floor;
 * with only a few blocks the nearest-rank percentile is simply the quietest block heard, a conservative warm-up that
 * still makes steady noise measure as noise. */
internal object VoiceGate {
    const val BLOCK_MS = 40
    const val NOISE_PERCENTILE = 10
    const val SPEECH_MARGIN_DB = 9.0
    const val LOWEST_THRESHOLD_DB = -72.0
    const val STRICTEST_THRESHOLD_DB = -48.0

    private const val LOWEST_LEVEL_DB = -120.0
    private const val HIGHEST_LEVEL_DB = 0.0
    private const val LEVEL_STEP_DB = 0.5
    internal const val LEVEL_BINS = ((HIGHEST_LEVEL_DB - LOWEST_LEVEL_DB) / LEVEL_STEP_DB).toInt() + 1

    fun dbfs(rms: Double) = if (rms <= 0.0) LOWEST_LEVEL_DB else 20 * log10(rms)

    /** The adaptive threshold for an estimated noise floor in dBFS. */
    fun thresholdFromFloor(floorDb: Double) =
        minOf(maxOf(floorDb + SPEECH_MARGIN_DB, LOWEST_THRESHOLD_DB), STRICTEST_THRESHOLD_DB)

    /** Whether normalized RMS [rms] is voice under [thresholdDb]. */
    fun voice(rms: Double, thresholdDb: Double) = dbfs(rms) > thresholdDb

    /** The percentile noise floor's adaptive threshold for these normalized block RMS levels. */
    fun thresholdForBlocks(blockRms: DoubleArray): Double {
        val floor = VoiceFloor()
        for (rms in blockRms) floor.addRms(rms)
        return floor.thresholdDb()
    }

    internal fun floorBin(levelDb: Double) =
        ((levelDb.coerceIn(LOWEST_LEVEL_DB, HIGHEST_LEVEL_DB) - LOWEST_LEVEL_DB) / LEVEL_STEP_DB).toInt()
        .coerceIn(0, LEVEL_BINS - 1)

    internal fun binFloor(index: Int) = LOWEST_LEVEL_DB + index * LEVEL_STEP_DB
}

/** A noise-floor reading: the histogram bin the percentile chose and the voice threshold it makes. */
internal class VoiceFloorReading(val bin: Int, val thresholdDb: Double)

/** A compact streaming percentile of the nonzero block levels heard in one dictation. Sorting every 40 ms would grow
 * quadratically over a ten-minute recording; 0.5 dB bins keep this constant-time and are far finer than the margin. */
internal class VoiceFloor {
    private val bins = IntArray(VoiceGate.LEVEL_BINS)
    private var blocks = 0

    /** Adds one block level in dBFS. Exact-zero blocks are left out of the room-noise estimate. */
    @Synchronized fun addDb(levelDb: Double) {
        if (!levelDb.isFinite() || levelDb <= -120.0) return
        bins[VoiceGate.floorBin(levelDb)]++
        blocks++
    }

    /** Adds one normalized-RMS block. */
    fun addRms(rms: Double) {
        if (rms > 0.0) addDb(VoiceGate.dbfs(rms))
    }

    @Synchronized fun thresholdDb() = readingLocked().thresholdDb

    @Synchronized fun reading() = readingLocked()

    private fun readingLocked(): VoiceFloorReading {
        if (blocks == 0) return VoiceFloorReading(-1, VoiceGate.LOWEST_THRESHOLD_DB)
        val rank = ceil(blocks * VoiceGate.NOISE_PERCENTILE / 100.0).toInt().coerceAtLeast(1)
        var seen = 0
        for (index in bins.indices) {
            seen += bins[index]
            if (seen >= rank) return VoiceFloorReading(index, VoiceGate.thresholdFromFloor(VoiceGate.binFloor(index)))
        }
        return VoiceFloorReading(-1, VoiceGate.LOWEST_THRESHOLD_DB)
    }
}

/** Speech edges under the session's adaptive threshold. One causal [SpeechEdges] is kept for every possible noise-floor
 * bin (a few hundred small objects, updated with simple comparisons), so the edges current at any moment are exactly
 * the edges a whole-recording pass later measures for that same threshold. Speculative and final decodes can therefore
 * compare identical samples instead of inheriting an online warm-up mistake. */
internal class AdaptiveSpeechEdges(rate: Int = 16_000) {
    private val floor = VoiceFloor()
    private val byFloorBin = Array(VoiceGate.LEVEL_BINS) { SpeechEdges(rate) }
    var current = byFloorBin[0]
        private set
    var thresholdDb = VoiceGate.LOWEST_THRESHOLD_DB
        private set

    /** Feeds one exact 40 ms block and returns whether it is voice under the floor known after it. */
    fun block(at: Int, n: Int, rms: Double): Boolean {
        for (bin in byFloorBin.indices) {
            val threshold = VoiceGate.thresholdFromFloor(VoiceGate.binFloor(bin))
            byFloorBin[bin].block(at, n, VoiceGate.voice(rms, threshold))
        }
        floor.addRms(rms)
        val reading = floor.reading()
        thresholdDb = reading.thresholdDb
        if (reading.bin >= 0) current = byFloorBin[reading.bin]
        return VoiceGate.voice(rms, thresholdDb)
    }
}

/** Normalized RMS of [from] until [to]. */
internal fun normalizedRms(pcm: ShortArray, from: Int, to: Int): Double {
    if (to <= from) return 0.0
    var energy = 0.0
    for (i in from until to) energy += pcm[i].toDouble() * pcm[i]
    return sqrt(energy / (to - from)) / 32768.0
}

/** Normalized RMS of each 40 ms block in [from] until [to], the last partial block included as before. */
internal fun blockRms(pcm: ShortArray, from: Int, to: Int, rate: Int = 16_000): DoubleArray {
    val block = rate * VoiceGate.BLOCK_MS / 1000
    val count = to - from
    if (count <= 0) return DoubleArray(0)
    val out = DoubleArray((count + block - 1) / block)
    for (b in out.indices) {
        val start = from + b * block
        val end = minOf(to, start + block)
        out[b] = normalizedRms(pcm, start, end)
    }
    return out
}

/** Whether normalized RMS [rms] is voice under the adaptive threshold in dBFS. */
internal fun isVoice(rms: Double, thresholdDb: Double) = VoiceGate.voice(rms, thresholdDb)
