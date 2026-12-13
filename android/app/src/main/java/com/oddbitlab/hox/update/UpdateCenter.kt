package com.oddbitlab.hox.update

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.Mox
import java.io.File

/** Publisher-controlled update state. Checks are signed, rate limited, and never carry identifiers. */
internal object UpdateCenter {
    private const val PREFS = "hoxUpdates"
    private const val AUTOMATIC = "automatic"
    private const val BETA = "beta"
    private const val LAST_CHECK = "lastCheck"
    private const val MOX_VERSION = "moxVersion"
    private const val MOX_PREVIOUS = "moxPrevious"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    const val CURRENT_MOX_VERSION = "2.0.0"

    data class ModelOffer(val model: ModelUpdate, val variant: ModelVariant, val needsAppUpdate: Boolean = false)

    sealed interface AppTransfer {
        data object Idle : AppTransfer
        data class Downloading(val done: Long, val total: Long) : AppTransfer
        data class Ready(val fileName: String) : AppTransfer
        data object Failed : AppTransfer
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

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun automatic(context: Context) = prefs(context).getBoolean(AUTOMATIC, true)
    fun beta(context: Context) = prefs(context).getBoolean(BETA, false)

    fun setAutomatic(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(AUTOMATIC, on).apply()
        state = state.copy(automatic = on)
    }

    fun setBeta(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(BETA, on).apply()
        state = state.copy(beta = on)
        if (!on) state = state.copy(appUpdate = null, modelOffer = null)
    }

    fun moxPrevious(context: Context) = prefs(context).getString(MOX_PREVIOUS, null)

    /** A cold-open check: automatic only, at most once a day, and never on metered or roaming data. */
    fun appOpened(context: Context) {
        val app = context.applicationContext
        if (!automatic(app)) return
        val last = prefs(app).getLong(LAST_CHECK, 0L)
        if (System.currentTimeMillis() - last < DAY_MS) return
        if (freeNetworkForAutomaticUpdates(app) != true) return
        check(app, manual = false)
    }

    @Synchronized fun check(context: Context, manual: Boolean) {
        if (state.checking) return
        val app = context.applicationContext
        state = state.copy(checking = true, checkFailed = false, automatic = automatic(app), beta = beta(app))
        Thread({
            prefs(app).edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply()
            val manifest = try {
                UpdateNetwork.fetchManifest()
            } catch (_: Exception) {
                null
            }
            if (manifest == null) {
                state = state.copy(checking = false, checkFailed = manual)
            } else {
                applyManifest(app, manifest)
                state = state.copy(checking = false, checkFailed = false)
            }
        }, "Hox update check").start()
    }

    private fun applyManifest(app: Context, manifest: UpdateManifest) {
        val beta = beta(app)
        val stablePlatform = manifest.platforms["android"]
        val betaPlatform = if (beta) manifest.betaPlatforms["android"] else null
        val platform = listOfNotNull(stablePlatform, betaPlatform).maxWithOrNull { left, right -> compareVersions(left.version, right.version) }
        val appUpdate = platform?.takeIf {
            it.versionCode > BuildConfig.VERSION_CODE && compareVersions(it.version, BuildConfig.VERSION_NAME) > 0 &&
                Build.VERSION.SDK_INT >= (it.minOs.toIntOrNull() ?: Int.MAX_VALUE)
        }

        val candidates = manifest.models.filter { it.id == "mox" } +
            if (beta) manifest.betaModels.filter { it.id == "mox" } else emptyList()
        val newest = candidates.maxWithOrNull { left, right -> compareVersions(left.version, right.version) }
        val offer = newest?.let { model ->
            if (compareVersions(model.version, installedMoxVersion(app)) <= 0) null else {
                val ram = ramMb(app)
                when (val fit = modelFit(model, BuildConfig.VERSION_NAME, ram, "android", setOf("cohere_v2", "parakeet", "whisper"), 1)) {
                    is ModelFit.CanUse -> {
                        val already = CustomModels.list(app).any { it.sha256.equals(fit.variant.sha256, ignoreCase = true) }
                        if (already) null else ModelOffer(model, fit.variant)
                    }
                    ModelFit.NeedsAppUpdate -> ModelOffer(model, ModelVariant("", emptyList(), 0, "", 0, ""), needsAppUpdate = true)
                    ModelFit.NoSuitableVariant -> null
                }
            }
        }
        state = state.copy(appUpdate = appUpdate, modelOffer = offer)
    }

    private fun ramMb(context: Context): Long {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info) ?: return 0
        return info.totalMem / (1024 * 1024)
    }

    fun installedMoxVersion(context: Context) = prefs(context).getString(MOX_VERSION, CURRENT_MOX_VERSION) ?: CURRENT_MOX_VERSION

    fun recordMoxInstalled(context: Context, version: String, previousId: String?) {
        prefs(context).edit().putString(MOX_VERSION, version).apply()
        if (!previousId.isNullOrEmpty()) prefs(context).edit().putString(MOX_PREVIOUS, previousId).apply()
        state = state.copy(modelOffer = null)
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

    /** Delete stale update files. The APK currently ready to install and its partial download are the only ones kept. */
    fun cleanOldApks(context: Context, keep: File? = null) {
        updateDirectory(context).listFiles()?.forEach { file ->
            if (file != keep && file.name != keep?.name + ".part" && (file.name.endsWith(".apk") || file.name.endsWith(".apk.part"))) file.delete()
        }
    }

    @Synchronized fun downloadAppUpdate(context: Context) {
        val update = state.appUpdate ?: return
        if (state.transfer is AppTransfer.Downloading || state.transfer is AppTransfer.Ready) return
        val app = context.applicationContext
        val target = apkFile(app, update)
        cleanOldApks(app, target)
        state = state.copy(transfer = AppTransfer.Downloading(0, update.size))
        Thread({
            val ok = UpdateNetwork.downloadFile(update.url, target, update.size, update.sha256,
                progress = { done, total ->
                    if (state.transfer is AppTransfer.Downloading) state = state.copy(transfer = AppTransfer.Downloading(done, total))
                })
            state = if (ok) state.copy(transfer = AppTransfer.Ready(target.name))
            else state.copy(transfer = AppTransfer.Failed)
        }, "Hox app update download").start()
    }

    /** Hands the verified APK to Android's installer. False means the system permission screen was opened first. */
    fun installDownloaded(context: Context): Boolean {
        val update = state.appUpdate ?: return true
        val file = apkFile(context, update)
        if (!file.isFile || file.length() != update.size || UpdateNetwork.sha256(file) != update.sha256) {
            state = state.copy(transfer = AppTransfer.Failed)
            return true
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                .setData(Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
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
        openWebsite(context)
        return true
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
        state = Snapshot()
    }
}
