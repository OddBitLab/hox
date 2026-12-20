package com.oddbitlab.hox.speech

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/** What a speculation decodes: a pause's predicted piece, the tail after earlier pieces, or a whole short dictation. */
internal enum class SpeculationKind { Cut, Tail, Whole }

internal enum class SpeculationState { Queued, Running, Done, Failed, Aborted, Discarded }

/** A model decode that finished before its audio was handed over. The text itself is never in diagnostics; this holder
 * only moves the ordinary decode result and its ordinary [SpeechModel.Spent] to the pass that uses it. */
internal class Predecoded(val heard: Heard, val spent: SpeechModel.Spent?, val job: Long, val endedAt: Long)

/** The exact input and output of one speculative decode. Identity is proved by content, never by where the samples
 * were guessed to be: a real pass compares the array it built as it always did with [audio] and uses [heard] only on
 * an exact match of it, its count, its options and the model key. */
internal class Speculation(
    val kind: SpeculationKind,
    audio: ShortArray,
    val count: Int,
    val options: SpeechOptions,
    val modelKey: String,
    val job: Long,
    /** A cut's sample for [SpeculationKind.Cut], the last voiced sample for the end kinds. */
    val boundary: Int,
) {
    @Volatile var audio: ShortArray? = audio
        private set
    @Volatile var state = SpeculationState.Queued
    @Volatile var heard: Heard? = null
    @Volatile var spent: SpeechModel.Spent? = null
    @Volatile var startedAt = 0L
    @Volatile var endedAt = 0L
    /** The predicted cut really was handed over, so speech after it cannot make this result stale. */
    @Volatile var sealed = false
    @Volatile var used = false

    fun usable() = state == SpeculationState.Done && !used && heard?.text?.trim()?.isNotEmpty() == true

    /** Whether the input itself is exactly [pcm] until [count], whatever the decode's state is. The recorder uses
     * this at ✓ to stop a running speculation whose audio can never be the real pass's. */
    fun inputMatches(pcm: ShortArray, count: Int, options: SpeechOptions, modelKey: String): Boolean {
        val mine = audio ?: return false
        if (this.count != count || this.options != options || this.modelKey != modelKey) return false
        if (mine.size < count || pcm.size < count) return false
        if (mine === pcm) return true
        for (i in 0 until count) if (mine[i] != pcm[i]) return false
        return true
    }

    /** Whether this is exactly the model input [pcm] until [count] is, with the same options and imported model. */
    fun matches(pcm: ShortArray, count: Int, options: SpeechOptions, modelKey: String): Boolean =
        usable() && inputMatches(pcm, count, options, modelKey)

    /** Drop this holder's reference once the result cannot or need not be used again. */
    fun freeAudio() { audio = null }

    /** The decode ended. One thrown away meanwhile stays thrown away. */
    fun finish(heard: Heard?, spent: SpeechModel.Spent?) {
        if (state != SpeculationState.Running) return
        this.heard = heard
        this.spent = spent
        endedAt = System.nanoTime()
        state = if (heard?.text?.trim()?.isNotEmpty() == true) SpeculationState.Done else SpeculationState.Failed
        if (state != SpeculationState.Done) audio = null
    }

    fun throwAway(state: SpeculationState = SpeculationState.Discarded) {
        this.state = state
        audio = null
    }

    fun predecoded(): Predecoded? {
        val result = heard ?: return null
        if (!usable()) return null
        used = true
        freeAudio()
        return Predecoded(result, spent, job, endedAt)
    }
}

/** Battery, thermal and power-saver facts once for a dictation. Values are deliberately plain so tests can set them. */
internal class SpeculationPower(val powerSaver: Boolean, val thermalAtLeastModerate: Boolean, val batteryPercent: Int,
                                val charging: Boolean)

/** Why speculation stays off, in the words Diagnostics uses; null when it may run. */
internal fun speculationBlock(power: SpeculationPower): String? = when {
    power.powerSaver -> "power saver"
    power.thermalAtLeastModerate -> "hot"
    power.batteryPercent <= 15 && !power.charging -> "battery"
    else -> null
}

/** Android's power facts, read by the recording thread once in a dictation. Every system read is best-effort: no
 * speculation is worth an exception in dictation, and an unreadable battery does not block it. */
internal fun readSpeculationPower(context: Context): SpeculationPower {
    val manager = runCatching { context.getSystemService(PowerManager::class.java) }.getOrNull()
    val saver = runCatching { manager?.isPowerSaveMode == true }.getOrDefault(false)
    val hot = runCatching {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && (manager?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_MODERATE
    }.getOrDefault(false)
    val battery = runCatching {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }.getOrNull()
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val percent = if (level >= 0 && scale > 0) level * 100 / scale else 100
    val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
    val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL || plugged != 0
    return SpeculationPower(saver, hot, percent, charging)
}
