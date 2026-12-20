package com.oddbitlab.hox.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import java.io.File

internal const val INSTALL_STATUS_ACTION = "com.oddbitlab.hox.update.INSTALL_STATUS"

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != INSTALL_STATUS_ACTION) return
        val confirmation: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        // Restoring the card after a failed install hashes the downloaded APK: off the main thread, with
        // goAsync keeping the process alive until the worker finishes.
        val result = goAsync()
        UpdateCenter.installSessionStatusFromBroadcast(context, sessionId, status, message, confirmation) {
            result.finish()
        }
    }
}

internal object UpdateSessionInstall {
    fun install(context: Context, update: PlatformUpdate, file: File): Boolean {
        val installer = context.packageManager.packageInstaller
        var sessionId: Int? = null
        var session: PackageInstaller.Session? = null
        var committed = false
        return try {
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(update.size)
            }
            val id = installer.createSession(params)
            sessionId = id
            val opened = installer.openSession(id)
            session = opened
            opened.openWrite("hox-update.apk", 0, update.size).use { output ->
                file.inputStream().use { input -> input.copyTo(output, 256 * 1024) }
                opened.fsync(output)
            }
            val callback = Intent(context, UpdateInstallReceiver::class.java).setAction(INSTALL_STATUS_ACTION)
            val pending = PendingIntent.getBroadcast(context, id, callback,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            opened.commit(pending.intentSender)
            committed = true
            true
        } catch (e: Exception) {
            HexProblems.record(context, ProblemArea.Settings, ProblemLevel.Error, "update_install_session_start_failed", e)
            if (!committed) {
                try {
                    session?.abandon() ?: sessionId?.let(installer::abandonSession)
                } catch (_: Exception) {}
            }
            false
        } finally {
            try { session?.close() } catch (_: Exception) {}
        }
    }
}

internal fun cleanInstallerStatusMessage(message: String?): String {
    val clean = message.orEmpty().replace(Regex("\\p{C}"), " ").replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return "none"
    return clean.split(' ').joinToString(" ") { token ->
        if ('/' in token || '\\' in token || token.startsWith("content:", ignoreCase = true) ||
            token.startsWith("file:", ignoreCase = true)) "[path]" else token
    }.take(180)
}
