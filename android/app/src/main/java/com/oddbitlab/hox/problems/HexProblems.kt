package com.oddbitlab.hox.problems

import android.content.Context
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** The part of Hox a problem belongs to. These names are report metadata, not user content. */
internal enum class ProblemArea(val wire: String) {
    Keyboard("keyboard"), Suggestions("suggestions"), Clipboard("clipboard"), Screenshots("screenshots"),
    Dictation("dictation"), SpeechModel("speech model"), Mic("mic"), Settings("settings"), Storage("storage");

    companion object {
        fun of(wire: String) = entries.firstOrNull { it.wire == wire }
    }
}

internal enum class ProblemLevel(val wire: String) {
    Info("info"), Warn("warn"), Error("error");

    companion object {
        fun of(wire: String) = entries.firstOrNull { it.wire == wire } ?: Info
    }
}

/** One privacy-safe problem. [message] is structured metadata (reasons, lengths, MIME types and gates), never
 * typed or dictated text, clipboard content, audio, a contact or a field's contents. [exception] and [frames]
 * are class and method names only; exception messages are deliberately absent because Android often embeds data in them. */
internal data class HexProblem(
    val id: Long,
    val at: Long,
    val area: ProblemArea,
    val level: ProblemLevel,
    val message: String,
    val exception: String? = null,
    val frames: List<String> = emptyList(),
)

/** Process-wide persistent problem ring: the newest [LIMIT] privacy-safe entries, none older than 30 days, in filesDir/hex-problems.json.
 * Normal records are written atomically on the writer thread, coalescing bursts; the uncaught-exception crash handler
 * writes synchronously so the crash is on disk before the previous crash handler runs, and an Error recorded off the
 * main thread also writes synchronously before returning so a worker's failure is not lost if the process dies. */
internal object HexProblems {
    private const val FILE = "hex-problems.json"
    private const val PREFS = "hex-problems"
    private const val SEEN_ERROR = "seenErrorId"
    private const val MESSAGE_LIMIT = 180
    private const val TOKEN_LIMIT = 48
    const val LIMIT = 500
    private const val KEEP_MS = 30L * 86_400_000
    private val CONTROL = Regex("\\p{C}")
    private val SPACES = Regex("\\s+")
    private val TOKEN = Regex("[A-Za-z0-9_.+=,:/()<>\\[\\]@$%&|!?'’-]+")
    /** The newest entries stay whatever their level, so the list always tells what just happened. */
    private const val RECENT = 100

    /** A compile-time user-facing sentence, safe to keep verbatim: it contains no user data. */
    const val CLIPBOARD_ACCESS_HINT = "Hox cannot read the clipboard. Check the system app permissions for Hox and allow clipboard access; HyperOS or MIUI may list it under Other permissions."
    private val curatedMessages = setOf(CLIPBOARD_ACCESS_HINT)

    private class State(var nextId: Long, val entries: ArrayList<HexProblem>)
    private class Snapshot(val context: Context, val at: Long, val next: Long, val entries: List<HexProblem>)
    private class Recorded(val entry: HexProblem, val snapshot: Snapshot?)

    private var loaded: State? = null
    /** Counts the list's changes, and the one last written; [fileLock] is never held while taking this object's lock. */
    private var change = 0L
    private var saving = false
    private val fileLock = Any()
    private var written = 0L
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "Hox problem log").apply { isDaemon = true } }
    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false
    /** Test seam: called on the loading thread after the stored file was read and before the loaded state is
     * published, while this object's lock is held. Null in production. */
    @Volatile internal var readHookForTest: (() -> Unit)? = null
    val revision = MutableStateFlow(0L)

    /** Installs the crash handler once for the process. The previous handler is always chained after recording. */
    @Synchronized fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (installed) return
        Thread.setDefaultUncaughtExceptionHandler(HexProblemHandler(app, Thread.getDefaultUncaughtExceptionHandler()))
        installed = true
    }

    fun record(context: Context, area: ProblemArea, level: ProblemLevel, message: String,
               error: Throwable? = null, at: Long = System.currentTimeMillis()): HexProblem {
        val app = context.applicationContext
        val recorded = synchronized(this) {
            appContext = app
            recordLocked(app, area, level, message, error, at)
        }
        recorded.snapshot?.let(::writeSnapshot)
        return recorded.entry
    }

    /** For workers which own no Context. Null until the application (or a test) has installed or recorded with one. */
    fun record(area: ProblemArea, level: ProblemLevel, message: String,
               error: Throwable? = null, at: Long = System.currentTimeMillis()): HexProblem? {
        val recorded = synchronized(this) {
            appContext?.let { recordLocked(it, area, level, message, error, at) }
        } ?: return null
        recorded.snapshot?.let(::writeSnapshot)
        return recorded.entry
    }

    /** The uncaught-exception handler's path: records and writes the list synchronously before the process dies. */
    fun recordCrash(context: Context, area: ProblemArea, level: ProblemLevel, message: String,
                    error: Throwable? = null, at: Long = System.currentTimeMillis()): HexProblem {
        val app = context.applicationContext
        val recorded = synchronized(this) {
            appContext = app
            recordLocked(app, area, level, message, error, at, synchronous = true)
        }
        recorded.snapshot?.let(::writeSnapshot)
        return recorded.entry
    }

    /** Caller holds this object's monitor. */
    private fun recordLocked(context: Context, area: ProblemArea, level: ProblemLevel, message: String,
                             error: Throwable?, at: Long, synchronous: Boolean = false): Recorded {
        val state = state(context)
        val entry = HexProblem(state.nextId++, at, area, level, sanitizeMessage(message),
            error?.let { cleanToken(it.javaClass.name, 140) },
            error?.stackTrace?.take(8)?.map(::frame) ?: emptyList())
        state.entries.add(0, entry)
        state.entries.removeIf { it.at < at - KEEP_MS }
        while (state.entries.size > LIMIT) state.entries.removeAt(leastUseful(state.entries))
        change++
        // Main-thread records and Info/Warn go to the writer thread, one write for all that came meanwhile. The crash
        // handler and Error records from workers wait for their write because the process may end before it runs.
        var pending: Snapshot? = null
        if (synchronous || (level == ProblemLevel.Error && Looper.myLooper() != Looper.getMainLooper())) {
            saving = false
            pending = Snapshot(context, change, state.nextId, state.entries.toList())
        } else if (!saving) {
            saving = true
            writer.execute { save(context) }
        }
        revision.value = revision.value + 1
        return Recorded(entry, pending)
    }

    /** Drops what is older than [KEEP_MS], on the writer thread: for a process that may record nothing for a while. */
    fun dropOld(context: Context) {
        val app = context.applicationContext
        writer.execute {
            val changed = synchronized(this) {
                val oldest = System.currentTimeMillis() - KEEP_MS
                state(app).entries.removeIf { it.at < oldest }.also { if (it) { change++; revision.value = revision.value + 1 } }
            }
            if (changed) save(app)
        }
    }

    /** The entry a full list gives up: its oldest information, else its oldest warning, errors last, so hours of routine
     * lines never push out the error that explains them. [RECENT] entries are never asked. */
    private fun leastUseful(entries: List<HexProblem>): Int {
        for (level in listOf(ProblemLevel.Info, ProblemLevel.Warn))
            for (i in entries.lastIndex downTo RECENT) if (entries[i].level == level) return i
        return entries.lastIndex
    }

    /** Writes the list as it is now; a write another one overtook or repeated is dropped. */
    private fun save(context: Context) {
        val snapshot = synchronized(this) {
            saving = false
            val state = state(context)
            Snapshot(context, change, state.nextId, state.entries.toList())
        }
        writeSnapshot(snapshot)
    }

    /** Writes [snapshot] on the calling path, never while holding this object's monitor. [change] and [written] count
     * list changes, so an equal or older snapshot adds nothing and an old one can never replace a newer one. */
    private fun writeSnapshot(snapshot: Snapshot) {
        synchronized(fileLock) {
            if (snapshot.at <= written) return
            try {
                write(snapshot.context, snapshot.next, snapshot.entries)
                written = snapshot.at
            } catch (t: Throwable) {
                // The entries are still in memory. Logging the storage failure here would recurse, so logcat alone gets it.
                Log.w("HexProblems", "problem log write failed: ${t.javaClass.simpleName}")
            }
        }
    }

    @Synchronized fun entries(context: Context): List<HexProblem> = state(context.applicationContext).entries.toList()

    @Synchronized fun clear(context: Context) {
        val app = context.applicationContext
        val state = state(app)
        state.entries.clear()
        prefs(app).edit().remove(SEEN_ERROR).apply()
        change++
        synchronized(fileLock) {
            written = change
            try { write(app, state.nextId, state.entries) } catch (_: Throwable) { File(app.filesDir, FILE).delete() }
        }
        revision.value = revision.value + 1
    }

    /** Errors newer than the last Problems page view. Warnings and information do not badge the Settings row. */
    @Synchronized fun unreadErrorCount(context: Context): Int {
        val app = context.applicationContext
        val seen = prefs(app).getLong(SEEN_ERROR, 0L)
        return state(app).entries.count { it.level == ProblemLevel.Error && it.id > seen }
    }

    @Synchronized fun markErrorsSeen(context: Context) {
        val app = context.applicationContext
        val newest = state(app).entries.filter { it.level == ProblemLevel.Error }.maxOfOrNull { it.id } ?: 0L
        if (prefs(app).getLong(SEEN_ERROR, 0L) == newest) return
        prefs(app).edit().putLong(SEEN_ERROR, newest).apply()
        revision.value = revision.value + 1
    }

    fun clearForTest(context: Context) {
        val app = context.applicationContext
        // The 30-day clean-up queued by the application's start would drop a test's small timestamps halfway through it.
        runCatching { writer.submit {}.get(5, TimeUnit.SECONDS) }
        synchronized(this) {
            loaded = State(1, ArrayList())
            prefs(app).edit().clear().apply()
            change++
            synchronized(fileLock) { written = change; File(app.filesDir, FILE).delete() }
            revision.value = revision.value + 1
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun state(context: Context): State = loaded ?: read(context).also { loaded = it }

    private fun read(context: Context): State {
        val state = runCatching {
            val root = JSONObject(String(AtomicFile(File(context.filesDir, FILE)).readFully()))
            val entries = JSONArray(root.optString("entries", "[]"))
            val list = ArrayList<HexProblem>()
            for (i in 0 until entries.length()) {
                val item = entries.optJSONObject(i) ?: continue
                val area = ProblemArea.of(item.optString("area")) ?: continue
                val frames = item.optJSONArray("frames") ?: JSONArray()
                list += HexProblem(item.optLong("id"), item.optLong("at"), area, ProblemLevel.of(item.optString("level")),
                    sanitizeMessage(item.optString("message")), item.optString("exception").takeIf { it.isNotEmpty() },
                    List(frames.length()) { frames.optString(it) }.filter { it.isNotEmpty() }.take(8))
            }
            list.removeIf { it.id <= 0 || it.at <= 0 }
            list.sortByDescending { it.id }
            while (list.size > LIMIT) list.removeAt(list.lastIndex)
            State(maxOf(root.optLong("next", 1), (list.maxOfOrNull { it.id } ?: 0L) + 1), list)
        }.getOrDefault(State(1, ArrayList()))
        readHookForTest?.invoke()
        return state
    }

    private fun write(context: Context, next: Long, list: List<HexProblem>) {
        val entries = JSONArray()
        list.forEach { entry ->
            entries.put(JSONObject().put("id", entry.id).put("at", entry.at).put("area", entry.area.wire)
                .put("level", entry.level.wire).put("message", entry.message)
                .put("exception", entry.exception).put("frames", JSONArray().apply { entry.frames.forEach(::put) }))
        }
        val bytes = JSONObject().put("next", next).put("entries", entries).toString().toByteArray()
        val file = AtomicFile(File(context.filesDir, FILE))
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (t: Throwable) {
            file.failWrite(out)
            throw t
        }
    }

    /** Defense in depth behind the callers' metadata-only contract. Control characters cannot forge report lines,
     * one token cannot carry a long secret, and long free text is replaced by its shape rather than truncated into
     * something still readable. Short structured reasons such as `load_failed kind=parakeet` survive unchanged. */
    fun sanitizeMessage(raw: String): String {
        val clean = raw.replace(CONTROL, " ").replace(SPACES, " ").trim()
        if (clean.isEmpty()) return "empty"
        if (clean in curatedMessages) return clean
        val tokens = clean.split(' ')
        val structured = tokens.size <= 16 && tokens.all {
            it.length <= TOKEN_LIMIT && TOKEN.matches(it)
        }
        if (clean.length <= MESSAGE_LIMIT && tokens.all { it.length <= TOKEN_LIMIT } && structured) return clean
        return "redacted_free_text length=${raw.length} tokens=${tokens.size}"
    }

    private fun cleanToken(value: String, limit: Int) =
        value.replace(CONTROL, " ").replace(SPACES, " ").trim().take(limit)

    private fun frame(frame: StackTraceElement): String {
        val method = buildString {
            append(frame.className).append('.').append(frame.methodName)
            if (frame.lineNumber >= 0) append(':').append(frame.lineNumber)
        }
        return cleanToken(method, 180)
    }

    fun localTime(at: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))
}

/** Records an uncaught exception, then always delegates to the handler Android had before HexProblems was installed. */
internal class HexProblemHandler(
    context: Context,
    private val previous: Thread.UncaughtExceptionHandler?,
) : Thread.UncaughtExceptionHandler {
    private val app = context.applicationContext

    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            HexProblems.recordCrash(app, inferArea(error), ProblemLevel.Error,
                "uncaught_exception thread=${thread.name ?: "unknown"}", error)
        } catch (_: Throwable) {
            // The original crash handler must still run.
        } finally {
            previous?.uncaughtException(thread, error)
        }
    }

    private fun inferArea(error: Throwable): ProblemArea {
        val frame = error.stackTrace.firstOrNull { it.className.startsWith("com.oddbitlab.hox") }
        val name = frame?.className.orEmpty()
        return when {
            ".typing." in name -> ProblemArea.Suggestions
            ".speech." in name -> ProblemArea.Dictation
            ".keyboard." in name -> ProblemArea.Keyboard
            else -> ProblemArea.Keyboard
        }
    }
}
