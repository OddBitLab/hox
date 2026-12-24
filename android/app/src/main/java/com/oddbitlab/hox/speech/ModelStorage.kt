package com.oddbitlab.hox.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.update.ModelUpdateJob
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal data class StoredSpeechModel(val id: String, val name: String, val file: File, val sizeBytes: Long,
                                      val active: Boolean, val custom: Boolean,
                                      /** Never offered for removal: not in use only because it is switched off, or
                                       * not a speech model. */
                                      val kept: Boolean = false)

internal object ModelStorage {
    const val CUSTOM_DIR = "custom-models"
    private const val HOUR_MS = 60L * 60L * 1000L
    private const val DAY_MS = 24L * HOUR_MS
    private const val WEEK_MS = 7L * DAY_MS
    private const val ABANDONED_PART_MS = 14L * DAY_MS
    internal const val MAX_FORWARD_JUMP_MS = 14L * DAY_MS
    private val OLD_PINNED_MODEL_RE = Regex("^(whisper-small|parakeet-tdt_ctc-110m|type-encoder|type-head|type-encoder-new|type-head-new)-[0-9a-f]{64}\\.(bin|gguf|onnx|part)$")
    private val ORPHAN_CUSTOM_GGUF_RE = Regex("^custom-[0-9a-f]{16}\\.gguf$")
    private val cleanedOnce = AtomicBoolean(false)

    /** Any model transfer running in this process, whichever channel started it: the four starters refuse a
     * second one, and the cleanup never deletes under one. Lock-free on purpose: the starters call it while
     * holding their own channel's monitor, so it must take no other channel's lock. */
    internal fun transferActive(): Boolean =
        ModelImportJob.isActive || ModelUpdateJob.isActive || ModelStore.small.downloading || ModelStore.english.downloading ||
            TypeModel.downloading

    /** A transfer ended, in whichever channel: a Type download waiting its turn starts. Posted, so no caller holds its
     * own lock while another channel takes one. */
    internal fun transferEnded(context: Context) {
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { TypeModel.transferEnded(app) }
    }

    /** Runs [cleanLeftovers] once per process off the main thread at background priority. */
    fun cleanLeftoversAsync(context: Context) {
        if (!cleanedOnce.compareAndSet(false, true)) return
        val app = context.applicationContext
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            runCleanupSafely(app) { cleanLeftovers(app) }
        }, "Hox storage cleanup").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    internal fun runCleanupSafely(context: Context, action: () -> Unit) {
        runCatching(action).onFailure {
            runCatching {
                HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "storage_cleanup_failed", it)
            }
        }
    }

    internal fun isClockSane(now: Long, installTime: Long, lastGoodTime: Long): Boolean {
        if (now <= 0L) return false
        if (installTime > 0L && now < installTime) return false
        if (lastGoodTime > 0L && (now < lastGoodTime || now - lastGoodTime > MAX_FORWARD_JUMP_MS)) return false
        return true
    }

    internal fun isOlderThan(file: File, now: Long, thresholdMs: Long): Boolean {
        val modified = file.lastModified()
        if (modified <= 0L || modified > now) return false
        return now - modified > thresholdMs
    }

    private fun readPositiveLong(file: File): Long? =
        runCatching { file.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()?.takeIf { it > 0L } }.getOrNull()

    /** Removes obsolete pinned model files, abandoned temp/partial downloads, unused unpacked typing packs, and stale
     * cache files. Never deletes user data, active or rollback models, or recent resumable downloads. */
    fun cleanLeftovers(context: Context, now: Long = System.currentTimeMillis()) {
        val app = context.applicationContext
        val typing = TypingPreferences(app)
        val speech = SpeechPreferences(app)
        val keepTyping = {
            val activeLayout = typing.layout?.takeIf { !it.labs || typing.arabicLayout } ?: speech.spoken.layout ?: Spoken.English
            buildSet {
                add(activeLayout.layoutCode)
                typing.secondLanguage?.layoutCode?.let(::add)
            }
        }
        val activeTransfer = ::transferActive
        val store = ModelCleanupStore(app)
        val installTime = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).let { maxOf(it.firstInstallTime, it.lastUpdateTime) }
        }.getOrDefault(0L)
        val clockSane = isClockSane(now, installTime, store.lastGoodTime)
        cleanLeftoversIn(
            noBackupFilesDir = app.noBackupFilesDir,
            cacheDir = app.cacheDir,
            knownCustomFiles = CustomModels.rawFileNames(app),
            moxInstalledSize = Mox.installed(app)?.size,
            transferActive = activeTransfer,
            keepTypingLanguages = keepTyping,
            clockSane = clockSane,
            now = now,
            filesDir = app.filesDir,
        )
        // A forward jump (or a long gap between launches) skips age-based deletions once, then becomes the new
        // reference, so cleanup is not disabled forever. A clock that went backwards never moves the reference.
        if (clockSane || nextLastGoodTime(now, installTime, store.lastGoodTime)) store.lastGoodTime = now
    }

    internal fun nextLastGoodTime(now: Long, installTime: Long, lastGoodTime: Long): Boolean =
        now > 0L && (installTime <= 0L || now >= installTime) && now >= lastGoodTime

    internal fun cleanLeftoversIn(
        noBackupFilesDir: File,
        cacheDir: File,
        knownCustomFiles: Set<String>?,
        moxInstalledSize: Long?,
        transferActive: () -> Boolean,
        keepTypingLanguages: Set<String>,
        clockSane: Boolean = true,
        now: Long = System.currentTimeMillis(),
    ) = cleanLeftoversIn(noBackupFilesDir, cacheDir, knownCustomFiles, moxInstalledSize, transferActive, { keepTypingLanguages }, clockSane, now)

    internal fun cleanLeftoversIn(
        noBackupFilesDir: File,
        cacheDir: File,
        knownCustomFiles: Set<String>?,
        moxInstalledSize: Long?,
        transferActive: () -> Boolean,
        keepTypingLanguages: () -> Set<String>,
        clockSane: Boolean = true,
        now: Long = System.currentTimeMillis(),
        filesDir: File? = null,
    ) {
        // The temp file a stopped save of the old word-list import could leave behind. The list itself is the user's
        // own words: no screen reads it now, but the cleanup never deletes it.
        if (filesDir != null) File(filesDir, "imported-words.tmp").delete()

        val currentPinned = setOf(
            ModelStore.small.fileName, ModelStore.small.partFileName,
            ModelStore.english.fileName, ModelStore.english.partFileName,
        ) + TypeModel.stores.flatMap { listOf(it.fileName, it.partFileName) }
        noBackupFilesDir.listFiles().orEmpty().forEach { file ->
            if (file.isFile && OLD_PINNED_MODEL_RE.matches(file.name) && file.name !in currentPinned) file.delete()
        }

        if (!transferActive()) run customCleanup@{
            val customDir = customDirectory(noBackupFilesDir)
            val partPrefix = ModelLinkDownload.PART_PREFIX
            val partSuffix = ModelLinkDownload.PART_SUFFIX
            val sizeSuffix = ModelLinkDownload.SIZE_SUFFIX
            val versionSuffix = ModelLinkDownload.VERSION_SUFFIX
            val moxPartName = ModelLinkDownload.partFileName(Mox.URL)
            val moxSizeFile = File(customDir, ModelLinkDownload.sizeFileName(Mox.URL))
            val files = customDir.listFiles().orEmpty()
            val liveParts = HashSet<String>()
            files.forEach { file ->
                if (!file.isFile) return@forEach
                val name = file.name
                when {
                    name.startsWith(CustomModels.URI_IMPORT_PREFIX) && name.endsWith(CustomModels.URI_IMPORT_SUFFIX) &&
                        clockSane && isOlderThan(file, now, HOUR_MS) -> {
                        if (transferActive()) return@customCleanup
                        file.delete()
                    }
                    name.startsWith(partPrefix) && name.endsWith(partSuffix) -> {
                        // Only delete Mox's partial when its size or remembered total matches the installed Mox file;
                        // a different total could be a resumable update download at the same URL.
                        val isMoxLeftover = moxInstalledSize != null && name == moxPartName &&
                            (file.length() == moxInstalledSize || readPositiveLong(moxSizeFile) == moxInstalledSize)
                        val isAbandoned = clockSane && isOlderThan(file, now, ABANDONED_PART_MS)
                        if (isMoxLeftover || isAbandoned) {
                            if (transferActive()) return@customCleanup
                            file.delete()
                            File(customDir, name.removeSuffix(partSuffix) + sizeSuffix).delete()
                            File(customDir, name.removeSuffix(partSuffix) + versionSuffix).delete()
                        } else liveParts += name.removeSuffix(partSuffix)
                    }
                    knownCustomFiles != null && ORPHAN_CUSTOM_GGUF_RE.matches(name) &&
                        name !in knownCustomFiles && clockSane && isOlderThan(file, now, DAY_MS) -> {
                        if (transferActive()) return@customCleanup
                        file.delete()
                    }
                }
            }
            files.forEach { file ->
                if (file.isFile && file.name.startsWith(partPrefix) &&
                    (file.name.endsWith(sizeSuffix) || file.name.endsWith(versionSuffix)) &&
                    file.name.removeSuffix(sizeSuffix).removeSuffix(versionSuffix) !in liveParts) {
                    if (transferActive()) return@customCleanup
                    file.delete()
                }
            }
        }

        TypingModel.keepExtracted(noBackupFilesDir, keepTypingLanguages)

        if (clockSane) {
            File(cacheDir, "words-in").listFiles().orEmpty().forEach { file ->
                if (file.isFile && isOlderThan(file, now, DAY_MS)) file.delete()
            }
            File(cacheDir, "words-out").listFiles().orEmpty().forEach { file ->
                if (!file.isFile) return@forEach
                if ((file.name.endsWith(".part") && isOlderThan(file, now, DAY_MS)) || isOlderThan(file, now, WEEK_MS)) file.delete()
            }
            File(cacheDir, "problem-reports").listFiles().orEmpty().forEach { file ->
                if (file.isFile && isOlderThan(file, now, WEEK_MS)) file.delete()
            }
        }
    }

    fun customDirectory(noBackupFilesDir: File) = File(noBackupFilesDir, CUSTOM_DIR)

    /** True only for Hox's own downloaded model files: the two pinned downloads directly under noBackupFilesDir,
     * or an imported model file directly inside custom-models. Never a parent, a sibling directory or a deeper path. */
    fun allowedModelFile(noBackupFilesDir: File, file: File): Boolean {
        val root = noBackupFilesDir.canonicalFile
        val candidate = file.canonicalFile
        val pinned = setOf(ModelStore.small.fileName, ModelStore.english.fileName) + TypeModel.files.map { it.fileName }
        return (candidate.parentFile == root && candidate.name in pinned) ||
            (candidate.parentFile == customDirectory(root).canonicalFile && candidate.name.endsWith(".gguf"))
    }

    fun list(context: Context, active: ActiveSpeechModel): List<StoredSpeechModel> {
        val models = mutableListOf<StoredSpeechModel>()
        val speech = SpeechPreferences(context)
        CustomModels.list(context).forEach { model ->
            val file = model.file(context)
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel(model.id,
                model.shownName, file, model.size, active.kind == SpeechModelKind.Custom && active.customId == model.id, custom = true,
                kept = Mox.isFamily(model) && !speech.mox)
        }
        ModelStore.small.installed(context)?.let { file ->
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel("whisper-small",
                "Whisper Small", file, file.length(), active.kind == SpeechModelKind.WhisperSmall, custom = false)
        }
        ModelStore.english.installed(context)?.let { file ->
            if (allowedModelFile(context.noBackupFilesDir, file)) models += StoredSpeechModel("parakeet",
                "Parakeet English", file, file.length(), active.kind == SpeechModelKind.Parakeet, custom = false)
        }
        // Type's pair counts as one model, with whatever of it is on the phone.
        val type = TypeModel.files.mapNotNull { it.installed(context) }
        if (type.isNotEmpty()) models += StoredSpeechModel(TYPE_ID, "Type", type.first(), type.sumOf { it.length() },
            active = false, custom = false, kept = true)
        return models.sortedWith(compareByDescending<StoredSpeechModel> { it.active }.thenByDescending { it.sizeBytes })
    }

    fun totalBytes(models: List<StoredSpeechModel>) = models.sumOf { it.sizeBytes }
    fun inactive(models: List<StoredSpeechModel>) = models.filter { !it.active && !it.kept }
    const val TYPE_ID = "type"

    fun delete(context: Context, model: StoredSpeechModel): Boolean {
        if (model.active || !allowedModelFile(context.noBackupFilesDir, model.file)) return false
        if (model.custom) {
            CustomModels.delete(context, model.id)
            return true
        }
        when (model.id) {
            "whisper-small" -> ModelStore.small.delete(context)
            "parakeet" -> ModelStore.english.delete(context)
            TYPE_ID -> TypeModel.delete(context)
            else -> return false
        }
        return true
    }

    fun replacementOffer(active: ActiveSpeechModel, models: List<StoredSpeechModel>, loadedOnce: Boolean,
                         alreadyOffered: Boolean): List<StoredSpeechModel> =
        if (!loadedOnce || alreadyOffered) emptyList() else when (active.kind) {
            SpeechModelKind.Custom, SpeechModelKind.Parakeet, SpeechModelKind.WhisperSmall -> inactive(models)
            SpeechModelKind.WhisperTiny -> emptyList()
        }
}

internal class ModelCleanupStore(context: Context) {
    private val prefs = context.getSharedPreferences("modelCleanup", Context.MODE_PRIVATE)
    var lastGoodTime: Long
        get() = prefs.getLong("lastGoodTime", 0L)
        set(value) = prefs.edit().putLong("lastGoodTime", value).apply()
    fun markLoaded(id: String) = prefs.edit().putBoolean("loaded.$id", true).apply()
    fun loaded(id: String) = prefs.getBoolean("loaded.$id", false)
    fun markOffered(id: String) = prefs.edit().putBoolean("offered.$id", true).apply()
    fun offered(id: String) = prefs.getBoolean("offered.$id", false)
}
