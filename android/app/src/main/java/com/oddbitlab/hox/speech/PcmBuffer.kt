package com.oddbitlab.hox.speech

/** How much of a recording is reserved at first, and how much it grows by: a short dictation never reserves the
 * whole ten-minute memory ceiling. */
internal const val PCM_CHUNK_SECONDS = 30

/** The recording's samples in one array that grows by chunks instead of reserving the whole ceiling up front. A short
 * dictation only reserves its first chunk. Growth copies the samples heard so far; when memory runs out, [limit]
 * becomes what was already kept, so recording stops cleanly and its audio can still be transcribed. */
internal class PcmBuffer(
    private val maxSamples: Int,
    private val initialSamples: Int = PCM_CHUNK_SECONDS * 16_000,
    private val chunkSamples: Int = PCM_CHUNK_SECONDS * 16_000,
    private val allocate: (Int) -> ShortArray = { ShortArray(it) },
) {
    /** The array the microphone reads into. Empty until [ensure] reserves the first chunk. */
    @Volatile var samples: ShortArray = ShortArray(0)
        private set
    /** The most samples this recording can still hold: [maxSamples], or less once a growth ran out of memory. */
    var limit = maxSamples
        private set

    /** Makes room for [needed] samples, growing by at least a chunk. False when memory ran out: [limit] is then the
     * samples already reserved, and nothing more can be read. */
    fun ensure(needed: Int): Boolean {
        if (needed <= samples.size) return true
        if (needed > limit) return false
        val target = if (samples.size == 0) minOf(limit, maxOf(needed, initialSamples))
        else minOf(limit, maxOf(needed, samples.size + chunkSamples, samples.size * 2))
        val grown = try {
            allocate(target)
        } catch (_: OutOfMemoryError) {
            limit = samples.size
            return false
        }
        samples.copyInto(grown, 0, 0, samples.size)
        samples = grown
        return true
    }
}
