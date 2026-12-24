package com.oddbitlab.hox.keyboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ClipDescription
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.provider.UserDictionary
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.inputmethodservice.InputMethodService
import android.util.Size
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodSubtype
import android.widget.ImageView
import android.widget.Toast
import android.widget.inline.InlinePresentationSpec
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.core.view.inputmethod.InputContentInfoCompat
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.common.ImageViewStyle
import androidx.autofill.inline.common.TextViewStyle
import androidx.autofill.inline.common.ViewStyle
import androidx.autofill.inline.v1.InlineSuggestionUi
import kotlin.math.roundToInt
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.FirstUseWarmUp
import com.oddbitlab.hox.MainActivity
import com.oddbitlab.hox.R
import com.oddbitlab.hox.diagnostics.Diagnostics
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel
import com.oddbitlab.hox.speech.LOW_MEMORY_NOTE
import com.oddbitlab.hox.speech.OLD_PROCESSOR_NOTE
import com.oddbitlab.hox.speech.MIC_MUTED_NOTE
import com.oddbitlab.hox.speech.DICTATION_BUSY_NOTE
import com.oddbitlab.hox.speech.LocalSpeech
import com.oddbitlab.hox.speech.DictationFixStore
import com.oddbitlab.hox.speech.DictationPlace
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.Held
import com.oddbitlab.hox.speech.Signature
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.isMicRecording
import com.oddbitlab.hox.speech.SpeechOptions
import com.oddbitlab.hox.speech.Style
import com.oddbitlab.hox.speech.VoiceCommands
import com.oddbitlab.hox.speech.DictationSounds
import com.oddbitlab.hox.speech.SpeechModel
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechWordFrequencies
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.canDictateNow
import com.oddbitlab.hox.speech.noModelNote
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.keepAwake
import com.oddbitlab.hox.speech.swipeUnreadableIn
import com.oddbitlab.hox.speech.typingLayout
import com.oddbitlab.hox.typing.AdaptiveTouchStore
import com.oddbitlab.hox.typing.FastTaps
import com.oddbitlab.hox.typing.PersonalDictionary
import com.oddbitlab.hox.typing.PersonalWords
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.SwipeNet
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.updates.Updates

/** The input method: the editor's lifecycle, the views and dictation. Typing lives in [KeyboardEngine]. */
/** Dictation's notes arrive from MicCapture as English sentences: the ones a person sees, in the phone's
 * language (one not listed here shows as it is). */
internal fun Context.speechNote(note: String?) = when (note) {
    "Allow the microphone in Hox" -> getString(R.string.keyboard_hint_microphone)
    "Microphone unavailable. Try again." -> getString(R.string.keyboard_note_microphone)
    "Couldn’t transcribe. Try again." -> getString(R.string.keyboard_note_transcribe)
    "No speech heard" -> getString(R.string.keyboard_note_no_speech)
    MIC_MUTED_NOTE -> getString(R.string.keyboard_note_mic_muted)
    "Speech model unavailable" -> getString(R.string.keyboard_note_model)
    DICTATION_BUSY_NOTE -> getString(R.string.keyboard_note_dictation_busy)
    com.oddbitlab.hox.speech.RECORDING_LIMIT_NOTE -> getString(R.string.keyboard_note_minute)
    LOW_MEMORY_NOTE -> getString(R.string.keyboard_note_low_memory)
    OLD_PROCESSOR_NOTE -> getString(R.string.custom_model_old_processor)
    else -> note
}

/** The strip's idle line: the first thing that blocks dictation, in the order a person meets it. With no model that
 * can run on the phone, the note says so and names the next action instead of inviting a dictation that fails. */
internal fun keyboardIdleHint(secure: Boolean, micGranted: Boolean, canDictate: Boolean, compactShown: Boolean,
                              moxOff: Boolean = false): Int = when {
    secure -> R.string.keyboard_hint_password
    !micGranted -> R.string.keyboard_hint_microphone
    !canDictate -> if (moxOff) R.string.keyboard_hint_mox_off else R.string.keyboard_hint_no_model
    compactShown -> R.string.keyboard_hint_hardware
    else -> R.string.keyboard_hint_hold
}

/** [HardwareKeyboard.strip] with the lab checked first, so the system setting is not read while it is off. */
internal fun hardwareStripFor(lab: Boolean, keyboard: Int, hardKeyboardHidden: Int,
                              showImeWithHardKeyboard: () -> Boolean): Boolean =
    lab && HardwareKeyboard.strip(true, keyboard, hardKeyboardHidden, showImeWithHardKeyboard())

class HexKeyboard : InputMethodService() {
    private var view: KeyboardView? = null
    /** Labs › Keyboard › Voice-only mode's bar, in place of the keyboard while the voice subtype is current. */
    private var bar: VoiceBarView? = null
    /** The subtype the system last announced; a fresh bind may announce none, so [subtypeMode] asks the manager. */
    private var currentSubtype: InputMethodSubtype? = null
    /** The bar asked to go back for this dictation: its note won't ask again, and only ✕ forces a retry. */
    private var left = false
    /** Posted after a failed dictation's note, so the note is read before the keyboard comes back. */
    private val pendingLeave = Runnable { leaveVoiceOnly() }
    /** The current subtype's mode, "voice" for Labs › Keyboard › Voice-only mode's subtype. */
    private fun subtypeMode(): String? {
        val manager = getSystemService(InputMethodManager::class.java).currentInputMethodSubtype
        if (manager != null) currentSubtype = manager
        return (manager ?: currentSubtype)?.mode
    }
    /** The bar's mode, asked only while the lab is on: with it off the system query never runs. */
    private fun voiceOnly(subtype: InputMethodSubtype? = null) =
        feedback.voiceOnly && VoiceOnly.shows(true, subtype?.mode ?: subtypeMode())
    /** Labs › Keyboard › Voice bar from the Hox menu: the menu's Voice only collapsed the keys for this showing. */
    private var collapsed = false
    /** What the input view should be: null for the keys, false for the voice subtype's bar, true for the collapsed bar.
     * The voice subtype's bar wins, and a password field always gets its keys. */
    private fun barKind(subtype: InputMethodSubtype? = null): Boolean? = when {
        voiceOnly(subtype) -> false
        VoiceOnly.collapses(feedback.voiceBarFromMenu, collapsed, engine.secure) -> true
        else -> null
    }
    /** Whether a new showing starts as the collapsed bar (Labs › Keyboard › Open as the voice bar). */
    private fun opensCollapsed() = VoiceOnly.opensCollapsed(feedback.voiceBarFromMenu, feedback.voiceBarFirst)
    private lateinit var capture: MicCapture
    /** True while Hox is opening or recording from the microphone, so key clicks stay silent. */
    internal val isRecording: Boolean
        get() = (::capture.isInitialized && (capture.phase == SpeechPhase.Opening || capture.phase == SpeechPhase.Listening)) ||
            isMicRecording()
    /** The field dictations are spoken in, so a text only ever goes back into its own. */
    private val field = DictationField()
    internal val preferences by lazy { SpeechPreferences(this) }
    /** Labs › Learn from my fixes: the word pairs, their counts and when each was last made, and the
     * tracker's reports. */
    private val fixes by lazy { DictationFixStore(this) }
    internal var nextEnglish: Boolean? = null
    /** The options the dictation in flight started with: its language decides mid-sentence case. */
    internal val feedback by lazy { TypingPreferences(this) }
    /** The layout the keys draw: the pinned one, unless it is العربية's while Labs › Keyboard › Arabic layout is off
     * (it stays pinned, so turning the lab back on restores it), else the dictation language's own, else English's. */
    internal val layoutLanguage get() = feedback.layout?.takeIf { !it.labs || feedback.arabicLayout }
        ?: preferences.spoken.layout ?: Spoken.English
    /** The keys' typing model, or none when the layout is only English's stand-in for a dictation language
     * without one: English keys and accents, but no English next words or autocorrections for its text. A pinned
     * العربية reads like Русский: no model of its own, and nothing English in its place. */
    internal val typingLanguage get() = typingLayout(feedback.layout?.takeIf { !it.labs || feedback.arabicLayout },
        preferences.spoken)?.layoutCode?.takeIf { TypingModel.hasPack(assets, it) }
    // Android's personal dictionary is read off the main thread, and again whenever it changes.
    private val words = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        { Thread(it, "Hox personal words") }, ThreadPoolExecutor.DiscardPolicy())
    // MediaStore lookups stay off the IME main thread and off typing's worker. Byte copies have their own
    // worker so a large copy batch can never make the visible lookup wait behind it.
    private val media = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        { Thread(it, "Hox screenshots").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardPolicy())
    private val mediaCopy = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        { Thread(it, "Hox screenshot copies").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardPolicy())
    // Normal priority, as it holds a typing model's lock while opening it and the main thread may be waiting.
    private val typingPacks = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue(),
        { Thread(it, "Hox typing pack").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy())
    private val preparingPacks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var destroyed = false

    private fun prepareTypingPack(language: String) {
        if (destroyed || TypingModel.hasFailedExtraction(language) || !preparingPacks.add(language)) return
        typingPacks.execute {
            try {
                // Extract and mmap off the IME main thread so the follow-up reconfigure hits memory only.
                SpeechWordFrequencies.loaded(language, TypingModel.sharedAsset(assets, language, noBackupFilesDir))
                main.post { if (!destroyed) engine.configureTyping(keepWord = true) }
            } catch (e: Exception) {
                HexProblems.record(this, ProblemArea.Suggestions, ProblemLevel.Error,
                    "typing_pack_extract_failed language=$language", e)
            } finally {
                preparingPacks.remove(language)
            }
        }
    }
    /** Swipe typing's network, once a process; without it swipes are read by shape alone. */
    private fun loadSwipeNet() {
        if (SwipeNet.shared != null) return
        typingPacks.execute {
            try {
                SwipeNet.shared = SwipeNet.load(assets.open("typing/swipe.bin").use { it.readBytes() })
            } catch (e: Exception) {
                HexProblems.record(this, ProblemArea.Suggestions, ProblemLevel.Error, "swipe_net_load_failed", e)
            }
        }
    }
    private val dictionaryChanged = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            engine.personalWordsChanged()
            // Labs › Keyboard › Learn new words: once the dictionary is read back (the reloads above run first on the
            // same thread), what it holds decides; a word removed in Android's settings can be learned again.
            words.execute { added.clear() }
        }
    }
    private val inputTarget by lazy { InputConnectionTarget(this) }
    internal val engine by lazy {
        KeyboardEngine(inputTarget, feedback, { layoutLanguage }, { typingLanguage },
            { SpatialDecoder(TypingModel.sharedAsset(assets, it, noBackupFilesDir)) },
            readPersonal = { model ->
                PersonalWords.read(contentResolver, model, emptyList()) { error ->
                    HexProblems.record(this, ProblemArea.Suggestions, ProblemLevel.Error,
                        "personal_dictionary_read_failed language=${model.language}", error)
                }
            },
            background = words,
            emoji = EmojiWords(assets, words),
            learned = { if (preferences.learnFixes) fixes.record(it) },
            adaptiveTouch = { if (feedback.adaptiveTouch) AdaptiveTouchStore.get(this) else null },
            fastTaps = { if (feedback.fastTaps) FastTaps(feedback.fastTapsGain) { feedback.fastTapsGain = it } else null },
            swipeUnavailable = ::swipeUnavailable,
            learnWord = ::learnWord,
            problem = { message, error -> HexProblems.record(this, ProblemArea.Suggestions, ProblemLevel.Error, message, error) },
            hasLanguage = { TypingModel.hasPack(assets, it) },
            isLanguageReady = { TypingModel.isPackReady(assets, it, noBackupFilesDir) },
            prepareLanguage = ::prepareTypingPack,
            fixer = LateFixerHost.get(this))
    }
    /** Labs › Keyboard › Emoji search's index, read the first time a search opens. */
    internal val emojiSearchIndex by lazy { EmojiSearchIndex(assets, words) }
    private val typingChanged = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
        if (key == TypingPreferences.KEY_SOUND) {
            if (KeySound.of(prefs.getString(key, null)) == KeySound.On) KeyClick.load(this)
            else KeyClick.release()
        }
        if (key == TypingPreferences.SUGGEST_SWEAR_WORDS) engine.swearWordsChanged()
        if (key == TypingPreferences.KEY_COLORS || key == TypingPreferences.KEY_COLOR) recolor()
        if (key == TypingPreferences.NUMBER_ROW) engine.numberRowChanged()
        // Settings › Keyboard › Symbols on letter keys: the held symbols and corner hints redraw at once.
        if (key == "letterSymbols") engine.letterSymbolsChanged()
        if (key == TypingPreferences.SWIFTKEY_LAYOUT) engine.swiftKeyLayoutChanged()
        if (key == TypingPreferences.COMPACT_GERMAN) engine.compactGermanChanged()
        if (key == TypingPreferences.HUNGARIAN_QWERTY) engine.hungarianQwertyChanged()
        // Labs › Keyboard › Arabic layout: turning it on or off draws العربية's keys, or the layout it falls back to.
        if (key == TypingPreferences.ARABIC_LAYOUT) engine.configureTyping()
        // Settings › Keyboard › Keyboard layout: the keys and the typing model follow the new language at once.
        if (key == "layout") engine.configureTyping()
        // Settings › Keyboard › Second typing language: the word in progress starts again with or without the other list.
        if (key == TypingPreferences.SECOND_LANGUAGE) engine.configureTyping()
        // Settings › Keyboard › Spatial autocorrect: the word in progress reads tap positions with or without it now.
        if (key == "spatial") engine.configureTyping(keepWord = true)
        if (key == TypingPreferences.LOCAL_CURRENCY) engine.localCurrencyChanged()
        if (key == TypingPreferences.EMOJI_SUGGESTIONS) engine.emojiSuggestionsChanged()
        if (key == TypingPreferences.KEYBOARD_TOOLS) { engine.keyboardToolsChanged(); watchClipboard() }
        if (key == TypingPreferences.TOOLS_BETWEEN_WORDS) engine.keyboardToolsChanged()
        if (key == TypingPreferences.VOICE_ONLY) modeChanged()
        if (key == TypingPreferences.VOICE_BAR_FROM_MENU || key == TypingPreferences.VOICE_BAR_FIRST) {
            collapsed = opensCollapsed(); modeChanged(keepDictation = true)
        }
        if (key == TypingPreferences.PASSWORD_MANAGER_SUGGESTIONS) passwordManagerSuggestionsChanged {
            // Android asks for a field's chips once per field; restarting the open field's input makes it ask again.
            val ic = currentInputConnection
            val info = currentInputEditorInfo
            if (currentInputStarted && ic != null && info != null) methodInterface?.restartInput(ic, info)
        }
        if (key == TypingPreferences.HEIGHT) resize()
        if (key == TypingPreferences.ADAPTIVE_TOUCH) engine.adaptiveTouchChanged()
        if (key == TypingPreferences.FAST_TAPS) engine.fastTapsChanged()
        if (key == TypingPreferences.FAST_TAPS_GAIN) engine.fastTapsGainChanged(feedback.fastTapsGain)
        if (key == TypingPreferences.LETTER_SPACES) engine.letterSpacesChanged()
        if (key == TypingPreferences.SHIFTED_WORDS) engine.shiftedWordsChanged()
        if (key == TypingPreferences.LATE_CORRECTION) engine.lateCorrectionChanged()
        if (key == TypingPreferences.HEX_KEY_LEFT) view?.hexKeySideChanged()
        if (key == TypingPreferences.CLIPBOARD_HISTORY) clipKeeper.sync()
        if (key == TypingPreferences.OFFER_SCREENSHOT) watchScreenshots(isInputViewShown)
        if (key == TypingPreferences.OFFER_COPIED || key == TypingPreferences.CLIPBOARD_HISTORY || key == TypingPreferences.OFFER_SCREENSHOT) view?.toolsChanged()
    }
    /** Type arrived from a download or is about to be deleted: the keyboard takes it up, or lets it go, as for its switch. */
    private val typeModelChanged: () -> Unit = { engine.lateCorrectionChanged() }
    // The strip's Paste tool comes and goes with the clipboard (Labs › Keyboard › Keyboard tools): the
    // listener exists only while the lab is on and the input view is shown.
    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }
    @Volatile private var hasClip = false
    private val clipboardChanged = ClipboardManager.OnPrimaryClipChangedListener {
        hasClip = clipboard?.hasPrimaryClip() == true
        engine.clipboardChanged()
    }
    private var viewing = false
    private var watchingClipboard = false
    private fun defaultImeWord() = if (ClipboardDiagnostics.defaultIme(this)) "yes" else "no"
    /** Labs › Keyboard › Hardware keyboard: the view built is the strip without keys (or would be if it were built). */
    private var compactShown = false
    /** The keys Hox took in [onKeyDown], so their lift goes with them. */
    private val taken = HashSet<Int>()
    private fun watchClipboard() {
        val watch = viewing && feedback.keyboardTools && bar == null
        if (watch == watchingClipboard) return
        watchingClipboard = watch
        ClipboardDiagnostics.record(this, "clipboard",
            "watchClipboard ${if (watch) "on" else "off"} defaultIme=${defaultImeWord()}")
        if (watch) {
            hasClip = clipboard?.hasPrimaryClip() == true
            clipboard?.addPrimaryClipChangedListener(clipboardChanged)
        } else clipboard?.removePrimaryClipChangedListener(clipboardChanged)
    }
    internal fun hasClipboard(): Boolean {
        if (!watchingClipboard) hasClip = clipboard?.hasPrimaryClip() == true
        return hasClip
    }
    internal val previewAllowed get() = !engine.secure

    // Labs › Keyboard › Clipboard history: while the lab is on, every copy is looked at as Android announces it,
    // with the keyboard shown or not (Android lets the default keyboard read the clipboard and shows it no notice).
    // Off, the listener is gone and no copy is read.
    private val clipCopied: ClipboardManager.OnPrimaryClipChangedListener =
        ClipboardManager.OnPrimaryClipChangedListener {
            ClipboardDiagnostics.record(this, "clipboard", "clipCopied listener call defaultIme=${defaultImeWord()}", mirrorProblem = false)
            clipKeeper.copied()
        }
    private val clipKeeper: ClipboardKeeper = ClipboardKeeper(enabled = { feedback.clipboardHistory },
        listen = { on ->
            ClipboardDiagnostics.record(this, "clipboard",
                "ClipboardKeeper listen ${if (on) "on" else "off"} defaultIme=${defaultImeWord()}")
            if (on) clipboard.addPrimaryClipChangedListener(clipCopied) else clipboard.removePrimaryClipChangedListener(clipCopied)
        },
        read = { announced ->
            ClipboardDiagnostics.record(this, "clipboard",
                (if (announced) "clipKeeper copied read" else "clipKeeper.opened read") + " defaultIme=${defaultImeWord()}",
                mirrorProblem = false)
            keepClip(announced)
        },
        forget = { ClipboardHistory.deleteAll(this) })
    /** A field is open. [keepClip] reads this with the engine's field flags: a copy made while Hox is shown in a
     * field that asked for privacy — a password field, or one that asks not to be learned from — is never kept. */
    private var inField = false
    /** The last moment Hox's own field asked for privacy — a password field, or one that asks not to be learned
     * from — and 0 while the field Hox most recently started does not. A copy made while the keyboard is closed
     * cannot be attributed to any field; within [ClipboardRules.PRIVATE_FIELD_WINDOW_MS] of this moment it is
     * still treated as that field's own and never kept. */
    private var privateFieldAt = 0L
    /** The keyboard leaving a field that asked for privacy: a copy made right after is still treated as that
     * field's own ([privateFieldAt]), because a copy made while the keyboard is closed cannot be attributed to
     * any field otherwise. */
    private fun notePrivateFieldLeft() {
        if (inField && engine.privateField) privateFieldAt = System.currentTimeMillis()
    }

    /** Clipboard reads can be denied by the system even for the default keyboard. The denial is diagnostic, never fatal. */
    private fun primaryClipDescriptionLogged(): ClipDescription? {
        val description = try {
            clipboard.primaryClipDescription
        } catch (e: SecurityException) {
            ClipboardDiagnostics.record(this, "clipboard", "primaryClipDescription SecurityException defaultIme=${defaultImeWord()}",
                mirrorProblem = false)
            noteClipboardAccessDenied("description SecurityException")
            return null
        }
        if (description == null) {
            val hasClip = hasPrimaryClipSafely()
            ClipboardDiagnostics.record(this, "clipboard",
                "primaryClipDescription null hasClip=$hasClip defaultIme=${defaultImeWord()}",
                mirrorProblem = hasClip != true)
            if (hasClip == true) noteClipboardAccessDenied("description null")
        }
        return description
    }

    private fun primaryClipLogged(): ClipData? {
        val clip = try {
            clipboard.primaryClip
        } catch (e: SecurityException) {
            ClipboardDiagnostics.record(this, "clipboard", "primaryClip SecurityException defaultIme=${defaultImeWord()}",
                mirrorProblem = false)
            noteClipboardAccessDenied("clip SecurityException")
            return null
        }
        if (clip == null) {
            val hasClip = hasPrimaryClipSafely()
            ClipboardDiagnostics.record(this, "clipboard",
                "primaryClip null hasClip=$hasClip defaultIme=${defaultImeWord()}",
                mirrorProblem = hasClip != true)
            if (hasClip == true) noteClipboardAccessDenied("clip null")
        }
        return clip
    }

    private fun hasPrimaryClipSafely(): Boolean? = try {
        clipboard.hasPrimaryClip()
    } catch (e: SecurityException) {
        noteClipboardAccessDenied("hasPrimaryClip SecurityException")
        null
    }

    /** One detailed evidence line per process goes to Clipboard diagnostics; the plain user hint goes to
     * HexProblems once per installation through ClipboardAccessHint. Neither contains clipboard content. */
    private var clipboardDenialDiagnosed = false
    private fun noteClipboardAccessDenied(evidence: String) {
        if (!clipboardDenialDiagnosed) {
            clipboardDenialDiagnosed = true
            val mode = ClipboardAccess.opMode(this)
            ClipboardDiagnostics.record(this, "clipboard",
                "access denied evidence=$evidence opMode=${ClipboardAccess.modeName(mode)} defaultIme=${defaultImeWord()}",
                mirrorProblem = false)
        }
        ClipboardAccessHint.recordOnce(this)
    }

    private fun checkClipboardAccessOp() {
        if (!ClipboardAccess.xiaomiFamily()) return
        val mode = ClipboardAccess.opMode(this)
        if (ClipboardAccess.denied(mode)) noteClipboardAccessDenied("appop ${ClipboardAccess.modeName(mode)}")
    }

    private fun keepClip(announced: Boolean = true) {
        checkClipboardAccessOp()
        // A copy announced while Hox is shown in a field that asked for privacy — a password field, or one that
        // asks not to be learned from (IME_FLAG_NO_PERSONALIZED_LEARNING, a browser's private tab) — or within a
        // moment of Hox's own last such field, is that field's own and never kept. A copy made while the keyboard
        // is closed in another app cannot be attributed to any field; only the app's sensitive mark stops it.
        // The text stays on the system clipboard, pastable right away as before.
        val shownPrivate = inField && isInputViewShown && engine.privateField
        ClipboardHistory.copied(this, primaryClipDescriptionLogged(), { primaryClipLogged() },
            privateField = ClipboardRules.privateFieldCopy(shownPrivate, privateFieldAt, System.currentTimeMillis()),
            announced = announced)
    }
    // Expired texts leave the file when they expire, not when someone next looks: a timer for the earliest expiry while
    // this process lives (none while nothing unpinned is kept), and a purge as the keyboard starts and each time it
    // shows. The timer counts only while the phone is awake and never sees a clock moved on, so the screen coming on and
    // a clock change purge too, listened for only while a text waits to expire. No alarm, no permission, nothing that
    // keeps Hox running; if Android has stopped Hox, the next start purges.
    private val expiry = Handler(Looper.getMainLooper())
    private val expire = Runnable { expireClips() }
    private val wakeOrClock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = expireClips()
    }
    private var awaitingExpiry = false
    private fun expireClips() {
        expiry.removeCallbacks(expire)
        // The purge runs whatever the history setting: an unreferenced image file is not history (a screenshot
        // inserted with history off must not stay forever), and purge itself leaves the items alone while it is off.
        applyExpiry(ClipboardHistory.purge(this))
    }

    /** Sets the expiry timer for [next] and refreshes an open strip; runs on the main thread. */
    private fun applyExpiry(next: Long?) {
        if (next != null) expiry.postDelayed(expire, (next - System.currentTimeMillis()).coerceAtLeast(0))
        awaitExpiry(next != null)
        // Labs › Keyboard › Offer what I just copied: a new copy, or one gone, shows in an open strip at once.
        if (feedback.offerCopied) view?.toolsChanged()
    }

    /** The process-start purge ([onCreate]): on a cold process the history file would be read and parsed here on
     * the main thread — up to ~400 K characters of kept text — so it runs on a worker instead. The next expiry
     * and the strip refresh come back on the main thread once the worker finishes: expired texts still leave the
     * file soon and the first paste offer still appears. The offer reference is warmed on the same worker, so its
     * file is not read on the main thread either. Default priority, like FirstUseWarmUp: the worker takes the same
     * monitors the main thread may wait on. */
    private fun expireClipsAtStart() {
        val historyOn = feedback.clipboardHistory
        val app = applicationContext
        Thread({
            val next = ClipboardHistory.purge(app)
            if (historyOn) ClipboardOffer.reference(app)
            expiry.post {
                if (!destroyed) {
                    expiry.removeCallbacks(expire)
                    applyExpiry(next)
                }
            }
        }, "Hox clipboard start").apply { isDaemon = true }.start()
    }
    private fun awaitExpiry(await: Boolean) {
        if (await == awaitingExpiry) return
        awaitingExpiry = await
        if (!await) return unregisterReceiver(wakeOrClock)
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_TIME_CHANGED) }
        // Registered directly, not through ContextCompat: before Android 13 that needs the
        // DYNAMIC_RECEIVER_NOT_EXPORTED permission the manifest removes, and throws without it. Both actions are
        // protected system broadcasts, so no other app can send them on Android 12 either.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(wakeOrClock, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(wakeOrClock, filter)
    }
    // A lock screen can show the keyboard (a reply from a notification): while the phone is locked nothing copied or
    // captured is shown or collected, and nothing typed is learned. Asked as the keyboard opens and as the lock may
    // have changed, never per key.
    @Volatile internal var locked = false
        private set
    private val lockMayHaveChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!checkLock()) return
            // An open menu lists the Clipboard page, or lacks its row.
            view?.closeMenu()
            updateScreenshotOffer()
            view?.toolsChanged()
        }
    }
    private var watchingLock = false

    /** Whether the answer changed. */
    private fun checkLock(): Boolean {
        val now = getSystemService(KeyguardManager::class.java).isDeviceLocked
        if (now == locked) return false
        locked = now
        engine.locked = now
        if (now) screenshotOffer = null
        return true
    }

    private fun watchLock(on: Boolean) {
        if (on == watchingLock) return
        watchingLock = on
        if (!on) return unregisterReceiver(lockMayHaveChanged)
        // Android announces no locking: it can take hold some time after the screen goes off, so the screen coming
        // back on asks again. All three are protected system broadcasts.
        val filter = IntentFilter(Intent.ACTION_USER_PRESENT).apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(lockMayHaveChanged, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(lockMayHaveChanged, filter)
    }
    /** A Clipboard page item goes in as typed text or as image content; in a password field only text when allowed. */
    internal fun pasteCopied(item: CopiedText) {
        if (locked) return
        if (engine.secure && (!feedback.clipboardInPasswords || item.isImage)) return
        val image = item.image
        // An editor that takes neither the item's text nor its key presses gets nothing pasted, and the strip says so:
        // never the system clipboard's current content, which may be another text (a password) than the one chosen.
        if (image == null) {
            if (!engine.pasteText(item.text)) imageNote(R.string.keyboard_text_not_accepted)
        } else pasteImage(image)
    }

    /** Whether the current editor accepts image content, or [mime] when one is given. */
    internal fun fieldAcceptsImage(mime: String? = null): Boolean {
        val info = currentInputEditorInfo ?: return false
        val types = EditorInfoCompat.getContentMimeTypes(info)
        return if (mime == null) ImageInsertion.acceptsAnyImage(types) else ImageInsertion.accepts(types, mime)
    }

    private fun pasteImage(image: CopiedImage) {
        val info = currentInputEditorInfo ?: return
        val connection = currentInputConnection ?: return
        if (!ImageInsertion.accepts(EditorInfoCompat.getContentMimeTypes(info), image.mimeType)) {
            if (ClipboardSystemCopy.copy(this, CopiedText("", System.currentTimeMillis(), image = image)))
                imageNote(R.string.keyboard_image_copied)
            else imageNotAccepted()
            return
        }
        if (commitImage(image, info, connection)) engine.pasted() else imageNotAccepted()
    }

    /** Inserts an image already inside clipboard-images, granting only this insertion's read. */
    private fun commitImage(image: CopiedImage, info: EditorInfo, connection: InputConnection): Boolean {
        if (!ImageInsertion.accepts(EditorInfoCompat.getContentMimeTypes(info), image.mimeType)) return false
        val file = ClipboardImages.file(this, image) ?: return false
        val uri = ClipboardImageProvider.uri(this, file)
        val description = ClipDescription("Hox clipboard image", arrayOf(image.mimeType))
        val content = InputContentInfoCompat(uri, description, null)
        return InputConnectionCompat.commitContent(connection, info, content,
            InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
    }

    private fun imageNotAccepted() = imageNote(R.string.keyboard_image_not_accepted)

    /** What became of an image the field could not take, on the strip for a few seconds. Not a toast while the keyboard
     * shows: Android drops a toast of an app whose notifications are off, and then the tap seems to do nothing. */
    private fun imageNote(text: Int) {
        val strip = view
        if (strip == null || !isInputViewShown) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); return }
        val note = StripNotice(getString(text), getString(R.string.keyboard_note_dismiss), tap = {}, dismiss = {})
        strip.notice(note)
        main.postDelayed({ if (view?.shownNotice === note) view?.notice(null) }, LEARNED_NOTICE_MS)
    }

    /** Settings > Keyboard > Offer my last screenshot: the fresh screenshot the strip may offer now. */
    internal var screenshotOffer: Screenshot? = null
        private set
    private var screenshotQuery = 0

    /** MediaStore is queried on the media worker when the keyboard opens and, while it stays open, after
     * settled MediaStore changes or one pending-row fallback retry. The lookup and the chip come first;
     * history byte copies are queued only after the lookup has produced its result. */
    private fun updateScreenshotOffer() {
        val token = ++screenshotQuery
        // Keep the current offer while this look runs: a null intermediate state must not flicker the chip.
        val access = Screenshots.access(this)
        val gate = if (locked) "phone locked" else ScreenshotRules.gate(feedback.offerScreenshot, engine.secure, access)
        if (gate != null) {
            screenshotOffer = null
            view?.toolsChanged()
            ClipboardDiagnostics.record(this, "screenshot", "not offered reason=$gate access=$access query=no")
            return
        }
        val now = System.currentTimeMillis()
        media.execute {
            val lookup = Screenshots.inspect(this@HexKeyboard, now)
            val newest = lookup.screenshot
            val age = (newest?.takenAt ?: lookup.newestTakenAt).takeIf { it > 0 }?.let { now - it }
            val reason = ScreenshotRules.resultReason(lookup.error, lookup.rows, newest != null,
                fresh = newest?.let { StripOfferRule.fresh(it.takenAt, now) } == true,
                alreadyOffered = newest?.id in offeredScreenshotIds(),
                pending = lookup.pendingBlocks)
            val shot = if (reason == null) newest else null
            val outcome = if (shot != null) "offered" else "not offered reason=$reason"
            notePendingScreenshots(lookup.pending)
            ClipboardDiagnostics.record(this@HexKeyboard, "screenshot",
                outcome + " rows=${lookup.rows} pending=${lookup.pending.size} ageMs=${age ?: -1} access=$access" +
                    (if (token == screenshotQuery) "" else " superseded"))
            expiry.post {
                if (token == screenshotQuery && view != null) {
                    screenshotOffer = shot
                    view?.toolsChanged()
                }
            }
            // Only after the lookup has run: copy screenshot bytes into history on the queued worker path.
            collectScreenshots()
        }
    }

    private fun screenshotStore() = ScreenshotCollectionStore(getSharedPreferences(SCREENSHOT_PREFS, MODE_PRIVATE))
    @Volatile private var offeredScreenshotsCache: Set<Long>? = null
    private fun offeredScreenshotIds(): Set<Long> {
        offeredScreenshotsCache?.let { return it }
        val loaded = screenshotStore().offered()
        offeredScreenshotsCache = loaded
        return loaded
    }
    private fun markScreenshotOffered(id: Long) {
        val next = offeredScreenshotIds() + id
        offeredScreenshotsCache = next
        screenshotStore().markOffered(id)
    }

    internal fun markScreenshotTypedPast(id: Long) = markScreenshotOffered(id)
    // A screenshot taken while the keyboard is open (or one HyperOS finishes saving just after it opened) shows in the
    // strip at once: while the keyboard shows, MediaStore changes run the same query again, settled for a moment so a
    // burst of changes queries once. Off while the keyboard is hidden; never with the setting off.
    private val retryPendingScreenshots = Runnable { if (watchingScreenshots) updateScreenshotOffer() }
    private val pendingScreenshotRetries = ScreenshotRetryOnce()
    /** A few bounded looks after each opening: HyperOS can publish the row seconds after its only early
     * MediaStore notification, with no pending row and no second notification. These stop with the watcher. */
    private val openingScreenshotRetries = Runnable { if (watchingScreenshots) updateScreenshotOffer() }
    private val screenshotsChanged = ScreenshotChangeObserver(expiry, SCREENSHOT_SETTLE_MS,
        active = { watchingScreenshots }, query = ::updateScreenshotOffer)
    private var watchingScreenshots = false
    private fun watchScreenshots(on: Boolean) {
        val watch = on && feedback.offerScreenshot
        if (watch == watchingScreenshots) return
        if (watch) {
            watchingScreenshots = runCatching {
                contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, screenshotsChanged)
            }.isSuccess
            if (watchingScreenshots) SCREENSHOT_OPEN_RETRY_MS.forEach { delay ->
                expiry.postDelayed(openingScreenshotRetries, delay)
            }
        } else {
            watchingScreenshots = false
            contentResolver.unregisterContentObserver(screenshotsChanged)
            screenshotsChanged.cancel()
            expiry.removeCallbacks(retryPendingScreenshots)
            expiry.removeCallbacks(openingScreenshotRetries)
            pendingScreenshotRetries.clear()
        }
    }

    /** A row whose bytes are still being written gets one fallback retry after [SCREENSHOT_PENDING_RETRY_MS].
     * Its normal finalization also reaches the ContentObserver; this timer only covers a missed notification. */
    private fun notePendingScreenshots(pending: List<Screenshot>) {
        if (pending.isEmpty()) return
        expiry.post {
            if (!watchingScreenshots) return@post
            val first = pendingScreenshotRetries.firstTime(pending.map { it.id })
            if (first.isEmpty()) return@post
            ClipboardDiagnostics.record(this@HexKeyboard, "screenshot", "pending retry scheduled count=${first.size}")
            expiry.removeCallbacks(retryPendingScreenshots)
            expiry.postDelayed(retryPendingScreenshots, SCREENSHOT_PENDING_RETRY_MS)
        }
    }

    // Every screenshot taken since the last look joins clipboard history (with history and the screenshot offer on),
    // not only the one the strip offers and only once inserted. Copies are named by their bytes' hash, so the same
    // screenshot never shows twice; it keeps its own time, so a burst keeps its order.
    private val collectedScreenshots = HashSet<Long>()
    private val screenshotCollectQueued = AtomicBoolean(false)
    private val screenshotCollectAgain = AtomicBoolean(false)
    private fun collectScreenshots() {
        if (!feedback.offerScreenshot || !feedback.clipboardHistory || engine.secure || locked) return
        if (!ScreenshotRules.granted(Screenshots.access(this))) return
        // Byte copies never queue up behind one another: they are trailing work after the visible lookup.
        if (!screenshotCollectQueued.compareAndSet(false, true)) {
            screenshotCollectAgain.set(true)
            return
        }
        val now = System.currentTimeMillis()
        // In a private field a fresh screenshot is only offered in the strip: it is marked handled, so no later
        // field collects it either. Older ones are from before and join history as always.
        val privateField = !engine.learnsTyping
        mediaCopy.execute {
            try {
                val prefs = getSharedPreferences(SCREENSHOT_PREFS, MODE_PRIVATE)
                val store = ScreenshotCollectionStore(prefs)
                // The look-back stays one hour but never longer than the chosen keep time, so a screenshot that would
                // expire at once is not copied.
                val floor = (now - ClipboardRules.screenshotLookBackMs(feedback.clipboardKeep.lifetimeMs)) / 1000
                val first = (now - StripOfferRule.FRESH_MS) / 1000
                val since = store.sinceSeconds(now, first, floor)
                var upTo = since
                var failedAt = Long.MAX_VALUE
                val scan = Screenshots.since(this@HexKeyboard, since)
                notePendingScreenshots(scan.pending)
                // A pending or unreadable row must not be hidden by a newer success. The opening look-back is what
                // lets an older late row through; the watermark still never hops over work that is not complete.
                val keptOut = if (!privateField) emptySet() else
                    (scan.screenshots + scan.pending).filter { it.takenAt / 1000 >= first }.map { it.id }.toSet()
                if (keptOut.isNotEmpty()) store.markHandled(keptOut.toList())
                val pendingAt = scan.pending.minOfOrNull { it.takenAt / 1000 } ?: Long.MAX_VALUE
                val handled = store.handled()
                val added = ArrayList<Pair<CopiedImage, Long>>()
                val doneIds = ArrayList<Long>()
                for (shot in scan.screenshots.filter { it.id !in collectedScreenshots && it.id !in handled && it.id !in keptOut }) {
                    val copied = ClipboardImages.copy(this@HexKeyboard, shot.uri, shot.mimeType)
                    if (copied == null) { failedAt = minOf(failedAt, shot.takenAt / 1000); continue }
                    synchronized(collectedScreenshots) { collectedScreenshots += shot.id }
                    doneIds += shot.id
                    added += copied to shot.takenAt
                    upTo = maxOf(upTo, shot.takenAt / 1000)
                }
                store.markHandled(doneIds)
                store.advanceWatermark(minOf(upTo, failedAt, pendingAt))
                ClipboardDiagnostics.record(this@HexKeyboard, "screenshot",
                    "history added=${added.size} pending=${scan.pending.size}" +
                        (scan.error?.let { " error=$it" } ?: ""))
                if (added.isNotEmpty()) expiry.post {
                    if (!feedback.clipboardHistory) return@post
                    for ((image, at) in added) {
                        if (ClipboardHistory.items(this@HexKeyboard).none { it.image?.file == image.file }) {
                            ClipboardHistory.addImage(this@HexKeyboard, image, at, fromScreenshot = true)
                            // The screenshot chip owns this item's offer; its history copy is never a second chip.
                            ClipboardHistory.markOffered(this@HexKeyboard, at)
                        }
                    }
                }
            } finally {
                screenshotCollectQueued.set(false)
                if (screenshotCollectAgain.compareAndSet(true, false)) collectScreenshots()
            }
        }
    }

    /** ✕ on the screenshot chip: this screenshot is never offered again. */
    internal fun dismissScreenshot() {
        screenshotOffer?.let { markScreenshotOffered(it.id) }
        screenshotOffer = null
        view?.toolsChanged()
    }

    /** The chip: copy its bytes into clipboard-images, then insert that private file through commitContent. */
    internal fun insertScreenshot() {
        val shot = screenshotOffer ?: return
        markScreenshotOffered(shot.id)
        screenshotOffer = null
        view?.toolsChanged()
        val spokenIn = field.current
        mediaCopy.execute {
            val copied = ClipboardImages.copy(this@HexKeyboard, shot.uri, shot.mimeType)
            expiry.post {
                // The field may have changed while the bytes copied: commit only into the field the chip was
                // tapped in, never into another field or app, never into a password one.
                if (locked || !field.takes(spokenIn, currentInputConnection != null, engine.secure)) return@post
                val info = currentInputEditorInfo
                val connection = currentInputConnection
                val accepts = copied != null && info != null &&
                    ImageInsertion.accepts(EditorInfoCompat.getContentMimeTypes(info), copied.mimeType)
                val inserted = copied != null && info != null && connection != null && accepts && commitImage(copied, info, connection)
                if (inserted) {
                    if (feedback.clipboardHistory) {
                        val at = System.currentTimeMillis()
                        ClipboardHistory.addImage(this@HexKeyboard, copied, at)
                        ClipboardHistory.markOffered(this@HexKeyboard, at)
                    }
                    engine.pasted()
                } else if (copied != null && info != null) {
                    if (ClipboardSystemCopy.copy(this@HexKeyboard, CopiedText("", System.currentTimeMillis(), image = copied)))
                        imageNote(R.string.keyboard_image_copied)
                    else imageNotAccepted()
                } else imageNotAccepted()
            }
        }
    }

    /** The clipboard panel's switch writes the same setting Settings > Keyboard writes. */
    internal fun setClipboardHistory(on: Boolean) {
        if (feedback.clipboardHistory == on) return
        feedback.clipboardHistory = on
        if (on) ClipboardHistory.begin(this) else ClipboardHistory.deleteAll(this)
        clipKeeper.sync()
    }

    // Settings › Theme (Hox): the keys in the app's chosen mode, whatever the phone's is.
    private var themed: com.oddbitlab.hox.ThemedContext? = null
    override fun attachBaseContext(newBase: android.content.Context) {
        val context = com.oddbitlab.hox.ThemedContext(newBase)
        context.onChange = { matchNavigationBar(); rebuildView() }
        themed = context
        super.attachBaseContext(context)
    }

    override fun onCreate() {
        setTheme(R.style.HoxIme)
        super.onCreate()
        FirstUseWarmUp.start(applicationContext)
        loadSwipeNet()
        SpeechWordFrequencies.install(applicationContext)
        getSharedPreferences("typing", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(typingChanged)
        TypeModel.listen(typeModelChanged)
        if (feedback.keySound == KeySound.On) KeyClick.load(this)
        contentResolver.registerContentObserver(UserDictionary.Words.CONTENT_URI, true, dictionaryChanged)
        capture = MicCapture(applicationContext, LocalSpeech(applicationContext), DictationPlace.Keyboard, update = ::showStatus, meter = ::showLevel,
            insert = ::commitSpeech, offer = ::commitDoubtful, held = ::offerHeld)
        // The lab off is the keyboard it always was: never touch the system's subtype list for it.
        if (feedback.voiceOnly) VoiceOnly.setEnabled(this, true)
        collapsed = opensCollapsed()
        clipKeeper.sync()
        ClipboardHistory.changed = { expiry.post { expireClips(); view?.clipboardHistoryChanged() } }
        expireClipsAtStart()
    }
    override fun onEvaluateFullscreenMode() = false
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        matchNavigationBar()
        // A keyboard attached or folded away, Android's "Show on-screen keyboard", the phone's own dark mode or language.
        if (themeStale() || view != null && compactShown != hardwareStrip()) rebuildView()
    }

    /** The strip and the keys swapped while the same field stays open ([KeyboardView] built again at once). */
    private fun rebuildView() {
        val old = view
        if (old == null && bar == null) return
        // Read this before reset: closing an open menu may configure the old view and take its notice.
        val note = old?.shownNote
        val notice = old?.shownNotice
        val undo = old?.showingUndo == true
        old?.cancelGestures(); old?.reset()
        setInputView(inputView())
        if (!isInputViewShown) {
            // Nothing shows it now: the next showing offers the kept dictation again.
            if (old != null) { kept?.let { it.offered = false }; keptNotice = null }
            return
        }
        if (bar != null) bar?.status(capture.phase, barText(capture.phase))
        else { engine.configureTyping(keepWord = true); restoreRebuilt(note, notice, undo) }
        viewing = true; watchClipboard()
    }

    /** A strip built again in the same field shows what the old one showed there: its line (a dictation's note
     * included), Undo dictation while it can still take the text back, the notice, and a kept dictation's offer. */
    internal fun restoreRebuilt(note: String?, notice: StripNotice?, undo: Boolean) {
        val fresh = view ?: return
        fresh.status(capture.phase, note ?: idleHint(), note != null)
        fresh.undoDictation(undo || engine.offersUndoDictation)
        if (notice != null) fresh.notice(notice)
        else {
            val waiting = kept
            if (waiting != null && waiting.offered) { waiting.offered = false; offerKept() }
        }
    }

    /** HexIme's navigation bar colour and icon tint reach the window once, in the light or dark mode it was made in;
     * the keys follow a later switch, so the bar under them (Android's back and switcher) is set again to match. */
    private fun matchNavigationBar() {
        val w = window?.window ?: return
        @Suppress("DEPRECATION") // Still the colour Android draws under the IME's back and switcher buttons.
        w.navigationBarColor = getColor(R.color.keyboard)
        val light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        w.insetsController?.setSystemBarsAppearance(if (resources.getBoolean(R.bool.light_bars)) light else 0, light)
    }
    override fun onCreateInputView(): View = inputView()

    override fun onWindowShown() {
        super.onWindowShown()
        // A hidden input view is reused by Android. If the app was recreated or a preference listener missed the
        // theme write while it was hidden, rebuild before the first frame rather than showing the old colours.
        if (themeStale()) rebuildView() else matchNavigationBar()
        if (feedback.keySound == KeySound.On) KeyClick.load(this)
    }

    /** A hidden keyboard holds no sounds; a dictation still running keeps them until a later hide or trim. */
    private fun releaseSounds() {
        if (SpeechModel.dictatingCount == 0) { KeyClick.release(); DictationSounds.release() }
    }

    /** Labs › Keyboard › Hardware keyboard: Android hides the whole input view (mic and strip included) while a
     * physical keyboard is attached, so Hox answers with its strip instead. Any other case is Android's to decide. */
    override fun onEvaluateInputViewShown(): Boolean = hardwareStrip() || super.onEvaluateInputViewShown()

    /** The same for Android's own second check: without it the keys stay hidden even when the input view says it
     * wants to show (the "Show on-screen keyboard" setting is off while a keyboard is attached). */
    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        // A tap in the app's text asks for the keyboard again, even while it is up: the person wants the keys.
        if (!configChange) view?.textTapped()
        return hardwareStrip() || super.onShowInputRequested(flags, configChange)
    }

    /** Whether the showing is Labs › Keyboard › Hardware keyboard's strip: the lab is on, a Bluetooth or USB keyboard
     * is attached, and the person has not asked Android to keep the on-screen keyboard up with it. The voice bar,
     * whose showing is explicit, is never replaced. */
    internal fun hardwareStrip(): Boolean = barKind() == null && hardwareStripFor(feedback.hardwareKeyboard,
        resources.configuration.keyboard, resources.configuration.hardKeyboardHidden, ::showImeWithHardKeyboard)

    /** Android's "Show on-screen keyboard" while a physical keyboard is attached: on, the keys are the person's own
     * choice and Hox only reads what is typed. Some makers keep this in their own settings; a read that fails is the
     * off Hox needs. */
    private fun showImeWithHardKeyboard(): Boolean = try {
        // Settings.Secure.SHOW_IME_WITH_HARD_KEYBOARD, which the public SDK doesn't expose.
        Settings.Secure.getInt(contentResolver, "show_ime_with_hard_keyboard", 0) == 1
    } catch (_: RuntimeException) {
        false
    }

    /** The theme, phone night mode and languages the current input view's colours and texts were read with. Android keeps an
     * input view alive while it is hidden, so these are checked again every showing even if a preference callback
     * was missed while the app was in the background. */
    private var inputTheme: com.oddbitlab.hox.Theme? = null
    private var inputNight: Int? = null
    private var inputLocales: android.os.LocaleList? = null
    private fun nightMode() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    private fun themeStale(): Boolean {
        if (view == null && bar == null) return false
        val now = com.oddbitlab.hox.Theme.current(this)
        return inputTheme != now || (now == com.oddbitlab.hox.Theme.System && inputNight != nightMode()) ||
            inputLocales != resources.configuration.locales
    }

    /** The bar for the voice subtype with the lab on, or the collapsed bar, else the full keyboard. */
    private fun inputView(): View {
        inputTheme = com.oddbitlab.hox.Theme.current(this)
        inputNight = nightMode()
        inputLocales = resources.configuration.locales
        bar?.removeCallbacks(pendingLeave)
        // A fresh view has no search UI: a query the discarded view left in the engine (a rotation drops the
        // view without closing the search) would keep every key typing into an invisible search.
        if (engine.emojiQuery != null) { engine.searchEmoji(null); emojiSearchOpen(false) }
        val kind = barKind()
        if (kind != null) {
            view = null; engine.surface = null
            return VoiceBarView(this, ::tapVoice, ::cancelVoiceOnly, collapsed = kind).also { bar = it; left = false }
        }
        bar = null
        val compact = hardwareStrip()
        compactShown = compact
        return KeyboardView(this, this, compact).also {
            it.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { viewing = false; watchClipboard() }
            })
            // An answer already accepted for this field is laid out in the new view once it exists.
            view = it; engine.surface = it
            it.post { showInlineResponse() }
        }
    }

    /** The voice subtype, or its lab, changed under a shown or remembered view: swap it and start dictation.
     * [keepDictation]: collapsing or expanding the keys in the same field, so a dictation going on carries over. */
    private fun modeChanged(subtype: InputMethodSubtype? = null, keepDictation: Boolean = false) {
        // The voice subtype's bar takes over: coming back to Hox's keyboard subtype shows the keys, not the collapsed bar.
        if (voiceOnly(subtype)) collapsed = false
        if (barKind(subtype) == bar?.collapsed) return
        if (view == null && bar == null) return // Nothing shown yet: onCreateInputView picks the mode.
        // A mode switch never cancels a dictation going on: like the bar's own key it finishes, so what was
        // said still goes in, and the swap keeps it.
        val keeping = keepDictation || capture.phase != SpeechPhase.Idle
        if (keeping && !keepDictation) finishSpeech()
        if (!keeping) capture.cancel() else { view?.cancelGestures(); view?.reset() }
        setInputView(inputView())
        if (!isInputViewShown) return
        val voice = bar
        if (voice != null) {
            // A dictation still going on shows in the bar rather than starting a conflicting new recording.
            if (voice.collapsed || capture.phase != SpeechPhase.Idle) { voice.status(capture.phase, barText(capture.phase)); viewing = true; watchClipboard() }
            else beginVoice()
        } else {
            // The swapped-in keyboard is shown for the first time: give it what onStartInputView would. Back from the
            // collapsed bar in the same field, a word half-typed before Voice only keeps its suggestions.
            engine.configureTyping(keepWord = keepDictation)
            view?.status(capture.phase, idleHint())
            Updates.keyboardShown(this, engine.secure) { view?.notice(it) }
            viewing = true
            watchClipboard()
            // Only Show keyboard (or the lab going off) offers a dictation waiting from the collapsed bar; the voice
            // subtype coming back to the keys stays as it was.
            if (keepDictation) offerKept()
        }
    }
    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        currentSubtype = newSubtype
        modeChanged(newSubtype)
    }
    /** Labs › Keyboard › Key colors changed (tried in Hox's own settings, the keyboard may be showing): the keys are
     * built again in the new colours, at once unless a dictation is running; then the next showing has them. */
    private fun recolor() {
        val old = view ?: return
        if (old.colored(feedback.drawnKeyColor) || capture.phase != SpeechPhase.Idle) return
        old.cancelGestures(); old.reset()
        setInputView(inputView())
        if (!isInputViewShown) return
        engine.configureTyping(keepWord = true); view?.status(capture.phase, idleHint())
        viewing = true; watchClipboard()
    }

    /** The field's type as Hox last started in it: an app can change it in place (restarting the same box). */
    private var fieldType = 0 to 0
    private var fieldPackage: String? = null
    private var fieldId = 0
    private var typeChanged = false
    /** The current start is the same native editor restarting in place, with its selection agreeing with ours. The
     * next input-view start may then keep a word whose text still verifies. WebViews can reuse one restart for another
     * input, so their field ID 0/-1 starts always begin cleanly. */
    private var typingRestart = false
    /** The current start is the same box restarting, whatever its text and selection: its keys go on under the fingers. */
    private var boxRestart = false
    /* HyperOS can deliver the previous app's finish after the next app's start. Android gives the finish no token,
     * so these bounded epoch counts are the only way to tell a current finish (starts and finishes balance) from
     * a stale one (the next non-restarting start has already been counted). A stale finish must not reset the new
     * field, stop its dictation handling, or unregister collectors registered by the new view. */
    private var inputEpochs = 0
    private var inputOpen = false
    private var inputViewEpochs = 0
    private var inputViewOpen = false
    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        heldPackage?.let { attribute.packageName = it; heldPackage = null }
        super.onStartInput(attribute, restarting)
        if (!restarting || !inputOpen) inputEpochs++
        inputOpen = true
        typeChanged = restarting && fieldType != attribute.inputType to attribute.imeOptions
        fieldType = attribute.inputType to attribute.imeOptions
        val selectionAgrees = attribute.initialSelStart == engine.selectionStart && attribute.initialSelEnd == engine.selectionEnd
        val selectionKnown = attribute.initialSelStart >= 0 && attribute.initialSelEnd >= 0 &&
            engine.selectionStart >= 0 && engine.selectionEnd >= 0
        val secure = FieldTyping.of(attribute.inputType, attribute.imeOptions).secure
        val sameInput = InputRestart.sameInput(restarting, inField, typeChanged, attribute.packageName, fieldPackage,
            attribute.fieldId, fieldId, secure)
        typingRestart = InputRestart.typing(sameInput, selectionAgrees, attribute.fieldId,
            attribute.initialSelStart, attribute.initialSelEnd)
        val sameEditor = InputRestart.dictation(sameInput, capture.phase != SpeechPhase.Idle, selectionAgrees,
            attribute.fieldId, selectionKnown = selectionKnown)
        // Another field: the last one's chips go. Android sends this field's own answer after this call.
        if (!restarting || typeChanged || attribute.packageName != fieldPackage || attribute.fieldId != fieldId) invalidateInline()
        fieldPackage = attribute.packageName
        fieldId = attribute.fieldId
        if (!sameEditor) nextEnglish = null
        // Another field never receives an old result: its dictation is kept to offer. An in-place restart on the
        // exact same editor while dictating (Compose recomposition, window resize) preserves the active dictation.
        field.started(attribute.packageName, sameField = sameEditor)
        if (!sameEditor) {
            capture.leave()
            // The old field number is retired: a kept dictation is offered again in this field (the same app,
            // not a password one) even when typing dismissed its chip in the last one.
            kept?.offered = false
        }
        boxRestart = InputRestart.keys(sameInput, attribute.fieldId)
        engine.startInput(attribute, keepState = typingRestart || sameEditor, sameBox = boxRestart)
        inField = true
        // The field Hox now serves replaces the last one in the copy gate's memory: private, or not.
        privateFieldAt = if (engine.privateField) System.currentTimeMillis() else 0L
    }
    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting || !inputViewOpen) inputViewEpochs++
        if (!inputViewOpen) engine.shownAgain()
        inputViewOpen = true
        val restartWord = typingRestart
        typingRestart = false
        val sameBox = boxRestart && restarting
        boxRestart = false
        matchNavigationBar()
        if (checkLock()) view?.closeMenu(configure = false)
        watchLock(true)
        clipKeeper.opened()
        expireClips()
        watchScreenshots(true)
        updateScreenshotOffer()
        // A subtype or lab change may have arrived while no view existed: it shows the right one.
        if (voiceOnly()) collapsed = false
        val kind = barKind()
        if (themeStale() || kind != bar?.collapsed || (kind == null && view == null)) setInputView(inputView())
        bar?.takeIf { it.collapsed }?.let {
            // The collapsed bar stays idle in a new field until its Hox key is tapped.
            it.status(capture.phase, barText(capture.phase))
            viewing = true; watchClipboard()
            return
        }
        if (bar != null) {
            // A restart after the bar asked to leave (text inserted, or Android's picker standing in for a
            // switch) keeps it idle instead of recording the same field again.
            if (VoiceOnly.startsOnShow(restarting, left)) beginVoice()
            else bar?.status(SpeechPhase.Idle, barText(SpeechPhase.Idle))
            viewing = true
            return
        }
        // Settings › Keyboard › Height or Labs › Keyboard › Key colors changed while a dictation ran: the new keys
        // now, before they show. Labs › Keyboard › Hardware keyboard's lab may have changed too: the strip or the keys.
        if (view?.sized(feedback.height) == false || view?.colored(feedback.drawnKeyColor) == false ||
            (view != null && view?.compact != hardwareStrip())) setInputView(inputView())
        if (!sameBox) view?.cancelGestures() else if (!restartWord) view?.dropDeleteSlide()
        // Another type in the same box: back to its keys, as a new field opens (configureTyping draws them).
        if (typeChanged) view?.closeMenu(configure = false)
        engine.configureTyping(keepWord = restartWord)
        view?.status(capture.phase, idleHint())
        // Hox Preview's update line (Play builds have none); never in a password field.
        Updates.keyboardShown(this, engine.secure) { view?.notice(it) }
        if (BuildConfig.DIAGNOSTICS) Diagnostics.keyboardShown(this, info.packageName, engine.secure) { view?.notice(it) }
        viewing = true
        watchClipboard()
        offerKept()
        showInlineResponse()
    }
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
                                   candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        engine.updateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd)
    }

    // Android 11's inline autofill suggestions (Labs › Keyboard › Password manager suggestions): the
    // service builds the chips and fills the field when one is tapped; Hox asks for them and lays
    // them out, and never reads one. Off, no request is made, so the system's own autofill dropdown
    // is exactly as before.
    //
    // Android itself matches an answer to the field: it asks before onStartInput, once for several fields of a
    // screen (a login's name, then its password), and sends an answer only while its field has the keyboard.
    // So Hox keeps no field of its own for a request: the last answer is the open field's.
    /** One answer and its drawn chips. Android draws each chip only once and throws on a second try, so the views
     * are kept for as long as the answer is: the keyboard closed and opened again on the same field shows the same ones. */
    private class InlineAnswer(val response: InlineSuggestionsResponse) {
        val views = arrayOfNulls<View>(response.inlineSuggestions.size)
        /** How many of [views] Android has answered for, with a chip or without one. */
        var landed = 0
        var asked = false
        /** The row shows what it has: every chip landed, or the last ones took too long. */
        var ready = false
    }
    /** The open field's last answer. Hiding the keyboard keeps it; another field drops it. */
    private var inlineAnswer: InlineAnswer? = null
    /** The strip's inline chips are taken down but the field's answer is kept, so a response that raced
     * view creation, a rotation or another temporary hide can still appear when the view is back. */
    private fun hideInline() { view?.inlineSuggestions(emptyList(), emptyList()) }
    /** The field's chips and its answer both go: another field has the keyboard, or the setting went off. */
    private fun invalidateInline() {
        inlineAnswer = null
        hideInline()
    }
    /** Password manager suggestions changed: off clears the field's chips at once; on restarts the open field's
     * input ([restart]), because Android asks for a field's chips once per field and the setting was off when it
     * asked. */
    internal fun passwordManagerSuggestionsChanged(restart: () -> Unit) {
        invalidateInline()
        if (feedback.passwordManagerSuggestions) restart()
    }
    /** Lays out the answer that belongs to the field open now, once its strip exists. */
    private fun showInlineResponse() {
        val answer = inlineAnswer ?: return
        val suggestions = answer.response.inlineSuggestions
        if (suggestions.isEmpty()) { hideInline(); return }
        if (!answer.asked) {
            answer.asked = true
            val size = Size(ViewGroup.LayoutParams.WRAP_CONTENT,
                InlineAutofill.chipHeight(inlineStripPx(), resources.displayMetrics.density))
            suggestions.forEachIndexed { index, suggestion ->
                suggestion.inflate(this, size, mainExecutor) { content ->
                    answer.views[index] = content
                    answer.landed++
                    if (answer.landed == suggestions.size) answer.ready = true
                    placeInline(answer)
                }
            }
            // The row appears whole, not chip by chip; one that never lands cannot hold back the rest.
            main.postDelayed({ answer.ready = true; placeInline(answer) }, InlineAutofill.TOGETHER_MS)
        }
        placeInline(answer)
    }
    /** [answer]'s chips on the strip, once they are ready and as long as no newer answer replaced it. */
    private fun placeInline(answer: InlineAnswer) {
        if (answer !== inlineAnswer || !answer.ready) return
        val split = InlineAutofill.split(answer.response.inlineSuggestions.map { it.info.isPinned })
        view?.inlineSuggestions(split.unpinned.mapNotNull { answer.views[it] }, split.pinned.mapNotNull { answer.views[it] })
    }
    /** Android draws the chips only for a keyboard window that has been laid out once, and asks for them before the
     * first show of a new process: the login screen open after a start, an update or a crash had none at all. The
     * window is added as soon as Android allows one and taken down again before it draws, as Android itself leaves
     * it between two showings. */
    private fun attachWindow() {
        val w = window ?: return
        if (windowReady()) return
        try { w.show(); w.hide() } catch (_: RuntimeException) { /* No window token yet: the chips wait for another field. */ }
    }
    private fun windowReady() = window?.window?.decorView?.isAttachedToWindow == true
    private fun wantsInline() = feedback.passwordManagerSuggestions && barKind() == null
    /** The app of the field being started while its name is kept from Android, see [HexInputMethod.startInput]. */
    private var heldPackage: String? = null
    override fun onCreateInputMethodInterface(): AbstractInputMethodImpl = HexInputMethod().also { methodInterface = it }
    /** The framework's input-method interface, kept so a settings change can restart the open field's input. */
    private var methodInterface: HexInputMethod? = null
    private inner class HexInputMethod : InputMethodImpl() {
        override fun attachToken(token: IBinder) {
            super.attachToken(token)
            if (wantsInline()) attachWindow()
        }
        /** A new process gets its first field a frame before its window is laid out. Android asks for chips when the
         * field's app and id match the login screen's, so the app is left out of this first start and given by a
         * restart of the same field once the window is ready: the question then comes when chips can be drawn. */
        override fun startInput(ic: InputConnection?, attribute: EditorInfo) {
            val decor = window?.window?.decorView
            if (decor == null || windowReady() || !wantsInline()) return super.startInput(ic, attribute)
            heldPackage = attribute.packageName
            attribute.packageName = null
            super.startInput(ic, attribute)
            decor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    v.post {
                        // Only while that very field is still the one being typed in.
                        if (currentInputStarted && currentInputBinding != null && currentInputEditorInfo === attribute)
                            restartInput(ic, attribute)
                    }
                }
                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }
    /** The strip's height in px for this orientation: chips are sized to fit inside it. */
    private fun inlineStripPx(): Int = ((if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        KeyboardMetrics.STRIP_LANDSCAPE else KeyboardMetrics.STRIP) * resources.displayMetrics.density).roundToInt()
    // The androidx inline style builders are restricted to the library, yet every working keyboard
    // (HeliBoard and FlorisBoard, whose public source is in refs/) must use them so managers draw themed chips.
    @SuppressLint("RestrictedApi")
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        // The voice-only bar has no strip to show chips in: asking would put Android in inline mode
        // where nothing shows them, so the system's own autofill UI would never appear either.
        if (!feedback.passwordManagerSuggestions || barKind() != null) return null
        // Chips asked for before that first layout could never be drawn: Android's own list may then show instead.
        if (!windowReady()) return null
        val density = resources.displayMetrics.density
        val heights = InlineAutofill.chipHeights(inlineStripPx(), density)
        // The Hox key and the menu key keep their places beside the chips.
        val tools = ((KeyboardMetrics.SIDE * 2 + KeyboardMetrics.HEX_KEY + 40) * density).roundToInt()
        val widths = InlineAutofill.chipWidths(resources.displayMetrics.widthPixels, tools, density)
        // Password managers draw their own chip only when the style bundle carries the androidx
        // UiVersions they know. Everything is set to look like the strip's own chips (Copied, Undo dictation): their
        // height, colour, 14 dp medium text and side padding, all in dp as the strip's other words. The manager's
        // process draws the chip, so the font is the phone's and not Hox's Inter.
        // No vertical padding: a title beside a subtitle exactly fills the strip-height chip, which a
        // 4 dp padding made the managers grow past. A chip that is an icon alone is flat like the strip's tools beside
        // it; its background is still set, because without one some managers draw a white pill.
        fun px(dp: Int) = (dp * density).roundToInt()
        val icon = px(20)
        val chip = ViewStyle.Builder()
            .setBackground(Icon.createWithResource(this, R.drawable.autofill_chip).setTint(getColor(R.color.key)))
            .setPadding(px(12), 0, px(12), 0).build()
        val singleIconChip = ViewStyle.Builder().setBackgroundColor(Color.TRANSPARENT)
            .setPadding(px(5), 0, px(5), 0).build()
        // Managers send icons of any size (an entry's at 24 dp, their app's own at 48 dp or more): CENTER cut those to
        // the middle, CENTER_INSIDE shrinks them whole.
        val icons = ImageViewStyle.Builder().setScaleType(ImageView.ScaleType.CENTER_INSIDE)
            .setMaxWidth(icon).setMaxHeight(icon).setLayoutMargin(0, 0, 0, 0).build()
        val style = InlineSuggestionUi.newStyleBuilder()
            .setChipStyle(chip)
            .setSingleIconChipStyle(singleIconChip)
            .setStartIconStyle(icons)
            .setEndIconStyle(icons)
            .setTitleStyle(TextViewStyle.Builder().setTextColor(getColor(R.color.ink))
                .setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f).setTypeface("sans-serif-medium", Typeface.NORMAL).build())
            .setSubtitleStyle(TextViewStyle.Builder().setTextColor(getColor(R.color.quiet))
                .setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f).setLayoutMargin(px(2), 0, px(2), 0).build())
            .build()
        val styles = UiVersions.newStylesBuilder().addStyle(style).build()
        // HeliBoard sends three because some password managers index past the first; Proton Pass does.
        val specs = List(InlineAutofill.SPECS) {
            InlinePresentationSpec.Builder(Size(widths.first, heights.first), Size(widths.last, heights.last))
                .setStyle(styles).build()
        }
        return InlineSuggestionsRequest.Builder(specs)
            .setMaxSuggestionCount(InlineAutofill.MAX)
            .build()
    }
    /** The service's answer. A tap lets Android fill the field; Hox never reads a login, a code or
     * a card. The unpinned chips fill the scrolling row and the pinned ones sit at its edge. */
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!feedback.passwordManagerSuggestions || barKind() != null) return false
        inlineAnswer = InlineAnswer(response)
        showInlineResponse()
        return true
    }

    /** The strip's Paste tool: the editor's own paste, so Hox never reads the clipboard itself. */
    internal fun pasteClipboard() {
        // The editor performs its own paste: even in a password field Hox itself still reads no clipboard text.
        if (EditorPaste.clipboard(inputTarget, engine.keyEventOnly)) engine.pasted()
    }
    /** The strip's Settings tool: Hox opens on its Keyboard page, not Home. */
    internal fun openKeyboardSettings() = startActivity(Intent(this, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_KEYBOARD)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    /** The Clipboard panel's grant hint opens the settings page where the photo permission can be requested. */
    internal fun openClipboardSettings() = startActivity(Intent(this, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_CLIPBOARD)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    /** The strip's "No speech model yet" hint opens the page that downloads one. */
    internal fun openSpeechModels() = startActivity(Intent(this, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_SPEECH_MODELS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
    /** The strip's microphone hint opens setup's step that asks for the permission. */
    internal fun openMicrophone() = startActivity(Intent(this, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_PAGE, MainActivity.PAGE_MICROPHONE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))

    /** Settings › Keyboard › Height changed: the keys are built again at the new size, at once unless a
     * dictation is running (its bar stays until it ends; the next time the keyboard opens has them). */
    private fun resize() {
        val old = view ?: return
        if (old.sized(feedback.height) || capture.phase != SpeechPhase.Idle) return
        old.cancelGestures(); old.reset()
        setInputView(inputView())
        if (isInputViewShown) {
            engine.configureTyping(keepWord = true); view?.status(capture.phase, idleHint())
            viewing = true; watchClipboard()
        }
    }

    internal fun nextIme() {
        capture.cancel()
        if (!switchToNextInputMethod(false)) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
    /** Whether a model that runs is on the phone now, from the files themselves: the note must not invite a dictation
     * that can only fail. Every dictation re-reads these, so a download that finishes mid-field is seen at once. */
    private fun modelCanDictate() = canDictateNow(this)

    private fun idleHint() = getString(keyboardIdleHint(engine.secure,
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
        modelCanDictate(), compactShown, moxOff = !preferences.mox))
    // Labs › Keyboard › Learn new words: what this process added, touched only on the words thread.
    private val added = HashSet<String>()
    /** Labs › Keyboard › Learn new words: [word] joins Android's personal dictionary off the main thread (the content
     * observer then reads it back), and the strip says so until typing starts; a tap on the line takes it out again. */
    private fun learnWord(word: String, language: String) {
        words.execute {
            // The same word kept twice before the dictionary is read back (its chip tapped again) is added once.
            val key = "$language:${word.lowercase()}"
            if (!added.add(key)) return@execute
            if (!PersonalDictionary.add(this, word, language)) { added.remove(key); return@execute }
            main.post {
                // Another notice (Hox Preview's update line) keeps the line, and this one gives the strip back to its
                // suggestions after a few seconds if no key took it away first.
                val strip = view ?: return@post
                if (strip.shownNotice != null) return@post
                val note = StripNotice(getString(R.string.keyboard_note_learned, word), getString(R.string.keyboard_note_dismiss),
                    tap = { words.execute { PersonalDictionary.remove(contentResolver, word, language); added.remove(key) } },
                    dismiss = {})
                strip.notice(note)
                main.postDelayed({ if (view?.shownNotice === note) view?.notice(null) }, LEARNED_NOTICE_MS)
            }
        }
    }
    /** A swipe in a dictation language without a typing model types nothing: the strip names the language until typing
     * starts, a tap or its ✕ (in place of Hox Preview's update line, which comes back in the next field). */
    private fun swipeUnavailable() {
        val language = swipeUnreadableIn(feedback.layout, preferences.spoken) ?: return
        view?.notice(StripNotice(getString(R.string.keyboard_note_swipe, language), getString(R.string.keyboard_note_dismiss),
            tap = {}, dismiss = {}))
    }
    internal fun beginSpeech(): Boolean {
        if (engine.secure || currentInputConnection == null || !capture.canStart ||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !modelCanDictate()) {
            val hint = idleHint()
            // Why this tap can't dictate, when the hint says so: it shows over whatever else the strip offers.
            if (capture.phase == SpeechPhase.Idle && hint in listOf(R.string.keyboard_hint_password, R.string.keyboard_hint_microphone,
                    R.string.keyboard_hint_no_model, R.string.keyboard_hint_mox_off).map(::getString)) view?.answer(hint)
            else view?.status(capture.phase, hint)
            return false
        }
        engine.clearForDictation()
        capture.start(preferences.options(nextEnglish), field.current)
        nextEnglish = null
        return true
    }
    internal fun toggleSpeech() = when (capture.phase) {
        // A dictation may start while the one before still transcribes; texts go in in order.
        SpeechPhase.Idle, SpeechPhase.Transcribing -> { beginSpeech(); Unit }
        SpeechPhase.Opening, SpeechPhase.Listening -> finishSpeech()
    }
    internal fun finishSpeech() {
        if (capture.phase == SpeechPhase.Listening || capture.phase == SpeechPhase.Opening) capture.finish()
    }
    internal fun cancelSpeech() = capture.cancelLatest()

    /** The bar records as it appears, with [beginSpeech]'s guards: a field or microphone that can't dictate
     * says why in the bar, which keeps its ✕ to go back. */
    private fun beginVoice() {
        val voice = bar ?: return
        voice.removeCallbacks(pendingLeave)
        left = false
        val blocked = when {
            engine.secure -> getString(R.string.keyboard_hint_password)
            currentInputConnection == null -> getString(R.string.voice_only_unavailable)
            !capture.canStart -> getString(R.string.keyboard_note_microphone)
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                getString(R.string.keyboard_hint_microphone)
            !modelCanDictate() -> getString(noModelNote(this))
            else -> null
        }
        if (blocked != null) { voice.status(SpeechPhase.Idle, blocked); return }
        engine.clearForDictation()
        capture.start(preferences.options(nextEnglish), field.current)
        nextEnglish = null
    }
    /** The bar's ✓: insert a kept dictation the voice bar offers, finish the one recording, or start one again after
     * a blocked or failed start. */
    private fun tapVoice() {
        val voice = bar ?: return
        val waiting = kept?.takeIf(::offerable)
        if (capture.phase == SpeechPhase.Idle && VoiceOnly.insertsKeptOnTap(voice.collapsed, waiting != null)) {
            insertKept(waiting ?: return)
            return
        }
        when (capture.phase) {
            SpeechPhase.Idle -> beginVoice()
            SpeechPhase.Opening, SpeechPhase.Listening -> finishSpeech()
            SpeechPhase.Transcribing -> Unit
        }
    }
    /** Labs › Keyboard › Voice bar from the Hox menu: the menu's Voice only collapses the keys into the bar in this
     * field; the text, the cursor and the field stay, as does a dictation still transcribing. */
    internal fun collapseKeys() {
        if (!feedback.voiceBarFromMenu || engine.secure) return
        collapsed = true
        modeChanged(keepDictation = true)
    }
    /** The collapsed bar's Show keyboard: the keys again in the same field. A recording finishes as with ✓, so what
     * was said still goes in. */
    private fun expandKeys() {
        finishSpeech()
        collapsed = false
        modeChanged(keepDictation = true)
    }
    /** The bar's ✕: always leaves, even when an automatic leave only opened Android's picker. The collapsed bar's
     * first key is Show keyboard instead. */
    private fun cancelVoiceOnly() {
        if (bar?.collapsed == true) { expandKeys(); return }
        cancelSpeech()
        left = false
        leaveVoiceOnly()
    }
    /** The bar is done: back to the keyboard that opened it, or Android's picker when there is none. A picker
     * is not a leave (Hox is still up), so only ✕ asks again; its note never does. */
    private fun leaveVoiceOnly() {
        // The collapsed bar is the full keyboard's own: it stays, idle, for the next dictation.
        if (left || bar == null || bar?.collapsed == true || !isInputViewShown) return
        left = true
        bar?.removeCallbacks(pendingLeave)
        if (!switchToPreviousInputMethod()) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }
    private var pendingSpeechNote: String? = null
    private fun showStatus(phase: SpeechPhase, note: String?) {
        // Hands-free dictation can outlast the display timeout; a hidden IME would cancel it.
        window?.window.keepAwake(phase)
        val effective = note ?: if (phase == SpeechPhase.Idle) pendingSpeechNote.also { pendingSpeechNote = null } else null
        // A dictation that failed because no model can run says so, with the next action, not "try again".
        val spoken = if (effective == "Couldn’t transcribe. Try again." && !modelCanDictate())
            getString(noModelNote(this)) else speechNote(effective)
        val voice = bar
        if (voice != null) {
            voice.status(phase, spoken ?: barText(phase), note = spoken != null)
            if (voice.collapsed) return
            // A failed dictation says so for a moment before the keyboard comes back, unless its text
            // already went back: the recording limit inserts and then adds that note.
            if (spoken != null && phase == SpeechPhase.Idle && !left) {
                voice.removeCallbacks(pendingLeave)
                // A note over a kept dictation gives way to the bar's line, not to leaving: the text waits there.
                if (kept?.let(::offerable) == true)
                    voice.postDelayed({ if (bar === voice && capture.phase == SpeechPhase.Idle)
                        voice.status(SpeechPhase.Idle, barText(SpeechPhase.Idle)) }, VOICE_NOTE_MS)
                else voice.postDelayed(pendingLeave, VOICE_NOTE_MS)
            }
            return
        }
        view?.status(phase, spoken ?: idleHint(), effective != null)
    }
    /** The bar's line for [phase] when there is no note. */
    private fun barText(phase: SpeechPhase) = getString(when (phase) {
        SpeechPhase.Opening, SpeechPhase.Listening -> R.string.voice_only_listening
        SpeechPhase.Transcribing -> R.string.keyboard_transcribing
        SpeechPhase.Idle -> when {
            kept?.let(::offerable) == true -> when {
                kept?.doubtful == true ->
                    if (bar?.collapsed == true) R.string.voice_bar_doubtful else R.string.voice_only_doubtful
                bar?.collapsed == true -> R.string.voice_bar_kept
                else -> R.string.voice_only_kept
            }
            bar?.collapsed != true -> R.string.voice_only_hint
            else -> R.string.voice_bar_hint
        }
    })
    private fun showLevel(level: Float) {
        bar?.setLevel(level); view?.setLevel(level)
    }
    /** A dictation's text, for the field it was spoken in ([spokenIn]): typed there even with the keyboard hidden, or
     * kept when that field is gone. A whole dictation that is a voice editing command edits the field instead —
     * the decision is made on the raw recognised words ([heard]), before cleanup and styling, and the command's
     * words are never typed. Settings › Dictation › Edit by voice off ([SpeechOptions.voiceEdit]): the match is
     * never made, and the words are typed like any other dictation, with their normal cleanup. */
    private fun commitSpeech(text: String, heard: String, options: SpeechOptions, spokenIn: Int) {
        val command = if (options.voiceEdit)
            VoiceCommands.match(heard, options.spoken.code, options.style == Style.Verbatim) else null
        if (command != null) {
            // A password field is never read or edited; a field that went away has no cursor to edit. Either
            // way the strip says so, and so it does when the command had nothing to do: a command must not
            // vanish in silence.
            val result = if (field.takes(spokenIn, currentInputConnection != null, engine.secure))
                engine.voiceCommand(command, options.spoken.code)
            else VoiceCommandResult.Unavailable
            when (result) {
                VoiceCommandResult.Unavailable -> voiceCommandNote()
                VoiceCommandResult.Nothing -> voiceCommandNote(getString(R.string.keyboard_note_voice_edit_nothing))
                VoiceCommandResult.Ran -> {}
            }
            return
        }
        commitResult(text, heard, options, spokenIn, doubtful = false)
    }

    /** A dictation Hox is not sure it heard (the speech package's doubt rule): not typed and not lost, but kept and
     * offered in the same field like a kept dictation, with its own note. Nothing learns from the text before a
     * tap inserts it, and it is never run as a voice editing command: noise must not delete or select anything. */
    private fun commitDoubtful(text: String, heard: String, options: SpeechOptions, spokenIn: Int) =
        commitResult(text, heard, options, spokenIn, doubtful = true)

    private fun commitResult(text: String, heard: String, options: SpeechOptions, spokenIn: Int, doubtful: Boolean) {
        val inserted = if (!doubtful && field.takes(spokenIn, currentInputConnection != null, engine.secure)) insertSpoken(text, heard, options, spokenIn)
        else { keep(text, heard, options, field.appOf(spokenIn), spokenIn, doubtful); false }
        // A kept dictation (or a drop note) stays in the bar instead of leaving unseen to expire.
        if (pendingSpeechNote == null && VoiceOnly.leavesAfterDictation(inserted, kept?.let(::offerable) == true)) leaveVoiceOnly()
    }

    /** A voice editing command that could not run or had nothing to do: nothing is deleted and the strip
     * says so, in the same note style as dictation's own notes. [note] is the line to show — the blocked
     * text for a field Hox can't edit (a password, a text that can't be read, a field that went away while
     * the command was spoken), or the nothing-to-do line for a command that found nothing to do. */
    private fun voiceCommandNote(note: String = getString(R.string.keyboard_note_voice_edit_blocked)) {
        pendingSpeechNote = note
        showStatus(capture.phase, note)
    }
    private fun insertSpoken(text: String, heard: String, options: SpeechOptions, spokenIn: Int = field.current,
                             keepOnFailure: Boolean = true): Boolean {
        // Read now, so a toggle or text changed while it transcribed applies to this dictation. Hox's own
        // fields, such as Settings' practice box, never get the signature.
        val own = currentInputEditorInfo?.packageName == packageName
        val signed = if (own) null else Signature.append(text, preferences.signatureText, preferences.signature,
            preferences.signatureSameLine)
        val inserted = engine.insertDictation(signed ?: text, if (options.translate) "en" else options.spoken.code, signed != null,
            heard, options.learnFixes && preferences.learnFixes && !options.translate)
        // An editor that took none of it (rejects every way in): the text is kept for the strip or bar to offer, not lost.
        if (!inserted && keepOnFailure) keep(text, heard, options, currentInputEditorInfo?.packageName, spokenIn)
        return inserted
    }

    private var heldNotice: StripNotice? = null
    /** A dictation's audio [MicCapture] holds for a few seconds: the strip offers one more try in its field. Where
     * that can't be offered (the voice bar has no strip), it is dropped at once. */
    private fun offerHeld(why: Held?, spokenIn: Int) {
        val stale = heldNotice
        heldNotice = null
        if (stale != null && view?.shownNotice === stale) view?.notice(null)
        if (why == null) return
        val strip = view
        if (strip == null || bar != null || !isInputViewShown || !modelCanDictate() ||
            !field.takes(spokenIn, currentInputConnection != null, engine.secure)) { capture.forgetHeld(); return }
        val line = if (why == Held.Failed) R.string.keyboard_retry else R.string.keyboard_discarded
        val notice = StripNotice(getString(line), getString(R.string.keyboard_note_dismiss),
            tap = {
                if (field.takes(spokenIn, currentInputConnection != null, engine.secure)) {
                    engine.clearForDictation()
                    capture.resume()
                } else capture.forgetHeld()
            },
            dismiss = { capture.forgetHeld() })
        // A failure's own note would cover the offer, which says the same.
        if (capture.phase == SpeechPhase.Idle) strip.status(capture.phase, idleHint(), false)
        heldNotice = notice
        strip.notice(notice)
    }

    /** A dictation whose field went away, held in memory only for [KEPT_MS], never written to disk, the clipboard or a
     * log. The strip offers it in a field of the same app (or the exact same live field when the app has no package
     * name) that isn't a password one; it survives hides and rotations until inserted, dismissed, or after [KEPT_MS].
     * Several join in the order they were spoken. */
    private class Kept(val text: String, val heard: String, val options: SpeechOptions, val app: String?, val spokenIn: Int,
                       val doubtful: Boolean = false) {
        var offered = false
    }
    private var kept: Kept? = null
    private var keptNotice: StripNotice? = null
    private val main = Handler(Looper.getMainLooper())
    private val forgetKept = Runnable { dropKept() }
    private fun matchesKept(waiting: Kept): Boolean = if (waiting.app != null)
        DictationField.offersKept(waiting.app, currentInputEditorInfo?.packageName, engine.secure)
    else field.takes(waiting.spokenIn, currentInputConnection != null, engine.secure)
    private fun keep(text: String, heard: String, options: SpeechOptions, app: String?, spokenIn: Int, doubtful: Boolean = false) {
        if (app == null && !field.takes(spokenIn, currentInputConnection != null, engine.secure)) {
            HexProblems.record(this, ProblemArea.Dictation, ProblemLevel.Warn, "dictation_dropped_unknown_package")
            val note = getString(R.string.keyboard_note_not_inserted)
            pendingSpeechNote = note
            showStatus(capture.phase, note)
            return
        }
        val earlier = kept?.takeIf {
            if (app != null) it.app == app else it.app == null && it.spokenIn == spokenIn
        }
        val stale = keptNotice
        if (stale != null && view?.shownNotice === stale) { view?.notice(null); keptNotice = null }
        // A doubtful part keeps the joined offer doubtful: the note must cover every word it offers.
        kept = Kept(earlier?.let { it.text + " " + text } ?: text, earlier?.let { it.heard + " " + heard } ?: heard,
            options, app, spokenIn, doubtful || earlier?.doubtful == true)
        main.removeCallbacks(forgetKept)
        main.postDelayed(forgetKept, KEPT_MS)
        offerKept()
    }
    private fun offerable(waiting: Kept) = !waiting.offered && isInputViewShown && currentInputConnection != null && matchesKept(waiting)
    private fun offerKept() {
        val waiting = kept ?: return
        if (!offerable(waiting)) return
        // A bar has no strip: its line says a dictation waits, and its own key offers it.
        val voice = bar
        if (voice != null) { if (capture.phase == SpeechPhase.Idle) voice.status(SpeechPhase.Idle, barText(SpeechPhase.Idle)); return }
        val strip = view ?: return
        waiting.offered = true
        val notice = StripNotice(getString(if (waiting.doubtful) R.string.keyboard_doubtful else R.string.keyboard_kept),
            getString(R.string.keyboard_kept_discard),
            tap = { insertKept(waiting) }, dismiss = { dropKept() })
        keptNotice = notice
        strip.notice(notice)
    }
    private fun insertKept(waiting: Kept) {
        if (kept !== waiting) return
        if (currentInputConnection == null || !matchesKept(waiting)) {
            waiting.offered = false
            keptNotice = null
            return
        }
        if (insertSpoken(waiting.text, waiting.heard, waiting.options, waiting.spokenIn, keepOnFailure = false)) {
            if (kept === waiting) dropKept()
            leaveVoiceOnly()
        } else if (kept === waiting) {
            waiting.offered = false
            keptNotice = null
            offerKept()
        }
    }
    private fun dropKept() {
        val had = kept != null
        val stale = keptNotice
        kept = null; keptNotice = null; main.removeCallbacks(forgetKept)
        if (stale != null && view?.shownNotice === stale) view?.notice(null)
        // A bar's "dictation waiting" line goes with it.
        val voice = bar
        if (had && voice != null && capture.phase == SpeechPhase.Idle) voice.status(SpeechPhase.Idle, barText(SpeechPhase.Idle))
    }
    /** The keyboard goes away. Hidden with its field still there (an app hiding it, Back), a recording stops as with ✓
     * and its text still goes into that field; with the field gone ([fieldGone]), it stops the same way and its text is
     * kept to offer, never typed into another field. Either way the microphone closes now. A kept dictation stays in
     * memory until inserted, dismissed or expired, and is offered again on the next eligible showing. */
    private fun leaveEditor(fieldGone: Boolean) {
        bar?.removeCallbacks(pendingLeave)
        pendingSpeechNote = null
        viewing = false; watchClipboard()
        taken.clear()
        if (fieldGone) invalidateInline() else hideInline()
        view?.reset(); view?.cancelGestures(); engine.leave(); nextEnglish = null
        capture.forgetHeld()
        if (fieldGone) capture.leave() else finishSpeech()
        if (fieldGone && kept?.app == null) dropKept()
        else if (kept?.offered == true) {
            kept?.offered = false
            val stale = keptNotice
            keptNotice = null
            if (stale != null && view?.shownNotice === stale) view?.notice(null)
        }
    }
    // Labs › Keyboard › Emoji search: Back while it is open leaves the search and the panel for the letters, typing into
    // the field again, instead of hiding the keyboard. Android 13 and later deliver Back to the keyboard's window as a
    // back callback, held only while the search is open; Android 12 sends the key.
    private fun leaveEmojiSearch() { view?.closeEmoji(); engine.letters() }
    private val searchBack: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        android.window.OnBackInvokedCallback { leaveEmojiSearch() } else null
    /** Whether [searchBack] is registered now, so a reconcile never unregisters what was never registered. */
    private var searchBackRegistered = false
    internal fun emojiSearchOpen(open: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = searchBack as android.window.OnBackInvokedCallback
        val dispatcher = window?.onBackInvokedDispatcher ?: return
        if (open) {
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
            searchBackRegistered = true
        } else if (searchBackRegistered) {
            dispatcher.unregisterOnBackInvokedCallback(callback)
            searchBackRegistered = false
        }
    }
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && view?.searchingEmoji == true) { event.startTracking(); return true }
        // Labs › Keyboard › Hardware keyboard: Ctrl+Space dictates and, in a field Hox can correct, letters, spaces and
        // marks are typed through its own model; every other key stays the app's. The lab off, no key is looked at.
        if (keysOfHardwareKeyboard()) {
            when (HardwareKeyboard.action(keyCode, event.metaState, event.unicodeChar)) {
                HardwareKeyboard.Action.Dictate -> {
                    if (event.repeatCount == 0) toggleSpeech()
                    taken.add(keyCode); return true
                }
                HardwareKeyboard.Action.Delete -> if (typesHardwareKeys()) {
                    engine.hardwareBackspace()
                    taken.add(keyCode); return true
                }
                HardwareKeyboard.Action.Finish -> if (engine.hardwareFinish()) {
                    taken.add(keyCode); return true
                }
                HardwareKeyboard.Action.Type -> if (typesHardwareKeys()) {
                    val char = event.unicodeChar.toChar()
                    val typed = when {
                        char.isLetter() -> engine.hardwareLetter(char.toString())
                        // A quote inside a word joins it, as the keys' own quote does.
                        char == '\'' || char == '"' -> engine.quote(char)
                        else -> engine.type(char.toString())
                    }
                    if (typed) { taken.add(keyCode); return true }
                }
                HardwareKeyboard.Action.Pass -> Unit
            }
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && view?.searchingEmoji == true) {
            if (event.isTracking && !event.isCanceled) leaveEmojiSearch()
            return true
        }
        if (taken.remove(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }
    /** A physical keyboard is attached and Labs › Keyboard › Hardware keyboard is on: its keys are Hox's to read. */
    private fun keysOfHardwareKeyboard(): Boolean = feedback.hardwareKeyboard &&
        HardwareKeyboard.attached(resources.configuration.keyboard)
    /** Whether Hox types a physical key into the editor itself: a field the model reads words and corrections for, and
     * never under the voice bar, which has no text to type into. */
    private fun typesHardwareKeys() = bar == null && (engine.hardwareTyping || engine.emojiQuery != null)
    override fun onFinishInputView(finishingInput: Boolean) {
        if (inputViewEpochs > 0) inputViewEpochs--
        if (inputViewEpochs == 0) {
            inputViewOpen = false
            watchScreenshots(false)
            watchLock(false)
            leaveEditor(finishingInput)
            notePrivateFieldLeft()
        }
        super.onFinishInputView(finishingInput)
    }
    override fun onFinishInput() {
        if (inputEpochs > 0) inputEpochs--
        if (inputEpochs == 0) {
            inputOpen = false
            typingRestart = false
            field.finished(); fieldPackage = null; fieldId = 0
            // The inline answer stays: a late finish from an old connection can land after the next field's answer.
            // The next start drops it when it is another field.
            leaveEditor(fieldGone = true); notePrivateFieldLeft(); inField = false
        }
        super.onFinishInput()
    }
    // The keyboard dismissed: the next showing has its keys again (Labs › Keyboard › Voice bar from the Hox menu), or
    // the bar with Labs › Keyboard › Open as the voice bar on. This is the window's own callback, not a per-field one,
    // so it always ends collection even if a finish epoch was lost.
    override fun onWindowHidden() {
        inputViewEpochs = 0; inputViewOpen = false
        notePrivateFieldLeft()
        watchScreenshots(false); watchLock(false); leaveEditor(fieldGone = false); collapsed = opensCollapsed(); super.onWindowHidden()
        releaseSounds()
    }
    // The speech model is HexApplication's to give back.
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!isInputViewShown) releaseSounds()
        // The late-correction model is small and loads fast: gone whenever the process is in the background.
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) LateFixerHost.get(this)?.release()
    }
    override fun onDestroy() {
        destroyed = true
        dropKept()
        TypeModel.unlisten(typeModelChanged)
        LateFixerHost.get(this)?.release()
        getSharedPreferences("typing", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(typingChanged)
        KeyClick.release()
        contentResolver.unregisterContentObserver(dictionaryChanged); words.shutdownNow(); media.shutdownNow(); mediaCopy.shutdownNow(); typingPacks.shutdownNow()
        viewing = false; watchClipboard(); watchScreenshots(false); watchLock(false)
        clipKeeper.stop()
        ClipboardHistory.flush()
        ClipboardHistory.changed = null; expiry.removeCallbacks(expire); awaitExpiry(false)
        bar?.removeCallbacks(pendingLeave)
        invalidateInline()
        view?.cancelGestures(); view = null; bar = null; engine.surface = null; capture.close(); super.onDestroy()
    }

    private companion object {
        /** A failed voice-only dictation's note stays this long before the keyboard comes back. */
        const val VOICE_NOTE_MS = 1_200L
        /** How long MediaStore changes settle before the screenshot query runs again. */
        const val SCREENSHOT_SETTLE_MS = 400L
        /** One fallback retry for a row first seen with IS_PENDING=1; finalization normally notifies MediaStore. */
        const val SCREENSHOT_PENDING_RETRY_MS = 500L
        /** Bounded opening looks at 1.2, 3.2 and 8.2 seconds for HyperOS rows no notification can catch. */
        val SCREENSHOT_OPEN_RETRY_MS = longArrayOf(1_200L, 3_200L, 8_200L)
        /** Where the screenshot history collection remembers how far it got (DATE_ADDED seconds, no paths). */
        const val SCREENSHOT_PREFS = "screenshot_history"
        const val COLLECTED_UP_TO = "collected_up_to"
        /** How long a dictation whose field went away waits, in memory only, to be offered. */
        const val KEPT_MS = 120_000L
        /** Labs › Keyboard › Learn new words' line gives the strip back after this long. */
        const val LEARNED_NOTICE_MS = 4_000L
    }
}
