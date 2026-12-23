package com.oddbitlab.hox.speech

/** Cancelling a standard-model decode. whisper.cpp's side remembers a single cancelled job, so a second cancel, of a
 * dictation still waiting in another part of Hox, would overwrite the first and let the decode it stopped run on to its
 * end. It is therefore told only about the job it is decoding; every other cancelled job stays in [abandoned] and is
 * refused before its decode starts.
 *
 * One lock orders a cancel against a decode's start and end. It is held for a set entry and one native store, never
 * while decoding. Who can wait on it: main (✕, a screen closing), the recording threads (a speculation thrown away) and
 * the transcription threads (a decode starting or ending), each only for another one's few instructions. */
internal class StandardDecodes(private val abandoned: MutableSet<Long>, private val cap: Int,
                               private val stopNative: (Long) -> Unit) {
    /** The decode in progress, null for none: SpeechModel runs one at a time. */
    private var running: Long? = null

    /** Runs [decode] as [job]'s, outside the lock; null without starting it when [job] is cancelled already. */
    fun <T : Any> run(job: Long, decode: () -> T?): T? {
        synchronized(this) {
            if (job in abandoned) return null
            running = job
        }
        try {
            return decode()
        } finally {
            synchronized(this) { running = null }
        }
    }

    /** Cancels [job]: stops its decode if it is the one running, else keeps it from starting. */
    @Synchronized fun abort(job: Long) {
        // Job numbers are never reused, so dropping stale entries cannot abort a future decode; the cap only bounds
        // the memory of entries whose decode never ran (a queued speculation abandoned before it started).
        if (abandoned.size >= cap) abandoned.removeIf { it != running }
        abandoned += job
        if (job == running) stopNative(job)
    }
}
