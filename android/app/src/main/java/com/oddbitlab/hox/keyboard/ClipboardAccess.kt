package com.oddbitlab.hox.keyboard

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Passive inspection of Android's clipboard app-op. HyperOS/MIUI uses that op for its own clipboard privacy
 * control; checking it never reads the clipboard and never logs its contents. */
internal object ClipboardAccess {
    private const val OP_READ_CLIPBOARD = "android:read_clipboard"

    fun opMode(context: Context): Int? {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return null
        return runCatching {
            ops.checkOpNoThrow(OP_READ_CLIPBOARD, Process.myUid(), context.packageName)
        }.getOrNull()
    }

    /** Only explicit denials count: MODE_DEFAULT and MODE_FOREGROUND can still let the default keyboard read. */
    fun denied(mode: Int?) = mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED

    /** Xiaomi, POCO and Redmi devices are the ones carrying MIUI/HyperOS's extra clipboard privacy control. */
    fun xiaomiFamily(): Boolean {
        val names = listOf(Build.MANUFACTURER, Build.BRAND, Build.DEVICE).joinToString(" ").lowercase()
        return listOf("xiaomi", "redmi", "poco").any { it in names }
    }

    fun modeName(mode: Int?) = when (mode) {
        AppOpsManager.MODE_ALLOWED -> "allowed"
        AppOpsManager.MODE_IGNORED -> "ignored"
        AppOpsManager.MODE_ERRORED -> "errored"
        AppOpsManager.MODE_DEFAULT -> "default"
        AppOpsManager.MODE_FOREGROUND -> "foreground"
        null -> "unknown"
        else -> "mode$mode"
    }
}

/** The user-facing clipboard-access hint is recorded once for the installation, not on every keyboard opening. */
internal object ClipboardAccessHint {
    private const val PREFS = "clipboard-access-hint"
    private const val RECORDED = "recorded"

    @Synchronized fun recordOnce(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(RECORDED, false)) return false
        prefs.edit().putBoolean(RECORDED, true).apply()
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, HexProblems.CLIPBOARD_ACCESS_HINT)
        return true
    }

    @Synchronized fun resetForTest(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
