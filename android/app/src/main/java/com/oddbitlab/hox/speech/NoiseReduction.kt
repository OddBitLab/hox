package com.oddbitlab.hox.speech

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A second-order Butterworth high-pass over 16 kHz PCM, kept in one object so recording allocates nothing per block.
 * Wind and handling rumble are mostly below speech; 110 Hz leaves the voice's fundamental and first harmonics alone. */
internal class HighPassFilter(rate: Int = 16_000, cutoffHz: Double = 110.0) {
    private val b0: Float
    private val b1: Float
    private val b2: Float
    private val a1: Float
    private val a2: Float
    private var x1 = 0f
    private var x2 = 0f
    private var y1 = 0f
    private var y2 = 0f

    init {
        val q = sqrt(2.0) / 2.0
        val omega = 2.0 * Math.PI * cutoffHz / rate
        val alpha = sin(omega) / (2.0 * q)
        val c = cos(omega)
        val a0 = 1.0 + alpha
        b0 = ((1.0 + c) / 2.0 / a0).toFloat()
        b1 = (-(1.0 + c) / a0).toFloat()
        b2 = ((1.0 + c) / 2.0 / a0).toFloat()
        a1 = (-2.0 * c / a0).toFloat()
        a2 = ((1.0 - alpha) / a0).toFloat()
    }

    /** Filters [pcm] in place from [from] until [to]. */
    fun process(pcm: ShortArray, from: Int, to: Int) {
        for (i in from until to) {
            val x = pcm[i].toFloat()
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1
            y1 = y
            pcm[i] = y.roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }
}

/** One speech interval the VAD found, in samples of the recording. */
internal data class VadSegment(val start: Int, val end: Int)

/** Runs the Silero VAD warm-up at most once per process and swallows any failure so no VAD problem can reach the
 * recording path; [log] receives only a short debug message. */
internal class VadWarmup(private val log: (String) -> Unit = {}) {
    private val started = AtomicBoolean()
    fun warm(vad: () -> Unit) {
        if (!started.compareAndSet(false, true)) return
        try {
            vad()
        } catch (t: Throwable) {
            try { log("VAD warm-up failed: ${t.javaClass.simpleName}") } catch (_: Throwable) {}
        }
    }
}

/** What the noise gate did with a recording. [pcm] is the input array itself when [changed] is false. */
internal class NoiseGateResult(val pcm: ShortArray, val speech: Boolean, val changed: Boolean,
                               val mutedMs: Int, val keptMs: Int, val segments: Int, val firstMuted: Int? = null)

/** Recomputes the recording's energy speech edges after the gate has muted noise: the same 40 ms blocks and threshold
 * as the recording loop. [voiced] is in samples, as there. */
internal class MeasuredSpeech(val edges: SpeechEdges, val voiced: Int, val thresholdDb: Double)
internal fun measureSpeech(pcm: ShortArray, count: Int, rate: Int = 16_000, thresholdDb: Double? = null): MeasuredSpeech {
    val levels = blockRms(pcm, 0, count, rate)
    val threshold = thresholdDb ?: VoiceGate.thresholdForBlocks(levels)
    val edges = SpeechEdges(rate)
    val block = rate * VoiceGate.BLOCK_MS / 1000
    var at = 0
    var voiced = 0
    var index = 0
    while (at < count && index < levels.size) {
        val n = minOf(block, count - at)
        val voice = isVoice(levels[index], threshold)
        if (voice) voiced += n
        edges.block(at, n, voice)
        index++
        at += n
    }
    return MeasuredSpeech(edges, voiced, threshold)
}

/** The speech measurement after the gate: the first one when the gate changed nothing, else a fresh measurement of
 * the gated samples with the same threshold. [measure] is a seam for tests. */
internal fun speechAfterGate(first: MeasuredSpeech, gate: NoiseGateResult, count: Int, rate: Int = 16_000,
                             measure: (ShortArray, Int, Int, Double?) -> MeasuredSpeech =
                                 { pcm, n, r, db -> measureSpeech(pcm, n, r, db) }): MeasuredSpeech =
    if (!gate.changed) first else measure(gate.pcm, count, rate, first.thresholdDb)

private class BlockFeatures(val rms: DoubleArray, val flatness: DoubleArray, val highRatio: DoubleArray, val size: Int)

/** Normalized RMS and spectral flatness of 40 ms blocks from [from] until [to]. Flatness is only a fallback for a
 * recording the VAD rejects outright: never a reason to cut anything the VAD calls speech. */
private fun blockFeatures(pcm: ShortArray, from: Int, to: Int, rate: Int, withFlatness: Boolean): BlockFeatures {
    val block = rate / 25
    val length = to - from
    val nBlocks = (length + block - 1) / block
    val rms = DoubleArray(nBlocks)
    val flatness = DoubleArray(nBlocks)
    val highRatio = DoubleArray(nBlocks)
    val fftSize = 1024
    val re = DoubleArray(fftSize)
    val im = DoubleArray(fftSize)
    val bit = IntArray(fftSize)
    var j = 0
    for (i in 1 until fftSize) {
        var bitMask = fftSize shr 1
        while (j and bitMask != 0) { j = j xor bitMask; bitMask = bitMask shr 1 }
        j = j xor bitMask
        bit[i] = j
    }
    for (b in 0 until nBlocks) {
        val blockStart = from + b * block
        val blockEnd = minOf(to, blockStart + block)
        val n = blockEnd - blockStart
        var energy = 0.0
        re.fill(0.0); im.fill(0.0)
        for (i in 0 until n) {
            val v = pcm[blockStart + i] / 32768.0
            energy += v * v
            re[i] = v
        }
        rms[b] = sqrt(energy / n)
        if (!withFlatness) continue
        for (i in 0 until fftSize) if (bit[i] > i) {
            val tr = re[i]; re[i] = re[bit[i]]; re[bit[i]] = tr
            val ti = im[i]; im[i] = im[bit[i]]; im[bit[i]] = ti
        }
        var len = 2
        while (len <= fftSize) {
            val angle = -2.0 * Math.PI / len
            val wrStep = cos(angle)
            val wiStep = sin(angle)
            for (start in 0 until fftSize step len) {
                var wr = 1.0
                var wi = 0.0
                for (k in 0 until len / 2) {
                    val even = start + k
                    val odd = even + len / 2
                    val or = re[odd] * wr - im[odd] * wi
                    val oi = re[odd] * wi + im[odd] * wr
                    re[odd] = re[even] - or; im[odd] = im[even] - oi
                    re[even] += or; im[even] += oi
                    val nextWr = wr * wrStep - wi * wiStep
                    wi = wr * wiStep + wi * wrStep
                    wr = nextWr
                }
            }
            len = len shl 1
        }
        // 200 Hz to 4 kHz at 16 kHz with a 1024-point transform. Speech is tonal enough to sit far below noise here.
        val firstBin = 13
        val lastBin = 256
        var power = 0.0
        var logs = 0.0
        var bins = 0
        for (k in firstBin..lastBin) {
            val p = re[k] * re[k] + im[k] * im[k] + 1e-18
            power += p
            logs += ln(p)
            bins++
        }
        val arithmetic = power / bins
        flatness[b] = kotlin.math.exp(logs / bins) / arithmetic
        var highPower = 0.0
        for (k in 32..lastBin) highPower += re[k] * re[k] + im[k] * im[k] + 1e-18
        highRatio[b] = highPower / power
    }
    return BlockFeatures(rms, flatness, highRatio, block)
}

/** Whether these block features look like speech the VAD missed: loud, tonal and carrying harmonics above 500 Hz.
 * Wind and ordinary noise are broad and flat, so they stay rejected. */
private fun possibleSpeech(features: BlockFeatures): Boolean {
    var loudest = 0.0
    var tonalAtLevel = 1.0
    var speechBand = 0.0
    var speechBandWeight = 0.0
    val thresholdDb = VoiceGate.thresholdForBlocks(features.rms)
    for (b in 0 until features.rms.size) {
        loudest = max(loudest, features.rms[b])
        if (VoiceGate.voice(features.rms[b], thresholdDb)) {
            tonalAtLevel = min(tonalAtLevel, features.flatness[b])
            speechBand += features.highRatio[b] * features.rms[b]
            speechBandWeight += features.rms[b]
        }
    }
    // The ratio is energy-weighted so one noisy gust or click cannot masquerade as sustained speech.
    val bandRatio = if (speechBandWeight > 0) speechBand / speechBandWeight else 0.0
    return VoiceGate.voice(loudest, thresholdDb) && tonalAtLevel < .28 && bandRatio > .20
}

private fun merged(input: List<VadSegment>, count: Int): List<VadSegment> {
    val out = mutableListOf<VadSegment>()
    for (segment in input.sortedBy { it.start }) {
        val start = segment.start.coerceIn(0, count)
        val end = segment.end.coerceIn(0, count)
        if (end <= start) continue
        val last = out.lastOrNull()
        if (last != null && start <= last.end) out[out.lastIndex] = VadSegment(last.start, max(last.end, end))
        else out += VadSegment(start, end)
    }
    return out
}

/** Conservative use of Silero's segments: noise outside them is muted only in long, loud stretches, while every
 * speech-like interval and every short pause passes through unchanged. The result stays on the original timeline,
 * never concatenated, so real pauses and word timing stay intact. With [mute] false (Noise reduction off)
 * only the speech verdict is computed: no copy is made and nothing is changed. */
internal fun applyNoiseGate(pcm: ShortArray, count: Int, vad: IntArray?, rate: Int = 16_000,
                            mute: Boolean = true): NoiseGateResult {
    val found = mutableListOf<VadSegment>()
    if (vad != null) for (i in 0 until vad.size / 2) found += VadSegment(vad[2 * i], vad[2 * i + 1])
    val segments = merged(found, count)
    // Flatness is only the VAD-missed-it fallback, so ordinary speech does not pay for an FFT after every dictation.
    val features = blockFeatures(pcm, 0, count, rate, segments.isEmpty())
    if (segments.isEmpty()) {
        // A loud, tonal recording the VAD somehow missed is safer left alone; wind and ordinary noise are broad and flat.
        return NoiseGateResult(pcm, possibleSpeech(features), false, 0, 0, 0)
    }

    // Deliberately no relative-level cut here: in real dictations a whispered or trailing phrase can be more than
    // 30 dB below the loudest one, so cutting quieter speech-like segments removes real words. Silero decides what is
    // speech; the gate only silences what lies outside those intervals. Distant simultaneous voices remain a job for
    // the platform noise suppressor, not for a level heuristic that cannot tell them from a quiet user.
    val kept = merged(segments, count)
    val keptSamples = kept.sumOf { it.end - it.start }
    if (keptSamples < rate * SPEECH_MIN_MS / 1000) {
        return NoiseGateResult(pcm, false, false, 0, keptSamples * 1000 / rate, kept.size)
    }

    fun noisy(start: Int, end: Int, minimumMs: Int): Boolean {
        if (end - start < rate * minimumMs / 1000) return false
        val first = start / features.size
        val last = (end - 1) / features.size
        var active = 0
        var loudest = 0.0
        for (b in first..last) {
            if (features.rms[b] >= .003) active++
            loudest = max(loudest, features.rms[b])
        }
        return loudest >= .004 && active * 4 >= last - first + 1
    }

    val ranges = mutableListOf<IntRange>()
    var muted = 0
    var firstMute: Int? = null
    fun plan(start: Int, end: Int) {
        val a = start.coerceIn(0, count)
        val b = end.coerceIn(0, count)
        if (b <= a) return
        ranges += a until b
        if (firstMute == null) firstMute = a
        muted += b - a
    }
    val first = kept.first()
    if (noisy(0, first.start, 300)) plan(0, first.start)
    for (i in 0 until kept.size - 1) {
        val gapStart = kept[i].end
        val gapEnd = kept[i + 1].start
        if (noisy(gapStart, gapEnd, 700)) plan(gapStart, gapEnd)
    }
    val last = kept.last()
    if (noisy(last.end, count, 300)) plan(last.end, count)

    // Ordinary recordings already have quiet edges; muting those would only invalidate pieces transcribed while the
    // person spoke. Real noise is what is worth a fresh whole-recording pass. Without [mute] the verdict is all that
    // is wanted: the same answer, without the copy the muting would need.
    if (muted < rate / 4 || !mute) return NoiseGateResult(pcm, true, false, 0, keptSamples * 1000 / rate, kept.size)
    val out = pcm.copyOf(count)
    for (range in ranges) out.fill(0, range.first, range.last + 1)
    return NoiseGateResult(out, true, true, muted * 1000 / rate, keptSamples * 1000 / rate, kept.size, firstMute)
}
