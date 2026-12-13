package com.oddbitlab.hox.speech

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ModelJobProblem {
    ReadFailed, NotGguf, WrongArchitecture, Space, Connection, Server, PrivateFile, TooLarge, Checksum
}

internal data class PinnedModel(val sha256: String, val sizeBytes: Long, val displayName: String) {
    fun matches(sizeBytes: Long, sha256: String) = this.sizeBytes == sizeBytes && this.sha256.equals(sha256, ignoreCase = true)
}

/** The process-wide speech-model import. Screens come and go; this one thread and its StateFlow own the copy or
 * download, so rotation does not start another and dictation's model readers are never part of the transfer lock. */
internal object ModelImportJob {
    enum class Source { File, Link }

    sealed interface State {
        data object Idle : State
        data class WaitingForWifi(val id: Long, val source: Source, val name: String?, val totalBytes: Long?) : State
        data class Copying(val id: Long, val source: Source, val name: String?, val copiedBytes: Long, val totalBytes: Long?) : State
        data class Done(val id: Long, val source: Source, val model: ImportedModel, val alreadyHere: Boolean) : State
        data class Failed(val id: Long, val source: Source, val problem: ModelJobProblem, val neededBytes: Long? = null) : State
        data class Cancelled(val id: Long, val source: Source) : State
    }

    private val progress = MutableStateFlow<State>(State.Idle)
    val state = progress.asStateFlow()

    private var nextId = 0L
    private var currentId = -1L
    private var worker: Thread? = null
    @Volatile private var cancelId = -1L
    private var waitingLink: ModelLink? = null
    private var waitingHttp: LinkHttp? = null

    /** Starts a file copy after the person's explicit Add and use tap. Null means another transfer is still active. */
    @Synchronized fun startFile(context: Context, uri: Uri, details: ModelSourceDetails): Long? {
        if (currentId >= 0) return null
        val app = context.applicationContext
        val id = ++nextId
        currentId = id
        cancelId = -1
        progress.value = State.Copying(id, Source.File, details.name, 0, details.size)
        worker = Thread({
            val result = CustomModels.import(app, uri,
                progress = { copied, total -> copying(id, Source.File, details.name, copied, total) },
                cancelled = { cancelId == id })
            finish(id, Source.File, result)
        }, "Hox model file import")
        worker?.start()
        return id
    }

    /** Starts a link download. On a metered network it first waits in the job itself; Use mobile data resumes the same id. */
    @Synchronized fun startLink(context: Context, link: ModelLink, http: LinkHttp = HttpsLinkHttp,
                                pinned: PinnedModel? = null): Long? {
        if (currentId >= 0) return null
        val app = context.applicationContext
        val id = ++nextId
        currentId = id
        cancelId = -1
        val total = rememberedSize(app, link)
        if (waitsForWifi(mobileDataChosen = false, unmetered = unmeteredNetwork(app))) {
            waitingLink = link
            waitingHttp = http
            waitingPinned = pinned
            progress.value = State.WaitingForWifi(id, Source.Link, null, total)
        } else {
            waitingPinned = null
            progress.value = State.Copying(id, Source.Link, null, 0, total)
            startLinkWorker(app, id, link, http, pinned)
        }
        return id
    }

    /** The waiting page's explicit mobile-data choice. It applies only to this transfer, like ModelStore's choice. */
    @Synchronized fun useMobileData(context: Context) {
        val waiting = progress.value as? State.WaitingForWifi ?: return
        val link = waitingLink ?: return
        val http = waitingHttp ?: HttpsLinkHttp
        val pinned = waitingPinned
        waitingLink = null
        waitingHttp = null
        waitingPinned = null
        progress.value = State.Copying(waiting.id, Source.Link, null, 0, waiting.totalBytes)
        startLinkWorker(context.applicationContext, waiting.id, link, http, pinned)
    }

    private var waitingPinned: PinnedModel? = null

    private fun startLinkWorker(app: Context, id: Long, link: ModelLink, http: LinkHttp, pinned: PinnedModel?) {
        worker = Thread({
            val downloader = ModelLinkDownload(http)
            var remembered = rememberedSize(app, link)
            val result = downloader.download(app, link,
                progress = { copied, total ->
                    if (total != null && total != remembered) {
                        rememberSize(app, link, total)
                        remembered = total
                    }
                    copying(id, Source.Link, null, copied, total)
                },
                cancelled = { cancelId == id })
            when (result) {
                is LinkDownloadResult.Downloaded -> {
                    forgetSize(app, link)
                    if (pinned != null && !pinned.matches(result.size, result.sha256)) {
                        result.part.delete()
                        finishState(id, State.Failed(id, Source.Link, ModelJobProblem.Checksum))
                    } else {
                        finish(id, Source.Link, CustomModels.install(app, result.part, result.info,
                            pinned?.displayName ?: result.displayName, result.size, result.sha256))
                    }
                }
                is LinkDownloadResult.Problem -> finish(id, Source.Link, null, result)
                LinkDownloadResult.Cancelled -> finishCancelled(id, Source.Link)
            }
        }, "Hox model link download")
        worker?.start()
    }

    @Synchronized private fun copying(id: Long, source: Source, name: String?, copied: Long, total: Long?) {
        if (currentId == id) progress.value = State.Copying(id, source, name, copied, total)
    }

    /** Cancel never races the install lock: the worker checks before every further write and finishes its own state. */
    @Synchronized fun cancel(): Boolean {
        val state = progress.value
        val id = when (state) {
            is State.Copying -> state.id
            is State.WaitingForWifi -> state.id
            else -> return false
        }
        if (state is State.WaitingForWifi) {
            waitingLink = null
            waitingHttp = null
            currentId = -1
            worker = null
            progress.value = State.Cancelled(id, state.source)
            waitingPinned = null
        } else cancelId = id
        return true
    }

    private fun finish(id: Long, source: Source, result: ImportResult) {
        when (result) {
            is ImportResult.Imported -> finishState(id, State.Done(id, source, result.model, result.alreadyHere))
            is ImportResult.Problem -> finishState(id, State.Failed(id, source, when (result.why) {
                ImportProblem.ReadFailed -> ModelJobProblem.ReadFailed
                ImportProblem.NotGguf -> ModelJobProblem.NotGguf
                ImportProblem.NotCohereV2 -> ModelJobProblem.WrongArchitecture
                ImportProblem.Space -> ModelJobProblem.Space
            }, result.neededBytes))
            ImportResult.Cancelled -> finishCancelled(id, source)
        }
    }

    private fun finish(id: Long, source: Source, imported: ImportResult.Imported?, linkProblem: LinkDownloadResult.Problem?) {
        val state = when {
            imported != null -> State.Done(id, source, imported.model, imported.alreadyHere)
            linkProblem != null -> State.Failed(id, source, when (linkProblem.why) {
                LinkProblem.Connection -> ModelJobProblem.Connection
                LinkProblem.Server -> ModelJobProblem.Server
                LinkProblem.PrivateFile -> ModelJobProblem.PrivateFile
                LinkProblem.WrongArchitecture -> ModelJobProblem.WrongArchitecture
                LinkProblem.TooLarge -> ModelJobProblem.TooLarge
                LinkProblem.Space -> ModelJobProblem.Space
            }, linkProblem.neededBytes)
            else -> State.Failed(id, source, ModelJobProblem.Server)
        }
        finishState(id, state)
    }

    private fun finishState(id: Long, state: State) {
        synchronized(this) {
            if (currentId != id) return
            progress.value = state
            currentId = -1
            worker = null
            waitingLink = null
            waitingHttp = null
            waitingPinned = null
        }
    }

    private fun finishCancelled(id: Long, source: Source) {
        synchronized(this) {
            if (currentId != id) return
            progress.value = State.Cancelled(id, source)
            currentId = -1
            worker = null
            waitingLink = null
            waitingHttp = null
            waitingPinned = null
        }
    }

    private fun sizeFile(context: Context, link: ModelLink) =
        java.io.File(java.io.File(context.noBackupFilesDir, "custom-models"), "link-${ModelLinks.partKey(link.url)}.len")

    private fun rememberedSize(context: Context, link: ModelLink) =
        runCatching { sizeFile(context, link).readText().toLong().takeIf { it > 0 } }.getOrNull()

    private fun rememberSize(context: Context, link: ModelLink, total: Long?) {
        if (total == null) return
        runCatching { sizeFile(context, link).writeText(total.toString()) }
    }

    private fun forgetSize(context: Context, link: ModelLink) = sizeFile(context, link).delete()

    /** A terminal state may be replaced by the next tap. Tests use this to avoid leaking one fake transfer into another. */
    @Synchronized internal fun resetForTest() {
        cancel()
        waitingLink = null
        waitingHttp = null
        waitingPinned = null
        if (worker == null) {
            currentId = -1
            progress.value = State.Idle
        }
    }
}
