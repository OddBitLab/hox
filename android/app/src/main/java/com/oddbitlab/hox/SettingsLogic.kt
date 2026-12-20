package com.oddbitlab.hox

import android.content.Context
import com.oddbitlab.hox.speech.DictationFixStore
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.typing.AdaptiveTouchStore
import com.oddbitlab.hox.typing.TypingPreferences

/** The new settings layout's joined choices, as pure functions so every combination is testable without
 * a screen. Each maps today's saved switches onto one row, exactly as those switches work today. */

/** Small voice bar: one choice over today's three switches (voiceOnly, voiceBarFromMenu, voiceBarFirst). */
internal enum class VoiceBarChoice { Off, FromMenu, AlwaysOpen, SeparateKeyboard }

/** The saved combination as one choice: the strongest one that works. Voice-only mode is a separate
 * subtype, so it wins over the menu bar; Open as the voice bar needs Voice bar from the Hox menu (today's
 * VoiceOnly.opensCollapsed reads both), so first alone shows as Off. */
internal fun voiceBarChoice(voiceOnly: Boolean, fromMenu: Boolean, first: Boolean): VoiceBarChoice = when {
    voiceOnly -> VoiceBarChoice.SeparateKeyboard
    fromMenu && first -> VoiceBarChoice.AlwaysOpen
    fromMenu -> VoiceBarChoice.FromMenu
    else -> VoiceBarChoice.Off
}

/** What choosing [choice] writes to the three switches: voiceOnly, voiceBarFromMenu, voiceBarFirst. Each
 * choice is one complete combination, so picking a different one never leaves a half-remembered mix. */
internal fun voiceBarFlags(choice: VoiceBarChoice): Triple<Boolean, Boolean, Boolean> = when (choice) {
    VoiceBarChoice.Off -> Triple(false, false, false)
    VoiceBarChoice.FromMenu -> Triple(false, true, false)
    VoiceBarChoice.AlwaysOpen -> Triple(false, true, true)
    VoiceBarChoice.SeparateKeyboard -> Triple(true, false, false)
}

/** What tapping a Small voice bar row does: whether it rewrites the three switches, and whether it re-applies
 * the voice subtype. Re-tapping the shown choice rewrites nothing — a combination an older version saved
 * keeps its hidden switches — but still re-applies the subtype when the choice is the voice keyboard, which
 * Android's own subtype settings may have unticked. A different choice writes its complete combination and
 * re-applies the subtype when its on/off state changes. */
internal data class VoiceBarTap(val writeFlags: Boolean, val applySubtype: Boolean)

internal fun voiceBarTap(choice: VoiceBarChoice, shown: VoiceBarChoice, voiceOnly: Boolean): VoiceBarTap {
    val only = voiceBarFlags(choice).first
    return if (choice == shown) VoiceBarTap(writeFlags = false, applySubtype = only)
    else VoiceBarTap(writeFlags = true, applySubtype = only != voiceOnly)
}

/** Emoji extras: one toggle for suggestions, search and favourites. On while any of the three is on. */
internal fun emojiExtrasOn(suggestions: Boolean, search: Boolean, favourites: Boolean) =
    suggestions || search || favourites

/** Let other apps dictate with Hox: one toggle for the speech recognizer and speech requests. On while
 * either is on. */
internal fun letOtherAppsDictateOn(recognizer: Boolean, requests: Boolean) = recognizer || requests

/** The Language page's list while Mox is the active model: Automatic plus the languages Mox writes, in
 * the usual order. A language saved from before, which Mox cannot write, stays listed (marked by the
 * caller) so the choice on the phone never vanishes from its own page. [moxCodes] empty means Mox's
 * languages could not be read: the full list stays, as with any other model. */
internal fun moxLanguageChoices(moxCodes: List<String>, saved: DictationLanguage?): List<DictationLanguage?> {
    if (moxCodes.isEmpty()) return listOf(null) + DictationLanguage.entries
    val writes = moxCodes.mapNotNull { DictationLanguage.matching(it) }.toSet()
    val listed = DictationLanguage.entries.filter { it in writes }
    val extra = saved?.takeIf { it !in writes }?.let { listOf(it) }.orEmpty()
    return listOf(null) + listed + extra
}

/** Forget everything learned, the My words page's confirm row: every store, in one place so the page and
 * the test cannot drift apart. Learned fixes, refused corrections, adaptive touch, the fast-taps gain. */
internal fun forgetEverythingLearned(context: Context, typing: TypingPreferences, fixes: DictationFixStore) {
    fixes.clear()
    typing.forgetRefusedCorrections()
    AdaptiveTouchStore.clear(context)
    typing.forgetFastTapsGain()
}
