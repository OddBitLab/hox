package com.oddbitlab.hox.speech

import android.content.Context
import android.os.Handler
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import com.oddbitlab.hox.R
import com.oddbitlab.hox.update.UpdateCenter

internal object Mox {
    const val SIZE_BYTES = 253_146_688L
    const val SHA256 = "0042a32c01a5417403dbee36b3add33e62791a5a31479537a8356e6de1c25dc5"
    const val URL = "https://huggingface.co/OddBitLab/mox/resolve/main/mox-v2-phone-q4_0.gguf"
    const val DISPLAY_NAME = "Mox"

    val megabytes get() = ((SIZE_BYTES + 500_000) / 1_000_000).toInt()
    val link get() = ModelLink(URL, URL, drive = false)
    val pinned get() = PinnedModel(SHA256, SIZE_BYTES, DISPLAY_NAME)

    fun isMox(model: ImportedModel) = model.sha256.equals(SHA256, ignoreCase = true)
    fun fileMatches(file: File, context: Context? = null, expectedSize: Long = SIZE_BYTES,
                    expectedSha256: String = SHA256): Boolean =
        ModelVerification.matches(file, context, expectedSize, expectedSha256, "mox.")
    fun installed(context: Context) = CustomModels.list(context).firstOrNull { isMox(it) && fileMatches(it.file(context), context) }

    /** Mox in any version: the pinned file, or one Hox installed under Mox's name (an update). Renaming it keeps the
     * name. */
    fun isFamily(model: ImportedModel) = isMox(model) || model.name == DISPLAY_NAME

    /** Whether any Mox is on the phone. The manifest look only. */
    fun any(context: Context) = CustomModels.list(context).any { isFamily(it) }

    /** The person's switch. Off cancels Mox's own download (what arrived stays) and frees a loaded model, after a
     * dictation in progress; a Mox update is offered only while it is on. */
    fun setOn(context: Context, on: Boolean) {
        SpeechPreferences(context).mox = on
        if (!on) {
            val job = ModelImportJob.state.value.asMoxJob()
            if (job is ModelImportJob.State.Copying || job is ModelImportJob.State.WaitingForWifi) ModelImportJob.cancel()
            SpeechModel.releaseWhenIdle()
        }
        UpdateCenter.moxChanged(context)
    }

    /** The installed answer as last computed off the main thread, null until the first check has answered. Hashing
     * the 253 MB file never runs on the main thread: [installed] is only called from [checkInstalledAsync]'s worker
     * and from other workers. */
    @Volatile internal var installedAnswer: Boolean? = null
        private set
    private val checkRunning = AtomicBoolean(false)

    /** The cheap installed look — the manifest and the file's size, no hash — safe on the main thread: true when a
     * Mox file of the right size is there. The hash answer ([installedAnswer]) refines it once it exists. */
    fun installedCheap(context: Context): Boolean = any(context)

    /** A finished import may have changed the file: the old answer no longer counts, so a "not there" from before the
     * download can't offer it again while the new check runs. */
    fun forgetAnswer() { installedAnswer = null }

    /** Recomputes the installed answer on a daemon thread and stores it in [installedAnswer]; [answered] is posted to
     * [main] once it has. No-op while a check is already running. */
    fun checkInstalledAsync(context: Context, main: Handler, answered: () -> Unit) {
        if (!checkRunning.compareAndSet(false, true)) return
        val app = context.applicationContext
        Thread({
            try {
                installedAnswer = installed(app) != null || CustomModels.list(app).any { isFamily(it) && !isMox(it) }
            } finally {
                checkRunning.set(false)
            }
            main.post(answered)
        }, "Hox mox installed check").apply { isDaemon = true }.start()
    }

    /** The languages the installed Mox writes, from its own metadata: the manifest's list when the import
     * recorded it, else a bounded read of the file's header. Empty when Mox is not installed or cannot be
     * read. The cheap manifest look only: the 253 MB hash never runs here. */
    fun languages(context: Context): List<String> {
        val model = CustomModels.list(context).firstOrNull { isMox(it) } ?: return emptyList()
        if (model.languages.isNotEmpty()) return model.languages
        return CustomGguf.read(model.file(context))?.languages.orEmpty()
    }

    fun partFile(context: Context): File = ModelLinkDownload().partFile(context, link)
    fun partialBytes(context: Context) = partFile(context).takeIf { it.isFile }?.length() ?: 0L

    fun download(context: Context): Long? {
        // The 253 MB hash never runs on the tapping thread. A Mox that is there now is selected, never downloaded a
        // second time, unless the last hash answer says that file is bad; one deleted since that answer downloads.
        setOn(context, true)
        val models = CustomModels.list(context)
        val existing = models.firstOrNull { it.id == CustomModels.chosen(context)?.id && isFamily(it) }
            ?: models.firstOrNull { isFamily(it) }
        if (existing != null && installedAnswer != false) {
            CustomModels.select(context, existing.id)
            return null
        }
        return ModelImportJob.startLink(context, link, pinned = pinned)
    }

    fun percent(copiedBytes: Long) = (copiedBytes.coerceIn(0L, SIZE_BYTES) * 100L / SIZE_BYTES).toInt().coerceIn(0, 100)
}

/** The state of Mox's own pinned download when [this] is it, null for any other job: a pasted link is not Mox, and
 * its progress must not show on Mox's row. */
internal fun ModelImportJob.State.asMoxJob(): ModelImportJob.State? = when (this) {
    is ModelImportJob.State.Copying -> if (source == ModelImportJob.Source.Link && name == Mox.DISPLAY_NAME) this else null
    is ModelImportJob.State.WaitingForWifi -> if (source == ModelImportJob.Source.Link && name == Mox.DISPLAY_NAME) this else null
    is ModelImportJob.State.Failed -> if (source == ModelImportJob.Source.Link && name == Mox.DISPLAY_NAME) this else null
    else -> null
}

/** The failure line for a Mox download, as setup's model step and the model page's Mox row both say it. */
internal fun moxFailureRes(problem: ModelJobProblem) = when (problem) {
    ModelJobProblem.Checksum -> R.string.setup_mox_failed_checksum
    ModelJobProblem.Space -> R.string.setup_mox_failed_space
    ModelJobProblem.Connection -> R.string.setup_mox_failed_connection
    ModelJobProblem.OldProcessor -> R.string.custom_model_old_processor
    else -> R.string.setup_mox_failed_server
}
