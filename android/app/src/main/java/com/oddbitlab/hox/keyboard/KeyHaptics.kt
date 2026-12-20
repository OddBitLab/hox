package com.oddbitlab.hox.keyboard

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Hox's taps, Android's own keyboard pair (HapticFeedbackVibrationProvider: a key press is EFFECT_CLICK, a
 * release EFFECT_TICK). Each plays the phone's predefined effect where its vibrator says it has one, or a
 * short pulse at the phone's default strength where it doesn't. */
internal enum class Tap(private val predefined: Int, internal val millis: Long, val typing: Boolean) {
    /** A key going down, or an emoji picked: a click. */
    Press(VibrationEffect.EFFECT_CLICK, 20, typing = true),
    /** A key held [KeyboardMetrics.RELEASE_TICK_MS] or more lifting: Gboard's second tick. */
    Release(VibrationEffect.EFFECT_TICK, 12, typing = true),
    /** Dictation starting: a click. */
    Start(VibrationEffect.EFFECT_CLICK, 20, typing = false),
    /** Dictation ending (done, cancelled or failed): a tick. */
    End(VibrationEffect.EFFECT_TICK, 12, typing = false),
    /** Labs › Keyboard › Delete words when held: each word a held Delete removes, so the words can be counted by feel. */
    Word(VibrationEffect.EFFECT_HEAVY_CLICK, 30, typing = false);

    /** What this tap plays; with Labs › Keyboard › Keypress vibration strength on ([strength] a percent), a typing
     * tap on a vibrator with amplitude control is this tap's pulse at [KeyVibration.amplitude] instead. Dictation's
     * cues, held Delete's words and a vibrator without amplitude control keep their usual tap. */
    fun effect(vibrator: Vibrator, strength: Int? = null): VibrationEffect =
        hapticCapabilities(vibrator).effect(this, strength, vibrator)

    fun plays(vibrator: Vibrator) = plays(vibrator.areAllEffectsSupported(predefined) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES)

    /** What this tap plays on a vibrator that does or doesn't offer its predefined effect; also what Labs › Diagnostics
     * names. */
    fun plays(offered: Boolean): TapPlay =
        if (offered) TapPlay.Predefined(predefined) else TapPlay.Pulse(millis, VibrationEffect.DEFAULT_AMPLITUDE, predefined)
}

internal sealed interface TapPlay {
    /** Android's predefined [effect] (VibrationEffect.EFFECT_*). */
    data class Predefined(val effect: Int) : TapPlay
    /** A one-shot pulse of [millis] at [amplitude] (1–255, or DEFAULT_AMPLITUDE), because the vibrator doesn't offer [missing]. */
    data class Pulse(val millis: Long, val amplitude: Int, val missing: Int) : TapPlay
}

/** Hox asks for a tap whenever its own Haptics switch is on. It doesn't read Android's Keyboard vibration
 * value: a Galaxy S23 (One UI 9) stores 0 there with touch vibration on, which silenced Hox. The phone's touch
 * feedback setting, strength and Do Not Disturb still apply, through the taps' touch usage. */
internal fun vibrates(haptics: Boolean) = haptics

/** Whether vibration actually happens on this phone: Hox's switch is on and either the person turned it on
 * explicitly in Hox ([hapticsOwn]) or Android's Touch feedback is on. */
internal fun vibrationActive(haptics: Boolean, hapticsOwn: Boolean, touchFeedback: Boolean): Boolean =
    haptics && (hapticsOwn || touchFeedback)

/** Android 13+ VibrationAttributes usage: media when turned on in Hox ([own]), else touch (follows the phone). */
internal fun vibrationUsage(own: Boolean): Int =
    if (own) VibrationAttributes.USAGE_MEDIA else VibrationAttributes.USAGE_TOUCH

/** Pre-Android 13 AudioAttributes usage: media when turned on in Hox ([own]), else assistance sonification. */
internal fun legacyVibrationUsage(own: Boolean): Int =
    if (own) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_ASSISTANCE_SONIFICATION

/** Settings › Vibration › Strength choices. [percent] is null for the phone's own tap (keyVibration off). */
internal enum class VibrationStrength(val percent: Int?) {
    Phone(null), Light(25), Medium(50), Strong(100);
    companion object {
        private val levels = listOf(Light, Medium, Strong)
        fun of(keyVibration: Boolean, percent: Int): VibrationStrength =
            if (!keyVibration) Phone
            else levels.minBy { kotlin.math.abs(it.percent!! - percent) }
    }
}

/** One vibrator's immutable capabilities and the tap artifacts built from them. Android answers hasVibrator(),
 * hasAmplitudeControl() and areAllEffectsSupported() through binder calls, so asking per key press adds IPC and fresh
 * VibrationEffect/VibrationAttributes allocations to every tap. Read each capability once per vibrator instead.
 * The vibrator is not stored: the cache key is a weak reference, so keeping it here would retain every service
 * context passed to [tap]. */
private class HapticCapabilities(vibrator: Vibrator) {
    val hasVibrator: Boolean = vibrator.hasVibrator()
    private val amplitudeControl: Boolean = hasVibrator && vibrator.hasAmplitudeControl()
    private val plays = arrayOfNulls<TapPlay>(Tap.entries.size)
    private val usual = arrayOfNulls<VibrationEffect>(Tap.entries.size)
    private val amplified = arrayOfNulls<VibrationEffect>(Tap.entries.size)
    private val amplifiedAmplitude = IntArray(Tap.entries.size)

    @Synchronized fun playOf(tap: Tap, vibrator: Vibrator): TapPlay =
        plays[tap.ordinal] ?: tap.plays(vibrator).also { plays[tap.ordinal] = it }

    @Synchronized fun effect(tap: Tap, strength: Int?, vibrator: Vibrator): VibrationEffect {
        val amplitude = KeyVibration.amplitude(tap, strength, amplitudeControl)
        if (amplitude != null) {
            val cached = amplified[tap.ordinal]
            if (cached != null && amplifiedAmplitude[tap.ordinal] == amplitude) return cached
            return VibrationEffect.createOneShot(tap.millis, amplitude).also {
                amplified[tap.ordinal] = it
                amplifiedAmplitude[tap.ordinal] = amplitude
            }
        }
        usual[tap.ordinal]?.let { return it }
        return when (val play = playOf(tap, vibrator)) {
            is TapPlay.Predefined -> VibrationEffect.createPredefined(play.effect)
            is TapPlay.Pulse -> VibrationEffect.createOneShot(play.millis, play.amplitude)
        }.also { usual[tap.ordinal] = it }
    }
}

private val hapticCache = WeakHashMap<Vibrator, HapticCapabilities>()
@Synchronized private fun hapticCapabilities(vibrator: Vibrator): HapticCapabilities =
    hapticCache.getOrPut(vibrator) { HapticCapabilities(vibrator) }

@androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object HapticUsage {
    val touch by lazy { VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) }
    val media by lazy { VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA) }
    fun forOwn(own: Boolean): VibrationAttributes = if (own) media else touch
}
private val touchAudioAttributes = lazy {
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
}
private val mediaAudioAttributes = lazy {
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
}

internal fun legacyVibrationAttributes(own: Boolean): AudioAttributes =
    if (own) mediaAudioAttributes.value else touchAudioAttributes.value

/** Plays [tap] on the vibrator itself rather than through View.performHapticFeedback, whose keyboard
 * effects each phone maker may tie to its own keyboard's settings (One UI does), so the Haptics switch is
 * felt on every phone; only this path plays, so a press is never felt twice. With [own] false the taps are
 * touch feedback (USAGE_TOUCH; before Android 13, sonification audio attributes), following the phone's touch
 * feedback setting. With [own] true they go out as media (USAGE_MEDIA; before Android 13, AudioAttributes
 * USAGE_MEDIA + CONTENT_TYPE_SONIFICATION) so turning vibration on in Hox works even when phone touch feedback
 * is off; VIBRATE_ON off and battery saver still win (no bypass flags or hidden APIs). */
internal fun tap(context: Context, haptics: Boolean, tap: Tap, strength: Int? = null, own: Boolean = false) {
    if (!vibrates(haptics)) { TapCounts.stopped.incrementAndGet(); return }
    val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
    val capabilities = hapticCapabilities(vibrator)
    if (!capabilities.hasVibrator) return
    val effect = capabilities.effect(tap, strength, vibrator)
    TapCounts.asked.incrementAndGet()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        vibrator.vibrate(effect, HapticUsage.forOwn(own))
    else @Suppress("DEPRECATION") vibrator.vibrate(effect, legacyVibrationAttributes(own))
}

/** Labs › Keyboard › Keypress vibration strength (#3319): the slider's percent as a vibration amplitude. */
internal object KeyVibration {
    const val MIN = 5
    const val MAX = 100
    const val DEFAULT = 50

    fun clamp(percent: Int) = percent.coerceIn(MIN, MAX)

    /** The amplitude (1–255) [tap] plays at for [percent], or null where it keeps its usual tap: the lab off
     * ([percent] null), a tap that isn't typing, or a vibrator without [hasAmplitudeControl]. */
    fun amplitude(tap: Tap, percent: Int?, hasAmplitudeControl: Boolean): Int? {
        if (percent == null || !tap.typing || !hasAmplitudeControl) return null
        return (clamp(percent) * 255 + MAX / 2) / MAX
    }
}

/** Labs › Diagnostics' haptics counts, in memory only: taps that reached the vibrator, and taps Hox's settings stopped. */
internal object TapCounts {
    val asked = AtomicInteger()
    val stopped = AtomicInteger()
}
