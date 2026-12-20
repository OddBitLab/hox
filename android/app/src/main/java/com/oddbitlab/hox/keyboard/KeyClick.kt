package com.oddbitlab.hox.keyboard

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.pow

/** Stored key sound preference: not set ([FollowPhone], Android's own touch sound following the phone),
 * [On] (Hox's own AOSP keypress samples through a SoundPool), or [Off] (silent). */
internal enum class KeySound(val key: String?) {
    FollowPhone(null), On("on"), Off("off");
    companion object {
        fun of(stored: String?): KeySound = when (stored) {
            "on" -> On
            "off" -> Off
            else -> FollowPhone
        }
    }
}

/** What a key press actually plays for a given [KeySound] state and microphone recording state. */
internal enum class KeyClickAction { Silent, System, Own }

/** Settings › Key sound › Volume choices. */
internal enum class KeySoundVolume(val percent: Int) {
    Quiet(60), Medium(80), Loud(100);
    companion object {
        fun nearest(percent: Int): KeySoundVolume = entries.minBy { abs(it.percent - percent) }
    }
}

/** Whether key sound is effectively on: explicit [KeySound.On], or unset ([KeySound.FollowPhone]) with
 * Android's Touch sounds on. */
internal fun keySoundActive(state: KeySound, touchSounds: Boolean): Boolean = when (state) {
    KeySound.On -> true
    KeySound.Off -> false
    KeySound.FollowPhone -> touchSounds
}

/** Whether the phone's ringer mode mutes sonification sounds (silent or vibrate). */
internal fun ringerMuted(ringerMode: Int): Boolean =
    ringerMode == AudioManager.RINGER_MODE_SILENT || ringerMode == AudioManager.RINGER_MODE_VIBRATE

/** Whether the Key sound row shows the muted-by-ringer detail line. */
internal fun keySoundQuietNote(active: Boolean, ringerMode: Int, otherwiseMuted: Boolean = false): Boolean =
    active && (ringerMuted(ringerMode) || otherwiseMuted)

/** Whether Do Not Disturb holds back the phone's interface sounds: any level but off, unless its own settings let
 * system sounds through ([systemAllowed]). */
internal fun doNotDisturbMutes(filter: Int, systemAllowed: Boolean): Boolean = when (filter) {
    NotificationManager.INTERRUPTION_FILTER_ALARMS, NotificationManager.INTERRUPTION_FILTER_NONE -> true
    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> !systemAllowed
    else -> false
}

/** Reads Android's touch feedback, touch sounds and ringer state. Never called on the key-press touch path. */
internal object SystemFeedback {
    @Suppress("DEPRECATION")
    fun touchFeedbackEnabled(context: Context): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)

    fun touchSoundsEnabled(context: Context): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0
    }.getOrDefault(true)

    fun ringerMode(context: Context): Int = runCatching {
        context.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
    }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)

    /** Key sounds cannot be heard though the ringer is on: their volume (the ring volume on phones) is at 0, or Do
     * Not Disturb holds them back. */
    fun keySoundsMuted(context: Context): Boolean = runCatching {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && (audio.getStreamVolume(AudioManager.STREAM_SYSTEM) == 0 ||
                audio.isStreamMute(AudioManager.STREAM_SYSTEM))) return true
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return false
        val systemAllowed = Build.VERSION.SDK_INT >= 30 && runCatching {
            notifications.consolidatedNotificationPolicy.priorityCategories and
                NotificationManager.Policy.PRIORITY_CATEGORY_SYSTEM != 0
        }.getOrDefault(false)
        doNotDisturbMutes(notifications.currentInterruptionFilter, systemAllowed)
    }.getOrDefault(false)
}

/** Internal seam over [SoundPool] so unit tests can drive loading, playbacks and release deterministically. */
internal interface KeySoundPool {
    fun load(assetPath: String): Int
    fun play(soundId: Int, volume: Float)
    fun release()
}

private class AndroidKeySoundPool(
    private val context: Context,
    private val onLoaded: (KeySoundPool, Int) -> Unit,
) : KeySoundPool {
    private val pool: SoundPool = run {
        @Suppress("DEPRECATION") // FLAG_LOW_LATENCY requests the low-latency SoundPool output path.
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setFlags(AudioAttributes.FLAG_LOW_LATENCY)
            .build()
        SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attributes).build().also { built ->
            built.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) onLoaded(this@AndroidKeySoundPool, sampleId)
            }
        }
    }

    override fun load(assetPath: String): Int = try {
        context.assets.openFd(assetPath).use { pool.load(it, 1) }
    } catch (_: Exception) {
        0
    }

    override fun play(soundId: Int, volume: Float) {
        try {
            pool.play(soundId, volume, volume, 1, 0, 1f)
        } catch (_: RuntimeException) {
            // A concurrent release on shutdown can race a touch; stay silent rather than crash.
        }
    }

    override fun release() {
        runCatching { pool.release() }
    }
}

/** The key click each key plays as it goes down.
 * - [KeySound.FollowPhone] (not set): Android's own touch sound (`AudioManager.playSoundEffect`), following the phone.
 * - [KeySound.On]: Hox's own AOSP keypress samples through one low-latency sonification [SoundPool] (4 streams),
 *   so silent and vibrate mode still mute it. Loaded off the main thread when the keyboard starts or switches on,
 *   released when leaving [KeySound.On] or when the service dies.
 * - [KeySound.Off] or while recording from the microphone: silent.
 * The touch path (`play`) never reads disk, creates a pool, blocks, or plays a press late. */
internal object KeyClick {
    const val MIN = 5
    const val MAX = 100
    /** -6 dB. The samples are levelled near full scale: as AOSP ships them a letter's click was too quiet to hear. */
    const val DEFAULT = 80
    /** Each 10% below 100 is this many dB quieter, so 50% is -15 dB and 5% is -28.5 dB. */
    private const val DB_PER_TEN = 3f
    /** Max time a Settings preview click waits for a freshly-loaded SoundPool before dropping. */
    private const val PREVIEW_WAIT_MS = 500L

    private class LoadedPool(
        val generation: Long,
        val pool: KeySoundPool,
        val standard: Int,
        val spacebar: Int,
        val delete: Int,
        val enter: Int,
        val ready: MutableSet<Int>,
    ) {
        fun idFor(sound: Int): Int = when (sound) {
            AudioManager.FX_KEYPRESS_SPACEBAR -> spacebar
            AudioManager.FX_KEYPRESS_DELETE -> delete
            AudioManager.FX_KEYPRESS_RETURN -> enter
            else -> standard
        }
    }

    private class PendingPreview(val generation: Long, val percent: Int, val expiresAtMs: Long)

    private val lifecycleLock = Any()
    private val loader = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Hox key sounds").apply { isDaemon = true }
    }
    private var wanted = false
    private var generation = 0L
    private var pendingPreview: PendingPreview? = null
    @Volatile private var active: LoadedPool? = null

    /** Test seams; null in production. */
    internal var poolFactory: ((Context, onLoaded: (KeySoundPool, Int) -> Unit) -> KeySoundPool)? = null
    internal var loadRunner: ((Runnable) -> Unit)? = null
    internal var systemPlayer: ((Context, Int) -> Unit)? = null

    fun clamp(percent: Int) = percent.coerceIn(MIN, MAX)

    /** The raw amplitude scalar for [percent]: 1 at 100%, 3 dB less per 10%. */
    fun scalar(percent: Int): Float = 10f.pow((clamp(percent) - MAX) / 10f * DB_PER_TEN / 20f)

    fun action(state: KeySound, recording: Boolean): KeyClickAction = when {
        recording -> KeyClickAction.Silent
        state == KeySound.On -> KeyClickAction.Own
        state == KeySound.Off -> KeyClickAction.Silent
        else -> KeyClickAction.System
    }

    fun asset(sound: Int): String = when (sound) {
        AudioManager.FX_KEYPRESS_SPACEBAR -> "sounds/keys/KeypressSpacebar.wav"
        AudioManager.FX_KEYPRESS_DELETE -> "sounds/keys/KeypressDelete.wav"
        AudioManager.FX_KEYPRESS_RETURN -> "sounds/keys/KeypressReturn.wav"
        else -> "sounds/keys/KeypressStandard.wav"
    }

    private fun runOffMain(task: Runnable) {
        val custom = loadRunner
        if (custom != null) custom(task) else loader.execute(task)
    }

    /** Loads the SoundPool off the main thread when not already loaded or loading. */
    fun load(context: Context) {
        val app = context.applicationContext
        val gen: Long
        synchronized(lifecycleLock) {
            if (wanted) return
            wanted = true
            gen = ++generation
        }
        runOffMain { buildPool(app, gen) }
    }

    /** Releases the SoundPool off the main thread and cancels any in-flight load. */
    fun release() {
        val toRelease: KeySoundPool?
        synchronized(lifecycleLock) {
            wanted = false
            generation++
            pendingPreview = null
            toRelease = active?.pool
            active = null
        }
        if (toRelease != null) runOffMain { toRelease.release() }
    }

    private fun buildPool(app: Context, gen: Long) {
        synchronized(lifecycleLock) {
            if (!wanted || generation != gen) return
        }
        val ready = ConcurrentHashMap.newKeySet<Int>()
        val factory = poolFactory
        val pool = if (factory != null) {
            factory(app) { p, id -> onSampleLoaded(p, id, ready) }
        } else {
            AndroidKeySoundPool(app) { p, id -> onSampleLoaded(p, id, ready) }
        }
        val standard = pool.load(asset(AudioManager.FX_KEYPRESS_STANDARD))
        val spacebar = pool.load(asset(AudioManager.FX_KEYPRESS_SPACEBAR))
        val delete = pool.load(asset(AudioManager.FX_KEYPRESS_DELETE))
        val enter = pool.load(asset(AudioManager.FX_KEYPRESS_RETURN))
        val built = LoadedPool(gen, pool, standard, spacebar, delete, enter, ready)

        val previewToPlay: Int?
        var discard = false
        synchronized(lifecycleLock) {
            if (!wanted || generation != gen) {
                discard = true
                previewToPlay = null
            } else {
                active = built
                previewToPlay = consumePreviewIfReady(built)
            }
        }
        if (discard) {
            pool.release()
        } else if (previewToPlay != null) {
            pool.play(standard, scalar(previewToPlay))
        }
    }

    private fun onSampleLoaded(pool: KeySoundPool, sampleId: Int, ready: MutableSet<Int>) {
        ready.add(sampleId)
        val loaded = active
        if (loaded == null || loaded.pool !== pool || sampleId != loaded.standard) return
        val previewToPlay = synchronized(lifecycleLock) {
            if (active === loaded) consumePreviewIfReady(loaded) else null
        }
        if (previewToPlay != null) pool.play(sampleId, scalar(previewToPlay))
    }

    private fun consumePreviewIfReady(loaded: LoadedPool): Int? {
        val pending = pendingPreview ?: return null
        if (pending.generation != loaded.generation) return null
        if (loaded.standard == 0 || loaded.standard !in loaded.ready) return null
        pendingPreview = null
        if (SystemClock.uptimeMillis() > pending.expiresAtMs) return null
        return pending.percent
    }

    /** Hot touch path: lock-free, no disk I/O, no pool creation, never plays late if loading isn't done. */
    fun play(context: Context, sound: Int, state: KeySound, percent: Int, recording: Boolean) {
        when (action(state, recording)) {
            KeyClickAction.Silent -> return
            KeyClickAction.System -> {
                val player = systemPlayer
                if (player != null) player(context, sound)
                else context.getSystemService(AudioManager::class.java)?.playSoundEffect(sound)
            }
            KeyClickAction.Own -> {
                val loaded = active ?: return
                val id = loaded.idFor(sound)
                if (id != 0 && id in loaded.ready) loaded.pool.play(id, scalar(percent))
            }
        }
    }

    /** Settings preview: plays one standard click from Hox's SoundPool (loading it if needed). */
    fun preview(context: Context, percent: Int) {
        val loaded = active
        if (loaded != null && loaded.standard != 0 && loaded.standard in loaded.ready) {
            loaded.pool.play(loaded.standard, scalar(percent))
            return
        }
        val app = context.applicationContext
        val startBuild: Long?
        synchronized(lifecycleLock) {
            val current = active
            if (current != null && current.standard != 0 && current.standard in current.ready) {
                current.pool.play(current.standard, scalar(percent))
                return
            }
            if (!wanted) {
                wanted = true
                generation++
                startBuild = generation
            } else {
                startBuild = null
            }
            pendingPreview = PendingPreview(generation, percent, SystemClock.uptimeMillis() + PREVIEW_WAIT_MS)
        }
        if (startBuild != null) runOffMain { buildPool(app, startBuild) }
    }

    internal fun resetForTest() {
        val toRelease: KeySoundPool?
        synchronized(lifecycleLock) {
            wanted = false
            generation++
            pendingPreview = null
            toRelease = active?.pool
            active = null
        }
        toRelease?.release()
        poolFactory = null
        loadRunner = null
        systemPlayer = null
    }
}
