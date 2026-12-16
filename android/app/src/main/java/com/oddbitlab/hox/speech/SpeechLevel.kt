package com.oddbitlab.hox.speech

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Brings quiet speech up to a normal level before the model hears it. Cohere-style models are not scale-invariant:
 * whispered or far speech arrives near -50 dBFS, where much of it falls under the log-mel floor. On 20 real whispered
 * clips the same model made ~4-6 fewer errors per 100 words once the speech was raised to [TARGET_DB].
 *
 * The level is the loud end of the recording ([PERCENTILE] of its 40 ms block RMS), so pauses don't count as quiet
 * speech. The gain never lowers (loud speech goes through unchanged), never exceeds [MAX_GAIN_DB], and never pushes
 * the loudest sample past [PEAK_DB], so nothing clips.
 */
internal object SpeechLevel {
    const val TARGET_DB = -23.0
    const val MAX_GAIN_DB = 36.0
    const val PEAK_DB = -1.0
    const val PERCENTILE = 90
    private const val BLOCK = 640

    /** The gain in dB [levelled] applies to [pcm]'s first [count] samples; 0 when they are loud enough or silent. */
    fun gainDb(pcm: ShortArray, count: Int): Double {
        val n = minOf(count, pcm.size)
        if (n <= 0) return 0.0
        val levels = ArrayList<Double>((n + BLOCK - 1) / BLOCK)
        var peak = 0
        var at = 0
        while (at < n) {
            val end = minOf(n, at + BLOCK)
            var energy = 0.0
            for (i in at until end) {
                val s = pcm[i].toInt()
                energy += s.toDouble() * s
                peak = maxOf(peak, abs(s))
            }
            val rms = sqrt(energy / (end - at)) / 32768.0
            if (rms > 0) levels += rms
            at = end
        }
        if (levels.isEmpty() || peak == 0) return 0.0
        levels.sort()
        val rank = maxOf(1, ceil(levels.size * PERCENTILE / 100.0).toInt())
        val level = 20 * log10(levels[rank - 1])
        val headroom = PEAK_DB - 20 * log10(peak / 32768.0)
        return min(min(TARGET_DB - level, MAX_GAIN_DB), headroom).coerceAtLeast(0.0)
    }

    /** [pcm]'s first [count] samples raised by [gainDb]; [pcm] itself when there is nothing to raise. Never changes [pcm]. */
    fun levelled(pcm: ShortArray, count: Int): ShortArray {
        val gain = gainDb(pcm, count)
        if (gain < 0.5) return pcm
        val factor = 10.0.pow(gain / 20)
        val n = minOf(count, pcm.size)
        return ShortArray(n) { (pcm[it] * factor).roundToInt().coerceIn(-32768, 32767).toShort() }
    }
}
