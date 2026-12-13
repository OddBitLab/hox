package com.oddbitlab.hox.speech

import java.io.File
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Whether a /proc/cpuinfo snapshot's Features line carries the exact i8mm token. Any doubt means false. */
internal fun cpuinfoHasI8mm(cpuinfo: String): Boolean = cpuinfo.lineSequence().any { line ->
    line.substringBefore(':').trim() == "Features" && line.substringAfter(':', "").split(' ', '\t').any { it == "i8mm" }
}

/** Faster English dictation (Labs): NVIDIA's Parakeet TDT-CTC 110M through transcribe.cpp, in libhexenglish.so or its
 * i8mm build, loaded the first time this is used, so never while that switch is off. */
internal object Parakeet {
    /** Which faster-English native build loaded: "base", "i8mm", or "not loaded" before this object initializes. */
    @Volatile internal var loadedBuild = "not loaded"
        private set

    init {
        var i8mmError: UnsatisfiedLinkError? = null
        var loaded = false
        if (cpuHasI8mm()) {
            try {
                System.loadLibrary("hexenglish_i8mm")
                loadedBuild = "i8mm"
                loaded = true
            } catch (e: UnsatisfiedLinkError) {
                i8mmError = e
            }
        }
        if (!loaded) {
            try {
                System.loadLibrary("hexenglish")
                loadedBuild = "base"
            } catch (e: UnsatisfiedLinkError) {
                HexProblems.record(ProblemArea.SpeechModel, ProblemLevel.Error, "english_base_library_load_failed", e)
                throw e
            }
        }
        if (i8mmError != null) {
            HexProblems.record(ProblemArea.SpeechModel, ProblemLevel.Warn, "english_i8mm_library_load_failed_using_base", i8mmError)
        }
    }

    private fun cpuHasI8mm(): Boolean = runCatching { cpuinfoHasI8mm(File("/proc/cpuinfo").readText()) }.getOrDefault(false)

    /** A session, or 0 when it failed ([outOfMemory] says whether memory was why).
     * [fastCores] is a bitmask of fast CPU cores to pin the threadpool to (0 = unrestricted). */
    external fun load(file: String, threads: Int, fastCores: Long = 0L): Long
    external fun outOfMemory(): Boolean
    /** How many of this session's model weights were placed in an optimized CPU layout at load. */
    external fun repackCount(handle: Long): Int
    external fun free(handle: Long)
    /** The language codes the loaded model lists in its capabilities, or null when they cannot be read. */
    external fun languages(handle: Long): Array<String>?
    /** UTF-8: the text, then one "start\tend\tword" line per word (ms), or null when it failed or [abort] stopped it.
     * [vocabulary] is the person's own words, in order. [language] is null unless a custom model is told which
     * language to write; the English-only model always gets null, exactly as before. */
    external fun decode(handle: Long, pcm: ShortArray, count: Int, vocabulary: Array<String>?, language: String?, job: Long): ByteArray?
    external fun abort(job: Long)
}
