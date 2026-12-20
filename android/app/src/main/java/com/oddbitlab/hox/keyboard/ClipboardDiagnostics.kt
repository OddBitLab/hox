package com.oddbitlab.hox.keyboard

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** One privacy-safe clipboard diagnostic: when a decision was made, which pipeline made it, and why.
 * Never clipboard text, a URI, a file name or another content identifier. */
internal data class ClipboardEvent(val at: Long, val kind: String, val detail: String)

/** The newest-first ring behind [ClipboardDiagnostics]. */
internal class ClipboardEventRing(private val limit: Int = 30) {
    private val events = ArrayList<ClipboardEvent>()

    fun add(event: ClipboardEvent) {
        events.add(0, event)
        while (events.size > limit) events.removeAt(events.lastIndex)
    }

    fun replace(events: List<ClipboardEvent>) {
        this.events.clear()
        this.events.addAll(events.take(limit))
    }

    fun snapshot(): List<ClipboardEvent> = events.toList()
}

/** The last clipboard and screenshot-offer decisions, kept in memory and in a small no-backup file so a tester
 * can copy text or take a screenshot in another app, open Hox, and see what the keyboard was allowed to see.
 * Details carry lengths, MIME types, timestamps, gates and exception classes only: never clip text or URIs. */
internal object ClipboardDiagnostics {
    private const val FILE = "clipboard-diagnostics.json"
    const val LIMIT = 30

    private var loadedRing: ClipboardEventRing? = null
    /** Test seam: called on the loading thread after the stored ring was parsed and before it is published, while
     * this object's lock is held. Null in production. */
    @Volatile internal var readHookForTest: (() -> Unit)? = null
    private const val MIRROR_AGAIN_MS = 60 * 60_000L
    private const val DEFAULT_IME_TTL_MS = 2_000L
    private var defaultImeCached = false
    private var defaultImeValue = false
    private var defaultImeAt = 0L
    /** "Not offered" reasons that are the normal outcome of opening the keyboard, not something to look into. */
    private val ordinary = listOf("no rows", "not fresh", "already offered", "setting off", "secure field")
    private val DIGITS = Regex("\\d+")
    private val CONTROL = Regex("\\p{C}")
    private val SPACES = Regex("\\s+")
    private val mirroredAt = HashMap<String, Long>()
    private val persistence = ClipboardPersistence<List<ClipboardEvent>>(
        executor = Executors.newSingleThreadExecutor { Thread(it, "Hox clipboard diagnostics").apply { isDaemon = true } },
        write = ::writeEvents,
        onError = { HexProblems.record(ProblemArea.Storage, ProblemLevel.Error, "clipboard_diagnostics_write_failed", it) },
    )

    @Synchronized fun record(context: Context, kind: String, detail: String, at: Long = System.currentTimeMillis(),
                             mirrorProblem: Boolean = true) {
        val ring = ring(context)
        val cleanKind = clean(kind, 40)
        val cleanDetail = clean(detail, 360)
        ring.add(ClipboardEvent(at, cleanKind, cleanDetail))
        val area = if (cleanKind == "screenshot") ProblemArea.Screenshots else ProblemArea.Clipboard
        val level = when {
            "SecurityException" in cleanDetail || " failed" in cleanDetail || "error=" in cleanDetail -> ProblemLevel.Error
            cleanDetail.startsWith("not offered") && ordinary.any { "reason=$it" in cleanDetail } -> ProblemLevel.Info
            cleanDetail.startsWith("not offered") || cleanDetail.startsWith("no item") || cleanDetail.contains("null") -> ProblemLevel.Warn
            else -> ProblemLevel.Info
        }
        if (mirrorProblem) {
            // HexProblems is the small always-on log, shared with real errors: one keyboard opening goes through several
            // of these states (watching on, looked, not offered, watching off), so comparing with the previous line only
            // let them alternate and fill it. Each distinct state (digits collapse, since ages, counts and timestamps
            // make every look unique) is mirrored at most once an hour. Errors always mirror. The diagnostics ring above
            // keeps every event either way.
            val mirrorKey = cleanKind + " " + cleanDetail.replace(DIGITS, "#")
            val last = mirroredAt[mirrorKey]
            val mirror = level == ProblemLevel.Error || last == null || at - last !in 0 until MIRROR_AGAIN_MS
            if (mirror) {
                HexProblems.record(context, area, level, "$cleanKind $cleanDetail", at = at)
                mirroredAt.entries.removeAll { at - it.value !in 0 until MIRROR_AGAIN_MS }
                mirroredAt[mirrorKey] = at
            }
        }
        persistence.save(targetFile(context), ring.snapshot())
    }

    @Synchronized fun events(context: Context): List<ClipboardEvent> = ring(context).snapshot()

    /** Test isolation; the diagnostics themselves intentionally survive Clipboard history being turned off,
     * because their purpose is to explain why nothing was kept. */
    @Synchronized fun clearForTest(context: Context) {
        loadedRing = ClipboardEventRing()
        mirroredAt.clear()
        defaultImeCached = false
        defaultImeValue = false
        defaultImeAt = 0L
        persistence.delete(targetFile(context))
    }

    private fun ring(context: Context): ClipboardEventRing {
        loadedRing?.let { return it }
        val ring = ClipboardEventRing()
        ring.replace(read(context))
        readHookForTest?.invoke()
        loadedRing = ring
        return ring
    }

    private fun targetFile(context: Context) = File(context.applicationContext.noBackupFilesDir, FILE)

    /** MIME types may come from another application, so control characters and length are capped before they
     * reach a report. A MIME type is metadata, never the clipboard's content. */
    fun mimeTypes(mimes: List<String>): String {
        val shown = mimes.take(4).map { clean(it, 48) }
        return (shown + if (mimes.size > shown.size) listOf("+${mimes.size - shown.size}") else emptyList())
            .joinToString(",").ifEmpty { "none" }
    }

    /** Control characters cannot be allowed to forge extra lines in the plain-text report. */
    private fun clean(value: String, limit: Int): String =
        value.replace(CONTROL, " ").replace(SPACES, " ").trim().take(limit)

    /** Whether this package's HexKeyboard is Android's default input method, in a form useful for clipboard access.
     * Problem reports and Diagnostics pass [fresh] to bypass the short burst cache for an up-to-date answer. */
    @Synchronized fun defaultIme(context: Context, fresh: Boolean = false): Boolean {
        val now = SystemClock.elapsedRealtime()
        val age = now - defaultImeAt
        if (!fresh && defaultImeCached && age in 0 until DEFAULT_IME_TTL_MS) return defaultImeValue
        val current = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull()
        val result = current == "${context.packageName}/.keyboard.HexKeyboard" ||
            current == "${context.packageName}/com.oddbitlab.hox.keyboard.HexKeyboard"
        defaultImeValue = result
        defaultImeAt = now
        defaultImeCached = true
        return result
    }

    fun localTime(at: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(at))

    private fun read(context: Context): List<ClipboardEvent> = try {
        val list = JSONObject(String(AtomicFile(targetFile(context)).readFully())).getJSONArray("events")
        List(list.length()) { index ->
            list.getJSONObject(index).let {
                ClipboardEvent(it.optLong("at"), it.optString("kind"), it.optString("detail"))
            }
        }.filter { it.at > 0 && it.kind.isNotEmpty() }.take(LIMIT)
    } catch (_: FileNotFoundException) {
        // First launch has no diagnostics file yet; that is the normal empty state, never a storage error.
        emptyList()
    } catch (t: Throwable) {
        HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "clipboard_diagnostics_read_failed", t)
        emptyList()
    }

    private fun writeEvents(target: File, events: List<ClipboardEvent>) {
        val json = JSONObject().put("events", JSONArray().apply {
            events.take(LIMIT).forEach {
                put(JSONObject().put("at", it.at).put("kind", it.kind).put("detail", it.detail))
            }
        })
        val bytes = json.toString().toByteArray()
        val file = AtomicFile(target)
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (t: Throwable) {
            file.failWrite(out)
            throw t
        }
    }
}
