package com.oddbitlab.hox.speech

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Type's two graphs, a download like the speech models: two pinned [ModelStore] files shown as one. A download asked for
 * ([download]) is remembered until both files are here, so it waits its turn behind another model's transfer, goes on
 * from the first file to the second and survives a restart. Switching Type off drops it ([cancel]); the partial file
 * stays. The keyboard never starts a download: it only reads [here]. */
internal object TypeModel {
    private const val REPOSITORY = "https://huggingface.co/OddBitLab/type/resolve/c8a846af27b53f8439ab1b8e3c61e06c9e111aac"
    private const val PREFS = "models"
    private const val WANTED = "type.wanted"

    private fun file(name: String, path: String, size: Long, hash: String) =
        ModelStore(name, size, hash, "$REPOSITORY/$path", "onnx", wifiFirst = true).apply { resumesByItself = false }

    val encoder = file("type-encoder", "encoder_step_int8.onnx", 34481739L,
        "798d36315074ba3c7f9f50c216d279491d4abbc20a21373c249f69e9bc2daa12")
    val head = file("type-head", "decision_head_int8.onnx", 15125151L,
        "07bba7ec769d56eed3fbf4208ae1a4d4273d4d77e50f624cedbcc95061a48c19")
    private val pinned = listOf(encoder, head)
    /** The pair, encoder first. Tests put small files in their place. */
    @Volatile internal var files: List<ModelStore> = pinned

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

    private fun wanted(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(WANTED, false)
    private fun want(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(WANTED, on).apply()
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

    /** A look at the files: [here] follows them. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        files.forEach { it.refresh(app) }
        val all = installed(app)
        publish(all)
        changed.value++
    }

    fun state(context: Context): State {
        if (installed(context)) return State.Ready
        val states = files.map { it.state.value }
        states.filterIsInstance<ModelStore.State.Loading>().firstOrNull()?.let { return State.Downloading(percent(context)) }
        if (ModelStore.State.WaitingForWifi in states) return State.WaitingForWifi
        states.filterIsInstance<ModelStore.State.Retry>().firstOrNull()?.let { return State.Failed(it.problem) }
        if (!wanted(context)) return State.Missing(percent(context))
        // Between the first file and the second nothing transfers for a moment: that is not a wait for another model.
        return if (ModelStorage.transferActive()) State.Queued
            else if (percent(context) > 0) State.Downloading(percent(context)) else State.Queued
    }

    /** One percent over both files. */
    private fun percent(context: Context): Int {
        val done = files.sumOf { file ->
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
        TypingPreferences(app).lateCorrection = true
        want(app, true)
        files.forEach { it.clearFailure() }
        pump(app)
        changed.value++
    }

    /** Starts the next missing file of a download asked for, unless another transfer runs or one of Type's failed (that
     * waits for the person). */
    @Synchronized fun pump(context: Context) {
        val app = context.applicationContext
        if (!wanted(app)) return
        if (installed(app)) { want(app, false); return }
        if (!TypingPreferences(app).lateCorrection) return cancel(app)
        if (ModelStorage.transferActive() || files.any { it.state.value is ModelStore.State.Retry }) return
        files.first { it.installed(app) == null }.download(app)
    }

    /** Downloads now on mobile data too. */
    @Synchronized fun useMobileData(context: Context) {
        val app = context.applicationContext
        want(app, true)
        files.forEach { it.chooseMobileData(app) }
        pump(app)
        changed.value++
    }

    /** Stops a download that runs or waits; what arrived stays, as with Pause. */
    @Synchronized fun cancel(context: Context) {
        want(context.applicationContext, false)
        files.forEach { it.stop() }
        changed.value++
        ModelStorage.transferEnded(context)
    }

    /** Lets the keyboard go of the model, then removes both files and any partial one. */
    @Synchronized fun delete(context: Context) {
        val app = context.applicationContext
        want(app, false)
        publish(false)
        files.forEach { it.delete(app) }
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
        files.forEach { it.delete(context) }
        files = pinned
        files.forEach { it.delete(context) }
        want(context.applicationContext, false)
        listeners.clear()
        here = false
    }
}
