package com.oddbitlab.hox

import android.app.Application
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStorage

/** Process start for every entry point (the app, the IME and the quick-settings activities). */
class HexApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        HexProblems.install(this)
        // Before any screen starts: a download begun from a screen must already know that screen is in front.
        ModelImportJob.watchScreens(this)
        // Not only when the app is opened: a keyboard-only upgrader must not keep stale model files forever.
        // Once per process, off the main thread at background priority, and never under a running transfer.
        ModelStorage.cleanLeftoversAsync(this)
    }
}
