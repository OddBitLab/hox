package com.oddbitlab.hox.speech

import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.typing.TypingModel
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** A dictation's text (null when it failed), the note that goes with it, if any, the language it is
 * written in among several ([spoken]; null when there was no choice), and the raw-softmax
 * log-probability of the end-of-text token at the first decode step ([logProb]; null when the engine
 * handed none over, and then the doubt rule does not apply). */
internal class Heard(val text: String?, val note: String? = null, val spoken: DictationLanguage? = null,
                     val logProb: Double? = null)

internal interface Recognizer {
    /** Loads the model [options] dictate with ahead of a dictation, while it records (on the transcription thread).
     * Returns whether it read a model, false when the one it needs was already loaded. */
    fun prepare(options: SpeechOptions): Boolean = false
    /** [job] names this decode, so [abort] can stop it. */
    fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long = 0): Heard
    /** The model that can also transcribe a dictation piece by piece while it records ([LivePieces]), or null when the one
     * [options] dictate with only takes whole recordings. */
    fun pieceModel(options: SpeechOptions): String? = null
    /** Whether [pieceModel]'s model is already loaded and can decode without loading anything. Speculation is
     * allowed only then; the normal pass still loads whatever it needs. */
    fun pieceModelReady(options: SpeechOptions): Boolean = pieceModel(options) != null
    /** Transcribes one piece with [pieceModel]'s model and no other: null when it can't, with nothing else tried. */
    fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? = null
    /** Stops [job]'s decode, from any thread, if it is running: the person discarded it. */
    fun abort(job: Long) {}
    /** [job]'s decode times for Labs › Diagnostics, once it has run; null for another or none. */
    fun spent(job: Long): SpeechModel.Spent? = null
    /** A dictation's durations once it went in, with the options it started with (Labs › Pick the English model for this
     * phone). */
    fun timed(times: DictationTimes, options: SpeechOptions) {}
}

/** Shown when a shortage of memory sent an English dictation to today's model; at most once a day. */
internal const val LOW_MEMORY_NOTE = "Low on memory: used standard dictation."
/** Shown when an unsupported processor sent a custom-model dictation to today's model; at most once a day. */
internal const val OLD_PROCESSOR_NOTE = "This phone’s processor is too old for this model, so use Whisper small."

internal class LocalSpeech(private val app: Context) : Recognizer {
    override fun prepare(options: SpeechOptions): Boolean {
        // This is already the transcription thread; installing only queues the typing packs elsewhere.
        SpeechWordFrequencies.install(app)
        return SpeechModel.prepare(app, if (CustomModels.selected(app, options.mox) != null) Engine.English else engineFor(options),
            options.mox)
    }
    override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
        val usesCustom = CustomModels.selected(app, options.mox) != null
        val decoded = SpeechModel.decode(app, pcm, count, options, job)
        val note = when {
            decoded.lowMemory && noteDue("lowMemoryNoteDay") -> LOW_MEMORY_NOTE
            usesCustom && decoded.oldProcessor && noteDue("oldProcessorNoteDay") -> OLD_PROCESSOR_NOTE
            else -> null
        }
        return Heard(decoded.text, note, decoded.choice?.language, decoded.logProb)
    }
    /** Imported models only: they write the same text in pieces (measured on joined recordings). The standard model's encoder
     * costs the same for a short piece as for a long one, so pieces would cost battery there. */
    override fun pieceModel(options: SpeechOptions) =
        if (options.translate || !parakeetSupported()) null else CustomModels.selected(app, options.mox)?.id
    override fun pieceModelReady(options: SpeechOptions) = pieceModel(options) != null && SpeechModel.customReady(app, options.mox)
    override fun decodePiece(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long) =
        SpeechModel.decodePiece(app, pcm, count, options, job)
    override fun abort(job: Long) = SpeechModel.abort(job)
    override fun spent(job: Long) = SpeechModel.spent(job)
    override fun timed(times: DictationTimes, options: SpeechOptions) = ModelChoiceStore(app).dictated(times, options)

    private fun noteDue(key: String): Boolean {
        val prefs = app.getSharedPreferences("speech", Context.MODE_PRIVATE)
        val today = LocalDate.now().toEpochDay()
        if (prefs.getLong(key, -1) == today) return false
        prefs.edit().putLong(key, today).apply()
        return true
    }
}

/** Opens the models [engine]'s dictation needs ahead of it: the faster or imported one only for [Engine.English], never
 * as a wasted load for today's; today's model then loads for [Engine.Standard], or as the fallback when the first could
 * not run. */
internal fun prepareModels(engine: Engine, openFaster: () -> EnglishResult.Unavailable?, loadStandard: () -> Unit) {
    val faster = if (engine == Engine.English) openFaster() else null
    if (engine == Engine.Standard || faster != null) loadStandard()
}

/** The one speech model in Hox's process, shared by the keyboard and Home. It loads when a dictation
 * starts (the downloaded model, else the bundled one, or Labs › Faster English dictation's for English),
 * stays loaded between dictations and is freed after a memory-dependent keep time without one, or when Android asks for
 * memory. Nothing runs while it waits. Loading one model frees the other. */
internal object SpeechModel {
    const val KEEP_SHORT_MS = 120_000L
    const val KEEP_LONG_MS = 600_000L
    const val PLENTY_OF_MEMORY = 2_000_000_000L
    private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "Hox speech model").apply { isDaemon = true } }
    private var pending: ScheduledFuture<*>? = null
    /** Keep timers are generation-stamped: a timer a newer keep() or a dictation's end replaced does nothing when
     * it fires, so a timer that outlived the dictation it was armed for cannot free the model under it. */
    private val keepGeneration = AtomicLong(0L)
    /** Dictations recording or transcribing in this process, counted from MicCapture's published phases: the keep
     * timer never frees the model under one, and the keep time runs from the last one's end. Atomic so the main
     * thread never waits for a decode's monitor to count one; the start side additionally takes
     * [dictationStartLock], which never wraps a decode. */
    private val dictating = AtomicInteger(0)
    /** Decides the keep timer against a dictation start under one lock: [releaseIfIdle] decides and frees while
     * holding it, and [dictationStarted] counts while holding it, so a free never lands on a dictation the
     * timer did not see (a generation bump cannot help — a timer past its check is never re-asked). Never held
     * while decoding: a start waits at most for one model free, never for a decode. Who can wait on it: main
     * (a dictation start) and the model timer thread (the decision and release), each only for the other
     * side's count or one free. Lock order: the SpeechModel monitor, then this — never the reverse. */
    private val dictationStartLock = Any()
    private var handle = 0L
    /** The loaded model: the downloaded file's path, "" for the bundled one, null for none. */
    private var loaded: String? = null
    /** Faster English dictation's session, while it is the model loaded. */
    private var english = 0L
    /** A custom cohere_v2 model's session and file, while it is the model loaded. */
    private var custom = 0L
    private var customLoaded: String? = null
    /** Whether a faster-English native library has been loaded in this process: until then nothing touches [Parakeet]. */
    @Volatile internal var englishUsed = false
    /** Whether the current or most recent faster-English/custom model load repacked weights; null when no load has said yet. */
    @Volatile internal var englishRepacking: Boolean? = null
    /** Android's available memory below which an English dictation keeps today's model, when that is the one loaded,
     * rather than load another: loading is what gets the keyboard's process killed. */
    private const val SHORT_OF_MEMORY = 300_000_000L

    /** Debug builds only: core ratings that stand in for the kernel's, so an emulator (which rates none) can take the
     * pinned branch once. MainActivity sets it from `--es cpu_capacity 300,300,1024,1024` before anything reads them. */
    @Volatile var capacityOverride: List<Int?>? = null

    /** Debug builds only: cpufreq maximums in kHz that stand in for the kernel's. MainActivity sets them from
     * `--es cpu_max_freq 1500000,1500000,2400000,2400000` before anything reads them. */
    @Volatile var maxFrequencyOverride: List<Long?>? = null

    /** The kernel's cpu_capacity for each core, or null for one it doesn't rate (an emulator's). */
    private val capacities: List<Int?> by lazy {
        capacityOverride?.takeIf { BuildConfig.DEBUG } ?: (0 until Runtime.getRuntime().availableProcessors()).map {
            runCatching { File("/sys/devices/system/cpu/cpu$it/cpu_capacity").readText().trim().toInt() }.getOrNull()
        }
    }

    /** cpufreq's cpuinfo_max_freq for each core in kHz, or null for one Hox can't read. */
    private val maxFrequencies: List<Long?> by lazy {
        maxFrequencyOverride?.takeIf { BuildConfig.DEBUG } ?: (0 until Runtime.getRuntime().availableProcessors()).map {
            runCatching { File("/sys/devices/system/cpu/cpu$it/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
        }
    }

    /** One thread per fast core, at most eight: the work is split evenly, so a slower core holds up the rest. A core
     * is fast only when it reaches 75% of the strongest core in every complete measure Hox has: cpu_capacity when the
     * kernel rates every core, and cpuinfo_max_freq when it is readable for every core. With only one complete measure
     * that measure decides; with neither, every core counts as before. */
    internal val threads: Int by lazy { automaticThreads(capacities, maxFrequencies) }

    /** The cores [threads] counts, for the pool the model keeps ([open]): 0 when every core counts or none can be named. */
    internal val poolMask: Long by lazy { fastCoreMask(capacities, maxFrequencies) }

    /** Where dictation's threads are kept, for Labs › Diagnostics: the loaded model's pool (-1 for none, 0 for any core,
     * else a bit per core), or, before a model loads, where its pool would be (the same check, the kernel asked). */
    @Synchronized fun dictationCores(): Long =
        (if (handle != 0L) Whisper.poolCores(handle) else -1L).takeIf { it >= 0 } ?: Whisper.usableCores(poolMask, threads)

    /** The debug ratings standing in for the kernel's, or null (always null outside debug builds). */
    val debugRatings: List<Int?>? get() = capacityOverride?.takeIf { BuildConfig.DEBUG }

    /** The debug cpufreq maximums standing in for the kernel's in kHz, or null (always null outside debug builds). */
    val debugMaxFrequencies: List<Long?>? get() = maxFrequencyOverride?.takeIf { BuildConfig.DEBUG }

    /** Dictation's worker count: a manual setting when present, else Auto's fast-core count. Pools are remade when it
     * changes, and the native pool call already replaces one of another size. */
    internal fun threadsFor(app: Context) = SpeechPreferences(app).cpuThreads.takeIf { it > 0 } ?: threads

    private fun ensurePool(app: Context) { if (handle != 0L) Whisper.threadPool(handle, threadsFor(app), poolMask) }

    /** Models opened since the process started (today's or the faster one), so a caller can tell whether a load read one. */
    private var opened = 0L

    /** Whether the selected imported model is the session already open, so a speculative piece never pays a load. */
    @Synchronized fun customReady(app: Context, moxOn: Boolean? = null): Boolean {
        val imported = CustomModels.selected(app, moxOn) ?: return false
        return custom != 0L && customLoaded == imported.file(app).absolutePath
    }

    @Synchronized fun prepare(app: Context, engine: Engine, moxOn: Boolean? = null): Boolean {
        val before = opened
        prepareModels(engine,
            openFaster = { if (CustomModels.selected(app, moxOn) != null) openCustom(app, moxOn) else openEnglish(app) },
            loadStandard = { load(app); ensurePool(app) })
        keep(app)
        return opened != before
    }

    /** A dictation decode's times for Labs › Diagnostics: its start and end (System.nanoTime), the process's processor
     * time over it (-1: unreadable), whisper.cpp's timings when today's model ran, copied before the speed test can
     * replace them, whether it loaded a model itself, the model that wrote the text, the threads it ran on and the language
     * the dictation was written in. Only [decode] writes it; the speed test's [measure] never does. */
    class Spent(val job: Long, val startedAt: Long, val endedAt: Long, val cpuMs: Long, val timings: LongArray?, val loaded: Boolean,
                val ran: RanOn = RanOn.Standard, val threads: Int = 0, val choice: LanguageChoice? = null)
    @Volatile private var spent: Spent? = null
    fun spent(job: Long) = spent?.takeIf { it.job == job }
    private fun cpuMs() = runCatching { android.os.Process.getElapsedCpuTime() }.getOrDefault(-1L)
    /** When this decode's first model call began (System.nanoTime, 0: none yet) and the processor time then; a load
     * before it isn't counted, as before. [whisperRan]: today's model decoded, so whisper.cpp's timings are this one's. */
    private var decodeAt = 0L
    private var decodeCpu = -1L
    private var whisperRan = false
    /** transcribe.cpp's mel/encode/decode microseconds of the custom decode in progress, parsed from its JNI control line. */
    private var customTimings: LongArray? = null
    private fun decodeStarts() { if (decodeAt == 0L) { decodeAt = System.nanoTime(); decodeCpu = cpuMs() } }

    /** The decodes stopped by [abort]: their empty results say nothing about the model. More than one can be
     * named before the first one reaches its next check, so one slot would forget the first. An entry is erased when
     * its decode ends ([decode], [decodePiece]); job numbers are never reused in this process, so the cap in [abort]
     * only bounds the entries of decodes that never ran, and a stale entry could never abort a future decode. */
    private val abandoned = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    private const val ABANDONED_CAP = 64
    /** Never throws: ✕ calls [abort] on the main thread, and a native library that failed to load leaves its class
     * erroneous, so every touch of it throws LinkageError. [abandoned] still records the abort. */
    private val standardDecodes = StandardDecodes(abandoned, ABANDONED_CAP) { job ->
        try { Whisper.abort(job) } catch (_: LinkageError) {}
    }

    @Synchronized fun decode(app: Context, pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Decoded {
        try {
            val before = opened
            decodeAt = 0L; decodeCpu = -1L; whisperRan = false; customTimings = null
            val usesCustom = CustomModels.selected(app, options.mox) != null
            val decoded = transcribe(if (usesCustom) Engine.English else engineFor(options), pcm, count, { job in abandoned },
                english = { audio, n ->
                    if (usesCustom) openCustom(app, options.mox) ?: decodeCustom(app, audio, n, options, job)
                    else openEnglish(app) ?: decodeEnglish(app, audio, n, options.recognitionHints, job)
                },
                standard = { audio, n -> decodeStandard(app, audio, n, options.languages.joinToString(",") { it.code }, options.translate,
                    whisperPrompt(options.recognitionHints), job) },
                ran = if (usesCustom) RanOn.Custom else RanOn.Faster,
                failed = if (usesCustom) RanOn.CustomFailed else RanOn.FasterFailed)
            val ended = System.nanoTime()
            val started = if (decodeAt != 0L) decodeAt else ended
            val processor = cpuMs().let { if (it < 0 || decodeCpu < 0) -1L else it - decodeCpu }
            val choice = decoded.choice ?: languageChoice(options.candidates)
            val native = if (whisperRan) runCatching { Whisper.timings() }.getOrNull() else customTimings
            spent = Spent(job, started, ended, processor, native,
                opened != before, decoded.ran, threadsFor(app), choice)
            keep(app)
            return decoded.copy(choice = choice)
        } finally {
            // This job's decode has ended, so its abort entry has done its work.
            abandoned -= job
        }
    }

    /** One piece of a dictation still recording, or its end, with the imported model. No other model is tried: null sends
     * the whole recording to [decode], which does that once. */
    @Synchronized fun decodePiece(app: Context, pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard? {
        try {
            if (CustomModels.selected(app, options.mox) == null || job in abandoned) return null
            val before = opened
            decodeAt = 0L; decodeCpu = -1L; whisperRan = false; customTimings = null
            if (openCustom(app, options.mox) != null) return null
            val result = decodeCustom(app, pcm, count, options, job)
            val ended = System.nanoTime()
            val processor = cpuMs().let { if (it < 0 || decodeCpu < 0) -1L else it - decodeCpu }
            keep(app)
            if (result !is EnglishResult.Text) return null
            val choice = result.choice ?: languageChoice(options.candidates)
            spent = Spent(job, decodeAt, ended, processor, customTimings, opened != before, RanOn.Custom, threadsFor(app), choice)
            return Heard(result.text, null, choice?.language, result.logProb)
        } finally {
            abandoned -= job
        }
    }

    /** What Labs › Automatic listens for the language chose this decode, read from hexspeech.cpp: null with the lab off
     * (no [candidates]), or when today's model didn't run or chose nothing (it failed first); one candidate is no choice. */
    private fun languageChoice(candidates: List<DictationLanguage>): LanguageChoice? {
        if (candidates.size <= 1) return candidates.firstOrNull()?.let { LanguageChoice(candidates, 0, null) }
        val made = if (whisperRan) runCatching { Whisper.language() }.getOrNull() else null
        val chosen = made?.takeIf { it.size >= 2 + candidates.size }?.get(0)?.toInt() ?: return null
        if (chosen !in candidates.indices) return null
        return LanguageChoice(candidates, chosen, candidates.indices.map { made[2 + it] / 1e6 }, made[1])
    }

    private fun decodeEnglish(app: Context, pcm: ShortArray, count: Int, vocabulary: List<String>, job: Long): EnglishResult {
        decodeStarts()
        return Parakeet.decode(english, pcm, count, vocabulary.takeIf { it.isNotEmpty() }?.toTypedArray(), null, job)
            ?.decodeToString()?.let { decoded ->
                // A formatting step never costs a dictation: if it fails, the model's text goes out as it came.
                try {
                    SentenceEnds.restore(decoded, pcm, count) { word -> lowercaseEnglish(app, word) }
                } catch (e: Exception) {
                    Log.w("HoxSpeech", "sentence ends skipped: ${e.javaClass.simpleName}")
                    HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "sentence_end_repair_failed", e)
                    decoded.substringBefore('\n')
                }
            }?.let { text ->
                try {
                    SpokenNumbers.digits(text, vocabulary)
                } catch (e: Exception) {
                    Log.w("HoxSpeech", "numbers as digits skipped: ${e.javaClass.simpleName}")
                    HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "spoken_number_repair_failed", e)
                    text
                }
            }?.trim()
            ?.let(EnglishResult::Text) ?: EnglishResult.Failed
    }

    /** English's typing model, shared with the keyboard when both run in the same process, for [SentenceEnds]. */
    private fun lowercaseEnglish(app: Context, word: String): Boolean {
        val model = TypingModel.sharedAsset(app.assets, "en", app.noBackupFilesDir)
        SpeechWordFrequencies.loaded("en", model)
        return model.index(word) >= 0 && (model.capitals?.percent(word) ?: -1) < 0 && model.spellings?.of(word) == null
    }

    /** The written-language candidates of a custom cohere_v2 decode. Automatic adds English and French because its
     * no-language pass can write them even when the phone's own list does not; a hand-picked language stays alone. */
    internal fun customWrittenLanguages(languages: List<DictationLanguage>, automatic: Boolean): List<DictationLanguage> =
        if (!automatic) languages.take(1) else (languages + DictationLanguage.English + DictationLanguage.French).distinct()

    internal class CustomLanguageSelection(val languages: List<DictationLanguage>, val argument: String?,
                                           val passes: List<String> = argument?.split(',') ?: emptyList())

    /** Choose the engine argument and the written-language candidates. Automatic containing only English and French
     * decodes one English pass against no language; Automatic containing any other language, and a language the model
     * does not list, falls back to no language. Hox spells Norwegian "no" while a model may list Bokmål "nb" or
     * Nynorsk "nn"; use the spelling the model lists. */
    internal fun customLanguageSelection(languages: List<DictationLanguage>, supported: List<String>, automatic: Boolean): CustomLanguageSelection {
        val mapped = languages.distinct().mapNotNull { language ->
            val code = supported.firstOrNull { it == language.code } ?: norwegianLanguage(language.code, supported)
            code?.let { language to it }
        }
        val argument = if (automatic) {
            if (languages.all { it == DictationLanguage.English || it == DictationLanguage.French })
                mapped.firstOrNull { it.first == DictationLanguage.English }?.second?.plus(",auto") else null
        } else mapped.firstOrNull()?.second?.plus(",auto")
        return CustomLanguageSelection(if (automatic) mapped.map { it.first } else languages.take(1), argument)
    }

    private fun norwegianLanguage(code: String, supported: List<String>): String? =
        if (code in setOf("no", "nb", "nn")) listOf("no", "nb", "nn").firstOrNull { it in supported } else null

    /** Parse the custom engine's optional final language-pick line. The first line stays the transcript and the
     * timestamp lines keep their start/end/word shape; this control line is ignored by SentenceEnds. Scores are mean
     * log-probabilities in [CustomLanguageSelection.passes] order and the winner decides only which text was decoded;
     * the written language handed on comes from that text, since the winning prompt is not a language detector. */
    internal fun customLanguagePick(decoded: String, selection: CustomLanguageSelection): LanguageChoice? {
        val languages = selection.languages
        if (languages.isEmpty()) return null
        val chosen = languages.indexOf(writtenLanguage(decoded.substringBefore('\n'), languages))
        if (chosen !in languages.indices) return null
        val writtenOnly = LanguageChoice(languages, chosen, null,
            scores = emptyList(), engineChosen = -1, enginePasses = emptyList())
        val passes = selection.passes
        val line = decoded.lineSequence().lastOrNull { it.startsWith("\u001flang\t") } ?: return writtenOnly
        val parts = line.split('\t')
        if (passes.isEmpty() || parts.size < 3 + passes.size) return writtenOnly
        val engineChosen = parts[1].toIntOrNull() ?: return writtenOnly
        if (engineChosen !in passes.indices) return writtenOnly
        val micros = parts[2].toLongOrNull() ?: return writtenOnly
        val scores = passes.indices.map { parts.getOrNull(3 + it)?.toDoubleOrNull() ?: return writtenOnly }
        return LanguageChoice(languages, chosen, null, micros, scores, engineChosen, passes)
    }

    /** transcribe.cpp's final timing control line as whisper.cpp-shaped microseconds: mel in slot 0, encode in 1,
     * decode in 2. It carries durations only, never text. */
    internal fun customEngineTimings(decoded: String): LongArray? {
        val line = decoded.lineSequence().lastOrNull { it.startsWith("\u001ftime\t") } ?: return null
        val parts = line.split('\t')
        if (parts.size != 4) return null
        return longArrayOf(parts[1].toLongOrNull() ?: return null, parts[2].toLongOrNull() ?: return null,
            parts[3].toLongOrNull() ?: return null, 0, 0, 0, 0)
    }

    /** The custom engine's doubt-rule control line: the raw-softmax log-probability of the end-of-text
     * token at the first decode step, the lowest over the run's pieces. Null when the line is absent or
     * malformed (another model family, an engine built without it). Numbers only, never text. */
    internal fun customGreedyLogProb(decoded: String): Double? {
        val line = decoded.lineSequence().lastOrNull { it.startsWith("\u001flp\t") } ?: return null
        val parts = line.split('\t')
        if (parts.size != 2) return null
        return parts[1].toDoubleOrNull()
    }

    /** A custom cohere_v2 decode. Unlike the English-only Parakeet path, its already formatted multilingual text is
     * not sent through English sentence-end and number repair. [options]' vocabulary is Custom vocabulary's terms and
     * learned words with a capital, not every learned word: a long list of words that were not said costs accuracy here. */
    private fun decodeCustom(app: Context, pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): EnglishResult {
        decodeStarts()
        val supported = runCatching { Parakeet.languages(custom)?.toList() }.getOrNull().orEmpty()
        val requested = customWrittenLanguages(options.languages, options.automatic)
        val selection = customLanguageSelection(requested, supported, options.automatic)
        // Quiet speech (whispers, a phone held away) raised to a normal level first: see SpeechLevel.
        val heard = SpeechLevel.levelled(pcm, count)
        val decoded = Parakeet.decode(custom, heard, minOf(count, heard.size),
            options.vocabulary.take(100).takeIf { it.isNotEmpty() }?.toTypedArray(), selection.argument, job)
            ?.decodeToString()
        customTimings = decoded?.let(::customEngineTimings)
        val text = decoded?.substringBefore('\n')?.trim()
        return text?.takeIf { it.isNotEmpty() }
            ?.let {
                EnglishResult.Text(it, decoded?.let { bytes -> customLanguagePick(bytes, selection) },
                    decoded?.let(::customGreedyLogProb))
            } ?: EnglishResult.Failed
    }

    private fun decodeStandard(app: Context, pcm: ShortArray, count: Int, language: String, translate: Boolean, prompt: String?, job: Long): String? {
        val small = load(app)
        ensurePool(app)
        decodeStarts()
        // whisper.cpp's timings belong to this decode only once one ran; with no model they are an earlier one's.
        if (handle != 0L) whisperRan = true
        var bytes = if (handle != 0L) standardDecodes.run(job) {
            Whisper.decode(handle, small, pcm, count, threadsFor(app), language, translate, prompt, job)
        } else null
        // A failed decode of verified weights is usually a shortage of memory, not bad bytes: keep the download for
        // the next dictation, and let the bundled model run this one. Only a checksum that no longer matches removes it.
        if (bytes == null && small && job !in abandoned) {
            unload()
            ModelStore.small.removeIfChecksumFailed(app.noBackupFilesDir, app)
            if (open(app, null)) {
                whisperRan = true
                bytes = standardDecodes.run(job) {
                    Whisper.decode(handle, false, pcm, count, threadsFor(app), language, translate, prompt, job)
                }
            }
        }
        if (bytes == null && job !in abandoned) HexProblems.record(app, ProblemArea.Dictation, ProblemLevel.Error,
            "standard_decode_failed small=$small")
        return bytes?.decodeToString()?.trim()
    }

    /** Labs › Diagnostics' speed test: decodes [pcm] as English on [threads] threads, as a dictation does, the model
     * already loaded, and returns the text and whisper.cpp's timings, or null when it failed. [pool] threads are kept
     * ready with the model for this decode, on the cores [mask] names (0: any core), or none (0 threads: new ones for
     * every graph, ggml's default). Each run makes its own pool on the calling thread (the test's), so its workers take
     * that thread's name, which is how the core sampler finds them, and frees it afterwards: no worker the test made,
     * pinned or not, outlives the run, and dictation makes its own pool again on its own thread when it next starts. */
    @Synchronized fun measure(app: Context, pcm: ShortArray, threads: Int, pool: Int, mask: Long, job: Long): Measured? {
        val small = load(app)
        if (handle == 0L) return null
        try {
            Whisper.threadPool(handle, 0, 0)
            if (pool > 0 && !Whisper.threadPool(handle, pool, mask)) return null
            val cpu = android.os.Process.getElapsedCpuTime()
            val started = System.nanoTime()
            val bytes = Whisper.decode(handle, small, pcm, pcm.size, threads, "en", false, null, job)
            val wall = (System.nanoTime() - started) / 1_000_000
            val processor = android.os.Process.getElapsedCpuTime() - cpu
            val timings = Whisper.timings()
            keep(app)
            return if (bytes == null || timings == null) null
                else Measured(small, wall, processor, timings, bytes.decodeToString().trim())
        } finally {
            // This run's pool goes, whatever the decode did: its workers exit (they were pinned on a fast-cores run), and the
            // thread that measured had its own affinity put back by decode. Dictation's next start makes its pool again.
            Whisper.threadPool(handle, 0, 0)
        }
    }
    /** Labs › Diagnostics' speed test with Faster English dictation's model, as an English dictation with that switch on
     * runs it (its own thread count, SentenceEnds included); null when that model isn't downloaded or failed. Opening it
     * frees today's model, as a dictation would; the timing starts once it is open. */
    @Synchronized fun measureEnglish(app: Context, pcm: ShortArray, job: Long): Measured? {
        if (ModelStore.english.installed(app) == null || openEnglish(app) != null) return null
        val cpu = android.os.Process.getElapsedCpuTime()
        val started = System.nanoTime()
        val result = decodeEnglish(app, pcm, pcm.size, emptyList(), job)
        val wall = (System.nanoTime() - started) / 1_000_000
        val processor = android.os.Process.getElapsedCpuTime() - cpu
        keep(app)
        return (result as? EnglishResult.Text)?.let { Measured(true, wall, processor, LongArray(0), it.text) }
    }
    /** [wallMs] and [cpuMs] (the whole process's processor time) cover the decode alone. */
    class Measured(val downloaded: Boolean, val wallMs: Long, val cpuMs: Long, val timings: LongArray, val text: String)

    /** Ends [job]'s decode at whisper.cpp's next check (after an encoder pass or a token). Not under the lock,
     * which that decode holds. */
    fun abort(job: Long) {
        standardDecodes.abort(job)
        // Never throws, as above.
        if (englishUsed) try { if (Parakeet.nativeLoaded) Parakeet.abort(job) } catch (_: LinkageError) {}
    }

    /** Frees the model off the caller's thread (it may wait for a dictation in progress). [done] runs on that
     * same model thread after the release, so it can safely do work that must not race a load. */
    fun releaseSoon(done: (() -> Unit)? = null) {
        timer.execute {
            // Keep the model lock through [done]: a caller using it to unlink a custom file must not race the
            // next load, which can begin the instant release() returns. The callback is small and synchronous.
            synchronized(this) {
                release()
                done?.invoke()
            }
        }
    }

    /** Frees the model now, or once the dictations in progress have ended: Mox switched off counts from the next. */
    fun releaseWhenIdle() {
        synchronized(dictationStartLock) { if (dictating.get() > 0) releaseAfterDictation = true else releaseSoon() }
    }
    @Volatile private var releaseAfterDictation = false

    @Synchronized private fun release() {
        pending?.cancel(false); pending = null
        if (BuildConfig.DEBUG && (handle != 0L || english != 0L || custom != 0L)) Log.d("HoxModel", "speech model released")
        unload(); freeEnglish(); freeCustom()
    }

    /** Returns whether the downloaded model is the one loaded. */
    private fun load(app: Context): Boolean {
        val installed = ModelStore.small.installed(app)?.absolutePath
        if (handle != 0L && loaded == (installed ?: "")) return installed != null
        unload(); freeEnglish(); freeCustom()
        val path = ModelStore.small.verified(app)?.absolutePath
        if (path != null) {
            if (open(app, path)) return true
            // A load that failed after its checksum matched (memory, say) keeps the file; only a check that now fails removes it.
            ModelStore.small.removeIfChecksumFailed(app.noBackupFilesDir, app)
        }
        open(app, null)
        return false
    }

    private fun open(app: Context, path: String?): Boolean {
        handle = Whisper.load(app.assets, path)
        if (BuildConfig.DEBUG) Log.d("HoxModel", "speech model load standard=$path ok=${handle != 0L}")
        opened++
        loaded = if (handle != 0L) path ?: "" else null
        // One pool, reused by every decode: ggml otherwise starts and joins one for every graph, each encoder pass and
        // each decoded token, and those short-lived threads land on slow cores.
        if (handle != 0L) Whisper.threadPool(handle, threadsFor(app), poolMask)
        else HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Error,
            "standard_model_load_failed downloaded=${path != null}")
        return handle != 0L
    }

    private fun unload() { if (handle != 0L) Whisper.free(handle); handle = 0L; loaded = null }

    private val oldProcessorLogged = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun oldProcessor(app: Context, event: String): EnglishResult.Unavailable {
        if (oldProcessorLogged.compareAndSet(false, true)) {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, event)
        }
        return EnglishResult.Unavailable(Unready.OldProcessor)
    }

    /** Opens Faster English dictation's model, freeing today's; null when it is ready, else why it can't run. Its file is
     * hashed once per process ([ModelStore.verified]): one that is missing or fails goes unused, silently. */
    private fun openEnglish(app: Context): EnglishResult.Unavailable? {
        if (english != 0L) return null
        if (!parakeetSupported()) return oldProcessor(app, "english_processor_unsupported")
        val file = ModelStore.english.verified(app) ?: run {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "english_model_missing_or_unverified")
            return EnglishResult.Unavailable(Unready.NoFile)
        }
        if (shortOfMemory(app)) {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "english_model_low_memory")
            return EnglishResult.Unavailable(Unready.LowMemory)
        }
        unload(); freeCustom()
        englishUsed = true
        val loadedSession = try {
            Parakeet.load(file.absolutePath, threadsFor(app), poolMask)
        } catch (e: LinkageError) {
            // The first touch throws UnsatisfiedLinkError, every later one NoClassDefFoundError once the class
            // failed to initialize: both mean this model cannot run, so fall back rather than propagate.
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Error, "english_model_load_link_failed", e)
            return EnglishResult.Unavailable(Unready.LoadFailed)
        }
        opened++
        if (loadedSession == 0L) {
            val low = Parakeet.outOfMemory()
            HexProblems.record(app, ProblemArea.SpeechModel, if (low) ProblemLevel.Warn else ProblemLevel.Error,
                if (low) "english_model_low_memory" else "english_model_load_failed")
            return EnglishResult.Unavailable(if (low) Unready.LowMemory else Unready.LoadFailed)
        }
        english = loadedSession
        englishRepacking = Parakeet.repackCount(loadedSession) > 0
        return null
    }

    /** Opens the chosen custom cohere_v2 model, freeing every other model; null when it is ready, else why it can't run. */
    private fun openCustom(app: Context, moxOn: Boolean?): EnglishResult.Unavailable? {
        val imported = CustomModels.selected(app, moxOn) ?: return EnglishResult.Unavailable(Unready.NoFile)
        if (!parakeetSupported()) return oldProcessor(app, "custom_processor_unsupported")
        val file = imported.file(app)
        if (!file.isFile || file.length() != imported.size) {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "custom_model_missing_or_changed")
            return EnglishResult.Unavailable(Unready.NoFile)
        }
        if (custom != 0L && customLoaded == file.absolutePath) return null
        if (shortOfMemory(app)) {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn, "custom_model_low_memory")
            return EnglishResult.Unavailable(Unready.LowMemory)
        }
        unload(); freeEnglish(); freeCustom()
        englishUsed = true
        val loadedSession = try {
            Parakeet.load(file.absolutePath, threadsFor(app), poolMask)
        } catch (e: LinkageError) {
            HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Error, "custom_model_load_link_failed", e)
            return EnglishResult.Unavailable(Unready.LoadFailed)
        }
        opened++
        if (loadedSession == 0L) {
            val low = Parakeet.outOfMemory()
            HexProblems.record(app, ProblemArea.SpeechModel, if (low) ProblemLevel.Warn else ProblemLevel.Error,
                if (low) "custom_model_low_memory" else "custom_model_load_failed")
            return EnglishResult.Unavailable(if (low) Unready.LowMemory else Unready.LoadFailed)
        }
        custom = loadedSession
        customLoaded = file.absolutePath
        ModelCleanupStore(app).markLoaded(imported.id)
        if (BuildConfig.DEBUG) Log.d("HoxModel", "speech model load imported ok=true")
        englishRepacking = Parakeet.repackCount(loadedSession) > 0
        return null
    }

    /** One trial load and decode of a downloaded custom model before it may replace the current one.
     * The shared owner serializes this with dictation, and only one copy is ever mapped. The previously active
     * model is not kept resident during the trial; it loads again on the next dictation exactly as after a memory trim. */
    internal class Trial(val text: String?, val wallMs: Long, val lowMemory: Boolean, val oldProcessor: Boolean = false)

    @Synchronized fun tryCustomFile(app: Context, file: File, pcm: ShortArray): Trial {
        if (!parakeetSupported()) {
            oldProcessor(app, "custom_processor_unsupported")
            return Trial(null, 0, false, oldProcessor = true)
        }
        pending?.cancel(false)
        unload(); freeEnglish(); freeCustom()
        englishUsed = true
        val session = try {
            Parakeet.load(file.absolutePath, threadsFor(app), poolMask)
        } catch (_: LinkageError) {
            return Trial(null, 0, false)
        }
        if (session == 0L) return Trial(null, 0, Parakeet.outOfMemory())
        val started = System.nanoTime()
        val decoded = try {
            Parakeet.decode(session, pcm, pcm.size, null, null, -9_000_000L)
        } finally {
            Parakeet.free(session)
        }
        val wall = (System.nanoTime() - started) / 1_000_000
        val text = decoded?.decodeToString()?.substringBefore('\n')?.trim()
        return Trial(text, wall, false)
    }

    private fun freeCustom() {
        if (custom != 0L) Parakeet.free(custom)
        custom = 0L; customLoaded = null
    }

    private fun freeEnglish() { if (english != 0L) Parakeet.free(english); english = 0L }

    private fun shortOfMemory(app: Context): Boolean {
        // Debug builds only: "adb shell setprop log.tag.HoxLowMemory DEBUG" acts out a shortage, to see the fallback.
        if (BuildConfig.DEBUG && Log.isLoggable("HoxLowMemory", Log.DEBUG)) return true
        val info = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return false
        return info.lowMemory || info.availMem < SHORT_OF_MEMORY
    }

    @Synchronized private fun keep(app: Context) {
        pending?.cancel(false)
        val info = ActivityManager.MemoryInfo()
        val available = runCatching {
            app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        }.let { if (it.isSuccess) info.availMem else 0L }
        val mine = keepGeneration.incrementAndGet()
        pending = timer.schedule({ releaseIfIdle(mine) }, keepMsFor(available), TimeUnit.MILLISECONDS)
    }

    /** The keep timer's task: frees the model only when it is still the newest keep timer and no dictation is
     * running. A timer that a dictation outlived, or that a newer keep() replaced, does nothing — the
     * dictation's end arms a fresh keep time from then. The decision and the free run under
     * [dictationStartLock], so a start either lands before the decision (and the timer defers) or after the
     * free (and loads the model itself) — never inside it. */
    @Synchronized private fun releaseIfIdle(mine: Long) {
        synchronized(dictationStartLock) {
            when (keepTimerDecision(mine, keepGeneration.get(), dictating.get())) {
                KeepTimerDecision.Replaced -> return
                KeepTimerDecision.Dictating -> { pending = null; return }
                KeepTimerDecision.Free -> Unit
            }
            pending = null
            release()
        }
    }

    /** A dictation started (a MicCapture published a non-idle phase): the keep timer waits for it. Takes
     * [dictationStartLock] briefly, so the main thread waits at most for one model free — never for a decode,
     * whose monitor this lock never touches. */
    fun dictationStarted() {
        synchronized(dictationStartLock) { dictating.incrementAndGet() }
    }

    /** A dictation ended (inserted or discarded): when none is left in the process, the keep time runs from
     * now. The generation bump happens here, under no lock, so a keep timer already firing cannot free the
     * model in the same instant; the memory read and the new timer run on the model's own thread. */
    fun dictationEnded(app: Context) {
        val left = dictating.updateAndGet { if (it > 0) it - 1 else 0 }
        if (left != 0) return
        keepGeneration.incrementAndGet()
        if (releaseAfterDictation) {
            releaseAfterDictation = false
            releaseSoon()
        } else timer.execute { runCatching { keep(app) } }
    }

    /** The dictations in progress, for tests. */
    internal val dictatingCount: Int get() = dictating.get()

    /** Test hook: forgets every counted dictation. */
    internal fun resetDictatingForTest() {
        dictating.set(0)
        keepGeneration.incrementAndGet()
    }
}

/** The indexes of the cores fast enough for dictation. [capacities] has one entry per core, null when unrated, and
 * [maxFrequencies] is in the same core order. A measure applies only when it is complete for every core: cpu_capacity
 * when the kernel rates them all, and cpuinfo_max_freq when every one is readable. With both complete, a core must
 * reach 75% of each strongest value; with only one, that one decides; with neither, every core counts, as placement
 * did before either measure was used. [maxFrequencies] may use any one unit (cpufreq reports kHz), since only its
 * ratios matter. */
internal fun fastCoreIndexes(capacities: List<Int?>, maxFrequencies: List<Long?>): List<Int> {
    val count = capacities.size
    val ratedCapacities = if (capacities.all { it != null }) capacities.map { it!! } else null
    val capacityTop = ratedCapacities?.maxOrNull()?.takeIf { it > 0 }
    val readFrequencies = if (maxFrequencies.size == count && maxFrequencies.all { it != null }) maxFrequencies.map { it!! } else null
    val frequencyTop = readFrequencies?.maxOrNull()?.takeIf { it > 0 }
    if (capacityTop == null && frequencyTop == null) return (0 until count).toList()
    return (0 until count).filter { core ->
        val capacityFast = capacityTop == null ||
            ratedCapacities?.get(core)?.let { it.toLong() * 4 >= capacityTop.toLong() * 3 } == true
        val frequencyFast = frequencyTop == null ||
            readFrequencies?.get(core)?.let { it * 4 >= frequencyTop * 3 } == true
        capacityFast && frequencyFast
    }
}

/** The fast-core count [fastCoreIndexes] reaches. */
internal fun fastCoreCount(capacities: List<Int?>, maxFrequencies: List<Long?>) = fastCoreIndexes(capacities, maxFrequencies).size

/** Auto's worker count: one per fast core, clamped to the one-to-eight range the native decoders accept. */
internal fun automaticThreads(capacities: List<Int?>, maxFrequencies: List<Long?>) =
    fastCoreCount(capacities, maxFrequencies).coerceIn(1, 8)

/** One bit per core [fastCoreIndexes] selects, the rule [SpeechModel.threads] counts: a decode then runs its workers,
 * and itself, on those cores instead of landing on slow ones. 0, no restriction, when every core counts as fast (an
 * 8 Elite: the rule can't tell them apart) or when cores past 63 would be needed. */
internal fun fastCoreMask(capacities: List<Int?>, maxFrequencies: List<Long?>): Long {
    if (capacities.isEmpty() || capacities.size > 64) return 0
    val fast = fastCoreIndexes(capacities, maxFrequencies)
    if (fast.size == capacities.size) return 0
    return fast.fold(0L) { mask, core -> mask or (1L shl core) }
}

/** How long the speech model stays loaded after a dictation: ten minutes when the phone plainly has room for it,
 * two minutes otherwise. Pure so the policy is testable. */
internal fun keepMsFor(availableBytes: Long) =
    if (availableBytes >= SpeechModel.PLENTY_OF_MEMORY) SpeechModel.KEEP_LONG_MS else SpeechModel.KEEP_SHORT_MS

/** What a firing keep timer does. [mine] is the generation the timer was armed with, [generation] the newest
 * one, [dictating] the dictations in progress: a replaced timer does nothing, one firing under a dictation
 * defers (that dictation's end arms a fresh keep time), and only the newest timer with nothing dictating frees.
 * Pure so the whole table is testable. */
internal enum class KeepTimerDecision { Free, Replaced, Dictating }

internal fun keepTimerDecision(mine: Long, generation: Long, dictating: Int): KeepTimerDecision = when {
    mine != generation -> KeepTimerDecision.Replaced
    dictating > 0 -> KeepTimerDecision.Dictating
    else -> KeepTimerDecision.Free
}

/** Whether a trim level should really cost the loaded model. Android 14+ sends UI_HIDDEN (20), numerically above
 * RUNNING_LOW (10), for every keyboard hide; that alone is not memory pressure. UI_HIDDEN releases only when Android
 * already says memory is low or under about a gigabyte is available. Background and the old RUNNING_LOW/CRITICAL
 * levels release as they always did. */
internal fun trimReleasesModel(level: Int, lowMemory: Boolean, availableBytes: Long): Boolean {
    if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        return lowMemory || availableBytes < 1_000_000_000L
    return level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
        level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
}

internal object Whisper {
    init { System.loadLibrary("hexspeech") }
    external fun load(assets: AssetManager, file: String?): Long
    external fun free(handle: Long)
    external fun decode(handle: Long, small: Boolean, pcm: ShortArray, count: Int, threads: Int,
                        language: String, translate: Boolean, prompt: String?, job: Long): ByteArray?
    external fun abort(job: Long)
    /** The last decode's timings, for Labs › Diagnostics (hexspeech.cpp says what each is). */
    external fun timings(): LongArray?
    /** What the last decode chose among the languages it was given (hexspeech.cpp says what each value is). */
    external fun language(): LongArray?
    /** Keeps [threads] worker threads ready with the model [handle] for its decodes, or none (0, ggml's default: new
     * threads for every graph), on the cores [fastCores] has a bit for (0: no restriction, and also what a mask leaves
     * fewer cores than [threads] of). The pool is freed with the model. */
    external fun threadPool(handle: Long, threads: Int, fastCores: Long): Boolean
    /** The file this library loaded from, for Labs › Diagnostics. */
    external fun library(): String?
    /** The cores of [fast] a pool of [threads] would be kept on from this thread: 0 (any core) when fewer than [threads]
     * are usable or the kernel refuses to pin to them. */
    external fun usableCores(fast: Long, threads: Int): Long
    /** The cores model [handle]'s pool is kept on: -1 for no pool, 0 for any core. */
    external fun poolCores(handle: Long): Long
    /** Silero speech intervals in [pcm], as start,end sample pairs. Null when the small bundled VAD cannot run. */
    external fun vadSegments(assets: AssetManager, pcm: ShortArray, count: Int): IntArray?
}
