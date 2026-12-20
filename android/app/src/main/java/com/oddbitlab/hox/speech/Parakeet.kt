package com.oddbitlab.hox.speech

import java.io.File
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Native faster-English build safe on every core of this processor. */
internal enum class ParakeetBuild { I8mm, Base, Unsupported }

// Exact Linux arm64 /proc/cpuinfo hwcap tokens emitted in the built libraries (verified with llvm-objdump):
// base (armv8.2-a+dotprod) emits sdot and direct LSE ldadd/ldaddal/ldsetal; i8mm (armv8.6-a+dotprod+i8mm+fp16)
// also emits smmla, scalar/vector fp16 arithmetic (fphp/asimdhp), ldaprb (lrcpc) and stlur (ilrcpc).
private val BASE_FEATURES = setOf("asimddp", "atomics")
private val I8MM_FEATURES = BASE_FEATURES + setOf("i8mm", "fphp", "asimdhp", "lrcpc", "ilrcpc")

/** Picks the faster-English native build from a /proc/cpuinfo snapshot. Unreadable or missing Features lines keep
 * today's fallback (try base); otherwise every listed core must carry all exact tokens for that build. */
internal fun parakeetBuildForCpuinfo(cpuinfo: String?): ParakeetBuild {
    val lines = cpuinfo?.lineSequence()
        ?.filter { it.contains(':') && it.substringBefore(':').trim() == "Features" }
        ?.map { it.substringAfter(':').split(' ', '\t').filterTo(HashSet()) { token -> token.isNotEmpty() } }
        ?.toList()
        .orEmpty()
    if (lines.isEmpty()) return ParakeetBuild.Base
    return when {
        lines.all { it.containsAll(I8MM_FEATURES) } -> ParakeetBuild.I8mm
        lines.all { it.containsAll(BASE_FEATURES) } -> ParakeetBuild.Base
        else -> ParakeetBuild.Unsupported
    }
}

/** Cached outside [Parakeet] so checking support never triggers native loading. */
internal val deviceParakeetBuild: ParakeetBuild by lazy {
    parakeetBuildForCpuinfo(runCatching { File("/proc/cpuinfo").readText() }.getOrNull())
}

internal fun parakeetSupported(): Boolean = deviceParakeetBuild != ParakeetBuild.Unsupported

/** Faster English dictation (Labs): NVIDIA's Parakeet TDT-CTC 110M through transcribe.cpp, in libhexenglish.so or its
 * i8mm build, loaded the first time this is used, so never while that switch is off. */
internal object Parakeet {
    /** Which faster-English native build loaded: "base", "i8mm", "unsupported", or "not loaded" before init. */
    @Volatile internal var loadedBuild = "not loaded"
        private set

    @Volatile internal var nativeLoaded = false
        private set

    init {
        when (deviceParakeetBuild) {
            ParakeetBuild.Unsupported -> {
                loadedBuild = "unsupported"
                HexProblems.record(ProblemArea.SpeechModel, ProblemLevel.Warn, "english_processor_unsupported")
            }
            ParakeetBuild.I8mm, ParakeetBuild.Base -> {
                var i8mmError: UnsatisfiedLinkError? = null
                var loaded = false
                if (deviceParakeetBuild == ParakeetBuild.I8mm) {
                    try {
                        System.loadLibrary("hexenglish_i8mm")
                        loadedBuild = "i8mm"
                        nativeLoaded = true
                        loaded = true
                    } catch (e: UnsatisfiedLinkError) {
                        i8mmError = e
                    }
                }
                if (!loaded) {
                    try {
                        System.loadLibrary("hexenglish")
                        loadedBuild = "base"
                        nativeLoaded = true
                    } catch (e: UnsatisfiedLinkError) {
                        HexProblems.record(ProblemArea.SpeechModel, ProblemLevel.Error, "english_base_library_load_failed", e)
                        throw e
                    }
                }
                if (i8mmError != null) {
                    HexProblems.record(ProblemArea.SpeechModel, ProblemLevel.Warn, "english_i8mm_library_load_failed_using_base", i8mmError)
                }
            }
        }
    }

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
