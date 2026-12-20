package com.oddbitlab.hox.update

/** The verified APK whose install is waiting for Android's unknown-apps permission. [savedByVersionCode] is the
 * build that saved the marker: a build older than it (the person went back a version) never auto-installs. */
internal data class PendingInstall(val versionCode: Long, val sha256: String, val savedByVersionCode: Long = 0L)

/** The size and digest of the APK file as they are right now. */
internal data class DownloadedApk(val size: Long, val sha256: String)

/** What the update code must do next. The Android side only persists state and starts the intents named here. */
internal data class InstallPlan(
    val install: Boolean = false,
    val openPermission: Boolean = false,
    val markerToSave: PendingInstall? = null,
    val clearMarker: Boolean = false,
    val keepReadyCard: Boolean = false,
    val showDownloadState: Boolean = false,
)

/** Install/resume decisions with no Android or file-system dependency, so every edge is unit-testable directly. */
internal object PendingInstallDecision {
    private fun matches(update: PlatformUpdate, file: DownloadedApk) =
        file.size == update.size && file.sha256.equals(update.sha256, ignoreCase = true)

    /** The Install action was tapped. [file] is null when the APK is missing; its contents are not trusted here. */
    fun pressed(update: PlatformUpdate, file: DownloadedApk?, canInstall: Boolean, runningVersionCode: Long): InstallPlan {
        if (file == null || !matches(update, file)) return InstallPlan(clearMarker = true, showDownloadState = true)
        if (!canInstall) return InstallPlan(
            openPermission = true,
            markerToSave = PendingInstall(update.versionCode, update.sha256, runningVersionCode),
            keepReadyCard = true,
        )
        return InstallPlan(install = true, clearMarker = true, keepReadyCard = true)
    }

    /** Hox resumed after Android's permission screen. A marker never installs anything unless the saved update and
     * the bytes on disk still agree exactly; without the permission the ready card simply stays where it was. */
    fun resume(pending: PendingInstall?, update: PlatformUpdate?, file: DownloadedApk?, canInstall: Boolean,
               runningVersionCode: Long): InstallPlan {
        if (pending == null) return InstallPlan()
        if (update == null || update.versionCode != pending.versionCode ||
            !update.sha256.equals(pending.sha256, ignoreCase = true) || file == null || !matches(update, file)) {
            return InstallPlan(clearMarker = true, showDownloadState = true)
        }
        // The marker was saved by a newer build than the one running — the person went back a version — so this
        // build must never launch the installer by itself. Clear it; the ready card stays for a manual tap.
        if (pending.savedByVersionCode > runningVersionCode) return InstallPlan(clearMarker = true, keepReadyCard = true)
        if (!canInstall) return InstallPlan(keepReadyCard = true)
        return InstallPlan(install = true, clearMarker = true)
    }
}
