package com.oddbitlab.hox.speech

import android.content.Context
import com.oddbitlab.hox.R

/** Which speech model a dictation effectively runs on, as the Speech models page shows it. */
internal enum class SpeechModelKind { Custom, Parakeet, WhisperSmall, WhisperTiny }

/** The active speech model: [kind], with [customId] naming the imported model for [SpeechModelKind.Custom]. */
internal data class ActiveSpeechModel(val kind: SpeechModelKind, val customId: String? = null)

/** The model that runs dictation for the settings and download states given, in the same priority as decoding
 * (SpeechModel.decode): a selected custom model wins over everything; otherwise Faster English dictation's model
 * when it is switched on and its file is ready; otherwise Whisper small when downloaded, else the bundled Whisper
 * tiny, else Whisper small again as the standard model dictation falls back to and setup downloads. A faster
 * English choice whose file is not ready yet therefore still shows Whisper (small, or tiny) as active, exactly as
 * dictation falls back to it until the download finishes. */
internal fun activeSpeechModel(selectedCustomId: String?, fastEnglish: Boolean, englishReady: Boolean,
                               smallReady: Boolean, tinyBundled: Boolean): ActiveSpeechModel = when {
    selectedCustomId != null -> ActiveSpeechModel(SpeechModelKind.Custom, selectedCustomId)
    fastEnglish && englishReady -> ActiveSpeechModel(SpeechModelKind.Parakeet)
    smallReady -> ActiveSpeechModel(SpeechModelKind.WhisperSmall)
    tinyBundled -> ActiveSpeechModel(SpeechModelKind.WhisperTiny)
    else -> ActiveSpeechModel(SpeechModelKind.WhisperSmall)
}

/** Whether a dictation can run on this phone right now, from the files themselves rather than from UI answers:
 * the selected imported model whose file is here, Faster English's model when the switch is on and its file is
 * here, Whisper small downloaded, or the bundled Whisper tiny. Every dictation re-reads these, so a download that
 * finishes while the person is already in a text field is seen by the next dictation without any restart. Home,
 * setup, the model page and the keyboard's note all ask this before saying or looking ready. */
internal fun canDictateNow(customReady: Boolean, fastEnglish: Boolean, englishReady: Boolean,
                           smallReady: Boolean, tinyBundled: Boolean): Boolean =
    customReady || (fastEnglish && englishReady) || smallReady || tinyBundled

/** [canDictateNow] for this phone, read now. Everything that records asks it before opening the microphone. */
internal fun canDictateNow(context: Context): Boolean = canDictateNow(CustomModels.selected(context) != null,
    SpeechPreferences(context).fastEnglish, ModelStore.english.installed(context) != null,
    ModelStore.small.installed(context) != null, tinyBundled(context))

/** What says why nothing can dictate: Mox switched off names where to turn it on, never a download. */
internal fun noModelNote(context: Context): Int =
    if (SpeechPreferences(context).mox) R.string.keyboard_hint_no_model else R.string.keyboard_hint_mox_off

/** Whether this build carries the Whisper tiny asset (the slim build does not). */
internal fun tinyBundled(context: Context) =
    tinyBundledOverride ?: runCatching { context.assets.open("whisper-tiny.bin").close(); true }.getOrDefault(false)
/** For tests only: whether Whisper tiny counts as bundled. */
internal var tinyBundledOverride: Boolean? = null

/** The existing settings a Speech models choice is mapped onto: the custom selection and Labs › Faster English
 * dictation's switch. A custom model keeps the switch as it is (decoding prefers the custom model either way, so
 * turning it back off later restores the faster English dictation the person had); Parakeet turns it on; either
 * Whisper turns it off. No new routing: CustomModels.select and SpeechPreferences.fastEnglish decide everything. */
internal data class SpeechModelSettings(val selectedCustomId: String?, val fastEnglish: Boolean)

internal fun settingsForModelChoice(kind: SpeechModelKind, customId: String?, fastEnglish: Boolean) = when (kind) {
    SpeechModelKind.Custom -> SpeechModelSettings(customId, fastEnglish)
    SpeechModelKind.Parakeet -> SpeechModelSettings(null, true)
    SpeechModelKind.WhisperSmall, SpeechModelKind.WhisperTiny -> SpeechModelSettings(null, false)
}
