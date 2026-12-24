package com.oddbitlab.hox

import android.os.VibratorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.oddbitlab.hox.keyboard.KeyClick
import com.oddbitlab.hox.keyboard.KeySound
import com.oddbitlab.hox.keyboard.KeySoundVolume
import com.oddbitlab.hox.keyboard.SystemFeedback
import com.oddbitlab.hox.keyboard.Tap
import com.oddbitlab.hox.keyboard.VibrationStrength
import com.oddbitlab.hox.keyboard.keySoundActive
import com.oddbitlab.hox.keyboard.keySoundQuietNote
import com.oddbitlab.hox.keyboard.tap
import com.oddbitlab.hox.keyboard.vibrationActive
import com.oddbitlab.hox.typing.TypingPreferences

private val VibrationStrength.label: Int
    get() = when (this) {
        VibrationStrength.Phone -> R.string.vibration_strength_phone
        VibrationStrength.Light -> R.string.vibration_strength_light
        VibrationStrength.Medium -> R.string.vibration_strength_medium
        VibrationStrength.Strong -> R.string.vibration_strength_strong
    }

private val KeySoundVolume.label: Int
    get() = when (this) {
        KeySoundVolume.Quiet -> R.string.key_sound_volume_quiet
        KeySoundVolume.Medium -> R.string.key_sound_volume_medium
        KeySoundVolume.Loud -> R.string.key_sound_volume_loud
    }

/** Vibration and key sound rows inside a settings Card: Vibration (with Strength and Also on hold and slide
 * while on) and Key sound (with Volume while on). Phone system states are read on compose and refreshed on
 * resume, never per recomposition. */
@Composable
internal fun VibrationSoundRows(typing: TypingPreferences, revision: Int) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    var phoneTouchFeedback by remember { mutableStateOf(SystemFeedback.touchFeedbackEnabled(context)) }
    var phoneTouchSounds by remember { mutableStateOf(SystemFeedback.touchSoundsEnabled(context)) }
    var ringerMode by remember { mutableIntStateOf(SystemFeedback.ringerMode(context)) }
    var soundMuted by remember { mutableStateOf(SystemFeedback.keySoundsMuted(context)) }
    // Do Not Disturb and the volume change from the shade or the buttons, without leaving this page.
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused, revision) {
        ringerMode = SystemFeedback.ringerMode(context)
        soundMuted = SystemFeedback.keySoundsMuted(context)
    }
    val hasAmplitudeControl = remember {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator?.hasAmplitudeControl() == true
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                phoneTouchFeedback = SystemFeedback.touchFeedbackEnabled(context)
                phoneTouchSounds = SystemFeedback.touchSoundsEnabled(context)
                ringerMode = SystemFeedback.ringerMode(context)
                soundMuted = SystemFeedback.keySoundsMuted(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val haptics = remember(revision) { typing.haptics }
    val hapticsOwn = remember(revision) { typing.hapticsOwn }
    val keyVibration = remember(revision) { typing.keyVibration }
    val keyVibrationPercent = remember(revision) { typing.keyVibrationPercent }
    val holdAndSlide = remember(revision) { typing.holdAndSlide }
    val keySound = remember(revision) { typing.keySound }
    val keyClickPercent = remember(revision) { typing.keyClickPercent }

    val vibrationOn = vibrationActive(haptics, hapticsOwn, phoneTouchFeedback)
    val strength = VibrationStrength.of(keyVibration, keyVibrationPercent)
    val keySoundOn = keySoundActive(keySound, phoneTouchSounds)
    val volume = KeySoundVolume.nearest(keyClickPercent)

    var choosingStrength by remember { mutableStateOf(false) }
    var choosingVolume by remember { mutableStateOf(false) }

    // 1. Vibration toggle
    Toggle(
        title = stringResource(R.string.vibration_title),
        note = stringResource(R.string.vibration_detail),
        on = vibrationOn,
    ) { on ->
        typing.setVibration(on)
        if (on) tap(context, haptics = true, tap = Tap.Press, strength = typing.vibrationPercent, own = true)
    }

    if (vibrationOn) {
        // 2. Strength choice (hidden when the vibrator has no amplitude control)
        if (hasAmplitudeControl) {
            Rule()
            Entry(
                title = stringResource(R.string.vibration_strength),
                value = stringResource(strength.label),
                action = { choosingStrength = true },
            )
        }
        // 3. Also on hold and slide toggle
        Rule()
        Toggle(
            title = stringResource(R.string.vibration_hold_slide),
            note = stringResource(R.string.vibration_hold_slide_detail),
            on = holdAndSlide,
        ) { on ->
            typing.setHoldAndSlide(on)
        }
    }

    // 4. Key sound toggle
    Rule()
    Toggle(
        title = stringResource(R.string.key_sound_title),
        note = stringResource(
            if (keySoundQuietNote(keySoundOn, ringerMode, soundMuted)) R.string.key_sound_muted_detail
            else R.string.key_sound_detail,
        ),
        on = keySoundOn,
    ) { on ->
        if (on) {
            typing.keySound = KeySound.On
            KeyClick.preview(context, typing.keyClickPercent)
        } else {
            typing.keySound = KeySound.Off
            KeyClick.release()
        }
    }

    // 5. Volume choice (only while Key sound is on)
    if (keySoundOn) {
        Rule()
        Entry(
            title = stringResource(R.string.key_sound_volume),
            value = stringResource(volume.label),
            action = { choosingVolume = true },
        )
    }

    if (choosingStrength) {
        ChoiceDialog(
            title = stringResource(R.string.vibration_strength),
            options = VibrationStrength.entries,
            selected = strength,
            label = { stringResource(it.label) },
            onSelect = { chosen ->
                typing.chooseVibrationStrength(chosen)
                tap(context, haptics = true, tap = Tap.Press, strength = chosen.percent, own = typing.hapticsOwn)
                choosingStrength = false
            },
            onDismiss = { choosingStrength = false },
        )
    }

    if (choosingVolume) {
        ChoiceDialog(
            title = stringResource(R.string.key_sound_volume),
            options = KeySoundVolume.entries,
            selected = volume,
            label = { stringResource(it.label) },
            onSelect = { chosen ->
                typing.chooseKeySoundVolume(chosen)
                KeyClick.preview(context, chosen.percent)
                choosingVolume = false
            },
            onDismiss = { choosingVolume = false },
        )
    }
}

@Composable
internal fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(colorResource(R.color.sheet))
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            Label(
                text = title,
                size = 18,
                weight = FontWeight.SemiBold,
                mod = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            options.forEachIndexed { index, option ->
                if (index != 0) Rule()
                Entry(
                    title = label(option),
                    value = if (option == selected) "✓" else "",
                    selected = option == selected,
                    action = { onSelect(option) },
                )
            }
        }
    }
}
