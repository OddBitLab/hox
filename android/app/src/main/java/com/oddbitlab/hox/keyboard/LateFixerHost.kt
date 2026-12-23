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
import com.oddbitlab.hox.typing.FixerModel
import com.oddbitlab.hox.typing.LateFixer
import java.io.FileInputStream
import java.nio.channels.FileChannel
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** One thread, serial, that ends after [idleMs] without work. Not shut down: the engine keeps the fixer and may ask again. */
internal fun lateFixerExecutor(idleMs: Long = 30_000): Executor =
    ThreadPoolExecutor(1, 1, idleMs, TimeUnit.MILLISECONDS, LinkedBlockingQueue()) { Thread(it, "hex-fixer") }
        .apply { allowCoreThreadTimeOut(true) }

/** The process's one late-correction model, so it and its error count outlive the keyboard service; null in a build
 * without the model. */
internal object LateFixerHost {
    private var fixer: LateFixer? = null

    fun get(context: Context): LateFixer? {
        if (!BuildConfig.FIXER) return null
        fixer?.let { return it }
        val app = context.applicationContext
        val assets = app.assets
        val main = Handler(Looper.getMainLooper())
        val thread = lateFixerExecutor()
        return LateFixer(
            load = {
                FixerModel.load({ name ->
                    assets.openFd("${FixerModel.FOLDER}/$name").use { fd ->
                        FileInputStream(fd.fileDescriptor).use {
                            it.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                        }
                    }
                }, { assets.open("${FixerModel.FOLDER}/$it").bufferedReader() })
            },
            background = thread,
            main = { main.post(it) },
            later = { delay, task -> main.postDelayed(task, delay) },
            clock = SystemClock::uptimeMillis,
            problem = { message, error -> HexProblems.record(app, ProblemArea.Suggestions, ProblemLevel.Error, message, error) },
            log = if (BuildConfig.DEBUG) { line -> Log.d("HexFixer", line) } else null,
            memory = { "pss_kb=${Debug.getPss()}" },
        ).also { fixer = it }
    }
}
