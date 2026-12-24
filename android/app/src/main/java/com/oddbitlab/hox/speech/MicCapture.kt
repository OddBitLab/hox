package com.oddbitlab.hox.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

internal enum class SpeechPhase { Idle, Opening, Listening, Transcribing }

/** Active AudioRecord count across every MicCapture in this process, so key clicks stay silent while any
 * microphone recording is open (including during AudioRecord shutdown right after ✓). */
private val activeMicrophones = AtomicInteger()
internal fun isMicRecording(): Boolean = activeMicrophones.get() > 0

private const val LOG_TAG = "HoxSpeech"

/** Audio Whisper hears before the first voiced 40 ms block and after the last. A word's soft edges (an
 * initial "h" or "f", a final "s" or "t", a quiet speaker's last syllable) can sit under the voiced test
 * for a few hundred milliseconds. The 40 benchmark clips and 15 long ones kept the same text with
 * 0.3, 0.4 and 0.5 s after the speech; the longer end costs nothing measurable, so it gets 0.5 s.
 * The start needs more: on 20 real whispered phrases, the same phrases spoken normally, and 20 that start whispered
 * and go on aloud, 0.3 s before the first voiced block dropped soft first words ("On dose" heard as "La scie"), while
 * 1 s matched no trimming at all (word errors 27.7 -> 24.8 % whispered, 24.5 -> 22.7 % mixed, 17.2 -> 14.6 % normal),
 * at about 0.7 s of extra audio per dictation. */
internal const val SPEECH_LEAD_MS = 1000
internal const val SPEECH_TAIL_MS = 500

/** The part of a recording Whisper transcribes: from [SPEECH_LEAD_MS] before the speech ([first], -1 for none:
 * all of it) to [SPEECH_TAIL_MS] after it ([last], where it ends), within the [count] samples recorded ([SpeechEdges]).
 * Quiet around the speech only slows Whisper (3 s of speech in a 60 s recording took 8.5× as long) and
 * invites stray words ("you", a repeated sentence); pauses between words stay. */
internal fun speechSpan(first: Int, last: Int, count: Int, rate: Int = 16_000): IntRange =
    if (first < 0) 0 until count
    else maxOf(0, first - rate * SPEECH_LEAD_MS / 1000) until minOf(count, last + rate * SPEECH_TAIL_MS / 1000)

/** A whole-recording model input: [pcm]'s first [count] samples. [pcm] may be the recording buffer itself when the
 * trim kept all of it, so the decoder must receive [count], never [ShortArray.size]. */
internal class TrimmedSpeech(val pcm: ShortArray, val count: Int)

/** The exact input a whole-recording pass hands to the model for these speech edges: [speechSpan], zero-padded to
 * 1.1 s as it has always been. Speculation and the real pass both build their input here, so equality is in code.
 * With [reuseWhole], a trim keeping the whole recording returns [pcm] with [count] samples instead of copying;
 * callers needing a snapshot while recording goes on pass false. */
internal fun trimmedSpeechInput(pcm: ShortArray, first: Int, last: Int, count: Int, rate: Int = 16_000,
                                reuseWhole: Boolean = true): TrimmedSpeech {
    val span = speechSpan(first, last, count, rate)
    val kept = span.last + 1 - span.first
    val size = maxOf(kept, rate + rate / 10)
    if (reuseWhole && pcm.size >= count && span.first == 0 && kept == count && size == count) return TrimmedSpeech(pcm, count)
    val trimmed = ShortArray(size)
    pcm.copyInto(trimmed, 0, span.first, span.last + 1)
    return TrimmedSpeech(trimmed, size)
}

/** The exact array a whole-recording pass hands to the model for these speech edges, zero-padded as it has always
 * been. Returns [pcm] itself when the trim keeps the whole, exact-size buffer. */
internal fun trimmedSpeech(pcm: ShortArray, first: Int, last: Int, count: Int, rate: Int = 16_000): ShortArray {
    val input = trimmedSpeechInput(pcm, first, last, count, rate)
    return if (input.pcm.size == input.count) input.pcm else input.pcm.copyOf(input.count)
}

/** Voiced 40 ms blocks less than SPEECH_GAP_MS apart form a stretch, which is speech once it holds SPEECH_MIN_MS of
 * voice. A click, a knock or the tap on ✓ (one or two loud blocks) away from the speech never is, so it doesn't stretch
 * what Whisper hears; any word is longer. */
internal const val SPEECH_GAP_MS = 300
internal const val SPEECH_MIN_MS = 120

/** Where speech starts ([first], -1 for none yet) and ends ([last]) in a recording, fed its blocks in order. */
internal class SpeechEdges(private val rate: Int = 16_000) {
    var first = -1
        private set
    var last = 0
        private set
    private var start = -1
    private var end = 0
    private var voice = 0
    fun block(at: Int, n: Int, voiced: Boolean) {
        if (!voiced) return
        if (start < 0 || at - end > rate * SPEECH_GAP_MS / 1000) { start = at; voice = 0 }
        voice += n; end = at + n
        if (voice >= rate * SPEECH_MIN_MS / 1000) { if (first < 0) first = start; last = end }
    }
}

/** Labs › Dictation › Speech recognizer for apps: a recording nobody stops with ✓ ends by itself [quietMs] after
 * the speech ([SpeechEdges]) ends, or [waitMs] in when no speech came by then. */
internal class SpeechEnd(private val quietMs: Int, private val waitMs: Int, private val rate: Int = 16_000) {
    /** Whether a recording [count] samples long, its speech where [edges] puts it, has ended. */
    fun reached(edges: SpeechEdges, count: Int) =
        if (edges.first < 0) count >= rate.toLong() * waitMs / 1000
        else count - edges.last >= rate.toLong() * quietMs / 1000
}

/** A microphone's own noise never reads exactly 0, so this long a run of nothing but zero samples before any other
 * means the phone muted the capture (Samsung's Modes and Routines when Hox isn't allowed, Android's microphone access
 * switch): the recorder starts and reports recording, but every buffer is silence. After live audio, noise suppressors
 * and Bluetooth headsets can also send exact zeros during a pause, so a run this long only asks Android whether the
 * capture is silenced, then asks again every [SILENCED_RECHECK_MS] while the zeros go on. */
internal const val SILENCED_MS = 1000
internal const val SILENCED_RECHECK_MS = 500

/** Said instead of "No speech heard" when [Silenced] ends a dictation that never had any other sample. */
internal const val MIC_MUTED_NOTE = "The phone muted the microphone"

/** Said when a dictation is asked to start while another one still holds the microphone. */
internal const val DICTATION_BUSY_NOTE = "Another dictation is still running"

/** Said when recording reaches the chosen auto-stop time, or the memory safety ceiling with auto-stop off. */
internal const val RECORDING_LIMIT_NOTE = "Recording stopped at its limit"

/** Even with Auto-stop off, recording is bounded so one dictation cannot grow the process without limit.
 * Ten minutes at 16 kHz is about 19 MB of PCM, reserved in chunks as it fills; speech already cut at pauses is
 * decoded while recording. */
internal const val RECORDING_SAFETY_MINUTES = 10

/** The recording's hard sample ceiling in seconds: the person's auto-stop choice, or the safety ceiling when off. */
internal fun captureLimitSeconds(autoStop: DictationAutoStop) =
    if (autoStop == DictationAutoStop.Off) RECORDING_SAFETY_MINUTES * 60 else autoStop.minutes * 60

/** Tracks exact zero runs, fed recorded samples in order (leaving out the head Labs › Dictation sounds zeroes itself).
 * Returns true after [SILENCED_MS] of zeros in a row, then again every [SILENCED_RECHECK_MS] while they go on.
 * Before any other sample ([live] false), the phone muted the capture; after ([live] true), the caller checks
 * whether Android silenced it. */
internal class Silenced(private val rate: Int = 16_000) {
    private val muted = rate * SILENCED_MS / 1000
    private val recheck = rate * SILENCED_RECHECK_MS / 1000
    private var zeros = 0
    private var checkAt = muted
    /** Anything but exact zeros was read. */
    var live = false
        private set
    fun block(pcm: ShortArray, from: Int, to: Int): Boolean {
        for (i in from until to) {
            if (pcm[i].toInt() != 0) { live = true; zeros = 0; checkAt = muted }
            else zeros++
        }
        if (zeros < checkAt) return false
        checkAt = zeros + recheck
        return true
    }
}

/** Names a dictation's decode to whisper.cpp, in this process (Home and the keyboard share the model). */
private val jobs = AtomicLong()
private val noiseSuppressorLogged = AtomicBoolean()
private val vadProblemLogged = AtomicBoolean()
private val neuralDenoiserProblemLogged = AtomicBoolean()
/** Silero VAD warm-up: the first dictation of a process loads its model while recording, not after ✓. */
private val sharedVadWarmup = VadWarmup { message ->
    if (Log.isLoggable(LOG_TAG, Log.DEBUG)) Log.d(LOG_TAG, message)
}
/** 200 ms of silence: enough for [Whisper.vadSegments] to load the bundled Silero model, with no speech to find. */
private const val VAD_WARMUP_SAMPLES = 3_200

/** Why a dictation's audio is held for one more try. */
internal enum class Held { Failed, Discarded }

/** How long that audio stays, in memory only. */
internal const val HELD_AUDIO_MS = 8_000L
/** A recording discarded with ✕ can be taken back only when it is longer than this. */
private const val UNDO_DISCARD_SECONDS = 10

/** Where a dictation was made, for Labs › Diagnostics' last dictation. */
internal enum class DictationPlace { Keyboard, Home, QuickSettings, SpeechRequest, Recognizer }

/** The speech model when ✓ was tapped: loaded before the dictation, loaded while the person spoke, still loading
 * (ready [DictationTimes.modelReadyMs] after ✓), loaded by the decode itself after ✓, or not known. */
internal enum class ModelAtTick { Loaded, LoadedWhileSpeaking, Loading, LoadedAfter, Unknown }

/** [ModelAtTick] from the times (System.nanoTime) of ✓ ([tick]) and of the model's load ahead of the dictation
 * ([prepared], 0 when it never finished), whether that load read the model ([prepareLoaded]), and whether the
 * decode had to load it ([decodeLoaded]). */
internal fun modelAtTick(tick: Long, prepared: Long, prepareLoaded: Boolean, decodeLoaded: Boolean) = when {
    decodeLoaded -> ModelAtTick.LoadedAfter
    prepared == 0L -> ModelAtTick.Unknown
    prepareLoaded && tick != 0L && prepared > tick -> ModelAtTick.Loading
    prepareLoaded -> ModelAtTick.LoadedWhileSpeaking
    else -> ModelAtTick.Loaded
}

/** The last dictation that reached a speech model, for Labs › Diagnostics: durations only, never what was said or typed.
 * Times are ms after ✓ (after recording stopped when it stopped at the recording limit, [tick] false); [insertedMs] is null
 * when no text went in. [timings] are whisper.cpp's (Whisper.timings; null when today's model didn't run, since the
 * faster model gives no split), [cpuMs] the process's processor time during the decode (-1: unreadable), [ran] the
 * model that wrote the text, [threads] the threads it ran on (0: not known) and [choice] the language Labs › Automatic
 * listens for the language chose (null with the lab off). */
internal class DictationTimes(val place: DictationPlace, val recordedMs: Long, val keptMs: Long, val model: ModelAtTick,
                              val modelReadyMs: Long, val tick: Boolean, val stoppedMs: Long, val decodeStartedMs: Long,
                              val decodeEndedMs: Long, val insertedMs: Long?, val cpuMs: Long, val timings: LongArray?,
                              val ran: RanOn = RanOn.Standard, val threads: Int = 0, val choice: LanguageChoice? = null,
                              val pieces: PieceTimes? = null, val speculation: SpeculationTimes? = null)

/** What [LivePieces] did for a dictation: [count] pieces transcribed while the person spoke in [decodeMs], [tailMs] of
 * the recording left at ✓, and whether they were [used] or the whole recording was transcribed after all. */
internal class PieceTimes(val count: Int, val decodeMs: Long, val tailMs: Long, val used: Boolean)

/** What speculative decoding did for a dictation: which result was used, whether one was still running at ✓ and how
 * long that one then took, how many were thrown away, or why none was tried. Durations and counts only. */
internal class SpeculationTimes(val used: SpeculationKind?, val runningAtTick: Boolean, val waitedMs: Long,
                                val thrownAway: Int, val notTried: String?)

/** Held in memory only, so it goes when Hox's process ends; Home and the keyboard share the process. */
internal val lastDictation = MutableStateFlow<DictationTimes?>(null)

/** The one dictation in the whole process that holds the microphone: the keyboard, Home, the quick sheet and the speech
 * services each have their own [MicCapture]. Main thread only, so it needs no lock; [MicCapture]'s `active` keeps it. */
private var microphoneHolder: Any? = null

// The IME calls start/finish/cancel on the main thread. One worker records, another transcribes,
// so a dictation can start while the one before is still transcribing (as desktop Hox queues
// them); results are inserted in the order they were spoken. Every posted result belongs to its
// original ticket, including failures.
internal class MicCapture(
    /** Reads Labs › Dictation sounds at each start. */
    private val context: Context,
    private val recognizer: Recognizer,
    private val place: DictationPlace,
    private val update: (SpeechPhase, String?) -> Unit,
    private val meter: (Float) -> Unit,
    /** The text, what was heard, the options it was written with and the field number [start] was given. */
    private val insert: (String, String, SpeechOptions, Int) -> Unit,
    /** Speech began in a recording started with a [SpeechEnd] (Labs › Dictation › Speech recognizer for apps). */
    private val speaking: () -> Unit = {},
    /** Power facts for speculative decoding, read once by the recording thread. Tests seam the system here. */
    private val power: (Context) -> SpeculationPower = { readSpeculationPower(it) },
    /** The causal enhancer used when noise reduction is on. Tests substitute a deterministic stream. */
    private val denoiserFactory: () -> StreamingDenoiser? = { GtcrnDenoiser.createOrNull() },
    /** The once-per-process VAD warm-up and the call it runs; tests seam both. */
    private val vadWarmup: VadWarmup = sharedVadWarmup,
    private val vadWarm: () -> Unit = {
        Whisper.vadSegments(context.assets, ShortArray(VAD_WARMUP_SAMPLES), VAD_WARMUP_SAMPLES)
    },
    /** Allocates the recording's arrays; tests make it run out of memory to prove the recording keeps what it heard. */
    private val allocatePcm: (Int) -> ShortArray = { ShortArray(it) },
    /** Whether Android reports this recording silenced (API 29+). Tests seam the system here. */
    private val captureSilenced: (AudioRecord) -> Boolean = { it.activeRecordingConfiguration?.isClientSilenced == true },
    /** A dictation the doubt rule flags ([DoubtRule]): its text goes here instead of [insert], offered rather than
     * typed. Null callers (Home, the quick sheet, the speech service) keep today's behaviour. The text, what was
     * heard, the options and the field number, as [insert] gets them. */
    private val offer: ((String, String, SpeechOptions, Int) -> Unit)? = null,
    /** A dictation's audio is held for [resume] (why, and its field number), or is gone (null). Null callers hold
     * nothing. */
    private val held: ((Held?, Int) -> Unit)? = null,
) {
    private class Ticket(val options: SpeechOptions, val field: Int, val end: SpeechEnd?, val audio: Context?,
                         val noiseReduction: Boolean) {
        val job = jobs.incrementAndGet()
        @Volatile var finish = false
        @Volatile var cancelled = false
        /** Discarded by the person's ✕ while recording, set before [cancelled]. */
        @Volatile var undoable = false
        /** The device this recording captures from went away mid-dictation: its text goes in with the
         * microphone note. */
        @Volatile var deviceGone = false
        /** The keyboard's field went away: its notes aren't shown in the next one. */
        var left = false
        var done = false
        var note: String? = null
        var text: String? = null
        /** What the model heard, before formatting: Labs › Learn from my fixes follows the raw words. */
        var heard: String? = null
        /** [options] in the language Labs › Automatic listens for the language chose for it, once decoded. */
        var written: SpeechOptions? = null
        /** Set once the finished text is doubtful ([DoubtRule]) and an [offer] handler exists. */
        var doubtful = false
        // Labs › Diagnostics' last dictation: System.nanoTime of each step (0: not reached) and sample counts.
        @Volatile var tickAt = 0L
        var preparedAt = 0L
        var prepareLoaded = false
        /** The microphone is closed (0: still closing, its text may already be there), and its last sample was read. */
        @Volatile var stoppedAt = 0L
        @Volatile var readAt = 0L
        var recorded = 0
        var kept = 0
        var spent: SpeechModel.Spent? = null
        /** Its finished pieces, transcribed while it records. */
        var live: LivePieces? = null
        /** The noise-gated timeline pieces may use for their tail, and the VAD's last speech end in it
         * (0 when the VAD ran and found none; null when no VAD answer applies). */
        var finalPcm: ShortArray? = null
        var finalSpeechEnd: Int? = null
        var pieces: PieceTimes? = null
        /** Speculative decodes of its pieces or end, guarded by [specLock]. */
        val speculations = mutableListOf<Speculation>()
        /** The imported model speculation may use, found by the transcription thread once the model is loaded: the
         * recording thread never reads the disk or waits for a decode to know it. */
        @Volatile var speculationKey: String? = null
        var powerRead = false
        var powerBlock: String? = null
        var endSpeculationWaste = 0
        var speculationTried = false
        var speculationUsed: SpeculationKind? = null
        var speculationThrown = 0
        var speculationWaitedMs = 0L
        var speculationRunningAtTick = false
        var speculationNotTried: String? = null
        // Labs › Dictation sounds, as it was when the dictation started: whether it plays them, the start sound's length
        // plus START_GUARD_EXTRA_MS, whether the start sound is still to play or be dropped, when the zeroed head of the
        // recording ends (uptime ms: when the start sound played plus that guard; 0: nothing to zero), whether the start
        // sound played, when the stop sound played (uptime ms, 0: not) and whether the dictation failed (the error sound).
        var sounds = false
        var guardMs = 0L
        @Volatile var startPending = false
        @Volatile var muteEndsAt = 0L
        @Volatile var startSounded = false
        var stopSoundAt = 0L
        var failed = false
        /** A copy of the audio that couldn't be transcribed, on its way to [spare]. */
        var retryAudio: ShortArray? = null
        var retryNote: String? = null
        /** A held recording transcribed again: not a dictation for Diagnostics to time. */
        var replay = false
    }
    /** No reference to its ticket, which holds the whole recording. */
    private class Spare(val pcm: ShortArray, val options: SpeechOptions, val field: Int, val noiseReduction: Boolean,
                        val note: String?)
    private var spare: Spare? = null
    /** The job of the newest dictation started or resumed: only its audio may be held. */
    private var latest = 0L
    private val expireSpare = Runnable { forgetHeld() }
    private val main = Handler(Looper.getMainLooper())
    private val recorder = Executors.newSingleThreadExecutor { Thread(it, "Hox dictation") }
    private val transcriber = Executors.newSingleThreadExecutor { Thread(it, "Hox transcription") }
    /** Queued and running transcription work, so speculation starts only when the thread is really idle. */
    private val transcriptionLock = Object()
    private val transcriptionBusy = AtomicInteger()
    /** The one speculation running or queued, whenever it belongs to. Finished ones stay with their ticket for reuse. */
    private val specLock = Object()
    private var speculationActive: Speculation? = null
    /** The dictation holding the microphone. Clearing it, however the recording ended, is what gives the process's one
     * microphone back ([microphoneHolder]); a capture that holds nothing can't give away another's. */
    private var active: Ticket? = null
        set(value) {
            if (value != null) microphoneHolder = value else if (microphoneHolder === field) microphoneHolder = null
            field = value
        }
    /** Dictations that stopped recording, oldest first, until their text is inserted. */
    private val queue = ArrayDeque<Ticket>()
    /** The dictation Whisper is decoding, so discarding it stops the decode. */
    @Volatile private var decoding: Ticket? = null
    var phase = SpeechPhase.Idle
        private set
    /** Whether a new dictation can start: nothing holds the microphone. */
    val canStart get() = active == null

    /** [field]: the keyboard's number for the field it is spoken in, handed back with the text. [end]: the recording
     * also stops by itself once the speech ends (null: only ✓ or the recording limit ends it). [audio]: the context the
     * microphone is opened with, so Android counts it for the app that asked (null: Hox's own). */
    fun start(options: SpeechOptions, field: Int = 0, end: SpeechEnd? = null, audio: Context? = null) {
        if (active != null || microphoneHolder != null) {
            // Answer the tap instead of doing nothing: another dictation, here or in another part of Hox, still holds
            // the microphone.
            publish(current(), DICTATION_BUSY_NOTE)
            return
        }
        val ticket = Ticket(options, field, end, audio, SpeechPreferences(context).noiseReduction)
        DictationSounds.prepare(context)?.let { ticket.sounds = true; ticket.guardMs = it; ticket.startPending = true }
        forgetHeld()
        latest = ticket.job
        active = ticket
        publish(SpeechPhase.Opening)
        // The model loads while the person speaks, not after they let go.
        runOnTranscriber {
            try {
                if (!ticket.cancelled) { ticket.prepareLoaded = recognizer.prepare(ticket.options); ticket.speculationKey = speculationModel(ticket); ticket.preparedAt = System.nanoTime() }
            } catch (t: Throwable) {
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Error, "speech_model_prepare_failed", t)
            }
            if (!ticket.cancelled) vadWarmup.warm(vadWarm)
        }
        try {
            recorder.execute {
                try {
                    record(ticket)
                } catch (e: SecurityException) {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_permission_denied", e)
                    complete(ticket, "Allow the microphone in Hox", failed = true)
                } catch (e: Exception) {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "mic_capture_failed", e)
                    complete(ticket, "Microphone unavailable. Try again.", failed = true)
                } catch (_: OutOfMemoryError) {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "mic_capture_out_of_memory")
                    complete(ticket, "Microphone unavailable. Try again.", failed = true)
                }
            }
        } catch (_: RejectedExecutionException) {
            // The capture was closed before this start reached its recorder (a framework callback delivered
            // after onDestroy, say). Answer the tap with a note and finish the ticket: swallowing the
            // exception alone would leave the surface wedged with `active` set and the phase at Opening.
            complete(ticket, "Microphone unavailable. Try again.", failed = true)
        }
    }

    /** ✓, a hold's release, or the keyboard hiding with its field still there: the microphone stops now and what
     * was heard is transcribed. */
    fun finish() {
        val ticket = active ?: return
        if (ticket.tickAt == 0L) ticket.tickAt = System.nanoTime()
        speculationAtTick(ticket)
        ticket.finish = true
        publish(SpeechPhase.Transcribing)
    }

    /** The ✕: discards the dictation recording now, else the ones still transcribing. Earlier
     * dictations still arrive when a later one is discarded while it records. */
    fun cancelLatest() {
        val ticket = active
        if (ticket != null) {
            // Like the stop sound, only once the start sound has played.
            if (ticket.sounds && ticket.startSounded) DictationSounds.play(SoundCue.Cancel)
            ticket.undoable = true
            ticket.cancelled = true
            active = null
            // A piece or speculation of it may be transcribing already.
            abandonSpeculations(ticket)
            decoding?.takeIf { it === ticket }?.let { recognizer.abort(it.job) }
            publish(current())
        } else cancel(sound = true)
    }

    /** The keyboard's field went away: a recording stops as with ✓ and is still transcribed, and nothing of it is shown
     * in the next field; [insert] gets each text with its old field number, so the keyboard keeps it rather than type it. */
    fun leave() {
        queue.forEach { it.left = true }
        active?.let { it.left = true; finish() }
    }

    /** Nothing recording or transcribing goes in: Next keyboard, Home or the Quick Settings sheet closing. A decode in progress stops too, or the next dictation's load and decode would wait for it. */
    fun cancel(sound: Boolean = false) {
        forgetHeld()
        // Labs › Dictation sounds: the cancel sound only when the person discards a dictation (✕, Cancel, Home's pages)
        // and something was discarded; Hox closing, the screen going off or a field going away discard silently.
        // A recording counts once its start sound played, like the stop sound; a transcribing one already sounded both.
        val discarded = active?.takeIf { it.startSounded } ?: queue.firstOrNull()
        if (sound && discarded?.sounds == true) DictationSounds.play(SoundCue.Cancel)
        val ending = listOfNotNull(active) + queue
        ending.forEach { it.cancelled = true }
        active = null
        queue.clear()
        // The dictation's own job last: whisper.cpp remembers one.
        ending.forEach(::abandonSpeculations)
        decoding?.takeIf { it.cancelled }?.let { recognizer.abort(it.job) }
        publish(SpeechPhase.Idle)
    }

    fun close() { cancel(); recorder.shutdownNow(); transcriber.shutdownNow() }

    /** Drops the held audio, and any on its way. */
    fun forgetHeld() {
        latest = 0L
        main.removeCallbacks(expireSpare)
        if (spare == null) return
        spare = null
        held?.invoke(null, 0)
    }

    /** Transcribes the held audio; its text goes in like any dictation's. */
    fun resume() {
        val audio = spare ?: return
        if (active != null || microphoneHolder != null) return
        forgetHeld()
        val ticket = Ticket(audio.options, audio.field, null, null, audio.noiseReduction)
        ticket.finish = true
        ticket.replay = true
        latest = ticket.job
        transcribe(ticket, audio.pcm, audio.pcm.size, audio.note)
    }

    private fun hold(why: Held, job: Long, audio: Spare) {
        if (latest != job) return
        spare = audio
        main.postDelayed(expireSpare, HELD_AUDIO_MS)
        held?.invoke(why, audio.field)
    }

    private fun current() = when {
        active != null -> phase.takeIf { it == SpeechPhase.Opening || it == SpeechPhase.Listening } ?: SpeechPhase.Listening
        queue.isNotEmpty() -> SpeechPhase.Transcribing
        else -> SpeechPhase.Idle
    }

    private fun publish(value: SpeechPhase, note: String? = null) {
        val wasDictating = phase != SpeechPhase.Idle
        phase = value
        // The keep timer must never free the model mid-dictation: count the process-wide dictations from these
        // transitions (idle <-> anything else), so a long recording or a long decode cannot be cut by it, and
        // the keep time runs from the last dictation's end. The start takes the timer's start lock briefly (it
        // waits at most for one model free, never a decode); the end takes no lock.
        if (wasDictating != (value != SpeechPhase.Idle)) {
            if (value == SpeechPhase.Idle) SpeechModel.dictationEnded(context) else SpeechModel.dictationStarted()
        }
        update(value, note)
    }

    /** A dictation ends: recording stopped with nothing to transcribe, or its text is ready. */
    private fun complete(ticket: Ticket, note: String? = null, text: String? = null, heard: String? = null,
                         written: SpeechOptions? = null, failed: Boolean = false, doubtful: Boolean = false) = main.post {
        if (active === ticket) active = null
        if (ticket.cancelled) { publish(current()); return@post }
        ticket.done = true; ticket.note = note; ticket.text = text; ticket.heard = heard; ticket.written = written
        ticket.failed = failed; ticket.doubtful = doubtful
        if (ticket !in queue) queue.addLast(ticket)
        var shown: String? = null
        while (queue.firstOrNull()?.done == true) {
            val next = queue.removeFirst()
            if (!next.left) shown = next.note ?: shown
            next.text?.let {
                // A doubtful dictation is offered, not typed; a caller without an offer handler never sees the flag.
                val hand = offer
                if (next.doubtful && hand != null) hand.invoke(it, next.heard ?: it, next.written ?: next.options, next.field)
                else insert(it, next.heard ?: it, next.written ?: next.options, next.field)
            }
            sound(next)
            next.spent?.takeIf { !next.replay }?.let {
                val times = durations(next, it, if (next.text != null) System.nanoTime() else 0L)
                lastDictation.value = times
                DictationWaits.add(times)
                // Labs › Pick the English model for this phone: numbers only, and never at a dictation's cost.
                try { recognizer.timed(times, next.options) } catch (e: Exception) {
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_timing_failed", e)
                }
            }
        }
        publish(current(), shown)
        // After the note is shown, so the offer can take its place.
        ticket.retryAudio?.takeIf { ticket !in queue && !ticket.left }?.let {
            ticket.retryAudio = null
            hold(Held.Failed, ticket.job, Spare(it, ticket.options, ticket.field, ticket.noiseReduction, ticket.retryNote))
        }
    }

    private fun failTranscription(ticket: Ticket, pcm: ShortArray, count: Int, note: String?) {
        if (held != null) try { ticket.retryAudio = pcm.copyOf(count); ticket.retryNote = note } catch (_: OutOfMemoryError) {
            // No room for a copy: the failure is only said.
        }
        complete(ticket, "Couldn’t transcribe. Try again.", failed = true)
    }

    /** Labs › Dictation sounds once [ticket]'s outcome is shown: the error sound for a failure, and done for text that
     * went in [DONE_AFTER_STOP_MS] or more after the stop sound. Neither plays while another dictation records, which
     * would hear it. */
    private fun sound(ticket: Ticket) {
        if (!ticket.sounds || active != null) return
        when {
            ticket.failed -> DictationSounds.play(SoundCue.Error)
            ticket.text != null && ticket.stopSoundAt != 0L &&
                SystemClock.uptimeMillis() - ticket.stopSoundAt >= DONE_AFTER_STOP_MS -> DictationSounds.play(SoundCue.Done)
        }
    }

    /** The start sound played at [at] (uptime ms), or never (null): the recorder zeroes up to its end and the guard, and
     * stops zeroing everything it reads. */
    private fun startPlayed(ticket: Ticket, at: Long?) {
        if (at != null) { ticket.muteEndsAt = at + ticket.guardMs; ticket.startSounded = true }
        ticket.startPending = false
    }

    /** [ticket]'s durations once its text went in at [inserted] (0: no text). Arithmetic only. */
    private fun durations(ticket: Ticket, spent: SpeechModel.Spent, inserted: Long): DictationTimes {
        val base = if (ticket.tickAt != 0L) ticket.tickAt else ticket.readAt
        fun ms(at: Long) = (at - base) / 1_000_000
        return DictationTimes(place, ticket.recorded * 1000L / 16_000, ticket.kept * 1000L / 16_000,
            modelAtTick(ticket.tickAt, ticket.preparedAt, ticket.prepareLoaded, spent.loaded),
            if (ticket.preparedAt != 0L) ms(ticket.preparedAt) else 0,
            ticket.tickAt != 0L, ms(ticket.stoppedAt.takeIf { it != 0L } ?: System.nanoTime()), ms(spent.startedAt), ms(spent.endedAt),
            if (inserted != 0L) ms(inserted) else null, spent.cpuMs, spent.timings, spent.ran, spent.threads, spent.choice, ticket.pieces,
            SpeculationTimes(ticket.speculationUsed, ticket.speculationRunningAtTick, ticket.speculationWaitedMs,
                ticket.speculationThrown, if (ticket.speculationTried) null else ticket.speculationNotTried))
    }

    /** Queue [task] on the transcription thread. The caller holds [transcriptionLock], so speculation's idle check
     * and every ordinary submission are one order, never a race of two half-checks. */
    private fun queueTranscriptionLocked(task: () -> Unit): Boolean {
        transcriptionBusy.incrementAndGet()
        return try {
            transcriber.execute {
                try { task() } finally { transcriptionBusy.decrementAndGet() }
            }
            true
        } catch (_: RejectedExecutionException) {
            transcriptionBusy.decrementAndGet()
            false
        }
    }

    private fun runOnTranscriber(task: () -> Unit) {
        synchronized(transcriptionLock) { queueTranscriptionLocked(task) }
    }

    /** The power gate read once in this dictation, on the recording thread. A seam failure only means no speculation. */
    private fun powerBlock(ticket: Ticket): String? {
        if (!ticket.powerRead) {
            ticket.powerRead = true
            ticket.powerBlock = runCatching { speculationBlock(power(context)) }.getOrElse { "power state" }
        }
        return ticket.powerBlock
    }

    private fun speculationModel(ticket: Ticket) = runCatching { recognizer.pieceModel(ticket.options) }.getOrNull()

    /** Whether [kind] with this [boundary] is worth trimming its audio for: cheap, as it is asked after every recorded
     * block. The reason it may not run stays for Diagnostics. */
    private fun maySpeculate(ticket: Ticket, kind: SpeculationKind, boundary: Int): Boolean {
        if (ticket.finish || ticket.cancelled || ticket.endSpeculationWaste >= 3 && kind != SpeculationKind.Cut) return false
        if (ticket.speculationKey == null) {
            ticket.speculationNotTried = if (ticket.preparedAt == 0L) "model not ready" else "other model"
            return false
        }
        synchronized(specLock) {
            if (speculationActive != null || ticket.speculations.any { it.kind == kind && it.boundary == boundary }) return false
        }
        if (transcriptionBusy.get() != 0) return false
        ticket.speculationNotTried = powerBlock(ticket)
        return ticket.speculationNotTried == null
    }

    /** Start [kind] on the exact model input [audio], if the transcription thread is idle and no speculation exists.
     * The array is already trimmed by the same function the real pass uses; scheduling never trims by rule-of-thumb. */
    private fun queueSpeculation(ticket: Ticket, kind: SpeculationKind, audio: ShortArray, boundary: Int) {
        val key = ticket.speculationKey ?: return
        synchronized(specLock) {
            if (speculationActive != null || ticket.finish || ticket.cancelled) return
            synchronized(transcriptionLock) {
                if (transcriptionBusy.get() != 0) return
                val speculation = Speculation(kind, audio, audio.size, ticket.options, key, jobs.incrementAndGet(), boundary)
                ticket.speculations += speculation
                if (!queueTranscriptionLocked { runSpeculation(ticket, speculation) }) {
                    ticket.speculations -= speculation
                    return
                }
                speculationActive = speculation
                ticket.speculationTried = true
            }
        }
    }

    /** A speculation runs on the transcription thread exactly as the pass it predicts would: same decode call, same
     * options, its own job. Cancellation races are the job set's business, not a one-slot flag's. */
    private fun runSpeculation(ticket: Ticket, speculation: Speculation) {
        val input = speculation.audio
        // Asked here, where waiting costs nothing: the model may have been freed or changed since the dictation began.
        val ready = speculationModel(ticket) == speculation.modelKey &&
            runCatching { recognizer.pieceModelReady(ticket.options) }.getOrDefault(false)
        var runs = false
        synchronized(specLock) {
            if (input == null || speculation.state != SpeculationState.Queued || ticket.cancelled || !ready ||
                (ticket.finish && speculation.kind == SpeculationKind.Cut && !speculation.sealed)) {
                throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted, waste = false)
            } else {
                speculation.state = SpeculationState.Running
                speculation.startedAt = System.nanoTime()
                runs = true
            }
        }
        if (runs && input != null) {
            try {
                val heard = if (speculation.kind == SpeculationKind.Whole)
                    recognizer.decode(input, speculation.count, ticket.options, speculation.job)
                else recognizer.decodePiece(input, speculation.count, ticket.options, speculation.job)
                val spent = recognizer.spent(speculation.job)
                synchronized(specLock) { speculation.finish(heard, spent) }
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_speculation_failed", e)
                synchronized(specLock) { speculation.finish(null, null) }
            } catch (e: LinkageError) {
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_speculation_failed", e)
                synchronized(specLock) { speculation.finish(null, null) }
            } catch (_: OutOfMemoryError) {
                HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_speculation_out_of_memory")
                synchronized(specLock) { speculation.finish(null, null) }
            }
        }
        synchronized(specLock) { if (speculationActive === speculation) speculationActive = null }
    }

    /** Stop and forget [speculation]. Running and queued decodes get the abort for their own job; finished ones only
     * lose the array reference here. [specLock] is held. */
    private fun throwAwaySpeculationLocked(ticket: Ticket, speculation: Speculation, state: SpeculationState, waste: Boolean = true) {
        if (speculation.used || speculation.state == SpeculationState.Discarded || speculation.state == SpeculationState.Aborted) return
        val wasWork = speculation.state == SpeculationState.Queued || speculation.state == SpeculationState.Running || speculation.state == SpeculationState.Done
        if (speculation.state == SpeculationState.Queued || speculation.state == SpeculationState.Running) recognizer.abort(speculation.job)
        speculation.throwAway(state)
        if (waste && wasWork) {
            ticket.speculationThrown++
            if (speculation.kind != SpeculationKind.Cut) ticket.endSpeculationWaste++
        }
    }

    /** After every recorded block: speech again makes an end speculation's audio untrue, and a cut prediction is good
     * only until its cut is either really handed over or the pause ends. Then, with the thread idle, prefer the cut;
     * only when none applies, the end whose trimmed audio can no longer change. */
    private fun updateSpeculation(ticket: Ticket, live: LivePieces, pcm: ShortArray, edges: SpeechEdges, count: Int, rate: Int) {
        if (ticket.cancelled) return
        val prediction = live.predictedPiece()
        synchronized(specLock) {
            for (speculation in ticket.speculations.toList()) {
                when {
                    speculation.kind == SpeculationKind.Cut && !speculation.sealed -> {
                        if (live.sealedEnd == speculation.boundary) speculation.sealed = true
                        else if (live.lastCut == speculation.boundary || prediction?.cut != speculation.boundary)
                            throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
                    }
                    speculation.kind != SpeculationKind.Cut && speculation.boundary != edges.last ->
                        throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
                }
            }
        }
        if (ticket.finish || ticket.cancelled) return
        if (prediction != null) {
            if (maySpeculate(ticket, SpeculationKind.Cut, prediction.cut))
                live.trimmedPiece(prediction.from, prediction.cut)?.let { queueSpeculation(ticket, SpeculationKind.Cut, it, prediction.cut) }
            return
        }
        // Nothing said since the last cut: its piece already holds the end.
        if (edges.first < 0 || edges.last <= live.sealedEnd) return
        val kind = if (live.sealedEnd > 0) SpeculationKind.Tail else SpeculationKind.Whole
        // A tail is measured in blocks counted from its cut, so its last voiced one can end up to a block later.
        val margin = rate * SPEECH_TAIL_MS / 1000 + if (kind == SpeculationKind.Tail) rate / 25 else 0
        if (count - edges.last < margin) return
        if (!maySpeculate(ticket, kind, edges.last)) return
        val audio = if (kind == SpeculationKind.Whole)
            trimmedSpeechInput(pcm, edges.first, edges.last, count, rate, reuseWhole = false).pcm
            else live.trimmedPiece(live.sealedEnd, count) ?: return
        queueSpeculation(ticket, kind, audio, edges.last)
    }

    /** ✓ ends the pause rather than letting it cut: an unrealized cut speculation can never be the pass now. */
    private fun speculationAtTick(ticket: Ticket) {
        synchronized(specLock) {
            ticket.speculationRunningAtTick = speculationActive?.let { it in ticket.speculations && it.state == SpeculationState.Running } == true
            for (speculation in ticket.speculations.toList())
                if (speculation.kind == SpeculationKind.Cut && !speculation.sealed)
                    throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
        }
    }

    /** The recording is final. Before its real pass is queued, compare the speculative inputs by content and abort
     * whatever cannot match, so the real pass never waits for a decode already known to be useless. */
    private fun retireMismatchedSpeculations(ticket: Ticket, whole: ShortArray, wholeCount: Int) {
        val live = ticket.live
        val tail = live?.takeIf { it.sealedEnd > 0 }?.let { it.trimmedPiece(it.sealedEnd, ticket.recorded) }
        val key = ticket.speculationKey
        synchronized(specLock) {
            for (speculation in ticket.speculations.toList()) {
                when (speculation.kind) {
                    SpeculationKind.Cut -> if (!speculation.sealed) throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
                    SpeculationKind.Whole -> if (key == null || !speculation.inputMatches(whole, wholeCount, ticket.options, key))
                        throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
                    SpeculationKind.Tail -> if (key == null || tail == null || !speculation.inputMatches(tail, tail.size, ticket.options, key))
                        throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted)
                }
            }
        }
    }

    /** A finished speculation whose exact input this pass built, or null so the pass decodes as it always did. */
    private fun takeSpeculation(ticket: Ticket, pcm: ShortArray, count: Int, kind: SpeculationKind): Predecoded? {
        val key = speculationModel(ticket) ?: return null
        synchronized(specLock) {
            val speculation = ticket.speculations.firstOrNull { it.kind == kind && it.matches(pcm, count, ticket.options, key) } ?: return null
            val ready = speculation.predecoded() ?: return null
            ticket.speculationUsed = kind
            if (ticket.tickAt != 0L) ticket.speculationWaitedMs = maxOf(ticket.speculationWaitedMs, maxOf(0L, (ready.endedAt - ticket.tickAt) / 1_000_000))
            return ready
        }
    }

    private fun abandonSpeculations(ticket: Ticket) {
        synchronized(specLock) {
            for (speculation in ticket.speculations.toList()) throwAwaySpeculationLocked(ticket, speculation, SpeculationState.Aborted, waste = false)
        }
    }

    private fun freeSpeculationAudio(ticket: Ticket) {
        synchronized(specLock) { ticket.speculations.forEach { it.freeAudio() } }
    }

    /** Recording stopped with audio to transcribe: queue it behind earlier dictations. [note] goes with its text. */
    private fun transcribe(ticket: Ticket, pcm: ShortArray, count: Int, note: String?) {
        // The input is final now, before the microphone's close. Anything speculative already known not to be these
        // samples is stopped here rather than making the real pass wait for it.
        try { retireMismatchedSpeculations(ticket, pcm, count) } catch (_: OutOfMemoryError) {
            // No memory to compare the guesses: they simply finish or free as the real pass goes.
        }
        main.post {
            if (active === ticket) active = null
            if (ticket.cancelled) { publish(current()); return@post }
            queue.addLast(ticket)
            publish(current())
            runOnTranscriber {
                // Set before the check: cancel() either sees it and stops the decode, or this sees the ticket cancelled.
                decoding = ticket
                try {
                    if (ticket.cancelled) return@runOnTranscriber
                    val heard = fromPieces(ticket) ?: run {
                        if (ticket.cancelled) return@runOnTranscriber
                        takeSpeculation(ticket, pcm, count, SpeculationKind.Whole)?.let { ready ->
                            ticket.spent = ready.spent
                            ready.heard
                        } ?: recognizer.decode(pcm, count, ticket.options, ticket.job).also { ticket.spent = recognizer.spent(ticket.job) }
                    }
                    if (ticket.cancelled) return@runOnTranscriber
                    // Labs › Automatic listens for the language: formatted and inserted in the language it was written in.
                    val options = heard.spoken?.let(ticket.options::writtenIn) ?: ticket.options
                    when (val text = heard.text?.let { SpokenText.format(it, options) }) {
                        null -> {
                            HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_decode_failed")
                            failTranscription(ticket, pcm, count, note)
                        }
                        "" -> {
                            HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Warn, "dictation_empty_result")
                            complete(ticket, "No speech heard")
                        }
                        else -> {
                            // The whole dictation is judged at once, its pieces joined: offered, never half typed
                            // and half offered. A caller without an offer handler keeps today's behaviour.
                            val doubtful = offer != null && DoubtRule.doubtful(heard.logProb)
                            complete(ticket, dictationNote(note, heard.note), text, heard.text, options, doubtful)
                        }
                    }
                } catch (e: LinkageError) {
                    // UnsatisfiedLinkError on a first touch, NoClassDefFoundError on every later one once a native
                    // class failed to initialize: any linkage failure ends the ticket, or the queue stays blocked at it.
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Error, "speech_model_unavailable", e)
                    complete(ticket, "Speech model unavailable", failed = true)
                } catch (e: Exception) {
                    HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_transcribe_failed", e)
                    failTranscription(ticket, pcm, count, note)
                } catch (_: OutOfMemoryError) {
                    HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_transcribe_out_of_memory")
                    failTranscription(ticket, pcm, count, note)
                } finally {
                    freeSpeculationAudio(ticket)
                    decoding = null
                }
            }
        }
    }

    /** [ticket]'s finished pieces are transcribed on the transcription thread while the recording goes on. */
    private fun livePieces(ticket: Ticket, pcm: () -> ShortArray) = LivePieces(pcm(),
        run = { piece ->
            runOnTranscriber {
                decoding = ticket
                try {
                    if (!ticket.cancelled) piece()
                } catch (e: Exception) {
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_piece_failed", e)
                } catch (e: LinkageError) {
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_piece_failed", e)
                } catch (_: OutOfMemoryError) {
                    HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_piece_out_of_memory")
                } finally {
                    decoding = null
                }
            }
        },
        model = { recognizer.pieceModel(ticket.options) },
        decode = { audio, n -> if (ticket.cancelled) null else recognizer.decodePiece(audio, n, ticket.options, ticket.job) },
        predecoded = { audio, n, kind -> takeSpeculation(ticket, audio, n, kind) },
        source = pcm)

    /** The dictation put together from its pieces and its end, or null when the whole recording has to be transcribed:
     * a short one, or anything that didn't go well. */
    private fun fromPieces(ticket: Ticket): Heard? {
        val live = ticket.live ?: return null
        ticket.live = null
        val started = System.nanoTime()
        val options = ticket.options
        val joined = try {
            live.finish(ticket.recorded, options.vocabulary, options.languages.singleOrNull(),
                finalAudio = ticket.finalPcm, speechEnd = ticket.finalSpeechEnd)
        } catch (e: Exception) {
            HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Warn, "dictation_pieces_failed", e)
            null
        } catch (_: OutOfMemoryError) {
            // Keeping what was recorded matters more than a piece-by-piece decode: the whole pass below can use it.
            null
        }
        if (live.decoded > 0) ticket.pieces = PieceTimes(live.decoded, live.decodeMs, live.tailSamples * 1000L / 16_000, joined != null)
        if (joined == null) return null
        // The end's decode, or no decode at all after ✓ when the pieces held everything said.
        val last = joined.tailPredecoded?.spent ?: recognizer.spent(ticket.job)
        ticket.spent = SpeechModel.Spent(ticket.job, started, System.nanoTime(), if (joined.tail) last?.cpuMs ?: -1 else 0, null,
            joined.tail && last?.loaded == true, RanOn.Custom, last?.threads ?: 0, last?.choice?.takeIf { it.language == joined.heard.spoken })
        return joined.heard
    }

    // Transient exclusive audio focus pauses/ducks media while listening, VOICE_RECOGNITION selects Android's
    // speech input path, and API 31 setCommunicationDevice routes connected Bluetooth HFP/BLE headsets.
    // Capture dies before inference starts. No audio or transcript is written to storage.
    @SuppressLint("MissingPermission")
    private fun record(ticket: Ticket) {
        if (ticket.cancelled) return
        val rate = 16_000
        val block = rate / 25
        val speech = SpeechPreferences(context)
        val noiseReduction = ticket.noiseReduction
        val highPass = if (noiseReduction) HighPassFilter(rate) else null
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minBuffer > 0)
        var captureLimit = rate * captureLimitSeconds(speech.autoStop)
        val delay = if (noiseReduction) GTCRN_DELAY_SAMPLES else 0
        // The ten-minute ceiling is bounded but not tiny on a memory-starved process, so the recording reserves only
        // its first chunk and grows. If growth runs out of memory, the samples kept so far are still transcribed.
        val chunk = PCM_CHUNK_SECONDS * rate
        val buffer = PcmBuffer(captureLimit + delay, chunk + delay, chunk, allocatePcm)
        var pcm = buffer.samples
        val denoiser = if (noiseReduction) runCatching { denoiserFactory() }
            .onFailure {
                if (neuralDenoiserProblemLogged.compareAndSet(false, true)) HexProblems.record(context, ProblemArea.Mic,
                    ProblemLevel.Warn, "neural_denoiser_create_failed", it)
            }.getOrNull() else null
        if (noiseReduction && denoiser == null && neuralDenoiserProblemLogged.compareAndSet(false, true)) {
            HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "neural_denoiser_unavailable")
        }
        val audioManager = context.getSystemService(AudioManager::class.java)
        val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setOnAudioFocusChangeListener {}
            .build()
        var hasFocus = false
        var routedBt = false
        val record = AudioRecord.Builder()
            .apply { ticket.audio?.let { setContext(it) } }
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            // Two seconds, so the reader can fall behind while an earlier dictation transcribes.
            .setBufferSizeInBytes(maxOf(minBuffer, rate * 2 * 2)).build()
        var count = 0
        var voiced = 0
        var voiceAt = 0
        val adaptiveEdges = AdaptiveSpeechEdges(rate)
        var edges = adaptiveEdges.current
        var lastUpdate = 0L
        var recordingStarted = 0L
        val silence = Silenced(rate)
        var silenced = false
        var spoke = false
        val live = livePieces(ticket) { buffer.samples }.also { ticket.live = it }
        var outcome: (() -> Unit)? = null
        var speculating = true
        var suppressor: NoiseSuppressor? = null
        var micCounted = false
        // An incoming call answered mid-dictation ends it as ✓ does. Registered once the microphone
        // is recording, always removed when it closes.
        var modeListener: AudioManager.OnModeChangedListener? = null
        var deviceListener: AudioDeviceCallback? = null
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED)
            val suppressorAvailable = runCatching { NoiseSuppressor.isAvailable() }.getOrDefault(false)
            if (noiseSuppressorLogged.compareAndSet(false, true)) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Info, "noise_suppressor_available available=$suppressorAvailable")
            }
            if (noiseReduction && suppressorAvailable) {
                suppressor = runCatching {
                    NoiseSuppressor.create(record.audioSessionId)?.let { effect ->
                        if (effect.setEnabled(true) == AudioEffect.SUCCESS) effect else { effect.release(); null }
                    }
                }.onFailure {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "noise_suppressor_create_failed", it)
                }.getOrNull()
            }
            if (!ticket.cancelled && !ticket.finish) {
                hasFocus = runCatching {
                    audioManager?.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }.getOrDefault(false)
                val btComm = runCatching {
                    audioManager?.availableCommunicationDevices?.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    }
                }.getOrNull()
                // The devices this recording asked to capture from: one of them leaving ends the dictation.
                val capturedDevices = mutableSetOf<Int>()
                if (btComm != null) {
                    routedBt = runCatching { audioManager?.setCommunicationDevice(btComm) == true }.getOrDefault(false)
                    if (routedBt) capturedDevices += btComm.id
                    runCatching {
                        audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        }?.let {
                            if (record.setPreferredDevice(it)) capturedDevices += it.id
                        }
                    }
                }
                activeMicrophones.incrementAndGet()
                micCounted = true
                record.startRecording()
                recordingStarted = SystemClock.uptimeMillis()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                // The mode changing into a call from outside one finishes the dictation as ✓ does. Ringing
                // alone, or a dictation started already in a call, changes nothing.
                var lastMode = audioManager?.mode ?: AudioManager.MODE_NORMAL
                val listener = AudioManager.OnModeChangedListener { mode ->
                    val wasCall = lastMode == AudioManager.MODE_IN_CALL || lastMode == AudioManager.MODE_IN_COMMUNICATION
                    val isCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
                    lastMode = mode
                    if (isCall && !wasCall) main.post { if (active === ticket && !ticket.cancelled && !ticket.finish) finish() }
                }
                modeListener = listener
                audioManager?.addOnModeChangedListener(Executor { command -> main.post(command) }, listener)
                // The captured device leaving ends the dictation as ✓ does, with the microphone note.
                // A device appearing changes nothing mid-sentence: the next dictation reads the devices again
                // when its microphone opens.
                if (capturedDevices.isNotEmpty()) {
                    val devices = object : AudioDeviceCallback() {
                        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) {
                            if (removed.any { it.id in capturedDevices } && active === ticket && !ticket.cancelled && !ticket.finish) {
                                ticket.deviceGone = true
                                finish()
                            }
                        }
                    }
                    deviceListener = devices
                    audioManager?.registerAudioDeviceCallback(devices, main)
                }
                main.post {
                    if (active === ticket && !ticket.finish) {
                        publish(SpeechPhase.Listening)
                        // Labs › Dictation sounds: the microphone is open. What it hears of this is zeroed below.
                        // A start sound still waiting for its set is dropped once the dictation stopped or was discarded,
                        // so it never plays after the microphone closed.
                        if (ticket.sounds) DictationSounds.play(SoundCue.Start,
                            wanted = { active === ticket && !ticket.finish && !ticket.cancelled }) { at -> startPlayed(ticket, at) }
                    } else ticket.startPending = false
                }
            }
            var emptyReads = 0
            var micFailed = false
            var endedBySpeech = false
            while (!ticket.finish && !ticket.cancelled && !silenced && count < captureLimit) {
                // The enhancer's tail sits just past the last read, so its room is reserved with every read.
                if (!buffer.ensure(count + minOf(block, captureLimit - count) + delay)) {
                    // No memory for another chunk: read up to what is already kept, then transcribe it.
                    captureLimit = maxOf(0, buffer.limit - delay)
                    if (count >= captureLimit) break
                }
                pcm = buffer.samples
                val n = record.read(pcm, count, minOf(block, captureLimit - count), AudioRecord.READ_BLOCKING)
                if (n == 0) {
                    if (++emptyReads <= 10) continue
                    if (count > 0) { micFailed = true; break }
                    error("AudioRecord returned 0")
                }
                if (n < 0) {
                    if (count > 0) { micFailed = true; break }
                    error("AudioRecord read error: $n")
                }
                emptyReads = 0
                highPass?.process(pcm, count, count + n)
                // The start sound and START_GUARD_EXTRA_MS after it are silence to Whisper (0 with the lab off).
                val muted = startMuteSamples(ticket.startPending, ticket.muteEndsAt, recordingStarted, rate)
                if (count < muted) pcm.fill(0, count, minOf(count + n, muted))
                if (count < muted) denoiser?.process(pcm, count, minOf(n, muted - count))
                val heardFrom = maxOf(count, muted)
                if (heardFrom < count + n) denoiser?.process(pcm, heardFrom, count + n - heardFrom)
                if (heardFrom < count + n && silence.block(pcm, heardFrom, count + n)) {
                    silenced = !silence.live || try { captureSilenced(record) } catch (_: Exception) { false }
                }
                var energy = 0.0
                for (i in count until count + n) energy += pcm[i].toDouble() * pcm[i]
                val rms = sqrt(energy / n) / 32768.0
                val readEnd = count + n
                while (voiceAt + block <= readEnd) {
                    val blockRms = normalizedRms(pcm, voiceAt, voiceAt + block)
                    val voice = adaptiveEdges.block(voiceAt, block, blockRms)
                    edges = adaptiveEdges.current
                    if (voice) voiced += block
                    voiceAt += block
                }
                count += n
                if (!silenced) {
                    val heard = try { live.heard(count); true } catch (_: OutOfMemoryError) {
                        // No room for a piece: stop cutting this dictation and transcribe the recording whole at the end.
                        ticket.live = null
                        speculating = false
                        false
                    }
                    // A guess about the end may fail in any way but never cost the recording.
                    if (heard && speculating) try { updateSpeculation(ticket, live, pcm, edges, count, rate) } catch (t: Throwable) {
                        speculating = false
                        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Warn, "dictation_speculation_failed", t)
                    }
                }
                val end = ticket.end
                if (end != null) {
                    if (!spoke && edges.first >= 0) {
                        spoke = true
                        main.post { if (active === ticket && !ticket.cancelled) speaking() }
                    }
                    // The speech ended: stopped as with ✓, which Diagnostics' last dictation counts it as.
                    if (end.reached(edges, count)) { if (ticket.tickAt == 0L) ticket.tickAt = System.nanoTime(); endedBySpeech = true; break }
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastUpdate >= 75) {
                    lastUpdate = now
                    main.post { if (active === ticket && phase == SpeechPhase.Listening) meter(rms.toFloat()) }
                }
            }

            // Whether the loop itself stopped at the ceiling: the drain below must not turn a ✓ in its
            // last 200 ms into the limit note.
            val hitLimit = count >= captureLimit
            // What the recorder still holds when the loop ended (✓, the auto-stop) is read before stop()
            // discards it: non-blocking reads only, bounded to about 200 ms, so the stop never waits on the
            // microphone and an empty buffer costs one read. A quiet stop ends where the quiet rule
            // decided, so nothing more is read.
            if (!ticket.cancelled && !silenced && !endedBySpeech && count < captureLimit && buffer.ensure(count + rate / 5 + delay)) {
                pcm = buffer.samples
                var drained = 0
                while (drained < rate / 5) {
                    val n = record.read(pcm, count + drained, minOf(block, rate / 5 - drained), AudioRecord.READ_NON_BLOCKING)
                    if (n <= 0) break
                    val at = count + drained
                    highPass?.process(pcm, at, at + n)
                    // The start sound's guard zeroes the drained blocks too, and the enhancer is fed the
                    // zeroed samples, exactly as the read loop does.
                    val muted = startMuteSamples(ticket.startPending, ticket.muteEndsAt, recordingStarted, rate)
                    if (at < muted) pcm.fill(0, at, minOf(at + n, muted))
                    if (at < muted) denoiser?.process(pcm, at, minOf(n, muted - at))
                    val heardFrom = maxOf(at, muted)
                    if (heardFrom < at + n) denoiser?.process(pcm, heardFrom, at + n - heardFrom)
                    drained += n
                }
                count += drained
            }

            // The causal enhancer keeps its windowed tail inside the stream. Append it before the recording is frozen.
            // A chunk may have ended just short of that tail, so its room is reserved rather than the tail dropped.
            if (denoiser != null && count > 0 && buffer.ensure(count + denoiser.delaySamples)) pcm = buffer.samples
            if (denoiser != null && pcm.size >= count + denoiser.delaySamples) {
                val tail = runCatching { denoiser.flush(pcm, count) }.getOrElse {
                    if (neuralDenoiserProblemLogged.compareAndSet(false, true)) HexProblems.record(context, ProblemArea.Mic,
                        ProblemLevel.Warn, "neural_denoiser_flush_failed", it)
                    0
                }
                count += tail
            }

            // The read loop is over: no sample can change now. Queue the decode before closing the microphone, so
            // Android's stop/release time overlaps transcription instead of adding to the wait after ✓.
            ticket.readAt = System.nanoTime()
            ticket.recorded = count
            var heardPcm = pcm
            var heardEdges = edges
            var heardVoiced = voiced
            var measuredAtStop: MeasuredSpeech? = null
            if (count > 0) {
                measuredAtStop = try { measureSpeech(pcm, count, rate) } catch (_: OutOfMemoryError) { null }
                measuredAtStop?.let {
                    heardEdges = it.edges
                    heardVoiced = it.voiced
                }
            }
            var noiseOnly = false
            // The VAD's noise check runs on every recording: with Noise reduction off it still answers
            // "No speech heard" for noise-only audio. The switch only controls changing the sound below.
            if ((!silenced || silence.live) && !ticket.cancelled && count > 0) {
                val segments = runCatching { Whisper.vadSegments(context.assets, pcm, count) }.getOrNull()
                if (segments == null) {
                    if (vadProblemLogged.compareAndSet(false, true)) HexProblems.record(context, ProblemArea.Dictation,
                        ProblemLevel.Warn, "speech_vad_unavailable")
                } else {
                    // The VAD's last speech end bounds the piece tail even when the gate changes nothing: breath or
                    // room noise in a thinking pause is not speech and must not buy another decode.
                    ticket.finalSpeechEnd = if (segments.size >= 2) segments[segments.size - 1] else 0
                    // The gate copies the recording to mute noise. Without memory for that copy, keep the ungated audio.
                    // With the switch off it gives its verdict only, never the copy.
                    val gate = try { applyNoiseGate(pcm, count, segments, rate, mute = noiseReduction) } catch (_: OutOfMemoryError) { null }
                    if (gate != null && !gate.speech) noiseOnly = true
                    else {
                        if (gate != null) {
                            // The gate's own pass is skipped when it changed nothing: the first measurement still holds.
                            val measured = try { measuredAtStop?.let { speechAfterGate(it, gate, count, rate) } }
                                catch (_: OutOfMemoryError) { null }
                            // Without a measurement of the gated audio, its edges would be wrong: keep the recording as it is.
                            if (gate.changed && measured != null) {
                                heardPcm = gate.pcm
                                heardEdges = measured.edges
                                heardVoiced = measured.voiced
                                // Noise muted inside an already transcribed piece means that piece heard another input, so the
                                // whole recording is safer. Noise confined to the unsealed tail cannot invalidate the pieces:
                                // decode or skip only that tail on the gated timeline instead of starting the whole recording again.
                                val pieces = ticket.live
                                val firstMuted = gate.firstMuted ?: count
                                if (pieces != null && firstMuted >= pieces.sealedEnd) ticket.finalPcm = gate.pcm
                                else ticket.live = null
                                if (Log.isLoggable(LOG_TAG, Log.DEBUG)) Log.d(LOG_TAG, "noise gate muted ${gate.mutedMs} ms in ${gate.segments} segments")
                            }
                        }
                    }
                }
            }
            val span = speechSpan(heardEdges.first, heardEdges.last, count, rate)
            // Only with "setprop log.tag.HoxSpeech DEBUG": how much audio arrived, never the audio or its words.
            if (Log.isLoggable(LOG_TAG, Log.DEBUG)) Log.d(LOG_TAG, "captured $count samples, $heardVoiced voiced, kept ${span.first}..${span.last + 1}")
            when {
                ticket.cancelled -> outcome = {
                    HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Info, "dictation_aborted_before_decode")
                    freeSpeculationAudio(ticket)
                    if (held != null && ticket.undoable && count > rate * UNDO_DISCARD_SECONDS && heardVoiced >= rate / 10) {
                        val audio = try {
                            trimmedSpeechInput(heardPcm, heardEdges.first, heardEdges.last, count, rate)
                                .let { it.pcm.copyOf(it.count) }
                        } catch (_: OutOfMemoryError) { null }
                        if (audio != null) main.post {
                            hold(Held.Discarded, ticket.job,
                                Spare(audio, ticket.options, ticket.field, ticket.noiseReduction, null))
                        }
                    }
                }
                // Nothing could be reserved at all: fail cleanly instead of leaving the dictation stuck.
                buffer.limit == 0 -> outcome = {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "mic_buffer_out_of_memory")
                    freeSpeculationAudio(ticket)
                    complete(ticket, "Microphone unavailable. Try again.", failed = true)
                }
                // A capture muted before any other sample stops at once with its own note, rather than listening on
                // and reading as a quiet room. When Android silences it after live audio, transcribe what was said
                // before it, like ✓.
                silenced && !silence.live -> outcome = {
                    HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_muted_or_zero_samples")
                    freeSpeculationAudio(ticket)
                    complete(ticket, MIC_MUTED_NOTE, failed = true)
                }
                noiseOnly -> outcome = {
                    HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Warn,
                        "dictation_noise_only voicedMs=${heardVoiced * 1000 / rate} samples=$count")
                    freeSpeculationAudio(ticket)
                    complete(ticket, "No speech heard")
                }
                heardVoiced < rate / 10 || count < rate / 4 -> outcome = {
                    HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Warn,
                        "dictation_no_speech voicedMs=${heardVoiced * 1000 / rate} samples=$count")
                    freeSpeculationAudio(ticket)
                    complete(ticket, "No speech heard")
                }
                else -> {
                    // Whisper hears the speech and its margins, at least 1.1 s (zeros after it, as before).
                    ticket.kept = span.last + 1 - span.first
                    // A trim that cannot be allocated may still decode the recording array it read from.
                    val trimmed = try {
                        trimmedSpeechInput(heardPcm, heardEdges.first, heardEdges.last, count, rate)
                    } catch (_: OutOfMemoryError) {
                        TrimmedSpeech(heardPcm, minOf(count, heardPcm.size))
                    }
                    if (!ticket.speculationTried && ticket.speculationNotTried == null) ticket.speculationNotTried = "no quiet end before ✓"
                    transcribe(ticket, trimmed.pcm, trimmed.count, when {
                        hitLimit -> RECORDING_LIMIT_NOTE
                        // The microphone failed mid-dictation, its device left or another app took it: the
                        // text said so far goes in with a note saying the microphone stopped.
                        micFailed || ticket.deviceGone || silenced -> "Microphone unavailable. Try again."
                        else -> null
                    })
                }
            }
        } finally {
            // The microphone closes right after the decode was queued, always on this thread. A stop/release failure
            // is a microphone problem to report, never a reason to drop text already queued or to complete it twice.
            try {
                modeListener?.let { audioManager?.removeOnModeChangedListener(it) }
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_mode_listener_remove_failed", e)
            }
            try {
                deviceListener?.let { audioManager?.unregisterAudioDeviceCallback(it) }
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "mic_device_listener_remove_failed", e)
            }
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "mic_stop_failed", e)
            } finally {
                if (micCounted) activeMicrophones.decrementAndGet()
            }
            try {
                denoiser?.close()
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "neural_denoiser_close_failed", e)
            }
            try {
                suppressor?.release()
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "noise_suppressor_release_failed", e)
            }
            try {
                record.release()
            } catch (e: Exception) {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "mic_release_failed", e)
            } finally {
                if (routedBt) runCatching { audioManager?.clearCommunicationDevice() }
                if (hasFocus) runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
            }
            ticket.stoppedAt = System.nanoTime()
            // Labs › Dictation sounds: the stop sound once the microphone is closed, so the recording never holds it; a
            // dictation whose start sound never played (stopped before the microphone opened) stays silent, and so does
            // one that another dictation already follows, which would record it.
            if (ticket.sounds && !ticket.cancelled) main.post {
                if (ticket.startSounded && !ticket.cancelled && (active == null || active === ticket)) { ticket.stopSoundAt = SystemClock.uptimeMillis(); DictationSounds.play(SoundCue.Stop) }
            }
            outcome?.invoke()
        }
    }
}
