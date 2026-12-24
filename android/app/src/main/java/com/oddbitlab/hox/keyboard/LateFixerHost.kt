package com.oddbitlab.hox.keyboard

import android.content.Context
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.typing.FixerModel
import com.oddbitlab.hox.typing.LateFixer
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One thread, serial, that ends after [idleMs] without work. Not shut down: the engine keeps the fixer and may ask again. */
internal fun lateFixerExecutor(idleMs: Long = 30_000): Executor =
    ThreadPoolExecutor(1, 1, idleMs, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { Thread(it, "hex-fixer") }
        .apply { allowCoreThreadTimeOut(true) }

/** The process's one late-correction model, so it and its error count outlive the keyboard service; null in a build
 * that can't run it. The graphs are [TypeModel]'s downloaded files, the three tables are in the APK. */
internal object LateFixerHost {
    private var fixer: LateFixer? = null
    private val failing = MutableStateFlow(false)

    /** Type is here but failed to start or to answer too often, so nothing asks it: its row says so. */
    val failed = failing.asStateFlow()

    /** The row's Try again: the model loads now, and [failed] says how that went. */
    fun retry(context: Context) { get(context)?.retry() }

    /** Type's files were deleted: what failed with them says nothing of the next ones. */
    fun filesGone() { fixer?.forgive() }

    internal fun failedForTest(on: Boolean) { failing.value = on }

    fun get(context: Context): LateFixer? {
        if (!BuildConfig.FIXER) return null
        return fixer ?: create(context).also { fixer = it }
    }

    internal fun create(context: Context, thread: Executor = lateFixerExecutor()): LateFixer {
        val app = context.applicationContext
        val assets = app.assets
        val main = Handler(Looper.getMainLooper())
        TypeModel.refresh(app)
        return LateFixer(
            load = {
                // Hashed once, here off the main thread, before the first load: a bad file goes and nothing loads.
                TypeModel.verified(app)?.let { (encoder, head) ->
                    FixerModel.load({ name ->
                        val file = if (name.startsWith("encoder")) encoder else head
                        FileInputStream(file).use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length()) }
                    }, { assets.open("${FixerModel.FOLDER}/$it").bufferedReader() })
                }
            },
            available = { TypeModel.here },
            background = thread,
            main = { main.post(it) },
            later = { delay, task -> main.postDelayed(task, delay) },
            clock = SystemClock::uptimeMillis,
            problem = { message, error -> HexProblems.record(app, ProblemArea.Suggestions, ProblemLevel.Error, message, error) },
            log = if (BuildConfig.DEBUG) { line -> Log.d("HexFixer", line) } else null,
            memory = { "pss_kb=${Debug.getPss()}" },
            brokenChanged = { failing.value = it },
        )
    }
}
