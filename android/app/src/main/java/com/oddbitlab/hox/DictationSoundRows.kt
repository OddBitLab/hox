package com.oddbitlab.hox

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.oddbitlab.hox.speech.DictationSounds
import com.oddbitlab.hox.speech.SoundSet

/** A sound set's name, desktop Hox's English names. */
internal val SoundSet.label get() = when (this) {
    SoundSet.Classic -> R.string.sound_set_classic
    SoundSet.Signature -> R.string.sound_set_signature
    SoundSet.Click -> R.string.sound_set_click
    SoundSet.Soft -> R.string.sound_set_soft
    SoundSet.Wood -> R.string.sound_set_wood
    SoundSet.Analog -> R.string.sound_set_analog
    SoundSet.Thock -> R.string.sound_set_thock
}

/** What a set sounds like, as desktop Hox's sound picker says. */
internal val SoundSet.character get() = when (this) {
    SoundSet.Classic -> R.string.sound_set_classic_detail
    SoundSet.Signature -> R.string.sound_set_signature_detail
    SoundSet.Click -> R.string.sound_set_click_detail
    SoundSet.Soft -> R.string.sound_set_soft_detail
    SoundSet.Wood -> R.string.sound_set_wood_detail
    SoundSet.Analog -> R.string.sound_set_analog_detail
    SoundSet.Thock -> R.string.sound_set_thock_detail
}
