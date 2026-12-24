package com.oddbitlab.hox.speech

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.oddbitlab.hox.keyboard.LateFixerHost
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Type's two graphs, a download like the speech models: two pinned [ModelStore] files shown as one. A download asked for
 * ([download]) is remembered until both files are here, so it waits its turn behind another model's transfer, goes on
 * from the first file to the second and survives a restart. Switching Type off drops it ([cancel]); the partial file
 * stays. The keyboard never starts a download: it only reads [here].
 *
 * Download again ([downloadAgain]) fetches the pair under other names while the files in use stay. Once both are there
 * and verified, [swap] marks the change as decided and moves them in; a process killed half way finishes it at its next
 * start, before anything loads. */
internal object TypeModel {
    private const val REPOSITORY = "https://huggingface.co/OddBitLab/type/resolve/c8a846af27b53f8439ab1b8e3c61e06c9e111aac"
    private const val PREFS = "models"
    private const val WANTED = "type.wanted"
    private const val AGAIN = "type.again"
    /** While this file exists, the new pair is complete and replaces the old one, however often that is interrupted. */
    internal const val SWAP_MARKER = "type-swap"

    private fun file(name: String, path: String, size: Long, hash: String) =
        ModelStore(name, size, hash, "$REPOSITORY/$path", "onnx", wifiFirst = true).apply { resumesByItself = false }

    val encoder = file("type-encoder", "encoder_step_int8.onnx", 34481739L,
        "798d36315074ba3c7f9f50c216d279491d4abbc20a21373c249f69e9bc2daa12")
    val head = file("type-head", "decision_head_int8.onnx", 15125151L,
        "07bba7ec769d56eed3fbf4208ae1a4d4273d4d77e50f624cedbcc95061a48c19")
    private val pinned = listOf(encoder, head)
    /** The pair, encoder first. Tests put small files in their place. */
    @Volatile internal var files: List<ModelStore> = pinned

    private val freshNames = listOf("type-encoder-new", "type-head-new")
    private var copies: Pair<List<ModelStore>, List<ModelStore>>? = null
    /** Where Download again puts the new pair, in the order of [files]. */
    internal val fresh: List<ModelStore>
        @Synchronized get() = copies?.takeIf { it.first === files }?.second
            ?: files.mapIndexed { i, file -> file.copyNamed(freshNames[i]) }.also { copies = files to it }
    /** Every store that transfers for Type. */
    internal val stores get() = files + fresh
    internal val downloading get() = stores.any { it.downloading }

    val sizeBytes get() = files.sumOf { it.sizeBytes }
    val megabytes get() = megabytes(sizeBytes)

    sealed interface State {
        /** Not here and not asked for; [percent] is what a stopped download left. */
        data class Missing(val percent: Int = 0) : State
        /** Asked for, behind another model's transfer. */
        data object Queued : State
        data class Downloading(val percent: Int) : State
        data object WaitingForWifi : State
        data class Failed(val problem: ModelStore.Problem) : State
        data object Ready : State
    }

    /** Whether both files were here at the last look, held in memory: the keyboard asks on every word. */
    @Volatile var here = false
        private set
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val changed = MutableStateFlow(0)
    /** Bumped when [state] may answer differently for a reason no file's own state shows. */
    val changes = changed.asStateFlow()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Calls [listener] on the main thread whenever [here] changes. */
    fun listen(listener: () -> Unit) { listeners += listener }
    fun unlisten(listener: () -> Unit) { listeners -= listener }

    private fun publish(now: Boolean) {
        if (here == now) return
        here = now
        val tell = { listeners.forEach { it() } }
        if (Looper.myLooper() == Looper.getMainLooper()) tell() else main.post(tell)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun wanted(context: Context) = prefs(context).getBoolean(WANTED, false)
    private fun want(context: Context, on: Boolean) = prefs(context).edit().putBoolean(WANTED, on).apply()
    private fun refetching(context: Context) = prefs(context).getBoolean(AGAIN, false)
    private fun refetch(context: Context, on: Boolean) = prefs(context).edit().putBoolean(AGAIN, on).apply()

    /** Forgets a Download again: what it fetched goes, the files in use stay. */
    private fun dropFresh(app: Context) {
        if (!refetching(app)) return
        refetch(app, false)
        fresh.forEach { it.delete(app) }
    }

    private var swapping = false
    /** Moves a complete new pair over the old one, after the keyboard let go of the model. Main thread. */
    @Synchronized private fun swap(app: Context) {
        // [LateFixerHost.get] may make the model's host, which looks at the files again.
        if (swapping) return
        val marker = File(app.noBackupFilesDir, SWAP_MARKER)
        if (!marker.exists() && !(refetching(app) && fresh.all { it.installed(app) != null })) return
        swapping = true
        try {
            marker.createNewFile()
            publish(false)
            LateFixerHost.get(app)?.release()
            files.zip(fresh).forEach { (old, new) -> old.takeFrom(new, app) }
            refetch(app, false)
            marker.delete()
            LateFixerHost.filesGone()
        } catch (e: IOException) {
            // The marker stays: the next look at the files goes on.
            HexProblems.record(app, ProblemArea.Storage, ProblemLevel.Error, "type_swap_failed", e)
        } finally {
            swapping = false
        }
    }

    fun installed(context: Context) = files.all { it.installed(context) != null }

    /** Both files, once each matches its SHA-256 (hashed once): off the main thread only. A bad one is deleted, and
     * Type is offered again. */
    fun verified(context: Context): List<File>? {
        val found = files.map { it.verified(context) }
        if (found.all { it != null }) return found.filterNotNull()
        refresh(context)
        return null
    }

    /** A look at the files: [here] follows them. On the main thread a complete new pair moves in first. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) swap(app)
        stores.forEach { it.refresh(app) }
        val all = installed(app)
        publish(all)
        changed.value++
    }

    fun state(context: Context): State {
        if (installed(context)) return State.Ready
        // The files in use turned out bad while their new copies were on the way.
        if (refetching(context)) return progress(context, fresh)
        val states = files.map { it.state.value }
        val moving = states.any { it is ModelStore.State.Loading || it is ModelStore.State.Retry ||
            it == ModelStore.State.WaitingForWifi }
        return if (moving || wanted(context)) progress(context, files) else State.Missing(percent(context, files))
    }

    /** How a Download again is going, or null while there is none. The files in use are [State.Ready] meanwhile. */
    fun again(context: Context): State? = if (refetching(context) && installed(context)) progress(context, fresh) else null

    private fun progress(context: Context, pair: List<ModelStore>): State {
        val states = pair.map { it.state.value }
        if (states.any { it is ModelStore.State.Loading }) return State.Downloading(percent(context, pair))
        if (ModelStore.State.WaitingForWifi in states) return State.WaitingForWifi
        states.filterIsInstance<ModelStore.State.Retry>().firstOrNull()?.let { return State.Failed(it.problem) }
        // Between the first file and the second nothing transfers for a moment: that is not a wait for another model.
        val done = percent(context, pair)
        return if (ModelStorage.transferActive() || done == 0) State.Queued else State.Downloading(done)
    }

    /** One percent over both files. */
    private fun percent(context: Context, pair: List<ModelStore>): Int {
        val done = pair.sumOf { file ->
            val loading = file.state.value as? ModelStore.State.Loading
            when {
                file.installed(context) != null -> file.sizeBytes
                loading != null -> file.sizeBytes * loading.percent / 100
                else -> File(context.noBackupFilesDir, file.partFileName).length().coerceAtMost(file.sizeBytes)
            }
        }
        return (done * 100 / sizeBytes).toInt().coerceAtMost(99)
    }

    /** The person asks for Type (Download, Try again, or setup's button): it starts now, or after the transfer that runs. */
    @Synchronized fun download(context: Context) {
        val app = context.applicationContext
        if (installed(app)) return refresh(app)
        dropFresh(app)
        TypingPreferences(app).lateCorrection = true
        want(app, true)
        files.forEach { it.clearFailure() }
        pump(app)
        changed.value++
    }

    /** The person asks for the files anew (Download again, or Try again after that failed). The ones in use stay until
     * the new ones are verified. The switch stays as it is. */
    @Synchronized fun downloadAgain(context: Context) {
        val app = context.applicationContext
        if (!installed(app)) return download(app)
        if (!refetching(app)) {
            // Anew: nothing an earlier try left counts.
            fresh.forEach { it.delete(app) }
            refetch(app, true)
        }
        fresh.forEach { it.clearFailure() }
        pump(app)
        changed.value++
    }

    /** Starts the next missing file of a download asked for, unless another transfer runs or one of Type's failed (that
     * waits for the person). */
    @Synchronized fun pump(context: Context) {
        val app = context.applicationContext
        if (refetching(app)) return next(app, fresh)
        if (!wanted(app)) return
        if (installed(app)) { want(app, false); return }
        if (!TypingPreferences(app).lateCorrection) return cancel(app)
        next(app, files)
    }

    private fun next(app: Context, pair: List<ModelStore>) {
        if (ModelStorage.transferActive() || pair.any { it.state.value is ModelStore.State.Retry }) return
        pair.firstOrNull { it.installed(app) == null }?.download(app)
    }

    /** Another download goes first: Type's stops where it is and stays asked for, for [pump] to take up. */
    @Synchronized fun giveWay() {
        stores.forEach { it.stop() }
        changed.value++
    }

    /** Downloads now on mobile data too. */
    @Synchronized fun useMobileData(context: Context) {
        val app = context.applicationContext
        if (!refetching(app)) want(app, true)
        stores.forEach { it.chooseMobileData(app) }
        pump(app)
        changed.value++
    }

    /** Stops a download that runs or waits; what arrived stays, as with Pause. A Download again is dropped whole. */
    @Synchronized fun cancel(context: Context) {
        want(context.applicationContext, false)
        dropFresh(context.applicationContext)
        files.forEach { it.stop() }
        changed.value++
        ModelStorage.transferEnded(context)
    }

    /** Lets the keyboard go of the model, then removes both files and any partial one. */
    @Synchronized fun delete(context: Context) {
        val app = context.applicationContext
        want(app, false)
        refetch(app, false)
        File(app.noBackupFilesDir, SWAP_MARKER).delete()
        publish(false)
        LateFixerHost.filesGone()
        stores.forEach { it.delete(app) }
        changed.value++
        ModelStorage.transferEnded(app)
    }

    /** A transfer of any model ended: Type's next file, or its turn, may have come. Main thread. */
    internal fun transferEnded(context: Context) {
        refresh(context)
        pump(context)
    }

    private val foreground = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (activity is OfflineScreen) return
            // A screen in front is where a download that was waiting, or cut off by a restart, carries on.
            pump(activity.applicationContext)
            changed.value++
        }
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** HexApplication calls it at process start: the files are looked at once, and screens are watched. */
    fun start(app: Application) {
        // Each file counts the screens in front for its own Wi-Fi wait, so it is registered before the pair's watch.
        refresh(app)
        app.registerActivityLifecycleCallbacks(foreground)
    }

    internal fun resetForTest(context: Context) {
        refetch(context.applicationContext, false)
        File(context.noBackupFilesDir, SWAP_MARKER).delete()
        stores.forEach { it.delete(context) }
        files = pinned
        stores.forEach { it.delete(context) }
        want(context.applicationContext, false)
        listeners.clear()
        here = false
    }
}
