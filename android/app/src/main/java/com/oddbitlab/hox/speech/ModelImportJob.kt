package com.oddbitlab.hox.speech

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import com.oddbitlab.hox.update.UpdateCenter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ModelJobProblem {
    ReadFailed, NotGguf, WrongArchitecture, Space, Connection, Server, PrivateFile, TooLarge, Checksum, OldProcessor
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
        data class Failed(val id: Long, val source: Source, val problem: ModelJobProblem, val neededBytes: Long? = null,
                          /** The pinned download's display name, so a screen can tell Mox's job from a pasted link's. */
                          val name: String? = null) : State
        data class Cancelled(val id: Long, val source: Source) : State
    }

    private val progress = MutableStateFlow<State>(State.Idle)
    val state = progress.asStateFlow()

    private var nextId = 0L
    /** Volatile so [isActive] can be read lock-free by the other channels' starters (no lock ordering). */
    @Volatile private var currentId = -1L
    private var worker: Thread? = null
    internal val isActive: Boolean
        get() = currentId >= 0
    @Volatile private var cancelId = -1L
    private var waitingLink: ModelLink? = null
    private var waitingHttp: LinkHttp? = null
    /** Hox screens in front and screens that stopped since, as ModelStore counts them: an unmetered network starts a
     * waiting download only while a screen is in front (Android closes a backgrounded app's connections), and a screen
     * coming to the front checks the network again. */
    private var started = 0
    private var stops = 0
    /** The "Use mobile data" tap holds for one download: its job id (which a retry takes over), its address, and when
     * the connection last dropped (0: not since it last started). */
    private var mobileDataId = -1L
    private var mobileDataUrl: String? = null
    private var interruptedAt = 0L
    private const val MOBILE_DATA_AFTER_DROP_MS = 10 * 60_000L

    /** Whether job [id] may still use mobile data. Long after a drop the tap is no longer trusted: waiting costs less
     * than a charge the person did not expect. */
    private fun onMobileData(id: Long) = id == mobileDataId &&
        (interruptedAt == 0L || SystemClock.elapsedRealtime() - interruptedAt < MOBILE_DATA_AFTER_DROP_MS)

    private fun forgetMobileData() {
        mobileDataId = -1
        mobileDataUrl = null
        interruptedAt = 0
    }
    private var network: ConnectivityManager.NetworkCallback? = null
    private var networkManager: ConnectivityManager? = null

    /** Starts a file copy after the person's explicit Add and use tap. Null means another transfer is still
     * active, in this channel or any other. */
    @Synchronized fun startFile(context: Context, uri: Uri, details: ModelSourceDetails): Long? {
        if (ModelStorage.transferActive()) return null
        val id = ++nextId
        if (!parakeetSupported()) {
            progress.value = State.Failed(id, Source.File, ModelJobProblem.OldProcessor)
            return id
        }
        val app = context.applicationContext
        forgetMobileData()
        currentId = id
        cancelId = -1
        waitingApp = app
        progress.value = State.Copying(id, Source.File, details.name, 0, details.size)
        worker = Thread({
            val result = CustomModels.import(app, uri,
                progress = { copied, total -> copying(id, Source.File, details.name, copied, total) },
                cancelled = { cancelId == id })
            finish(id, Source.File, result)
            ModelStorage.transferEnded(app)
        }, "Hox model file import")
        worker?.start()
        return id
    }

    /** Starts a link download. On a metered network it first waits in the job itself; Use mobile data resumes the same id.
     * The pinned download's display name travels with the state, so screens can tell Mox's job from a pasted link's. */
    @Synchronized fun startLink(context: Context, link: ModelLink, http: LinkHttp = HttpsLinkHttp,
                                pinned: PinnedModel? = null): Long? {
        if (ModelStorage.transferActive()) return null
        val id = ++nextId
        if (!parakeetSupported()) {
            progress.value = State.Failed(id, Source.Link, ModelJobProblem.OldProcessor, name = pinned?.displayName)
            return id
        }
        val app = context.applicationContext
        waitingApp = app
        // A retry of the download that just dropped is still that download; anything else asks again.
        val failed = progress.value as? State.Failed
        if (failed != null && onMobileData(failed.id) && mobileDataUrl == link.url) {
            mobileDataId = id
            interruptedAt = 0
        } else forgetMobileData()
        currentId = id
        cancelId = -1
        val total = rememberedSize(app, link)
        if (waitsForWifi(mobileDataChosen = onMobileData(id), unmetered = unmeteredNetwork(app))) {
            waitingLink = link
            waitingHttp = http
            waitingPinned = pinned
            progress.value = State.WaitingForWifi(id, Source.Link, pinned?.displayName, total)
            watchNetwork(app)
        } else {
            waitingPinned = null
            progress.value = State.Copying(id, Source.Link, pinned?.displayName, 0, total)
            startLinkWorker(app, id, link, http, pinned, pinned?.displayName, stops)
        }
        return id
    }

    /** The waiting page's explicit mobile-data choice. It applies only to this transfer, like ModelStore's choice. */
    @Synchronized fun useMobileData(context: Context) {
        val waiting = progress.value as? State.WaitingForWifi ?: return
        val link = waitingLink ?: return
        val http = waitingHttp ?: HttpsLinkHttp
        val pinned = waitingPinned
        val name = waiting.name
        waitingLink = null
        waitingHttp = null
        waitingPinned = null
        unwatchNetwork()
        mobileDataId = waiting.id
        mobileDataUrl = link.url
        interruptedAt = 0
        progress.value = State.Copying(waiting.id, Source.Link, name, 0, waiting.totalBytes)
        startLinkWorker(context.applicationContext, waiting.id, link, http, pinned, name, stops)
    }

    private var waitingPinned: PinnedModel? = null
    private var waitingApp: Context? = null

    /** A Hox screen came to the front: a wait on an unmetered network starts by itself now, as ModelStore's does. */
    @Synchronized internal fun screenStarted(app: Context) {
        started++
        val waiting = progress.value as? State.WaitingForWifi ?: return
        if (unmeteredNetwork(app) == true || onMobileData(waiting.id)) startWaiting(app) else watchNetwork(app)
    }

    /** With no screen in front the Wi-Fi callback could start nothing, so it is given back. */
    @Synchronized internal fun screenStopped() {
        if (--started == 0) { stops++; unwatchNetwork() }
    }

    /** The network became unmetered: a wait starts by itself while a Hox screen is in front. */
    @Synchronized internal fun networkBecameUnmetered(app: Context) {
        if (progress.value is State.WaitingForWifi && started > 0) startWaiting(app)
    }

    private val foreground = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (activity is OfflineScreen) return
            screenStarted(activity.applicationContext)
        }
        override fun onActivityStopped(activity: Activity) {
            if (activity is OfflineScreen) return
            screenStopped()
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Counts the screens in front. HexApplication calls it at process start, before the first screen: registered from
     * a tap in a screen, it would miss that screen and take a connection error there for a backgrounded app's. */
    internal fun watchScreens(app: Application) = app.registerActivityLifecycleCallbacks(foreground)

    /** While a link download waits for Wi-Fi, an unmetered network starts it if a Hox screen is in front. */
    private fun watchNetwork(app: Context) {
        if (network != null) return
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        network = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(changed: Network, capabilities: NetworkCapabilities) {
                if (unmetered(capabilities)) networkBecameUnmetered(app.applicationContext)
            }
        }.also { connectivity.registerDefaultNetworkCallback(it) }
        networkManager = connectivity
    }

    /** The Wi-Fi wait is over (the download started, ended or was cancelled): unregister so the process is not woken on
     * every network change for the rest of its life. The next wait registers again. */
    private fun unwatchNetwork() {
        val callback = network ?: return
        network = null
        val manager = networkManager
        networkManager = null
        if (manager != null) runCatching { manager.unregisterNetworkCallback(callback) }
    }

    /** Starts the waiting link download on the unmetered network that ended the wait, under the same id. */
    @Synchronized private fun startWaiting(context: Context) {
        val app = context.applicationContext
        val waiting = progress.value as? State.WaitingForWifi ?: return
        val link = waitingLink ?: return
        val http = waitingHttp ?: HttpsLinkHttp
        val pinned = waitingPinned
        waitingLink = null
        waitingHttp = null
        waitingPinned = null
        unwatchNetwork()
        interruptedAt = 0
        progress.value = State.Copying(waiting.id, Source.Link, waiting.name, 0, waiting.totalBytes)
        startLinkWorker(app, waiting.id, link, http, pinned, waiting.name, stops)
    }

    private fun startLinkWorker(app: Context, id: Long, link: ModelLink, http: LinkHttp, pinned: PinnedModel?,
                                name: String?, since: Int) {
        worker = Thread({
            val downloader = ModelLinkDownload(http)
            var remembered = rememberedSize(app, link)
            val ended = downloader.download(app, link,
                progress = { copied, total ->
                    if (total != null && total != remembered) {
                        rememberSize(app, link, total)
                        remembered = total
                    }
                    copying(id, Source.Link, name, copied, total)
                },
                cancelled = { cancelId == id })
            // A cancel during the last read still cancels: nothing is installed after the page said so.
            val result = if (cancelId == id) LinkDownloadResult.Cancelled else ended
            when (result) {
                is LinkDownloadResult.Downloaded -> {
                    forgetSize(app, link)
                    if (pinned != null && !pinned.matches(result.size, result.sha256)) {
                        result.part.delete()
                        finishState(id, State.Failed(id, Source.Link, ModelJobProblem.Checksum, name = name))
                    } else {
                        val installed = CustomModels.install(app, result.part, result.info,
                            pinned?.displayName ?: result.displayName, result.size, result.sha256)
                        // The pinned Mox arrived through setup or the models page, not the update card: record
                        // its version too, or the update check keeps misjudging what this phone has.
                        if (installed is ImportResult.Imported && pinned != null &&
                            pinned.sha256.equals(Mox.SHA256, ignoreCase = true)) {
                            UpdateCenter.recordPinnedMoxInstalled(app)
                        }
                        finish(id, Source.Link, installed)
                    }
                }
                is LinkDownloadResult.Problem -> {
                    if (result.why == LinkProblem.WrongArchitecture || result.why == LinkProblem.TooLarge ||
                        result.why == LinkProblem.PrivateFile) forgetSize(app, link)
                    if (result.why == LinkProblem.Connection) interrupted(id)
                    if (result.why == LinkProblem.Connection && waitAgainInsteadOfFailing(app, id, since)) {
                        // Android closed a backgrounded app's connections, or the network charges for data now:
                        // wait for Wi-Fi (or a Hox screen) again rather than show a failure, as ModelStore does.
                        backToWaiting(app, id, link, http, pinned, name)
                    } else if (result.why == LinkProblem.PrivateFile && !downloader.aboutGoogle) {
                        finish(id, Source.Link, null, LinkDownloadResult.Problem(LinkProblem.Server), name)
                    } else finish(id, Source.Link, null, result, name)
                }
                LinkDownloadResult.Cancelled -> finishCancelled(id, Source.Link)
            }
            if (!isActive) ModelStorage.transferEnded(app)
        }, "Hox model link download")
        worker?.start()
    }

    /** ModelStore's rule for a connection failure: no screen in front, a screen stopped during the transfer, or a
     * network that charges for data now and was not chosen — wait again instead of showing a failure. */
    @Synchronized private fun waitAgainInsteadOfFailing(app: Context, id: Long, since: Int): Boolean =
        started == 0 || stops != since || waitsForWifi(mobileDataChosen = onMobileData(id), unmetered = unmeteredNetwork(app))

    @Synchronized private fun interrupted(id: Long) {
        if (id == mobileDataId) interruptedAt = SystemClock.elapsedRealtime()
    }

    /** Puts the same id back to waiting for Wi-Fi, keeping the link, and starts it at once when a screen is in front
     * on an unmetered network. */
    @Synchronized private fun backToWaiting(app: Context, id: Long, link: ModelLink, http: LinkHttp,
                                            pinned: PinnedModel?, name: String?) {
        if (currentId != id) return
        if (cancelId == id) return finishCancelled(id, Source.Link)
        waitingLink = link
        waitingHttp = http
        waitingPinned = pinned
        progress.value = State.WaitingForWifi(id, Source.Link, name, rememberedSize(app, link))
        if (started == 0) return
        watchNetwork(app)
        if (unmeteredNetwork(app) == true || onMobileData(id)) startWaiting(app)
    }

    @Synchronized private fun copying(id: Long, source: Source, name: String?, copied: Long, total: Long?) {
        if (currentId == id && cancelId != id) progress.value = State.Copying(id, source, name, copied, total)
    }

    /** Cancel shows at once, even while a stalled read holds the worker. The job stays active until the worker ends, so
     * no second download writes the same part file; the worker checks before every further write. */
    @Synchronized fun cancel(): Boolean {
        val state = progress.value
        val id = when (state) {
            is State.Copying -> state.id
            is State.WaitingForWifi -> state.id
            else -> return false
        }
        forgetMobileData()
        if (state is State.WaitingForWifi) {
            waitingLink = null
            waitingHttp = null
            currentId = -1
            worker = null
            unwatchNetwork()
            progress.value = State.Cancelled(id, state.source)
            waitingPinned = null
            waitingApp?.let(ModelStorage::transferEnded)
        } else if (state is State.Copying) {
            cancelId = id
            progress.value = State.Cancelled(id, state.source)
        }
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
                ImportProblem.TooLarge -> ModelJobProblem.TooLarge
            }, result.neededBytes))
            ImportResult.Cancelled -> finishCancelled(id, source)
        }
    }

    private fun finish(id: Long, source: Source, imported: ImportResult.Imported?, linkProblem: LinkDownloadResult.Problem?,
                       name: String? = null) {
        val state = when {
            imported != null -> State.Done(id, source, imported.model, imported.alreadyHere)
            linkProblem != null -> State.Failed(id, source, when (linkProblem.why) {
                LinkProblem.Connection -> ModelJobProblem.Connection
                LinkProblem.Server -> ModelJobProblem.Server
                LinkProblem.PrivateFile -> ModelJobProblem.PrivateFile
                LinkProblem.WrongArchitecture -> ModelJobProblem.WrongArchitecture
                LinkProblem.TooLarge -> ModelJobProblem.TooLarge
                LinkProblem.Space -> ModelJobProblem.Space
            }, linkProblem.neededBytes, name)
            else -> State.Failed(id, source, ModelJobProblem.Server, name = name)
        }
        finishState(id, state)
    }

    private fun finishState(id: Long, state: State) {
        synchronized(this) {
            if (currentId != id) return
            if (state !is State.Failed || state.problem != ModelJobProblem.Connection) forgetMobileData()
            // Adding Mox by file or link is choosing it.
            if (state is State.Done && Mox.isFamily(state.model)) waitingApp?.let { Mox.setOn(it, true) }
            // A read that fails after Cancel is that cancel ending, not an error to show.
            progress.value = if (state is State.Failed && cancelId == id) State.Cancelled(id, state.source) else state
            currentId = -1
            worker = null
            waitingLink = null
            waitingHttp = null
            waitingPinned = null
            unwatchNetwork()
        }
    }

    private fun finishCancelled(id: Long, source: Source) {
        synchronized(this) {
            if (currentId != id) return
            forgetMobileData()
            progress.value = State.Cancelled(id, source)
            currentId = -1
            worker = null
            waitingLink = null
            waitingHttp = null
            waitingPinned = null
            unwatchNetwork()
        }
    }

    private fun sizeFile(context: Context, link: ModelLink) =
        ModelLinkDownload.sizeFile(context.noBackupFilesDir, link.url)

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
        unwatchNetwork()
        forgetMobileData()
        started = 0
        stops = 0
        if (worker == null) {
            currentId = -1
            progress.value = State.Idle
        }
    }
}
