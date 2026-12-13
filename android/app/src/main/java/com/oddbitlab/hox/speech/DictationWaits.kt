package com.oddbitlab.hox.speech

import java.util.Locale

/** One finished dictation in the wait ring: its recorded seconds, the wait from ✓ to inserted text, and what produced it. */
internal class DictationWait(val recordedMs: Long, val waitMs: Long, val used: String) {
    fun line() = String.format(Locale.ROOT, "%.1f s, $waitMs ms, $used", recordedMs / 1000.0)
}

/** The last twenty dictations' waits, in memory only and never their words, so a diagnostics report shows the pattern. */
internal object DictationWaits {
    private const val KEEP = 20
    private val waits = ArrayDeque<DictationWait>()

    @Synchronized fun add(times: DictationTimes) {
        val wait = times.insertedMs ?: return
        val what = buildList {
            if (times.pieces?.used == true) add("pieces")
            times.speculation?.used?.let { add("spec-" + it.name.lowercase(Locale.ROOT)) }
            if (isEmpty()) add("normal")
        }.joinToString("+")
        waits.addFirst(DictationWait(times.recordedMs, wait, what))
        while (waits.size > KEEP) waits.removeLast()
    }

    @Synchronized fun lines(): List<String> = waits.map { it.line() }

    @Synchronized fun clear() = waits.clear()
}
