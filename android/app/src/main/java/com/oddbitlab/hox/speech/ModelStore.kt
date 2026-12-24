package com.oddbitlab.hox.speech

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Whether the phone's network costs nothing per byte, as Android judges it: true on most Wi-Fi, false on mobile data or a
 * metered Wi-Fi (a phone's hotspot), null with no network. Android leaves the network's name and other location details
 * out of what it returns here; this is all Hox asks about the network (ACCESS_NETWORK_STATE). */
internal fun unmeteredNetwork(context: Context): Boolean? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    return connectivity.getNetworkCapabilities(connectivity.activeNetwork ?: return null)?.let(::unmetered)
}
internal fun unmetered(capabilities: NetworkCapabilities) = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)

/** A Wi-Fi-first download waits on a network that charges for data, unless the person chose mobile data for it. With
 * no network at all it goes ahead and fails as before, saying there's no connection. */
internal fun waitsForWifi(mobileDataChosen: Boolean, unmetered: Boolean?) = !mobileDataChosen && unmetered == false

/** A Hox screen in front of another app that must make no network request: a model download in progress does not
 * resume while it shows (Labs › Dictate from Quick Settings' sheet). */
internal interface OfflineScreen

/** Hox's network operation: an explicit, fixed model GET from Hox's own screens, each file pinned by revision, size and
 * SHA-256 ([small] from setup or Dictation settings, [english] from Labs or, with Labs › Pick the English model for this
 * phone, when Hox is opened). The keyboard never calls it. A wifiFirst download (both models, whoever asked) waits for
 * an unmetered network ([State.WaitingForWifi]) unless the person chooses mobile data. */
internal class ModelStore(private val name: String, private val size: Long, private val hash: String,
                          private val url: String, private val extension: String,
                          internal val wifiFirst: Boolean = false) {
    /** Whether a screen coming to the front takes a cut-off download up again by itself. Type's files are [TypeModel]'s
     * to take up: one switched off keeps its partial file and must not. */
    internal var resumesByItself = true

    /** The same download kept under [other], so it can run while this one's file stays in use. */
    internal fun copyNamed(other: String) = ModelStore(other, size, hash, url, extension, wifiFirst)
        .also { it.resumesByItself = resumesByItself }

    companion object {
        /** Whisper small, the default speech model. */
        val small = ModelStore("whisper-small", 190085487L, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
            "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small-q5_1.bin", "bin",
            wifiFirst = true)
        /** Labs › Faster English dictation: NVIDIA's Parakeet TDT-CTC 110M, as transcribe.cpp's authors converted it. */
        val english = ModelStore("parakeet-tdt_ctc-110m", 135373280L, "7dd44c74a331d788a4e5f8b16913b3feb29ced22cf5613aad0e0f6cd30516296",
            "https://huggingface.co/handy-computer/parakeet-tdt_ctc-110m-gguf/resolve/1c3f0d5378fdd358905cc410a93ed9e64f52d170/parakeet-tdt_ctc-110m-Q8_0.gguf",
            "gguf", wifiFirst = true)
    }

    enum class Problem { Connection, Server, Space }
    sealed interface State {
        data object Available : State
        data object Ready : State
        data class Retry(val problem: Problem) : State
        data class Loading(val percent: Int) : State
        /** On a network that charges for data: it starts by itself on Wi-Fi, or now with [useMobileData]. */
        data object WaitingForWifi : State
    }
    private class Failure(val problem: Problem) : Exception()
    internal class Deleted : Exception()
    private val progress = MutableStateFlow<State>(State.Available)
    val state = progress.asStateFlow()
    /** Volatile so [downloading] can be read lock-free by the other channels' starters (no lock ordering). */
    @Volatile private var running = false
    private var waiting = false
    private var watching = false
    private var started = 0
    private var stops = 0
    /** Bumped by [delete], so a transfer in progress stops and leaves nothing behind. */
    @Volatile private var generation = 0
    /** The [generation] of the last transfer started: one stopping after [delete] cleans up only while no newer one began. */
    private var transferring = -1
    /** The installed file's name, after its SHA-256. */
    internal val fileName get() = "$name-$hash.$extension"
    internal val partFileName get() = "$name-$hash.part"
    private fun path(context: Context) = File(context.noBackupFilesDir, fileName)
    private fun part(context: Context) = partIn(context.noBackupFilesDir)
    private fun partIn(dir: File) = File(dir, partFileName)
    fun installed(context: Context) = installedIn(context.noBackupFilesDir)
    internal fun installedIn(dir: File) = File(dir, fileName).takeIf { it.isFile && it.length() == size }
    internal val sizeBytes get() = size
    /** The download's size, said before it starts. */
    val megabytes get() = ((size + 500_000) / 1_000_000).toInt()

    /** [installed], once its contents match the pinned SHA-256 (hashed once, then remembered across processes). A file
     * that doesn't is deleted, so its row offers the download again. */
    fun verified(context: Context) = verifiedIn(context.noBackupFilesDir, context)
    internal fun verifiedIn(dir: File, context: Context? = null): File? {
        val file = installedIn(dir) ?: return null
        if (ModelVerification.matches(file, context, size, hash, "model.$name.")) return file
        HexProblems.record(ProblemArea.Storage, ProblemLevel.Error, "speech_model_checksum_failed model=$name")
        ModelVerification.clear(file, "model.$name.", context)
        synchronized(this) { file.delete(); if (!running) progress.value = State.Available }
        return null
    }

    /** After a load or decode failed, removes the installed file only when its checksum no longer matches: a failure
     * for another reason, such as a shortage of memory, is not proof its bytes are wrong and keeps it for the next try. */
    internal fun removeIfChecksumFailed(dir: File, context: Context? = null) {
        if (installedIn(dir) != null) verifiedIn(dir, context)
    }

    /** Takes [from]'s verified file as this one's, in one step: whatever was here is replaced. */
    @Synchronized internal fun takeFrom(from: ModelStore, context: Context) {
        val app = context.applicationContext
        from.installed(app)?.let {
            Files.move(it.toPath(), path(app).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            // Hashed again before the next load.
            ModelVerification.clear(path(app), "model.$name.", app)
        }
        from.delete(app)
    }

    /** Removes the file and any partial download, stopping a transfer in progress; [state] is Available again. */
    @Synchronized fun delete(context: Context) {
        val app = context.applicationContext
        deleteIn(app.noBackupFilesDir, app)
        forgetMobileData(app)
        ModelStorage.transferEnded(app)
    }
    @Synchronized internal fun deleteIn(dir: File, context: Context? = null) {
        generation++
        // The transfer in progress no longer counts: a download asked for now starts at once, and the old one stops at its
        // next touch of the part file ([owned]), so it never touches the new one's.
        running = false
        waiting = false
        unwatchNetwork()
        val file = File(dir, fileName)
        ModelVerification.clear(file, "model.$name.", context)
        file.delete(); partIn(dir).delete()
        progress.value = State.Available
    }
    /** Stops a transfer or a wait and keeps the partial file, so a later [download] goes on from there. */
    @Synchronized internal fun stop() {
        if (running || waiting) generation++
        // The stopped transfer's own end must not clear the partial file ([endedStopped]).
        transferring = -1
        running = false
        waiting = false
        unwatchNetwork()
        if (progress.value != State.Ready) progress.value = State.Available
    }

    /** A failure the person answered with a new try no longer shows. */
    @Synchronized internal fun clearFailure() { if (progress.value is State.Retry) progress.value = State.Available }

    /** Whether a transfer of the current generation runs. Lock-free: read by the other channels' starters. */
    internal val downloading: Boolean
        get() = running

    /** Marks a transfer started, returning the [generation] it belongs to. */
    @Synchronized internal fun begin(): Int {
        running = true; waiting = false
        transferring = generation
        unwatchNetwork()
        return generation
    }

    /** Runs [action] on the part file only while [mine] is still the current download, checked under the same lock as
     * [delete]: a transfer it stopped throws [Deleted] here instead, so it never deletes, truncates or writes a newer
     * download's part file. */
    internal fun <T> owned(mine: Int, action: () -> T): T = synchronized(this) {
        if (generation != mine) throw Deleted()
        action()
    }

    /** Whether a transfer of [mine] that just ended was stopped by [delete]. Its own end frees the store; a stopped one
     * clears whatever it wrote last, unless a download asked for since owns the files and the state now. */
    @Synchronized internal fun endedStopped(mine: Int, dir: File): Boolean {
        unwatchNetwork()
        if (generation == mine) { running = false; return false }
        if (transferring == mine && !waiting) { partIn(dir).delete(); File(dir, fileName).delete(); progress.value = State.Available }
        return true
    }

    /** The person's choice to download on mobile data, kept until this file is installed or deleted, so a download that
     * resumes later doesn't wait for Wi-Fi again. */
    private fun choices(app: Context) = app.getSharedPreferences("models", Context.MODE_PRIVATE)
    private fun mobileDataChosen(app: Context) = choices(app).getBoolean("$name.mobileData", false)
    private fun forgetMobileData(app: Context) = choices(app).edit().remove("$name.mobileData").apply()

    /** Downloads now on mobile data too (the waiting row's action). */
    @Synchronized fun useMobileData(context: Context) {
        val app = context.applicationContext
        chooseMobileData(app)
        download(app)
    }

    internal fun chooseMobileData(app: Context) = choices(app).edit().putBoolean("$name.mobileData", true).apply()

    private var network: ConnectivityManager.NetworkCallback? = null
    private var networkManager: ConnectivityManager? = null
    /** While it waits for Wi-Fi, an unmetered network starts it if a Hox screen is in front (Android closes a backgrounded
     * app's connections; a screen coming to the front checks again). */
    private fun watchNetwork(app: Context) {
        if (network != null) return
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return
        network = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(changed: Network, capabilities: NetworkCapabilities) {
                if (unmetered(capabilities)) synchronized(this@ModelStore) {
                    if (progress.value == State.WaitingForWifi && started > 0) download(app)
                }
            }
        }.also { connectivity.registerDefaultNetworkCallback(it) }
        networkManager = connectivity
    }

    /** The Wi-Fi wait is over (the download started, ended or was deleted): unregister so the process is not woken on
     * every network change for the rest of its life. The next wait registers again. */
    private fun unwatchNetwork() {
        val callback = network ?: return
        network = null
        val manager = networkManager
        networkManager = null
        if (manager != null) runCatching { manager.unregisterNetworkCallback(callback) }
    }

    @Synchronized fun refresh(context: Context) {
        val app = context.applicationContext as Application
        if (!watching) { watching = true; app.registerActivityLifecycleCallbacks(foreground) }
        if (installed(app) != null) progress.value = State.Ready
        else if (progress.value == State.Ready) progress.value = State.Available
    }

    // Android closes a backgrounded app's connections, and a swipe from recents or a reboot ends the process.
    // A started download keeps its partial file and carries on whenever a Hox screen is in front again.
    private val foreground = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (activity is OfflineScreen) return
            synchronized(this@ModelStore) {
                if (started++ == 0 && resumesByItself && !running && (waiting || part(activity).exists()) && installed(activity) == null) download(activity)
                if (progress.value == State.WaitingForWifi) watchNetwork(activity.applicationContext)
            }
        }
        override fun onActivityStopped(activity: Activity) {
            if (activity is OfflineScreen) return
            // With no screen in front the Wi-Fi callback could start nothing, so it is given back.
            synchronized(this@ModelStore) { if (--started == 0) { stops++; unwatchNetwork() } }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** Whether a download asked for now starts at once: always for a file that isn't Wi-Fi-first, else unless the network
     * charges for data ([unmetered] false) and the person didn't choose mobile data. A tap and Labs › Pick the English model
     * for this phone ask the same way ([download]); only Use mobile data ([useMobileData]) chooses it. */
    internal fun startsNow(mobileDataChosen: Boolean, unmetered: Boolean?) = !wifiFirst || !waitsForWifi(mobileDataChosen, unmetered)

    @Synchronized fun download(context: Context) {
        if (this === english && !parakeetSupported()) return
        val app = context.applicationContext
        if (installed(app) != null) { progress.value = State.Ready; unwatchNetwork(); return }
        if (running) return
        // One transfer at a time, whichever channel started it: an import or the update download, or the other
        // built-in model's transfer, refuses this one instead of racing it for free space and part files.
        if (ModelStorage.transferActive()) return
        if (!startsNow(mobileDataChosen(app), unmeteredNetwork(app))) {
            waiting = true; progress.value = State.WaitingForWifi; watchNetwork(app); return
        }
        val mine = begin()
        val part = part(app)
        progress.value = State.Loading((part.length().coerceIn(0, size) * 100 / size).toInt().coerceAtMost(99))
        val since = stops
        Thread({
            val result = try {
                val resumed = part.length() > 0
                // A resumed file that fails the checksum is discarded and fetched once more from the start.
                if (transfer(app, part, mine) || resumed && transfer(app, part, mine)) State.Ready else State.Retry(Problem.Server)
            } catch (_: Deleted) { null }
            catch (e: Failure) {
                HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn,
                    "model_download_failed model=$name problem=${e.problem.name}")
                State.Retry(e.problem)
            }
            catch (e: IOException) {
                val problem = if (app.noBackupFilesDir.usableSpace < 8_000_000) Problem.Space else Problem.Connection
                HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Warn,
                    "model_download_io_failed model=$name problem=${problem.name}", e)
                State.Retry(problem)
            }
            catch (e: Exception) {
                HexProblems.record(app, ProblemArea.SpeechModel, ProblemLevel.Error,
                    "model_download_unexpected_failed model=$name", e)
                State.Retry(Problem.Server)
            }
            synchronized(this) {
                if (endedStopped(mine, app.noBackupFilesDir)) {
                    // Deleted while it ran: a download asked for since says how it goes.
                } else if (result == null) {
                    progress.value = State.Available
                // A Wi-Fi-first download whose Wi-Fi went away waits for it again rather than saying there's no connection.
                } else if (result == State.Retry(Problem.Connection) && (started == 0 || stops != since ||
                        !startsNow(mobileDataChosen(app), unmeteredNetwork(app)))) {
                    waiting = true
                    if (started > 0) download(app)
                } else progress.value = result
            }
            ModelStorage.transferEnded(app)
        }, "Hox $name download").start()
    }

    /** Returns false, after deleting the partial file, when the finished file fails the checksum. */
    private fun transfer(app: Context, part: File, mine: Int): Boolean {
        owned(mine) { if (part.length() > size) part.delete() }
        if (app.noBackupFilesDir.usableSpace <= size - part.length() + 8_000_000) throw Failure(Problem.Space)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = part.length()
        if (total > 0) part.inputStream().use { input -> pump(input) { buffer, count -> digest.update(buffer, 0, count) } }
        var http = open(total)
        if (total > 0 && if (http == null) total < size else http.responseCode == 206 && !resumes(http, total)) {
            http?.disconnect(); owned(mine) { part.delete() }; total = 0; digest.reset()
            http = open(0) ?: throw Failure(Problem.Server)
        }
        if (http != null) try {
            if (http.responseCode == 200) { total = 0; digest.reset() }
            http.inputStream.use { input ->
                owned(mine) { FileOutputStream(part, total > 0) }.use { output ->
                    pump(input) { buffer, count ->
                        total += count
                        if (total > size) throw Failure(Problem.Server)
                        digest.update(buffer, 0, count)
                        owned(mine) {
                            output.write(buffer, 0, count)
                            progress.value = State.Loading((total * 100 / size).toInt().coerceAtMost(99))
                        }
                    }
                    output.fd.sync()
                }
            }
        } finally { http.disconnect() }
        if (total < size) throw IOException("Model download ended early")
        if (digest.digest().joinToString("") { "%02x".format(it) } != hash) { owned(mine) { part.delete() }; return false }
        synchronized(this) {
            if (generation != mine) throw Deleted()
            Files.move(part.toPath(), path(app).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            forgetMobileData(app)
        }
        return true
    }

    private inline fun pump(input: InputStream, each: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            each(buffer, count)
        }
    }

    private fun resumes(http: HttpsURLConnection, from: Long) =
        http.getHeaderField("Content-Range") == "bytes $from-${size - 1}/$size"

    /** Opens the model at [from] bytes; null when the server says nothing is left to send. */
    private fun open(from: Long): HttpsURLConnection? {
        var target = URL(url)
        repeat(6) {
            val host = target.host.lowercase(java.util.Locale.ROOT)
            if (target.protocol != "https" || target.userInfo != null || target.port !in listOf(-1, 443) ||
                !(host == "huggingface.co" || host.endsWith(".cdn.hf.co") || host == "cas-bridge.xethub.hf.co")) throw Failure(Problem.Server)
            val http = target.openConnection() as HttpsURLConnection
            try {
                http.instanceFollowRedirects = false
                http.connectTimeout = 15_000; http.readTimeout = 45_000
                // Android's default user agent includes the phone model and OS build.
                http.setRequestProperty("User-Agent", "HoxModelDownloader/1")
                http.setRequestProperty("Accept-Encoding", "identity")
                if (from > 0) http.setRequestProperty("Range", "bytes=$from-")
                when (http.responseCode) {
                    200, 206 -> return http
                    416 -> { http.disconnect(); return null }
                    301, 302, 303, 307, 308 -> target = URL(target, http.getHeaderField("Location") ?: throw Failure(Problem.Server))
                    else -> throw Failure(Problem.Server)
                }
            } catch (e: Exception) { http.disconnect(); throw e }
            http.disconnect()
        }
        throw Failure(Problem.Server)
    }
}
