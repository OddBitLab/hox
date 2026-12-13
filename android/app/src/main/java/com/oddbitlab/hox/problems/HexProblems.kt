package com.oddbitlab.hox.problems

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.util.concurrent.Executors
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

/** Process-wide persistent problem ring: the newest [LIMIT] privacy-safe entries in filesDir/hex-problems.json.
 * Writes are synchronous and atomic so an uncaught exception is on disk before the previous crash handler runs. */
internal object HexProblems {
    private const val FILE = "hex-problems.json"
    private const val PREFS = "hex-problems"
    private const val SEEN_ERROR = "seenErrorId"
    private const val MESSAGE_LIMIT = 180
    private const val TOKEN_LIMIT = 48
    const val LIMIT = 500
    /** The newest entries stay whatever their level, so the list always tells what just happened. */
    private const val RECENT = 100

    /** A compile-time user-facing sentence, safe to keep verbatim: it contains no user data. */
    const val CLIPBOARD_ACCESS_HINT = "Hox cannot read the clipboard. Check the system app permissions for Hox and allow clipboard access; HyperOS or MIUI may list it under Other permissions."
    private val curatedMessages = setOf(CLIPBOARD_ACCESS_HINT)

    private class State(var nextId: Long, val entries: ArrayList<HexProblem>)

    private var loaded: State? = null
    /** Counts the list's changes, and the one last written; [fileLock] is only ever taken after this object's own lock. */
    private var change = 0L
    private var saving = false
    private val fileLock = Any()
    private var written = 0L
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "Hox problem log").apply { isDaemon = true } }
    @Volatile private var appContext: Context? = null
    @Volatile private var installed = false
    val revision = MutableStateFlow(0L)

    /** Installs the crash handler once for the process. The previous handler is always chained after recording. */
    @Synchronized fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (installed) return
        Thread.setDefaultUncaughtExceptionHandler(HexProblemHandler(app, Thread.getDefaultUncaughtExceptionHandler()))
        installed = true
    }

    @Synchronized fun record(context: Context, area: ProblemArea, level: ProblemLevel, message: String,
                             error: Throwable? = null, at: Long = System.currentTimeMillis()): HexProblem {
        val app = context.applicationContext
        appContext = app
        return recordLocked(app, area, level, message, error, at)
    }

    /** For workers which own no Context. Null until the application (or a test) has installed or recorded with one. */
    @Synchronized fun record(area: ProblemArea, level: ProblemLevel, message: String,
                             error: Throwable? = null, at: Long = System.currentTimeMillis()): HexProblem? =
        appContext?.let { recordLocked(it, area, level, message, error, at) }

    private fun recordLocked(context: Context, area: ProblemArea, level: ProblemLevel, message: String,
                             error: Throwable?, at: Long): HexProblem {
        val state = state(context)
        val entry = HexProblem(state.nextId++, at, area, level, sanitizeMessage(message),
            error?.let { cleanToken(it.javaClass.name, 140) },
            error?.stackTrace?.take(8)?.map(::frame) ?: emptyList())
        state.entries.add(0, entry)
        while (state.entries.size > LIMIT) state.entries.removeAt(leastUseful(state.entries))
        change++
        // An error is on disk before anything else happens: the process may be about to end. The rest is written soon
        // after, off the caller's thread (often the keyboard's), one write for all that came meanwhile.
        if (level == ProblemLevel.Error) save(context)
        else if (!saving) {
            saving = true
            writer.execute { save(context) }
        }
        revision.value = revision.value + 1
        return entry
    }

    /** The entry a full list gives up: its oldest information, else its oldest warning, errors last, so hours of routine
     * lines never push out the error that explains them. [RECENT] entries are never asked. */
    private fun leastUseful(entries: List<HexProblem>): Int {
        for (level in listOf(ProblemLevel.Info, ProblemLevel.Warn))
            for (i in entries.lastIndex downTo RECENT) if (entries[i].level == level) return i
        return entries.lastIndex
    }

    /** Writes the list as it is now; a write that another, newer one overtook is dropped. */
    private fun save(context: Context) {
        val (at, next, entries) = synchronized(this) {
            saving = false
            val state = state(context)
            Triple(change, state.nextId, state.entries.toList())
        }
        synchronized(fileLock) {
            if (at < written) return
            try {
                write(context, next, entries)
                written = at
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

    @Synchronized fun clearForTest(context: Context) {
        val app = context.applicationContext
        loaded = State(1, ArrayList())
        prefs(app).edit().clear().apply()
        change++
        synchronized(fileLock) { written = change; File(app.filesDir, FILE).delete() }
        revision.value = revision.value + 1
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun state(context: Context): State = loaded ?: read(context).also { loaded = it }

    private fun read(context: Context): State = runCatching {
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
        val clean = raw.replace(Regex("\\p{C}"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return "empty"
        if (clean in curatedMessages) return clean
        val tokens = clean.split(' ')
        val structured = tokens.size <= 16 && tokens.all {
            it.length <= TOKEN_LIMIT && it.matches(Regex("[A-Za-z0-9_.+=,:/()<>\\[\\]@$%&|!?'’-]+"))
        }
        if (clean.length <= MESSAGE_LIMIT && tokens.all { it.length <= TOKEN_LIMIT } && structured) return clean
        return "redacted_free_text length=${raw.length} tokens=${tokens.size}"
    }

    private fun cleanToken(value: String, limit: Int) =
        value.replace(Regex("\\p{C}"), " ").replace(Regex("\\s+"), " ").trim().take(limit)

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
            HexProblems.record(app, inferArea(error), ProblemLevel.Error,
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
