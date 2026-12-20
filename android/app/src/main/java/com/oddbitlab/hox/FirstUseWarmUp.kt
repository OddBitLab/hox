package com.oddbitlab.hox

import android.content.Context
import android.os.Process
import com.oddbitlab.hox.keyboard.ClipboardDiagnostics
import com.oddbitlab.hox.keyboard.ClipboardHistory
import com.oddbitlab.hox.keyboard.ClipboardOffer
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.typing.TypingPreferences
import java.util.concurrent.atomic.AtomicBoolean

/** Starts the first-use file loads of the problem log, clipboard diagnostics and (when enabled) clipboard history
 * and its offer reference once per process on a single daemon thread, from HexKeyboard.onCreate and
 * MainActivity.onCreate. The lazy holders stay thread-safe and the main-thread loaders are unchanged: if the warm-up
 * has not finished (or failed), the main thread loads as before. */
internal object FirstUseWarmUp {
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        runCatching {
            Thread({
                // Keep default priority because this thread acquires the same monitors the main thread may wait on;
                // running at THREAD_PRIORITY_BACKGROUND risks priority inversion during cold start.
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT) }
                warm(app)
            }, "Hox first-use warm-up").apply { isDaemon = true }.start()
        }
    }

    internal fun warm(app: Context) {
        // Each load is independent and no failure may escape the warm-up thread.
        runCatching { HexProblems.entries(app) }
        runCatching { ClipboardDiagnostics.events(app) }
        if (runCatching { TypingPreferences(app).clipboardHistory }.getOrDefault(false)) {
            runCatching { ClipboardHistory.items(app) }
            runCatching { ClipboardOffer.reference(app) }
        }
    }
}
