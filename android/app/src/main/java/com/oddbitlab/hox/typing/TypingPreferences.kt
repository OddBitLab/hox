package com.oddbitlab.hox.typing

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import com.oddbitlab.hox.keyboard.HeldDeleteWords
import com.oddbitlab.hox.keyboard.HoldDelay
import com.oddbitlab.hox.keyboard.ClipboardKeep
import com.oddbitlab.hox.keyboard.KeyClick
import com.oddbitlab.hox.keyboard.KeySound
import com.oddbitlab.hox.keyboard.KeySoundVolume
import com.oddbitlab.hox.keyboard.KeyVibration
import com.oddbitlab.hox.keyboard.VibrationStrength
import com.oddbitlab.hox.keyboard.KeyboardHeight
import com.oddbitlab.hox.keyboard.KeyColor
import com.oddbitlab.hox.keyboard.HoldSpace
import com.oddbitlab.hox.speech.Spoken

internal class TypingPreferences(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("typing", Context.MODE_PRIVATE))

    /** Hot keyboard paths read a handful of switches several times per key. Values share one process-wide cache for
     * each SharedPreferences object, so a write through any TypingPreferences instance invalidates what every instance
     * served; dynamic correction-rejection keys, and keys synchronous preference listeners react to, are never cached.
     * The version makes a read that raced an invalidation miss the cache rather than keep a stale value. */
    private class CachedValue(val value: Any?)
    private class SharedCache(prefs: SharedPreferences) {
        val lock = Any()
        val values = HashMap<String, CachedValue>()
        var version = 0
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null) clear() else {
                invalidate(key)
                if (key == SPACE_HOLD_CURSOR) invalidate(HOLD_SPACE)
            }
        }
        init { prefs.registerOnSharedPreferenceChangeListener(listener) }
        fun invalidate(key: String) {
            synchronized(lock) {
                version++
                values.remove(key)
            }
        }
        fun clear() {
            synchronized(lock) {
                version++
                values.clear()
            }
        }
    }
    private val shared = cacheFor(prefs)

    private fun invalidateCache(key: String) = shared.invalidate(key)
    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, read: () -> T): T {
        if (key in LISTENER_KEYS) return read()
        synchronized(shared.lock) { shared.values[key]?.let { return it.value as T } }
        val version = synchronized(shared.lock) { shared.version }
        val value = read()
        synchronized(shared.lock) {
            shared.values[key]?.let { return it.value as T }
            if (version == shared.version) shared.values[key] = CachedValue(value)
        }
        return value
    }
    private fun putCachedBoolean(key: String, value: Boolean) {
        invalidateCache(key)
        try { prefs.edit().putBoolean(key, value).apply() } finally { invalidateCache(key) }
    }
    private fun putCachedInt(key: String, value: Int) {
        invalidateCache(key)
        try { prefs.edit().putInt(key, value).apply() } finally { invalidateCache(key) }
    }
    private fun putCachedString(key: String, value: String?) {
        invalidateCache(key)
        try { prefs.edit().putString(key, value).apply() } finally { invalidateCache(key) }
    }
    var layout: Spoken?
        get() = cached("layout") { Spoken.matching(prefs.getString("layout", null)) }
        set(value) { putCachedString("layout", value?.layoutCode) }
    /** Settings › Keyboard › Second typing language: a second word list the keyboard switches to, word by word, when
     * what you write reads as that language (Hox). Null, off, by default; a language with no typing model is off. */
    /** The word list the keyboard last read a word with, kept so a new field (or a restarted keyboard) starts in it. */
    var lastTypingLanguage: String?
        get() = cached(LAST_TYPING_LANGUAGE) { prefs.getString(LAST_TYPING_LANGUAGE, null) }
        set(value) { putCachedString(LAST_TYPING_LANGUAGE, value) }
    var secondLanguage: Spoken?
        get() = cached(SECOND_LANGUAGE) { Spoken.matching(prefs.getString(SECOND_LANGUAGE, null))?.takeIf { it.hasModel && !it.labs } }
        set(value) { putCachedString(SECOND_LANGUAGE, value?.layoutCode) }
    /** Settings › Keyboard › Auto-capitalisation: shift comes on where the field asks for a capital. On by default. */
    var autoCapitalize: Boolean
        get() = cached("autoCapitalize") { prefs.getBoolean("autoCapitalize", true) }
        set(value) { putCachedBoolean("autoCapitalize", value) }
    var autocorrect: Boolean
        get() = cached("autocorrect") { prefs.getBoolean("autocorrect", true) }
        set(value) { putCachedBoolean("autocorrect", value) }
    var suggestSwearWords: Boolean
        get() = cached(SUGGEST_SWEAR_WORDS) { prefs.getBoolean(SUGGEST_SWEAR_WORDS, false) }
        set(value) { putCachedBoolean(SUGGEST_SWEAR_WORDS, value) }
    /** Fixed at today's default (on): the switch went away with the new settings layout, and a stored
     * value no longer changes what the decoder reads. The stored value is left alone. */
    var spatial: Boolean
        get() = true
        set(value) { putCachedBoolean("spatial", value) }
    /** Keyboard › Swipe typing: slide through a word's letters to type it. On by default, as on iPhone and Gboard. */
    var swipe: Boolean
        get() = cached("swipe") { prefs.getBoolean("swipe", true) }
        set(value) { putCachedBoolean("swipe", value) }
    var popups: Boolean
        get() = cached("popups") { prefs.getBoolean("popups", true) }
        set(value) { putCachedBoolean("popups", value) }
    var haptics: Boolean
        get() = cached("haptics") { prefs.getBoolean("haptics", true) }
        set(value) { putCachedBoolean("haptics", value) }
    /** True when the person explicitly turned vibration on in Hox (settings or keyboard menu), false when
     * turned off or unset (existing installs stay false, keeping today's phone-following behaviour). */
    var hapticsOwn: Boolean
        get() = cached(HAPTICS_OWN) { prefs.getBoolean(HAPTICS_OWN, false) }
        set(value) { putCachedBoolean(HAPTICS_OWN, value) }
    /** Shared setter for the Settings Vibration switch and the keyboard menu's haptics row. */
    fun setVibration(on: Boolean) {
        haptics = on
        hapticsOwn = on
    }
    /** Three-state key sound setting: FollowPhone (not set), On (Hox's own SoundPool), Off (silent). */
    var keySound: KeySound
        get() = cached(KEY_SOUND) { KeySound.of(prefs.getString(KEY_SOUND, null)) }
        set(value) { putCachedString(KEY_SOUND, value.key) }
    /** Choosing a volume while Key sound is unset ("not set") also makes the state "on". */
    fun chooseKeySoundVolume(volume: KeySoundVolume) {
        keyClickPercent = volume.percent
        if (keySound == KeySound.FollowPhone) keySound = KeySound.On
    }
    /** Choosing a vibration strength updates keyVibration and its saved percent. */
    fun chooseVibrationStrength(strength: VibrationStrength) {
        val percent = strength.percent
        if (percent == null) {
            keyVibration = false
        } else {
            keyVibrationPercent = percent
            keyVibration = true
        }
    }
    /** Combined hold-and-slide haptic toggle: on if either holdClick or slideTicks is on. */
    val holdAndSlide: Boolean get() = holdClick || slideTicks
    fun setHoldAndSlide(on: Boolean) {
        holdClick = on
        slideTicks = on
    }
    /** Labs › Keyboard › Symbols on letter keys: a held second or third row key offers its symbol first. */
    var letterSymbols: Boolean
        get() = cached("letterSymbols") { prefs.getBoolean("letterSymbols", defaultOn("letterSymbols")) }
        set(value) { putCachedBoolean("letterSymbols", value) }
    /** Labs › Keyboard › Number row: the digits above the letters. Off by default. */
    var numberRow: Boolean
        get() = cached(NUMBER_ROW) { prefs.getBoolean(NUMBER_ROW, false) }
        set(value) { putCachedBoolean(NUMBER_ROW, value) }
    /** Labs › Keyboard › Local currency: the phone's own currency on the ?123 page and d's held symbol
     * instead of $. Off by default. */
    /** Fixed at today's default (on, an everyday key): the switch went away with the new settings layout. */
    var localCurrency: Boolean
        get() = true
        set(value) { putCachedBoolean(LOCAL_CURRENCY, value) }
    /** Labs › Keyboard › Emoji suggestions: the word being typed's emoji in the strip, off by default. */
    var emojiSuggestions: Boolean
        get() = cached(EMOJI_SUGGESTIONS) { prefs.getBoolean(EMOJI_SUGGESTIONS, defaultOn(EMOJI_SUGGESTIONS)) }
        set(value) { putCachedBoolean(EMOJI_SUGGESTIONS, value) }
    /** Labs › Keyboard › Emoji search: a search bar atop the emoji panel, the keys typing into it. Off by default. */
    var emojiSearch: Boolean
        get() = cached(EMOJI_SEARCH) { prefs.getBoolean(EMOJI_SEARCH, defaultOn(EMOJI_SEARCH)) }
        set(value) { putCachedBoolean(EMOJI_SEARCH, value) }
    /** Labs › Keyboard › Emoji favourites: a row above the picker's grid with the emoji you pin, then the ones you use
     * most. Off by default. */
    var emojiFavourites: Boolean
        get() = cached(EMOJI_FAVOURITES) { prefs.getBoolean(EMOJI_FAVOURITES, false) }
        set(value) { putCachedBoolean(EMOJI_FAVOURITES, value) }
    /** Labs › Keyboard › Emoji favourites' pins, in the order they were pinned ([EmojiFavourites]); kept while the lab
     * is off, and only emoji, never what you wrote. */
    var pinnedEmoji: List<String>
        get() = prefs.getString(PINNED_EMOJI, null)?.split(",")?.filter { it.isNotEmpty() }.orEmpty()
        set(value) { prefs.edit().putString(PINNED_EMOJI, value.joinToString(",")).apply() }
    /** Labs › Keyboard › Keyboard tools: emoji, paste, settings and undo in the strip, off by default. */
    /** Fixed at today's default (on, an everyday key): the switch went away with the new settings layout.
     * The clipboard offers kept on the Clipboard page read the strip's tools place, so the tools stay. */
    var keyboardTools: Boolean
        get() = true
        set(value) { putCachedBoolean(KEYBOARD_TOOLS, value) }
    /** Labs › Keyboard › Keyboard tools between words: with Keyboard tools on, the tools take the strip's line after a
     * sentence ends, and a key at the strip's start swaps next words for them ([com.oddbitlab.hox.keyboard.KeyboardTools],
     * #3235). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var toolsBetweenWords: Boolean
        get() = false
        set(value) { putCachedBoolean(TOOLS_BETWEEN_WORDS, value) }
    /** Labs › Keyboard › Smart quotes: typographic ’ ‘ “ ” for the quote keys, suggestions and
     * dictation, off by default. */
    var smartQuotes: Boolean
        get() = cached(SMART_QUOTES) { prefs.getBoolean(SMART_QUOTES, false) }
        set(value) { putCachedBoolean(SMART_QUOTES, value) }
    /** Settings › More options › Fix earlier words: the word after a word can still fix it (English and French,
     * [TypingWord.lateCorrection]). On by default. */
    var lateCorrection: Boolean
        get() = cached(LATE_CORRECTION) { prefs.getBoolean(LATE_CORRECTION, true) }
        set(value) { putCachedBoolean(LATE_CORRECTION, value) }
    /** Labs › Keyboard › Delete swiped words letter by letter: delete right after a swipe removes one letter
     * instead of taking the word back, as iPhone Hox's experiment (#2323). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var swipeDeleteLetters: Boolean
        get() = false
        set(value) { putCachedBoolean(SWIPE_DELETE_LETTERS, value) }
    /** Labs › Keyboard › Delete words when held: a held Delete removes whole words, slowly at first and faster the
     * longer it is held ([com.oddbitlab.hox.keyboard.HeldDeleteWords]), as SwiftKey's does (#3007). Off by default. */
    var deleteWords: Boolean
        get() = cached(DELETE_WORDS) { prefs.getBoolean(DELETE_WORDS, defaultOn(DELETE_WORDS)) }
        set(value) { putCachedBoolean(DELETE_WORDS, value) }
    /** Labs › Keyboard › Delete words when held › Initial delay: the gap after the first word, in ms (#3032). Kept
     * while the lab is off. */
    var deleteWordsDelay: Int
        get() = cached(DELETE_WORDS_DELAY) { HeldDeleteWords.clampDelay(prefs.getInt(DELETE_WORDS_DELAY, HeldDeleteWords.FIRST_GAP)) }
        set(value) { putCachedInt(DELETE_WORDS_DELAY, HeldDeleteWords.clampDelay(value)) }
    /** Labs › Keyboard › Delete words when held › Acceleration: how much shorter each next gap is, in % (#3032). Kept
     * while the lab is off. */
    var deleteWordsSpeedup: Int
        get() = cached(DELETE_WORDS_SPEEDUP) { HeldDeleteWords.clampSpeedup(prefs.getInt(DELETE_WORDS_SPEEDUP, HeldDeleteWords.SPEEDUP)) }
        set(value) { putCachedInt(DELETE_WORDS_SPEEDUP, HeldDeleteWords.clampSpeedup(value)) }
    /** Labs › Keyboard › Hold space to move the cursor (#2963), read as [holdSpace]'s choice while none was made.
     * Hox made that trackpad an everyday default, so an unset switch still means Move the cursor here. */
    private val legacyHoldSpaceCursor: Boolean
        get() = cached(SPACE_HOLD_CURSOR) { prefs.getBoolean(SPACE_HOLD_CURSOR, defaultOn(SPACE_HOLD_CURSOR)) }
    /** Labs › Keyboard › Arabic layout: العربية's keys join Keyboard › Keyboard layout (Arabic types as tapped, with
     * no typing model, as Русский does). Off by default; the chosen layout is kept while it is off. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. A layout chosen
     * while it was on is not read any more ([layout] filters the labs layouts out), so it falls back to
     * Automatic instead of crashing. */
    var arabicLayout: Boolean
        get() = false
        set(value) { putCachedBoolean(ARABIC_LAYOUT, value) }
    /** Labs › Keyboard › SwiftKey words: the words imported from another keyboard's export used to join your own
     * words in suggestions. The import went away with the new settings layout — no screen reads the saved list,
     * and the storage cleanup removes the leftover file — so the switch stays fixed off and the stored value
     * is left alone. */
    var importedWords: Boolean
        get() = false
        set(value) { putCachedBoolean(USE_IMPORTED_WORDS, value) }
    /** Labs › Keyboard › Punctuation after autocorrect: a clause mark typed right after an autocorrection or a text
     * replacement on space takes the space it typed, as one does after a pick (#2813). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var marksTakeFixSpace: Boolean
        get() = false
        set(value) { putCachedBoolean(MARKS_TAKE_FIX_SPACE, value) }
    /** Labs › Keyboard › Space after punctuation: outside URL fields, a clause mark that takes a pick's space (or, with
     * Punctuation after autocorrect, a fix's) puts it back after itself ("here", ",", gives "here, "), and a space typed
     * straight after is swallowed as one after a pick is (#3000). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var marksKeepSpace: Boolean
        get() = false
        set(value) { putCachedBoolean(MARKS_KEEP_SPACE, value) }
    /** Labs › Keyboard › Click when a hold opens: with Haptics on, a held key plays a key press's click the moment its
     * symbols or accents open (#3006). Off by default. */
    var holdClick: Boolean
        get() = cached(HOLD_CLICK) { prefs.getBoolean(HOLD_CLICK, false) }
        set(value) { putCachedBoolean(HOLD_CLICK, value) }
    /** Labs › Keyboard › Tick while sliding: with Haptics on, a space bar slide (or the Hold space trackpad) ticks for
     * each character the cursor moves, and a Delete slide for each word its selection gains or loses (#3453). Off by default. */
    var slideTicks: Boolean
        get() = cached(SLIDE_TICKS) { prefs.getBoolean(SLIDE_TICKS, false) }
        set(value) { putCachedBoolean(SLIDE_TICKS, value) }
    /** Labs › Keyboard › Closing quotes take the space: a " or ” typed while a quote is open in the paragraph takes
     * the space before it, however it got there (#3001). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var closingQuoteTakesSpace: Boolean
        get() = false
        set(value) { putCachedBoolean(CLOSING_QUOTE_TAKES_SPACE, value) }
    /** Labs › Keyboard › SwiftKey layout: Microsoft SwiftKey's held letter symbols, bottom row (emoji before the
     * comma), one-row held period with flicks, a held comma that dictates, and its 123 and {&= pages (#3021). Off by
     * default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var swiftKeyLayout: Boolean
        get() = false
        set(value) { putCachedBoolean(SWIFTKEY_LAYOUT, value) }
    /** Labs › Keyboard › Compact German layout: German QWERTZ without the ü, ö and ä keys, which a, o and u hold
     * first instead (#3039). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var compactGerman: Boolean
        get() = false
        set(value) { putCachedBoolean(COMPACT_GERMAN, value) }
    /** Labs › Keyboard › Hungarian QWERTY layout: Magyar's letters on QWERTY (iPhone Hox's "QWERTY – Magyar") instead of
     * the standard Hungarian QWERTZ, with the same held accents. Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var hungarianQwerty: Boolean
        get() = false
        set(value) { putCachedBoolean(HUNGARIAN_QWERTY, value) }
    /** Labs › Keyboard › Learn new words: a spelling no dictionary knows that you keep as typed (its chip tapped over a
     * correction, or the correction undone) joins Android's personal dictionary ([LearnedWords], #3020). Off by default. */
    /** The switch went away with the new settings layout, but a person's stored off is honoured: the getter reads the
     * stored value, and defaults to on, today's default, when none was saved. */
    var learnWords: Boolean
        get() = cached(LEARN_WORDS) { prefs.getBoolean(LEARN_WORDS, true) }
        set(value) { putCachedBoolean(LEARN_WORDS, value) }
    /** Labs › Keyboard › Adaptive touch: the decoder reads taps with your own key centres once it has learned them
     * ([AdaptiveTouch], kept by [AdaptiveTouchStore]). Off by default. */
    /** Fixed at today's default (on, an everyday key): the switch and its status rows went away with the
     * new settings layout. What was learned stays until Forget everything learned clears it. */
    var adaptiveTouch: Boolean
        get() = true
        set(value) { putCachedBoolean(ADAPTIVE_TOUCH, value) }
    /** Labs › Keyboard › Looser fast taps: a tap that comes quickly after the last key is read with a wider spread
     * ([FastTaps], #3232). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var fastTaps: Boolean
        get() = false
        set(value) { putCachedBoolean(FAST_TAPS, value) }
    /** How much wider Looser fast taps reads the fastest taps, as it tuned itself on this phone (0…0.8). */
    var fastTapsGain: Double
        get() = prefs.getFloat(FAST_TAPS_GAIN, FastTaps.START_GAIN.toFloat()).toDouble()
        set(value) { prefs.edit().putFloat(FAST_TAPS_GAIN, value.toFloat()).apply() }
    /** Forgets what Looser fast taps tuned: the gain starts again at [FastTaps.START_GAIN], and nothing is kept. */
    fun forgetFastTapsGain() { prefs.edit().remove(FAST_TAPS_GAIN).apply() }
    /** Forgets every refused correction: the hashed word pairs [blocked] counts, so a correction refused
     * twice can be offered again. Forget everything learned calls this with the other stores' clears. */
    fun forgetRefusedCorrections() {
        val editor = prefs.edit()
        var any = false
        for (key in prefs.all.keys) {
            if (PAIR_KEY.matches(key)) { editor.remove(key); any = true }
        }
        if (any) editor.apply()
        synchronized(pairCache) { pairCache.clear() }
    }
    /** Labs › Keyboard › Letters over the space bar as spaces: several taps on the bottom row's lower half over the space
     * bar in one word, and one ending it, read as the spaces the thumb missed ([SpatialDecoder.decide], #3233). Off by
     * default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var letterSpaces: Boolean
        get() = false
        set(value) { putCachedBoolean(LETTER_SPACES, value) }
    /** Labs › Keyboard › Whole word one key off: a spelling no dictionary knows is also read with all its taps moved by
     * one key ([ShiftedHand], #3378). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var shiftedWords: Boolean
        get() = false
        set(value) { putCachedBoolean(SHIFTED_WORDS, value) }
    /** Labs › Keyboard › Clipboard history: the last texts copied, kept on this phone and offered in the Hox menu
     * ([com.oddbitlab.hox.keyboard.ClipboardHistory]). Off by default; off, the clipboard is never read for it. */
    var clipboardHistory: Boolean
        get() = cached(CLIPBOARD_HISTORY) { prefs.getBoolean(CLIPBOARD_HISTORY, defaultOn(CLIPBOARD_HISTORY)) }
        set(value) { putCachedBoolean(CLIPBOARD_HISTORY, value) }
    /** Settings › Clipboard › Keep copied items: how long an unpinned copy stays in the history
     * ([com.oddbitlab.hox.keyboard.ClipboardHistory]); pinned items stay until unpinned or deleted. One hour until
     * another choice is made — nothing stored or an unknown number means one hour, so people who update keep
     * today's behaviour. */
    var clipboardKeep: ClipboardKeep
        get() = cached(CLIPBOARD_KEEP_MINUTES) {
            ClipboardKeep.of(prefs.getInt(CLIPBOARD_KEEP_MINUTES, ClipboardKeep.OneHour.minutes))
        }
        set(value) { putCachedInt(CLIPBOARD_KEEP_MINUTES, value.minutes) }
    /** Settings › Keyboard › Offer what I just copied: with Clipboard history and Keyboard tools on, the item copied in the
     * last 3 minutes stays offered as a chip in the tools' place ([com.oddbitlab.hox.keyboard.JustCopied], #3188). */
    var offerCopied: Boolean
        get() = cached(OFFER_COPIED) { prefs.getBoolean(OFFER_COPIED, defaultOn(OFFER_COPIED)) }
        set(value) { putCachedBoolean(OFFER_COPIED, value) }
    /** Settings › Keyboard › Offer my last screenshot: with the photo permission granted and a field that accepts images,
     * a screenshot less than 3 minutes old shows once as a thumbnail chip. The IME never asks for the permission. */
    var offerScreenshot: Boolean
        get() = cached(OFFER_SCREENSHOT) { prefs.getBoolean(OFFER_SCREENSHOT, defaultOn(OFFER_SCREENSHOT)) }
        set(value) { putCachedBoolean(OFFER_SCREENSHOT, value) }
    /** Settings › Clipboard › Show clipboard in password fields: off by default. On, the clipboard panel and
     * copied-text paste offers are allowed in password fields too; storing rules still never save sensitive
     * clips or copies made while Hox is shown in a field that asked for privacy. */
    var clipboardInPasswords: Boolean
        get() = cached(CLIPBOARD_IN_PASSWORDS) { prefs.getBoolean(CLIPBOARD_IN_PASSWORDS, defaultOn(CLIPBOARD_IN_PASSWORDS)) }
        set(value) { putCachedBoolean(CLIPBOARD_IN_PASSWORDS, value) }
    /** Labs › Keyboard › Password manager suggestions: Android's inline autofill suggestions in the
     * strip, off by default. Hox shows the service's own chips and never reads them. */
    var passwordManagerSuggestions: Boolean
        get() = cached(PASSWORD_MANAGER_SUGGESTIONS) { prefs.getBoolean(PASSWORD_MANAGER_SUGGESTIONS, defaultOn(PASSWORD_MANAGER_SUGGESTIONS)) }
        set(value) { putCachedBoolean(PASSWORD_MANAGER_SUGGESTIONS, value) }
    /** Labs › Keyboard › Hox key on the left: the strip's Hox key, ✕ and the recording bar at its left end instead
     * of its right, for the other hand (#2800). Off by default. */
    var hexKeyLeft: Boolean
        get() = cached(HEX_KEY_LEFT) { prefs.getBoolean(HEX_KEY_LEFT, false) }
        set(value) { putCachedBoolean(HEX_KEY_LEFT, value) }
    /** Labs › Keyboard › Hold space: what a still hold of the space bar does ([HoldSpace]). Its slide to move the
     * cursor, and a press that types its space, are unchanged. Change language until another is chosen, which is the
     * lab off; the older Hold space to move the cursor switch (on: Move the cursor) stands while none was. */
    var holdSpace: HoldSpace
        get() = cached(HOLD_SPACE) { HoldSpace.of(prefs.getString(HOLD_SPACE, null), legacyHoldSpaceCursor) }
        set(value) { putCachedString(HOLD_SPACE, value.key) }
    /** Labs › Keyboard › Volume in the Hox menu: a Volume row that opens Android's own volume panel (#2868).
     * Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var volumeInMenu: Boolean
        get() = false
        set(value) { putCachedBoolean(VOLUME_IN_MENU, value) }
    /** Labs › Keyboard › Recent languages first: the Hox menu's Language page lists the languages last picked there
     * first, after Automatic (#3603). Off by default. */
    /** Fixed at today's default (off): the switch went away with the new settings layout. */
    var recentLanguagesFirst: Boolean
        get() = false
        set(value) { putCachedBoolean(RECENT_LANGUAGES_FIRST, value) }
    /** Saved key sound volume ([KeyClick.MIN]–[KeyClick.MAX]%). Kept reading the old keyClickPercent key. */
    var keyClickPercent: Int
        get() = cached(KEY_CLICK_PERCENT) { KeyClick.clamp(prefs.getInt(KEY_CLICK_PERCENT, KeyClick.DEFAULT)) }
        set(value) { putCachedInt(KEY_CLICK_PERCENT, KeyClick.clamp(value)) }
    /** Labs › Keyboard › Keypress vibration strength: typing taps at [keyVibrationPercent] of the vibrator's range
     * instead of its default tap, on phones with amplitude control (#3319). Off by default. */
    var keyVibration: Boolean
        get() = cached(KEY_VIBRATION) { prefs.getBoolean(KEY_VIBRATION, false) }
        set(value) { putCachedBoolean(KEY_VIBRATION, value) }
    /** Labs › Keyboard › Keypress vibration strength's slider, [KeyVibration.MIN]–[KeyVibration.MAX]%; kept while
     * the lab is off. */
    var keyVibrationPercent: Int
        get() = cached(KEY_VIBRATION_PERCENT) { KeyVibration.clamp(prefs.getInt(KEY_VIBRATION_PERCENT, KeyVibration.DEFAULT)) }
        set(value) { putCachedInt(KEY_VIBRATION_PERCENT, KeyVibration.clamp(value)) }
    /** The percent typing taps play at, or null for the usual tap (the lab off). */
    val vibrationPercent: Int? get() = if (keyVibration) keyVibrationPercent else null
    /** Labs › Keyboard › Voice-only mode: a "voice" subtype other keyboards switch to for dictation
     * alone, off by default. */
    var voiceOnly: Boolean
        get() = cached(VOICE_ONLY) { prefs.getBoolean(VOICE_ONLY, false) }
        set(value) { putCachedBoolean(VOICE_ONLY, value) }
    /** Labs › Keyboard › Voice bar from the Hox menu: the Hox menu's Voice only collapses the keys into a dictation
     * bar in the same field, and its Show keyboard brings them back (#2869). Off by default. */
    var voiceBarFromMenu: Boolean
        get() = cached(VOICE_BAR_FROM_MENU) { prefs.getBoolean(VOICE_BAR_FROM_MENU, false) }
        set(value) { putCachedBoolean(VOICE_BAR_FROM_MENU, value) }
    /** Labs › Keyboard › Open as the voice bar: with Voice bar from the Hox menu on, each showing of the keyboard starts
     * as the dictation bar, and Show keyboard brings the keys back until it closes (#3578). Off by default. */
    var voiceBarFirst: Boolean
        get() = cached(VOICE_BAR_FIRST) { prefs.getBoolean(VOICE_BAR_FIRST, false) }
        set(value) { putCachedBoolean(VOICE_BAR_FIRST, value) }
    /** Settings › Keyboard › Height: Normal until another step is chosen. */
    var height: KeyboardHeight
        get() = cached(HEIGHT) { KeyboardHeight.of(prefs.getString(HEIGHT, null)) }
        set(value) { putCachedString(HEIGHT, value.key) }
    /** Labs › Keyboard › Hold delay: Default (today's timing) until another step is chosen. */
    var holdDelay: HoldDelay
        get() = cached(HOLD_DELAY) { HoldDelay.of(prefs.getString(HOLD_DELAY, null)) }
        set(value) { putCachedString(HOLD_DELAY, value.key) }
    /** Labs › Keyboard › Key colors: the keys in [keyColor]'s colours, off by default. */
    /** Fixed at today's default (off): key colours went away with the new settings layout, so the keys
     * are always drawn in Automatic's colours ([drawnKeyColor]). */
    var keyColors: Boolean
        get() = false
        set(value) { putCachedBoolean(KEY_COLORS, value) }
    /** Labs › Keyboard › Key colors › Color: Automatic until a theme is chosen; kept while the lab is off. */
    var keyColor: KeyColor
        get() = cached(KEY_COLOR) { KeyColor.of(prefs.getString(KEY_COLOR, null)) }
        set(value) { putCachedString(KEY_COLOR, value.key) }
    /** The colours the keys are drawn in: [keyColor] while the lab is on, else Automatic. */
    val drawnKeyColor get() = if (keyColors) keyColor else KeyColor.Automatic
    /** Labs › Keyboard › Hardware keyboard: with a Bluetooth or USB keyboard attached, Hox keeps a strip with the mic
     * and the suggestions instead of letting Android hide the whole input view, and reads the physical keys' typing
     * through its own autocorrect ([com.oddbitlab.hox.keyboard.HardwareKeyboard]). Off by default; off, no physical key is
     * read and the input view is Android's to hide. */
    var hardwareKeyboard: Boolean
        get() = cached(HARDWARE_KEYBOARD) { prefs.getBoolean(HARDWARE_KEYBOARD, false) }
        set(value) { putCachedBoolean(HARDWARE_KEYBOARD, value) }
    /** Labs › Keyboard › Test keyboard on Home: the practice field moves from Keyboard to Home (#2801). Off by default. */
    /** Fixed at today's default (off): the test field went away from Home and the Keyboard page alike. */
    var testKeyboardOnHome: Boolean
        get() = false
        set(value) { putCachedBoolean(TEST_KEYBOARD_ON_HOME, value) }

    // Remember only explicit rejection of this exact pair in this language; never save typed text.
    private val pairCache = object : LinkedHashMap<Triple<String, String, String>, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Triple<String, String, String>, String>?) = size > 64
    }
    private fun pair(language: String, original: String, replacement: String): String {
        val triple = Triple(language, original, replacement)
        synchronized(pairCache) { pairCache[triple]?.let { return it } }
        // A smart apostrophe counts as the straight one it replaces, so rejecting a fix twice still
        // blocks it when the keyboard inserts the fix's curly spelling.
        val bytes = (language + "\u0000" + original.lowercase(Locale.ROOT).replace('\u2019', '\'') + "\u0000" +
            replacement.lowercase(Locale.ROOT).replace('\u2019', '\'')).toByteArray()
        val digest = sha256.get()
        digest.reset()
        return base64.encodeToString(digest.digest(bytes)).also {
            synchronized(pairCache) { pairCache[triple] = it }
        }
    }
    fun blocked(language: String, original: String, replacement: String) =
        prefs.getInt(pair(language, original, replacement), 0) >= 2
    fun undo(language: String, original: String, replacement: String) {
        val key = pair(language, original, replacement)
        prefs.edit().putInt(key, (prefs.getInt(key, 0) + 1).coerceAtMost(2)).apply()
    }
    companion object {
        /** A refused-correction key: the base64 of one SHA-256, 44 characters with its padding. No
         * preference key of this file has that shape, so the match removes only pair keys. */
        private val PAIR_KEY = Regex("[A-Za-z0-9+/]{43}=")
        private val sha256 = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
        private val base64 = Base64.getEncoder()
        private val sharedCaches = HashMap<SharedPreferences, SharedCache>()
        private val sharedCachesLock = Any()
        private val LISTENER_KEYS = setOf(SUGGEST_SWEAR_WORDS, KEY_COLORS, KEY_COLOR, NUMBER_ROW, SWIFTKEY_LAYOUT,
            COMPACT_GERMAN, HUNGARIAN_QWERTY, ARABIC_LAYOUT, SECOND_LANGUAGE, LOCAL_CURRENCY, EMOJI_SUGGESTIONS,
            KEYBOARD_TOOLS, TOOLS_BETWEEN_WORDS, VOICE_ONLY, VOICE_BAR_FROM_MENU, VOICE_BAR_FIRST,
            PASSWORD_MANAGER_SUGGESTIONS, HEIGHT, ADAPTIVE_TOUCH, FAST_TAPS, FAST_TAPS_GAIN, LETTER_SPACES,
            SHIFTED_WORDS, LATE_CORRECTION, HEX_KEY_LEFT, USE_IMPORTED_WORDS, CLIPBOARD_HISTORY, OFFER_SCREENSHOT,
            OFFER_COPIED, CLIPBOARD_IN_PASSWORDS)
        private fun cacheFor(prefs: SharedPreferences): SharedCache = synchronized(sharedCachesLock) {
            sharedCaches[prefs] ?: SharedCache(prefs).also { sharedCaches[prefs] = it }
        }
        /** Everyday keyboard features Hox turns on when their preference is unset (tools, clipboard, emoji, held
         * delete, space trackpad, learning, password suggestions, symbols, local currency): they start on and live
         * in Settings › Keyboard, and a value the person set still wins. */
        val EVERYDAY_ON_KEYS = setOf("letterSymbols", LOCAL_CURRENCY, EMOJI_SUGGESTIONS, EMOJI_SEARCH, KEYBOARD_TOOLS,
            DELETE_WORDS, SPACE_HOLD_CURSOR, LEARN_WORDS, ADAPTIVE_TOUCH, CLIPBOARD_HISTORY, OFFER_COPIED,
            OFFER_SCREENSHOT, PASSWORD_MANAGER_SUGGESTIONS)
        fun defaultOn(key: String) = key in EVERYDAY_ON_KEYS
        const val SUGGEST_SWEAR_WORDS = "suggestSwearWords"
        const val NUMBER_ROW = "numberRow"
        const val LOCAL_CURRENCY = "localCurrency"
        const val EMOJI_SUGGESTIONS = "emojiSuggestions"
        const val EMOJI_SEARCH = "emojiSearch"
        const val EMOJI_FAVOURITES = "emojiFavourites"
        const val PINNED_EMOJI = "pinnedEmoji"
        const val KEYBOARD_TOOLS = "keyboardTools"
        const val TOOLS_BETWEEN_WORDS = "toolsBetweenWords"
        const val SMART_QUOTES = "smartQuotes"
        const val LATE_CORRECTION = "lateCorrection"
        const val SWIPE_DELETE_LETTERS = "swipeDeleteLetters"
        const val DELETE_WORDS = "deleteWords"
        const val DELETE_WORDS_DELAY = "deleteWordsDelay"
        const val DELETE_WORDS_SPEEDUP = "deleteWordsSpeedup"
        const val SPACE_HOLD_CURSOR = "spaceHoldCursor"
        const val MARKS_TAKE_FIX_SPACE = "marksTakeFixSpace"
        const val MARKS_KEEP_SPACE = "marksKeepSpace"
        const val HOLD_CLICK = "holdClick"
        const val SLIDE_TICKS = "slideTicks"
        const val CLOSING_QUOTE_TAKES_SPACE = "closingQuoteTakesSpace"
        const val SWIFTKEY_LAYOUT = "swiftKeyLayout"
        const val COMPACT_GERMAN = "compactGerman"
        const val HUNGARIAN_QWERTY = "hungarianQwerty"
        const val ARABIC_LAYOUT = "arabicLayout"
        const val LEARN_WORDS = "learnWords"
        const val ADAPTIVE_TOUCH = "adaptiveTouch"
        const val FAST_TAPS = "fastTaps"
        const val FAST_TAPS_GAIN = "fastTapsGain"
        const val LETTER_SPACES = "letterSpaces"
        const val SHIFTED_WORDS = "shiftedWords"
        const val USE_IMPORTED_WORDS = "importedWords"
        const val PASSWORD_MANAGER_SUGGESTIONS = "passwordManagerSuggestions"
        const val CLIPBOARD_HISTORY = "clipboardHistory"
        const val CLIPBOARD_KEEP_MINUTES = "clipboardKeepMinutes"
        const val OFFER_COPIED = "offerCopied"
        const val OFFER_SCREENSHOT = "offerScreenshot"
        const val CLIPBOARD_IN_PASSWORDS = "clipboardInPasswords"
        const val VOICE_ONLY = "voiceOnly"
        const val VOICE_BAR_FROM_MENU = "voiceBarFromMenu"
        const val VOICE_BAR_FIRST = "voiceBarFirst"
        const val HEIGHT = "keyboardHeight"
        const val HOLD_DELAY = "holdDelay"
        const val HEX_KEY_LEFT = "hexKeyLeft"
        const val HOLD_SPACE = "holdSpace"
        const val SECOND_LANGUAGE = "secondLanguage"
        const val LAST_TYPING_LANGUAGE = "lastTypingLanguage"
        const val VOLUME_IN_MENU = "volumeInMenu"
        const val RECENT_LANGUAGES_FIRST = "recentLanguagesFirst"
        const val HAPTICS_OWN = "hapticsOwn"
        const val KEY_SOUND = "keySound"
        const val KEY_CLICK_PERCENT = "keyClickPercent"
        const val KEY_VIBRATION = "keyVibration"
        const val KEY_VIBRATION_PERCENT = "keyVibrationPercent"
        const val KEY_COLORS = "keyColors"
        const val KEY_COLOR = "keyColor"
        const val HARDWARE_KEYBOARD = "hardwareKeyboard"
        const val TEST_KEYBOARD_ON_HOME = "testKeyboardOnHome"
    }
}
