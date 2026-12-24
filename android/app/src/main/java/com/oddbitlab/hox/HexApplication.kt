package com.oddbitlab.hox

import android.app.ActivityManager
import android.app.Application
import com.oddbitlab.hox.keyboard.ClipboardImages
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStorage
import com.oddbitlab.hox.speech.SpeechModel
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.trimReleasesModel

/** Process start for every entry point (the app, the IME and the quick-settings activities). */
class HexApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        HexProblems.install(this)
        HexProblems.dropOld(this)
        // Before any screen starts: a download begun from a screen must already know that screen is in front.
        ModelImportJob.watchScreens(this)
        TypeModel.start(this)
        // Not only when the app is opened: a keyboard-only upgrader must not keep stale model files forever.
        // Once per process, off the main thread at background priority, and never under a running transfer.
        ModelStorage.cleanLeftoversAsync(this)
    }

    // Clipboard thumbnails and the speech model go back on real memory pressure, whichever surface loaded them.
    // The model is a few hundred MB while loaded, and never goes under a dictation. UI_HIDDEN arrives for every keyboard hide on Android 14+ and is
    // numerically above RUNNING_LOW, so it alone must not reload 253 MB next time.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val memory = ActivityManager.MemoryInfo()
        runCatching { getSystemService(ActivityManager::class.java)?.getMemoryInfo(memory) }
        if (!trimReleasesModel(level, memory.lowMemory, memory.availMem)) return
        ClipboardImages.trimMemory()
        if (SpeechModel.dictatingCount == 0) SpeechModel.releaseSoon()
    }
}
