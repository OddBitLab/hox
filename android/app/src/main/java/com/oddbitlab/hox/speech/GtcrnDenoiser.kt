package com.oddbitlab.hox.speech

/** One continuous causal speech-enhancement stream. Implementations replace samples in place. */
internal interface StreamingDenoiser : AutoCloseable {
    val delaySamples: Int
    fun process(pcm: ShortArray, offset: Int, count: Int)
    /** Appends the enhanced tail still held inside the stream and returns its length. */
    fun flush(pcm: ShortArray, offset: Int): Int
    override fun close()
}

internal const val GTCRN_DELAY_SAMPLES = 512

/**
 * GTCRN streaming speech enhancement, mixed back with 30% of the dry microphone signal.
 * The neural network and its weights are compiled into hexspeech; there is no runtime model download.
 */
internal class GtcrnDenoiser private constructor(private val handle: Long) : StreamingDenoiser {
    override val delaySamples = GTCRN_DELAY_SAMPLES
    private var open = true

    override fun process(pcm: ShortArray, offset: Int, count: Int) {
        check(open) { "closed denoiser" }
        if (count == 0) return
        check(nativeProcess(handle, pcm, offset, count)) { "GTCRN processing failed" }
    }

    override fun flush(pcm: ShortArray, offset: Int): Int {
        check(open) { "closed denoiser" }
        val wrote = nativeFlush(handle, pcm, offset)
        check(wrote >= 0) { "GTCRN flush failed" }
        return wrote
    }

    override fun close() {
        if (open) {
            open = false
            nativeFree(handle)
        }
    }

    companion object {
        init { System.loadLibrary("hexspeech") }

        fun createOrNull(): GtcrnDenoiser? {
            val handle = nativeCreate()
            return if (handle != 0L) GtcrnDenoiser(handle) else null
        }

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeProcess(handle: Long, pcm: ShortArray, offset: Int, count: Int): Boolean
        @JvmStatic private external fun nativeFlush(handle: Long, pcm: ShortArray, offset: Int): Int
        @JvmStatic private external fun nativeFree(handle: Long)
    }
}
