package com.oddbitlab.hox.update

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.parakeetSupported
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Publisher-controlled update state. Checks are signed, rate limited, and never carry identifiers. */
internal object UpdateCenter {
    private const val PREFS = "hoxUpdates"
    private const val AUTOMATIC = "automatic"
    private const val BETA = "beta"
    private const val LAST_CHECK = "lastCheck"
    private const val CURRENT_VERSION_CODE = "currentVersionCode"
    private const val STRIP_DISMISSED = "stripDismissedVersionCode"
    private const val MOX_VERSION = "moxVersion"
    private const val MOX_PREVIOUS = "moxPrevious"
    private const val APP_UPDATE_JSON = "appUpdateJson"
    private const val PENDING_VERSION_CODE = "pendingInstallVersionCode"
    private const val PENDING_SHA256 = "pendingInstallSha256"
    private const val PENDING_SAVED_BY = "pendingInstallSavedBy"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    const val CURRENT_MOX_VERSION = "2.0.0"

    data class ModelOffer(val model: ModelUpdate, val variant: ModelVariant, val needsAppUpdate: Boolean = false)

    sealed interface AppTransfer {
        data object Idle : AppTransfer
        data class Downloading(val done: Long, val total: Long) : AppTransfer
        data class Ready(val fileName: String) : AppTransfer
        data object Failed : AppTransfer
        data object NoSpace : AppTransfer
    }

    data class Snapshot(
        val checking: Boolean = false,
        val checkFailed: Boolean = false,
        val automatic: Boolean = true,
        val beta: Boolean = false,
        val appUpdate: PlatformUpdate? = null,
        val modelOffer: ModelOffer? = null,
        val transfer: AppTransfer = AppTransfer.Idle,
    )

    var state by mutableStateOf(Snapshot())
        private set

    /** Every state write funnels through this one lock, so a read-modify-write from any thread cannot land inside
     * another writer's read and lose its change. The lock is this object's own monitor — the same one [check],
     * [downloadAppUpdate] and [cleanOldApks] already take — so it is reentrant with them and adds no lock order.
     * Who can wait on it: the check thread, the download thread, the open and install workers and main, each only
     * for another write's few microseconds; the transforms are pure copies, and network, hashing and prefs work
     * stay outside it. */
    @Synchronized private fun writeState(transform: (Snapshot) -> Snapshot) {
        state = transform(state)
    }

    /** The downloaded card is restored once in a process; resume-time install validation is keyed by its marker. */
    @Volatile private var restoreChecked = false
    private val sessionFallbacks = ConcurrentHashMap.newKeySet<Int>()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun automatic(context: Context) = prefs(context).getBoolean(AUTOMATIC, true)
    /** Fixed at today's default (false): Try new versions early went away with the new settings layout,
     * so only stable app and model updates are offered, whatever was stored. */
    fun beta(context: Context) = false

    fun setAutomatic(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(AUTOMATIC, on).apply()
        writeState { it.copy(automatic = on) }
    }

    fun setBeta(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(BETA, on).apply()
        writeState { it.copy(beta = on) }
        if (!on) {
            latestModelOffer = null
            writeState { it.copy(appUpdate = null, modelOffer = null) }
        }
    }

    fun moxPrevious(context: Context) = prefs(context).getString(MOX_PREVIOUS, null)

    /** A cold-open check: automatic only, at most once a day, and never on metered or roaming data. Before it, a
     * verified download is put back on the card and an install interrupted by the permission screen is resumed.
     * The whole body runs on [openExecutor]: restoring a download hashes the whole APK, and that never runs
     * on the main thread — opens serialize on one daemon thread so two resumes cannot interleave. */
    fun appOpened(context: Context) {
        openExecutor.execute { appOpenedOnWorker(context.applicationContext) }
    }

    private fun appOpenedOnWorker(app: Context) {
        if (!restoreChecked) {
            restoreChecked = true
            restoreDownloaded(app)
        }
        val hadPendingInstall = pendingInstall(app) != null
        resumePendingInstall(app)
        // Drop already-installed or superseded update APKs only when no download or pending install is active.
        if (!hadPendingInstall && state.transfer !is AppTransfer.Downloading && pendingInstall(app) == null) {
            cleanOldApks(app, keep = state.appUpdate?.let { apkFile(app, it) })
        }
        if (!automatic(app)) return
        val last = prefs(app).getLong(LAST_CHECK, 0L)
        if (!checkDue(System.currentTimeMillis(), last)) return
        if (freeNetworkForAutomaticUpdates(app) != true) return
        check(app, manual = false)
    }

    /** A last check dated after [now] was stamped by a clock since corrected: it must not hold checks back until then. */
    internal fun checkDue(now: Long, last: Long) = now - last !in 0 until DAY_MS

    /** Opens serialize on one daemon thread: the restore and resume decisions hash the downloaded APK. */
    private val openExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Hox update open").apply { isDaemon = true }
    }

    /** Tests: waits until every open submitted so far has finished. */
    internal fun awaitOpenForTest() {
        openExecutor.submit(Runnable {}).get(5, TimeUnit.SECONDS)
    }

    @Synchronized fun check(context: Context, manual: Boolean) {
        if (state.checking) return
        val app = context.applicationContext
        val automatic = automatic(app)
        val beta = beta(app)
        writeState { it.copy(checking = true, checkFailed = false, automatic = automatic, beta = beta) }
        Thread({
            prefs(app).edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
            val manifest = try {
                UpdateNetwork.fetchManifest()
            } catch (_: Exception) {
                null
            }
            finishCheck(app, manifest, manual)
        }, "Hox update check").start()
    }

    internal fun finishCheck(app: Context, manifest: UpdateManifest?, manual: Boolean) {
        if (manifest != null) applyManifest(app, manifest)
        // Remembered for this build only, and before the state write that makes the page read it again.
        val current = manifest != null && state.appUpdate == null && state.modelOffer == null
        prefs(app).edit().putLong(CURRENT_VERSION_CODE, if (current) BuildConfig.VERSION_CODE.toLong() else 0L).apply()
        writeState { it.copy(checking = false, checkFailed = manifest == null && manual) }
    }

    /** Whether the last check worked and found nothing newer than this build. */
    fun upToDate(context: Context) =
        prefs(context).getLong(CURRENT_VERSION_CODE, 0L) == BuildConfig.VERSION_CODE.toLong()

    /** The keyboard's update line, closed for good for one version; Home still shows the update. */
    fun stripDismissed(context: Context, versionCode: Long) = prefs(context).getLong(STRIP_DISMISSED, 0L) == versionCode
    fun dismissStrip(context: Context, versionCode: Long) = prefs(context).edit().putLong(STRIP_DISMISSED, versionCode).apply()

    private fun applyManifest(app: Context, manifest: UpdateManifest) {
        val beta = beta(app)
        val stablePlatform = manifest.platforms["android"]
        val betaPlatform = if (beta) manifest.betaPlatforms["android"] else null
        val platform = listOfNotNull(stablePlatform, betaPlatform).maxWithOrNull { left, right -> compareVersions(left.version, right.version) }
        val appUpdate = platform?.takeIf { isNewerAppUpdate(it) }

        val candidates = manifest.models.filter { it.id == "mox" } +
            if (beta) manifest.betaModels.filter { it.id == "mox" } else emptyList()
        val newest = candidates.maxWithOrNull { left, right -> compareVersions(left.version, right.version) }
        val offer = newest?.let { model ->
            modelOfferFor(model, installedMoxVersion(app), ramMb(app), BuildConfig.VERSION_NAME,
                parakeetSupported(), CustomModels.list(app).map { it.sha256 }.toSet())
        }
        latestModelOffer = offer
        writeState { it.copy(appUpdate = appUpdate, modelOffer = offer.takeIf { moxWanted(app) }) }
        saveAppUpdate(app, appUpdate)
        if (appUpdate == null) clearPendingInstall(app)
    }

    private fun ramMb(context: Context): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return 0
        return info.totalMem / (1024 * 1024)
    }

    /** The Mox version the phone is taken to have. A recorded key wins; with none, a Mox file matching this
     * build's pin means the pinned version, and anything else — an older Mox, or none — claims "0", never the
     * current version: claiming it would suppress the offer of the Mox the phone does not have. */
    fun installedMoxVersion(context: Context): String {
        val saved = prefs(context).getString(MOX_VERSION, null)
        if (saved != null) return saved
        return if (CustomModels.list(context).any { Mox.isMox(it) }) CURRENT_MOX_VERSION else "0"
    }

    /** The pinned Mox a setup or models-page download just installed: its version is the one this build pins,
     * so the update check stops misjudging what this phone has. */
    fun recordPinnedMoxInstalled(context: Context) {
        prefs(context).edit().putString(MOX_VERSION, CURRENT_MOX_VERSION).apply()
    }

    fun recordMoxInstalled(context: Context, version: String, previousId: String?) {
        prefs(context).edit().putString(MOX_VERSION, version).apply()
        if (!previousId.isNullOrEmpty()) prefs(context).edit().putString(MOX_PREVIOUS, previousId).apply()
        latestModelOffer = null
        writeState { it.copy(modelOffer = null) }
    }

    /** The offer the last check found, kept while Mox is off or away so switching it on shows it again. */
    @Volatile private var latestModelOffer: ModelOffer? = null

    /** A Mox update is for somebody who has a Mox and uses it. */
    private fun moxWanted(context: Context) = SpeechPreferences(context).mox && Mox.any(context)

    /** Mox was switched, added or deleted: its update shows or goes accordingly. */
    fun moxChanged(context: Context) {
        val offer = latestModelOffer ?: return
        writeState { it.copy(modelOffer = offer.takeIf { moxWanted(context) }) }
    }

    fun rollbackMox(context: Context) {
        val previous = moxPrevious(context) ?: return
        if (CustomModels.list(context).any { it.id == previous }) {
            CustomModels.select(context, previous)
            prefs(context).edit().remove(MOX_PREVIOUS).putString(MOX_VERSION, CURRENT_MOX_VERSION).apply()
        }
    }

    private fun updateDirectory(context: Context) = File(context.cacheDir, "updates")
    private fun apkFile(context: Context, update: PlatformUpdate) = File(updateDirectory(context), "hox-${update.versionCode}.apk")

    private data class StoredUpdate(val update: PlatformUpdate, val beta: Boolean)

    /** The update metadata needed to bring back the same card after a process restart. The copy in preferences is
     * treated as untrusted input and checked against the same shape the signed manifest enforces. */
    private fun saveAppUpdate(context: Context, update: PlatformUpdate?) {
        val edit = prefs(context).edit()
        if (update == null) edit.remove(APP_UPDATE_JSON)
        else edit.putString(APP_UPDATE_JSON, JSONObject().apply {
            put("platform", update.platform)
            put("version", update.version)
            put("versionCode", update.versionCode)
            put("url", update.url)
            put("size", update.size)
            put("sha256", update.sha256)
            put("minOs", update.minOs)
            put("beta", beta(context))
            put("changelog", JSONObject().apply {
                for ((language, sections) in listOf("en" to update.changelog.en, "fr" to update.changelog.fr)) {
                    put(language, JSONObject().apply {
                        for ((section, lines) in sections) put(section, JSONArray().apply { lines.forEach { put(it) } })
                    })
                }
            })
        }.toString())
        edit.commit()
    }

    private fun readAppUpdate(context: Context): StoredUpdate? {
        val text = prefs(context).getString(APP_UPDATE_JSON, null) ?: return null
        return runCatching {
            val item = JSONObject(text)
            fun changes(): LocalizedChanges {
                val changelog = item.optJSONObject("changelog")
                return LocalizedChanges(changeSections(changelog?.optJSONObject("en")),
                    changeSections(changelog?.optJSONObject("fr")))
            }
            val digest = item.getString("sha256").lowercase()
            val update = PlatformUpdate(item.getString("platform"), item.getString("version"), item.getLong("versionCode"),
                item.getString("url"), item.getLong("size"), digest, item.opt("minOs")?.toString() ?: "", changes())
            if (update.platform != "android" || update.version.isBlank() || update.versionCode <= 0 || update.size <= 0 ||
                !Regex("[0-9a-f]{64}").matches(digest) || !allowedDownloadUrl(update.url)) null
            else StoredUpdate(update, item.optBoolean("beta", false))
        }.getOrNull()
    }

    /** A saved update only comes back while it is still newer than this build and, for one that came from the beta
     * channel, while beta updates are on. */
    private fun savedAppUpdate(context: Context): PlatformUpdate? {
        val stored = readAppUpdate(context) ?: return null
        if (stored.beta && !beta(context)) return null
        return stored.update.takeIf { isNewerAppUpdate(it) }
    }

    private fun savePendingInstall(context: Context, pending: PendingInstall) {
        // The permission change can end this process before SharedPreferences' asynchronous write flushes.
        prefs(context).edit()
            .putLong(PENDING_VERSION_CODE, pending.versionCode)
            .putString(PENDING_SHA256, pending.sha256)
            .putLong(PENDING_SAVED_BY, pending.savedByVersionCode)
            .commit()
    }

    private fun pendingInstall(context: Context): PendingInstall? {
        val code = prefs(context).getLong(PENDING_VERSION_CODE, 0L)
        val digest = prefs(context).getString(PENDING_SHA256, null)
        return if (code > 0 && !digest.isNullOrBlank()) PendingInstall(code, digest,
            prefs(context).getLong(PENDING_SAVED_BY, 0L)) else null
    }

    private fun clearPendingInstall(context: Context) {
        prefs(context).edit().remove(PENDING_VERSION_CODE).remove(PENDING_SHA256).remove(PENDING_SAVED_BY).commit()
    }

    /** The APK bytes as they are now, with the digest empty when the size already rules the file out. */
    private fun downloadedApk(context: Context, update: PlatformUpdate): DownloadedApk? {
        val file = apkFile(context, update)
        if (!file.isFile) return null
        if (file.length() != update.size) return DownloadedApk(file.length(), "")
        return DownloadedApk(file.length(), UpdateNetwork.sha256(file))
    }

    /** Brings back a card whose verified APK survived a process restart; a missing or changed download is just an
     * update that can be downloaded again. */
    private fun restoreDownloaded(context: Context): Boolean {
        val update = state.appUpdate ?: savedAppUpdate(context) ?: return false
        if (state.appUpdate == null) writeState { if (it.appUpdate == null) it.copy(appUpdate = update) else it }
        val file = downloadedApk(context, update)
        val valid = file != null && file.size == update.size && file.sha256.equals(update.sha256, ignoreCase = true)
        val readyName = apkFile(context, update).name
        writeState {
            if (valid) it.copy(transfer = AppTransfer.Ready(readyName))
            else if (it.transfer is AppTransfer.Ready) it.copy(transfer = AppTransfer.Idle)
            else it
        }
        return valid
    }

    /** Android returns here after the unknown-apps screen. Exactly one install request is made for a marker, and only
     * after the already downloaded bytes hash to the update they were saved for. */
    private fun resumePendingInstall(context: Context) {
        val pending = pendingInstall(context) ?: return
        val update = state.appUpdate ?: savedAppUpdate(context)
        if (update != null && state.appUpdate == null) writeState { if (it.appUpdate == null) it.copy(appUpdate = update) else it }
        val plan = PendingInstallDecision.resume(pending, update, update?.let { downloadedApk(context, it) },
            context.packageManager.canRequestPackageInstalls(), BuildConfig.VERSION_CODE.toLong())
        if (plan.clearMarker) clearPendingInstall(context)
        if (plan.showDownloadState) writeState { it.copy(transfer = AppTransfer.Idle) }
        if (plan.keepReadyCard && update != null) {
            val readyName = apkFile(context, update).name
            writeState { if (it.transfer !is AppTransfer.Ready) it.copy(transfer = AppTransfer.Ready(readyName)) else it }
        }
        if (plan.install) installDownloaded(context)
    }

    /** Delete stale update files. Skips cleanup during an active download or while a pending install marker exists,
     * and keeps the APK currently ready to install along with its partial download. */
    @Synchronized fun cleanOldApks(context: Context, keep: File? = null) {
        if (state.transfer is AppTransfer.Downloading || pendingInstall(context) != null) return
        if (state.transfer is AppTransfer.Ready && keep == null) return
        val keepName = keep?.name
        val keepPartName = keepName?.let { "$it.part" }
        updateDirectory(context).listFiles()?.forEach { file ->
            val isApkOrPart = file.name.endsWith(".apk") || file.name.endsWith(".apk.part")
            if (file.isFile && isApkOrPart && file.name != keepName && file.name != keepPartName) file.delete()
        }
    }

    @Synchronized fun downloadAppUpdate(context: Context) {
        val update = state.appUpdate ?: return
        if (state.transfer is AppTransfer.Downloading || state.transfer is AppTransfer.Ready) return
        val app = context.applicationContext
        clearPendingInstall(app)
        saveAppUpdate(app, update)
        val target = apkFile(app, update)
        cleanOldApks(app, target)
        writeState { it.copy(transfer = AppTransfer.Downloading(0, update.size)) }
        Thread({
            var noSpace = false
            val ok = try {
                UpdateNetwork.downloadFile(update.url, target, update.size, update.sha256,
                    noSpace = { noSpace = true },
                    progress = { done, total ->
                        writeState {
                            if (it.transfer is AppTransfer.Downloading) it.copy(transfer = AppTransfer.Downloading(done, total)) else it
                        }
                    })
            } catch (e: Exception) {
                // Defense in depth around the transfer: a failed download ends as Failed, never as a dead process.
                HexProblems.record(app, ProblemArea.Settings, ProblemLevel.Error, "app_update_download_failed", e)
                false
            }
            val fileName = target.name
            val failed = if (noSpace) AppTransfer.NoSpace else AppTransfer.Failed
            writeState { it.copy(transfer = if (ok) AppTransfer.Ready(fileName) else failed) }
        }, "Hox app update download").start()
    }

    /** Hands the verified APK to Android's installer. False means the system permission screen was opened first;
     * in that case the verified file's identity is persisted so Hox can finish the install when it resumes. */
    fun installDownloaded(context: Context): Boolean {
        val update = state.appUpdate ?: return true
        val file = apkFile(context, update)
        val plan = PendingInstallDecision.pressed(update, downloadedApk(context, update),
            context.packageManager.canRequestPackageInstalls(), BuildConfig.VERSION_CODE.toLong())
        if (plan.clearMarker) clearPendingInstall(context)
        if (plan.showDownloadState) {
            writeState { it.copy(transfer = AppTransfer.Idle) }
            return true
        }
        plan.markerToSave?.let {
            saveAppUpdate(context, update)
            savePendingInstall(context, it)
        }
        if (plan.openPermission) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        if (!plan.install) return true
        val app = context.applicationContext
        if (!UpdateSessionInstall.install(app, update, file)) fallbackInstall(app)
        return true
    }

    /** The Install tap from the settings screen: the decision — and any hashing of the downloaded APK — runs
     * on a worker, never on the tapping thread. */
    fun installDownloadedFromUi(context: Context) {
        val app = context.applicationContext
        Thread({ installDownloaded(app) }, "Hox update install").apply { isDaemon = true }.start()
    }

    internal fun installSessionStatus(context: Context, sessionId: Int, status: Int, statusMessage: String?, confirmation: Intent?) {
        val app = context.applicationContext
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                var started = false
                var recorded = false
                if (confirmation != null) {
                    try {
                        app.startActivity(Intent(confirmation).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        started = true
                    } catch (e: Exception) {
                        recorded = true
                        HexProblems.record(app, ProblemArea.Settings, ProblemLevel.Error,
                            "update_install_confirmation_start_failed status=$status", e)
                    }
                }
                if (!started) {
                    if (!recorded) HexProblems.record(app, ProblemArea.Settings, ProblemLevel.Error,
                        "update_install_confirmation_missing status=$status")
                    fallbackOnce(app, sessionId)
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> restoreDownloaded(app)
            else -> {
                HexProblems.record(app, ProblemArea.Settings, ProblemLevel.Error,
                    "update_install_session_failed status=$status message=${cleanInstallerStatusMessage(statusMessage)}")
                restoreDownloaded(app)
                fallbackOnce(app, sessionId)
            }
        }
    }

    /** The installer's status broadcast, handled on [openExecutor] like an open: a failed install puts the
     * card back by hashing the downloaded APK, and that never runs on the receiver's main thread. [finish]
     * is the goAsync result, run once the work is done. */
    internal fun installSessionStatusFromBroadcast(context: Context, sessionId: Int, status: Int,
                                                   statusMessage: String?, confirmation: Intent?, finish: () -> Unit) {
        val app = context.applicationContext
        openExecutor.execute {
            try {
                installSessionStatus(app, sessionId, status, statusMessage, confirmation)
            } finally {
                finish()
            }
        }
    }

    private fun fallbackOnce(context: Context, sessionId: Int) {
        if (sessionFallbacks.add(sessionId)) fallbackInstall(context)
    }

    private fun fallbackInstall(context: Context) {
        if (!restoreDownloaded(context)) return
        val update = state.appUpdate ?: return
        if (!startViewInstall(context, apkFile(context, update))) openWebsite(context)
    }

    private fun startViewInstall(context: Context, file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        // Some phones ignore an install request that has no explicit APK type, so the type is always given.
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(uri, APK_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        for (intent in listOf(view, install)) {
            try { context.startActivity(intent); return true } catch (_: ActivityNotFoundException) {} catch (_: SecurityException) {}
        }
        return false
    }

    /** The public download page, for phones whose installer will not take the file from Hox. */
    fun openWebsite(context: Context) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(WEBSITE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {}
    }

    private const val APK_TYPE = "application/vnd.android.package-archive"
    private const val WEBSITE = "https://oddbitlab.com/hox/"

    fun resetForTest() {
        awaitOpenForTest()
        writeState { Snapshot() }
        restoreChecked = false
        sessionFallbacks.clear()
    }

    internal fun setStateForTest(snapshot: Snapshot) {
        writeState { snapshot }
    }
}

/** Whether an update is newer than this build: a newer version code, a version name not older than this build's
 * (the comparison strips a "-test" suffix, so a test build is offered the release carrying the same number — an
 * equal name with a newer code is an upgrade, an older name never is), and a high enough Android. */
internal fun isNewerAppUpdate(update: PlatformUpdate): Boolean =
    update.versionCode > BuildConfig.VERSION_CODE &&
        compareVersions(update.version, BuildConfig.VERSION_NAME) >= 0 &&
        Build.VERSION.SDK_INT >= (update.minOs.toIntOrNull() ?: Int.MAX_VALUE)

/** The Mox offer a manifest model becomes, or null. Pure — every input is given, so each rule is testable.
 * Never on a processor Hox itself calls too old (the download button would sit there dead and silent), never
 * what is already installed, never a version not newer than the installed one. */
internal fun modelOfferFor(model: ModelUpdate, installedVersion: String, ramMb: Long, appVersion: String,
                           supported: Boolean, installedSha256s: Set<String>): UpdateCenter.ModelOffer? {
    if (!supported) return null
    if (compareVersions(model.version, installedVersion) <= 0) return null
    return when (val fit = modelFit(model, appVersion, ramMb, "android", setOf("cohere_v2", "parakeet", "whisper"), 1)) {
        is ModelFit.CanUse -> {
            val already = installedSha256s.any { it.equals(fit.variant.sha256, ignoreCase = true) }
            if (already) null else UpdateCenter.ModelOffer(model, fit.variant)
        }
        ModelFit.NeedsAppUpdate -> UpdateCenter.ModelOffer(model, ModelVariant("", emptyList(), 0, "", 0, ""), needsAppUpdate = true)
        ModelFit.NoSuitableVariant -> null
    }
}
