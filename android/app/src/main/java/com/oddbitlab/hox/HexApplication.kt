package com.oddbitlab.hox

import android.app.Application
import com.oddbitlab.hox.problems.HexProblems

/** Process start for every entry point (the app, the IME and the quick-settings activities). */
class HexApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        HexProblems.install(this)
    }
}
