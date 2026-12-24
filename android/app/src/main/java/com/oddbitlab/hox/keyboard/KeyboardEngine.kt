package com.oddbitlab.hox.keyboard

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import java.util.concurrent.Executor
import com.oddbitlab.hox.speech.DictationEdit
import com.oddbitlab.hox.speech.DictationEdits
import com.oddbitlab.hox.speech.DictationText
import com.oddbitlab.hox.speech.FrenchSpacing
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.SpokenPunctuation
import com.oddbitlab.hox.speech.SpokenText
import com.oddbitlab.hox.speech.VoiceCommand
import com.oddbitlab.hox.typing.AdaptiveTouch
import com.oddbitlab.hox.typing.Correction
import com.oddbitlab.hox.typing.EmojiText
import com.oddbitlab.hox.typing.FastTaps
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.LateQuestion
import com.oddbitlab.hox.typing.LateSearch
import com.oddbitlab.hox.typing.LateWords
import com.oddbitlab.hox.typing.LearnedWords
import com.oddbitlab.hox.typing.PendingKeep
import com.oddbitlab.hox.typing.PersonalWords
import com.oddbitlab.hox.typing.SmartQuotes
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.SwipeReader
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.typing.TypingLanguages
import com.oddbitlab.hox.typing.TypingWord

/** What the engine shows: the keys' page and the strip's slots. */
internal interface KeyboardSurface {
    fun showPage(page: KeyboardPage)
    /** The strip, in the typing model's order: what was typed first when it shows, then the fix or the
     * likeliest word, then the rest. Next words after a space are [Suggestion.Kind.Next]. */
    fun suggestions(slots: List<Suggestion>) = shown(Suggestion.place(slots))
    /** The strip's slots as shown, left to right ([Suggestion.SLOTS], null for an empty one). */
    fun shown(slots: List<Suggestion?>)
    /** Offer Undo dictation, or stop offering it. */
    fun undoDictation(shown: Boolean)
    /** The letter keys as drawn now, or null while none are: another page, or a strip without keys. */
    val letterGrid: KeyGrid? get() = null
    /** The strip's tools changed (Labs › Keyboard › Keyboard tools): Undo follows the last autocorrection. */
    fun toolsChanged() {}
}

/** Whether a dictation may be joined to the text at the cursor. A signed dictation (Labs › Signature) joins
 * the text before it as usual, with its signature on a line of its own; the dictation after it starts on a
 * new line below that signature while the signed text is still right before the cursor, so it is never
 * lowercased or spaced onto the signature line. */
internal class DictationContinuation {
    /** The signed dictation's inserted text, while the next dictation still starts a line below it. */
    private var signed: String? = null

    /** How far back before the cursor to read to tell whether a signed dictation is still there. */
    val reach get() = (signed?.length ?: 0) + 1

    /** Whether the text before the cursor ([before], read back from its end) still ends with a signed
     * dictation's text: the next dictation goes on a line below it, not on its line. The trailing space
     * [insertion] may have added after the signed text is ignored. */
    fun standalone(before: String?): Boolean {
        val text = signed ?: return false
        return before != null && (before.endsWith(text) || before.endsWith("$text "))
    }

    /** A dictation went in: [inserted] when a signature was appended, so the next one starts on a new line
     * while that text stays before the cursor. An unsigned dictation leaves the text it followed, so undoing
     * it puts the signature right before the cursor again. */
    fun record(inserted: String?) { if (inserted != null) signed = inserted.trimEnd(' ') }

    /** Any edit, a new field or leaving the editor ends it. */
    fun clear() { signed = null }
}

/** Keys in, text out: the current word, autocorrection and its undo, spaces, shift and the key pages.
 * It talks to the editor only through [KeyboardTextTarget] and to the views through [KeyboardSurface]. */
internal class KeyboardEngine(
    private val target: KeyboardTextTarget,
    private val feedback: TypingPreferences,
    private val layoutLanguage: () -> Spoken,
    /** The typing model's language, or null when the keys are only English's stand-in for a dictation language
     * with no layout: they keep English's keys and accents, but must not suggest or correct English words. */
    private val typingLanguage: () -> String?,
    private val loadDecoder: (String) -> SpatialDecoder,
    /** Reads Android's personal dictionary for a model; runs on [background]. */
    private val readPersonal: ((TypingModel) -> PersonalWords)? = null,
    private val background: Executor = Executor { it.run() },
    /** The bundled emoji words (Labs › Keyboard › Emoji suggestions), read lazily. */
    private val emoji: EmojiWords? = null,
    /** A swipe that can't be read ([swipeUnreadable]) went down: the strip says why, the first time in a field. */
    private val swipeUnavailable: () -> Unit = {},
    private val clock: () -> Long = { SystemClock.uptimeMillis() },
    private val main: Handler? = runCatching { Handler(Looper.getMainLooper()) }.getOrNull(),
    /** Labs › Learn from my fixes: what became of a tracked dictation. Null reports nothing; the tracker
     * only follows a dictation when [insertDictation] is told to learn. */
    private val learned: ((DictationEdit) -> Unit)? = null,
    /** Labs › Keyboard › Adaptive touch while it is on, else null. */
    private val adaptiveTouch: () -> AdaptiveTouch? = { null },
    /** Labs › Keyboard › Looser fast taps while it is on, else null. */
    private val fastTaps: () -> FastTaps? = { null },
    /** Labs › Keyboard › Learn new words: adds a spelling (and its model's language) to Android's personal dictionary. */
    private val learnWord: ((String, String) -> Unit)? = null,
    /** Privacy-safe problem reporter: a structured reason and the exception only, never text. */
    private val problem: (String, Throwable) -> Unit = { _, _ -> },
    /** False when a language's typing pack is absent from this build (prevents pairing a stand-in). */
    private val hasLanguage: (String) -> Boolean = { true },
    /** False while a language's typing pack still needs background extraction (or failed extraction this process). */
    private val isLanguageReady: (String) -> Boolean = { true },
    /** Starts extracting [language]'s typing pack off the main thread; the caller re-runs [configureTyping] when ready. */
    private val prepareLanguage: (String) -> Unit = {},
    /** The late-correction model, in builds that carry it. */
    private val fixer: LateFixer? = null,
) {
    private companion object {
        /** How many of a sentence's last words a change of typing language reads again ([reviseEarlier]). */
        const val RECENT_WORDS = 5
        /** The fix and the decoder's readings wait for this pause in typing: working them out costs a
         * search (2 ms median, 16 ms p95 per letter on the API 31 emulator), which shouldn't delay keys. */
        const val CHIP_PAUSE_MS = 100L
        /** Undo dictation stays this long unless something else happens first (iPhone Hox: 12 s). */
        const val UNDO_MS = 12_000L
        /** How far back before the cursor a voice editing command reads, to find the last word or sentence. */
        const val VOICE_REACH = 4000
        /** How far back before the cursor a word is typed against. */
        const val BEFORE_REACH = 96
        /** How far after the cursor the word that follows is read. */
        const val NEXT_REACH = 40
        /** The same from inside a word: the rest of that word first. */
        const val INSIDE_REACH = TypingWord.MAX_LENGTH + NEXT_REACH
        /** A mark with letters or digits against both its sides: an address or a file name ("github.com", "notes.txt"). */
        val JOINED = Regex("[\\p{L}\\d][.:][\\p{L}\\d]")
        /** Removed words longer than this are not offered back in the strip: no one could tell what they are there. */
        const val REMOVED_SHOWN = 200
        /** What ends a word for good or belongs to an address: a letter right after it closes the model's question. */
        val LATE_ENDS = setOf(".", ":", "\n")
        /** Digits that more may follow after a space. */
        val NUMBER_GROUP = Regex("(\\d\\d|\\d +\\d)$")
    }
    private var pendingChip: Runnable? = null
    /** The word being typed and the fix the strip shows for it, as space would put it in: all Enter may correct. */
    private var shownFix: Pair<String, String>? = null
    private val steady = SteadyStrip()
    var surface: KeyboardSurface? = null
    private val models = HashMap<String, SpatialDecoder>()
    // The layout's own typing language, which Settings › Keyboard › Second typing language pairs with another.
    private var primaryLanguage: String? = null
    // Settings › Keyboard › Second typing language: the list the last word read with, so a new field starts in the
    // language you were writing (a reply in English stays English from its first word).
    private var lastLanguage: String? = null
        get() = field ?: feedback.lastTypingLanguage.also { field = it }
        set(value) { if (value != field) { field = value; feedback.lastTypingLanguage = value } }
    private var word: TypingWord? = null
    private var editor: EditorInfo? = null
    // Whether the field reads words at all (suggestions, next words, swipes, tap correction) and whether it
    // also autocorrects on space and punctuation: a field asking for no suggestions keeps the words, not the fix.
    private var wordField = false
    private var correctingField = false
    // A person's name: the strip offers the fixes, none goes in by itself.
    private var nameField = false
    // A URL or web search field (FieldTyping.exact): no double-space period, text replacement or nearby letter, and
    // a picked word's space gives way to any joining mark ("github." and "github/").
    private var exactField = false
    private var addressField = false
    private var emailField = false
    private var searchField = false
    // A field that keeps its own text (TYPE_NULL, a terminal's): nothing can be read back or edited as text, so
    // delete, the cursor and Enter go in as key events.
    private var keyEventEditor = false
    /** The field keeps its own text and takes key events (TYPE_NULL): its paste, if any, is Ctrl+V. */
    val keyEventOnly get() = keyEventEditor
    // A field that asks not to be learned from (IME_FLAG_NO_PERSONALIZED_LEARNING): suggestions stay, but
    // nothing typed there is remembered (an undone correction, an emoji pick).
    private var fieldLearns = true
    /** The phone is locked: whoever holds it may be typing, so nothing is learned in any field. */
    var locked = false
    val learnsTyping get() = fieldLearns && !locked
    /** The field itself asked for privacy (a password field, or one that asks not to be learned from). */
    val privateField get() = secure || !fieldLearns
    private var prefix = ""
    private var expectedCaret = -1
    private val pendingCarets = ArrayDeque<Int>()
    private var selectionSeq = 0
    internal val selectionStart get() = selStart
    internal val selectionEnd get() = selEnd
    // [speed]: how fast the corrected word was typed (Labs › Keyboard › Looser fast taps).
    private data class Undo(
        val language: String,
        val original: String,
        val replacement: String,
        val speed: Double = 0.0,
        val trailing: String = " ",
        val refusal: String = original,
    ) {
        val committed get() = replacement + trailing
    }
    private var undo: Undo? = null
    private data class CoveredUndo(val undo: Undo, val anchor: String, val caret: Int)
    private var coveredUndo: CoveredUndo? = null
    // Labs › Keyboard › Learn new words: the spelling an undone autocorrection put back, the text before it then
    // ([before]) and right after it ([anchor]). It is learned only once that same word ends unchanged (space or a
    // closing mark); any delete, letter or other edit drops it, so holding Delete never teaches a typo.
    private val kept = PendingKeep()
    private val shift = ShiftState()
    private var symbols = false
    private var more = false
    /** What was typed on the symbol pages since they opened, spaces too: space and Enter go back to the letters after it
     * ([leaveSymbols]). */
    private val symbolsTyped = StringBuilder()
    // A number, phone or date field's pad, or the number pad the symbol page's 1234 key opens.
    private var pad: Pad? = null
    // Whether the keys' emoji key was on the page the strip's Emoji tool mirrors (the letters).
    private var lastEmojiAvailable = true
    private var selStart = -1
    private var selEnd = -1
    /** The cursor as the engine believes it now (-1 unknown): a test reads it, nothing else needs to. */
    internal val cachedCaret get() = if (selStart == selEnd) selStart else -1
    // Labs › Keyboard › Hardware keyboard: the word a physical keyboard is typing is the editor's composing text,
    // replaced whole at each letter ([composeToTarget]), from [composingStart] in the field.
    private var composing = false
    private var composingStart = -1

    private fun recordExpectedCaret(caret: Int) {
        expectedCaret = caret
        if (caret < 0) { pendingCarets.clear(); return }
        if (pendingCarets.size >= 16) pendingCarets.removeFirst()
        pendingCarets.addLast(caret)
    }

    private fun advanceBefore(before: String, deleted: Int, inserted: String): String =
        (before.dropLast(deleted.coerceIn(0, before.length)) + inserted).takeLast(BEFORE_REACH)

    private fun sameAnchor(anchor: String?, current: String): Boolean {
        if (anchor == null) return false
        return if (anchor.length >= 64 && current.length >= 64) anchor.takeLast(64) == current.takeLast(64)
        else anchor == current
    }

    private fun wordBeforeCursorMatches(w: TypingWord, before: String? = null): Boolean {
        val token = w.token
        if (token.isEmpty() || secure) return false
        // A text the caller already read is used when it ends with the word: reading the field again waits on the app's
        // main thread for what the caller has. One that no longer does is a field that changed under it, read afresh.
        val window = before?.takeIf { it.endsWith(token) } ?: target.before(token.length + 16) ?: return false
        if (!window.endsWith(token)) return false
        if (window.length == token.length) return true
        return w.startsWord(window.dropLast(token.length))
    }

    // Set when a failed insertion may still have delivered its text: a commit that threw, or a characters key event.
    private var lastInsertMaybeSent = false

    /** Puts [text] into the editor: as a commit, or as key presses where the editor keeps its own text (TYPE_NULL) or
     * rejects the commit (a canvas or WebView editor), so a key is never dropped for the editor's answer. An empty
     * text is a delete of the selection, which a failed commit leaves to the Delete key.
     * - A key-event-only field (TYPE_NULL) takes plain ASCII as key presses first, as a terminal does; any other text
     *   (an accented letter or emoji has no key on the virtual keyboard) is committed first, and a key press is only
     *   the way in after the commit failed.
     * - Key presses are for up to [EditorPaste.KEYS_LIMIT] characters: more would queue thousands of events on the
     *   target's main thread. A longer text the editor refused is false, so a dictation is kept, not lost.
     * - A commit that threw may have been applied: it is not sent again. Key presses once started are not followed by
     *   a commit of the same text.
     * - A characters-only key event is a last try after everything else failed. Handing it over proves nothing, so it
     *   never counts as inserted.
     * [forceKeys] is a replacement whose delete went as Delete key presses: the text must then go in as keys too,
     * or a commit on the faster channel could land before them. Nothing else is tried: the caller checked the text
     * is key-mappable before the first delete key went. */
    private fun insertIntoTarget(text: String, forceKeys: Boolean = false): Boolean {
        lastInsertMaybeSent = false
        if (text.isEmpty()) return target.commit(text) || sendDelete()
        val keysAllowed = text.length <= EditorPaste.KEYS_LIMIT
        if (forceKeys) return keysAllowed && target.typeKeys(text)
        if (keyEventEditor && keysAllowed && text.all { it.code in 0x20..0x7e || it == '\n' } && target.typeKeys(text)) return true
        if (target.commit(text)) return true
        if (target.commitThrew) { lastInsertMaybeSent = true; return false }
        if (!keysAllowed) return false
        if (target.typeKeys(text)) return true
        // A refused characters event reached nothing, so the caller may still put the old text back.
        if (target.sendCharacters(text)) lastInsertMaybeSent = true
        return false
    }

    /** The Delete key press, which every editor that takes keys at all acts on (the selection, else one character). */
    private fun sendDelete(): Boolean {
        if (!target.connected) return false
        target.sendKey(KeyEvent.KEYCODE_DEL)
        return true
    }

    private fun commitToTarget(text: String): Boolean {
        val seq = selectionSeq
        val hadKnown = selStart >= 0 && selEnd >= 0
        val base = minOf(selStart, selEnd)
        if (!insertIntoTarget(text)) return false
        if (selectionSeq == seq && hadKnown) {
            val caret = base + text.length
            selStart = caret; selEnd = caret
        }
        return true
    }

    private fun deleteBeforeTarget(length: Int, codePoints: Boolean = false): Boolean {
        val seq = selectionSeq
        val hadKnown = selStart >= 0 && selEnd >= 0 && selStart == selEnd
        val beforeCaret = selStart
        val ok = if (codePoints) target.deleteCodePointsBefore(length) else target.deleteBefore(length)
        if (!ok) return false
        if (selectionSeq == seq && hadKnown) {
            val delta = if (codePoints) 1 else length
            val caret = (beforeCaret - delta).coerceAtLeast(0)
            selStart = caret; selEnd = caret
        }
        return true
    }

    /** Sets [text] as the editor's composing text from [at] on: the word a physical keyboard is typing, which each letter
     * replaces whole and space or a mark replaces with what it spells. */
    private fun composeToTarget(text: String, at: Int): Boolean {
        val seq = selectionSeq
        if (!target.compose(text)) return false
        if (selectionSeq == seq) { selStart = at + text.length; selEnd = selStart }
        return true
    }

    /** The word a physical keyboard was composing is done: the editor keeps it as text, never as a stale region. */
    private fun endComposing() {
        if (!composing) return
        composing = false; composingStart = -1
        target.finishComposing()
    }
    // Spaces, each remembered with the text before the cursor it left, so anything else in between
    // (another key, a tap in the text) cancels it: a space for double-space, a picked suggestion's
    // own space, and a space a pick held because the text after the cursor already separates it.
    private var spaceAnchor: String? = null
    private var spaceAt = 0L
    private var pickedAnchor: String? = null
    // With Labs › Keyboard › Punctuation after autocorrect on, the space an autocorrection or a text replacement typed
    // with its fix on space: a clause mark takes it as it takes a pick's ("keyboadr", space, "." gives "keyboard.").
    // A space typed after an unchanged word keeps it. Off, it is never set, so nothing changes.
    private var fixedAnchor: String? = null
    private var heldAnchor: String? = null
    var secure = true
        private set
    // Undo dictation, as iPhone Hox's: the dictation just inserted and the text after it then, offered
    // back until the next edit, 12 s, or the cursor leaving its end, so the chip never does nothing.
    // [removed] true: a voice editing command took [text] out instead of a dictation going in; the same
    // chip puts it back at the cursor, while the field still looks as the command left it ([before] is
    // what the command left before the cursor, [after] what was after it).
    private data class Dictated(val text: String, val after: String, val removed: Boolean = false, val before: String = "")
    private var dictated: Dictated? = null
    /** The last dictation or command removal, kept past the chip's 12 s ([dictated] ends, this stays) so
     * "delete that" and "undo that" still work while a fresh read proves the field still looks as it left
     * it ([undoable]) and nothing was edited since: any edit clears it ([edited], and every offer ended by
     * an action rather than by the timeout or a cursor move). */
    private var lastSpoken: Dictated? = null
    /** The chip's 12 s are up: the visible offer ends, the kept record stays for the voice commands. */
    private val dropDictation = Runnable { offerUndo(null, keepsRecord = true) }
    private val continuation = DictationContinuation()
    // Labs › Learn from my fixes: the dictation just inserted, followed by anchors until it settles (60 s, a new
    // dictation, or leaving the field). It holds text only in memory and reports only what it saw in place.
    private val tracker = DictationTracker(target, clock) { learned?.invoke(it) }
    private val checkDictation = object : Runnable {
        override fun run() {
            tracker.observe()
            if (tracker.isTracking) main?.postDelayed(this, DictationTracker.checkInterval)
        }
    }
    // Keyboard › Swipe typing (SwipeTyping.kt). The word a swipe just typed, until anything else changes the text:
    // the strip offers its other readings, any of which takes its place, and delete takes it back.
    private data class Swiped(val word: String, val alternatives: List<String>)
    private var swiped: Swiped? = null
    // The text before the cursor right after a swiped word: a letter, digit or opening mark tapped next goes in after
    // a space, as Gboard keeps one pending; closing marks go against the word (SpaceRules.JOINERS).
    private var swipeAnchor: String? = null
    // The text before the cursor right after a mark that went in with its French space: delete takes both back.
    private var frenchAnchor: String? = null
    // The text before the cursor right after a picked or swiped word when ?123 or ABC turned the page: a French mark
    // typed there still keeps its space. Every other key reads the text alone.
    private var turnedAnchor: String? = null
    // The word delete just took back and the text before the cursor then: the strip offers it again (Gboard).
    private var takenBack: Pair<String, String>? = null
    /** The words a delete slide or a held Delete just took, and the text before the cursor then: the strip offers them back
     * until anything else changes the text. */
    private var removed: Pair<String, String>? = null
    private val retries = SwipeRetries()
    /** A swipe is under way: from the touch becoming one until it ends. */
    var swiping = false
        private set
    /** The strip already said, in this field, that its swipes can't be read. */
    private var toldSwipe = false

    /** [keepState]: the same text goes on, the word in progress too. [sameBox]: the box is the same but its text may not be:
     * the page and caps lock stay as the person set them. */
    @JvmOverloads
    fun startInput(attribute: EditorInfo, keepState: Boolean = false, sameBox: Boolean = false) {
        deleteMemoryKey = if (attribute.fieldId > 0)
            DeleteMemoryKey(attribute.packageName, attribute.inputType, attribute.imeOptions, attribute.fieldId) else null
        if (keepState) {
            editor = attribute
            selStart = attribute.initialSelStart; selEnd = attribute.initialSelEnd
            // restartInput commits the editor's composing span before telling us. Finishing or reusing the stale
            // span here would compose the word over itself; the next key starts from the committed text instead.
            if (composing) {
                composing = false; composingStart = -1
                resetTyping()
            }
            capsCaret = -2
            deleteCheck = null
            reportsAtStart = selectionSeq
            refreshCaps(force = true)
            return
        }
        tracker.finish()
        edited(byPerson = false)
        fixer?.forget()
        coveredUndo = null
        // The previous field's word, composing region and all, is gone with it.
        composing = false; composingStart = -1
        editor = attribute
        val field = FieldTyping.of(attribute.inputType, attribute.imeOptions)
        secure = field.secure
        wordField = field.words
        correctingField = field.corrects
        nameField = field.name
        exactField = field.exact
        addressField = field.address; emailField = field.email; searchField = field.search
        keyEventEditor = field.keyEvents
        fieldLearns = field.learns
        resetTyping(); word = null; clearSpaces(); forgetSwipe(); toldSwipe = false
        // A field already proved to ignore surrounding-text deletes keeps the Delete key across a restart.
        deleteTrust = if (keyDeletingEditors.containsKey(deleteMemoryKey)) DeleteTrust.Ignored else DeleteTrust.Unknown
        deleteCheck = null
        reportsAtStart = selectionSeq
        adaptive = adaptiveTouch(); adaptive?.beginSession()
        fast = fastTaps()
        if (!sameBox || secure) {
            pad = Pad.of(attribute.inputType)
            symbols = pad != null; symbolsTyped.clear()
            more = false; shift.reset()
        }
        selStart = attribute.initialSelStart; selEnd = attribute.initialSelEnd
        refreshCaps(force = true)
    }

    fun updateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int) {
        tracker.observe()
        // Where the last key left the cursor is no move, and neither is where the editor's own paste did.
        val elsewhere = selStart >= 0 && newSelStart == newSelEnd && (newSelStart != selStart || newSelEnd != selEnd) && edits != pastedAt
        selectionSeq++
        selStart = newSelStart; selEnd = newSelEnd
        // A cursor moved away from the text the model was asked about: nothing there may change now.
        val moved = oldSelStart != newSelStart || oldSelEnd != newSelEnd
        if (fixer?.waiting == true && moved && (newSelStart != newSelEnd || leftLateText(oldSelStart, newSelStart))) fixer.cancel()
        dictated?.let { if (!undoable(it)) offerUndo(null, keepsRecord = true) }
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) {
            if (expectedCaret >= 0) {
                if (newSelStart == expectedCaret && newSelEnd == expectedCaret) {
                    pendingCarets.clear()
                } else if (newSelStart != newSelEnd || oldSelStart == expectedCaret) {
                    adaptive?.forget(); resetTyping(); showStrip(emptyList())
                } else {
                    val idx = pendingCarets.indexOf(newSelStart)
                    if (idx >= 0) {
                        repeat(idx + 1) { pendingCarets.removeFirst() }
                    } else {
                        val lastUndo = undo
                        val activeWord = word?.takeIf { it.token.isNotEmpty() }
                        val matchesHost = when {
                            lastUndo != null -> endsWith(lastUndo.committed)
                            activeWord != null -> wordBeforeCursorMatches(activeWord)
                            else -> false
                        }
                        if (!matchesHost) {
                            adaptive?.forget(); resetTyping(); showStrip(emptyList())
                        } else {
                            expectedCaret = newSelStart
                            pendingCarets.clear()
                        }
                    }
                }
            } else {
                // The editor never says where its cursor is: a selection change still ends a word the
                // field no longer holds — the app emptied it on Send — unless a fresh read still ends
                // with it, so the strip stops offering a word that is not before the cursor.
                val active = word?.takeIf { it.token.isNotEmpty() }
                if (newSelStart != newSelEnd || (active != null && !wordBeforeCursorMatches(active))) {
                    adaptive?.forget(); resetTyping(); showStrip(emptyList())
                }
            }
            // The cursor left the word a swipe typed (or the place delete took it back from): its strip goes.
            val s = swiped; val back = takenBack ?: removed
            if (!swiping && ((s != null && (newSelStart != newSelEnd || !endsWith(s.word))) ||
                    (back != null && (newSelStart != newSelEnd || !sameAnchor(back.second, before()))))) {
                forgetSwipe(); retries.forget(); showStrip(emptyList())
            }
            refreshCaps()
            // The strip's Undo tool follows the autocorrection still being right before the cursor.
            if (feedback.keyboardTools && undo != null) surface?.toolsChanged()
            if (inside?.let { newSelStart != it.at || newSelEnd != it.at } == true) showStrip(emptyList())
            // From one word to another: the first one's strip never stays for a cursor that left it.
            if (elsewhere && word?.settled == true && again?.first == word?.token) { resetTyping(); showStrip(emptyList()) }
            if (elsewhere) resumeAtCursor()
        }
        pastedAt = -1
    }

    /** The cursor was moved: once it rests at the end of a word, the strip reads that word again. */
    private fun resumeAtCursor() {
        val w = word ?: return
        if (w.token.isNotEmpty() || symbols || secure || undo != null) return
        val at = selStart
        cancelChip()
        pendingChip = Runnable {
            pendingChip = null
            if (word !== w || w.token.isNotEmpty() || undo != null || selStart != at || selEnd != at) return@Runnable
            afterRead = false
            if (resumeWord(w, before(), moved = true)) { rereadWord(w); showSuggestions(w) } else offerInside(w)
        }.also { main?.postDelayed(it, CHIP_PAUSE_MS) ?: it.run() }
    }

    // The word the cursor came back to and what the strip offers for it ([rereadWord]), while it stays as it was.
    private var again: Pair<String, List<Suggestion>>? = null

    /** The cursor came to rest at the end of the word [w] took up: the strip offers its correction and words like it, as
     * plain words only a tap puts in. Nothing new is offered for part of an address or file name ("github‸.com"), nor
     * where the text after the cursor can't be read. */
    private fun rereadWord(w: TypingWord) {
        again = null
        if (!(correctingField || nameField) || w.standIn) return
        val grid = surface?.letterGrid ?: return
        val after = target.after(NEXT_REACH) ?: return
        if (after.length > 1 && after[0] in ".:-" && after[1].isLetterOrDigit()) return
        val token = w.token
        readAgain(w, grid, after, prefix, { word === w && w.settled && again?.first == token }) { slots, late ->
            again = token to slots
            if (late) { steady.forget(); showSuggestions(w) }
        }
    }

    /** Reads the word [host] took up again: [offer] gets the strip's slots for it, at once and once more (late: true) when
     * the late-correction model, which knows the word the text around wants, puts another word first. That comes only
     * while the cursor rests where it was and the strip [stands]. [after] is the text after the word, [left] the text before it. */
    private fun readAgain(host: TypingWord, grid: KeyGrid, after: String, left: String, stands: () -> Boolean,
                          offer: (List<Suggestion>, Boolean) -> Unit) {
        val next = if (after.startsWith(' ')) after.drop(1).takeWhile { it.isLetter() || it == '\'' || it == '\u2019' } else ""
        val decoder = host.decoder
        val model = fixer?.takeIf { correctingField && lateCorrection && decoder.model.language in LateWords.enabledLanguages }
        val read = host.reread(grid, next, model?.search ?: LateSearch.forModel(LateWords.EXTRA.orEmpty())) ?: return
        fun slots(words: List<String>) = listOf(Suggestion(host.token, Suggestion.Kind.Typed)) +
            words.take(Suggestion.SLOTS - 1).map { Suggestion(it, Suggestion.Kind.Word) }
        offer(slots(read.words), false)
        val question = read.question ?: return
        if (model?.search == null || model.waiting || left.isBlank()) return
        model.prepare(decoder.model)
        val at = selStart
        lateAfter = before(); lateCaret = at; lateTyped = null
        model.ask(question) { choice ->
            if (choice != null && stands() && selStart == at && selEnd == at && read.words.firstOrNull() != choice)
                offer(slots(listOf(choice) + read.words.filterNot { it.equals(choice, ignoreCase = true) }), true)
        }
    }

    /** The word the cursor rests inside or right before, [left] and [right] its parts on either side, and all the text the
     * strip was drawn for: [before] and [after] the cursor at [at]. It is only looked at: no word is in progress, so every
     * key types there as if the strip were empty. */
    private class Inside(val left: String, val right: String, val before: String, val after: String, val at: Int) {
        val word get() = left + right
    }
    private var inside: Inside? = null

    /** The cursor came to rest inside a word, or right before its first letter: the strip offers for the whole word what it
     * offers at its end ([rereadWord]). Nothing for part of an address, a handle, a path, a file name or anything with a
     * digit, nor where the text on either side can't be read. */
    private fun offerInside(w: TypingWord) {
        if (!(correctingField || nameField) || w.standIn || secure || symbols || emojiQuery != null || hasSelection() ||
            swiped != null || takenBack != null || removed != null) return
        val grid = surface?.letterGrid ?: return
        val b = target.before(BEFORE_REACH) ?: return
        val after = target.after(INSIDE_REACH) ?: return
        val mark = { c: Char? -> c == '\'' || c == '\u2019' }
        var end = 0
        while (end < after.length && (after[end].isLetter() || (mark(after[end]) && after.getOrNull(end + 1)?.isLetter() == true))) end++
        if (end == 0 || sameAnchor(heldAnchor, b) || sameAnchor(swipeAnchor, b)) return
        val right = after.take(end); val rest = after.drop(end)
        val text = w.wordAtEnd(b + right)?.takeIf { it.length < TypingWord.MAX_LENGTH } ?: return
        // The cursor stands in what is only the start of an elision ("l‸'homme").
        if (text.length < right.length) return
        val left = b.takeLast(text.length - right.length)
        val before = b.dropLast(left.length)
        // Right before a word only where one opens: after a space, at a line's start or behind an opening mark.
        if (left.isEmpty() && before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([{\"\u201C\u2018«‹„¿¡" &&
            !(mark(before.last()) && before.getOrNull(before.length - 2)?.isLetterOrDigit() != true)) return
        if (mark(rest.firstOrNull())) return
        val chunk = before.takeLastWhile { !it.isWhitespace() } + text + rest.takeWhile { !it.isWhitespace() }
        if (chunk.any { it.isDigit() || it in "@/\\#_" } || JOINED.containsMatchIn(chunk) ||
            (rest.startsWith('-') && rest.getOrNull(1)?.isLetterOrDigit() == true)) return
        val host = readingApart(w, before)
        host.resume(text, before, moved = true)
        val there = Inside(left, right, b, after, selStart)
        readAgain(host, grid, rest, before, { inside === there }) { slots, _ ->
            val emoji = if (slots.size < Suggestion.SLOTS) emojiFor(host) else null
            showStrip(Suggestion.withEmoji(slots.map(::shown), emoji))
            inside = there
        }
    }

    // A word to read what follows [before] with, in the typing language that text is in ([chooseLanguage]), [w] and the
    // language the next word typed starts in left as they are.
    private fun readingApart(w: TypingWord, before: String): TypingWord {
        val own = w.decoder
        val other = otherLanguage(w) ?: return w.apart()
        val list = models[languageAfter(before, own.model.language, other)] ?: own
        return if (list === own) w.apart() else w.apart(list) { s ->
            own.model.index(s) >= 0 || own.model.known(s) || (own.personal?.index(s) ?: -1) >= 0
        }
    }

    /** A word offered for the one the cursor rests in was tapped: it takes the place of both its parts at once, and the
     * cursor goes to its end, its space waiting as after any such pick. The word itself, or a text that is no longer what
     * the strip was drawn for, changes nothing. */
    private fun pickInside(there: Inside, text: String) {
        if (secure || symbols || sameSpelling(text, there.word)) return
        edited()
        if (!target.connected || deleteTrust == DeleteTrust.Ignored || hasSelection() ||
            target.before(BEFORE_REACH) != there.before || target.after(INSIDE_REACH) != there.after) return
        clearSpaces()
        val committed = smartWord(text)
        if (!replaceAround(there, committed)) { resetTyping(); return }
        resetTyping()
        afterRead = false
        val after = advanceBefore(there.before, there.left.length, committed)
        heldAnchor = after
        showPredictions(after)
        inputDone()
    }

    /** Puts [new] in place of [there]'s word, on both sides of the cursor, in one batch. False when the editor refused: the
     * word is then put back, unless the refused text may have gone in. */
    private fun replaceAround(there: Inside, new: String): Boolean {
        val seq = selectionSeq
        val base = cachedCaret
        fun landed(caret: Int) { if (base >= 0 && selectionSeq == seq) { selStart = caret; selEnd = caret } }
        target.beginBatch()
        try {
            if (!target.deleteAround(there.left.length, there.right.length)) return false
            val start = base - there.left.length
            if (target.commit(new)) { landed(start + new.length); return true }
            // It may go back as key presses, still on their way: the cursor is left where they put it, at the word's end.
            if (!target.commitThrew && insertIntoTarget(there.word)) landed(start + there.word.length)
            return false
        } finally { target.endBatch() }
    }

    /** The word right before the cursor, [b] the text there, is taken up again when nothing letter-like follows it: false
     * when there is none, or when what is there was dictated, swiped or picked with its space still to come. */
    private fun resumeWord(w: TypingWord, b: String, moved: Boolean): Boolean {
        if (secure || symbols || emojiQuery != null || w.token.isNotEmpty() || swiped != null || takenBack != null || removed != null ||
            sameAnchor(heldAnchor, b) || sameAnchor(swipeAnchor, b) || lastSpoken?.let { !it.removed && b.endsWith(it.text) } == true) return false
        val text = w.wordAtEnd(b)?.takeIf { it.length < TypingWord.MAX_LENGTH } ?: return false
        if (hasSelection() || !canEndWord()) return false
        val rest = b.dropLast(text.length)
        chooseLanguage(w, rest)
        prefix = rest.takeLast(40); w.resume(text, rest, moved)
        teacher?.untapped()
        return true
    }

    /** The number row changed (Labs › Keyboard › Number row): the keys redraw with it at once. */
    fun numberRowChanged() { showPlane() }

    /** Symbols on letter keys changed (Settings › Keyboard): the held symbols and corner hints redraw at once. */
    fun letterSymbolsChanged() { showPlane() }

    /** Labs › Keyboard › SwiftKey layout changed: the keys redraw with it, or without it, at once. */
    fun swiftKeyLayoutChanged() { showPlane() }

    /** Labs › Keyboard › Compact German layout changed: German's keys redraw with or without their umlaut keys. */
    fun compactGermanChanged() { showPlane() }
    fun hungarianQwertyChanged() { showPlane() }

    /** The local currency changed (Labs › Keyboard › Local currency): the ?123 page and d's held symbol
     * redraw with the phone's own. */
    fun localCurrencyChanged() { showPlane() }

    /** Suggest swear words changed: the current word's suggestions follow at once. */
    fun swearWordsChanged() {
        word?.let {
            it.suggestSwearWords = feedback.suggestSwearWords
            showSuggestions(it)
        }
    }

    fun letterSpacesChanged() {
        word?.let {
            it.letterSpaces = feedback.letterSpaces
            showSuggestions(it)
        }
    }

    fun shiftedWordsChanged() {
        word?.let {
            it.shiftedWords = feedback.shiftedWords
            showSuggestions(it)
        }
    }

    fun lateCorrectionChanged() {
        word?.let { it.lateCorrection = lateCorrection }
        if (!lateCorrection) fixer?.release()
    }

    /** The switch, and where this build carries Type, its downloaded files: without them the keyboard is as with the
     * switch off. */
    private val lateCorrection get() = feedback.lateCorrection && fixer?.here() != false

    // The model loads with the first letter typed in a field that corrects words in one of its languages. After a failure it
    // waits for the next word.
    private fun warmFixer(w: TypingWord) {
        val model = fixer ?: return
        if (w.token.length > 1 && (model.search != null || model.stumbled)) return
        if (secure || !correctingField || w.standIn || !lateCorrection) return
        val here = w.decoder.model.language in LateWords.enabledLanguages
        if (here) model.prepare(w.decoder.model)
        if (here || primaryLanguage?.let(::secondLanguage) in LateWords.enabledLanguages) model.warm()
    }

    // Before a word is finished: the word before is left to the model when it is here or on its way, else finish applies
    // the word pairs' own answer at once, as without a model.
    private fun offerModel(w: TypingWord) {
        val model = fixer?.takeIf { w.lateCorrection && !w.standIn && w.decoder.model.language in LateWords.enabledLanguages }
        model?.prepare(w.decoder.model)
        model?.warm()
        w.modelSearch = model?.search
        if (model != null && model.search == null) model.missing()
    }

    // [edits] at the last paste the editor made itself: its report of the cursor is no move.
    private var pastedAt = -1

    // The text before the cursor right after the space or mark the model was asked at.
    private var lateAfter = ""
    private var lateCaret = -1

    // The letters typed since, while they leave the question open; null when the next key ends it. After a full stop or a
    // colon a letter makes an address of the word ("form.com"), and a line break ends its question with the next key.
    private var lateTyped: String? = null
    private val lateStays get() = lateTyped != null && fixer?.waiting == true
    // An apostrophe is part of a word only behind a letter, as in "l'homme": elsewhere it opens a quotation.
    private val lateStaysAtApostrophe get() = lateStays && !word?.token.isNullOrEmpty()

    /** Whether the cursor reported at [to], [from] before, is not where the keys left it since the model was asked. While a
     * word is typed the text itself is not read for this, at every letter: [applyLate] reads it before it changes any. */
    private fun leftLateText(from: Int, to: Int): Boolean {
        val typed = lateTyped.orEmpty()
        val known = pendingCarets.contains(to) || to == lateCaret + typed.length || (to == lateCaret && from <= to)
        if (lateCaret >= 0 && !known) return true
        return (typed.isEmpty() || lateCaret < 0) && !sameAnchor(advanceBefore(lateAfter, 0, typed), before())
    }

    // The word before went to the model, with the word just finished standing as [shown] and then [separator]. Its
    // answer applies only while the text is still [after] and the letters typed since, with the same word list. [last]
    // is the word before a closing mark itself.
    private fun askModel(question: LateQuestion?, shown: String, separator: String, speed: Double, after: String,
                         caret: Int = -1, last: LateQuestion? = null) {
        val w = word ?: return
        val decoder = w.decoder
        if (decoder.model.language != (question ?: last ?: return).ask.language) return
        val askedCaret = if (expectedCaret >= 0) expectedCaret else caret
        lateAfter = after
        lateCaret = askedCaret
        lateTyped = if (separator in LATE_ENDS) null else ""
        fun apply(question: LateQuestion, closing: Boolean): (String?) -> Unit = { revised ->
            if (word === w && w.decoder === decoder) {
                if (revised != null) applyLate(w, question, revised, shown, separator, speed, after, askedCaret, closing)
                readAhead(w)
            }
        }
        val closing = last?.let { it to apply(it, true) }
        if (question != null) fixer?.ask(question, closing, apply(question, false))
        else closing?.let { fixer?.ask(it.first, done = it.second) }
    }

    private fun applyLate(w: TypingWord, question: LateQuestion, revised: String, shown: String, separator: String,
                          speed: Double, after: String, caret: Int, closing: Boolean = false) {
        // The next word as far as it is typed: it goes back in as it is, behind the changed text.
        val typed = lateTyped.orEmpty()
        val followed = typed.endsWith(w.token) && (w.token.isNotEmpty() || typed.lastOrNull()?.isLetter() != true)
        if (secure || !correctingField || !feedback.autocorrect || !lateCorrection || !followed || composing ||
            hasSelection() || !sameAnchor(before(), advanceBefore(after, 0, typed))) return
        val nowCaret = if (expectedCaret >= 0) expectedCaret else cachedCaret
        val end = if (caret >= 0) caret + typed.length else -1
        if (end >= 0 && nowCaret >= 0 && end != nowCaret) return
        val language = question.ask.language
        // As [TypingWord.finish] would have had it: what Delete puts back, and what goes in instead.
        val kept = if (closing) "" else question.previous + " "
        val original = kept + question.token
        val refusal = kept + shown
        val replacement = smartWord(if (closing) revised else "$revised ${question.now}")
        if (refused(language, refusal, replacement)) return
        val old = refusal + separator
        // With a word in progress nothing goes as key presses: they would land among its own letters.
        val replaced = replace(old + typed, replacement + separator + typed, keys = typed.isEmpty())
        if (endAfterLoss(replaced) || replaced != ReplaceResult.Replaced) return
        val grown = replacement.length + separator.length - old.length
        if (expectedCaret >= 0) recordExpectedCaret(expectedCaret + grown)
        else if (end >= 0) {
            // The report of the space or mark itself may still be on its way: it has to be expected too.
            recordExpectedCaret(end)
            recordExpectedCaret(end + grown)
        }
        val applied = Undo(language, original, replacement, speed, trailing = separator, refusal = refusal)
        if (typed.isNotEmpty()) {
            recent.clear()
            val lead = typed.dropLast(w.token.length)
            w.leftChanged(old + lead, replacement + separator + lead)
            val left = advanceBefore(after, old.length, replacement + separator)
            if (w.token.isNotEmpty()) prefix = (left + lead).takeLast(40)
            // Delete takes the letters typed since one by one; with all of them gone, one more puts the typed word back.
            undo = null
            coveredUndo = CoveredUndo(applied, left, if (end >= 0) caret + grown else -1)
            return
        }
        w.lateApplied(question.previous, smartWord(revised))
        recent.clear()
        undo = applied
        if (sameAnchor(spaceAnchor, after)) {
            spaceAnchor = advanceBefore(after, old.length, replacement + separator)
            if (feedback.marksTakeFixSpace) fixedAnchor = spaceAnchor
        }
        if (feedback.keyboardTools) surface?.toolsChanged()
    }

    /** The word in progress will ask about the word before it once it ends: the model reads up to there meanwhile. */
    private fun readAhead(w: TypingWord) {
        if (w.token.isEmpty() || w.standIn || secure || !correctingField || !lateCorrection ||
            w.decoder.model.language !in LateWords.enabledLanguages) return
        fixer?.readAhead(w.decoder.model.language, w.textBefore, w.textBefore.length >= BEFORE_REACH)
    }

    private fun settleFixer() {
        coveredUndo = null
        val beforeUndo = undo
        fixer?.settle()
        val applied = undo?.takeIf { it !== beforeUndo } ?: return
        coveredUndo = CoveredUndo(applied, before(), cachedCaret)
    }

    /** Labs › Keyboard › Emoji suggestions changed: the current word's strip follows at once,
     * reading the bundled list then if it was never read. */
    fun emojiSuggestionsChanged() { word?.let { showSuggestions(it) } }

    /** Labs › Keyboard › Keyboard tools (or Keyboard tools between words) changed: the strip's tools follow at once,
     * and a field with nothing before the cursor or a sentence's end before it asks for its predictions again
     * because its sentence starters depend on the labs. A word being typed, a swipe's readings and a word Delete
     * took back own the strip, so they are left alone. */
    fun keyboardToolsChanged() {
        val w = word
        if (w != null && w.token.isEmpty() && !secure && !symbols && !swiping &&
            swiped == null && takenBack == null && selStart == selEnd) {
            val b = before()
            if (b.isEmpty() || TypingWord.startsSentence(b)) showPredictions(b)
        }
        surface?.toolsChanged()
    }

    /** The clipboard changed: the strip's Paste tool comes or goes at once. */
    fun clipboardChanged() { surface?.toolsChanged() }

    /** Android's personal dictionary changed: every loaded language reads it again, off the main thread. */
    fun personalWordsChanged() { for (decoder in models.values) loadPersonal(decoder) }
    private fun loadPersonal(decoder: SpatialDecoder) {
        val read = readPersonal ?: return
        background.execute {
            try {
                decoder.personal = read(decoder.model)
            } catch (t: Throwable) {
                problem("personal_words_load_failed language=${decoder.model.language}", t)
            }
        }
    }

    // The caps mode the field last answered, for this cursor, this mask and this edit: a space asks for the next words it
    // offers and again when the app reports the space, and getCursorCapsMode waits on the app's main thread like every
    // other call. Any edit of ours asks again ([edits]).
    private var capsCaret = -2
    private var capsMask = -1
    private var capsEdits = -1
    private var capsAnswer = false
    private var edits = 0
    /** Whether the field asks for a capital here (with Auto-capitalisation on), or caps lock is on: what shift would show. */
    private fun capsWanted(): Boolean {
        if (shift.locked) return true
        if (!feedback.autoCapitalize) return false
        val mask = (editor?.inputType ?: 0) and
            (InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        if (emojiQuery != null || secure || mask == 0) return false
        // A field that never told us where its cursor is has no "same cursor" to keep: ask it every time.
        if (selStart < 0) return target.capsMode(mask) != 0
        if (capsCaret == selStart && capsMask == mask && capsEdits == edits) return capsAnswer
        capsAnswer = target.capsMode(mask) != 0
        capsCaret = selStart; capsMask = mask; capsEdits = edits
        return capsAnswer
    }
    private fun refreshCaps(force: Boolean = false) {
        val was = shift.uppercase
        shift.auto(capsWanted())
        if (force || was != shift.uppercase) showPlane()
    }
    private fun showPlane() {
        // A number, phone or date pad never draws a currency, so it never reads the phone's. The letters
        // page reads it for d's held symbol, as the ?123 page does for its $.
        surface?.showPage(KeyboardPage(layoutLanguage(), symbols, more, shift.uppercase, shift.locked, EnterKey.from(editor),
            FieldKind.of(editor?.inputType ?: 0), pad, feedback.numberRow,
            if (feedback.localCurrency && pad == null) LocalCurrency.local() else null, feedback.swiftKeyLayout,
            feedback.compactGerman, feedback.hungarianQwerty))
        // The strip's Emoji tool follows the page (Labs › Keyboard › Keyboard tools): the keys' emoji key is
        // on the letters only, never on a symbol page or a pad.
        val emoji = emojiAvailable
        val changed = emoji != lastEmojiAvailable
        lastEmojiAvailable = emoji
        if (changed && feedback.keyboardTools) surface?.toolsChanged()
    }
    /** Shift went down: it acts at once, so a held shift and a letter type a capital. */
    fun shiftDown() {
        if (symbols) return
        shift.down(clock()); showPlane()
    }
    /** Shift lifted: releases a held shift or tap, never toggling symbol pages. */
    fun shiftUp() {
        val was = shift.uppercase
        shift.up()
        if (!symbols && was != shift.uppercase) showPlane()
    }
    /** Symbol page switch (=< and ?123 on row 3 of the symbol pages). */
    fun moreSymbols() {
        if (!symbols) return
        fixer?.cancel()
        more = !more
        showPlane()
    }
    /** Cancels a held shift without locking or toggling symbol pages. */
    fun cancelShift() {
        if (!shift.held) return
        val was = shift.uppercase
        shift.typed()
        shift.up()
        if (!shift.locked) shift.auto(capsWanted())
        if (!symbols && was != shift.uppercase) showPlane()
    }
    /** ?123 and ABC. A word being typed goes along, as on Gboard and iPhone Hox: its strip stays, a mark on the
     * symbol page ends it as on the letters ("teh" ?123 "?" is "the?"), and back on the letters it goes on. */
    fun mode() {
        fixer?.cancel()
        if (shift.held) {
            shift.typed()
            shift.up()
            if (!shift.locked) shift.auto(capsWanted())
        }
        symbols = !symbols; more = false; symbolsTyped.clear(); shift.forgetTap(); showPlane()
        val w = word
        if (w != null && w.token.isNotEmpty() && wordBeforeCursorMatches(w)) { showSuggestions(w); return }
        val ended = pickedAnchor ?: fixedAnchor ?: heldAnchor ?: swipeAnchor ?: turnedAnchor
        resetTyping(); clearSpaces(); showStrip(emptyList())
        turnedAnchor = ended
    }
    /** Back to the letters page from wherever (the emoji panel's and the symbol pad's ABC). */
    fun letters() {
        if (pad == null && !symbols) return
        fixer?.cancel()
        adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList())
        pad = null; symbols = false; more = false; shift.forgetTap(); showPlane()
    }
    /** A pad's own switches: the phone pad's symbols and back, the symbol page's 1234 key. */
    fun pad(next: Pad) { fixer?.cancel(); adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList()); pad = next; symbols = true; more = false; showPlane() }
    /** The symbol pad's !?#: back to the symbol page. */
    fun symbolsPage() { fixer?.cancel(); adaptive?.forget(); resetTyping(); pad = null; symbols = true; more = false; symbolsTyped.clear(); showPlane() }
    /** [text] went in on a symbol page, or a space or line break did: once something was typed there the letters come back
     * by themselves after a space or Enter, as Gboard has it. A number stays for its next group ("06 12 34", "12 500"): a
     * space after two digits or more, or after any digit that follows another group. A pad keeps its keys. */
    private fun typedOnSymbols(text: String) {
        if (!symbols || pad != null || emojiQuery != null) return
        val ends = text == " " || text == "\n"
        val typed = symbolsTyped.toString()
        symbolsTyped.append(text)
        if (!ends || typed.isBlank() || (text == " " && NUMBER_GROUP.containsMatchIn(typed))) return
        symbols = false; more = false; symbolsTyped.clear(); shift.forgetTap(); showPlane()
    }

    private fun resetTyping() {
        endComposing()
        cancelChip(); word?.reset(); undo = null; expectedCaret = -1; pendingCarets.clear(); prefix = ""; kept.drop()
        again = null
    }
    private fun clearSpaces() { frenchAnchor = null; turnedAnchor = null; spaceAnchor = null; pickedAnchor = null; fixedAnchor = null; heldAnchor = null; swipeAnchor = null }

    // Labs › Keyboard › Adaptive touch while it is on: the word reads your own key centres once it has them.
    private var adaptive: AdaptiveTouch? = null
    // It learns only where autocorrect reads words: a field that takes corrections and lets Hox learn, never a password
    // or a terminal, with Autocorrect and Spatial autocorrect on and a typing model of the layout's own.
    private val teacher get() = adaptive?.takeIf {
        correctingField && learnsTyping && !secure && !keyEventEditor && feedback.autocorrect && feedback.spatial &&
            word?.standIn == false
    }
    /** Labs › Keyboard › Adaptive touch was turned on or off: the word in progress reads with it, or without it, now. */
    fun adaptiveTouchChanged() {
        adaptive?.save(); adaptive?.forget()
        adaptive = adaptiveTouch()
        word?.adaptive = adaptive
    }
    // What a space, mark or Return tells Adaptive touch about the word it ends, [before] the text still ending in it: the
    // word as typed, or what autocorrect made of it ([fix]). Two words joined teach nothing, and neither does a word the
    // keys lost track of or, left as typed, one no dictionary has.
    private fun teachEnd(before: String, fix: Correction? = null) {
        val t = teacher ?: return
        val token = word?.token.orEmpty()
        if (token.isNotEmpty() && !before.endsWith(token)) return t.forget()
        // A word left as typed teaches only when a dictionary has it: a typo left in place would teach its misses.
        val known = token.isNotEmpty() && word?.knows(token) == true
        if (fix == null) return t.finish(token.ifEmpty { null }, before, known = known)
        if (' ' in fix.original && ' ' !in fix.replacement) return t.forget()
        val kept = fix.replacement == token || fix.replacement.endsWith(" $token")
        t.finish(token.ifEmpty { null }, before, if (kept) null else fix.replacement, ' ' in fix.original, known)
    }
    // Labs › Keyboard › Looser fast taps while it is on: fast taps read looser, tuned only where Adaptive touch learns.
    private var fast: FastTaps? = null
    private val tuner get() = fast?.takeIf {
        correctingField && learnsTyping && !secure && !keyEventEditor && feedback.autocorrect && feedback.spatial &&
            word?.standIn == false
    }
    /** Labs › Keyboard › Looser fast taps was turned on or off: the next taps read with it, or without it. */
    fun fastTapsChanged() { fast = fastTaps(); word?.fastTaps = fast }
    /** Looser fast taps' saved gain changed (reset in Settings, or its own step): the keys read with [saved] now. */
    fun fastTapsGainChanged(saved: Double) { fast?.retune(saved) }
    // A key went in now: how fast it came after the last one (0 with Looser fast taps off).
    private fun keyIn(): Double = fast?.key(clock()) ?: 0.0
    private fun forgetSwipe() { swiped = null; takenBack = null; removed = null }
    private fun cancelChip() { pendingChip?.let { main?.removeCallbacks(it) }; pendingChip = null }
    fun configureTyping(keepWord: Boolean = false) {
        val typing = typingLanguage()
        // No model of its own: English's word list still gives the keys their geometry and your personal
        // dictionary, marked as a stand-in so none of English's words reach the strip or autocorrect. A layout
        // with keys of its own but no model yet (Русский) reads no words: its letters type as tapped.
        val layout = layoutLanguage()
        val language = typing ?: layout.layoutCode
        val standIn = typing == null
        literalLayout = typing == null && !layout.hasModel
        fixer?.cancel()
        val needsPrepare = wordField && !literalLayout && !standIn && !isLanguageReady(language)
        val useStandIn = standIn || needsPrepare
        val decoderLanguage = if (useStandIn) "en" else language
        val active = word
        recent.clear()
        if (wordField && keepWord && active != null && active.standIn == useStandIn && primaryLanguage == language &&
            active.spatial == feedback.spatial && active.token.isNotEmpty() && wordBeforeCursorMatches(active)) {
            active.addsCapitals = feedback.autoCapitalize
            showPlane(); showSuggestions(active); return
        }
        resetTyping()
        word = if (wordField && !literalLayout) {
            try {
                TypingWord(decoderFor(decoderLanguage), feedback.spatial)
                    .also {
                        it.standIn = useStandIn
                        it.suggestSwearWords = feedback.suggestSwearWords
                        it.letterSpaces = feedback.letterSpaces
                        it.shiftedWords = feedback.shiftedWords
                        it.lateCorrection = lateCorrection
                        it.windowed = BEFORE_REACH
                        it.addsCapitals = feedback.autoCapitalize
                        it.adaptive = adaptive
                        it.fastTaps = fast
                        pair(it, language)
                        lastLanguage?.takeIf { l -> it.otherKnows != null && l == secondLanguage(language) }
                            ?.let { l -> models[l]?.let(it::use) }
                    }
            } catch (e: java.io.IOException) {
                problem("typing_model_load_failed language=$decoderLanguage", e)
                null
            } // The editor can still type if its assets cannot be read.
        } else null
        primaryLanguage = language
        if (needsPrepare) prepareLanguage(language)
        showPlane()
        showSuggestions(word)
    }

    private fun decoderFor(language: String) = models.getOrPut(language) { loadDecoder(language).also(::loadPersonal) }
    /** Settings › Keyboard › Second typing language for a layout typing [primary], when it is another language. */
    private fun secondLanguage(primary: String) =
        feedback.secondLanguage?.layoutCode?.takeIf { it != primary && hasLanguage(it) }
    // Settings › Keyboard › Second typing language: [w] knows the other list's words, whichever of the two it reads.
    private fun pair(w: TypingWord, primary: String) {
        val second = if (w.standIn) null else secondLanguage(primary)
        val other = second?.let {
            if (!isLanguageReady(it)) {
                prepareLanguage(it)
                null
            } else {
                try { decoderFor(it) } catch (e: java.io.IOException) { problem("typing_model_load_failed language=$it", e); null }
            }
        }
        val first = models[primary]
        w.otherKnows = if (other == null || first == null) null else { s ->
            val o = if (w.decoder === first) other else first
            o.model.index(s) >= 0 || o.model.known(s) || (o.personal?.index(s) ?: -1) >= 0
        }
    }
    /** Settings › Keyboard › Second typing language: before a word starts, the list it reads with follows what [before]
     * is written in ([TypingLanguages.choose]). */
    /** Settings › Keyboard › Second typing language: the last words space finished in this sentence, as typed and as
     * they went in, so a sentence that turns out to be in the other language reads them again ([reviseEarlier]). */
    private class Recent(val replay: TypingWord.Replay, var inserted: String, var language: String)
    private val recent = ArrayDeque<Recent>()

    private fun remember(replay: TypingWord.Replay?, inserted: String, language: String) {
        if (replay == null || primaryLanguage?.let(::secondLanguage) == null) { recent.clear(); return }
        recent.addLast(Recent(replay, inserted, language))
        while (recent.size > RECENT_WORDS) recent.removeFirst()
    }

    /** Settings › Keyboard › Second typing language: once [w] reads with the other list, the sentence's last words that
     * the first list read are read again with this one from their taps, as if it had been chosen from the start
     * ("cannt you" read as French puts in "cant", then reads "can't" once "you" says English). Only words still exactly
     * as they went in, one space apart, right before the cursor; a word either list spells stays. Returns the text before
     * the cursor afterwards. */
    private fun reviseEarlier(w: TypingWord, before: String): String? {
        val language = w.decoder.model.language
        if (recent.isEmpty() || !feedback.autocorrect || !correctingField || w.otherKnows == null) return before
        var tail = ""
        val chain = ArrayList<Recent>()
        for (r in recent.reversed()) {
            val longer = r.inserted + " " + tail
            if (!before.endsWith(longer)) break
            // The sentence's own words only: nothing before a sentence's end is read again.
            tail = longer; chain.add(0, r)
            if (TypingWord.startsSentence(before.dropLast(tail.length))) break
        }
        if (chain.none { it.language != language }) return before
        val revised = chain.map { r -> if (r.language == language) r.inserted else reread(r, w) ?: r.inserted }
        val newTail = revised.joinToString("") { "$it " }
        if (newTail == tail) { chain.forEach { it.language = language }; return before }
        val replaced = replace(tail, newTail)
        if (endAfterLoss(replaced)) return null
        if (replaced != ReplaceResult.Replaced) return before
        if (expectedCaret >= 0) recordExpectedCaret(expectedCaret + newTail.length - tail.length)
        chain.forEachIndexed { i, r -> r.inserted = revised[i]; r.language = language }
        return advanceBefore(before, tail.length, newTail)
    }

    // One earlier word as space would have put it in with [w]'s list: null when that would change more than the word.
    private fun reread(r: Recent, w: TypingWord): String? {
        val decoder = w.decoder
        val language = decoder.model.language
        val scratch = TypingWord(decoder, true).also {
            it.suggestSwearWords = w.suggestSwearWords; it.addsCapitals = w.addsCapitals; it.otherKnows = w.otherKnows
        }
        scratch.reset(r.replay.before)
        r.replay.points.forEachIndexed { i, p -> scratch.letter(r.replay.typed[i].toString(), p.x, p.y, r.replay.grid) }
        val fix = scratch.finish(' ', commit = ::smartWord) { orig, repl -> feedback.blocked(language, orig, repl) }
            ?: return r.replay.typed
        return fix.replacement.takeIf { fix.original == r.replay.typed && ' ' !in it }
    }

    /** The one of the two typing languages [w] isn't reading with, or null without a second one. */
    private fun otherLanguage(w: TypingWord): String? {
        val primary = primaryLanguage ?: return null
        if (w.standIn || w.otherKnows == null) return null
        val second = secondLanguage(primary) ?: return null
        return if (w.decoder.model.language == primary) second else primary
    }
    private fun languageAfter(before: String, current: String, other: String) =
        TypingLanguages.choose(before, current, other) { language, word ->
            models[language]?.let { it.model.index(word) >= 0 || it.model.known(word) || (it.personal?.index(word) ?: -1) >= 0 } == true
        }

    /** Returns the text before the cursor, changed when [revise] let a switch read the sentence's earlier words again. */
    private fun chooseLanguage(w: TypingWord, before: String, revise: Boolean = false): String? {
        if (w.token.isNotEmpty()) return before
        val current = w.decoder.model.language
        val other = otherLanguage(w) ?: return before
        val next = languageAfter(before, current, other)
        if (next != current) models[next]?.let(w::use)
        lastLanguage = w.decoder.model.language
        return if (revise && w.decoder.model.language != current) reviseEarlier(w, before) else before
    }

    // The strip while a word is typed: completions at once, then, after a pause, the model's whole
    // strip with what space will put in. A fix you turned down twice shows as a plain word. Words keep
    // their slots from one strip to the next while the same word is typed ([SteadyStrip]).
    private fun showSuggestions(w: TypingWord?) {
        cancelChip(); shownFix = null
        val reread = again
        if (w != null && reread != null && w.settled && reread.first == w.token) {
            // The word's emoji takes a slot only when no word needs it.
            val emoji = if (reread.second.size < Suggestion.SLOTS) emojiFor(w) else null
            showWord(w.token, Suggestion.withEmoji(reread.second.map(::shown), emoji), null)
            return
        }
        if (w != null && w.token.isNotEmpty()) {
            // A stand-in's strip already is the finished one: nothing there changes after the pause.
            // A field that asked for no suggestions of its own gets no fix: space leaves its words alone.
            // With Keyboard › Autocorrect off the near words still come, as plain words space never puts in.
            val pause = (correctingField || nameField) && !w.standIn && canEndWord()
            val token = w.token
            val typed = shown(Suggestion(token, Suggestion.Kind.Typed))
            showWord(token, Suggestion.withEmoji(w.strip(autocorrect = false).map(::shown), emojiFor(w)),
                if (pause) typed else null, early = pause)
            if (!pause) return
            val fixes = feedback.autocorrect && correctingField
            pendingChip = Runnable {
                pendingChip = null
                if (word === w && w.token == token) {
                    val slots = Suggestion.withEmoji(w.strip(fixes, nearWords = true).map {
                        if (it.kind == Suggestion.Kind.Fix && feedback.blocked(w.decoder.model.language, token, it.text))
                            Suggestion(it.text, Suggestion.Kind.Word) else it
                    }.map(::shown), emojiFor(w))
                    shownFix = slots.firstOrNull { it.kind == Suggestion.Kind.Fix }?.let { token to it.text }
                    showWord(token, slots, typed)
                }
            }.also { main?.postDelayed(it, CHIP_PAUSE_MS) ?: it.run() }
            return
        }
        val b = if (w != null && !symbols && selStart == selEnd) before() else null
        if (w != null && b != null && resumeWord(w, b, moved = false)) { showSuggestions(w); return }
        showPredictions(if (b != null && w?.startsWord(b) == true && TypingWord.boundary(b.lastOrNull())) b else null)
    }
    /** The word being typed's strip, its words kept in their slots ([SteadyStrip]). */
    private fun showWord(token: String, slots: List<Suggestion>, typed: Suggestion?, early: Boolean = false) =
        surface?.shown(steady.arrange(token, slots, typed, early))
    /** Any other strip (next words, a swipe's, nothing): the next word's strip is laid out afresh. */
    private fun showStrip(slots: List<Suggestion>) {
        inside = null
        steady.forget()
        surface?.suggestions(slots)
    }
    /** The current word's emoji when Labs › Keyboard › Emoji suggestions is on and the word names
     * one. The bundled list is read off the main thread the first time; once it is in memory this
     * word's strip is shown again. */
    private fun emojiFor(w: TypingWord): String? {
        if (w.standIn || !feedback.emojiSuggestions) return null
        val list = emoji ?: return null
        val hit = list.match(w.token, w.decoder.model.language)
        if (hit == null && !list.requested) list.load {
            // A pending autocorrect runnable draws this word again with the emoji when it fires.
            // Re-rendering now would cancel and restart its delay, flickering the Fix chip.
            val refresh = Runnable {
                if (pendingChip == null && word === w && w.token.isNotEmpty() && feedback.emojiSuggestions)
                    showSuggestions(w)
            }
            main?.post(refresh) ?: refresh.run()
        }
        return hit
    }

    /** Next words for the text before the cursor, capitalised as shift would be. An empty field with
     * Keyboard tools on leaves the strip's line to the tools instead of sentence starters, and so does a
     * sentence's end with Labs › Keyboard › Keyboard tools between words on too. */
    private fun showPredictions(before: String?) {
        val w = word
        if (w != null && before != null) chooseLanguage(w, before)
        showStrip(if (w != null && before != null && !symbols && canEndWord() &&
            !KeyboardTools.showsInEmptyField(feedback.keyboardTools, before) { afterOnce() } &&
            !KeyboardTools.showsAfterSentence(feedback.keyboardTools && feedback.toolsBetweenWords, before))
            w.predictions(before, capitalize = capsWanted()).map { shown(Suggestion(it, Suggestion.Kind.Next)) } else emptyList())
    }

    /** A slot as the strip shows it: with Labs › Keyboard › Smart quotes on, a word shows the ’ it
     * will insert ("I'm" shows "I’m"). A pick runs [smartWord] over this text again, which leaves a
     * curly apostrophe unchanged. */
    private fun shown(slot: Suggestion) =
        if (smartQuotesHere()) Suggestion(SmartQuotes.word(slot.text), slot.kind) else slot
    private fun before() = if (secure) "" else target.before(BEFORE_REACH).orEmpty()
    private fun endsWith(suffix: String) = !secure && target.before(suffix.length) == suffix
    /** Whether text is selected, from the selection the field last reported ([updateSelection], or its own when the
     * keyboard started on it): getSelectedText waits on the app's main thread (up to 2 s), so it is asked only while
     * that selection is unknown, either end below 0. */
    private fun hasSelection() = if (selStart >= 0 && selEnd >= 0) selStart != selEnd
        else !secure && target.selected()?.isNotEmpty() == true
    // The text after the cursor for one key press: getTextAfterCursor waits on the app's main thread (up to 2 s),
    // and one press asked up to three times (canEndWord, then the strip's fix and its tools).
    private var afterRead = false
    private var afterText: String? = null
    private fun afterOnce(): String? {
        if (!afterRead) { afterRead = true; afterText = target.after(1) }
        return afterText
    }
    private fun canEndWord() = !secure && (afterOnce()?.firstOrNull()?.let {
        !it.isLetterOrDigit() && it !in "'’_/@#"
    } ?: true)
    private fun inputDone() {
        val was = shift.uppercase
        shift.typed()
        if (was != shift.uppercase) showPlane()
    }
    /** The letter a touch near a key's edge types: the key it landed on, or a neighbour within
     * TypingWord.REACH dp ([near], distances in dp) that the word list makes clearly likelier next. Only
     * while autocorrect is on in a word field on the letters page, never in a URL field, and never with caps lock. */
    fun likelierLetter(hit: Char, near: Map<Char, Double>, keys: Collection<Char>): Char {
        val w = word ?: return hit
        if (emojiQuery != null || w.standIn || exactField || near.isEmpty() || symbols || shift.locked || !feedback.autocorrect || !target.connected) return hit
        return w.likelierKey(hit, near, keys)
    }
    /** Shift as the keys show it: letters type capitals while it is on or held. */
    val uppercase get() = shift.uppercase

    /** Labs › Keyboard › Emoji search's query while its field is open: every key types into it instead of the app's
     * field, and nothing typed there is suggested, corrected, learned or remembered ([searchEmoji]). */
    var emojiQuery: EmojiQuery? = null
        private set

    /** The emoji search opened ([query]) or closed (null): the word in progress ends, and shift follows the search
     * (no capital to start it) or the field again. */
    fun searchEmoji(query: EmojiQuery?) {
        fixer?.cancel()
        emojiQuery = query
        adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList())
        refreshCaps(force = true)
    }

    /** A pick from the emoji search goes into the app's field, as a pick from the panel does. */
    fun typeIntoField(value: String) {
        val query = emojiQuery
        emojiQuery = null
        try { type(value) } finally { emojiQuery = query }
    }

    /** While the emoji search is open, [text] goes into its query: true when it did. */
    private fun searched(text: String): Boolean {
        val query = emojiQuery ?: return false
        query.type(text); inputDone()
        return true
    }

    /** Whether the keys' emoji key is there to open the panel: on the letters page only, never on the
     * symbol pages or a number, phone or date pad, where it is the pad key or absent. */
    val emojiAvailable get() = pad == null && !symbols

    // Takes back an autocorrection made on "." when the next character goes straight on, so addresses, domains and file
    // names ("alice.smith@example.com", "github.com", "teh.txt") stay as typed. It is not a refusal of that correction.
    private fun revertDotFixForIdentifier() {
        val last = undo?.takeIf { it.trailing == "." } ?: return
        val b = before()
        if (!b.endsWith(last.committed)) return
        undo = null
        val restored = last.original + "."
        val replaced = replace(last.committed, restored)
        if (replaced == ReplaceResult.Replaced && expectedCaret >= 0) {
            recordExpectedCaret(expectedCaret + restored.length - last.committed.length)
        }
    }

    /** A letter key typed [text] at (x, y) on [grid]'s keys; [explicit] when it was a held option, [aimed] false when the
     * touch slid onto the key, so where it went down says nothing of where you aim. */
    fun letter(text: String, x: Double, y: Double, grid: KeyGrid, explicit: Boolean = false, aimed: Boolean = true) {
        if (searched(text)) return
        if (!target.connected) return
        endComposing()
        // The question about an earlier word stays open while this one is typed.
        val stays = lateStays
        if (stays) fixer?.typing() else if (fixer?.waiting == true) settleFixer()
        val covered = coveredUndo
        val typeAsText = {
            type(text)
            if (!stays) coveredUndo = covered
        }
        val speed = keyIn()
        edited(keepsLate = stays); kept.drop()
        val w = word
        if (w == null || symbols || !text.single().isLetter()) { typeAsText(); return }
        revertDotFixForIdentifier()
        undo = null
        if (w.token.isEmpty()) {
            val b = chooseLanguage(w, takeHeldSpace(before()), revise = true) ?: return
            // A letter at the end of a word already there goes on with it.
            if (!resumeWord(w, b, moved = true)) {
                prefix = b.takeLast(40); w.reset(b)
                if (!w.startsWord(b) || !canEndWord()) { typeAsText(); return }
            }
        }
        clearSpaces()
        if (w.token.length >= TypingWord.MAX_LENGTH) { typeAsText(); return }
        val start = if (expectedCaret >= 0) expectedCaret else minOf(selStart, selEnd)
        recordExpectedCaret(if (start >= 0) start + text.length else -1)
        if (stays) lateTyped += text
        if (commitToTarget(text)) {
            if (explicit) { w.explicit(text); teacher?.untapped() }
            else { w.letter(text, x, y, grid, speed); teacher?.typed(text.single(), x, y, grid, aimed) }
            showSuggestions(w)
            warmFixer(w)
            if (w.token.length == 1) readAhead(w)
        } else { fixer?.cancel(); resetTyping() }
        inputDone()
    }
    /** Labs › Keyboard › Hardware keyboard: whether a physical keyboard's letters and spaces are typed through the word
     * model here — a plain word field whose language has a typing model of its own. A password field, an email, URL or
     * no-suggestion field, a terminal's own text, a number pad and a language English only stands in for all keep their
     * keys exactly as they were: Hox reads none of them. */
    val hardwareTyping get() = correctingField && !secure && !keyEventEditor && !symbols && !literalLayout &&
        word?.standIn == false && target.connected

    /** Labs › Keyboard › Hardware keyboard: [text] is one letter typed on a physical keyboard, as its layout made it (a
     * capital, an accent). It joins the word in progress as the editor's composing text, so the strip offers its fixes
     * and space or a mark puts one in. False when Hox must not type it — no model, no editor, or a caret inside a word
     * Hox didn't start — and the app's own key handling types it as it always did. */
    fun hardwareLetter(text: String): Boolean {
        if (searched(text)) return true
        if (!hardwareTyping || text.length != 1 || !text[0].isLetter()) return false
        val w = word ?: return false
        // A word the keys only took up again was never composed: its next letter stays the app's.
        if (w.resumed) { resetTyping(); return false }
        settleFixer()
        val covered = coveredUndo
        var b = ""
        if (w.token.isEmpty()) {
            b = before()
            if (!w.startsWord(b) || !canEndWord()) { resetTyping(); return false }
        } else if (!wordBeforeCursorMatches(w)) {
            resetTyping(); return false
        }
        edited(); kept.drop(); revertDotFixForIdentifier(); undo = null
        if (w.token.isEmpty()) {
            b = takeHeldSpace(b)
            chooseLanguage(w, b)
            prefix = b.takeLast(40); w.reset(b)
        }
        clearSpaces()
        // Longer than the word the keys read: the letter goes in as text, and the word in progress is left as typed.
        if (w.token.length >= TypingWord.MAX_LENGTH) return type(text).also { coveredUndo = covered }
        val at = when {
            composing && composingStart >= 0 -> composingStart
            expectedCaret >= 0 -> expectedCaret
            else -> minOf(selStart, selEnd)
        }
        // The editor never said where its cursor is: the letter is committed as text, and space still reads the spelling
        // from the text before it.
        if (at < 0) {
            if (!commitToTarget(text)) { resetTyping(); return false }
        } else if (composeToTarget(w.token + text, at)) {
            composing = true; composingStart = at
            recordExpectedCaret(at + w.token.length + text.length)
        } else {
            resetTyping(); return false
        }
        w.hardwareLetter(text)
        showSuggestions(w)
        warmFixer(w)
        inputDone()
        return true
    }

    /** Backspace on a physical keyboard: while a word is composing its last letter goes; otherwise it is the keys'
     * own Delete, which reverts a correction still right before the cursor first ("teh" comes back from "the "). */
    fun hardwareBackspace(): Boolean {
        emojiQuery?.let { it.delete(); inputDone(); return true }
        if (!hardwareTyping) return false
        val w = word
        if (composing && w != null && w.token.isNotEmpty() && !hasSelection()) {
            edited(); kept.drop(); clearSpaces()
            w.pop()
            if (w.token.isEmpty()) {
                if (deleteTrust == DeleteTrust.Ignored || !deleteBeforeTarget(1, codePoints = true)) sendDelete()
                endComposing()
                showStrip(emptyList())
            } else {
                composeToTarget(w.token, composingStart)
                recordExpectedCaret(composingStart + w.token.length)
                showSuggestions(w)
            }
            return true
        }
        delete()
        return true
    }

    /** A key that ends the word in progress (Enter, Tab, an arrow, a shortcut): its composing text is finished as typed —
     * never corrected — and the app takes the key as its own. */
    fun hardwareFinish(): Boolean {
        emojiQuery?.let { it.enter(); return true }
        fixer?.cancel()
        if (!composing) return false
        resetTyping(); clearSpaces(); showStrip(emptyList())
        return false
    }

    // A space a pick held goes in before the next word starts; returns the text before the cursor.
    private fun takeHeldSpace(before: String): String {
        val held = sameAnchor(heldAnchor, before)
        if (!held && !sameAnchor(swipeAnchor, before)) return before
        heldAnchor = null; swipeAnchor = null
        if (!commitToTarget(" ")) return before
        if (expectedCaret >= 0) recordExpectedCaret(expectedCaret + 1)
        return advanceBefore(before, 0, " ")
    }
    /** How a replacement ended. [Intact] means the old text is still in place as far as the editor's answers can
     * tell, so the caller may finish the key as though no replacement had been tried; [Lost] means the delete may
     * have taken it and putting it back failed, so the caller must not add its space or mark over the loss. */
    private enum class ReplaceResult { Replaced, Intact, Lost }

    /** The Delete keys needed for [text] when the editor deletes whole grapheme clusters as text editors do. */
    private fun keyDeleteCount(text: String): Int {
        val breaks = java.text.BreakIterator.getCharacterInstance().apply { setText(text) }
        var count = 0
        while (breaks.next() != java.text.BreakIterator.DONE) count++
        return count
    }

    /** [keys] false: nothing goes as key presses, which an editor's action would overtake. */
    private fun replace(old: String, new: String, keys: Boolean = true): ReplaceResult {
        if (secure || !target.connected) return ReplaceResult.Intact
        // A physical keyboard's word is composing text: it becomes plain text before it is replaced, so the delete and
        // the commit act on what the editor holds.
        endComposing()
        // With a non-empty selection deleteSurroundingText would remove text outside the selection.
        if (hasSelection() || (old.isNotEmpty() && !endsWith(old))) return ReplaceResult.Intact
        val seq = selectionSeq
        val hadKnown = selStart >= 0 && selEnd >= 0
        val base = selStart
        target.beginBatch()
        var asKeys = false
        var removed = false
        var restored = false
        var insertMaybeSent = false
        val ok = try {
            val deleted = old.isEmpty() || run {
                if (deleteTrust != DeleteTrust.Ignored && target.deleteBefore(old.length)) {
                    removed = true
                    return@run true
                }
                if (!keys) return@run false
                // A surrounding-text delete this editor refuses or ignores becomes Delete key presses. The replacement
                // must then go in as keys too: a commit on the faster channel could be applied before them, and the
                // wrong text is worse than no correction. That is only possible when every character has a key —
                // checked before the first delete key goes, so the original word is never deleted for nothing.
                val deleteKeys = keyDeleteCount(old)
                if (deleteKeys > EditorPaste.KEYS_LIMIT) return@run false
                if (old.length > EditorPaste.KEYS_LIMIT || !target.canTypeKeys(old)) return@run false
                if (new.isNotEmpty() && (new.length > EditorPaste.KEYS_LIMIT || !target.canTypeKeys(new))) return@run false
                asKeys = true
                repeat(deleteKeys) { target.sendKey(KeyEvent.KEYCODE_DEL) }
                removed = true
                true
            }
            val inserted = deleted && (if (new.isEmpty()) true else {
                val insertedNew = if (keys) insertIntoTarget(new, forceKeys = asKeys) else target.commit(new)
                if (!insertedNew) insertMaybeSent = if (keys) lastInsertMaybeSent else target.commitThrew
                insertedNew
            })
            // Delete key events carry no answer. Once they are sent the old text may be gone even when the
            // replacement's keys are refused; put it back on the same ordered channel while that is possible. A
            // surrounding-text delete that landed leaves the same loss when the insertion fails, so try it back too.
            // A failed insertion that may already have reached the editor must not be followed by the old text again.
            if (!inserted && !insertMaybeSent && removed && old.isNotEmpty()) restored = insertIntoTarget(old, forceKeys = asKeys)
            inserted
        } finally { target.endBatch() }
        // The old text may have gone back as key presses: a read is answered only once the editor has them.
        if (restored && !keys) endsWith(old)
        if (ok && selectionSeq == seq && hadKnown) {
            val caret = (base - old.length).coerceAtLeast(0) + new.length
            selStart = caret; selEnd = caret
        }
        return when {
            ok -> ReplaceResult.Replaced
            insertMaybeSent -> ReplaceResult.Lost
            !removed || restored -> ReplaceResult.Intact
            else -> ReplaceResult.Lost
        }
    }

    /** A replacement whose old text is gone ends the key here: typing its separator as well would only add text
     * after the loss and make the field harder to understand or repair. */
    private fun endAfterLoss(result: ReplaceResult): Boolean {
        if (result != ReplaceResult.Lost) return false
        adaptive?.forget()
        resetTyping(); clearSpaces(); showStrip(emptyList()); inputDone()
        return true
    }

    /** A strip slot was tapped. What was typed, a fix or a word goes in with its space, unless the text
     * after the cursor already starts with a space or closing mark: then the space waits for the next
     * key that starts a word. A space right after a picked word is swallowed (it still counts towards
     * double-space), and a closing mark takes its place (in a URL field, also / and the other joiners).
     * A next word picked right after a word with no space yet ("up to‸ best") puts that space in first,
     * where the strip offers next words ([showPredictions]: nothing letter-like after the cursor, so never
     * inside a word); and a word being typed with a letter after the cursor (Gmail's Smart Compose text)
     * goes in with its space before that text rather than a tap that does nothing. A word offered for one the cursor
     * came back to ([rereadWord]) goes in alone: the cursor stays at its end and the space waits for the next word. */
    fun pickSuggestion(text: String) {
        val w = word ?: return
        settleFixer()
        inside?.let { pickInside(it, text); return }
        if (pickSwiped(text) || pickRemoved(text)) return
        edited()
        if (secure || (symbols && w.token.isEmpty())) return
        val old = w.token
        val b = before()
        if (old.isNotEmpty() && !wordBeforeCursorMatches(w, b)) { resetTyping(); showStrip(emptyList()); return }
        val reread = old.isNotEmpty() && w.settled && again?.first == old
        // The app put letters right after the cursor since: that is another word now.
        if (reread && !canEndWord()) { resetTyping(); showStrip(emptyList()); return }
        val lead = old.isEmpty() && canEndWord() && !w.startsWord(b) && TypingWord.endsBareWord(b)
        // A next word goes in only where the strip offers next words: never before a letter, as inside a word.
        if (old.isEmpty() && (!canEndWord() || (!lead && !w.startsWord(b)))) return
        val holds = reread || SpaceRules.separates(afterOnce())
        clearSpaces()
        val committed = smartWord(text)
        // Adaptive touch: a pick of the same length teaches the letters it changed, and tapping what was typed over the
        // fix space would make teaches all of them.
        teacher?.let { t ->
            if (old.isNotEmpty() && !reread) t.picked(old, text, overCorrection = text == old && feedback.autocorrect && correctingField &&
                w.replacement() != null, before = b)
        }
        // Labs › Keyboard › Learn new words: what was typed, tapped as typed, is a spelling you keep.
        val keptBefore = if (old.isNotEmpty() && sameSpelling(text, old)) b.dropLast(old.length) else null
        val inserted = (if (lead) " " else "") + (if (holds) committed else "$committed ")
        val replaced = replace(old, inserted)
        if (endAfterLoss(replaced)) return
        if (replaced == ReplaceResult.Replaced) {
            if (keptBefore != null) learn(w, old, keptBefore)
            // Looser fast taps: a correction picked for a fast word says its taps strayed further than they were read.
            if (old.isNotEmpty() && !reread) tuner?.picked(old, text, w.speed)
            resetTyping()
            val after = advanceBefore(b, old.length, inserted)
            if (holds) heldAnchor = after else pickedAnchor = after
            showPredictions(after)
            inputDone()
        }
    }

    // A fix of the word before alone ("your dog" to "you're dog") refused with one next word counts for that word whatever
    // follows it, in a slot of its own: a refused fix of the word by itself says nothing of it beside a next word.
    private fun firstWordAlone(original: String, replacement: String): Pair<String, String>? {
        val next = " " + original.substringAfterLast(' ', "").ifEmpty { return null }
        if (!replacement.endsWith(next)) return null
        val first = original.dropLast(next.length); val fixed = replacement.dropLast(next.length)
        return if (first.isEmpty() || fixed.isEmpty() || first == fixed) null else "$first \u2026" to "$fixed \u2026"
    }
    private fun refused(language: String, original: String, replacement: String) = feedback.blocked(language, original, replacement) ||
        firstWordAlone(original, replacement)?.let { feedback.blocked(language, it.first, it.second) } == true

    private fun sameSpelling(a: String, b: String) = a.replace('\u2019', '\'') == b.replace('\u2019', '\'')

    /** Labs › Keyboard › Learn new words: the word an undone autocorrection put back ends unchanged here, [b] the text
     * before the cursor as it ends: it is a spelling you kept. */
    private fun learnKept(b: String) {
        val w = word
        val k = kept.ended(b, w?.token, w?.decoder?.model?.language) ?: return
        learn(w ?: return, k.word, k.before)
    }

    /** Labs › Keyboard › Learn new words: [typed], kept as typed after [before], joins the personal dictionary when no
     * dictionary knows it. Only in a field Hox may learn from that reads words with a model of its own: never a
     * password, URL or incognito field, nor a stand-in's keys. */
    private fun learn(w: TypingWord, typed: String, before: String) {
        val add = learnWord ?: return
        if (!LearnedWords.allowed(feedback.learnWords, secure, exactField, keyEventEditor, learnsTyping, w.standIn)) return
        val spelling = LearnedWords.candidate(typed, before, { w.decoder.model.code(it) != 0 }, w::knows,
            blocked = { w.decoder.model.neverSuggest.blocks(it, false, -1) }) ?: return
        add(spelling, w.decoder.model.language)
    }

    /** A word a pick, autocorrection or swipe commits: with Labs › Keyboard › Smart quotes on, its
     * straight apostrophes go in as ’ ("don't" becomes "don’t"). Off, it is exactly the text offered. */
    private fun smartWord(text: String) = if (smartQuotesHere()) SmartQuotes.word(text) else text

    /** Whether Labs › Keyboard › Smart quotes applies at the cursor: its toggle on, in a plain text
     * field, and not in a password, email, URL or TYPE_NULL field (a terminal), whose text must keep
     * the straight quotes it has always taken. */
    private fun smartQuotesHere(): Boolean = feedback.smartQuotes && plainTextField()

    /** Labs › Keyboard › Closing quotes take the space (#3001): a " or ” typed while a quote is open in the
     * paragraph replaces the one space before the cursor, whoever typed it ("see you soon " then " gives
     * "see you soon"), going in as ” with Smart quotes. It reads only the text, so the space survives the
     * switch to ?123. Off, or outside a plain text field, the quote goes in as before. */
    private fun closeQuote(mark: Char): Boolean {
        val b = before()
        if (!feedback.closingQuoteTakesSpace || exactField || !plainTextField() || !b.endsWith(" ")) return false
        if (!SpaceRules.closingQuoteTakesSpace(target.before(SpaceRules.QUOTE_LOOKBACK).orEmpty())) return false
        edited()
        val placed = (if (mark == '"' && smartQuotesHere()) SmartQuotes.CLOSING_DOUBLE else mark).toString()
        clearSpaces()
        val replaced = replace(" ", placed)
        if (endAfterLoss(replaced)) return true
        if (replaced != ReplaceResult.Replaced) return false
        typedOnSymbols(placed)
        resetTyping(); showPredictions(advanceBefore(b, 1, placed)); inputDone()
        return true
    }

    /** A plain text field: not a password, email, URL or TYPE_NULL field (a terminal). */
    private fun plainTextField(): Boolean {
        if (secure) return false
        val type = editor?.inputType ?: 0
        return (type and InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT && FieldKind.of(type) == FieldKind.Text
    }

    /** The space bar, tapped at [point] in [grid]'s coordinates (null off the letters page). Returns false when the
     * editor refused the space, so a physical keyboard can pass the key to the app. */
    fun space(point: KeyPoint? = null, grid: KeyGrid? = null): Boolean {
        if (searched(" ")) return true
        val onSymbols = symbols
        val typed = typeSpace(point, grid)
        if (typed) typedOnSymbols(" ")
        // The page's strip was empty: the letters have their next words.
        if (onSymbols && !symbols) spaceAnchor?.let(::showPredictions)
        return typed
    }

    private fun typeSpace(point: KeyPoint?, grid: KeyGrid?): Boolean {
        if (!target.connected) return false
        settleFixer()
        keyIn()
        edited()
        // The word a physical keyboard typed is composing text: a space replaces it, so it becomes plain text first.
        endComposing()
        val now = clock()
        val b = before()
        when {
            // The text after the cursor already separates the picked word, so the pick held its space
            // instead of typing one: a space press puts that space in, where it can be seen, and the next
            // word typed lands between the two spaces; a quick second press is the double-space period.
            sameAnchor(heldAnchor, b) -> {
                clearSpaces(); resetTyping()
                val ok = commitToTarget(" ")
                if (ok) afterSpace(now, advanceBefore(b, 0, " "))
                return ok || lastInsertMaybeSent
            }
            sameAnchor(pickedAnchor, b) -> { clearSpaces(); spaceAnchor = b; spaceAt = now; showPredictions(b); return true }
            (word != null || (wordField && literalLayout)) && !exactField && sameAnchor(spaceAnchor, b) &&
                now - spaceAt <= SpaceRules.DOUBLE_SPACE_MS && SpaceRules.periodFits(b) -> {
                clearSpaces()
                // Mid-text a space already follows the cursor: the period takes the place of the space
                // before it and keeps the one after ("hello beautiful. world", never a double space), and
                // the next word still gets its space from the one that follows.
                val follows = afterOnce()?.firstOrNull() == ' '
                val period = if (follows) "." else ". "
                val replaced = replace(" ", period)
                if (endAfterLoss(replaced)) return true
                if (replaced == ReplaceResult.Replaced) {
                    resetTyping()
                    val after = advanceBefore(b, 1, period)
                    if (follows) heldAnchor = after
                    showPredictions(after); inputDone(); return true
                }
            }
        }
        // Space never changes a swiped word: it is a reading, not a typo (iPhone Hox).
        val afterSwipe = sameAnchor(swipeAnchor, b)
        clearSpaces()
        val w = word
        var question: LateQuestion? = null
        var questionSpeed = 0.0
        var shown = ""
        if (w != null && !symbols && !exactField && canEndWord() && !afterSwipe) {
            val old = w.token; val lang = w.decoder.model.language
            val replay = w.replay()
            // Your text replacements first, whatever autocorrect is set to; they never offer an undo.
            val swap = if (w.settled) null else w.textReplacement(b)
            if (swap != null) {
                val inserted = smartWord(swap.replacement) + " "
                val replaced = replace(swap.original, inserted)
                if (endAfterLoss(replaced)) return true
                if (replaced == ReplaceResult.Replaced) {
                    teachEnd(b, swap); resetTyping()
                    afterSpace(now, advanceBefore(b, swap.original.length, inserted))
                    if (feedback.marksTakeFixSpace) fixedAnchor = spaceAnchor
                    return true
                }
            }
            if (feedback.autocorrect && correctingField && old.isNotEmpty() && wordBeforeCursorMatches(w, b)) {
                val speed = w.speed
                offerModel(w)
                val fix = w.finish(' ', point, grid, ::smartWord) { orig, repl -> refused(lang, orig, repl) }
                question = w.question; questionSpeed = speed; shown = old
                if (fix != null) {
                    val replaced = replace(fix.original, fix.replacement + " ")
                    if (endAfterLoss(replaced)) return true
                    if (replaced == ReplaceResult.Replaced) {
                        cancelChip()
                        if (fix.original == old && ' ' !in fix.replacement) remember(replay, fix.replacement, lang) else recent.clear()
                        undo = Undo(lang, fix.original, fix.replacement, speed)
                        if (expectedCaret >= 0) recordExpectedCaret(expectedCaret + fix.replacement.length + 1 - fix.original.length)
                        teachEnd(b, fix); w.reset()
                        afterSpace(now, advanceBefore(b, fix.original.length, fix.replacement + " "))
                        if (feedback.marksTakeFixSpace) fixedAnchor = spaceAnchor
                        if (feedback.keyboardTools) surface?.toolsChanged()
                        spaceAnchor?.let { after -> question?.let { askModel(it, fix.replacement, " ", speed, after) } }
                        return true
                    }
                    question = null
                }
            }
        }
        teachEnd(b); learnKept(b)
        val typedWord = w?.takeIf { !symbols && !exactField && !afterSwipe && it.token.isNotEmpty() && wordBeforeCursorMatches(it, b) }
        val typedReplay = typedWord?.replay()
        val caret = if (expectedCaret >= 0) expectedCaret else selStart
        val ok = commitToTarget(" ")
        if (ok && typedReplay != null) remember(typedReplay, typedReplay.typed, typedWord.decoder.model.language) else recent.clear()
        resetTyping()
        if (ok) {
            afterSpace(now, advanceBefore(b, 0, " "))
            spaceAnchor?.let { after ->
                question?.let { askModel(it, shown, " ", questionSpeed, after, if (caret >= 0) caret + 1 else -1) }
            }
        } else inputDone()
        return ok || lastInsertMaybeSent
    }
    private fun afterSpace(now: Long, space: String) {
        // The sentence may have just shown it is in the other typing language: its earlier words are read again first.
        val current = word
        val after = if (current != null) chooseLanguage(current, space, revise = true) ?: return else space
        spaceAnchor = after; spaceAt = now
        showPredictions(after); inputDone()
    }

    /** A quote key's own character (' or ") as it goes in: Labs › Keyboard › Smart quotes makes it
     * ’ or ‘ and “ or ” by the text before the cursor; off, and in a password field or an email or
     * URL field, it is exactly the key's character. The keys' long-press alternates never come here:
     * they type what they show. Returns false when the editor refused the text. */
    fun quote(value: Char): Boolean {
        if (searched(value.toString())) return true
        if (!target.connected) return false
        if (value != '\'' || !lateStaysAtApostrophe) settleFixer()
        val covered = coveredUndo
        if (value == '"' && closeQuote(value)) return true
        val b = before()
        val placed = if (smartQuotesHere()) SmartQuotes.typed(value, b.lastOrNull()) else value
        if (value == '\'') joinApostrophe(placed, b)?.let { return it }
        return type(placed.toString()).also { coveredUndo = covered }
    }

    /** An apostrophe typed inside a word ("don't", "o'clock") goes in as [placed] and the word goes on, whichever key it
     * came from. Null where it ends the word or starts one, as after an elision; else whether the editor took it. */
    private fun joinApostrophe(placed: Char, b: String): Boolean? {
        val w = word ?: return null
        if (w.token.isEmpty() || !wordBeforeCursorMatches(w, b) || !canEndWord() || w.startsWord(b + placed)) return null
        val stays = lateStays
        if (stays) fixer?.typing()
        keyIn(); edited(keepsLate = stays); kept.drop(); undo = null; clearSpaces()
        val str = placed.toString()
        if (stays) lateTyped += str
        val start = if (expectedCaret >= 0) expectedCaret else minOf(selStart, selEnd)
        recordExpectedCaret(if (start >= 0) start + str.length else -1)
        // Over a physical keyboard's composing word the apostrophe joins it: a commit would replace
        // the whole region (commitText does), eating the word, so the region is extended instead and
        // the next letter replaces it whole, as it does after every letter.
        val ok = if (composing && composingStart >= 0) composeToTarget(w.token + str, composingStart)
            else commitToTarget(str)
        if (ok) {
            typedOnSymbols(str)
            w.apostrophe(str)
            teacher?.untapped()
            showSuggestions(w)
        } else { fixer?.cancel(); resetTyping() }
        inputDone()
        return ok || lastInsertMaybeSent
    }

    /** [mark] typed right after a picked or swiped word, [before] its end: in a French sentence ? ! ; : keep the no-break
     * space a dictation writes ([FrenchSpacing]). Only where people write text: not a URL, email or password field, a web
     * page's own field, or one that asks for no corrections, as code editors do. */
    private fun frenchMark(mark: String, before: String): String {
        val w = word ?: return mark
        if (mark.length != 1 || mark[0] !in "?!;:" || w.standIn || w.decoder.model.language != "fr") return mark
        val variation = (editor?.inputType ?: 0) and InputType.TYPE_MASK_VARIATION
        if (!correctingField || !plainTextField() || variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT) return mark
        return FrenchSpacing.typed(mark, before, "fr")
    }

    fun type(value: String): Boolean {
        if (searched(value)) return true
        if (!target.connected) return false
        // An apostrophe inside a word leaves the model's question open as a letter does.
        val apostrophe = value == "'" || value == "\u2019"
        val stays = apostrophe && lateStaysAtApostrophe
        if (stays) fixer?.typing() else settleFixer()
        val covered = coveredUndo
        // A held key's or the period key's apostrophe: the one it shows, never made a smart one.
        if (apostrophe) joinApostrophe(value[0], before())?.let { return it }
        keyIn()
        edited(keepsLate = stays)
        // A mark or digit committed over a physical keyboard's word would replace it, as commitText does.
        endComposing()
        if (value == " ") return space().also { coveredUndo = covered }
        if (value == SmartQuotes.CLOSING_DOUBLE.toString() && closeQuote(SmartQuotes.CLOSING_DOUBLE)) return true
        if (value.length == 1 && (value[0].isLetterOrDigit() || value[0] in "_-@/")) revertDotFixForIdentifier()
        var decadeResult = ReplaceResult.Intact
        val b = SmartQuotes.decade(value, before()) { old, new ->
            if (!smartQuotesHere()) false else {
                decadeResult = replace(old, new)
                decadeResult == ReplaceResult.Replaced
            }
        } // "anni ‘" + "8"
        if (endAfterLoss(decadeResult)) return true
        // An emoji ends a word as a mark does ("teh😂" is "the😂").
        val mark = (value.length == 1 && TypingWord.endsWord(value[0])) || EmojiText.isEmoji(value)
        // A clause-ending mark takes the space a picked suggestion, an autocorrection or a text replacement typed
        // ("Hello,", or "Hello, " with Space after punctuation); in a URL field, so does any mark that joins a word
        // ("github." and "github/", never "github /").
        val turned = sameAnchor(turnedAnchor, b) && b.removeSuffix(" ").let { frenchMark(value, it) != value }
        val typedSpace = sameAnchor(pickedAnchor, b) || sameAnchor(fixedAnchor, b) || turned
        if (value.length == 1 && SpaceRules.takesPickedSpace(value[0], exactField) && typedSpace && b.endsWith(" ")) {
            clearSpaces()
            // Labs › Keyboard › Space after punctuation: the space goes after the mark instead ("here, "), and a space
            // typed next is swallowed as one after a pick is.
            val moves = feedback.marksKeepSpace && SpaceRules.movesPickedSpace(value[0], exactField)
            val marked = frenchMark(value, b.dropLast(1))
            val inserted = if (moves) "$marked " else marked
            val replaced = replace(" ", inserted)
            if (endAfterLoss(replaced)) return true
            if (replaced == ReplaceResult.Replaced) {
                typedOnSymbols(value)
                resetTyping()
                val after = advanceBefore(b, 1, inserted)
                if (moves) pickedAnchor = after else if (marked != value) frenchAnchor = after
                showPredictions(after); inputDone(); return true
            }
        }
        // Anything that starts another word puts a held space in first; marks go against the word.
        val afterSwipe = sameAnchor(swipeAnchor, b)
        val placed = if (afterSwipe || turned || sameAnchor(heldAnchor, b)) frenchMark(value, b) else value
        val text = if (value.any { it in SpaceRules.JOINERS || it.isWhitespace() }) b else takeHeldSpace(b)
        clearSpaces()
        val w = word
        var question: LateQuestion? = null
        var last: LateQuestion? = null
        var questionSpeed = 0.0
        var shown = ""
        if (mark && w != null && pad == null && !exactField && canEndWord() && !afterSwipe) {
            val swap = if (w.settled) null else w.textReplacement(text)
            if (swap != null) {
                val inserted = smartWord(swap.replacement) + value
                val replaced = replace(swap.original, inserted)
                if (endAfterLoss(replaced)) return true
                if (replaced == ReplaceResult.Replaced) {
                    typedOnSymbols(value)
                    teachEnd(text, swap); resetTyping()
                    showPredictions(advanceBefore(text, swap.original.length, inserted)); inputDone(); return true
                }
            }
            if (feedback.autocorrect && correctingField && w.token.isNotEmpty() && wordBeforeCursorMatches(w, text)) {
                val lang = w.decoder.model.language
                val speed = w.speed
                offerModel(w)
                shown = w.token
                val fix = w.finish(value[0], commit = ::smartWord) { orig, repl -> refused(lang, orig, repl) }
                question = w.question; last = w.last; questionSpeed = speed
                if (fix != null) {
                    val replaced = replace(fix.original, fix.replacement + value)
                    if (endAfterLoss(replaced)) return true
                    if (replaced == ReplaceResult.Replaced) {
                        typedOnSymbols(value)
                        cancelChip()
                        val caretBase = if (expectedCaret >= 0) expectedCaret else selStart
                        teachEnd(text, fix)
                        w.reset()
                        undo = Undo(lang, fix.original, fix.replacement, speed, trailing = value)
                        if (caretBase >= 0) recordExpectedCaret(caretBase + fix.replacement.length + value.length - fix.original.length)
                        val after = advanceBefore(text, fix.original.length, fix.replacement + value)
                        showPredictions(after)
                        if (feedback.keyboardTools) surface?.toolsChanged()
                        inputDone()
                        askModel(question, fix.replacement, value, speed, after, last = last)
                        return true
                    }
                    question = null; last = null
                }
            }
        }
        // A mark, digit or Return ends the word as typed; a letter outside a word, or an emoji, is nothing to follow.
        if (value.length == 1 && !value[0].isLetter()) teachEnd(text) else adaptive?.forget()
        if (mark) learnKept(b)
        val caret = if (expectedCaret >= 0) expectedCaret else selStart
        resetTyping()
        if (stays) lateTyped += placed
        val ok = commitToTarget(placed)
        if (!ok) fixer?.cancel()
        if (ok) typedOnSymbols(value)
        if (ok && placed != value) frenchAnchor = advanceBefore(text, 0, placed)
        // Next words follow a word: never a letter that went in as text, inside or beyond one.
        showPredictions(if (w != null && ok && !(value.length == 1 && value[0].isLetter())) advanceBefore(text, 0, placed) else null)
        // A digit neither changes shift nor is changed by it (the number row's own rule): a tapped shift
        // stays on for the next letter instead of being consumed here.
        if (value.length != 1 || !value[0].isDigit()) inputDone()
        if (ok) askModel(question, shown, value, questionSpeed, advanceBefore(text, 0, value),
            if (caret >= 0) caret + value.length else -1, last)
        return ok || lastInsertMaybeSent
    }

    private fun exposeCoveredUndo() {
        val covered = coveredUndo ?: return
        val text = before()
        val exposed = when {
            sameAnchor(covered.anchor, text) -> covered.undo to covered.caret
            covered.undo.trailing.isNotEmpty() && sameAnchor(covered.anchor.dropLast(covered.undo.trailing.length), text) ->
                covered.undo.copy(trailing = "") to covered.caret - covered.undo.trailing.length
            else -> return
        }
        val caret = cachedCaret
        if (covered.caret >= 0 && caret >= 0 && caret != exposed.second) return
        undo = exposed.first
        coveredUndo = null
        if (feedback.keyboardTools) surface?.toolsChanged()
    }

    fun delete() {
        emojiQuery?.let { it.delete(); return }
        if (!target.connected) return
        fixer?.cancel()
        // An edit between two shift taps breaks the double tap: shift, Delete, shift is two single shifts.
        shift.forgetTap()
        endComposing()
        keyIn(); kept.drop()
        // Hox's own Delete is the person removing text, so a field that then empties was cleared by them.
        tracker.keyboardRemoved()
        // A TYPE_NULL field's text can't be read back, and its editor takes no surrounding-text delete: a
        // delete is the key press itself, one per call, and a held key repeats the call as Gboard's does.
        if (keyEventEditor) {
            edited(); clearSpaces(); resetTyping(); adaptive?.forget(); showStrip(emptyList())
            target.sendKey(KeyEvent.KEYCODE_DEL)
            return
        }
        if (deleteSwiped()) return
        edited()
        exposeCoveredUndo()
        val b = before()
        // A pick that held its space typed none of its own — one already follows the cursor — so there is
        // nothing to take back: Delete removes a character as always, and the held space stays pending
        // for the next word, re-anchored below to the word as it now stands.
        val held = heldAnchor?.takeIf { sameAnchor(it, b) }
        val french = sameAnchor(frenchAnchor, b)
        clearSpaces()
        if (french && replace(b.takeLast(2), "") == ReplaceResult.Replaced) {
            undo = null; resetTyping(); showStrip(emptyList()); refreshCaps(); return
        }
        val last = undo
        undo = null
        if (last != null && revert(last)) {
            if (feedback.keyboardTools) surface?.toolsChanged()
            showStrip(listOf(Suggestion(last.original.substringAfterLast(' '), Suggestion.Kind.Typed))); return
        }
        val w = word
        // An editor that has never reported a selection since the field opened (a canvas bridge) may hold one the cached
        // cursor knows nothing of: Delete then reads it, as it would delete the character before the selection otherwise.
        val selecting = hasSelection() || (!secure && selectionSeq == reportsAtStart && !target.selected().isNullOrEmpty())
        val track = w != null && w.token.isNotEmpty() && !selecting && wordBeforeCursorMatches(w, b)
        var left = b
        if (selecting) { adaptive?.forget(); deleteSelected(); resetTyping() }
        else {
            // Adaptive touch: a letter erased and retyped at the same place teaches where the first tap meant to go.
            teacher?.willDelete(b)
            // A whole character as people see it: 👍🏽, a flag or a family is one, as on Gboard.
            val cluster = if (track || secure) 1 else DeleteSlide.lastCharacter(b, 32)
            left = b.dropLast(cluster)
            // Drop the letter before the editor does: an editor in Hox's own process reports the new
            // selection during the delete call, and that report must find the word already shorter.
            if (track) { w!!.pop(); if (expectedCaret >= 0) recordExpectedCaret(expectedCaret - 1) }
            // Text that can't be read back (an editor that answers null or nothing, as a canvas or WebView editor may) can't
            // be measured for a surrounding-text delete, which such an editor may also accept and ignore: the key press
            // is what every editor acts on. A password's text is never read, so it keeps the delete it always had.
            if (!deleteSurrounding(b, cluster)) sendDelete()
            if (held != null) {
                // Re-anchor the held space to the shorter word; once the text before the cursor ends in a
                // separator of its own, no held space is needed any more.
                val now = before()
                heldAnchor = now.takeIf { it.isNotEmpty() && !it.last().isWhitespace() }
            }
            if (!track) resetTyping()
        }
        exposeCoveredUndo()
        // Deleted back into a word: the strip reads what is left of it.
        if (w != null && (w.token.isNotEmpty() || (!track && undo == null && resumeWord(w, left, moved = true)))) showSuggestions(w)
        else showStrip(emptyList())
    }
    // Whether this field's surrounding-text delete does anything: some editors (a contenteditable or canvas bridge) answer
    // true and leave the text alone. It is checked lazily, from the text each Delete reads anyway: a delete that left that
    // text as it was before the previous one is "unchanged", and only a second unchanged one in a row means the field ignores
    // it (one alone may be a read that is stale for a moment, in an editor that applies edits later). Such a field then gets
    // the Delete key press from then on. A delete that is followed by a changed text is never checked again. The Delete key
    // is never sent in the same call as a surrounding-text delete that was accepted, so a stale read cannot delete twice.
    /** [selectionSeq] when the field opened: unchanged, the editor has reported no selection since. */
    private var reportsAtStart = 0
    private enum class DeleteTrust { Unknown, Works, Ignored }
    private var deleteTrust = DeleteTrust.Unknown
    /** A field that ignores surrounding-text deletes, remembered by what identifies it (app, input type, action and id).
     * A restart — a web editor's bridge restarts the input on every key — must not pay the two lost deletes of proving
     * it again. Bounded; the oldest entries go first. */
    private data class DeleteMemoryKey(val packageName: String?, val inputType: Int, val imeOptions: Int, val fieldId: Int)
    private var deleteMemoryKey: DeleteMemoryKey? = null
    private val keyDeletingEditors = object : LinkedHashMap<DeleteMemoryKey, Unit>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DeleteMemoryKey, Unit>?) = size > 32
    }
    /** What the last accepted surrounding-text delete read before it, to compare with the next read: valid only when no other
     * edit came in between ([edits] then one higher), and [unchanged] reads in a row had already found no change. The cursor
     * was at [caret] (-1: unknown) and the delete took [size] units: a text that changed with the cursor anywhere else was
     * moved by the person or the app, not by the delete. */
    private class DeleteCheck(val before: String, val edits: Int, val unchanged: Int, val caret: Int, val size: Int)
    private var deleteCheck: DeleteCheck? = null

    /** Deletes the character (or [cluster] units) before the cursor by surrounding text; false when the editor took no
     * such delete, or is known to ignore it, in which case the caller sends the Delete key. [before] is the text read
     * before the cursor, which the delete is checked against on the next call. */
    private fun deleteSurrounding(before: String, cluster: Int): Boolean {
        if (deleteTrust == DeleteTrust.Ignored || (!secure && before.isEmpty())) return false
        val prev = deleteCheck
        deleteCheck = null
        var unchanged = 0
        if (!secure && deleteTrust == DeleteTrust.Unknown && prev != null && prev.edits + 1 == edits) {
            // The cursor as the delete leaves it: moved back by what it took (the editor reports that, or the cache
            // estimates it), or still where it was (an editor that ignores the delete and reports as much).
            val tookIt = prev.caret < 0 || selStart == prev.caret - prev.size
            val stayed = prev.caret < 0 || tookIt || selStart == prev.caret
            if (before != prev.before) { if (tookIt) deleteTrust = DeleteTrust.Works }
            else if (stayed) {
                unchanged = prev.unchanged + 1
                if (unchanged >= 2) {
                    deleteTrust = DeleteTrust.Ignored
                    deleteMemoryKey?.let { keyDeletingEditors[it] = Unit }
                    return false
                }
            }
        }
        val caret = selStart
        val size = maxOf(cluster, 1)
        if (!(if (cluster > 1) deleteBeforeTarget(cluster) else deleteBeforeTarget(1, codePoints = true))) return false
        // A password's text is never read, and a text that is one repeated character (or two) looks the same after a
        // delete: neither can tell anything.
        if (!secure && deleteTrust == DeleteTrust.Unknown && before.length > 2 &&
            before.drop(1) != before.dropLast(1) && before.drop(2) != before.dropLast(2)) deleteCheck = DeleteCheck(before, edits, unchanged, caret, size)
        return true
    }

    /** Delete with text believed selected. The cursor the editor last reported may be stale (a canvas editor's, or one
     * restarting on every key), and committing nothing over no selection does nothing at all: so the selection is
     * confirmed by reading it, and anything short of a confirmed selection is the Delete key press, which removes
     * the selection or else one character. The key press leaves no selection, so the cached one is collapsed. */
    private fun deleteSelected() {
        val live = if (secure) null else target.selected()
        val seq = selectionSeq
        // An editor that has reported no selection may hold one the cache knows only as a cursor: the text goes from the
        // selection's start, which is [live] before that cursor, not at the cursor itself.
        val unreported = seq == reportsAtStart && selStart >= 0 && selStart == selEnd
        val end = selStart
        // A field known to ignore its edits must not try the commit first: one that answers true and does nothing
        // would swallow the delete.
        if (!live.isNullOrEmpty() && deleteTrust != DeleteTrust.Ignored && commitToTarget("")) {
            if (unreported && selectionSeq == seq) { val caret = (end - live.length).coerceAtLeast(0); selStart = caret; selEnd = caret }
            return
        }
        sendDelete()
        if (selStart >= 0 && selEnd >= 0) { val caret = minOf(selStart, selEnd); selStart = caret; selEnd = caret }
    }

    /** A clipboard item pasted as text: a hardware-typed word still composing is finished first, so the paste
     * lands after it instead of replacing it. */
    fun pasteText(text: String): Boolean {
        endComposing()
        val inserted = EditorPaste.text(target, text)
        if (inserted) pasted() else resetTyping()
        return inserted
    }

    /** Text went in through the editor's own paste (the strip's Paste tool): the word in progress is not
     * what is before the cursor any more. */
    fun pasted() { edited(); pastedAt = edits; adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList()) }

    /** Whether shift is held down now: Enter pressed with it breaks the line ([enter]). */
    val shiftHeld get() = shift.held

    /** The Enter key. [lineBreak]: shift was held as it went down, which asks a field of several lines for a line break where
     * Enter alone would send. */
    fun enter(lineBreak: Boolean = shift.held) {
        emojiQuery?.let { it.enter(); return }
        settleFixer()
        edited()
        endComposing()
        val b = if (keyEventEditor) "" else before()
        val info = editor
        val breaks = info != null && (EnterPress.breaksLine(info.inputType, info.imeOptions, info.actionLabel) ||
            (lineBreak && EnterPress.multiLine(info.inputType)))
        // A text replacement that ends the text goes in before the line break or the editor's action;
        // teach adaptive touch before resetting the word in progress.
        val ending = word?.takeIf { !keyEventEditor && !exactField && canEndWord() }
        val swap = ending?.takeUnless { it.settled }?.textReplacement(b)
        val replacement = swap?.let { replace(it.original, smartWord(it.replacement)) }
        if (replacement != null && endAfterLoss(replacement)) return
        val ended = if (swap == null && ending != null) endedByEnter(ending, b, breaks) else null
        var fixed = ended?.fix
        var last = ended?.last
        val typed = word?.token.orEmpty()
        val caret = if (expectedCaret >= 0) expectedCaret else selStart
        if (fixed != null) {
            // A line break goes in with the fix, as space's does; an action runs once the fix is in the editor.
            val replaced = if (breaks) replace(fixed.original, fixed.replacement + "\n")
                else replace(fixed.original, fixed.replacement, keys = false)
            if (endAfterLoss(replaced)) return
            if (replaced != ReplaceResult.Replaced) { fixed = null; last = null }
        }
        val afterSwap = if (swap != null && replacement == ReplaceResult.Replaced) {
            teachEnd(b, swap)
            advanceBefore(b, swap.original.length, smartWord(swap.replacement))
        } else {
            if (!keyEventEditor) teachEnd(b, fixed)
            if (fixed == null) b else advanceBefore(b, fixed.original.length, fixed.replacement)
        }
        resetTyping(); clearSpaces(); showStrip(emptyList())
        typedOnSymbols("\n")
        if (breaks && fixed != null) { brokeLine(fixed, ended, afterSwap, caret, last); return }
        // Only a multi-line field takes "\n" as text; a one-line field without an action gets the Enter key (#2864).
        when (if (breaks) EnterPress.LineBreak else EnterPress.run(target, info?.inputType ?: (InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE),
            info?.imeOptions ?: 0, info?.actionLabel, info?.actionId ?: 0)) {
            EnterPress.Action -> tracker.sent()
            EnterPress.LineBreak -> when {
                !commitToTarget("\n") -> inputDone()
                // The editor ignored its action after the fix went in: the line break follows it as in any other field.
                fixed != null -> brokeLine(fixed, ended, afterSwap, caret, null)
                else -> {
                    val after = advanceBefore(afterSwap, 0, "\n")
                    if (word != null) showPredictions(after)
                    inputDone()
                    askModel(null, typed, "\n", ended?.speed ?: 0.0, after, if (caret >= 0) caret + 1 else -1, last)
                }
            }
            EnterPress.Key -> if (!keyEventEditor) {
                showPredictions(if (word != null) advanceBefore(afterSwap, 0, "\n") else null); inputDone()
            }
        }
    }

    private class EndedByEnter(val fix: Correction?, val last: LateQuestion?, val speed: Double, val language: String)

    /** What Enter does to the word it ends, [b] the text before the cursor: the fix the strip shows, when space would put
     * that one in, and nothing else. The word before stays, and so does a word whose fix isn't shown yet: a message is gone
     * once sent. Where Enter only [breaks] the line the model may be asked about the word, as after a full stop; an Enter
     * that sends never asks. */
    private fun endedByEnter(w: TypingWord, b: String, breaks: Boolean): EndedByEnter? {
        if (symbols || !feedback.autocorrect || !correctingField || w.token.isEmpty() || !wordBeforeCursorMatches(w, b)) return null
        val token = w.token; val lang = w.decoder.model.language; val speed = w.speed
        val shown = shownFix?.takeIf { it.first == token }?.second
        if (breaks) offerModel(w) else w.modelSearch = null
        val found = w.finish('\n', commit = ::smartWord) { orig, repl -> refused(lang, orig, repl) }
        val fix = if (shown != null && found != null && (found == Correction(token, shown) ||
                (found.original.endsWith(" $token") && found.replacement.endsWith(" $shown")))) Correction(token, shown) else null
        return EndedByEnter(fix, w.last.takeIf { found == null || fix != null }, speed, lang)
    }

    /** Enter put [fix] and its line break in, [text] the text before that break now and [caret] where the cursor was:
     * Delete takes both back, as after a space. */
    private fun brokeLine(fix: Correction, ended: EndedByEnter?, text: String, caret: Int, last: LateQuestion?) {
        if (ended == null) return
        undo = Undo(ended.language, fix.original, fix.replacement, ended.speed, trailing = "\n")
        if (caret >= 0) recordExpectedCaret(caret + fix.replacement.length + 1 - fix.original.length)
        val after = advanceBefore(text, 0, "\n")
        showPredictions(after)
        if (feedback.keyboardTools) surface?.toolsChanged()
        inputDone()
        askModel(null, fix.replacement, "\n", ended.speed, after, last = last)
    }

    /** A space-bar slide starts moving the cursor: the word in progress stays as typed. A field whose text
     * isn't there to read, a password or a TYPE_NULL editor, steps with arrow keys instead. */
    fun cursorSlide(): CursorSlide {
        fixer?.cancel()
        adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList())
        return CursorSlide(target, minOf(selStart, selEnd), maxOf(selStart, selEnd),
            readable = !secure && !keyEventEditor, lines = cursorLines)
    }

    /** A field of several lines whose text may be read: the space trackpad moves up and down in it too. */
    val cursorLines: Boolean get() {
        val type = editor?.inputType ?: 0
        return !secure && !keyEventEditor && type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
    }

    /** A slide left from delete: null where it can't run (a password or TYPE_NULL field, a selection, no known
     * cursor). */
    fun deleteSlide(): DeleteSlide? {
        if (emojiQuery != null || secure || keyEventEditor || selStart < 0 || selStart != selEnd || !target.connected) return null
        fixer?.cancel()
        adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList())
        return DeleteSlide(target, selStart, target.before(2000).orEmpty())
    }
    /** Labs › Keyboard › Delete words when held: a held Delete takes the word before the cursor (what a delete slide
     * would select first). Returns the UTF-16 length removed, 0 with nothing before the cursor, or -1 where words
     * can't be read (the lab off, a password or TYPE_NULL field, a selection, no known cursor), so the held key
     * repeats letters as before. */
    fun deleteWord(): Int {
        if (emojiQuery != null || !feedback.deleteWords || secure || keyEventEditor || deleteTrust == DeleteTrust.Ignored || selStart < 0 || selStart != selEnd || !target.connected) return -1
        val before = target.before(2000) ?: return -1
        val length = DeleteSlide.wordLengths(before).firstOrNull() ?: return 0
        tracker.keyboardRemoved()
        // A Delete still held adds this word to the ones it took before.
        val more = removed?.takeIf { sameAnchor(it.second, before.takeLast(BEFORE_REACH)) }?.first.orEmpty()
        edited(); adaptive?.forget(); resetTyping(); clearSpaces()
        val deleted = deleteBeforeTarget(length)
        if (deleted) offerRemoved(before.takeLast(length) + more, before.dropLast(length).takeLast(BEFORE_REACH)) else showStrip(emptyList())
        return if (deleted) length else -1
    }
    private fun offerRemoved(words: String, left: String) {
        removed = words to left
        val shown = words.trim()
        showStrip(if (shown.isEmpty() || shown.length > REMOVED_SHOWN || '\n' in shown) emptyList()
            else listOf(Suggestion(shown, Suggestion.Kind.Word)))
    }
    /** The removed words tapped in the strip go back where they were, spaces and all. */
    private fun pickRemoved(text: String): Boolean {
        val (words, left) = removed?.takeIf { it.first.trim() == text } ?: return false
        val b = before()
        edited(); clearSpaces()
        if (hasSelection() || !sameAnchor(left, b) || !commitToTarget(words)) { showStrip(emptyList()); return true }
        resetTyping(); showPredictions(advanceBefore(b, 0, words)); inputDone()
        return true
    }
    /** The delete slide lifted with words selected: they go. */
    fun deleteSelection() {
        if (emojiQuery != null || !target.connected) return
        tracker.keyboardRemoved()
        edited(); adaptive?.forget()
        // A field known to ignore its edits takes the Delete key, never a commit it may answer and drop.
        val keyed = deleteTrust == DeleteTrust.Ignored
        val words = if (secure || keyed) null else target.selected()
        val deleted = if (keyed) sendDelete() else commitToTarget("")
        resetTyping()
        // Offered back only once the field shows them gone.
        if (deleted && !words.isNullOrEmpty() && target.selected().isNullOrEmpty()) offerRemoved(words, before()) else showStrip(emptyList())
    }

    /** Dictation starts: the word in progress is left as typed. The signed dictation before still makes this
     * one stand alone, so its continuation is kept. The dictation before is judged now, before this one's text
     * reaches the field. */
    fun clearForDictation() {
        endWord()
        // The speech model needs the memory now, and nobody types meanwhile: the next letter loads Type again.
        fixer?.release()
    }

    private fun endWord() {
        tracker.settle(); scheduleDictationCheck()
        fixer?.cancel()
        offerUndo(null); adaptive?.forget(); resetTyping(); clearSpaces(); showStrip(emptyList())
    }

    /** The emoji panel opens over the keys: the word being typed goes along, as it does to ?123, and the emoji ends it. */
    fun openingEmoji() {
        val w = word
        if (w == null || w.token.isEmpty() || !wordBeforeCursorMatches(w)) { endWord(); return }
        tracker.settle(); scheduleDictationCheck()
        fixer?.cancel()
        offerUndo(null); clearSpaces()
    }

    /** The editor or the keyboard went away: forget the word, never carry it to the next field. */
    /** The keys come back after they were hidden. Chrome keeps the same input alive meanwhile and starts no new one, so
     * the capital [leave] dropped is asked for again here. */
    fun shownAgain() { refreshCaps(); fixer?.shown() }

    fun leave() {
        tracker.finish(); main?.removeCallbacks(checkDictation)
        adaptive?.forget(); adaptive?.save()
        shift.reset()
        edited(byPerson = false); resetTyping(); clearSpaces(); word = null; showStrip(emptyList())
        fixer?.forget()
        fixer?.hidden()
        coveredUndo = null
    }

    /** Dictated text with only the separators missing at the cursor; mid-sentence its first word loses
     * the capital Whisper gave it ([SpokenText.continuing], [language] as dictated or "en" translated).
     * [signature] says a signature was appended (Labs › Signature): it joins the text at the cursor as
     * usual, with the signature on a line of its own. The next dictation starts on a new line below that
     * signature while the signed text is still right before the cursor, so it is never lowercased or
     * spaced onto the signature line. False when the editor took none of the text, so the caller can keep it. */
    fun insertDictation(text: String, language: String?, signature: Boolean = false, heard: String? = null,
                        learn: Boolean = false): Boolean {
        if (!target.connected) return false
        fixer?.cancel()
        endComposing()
        val before = if (secure) null else target.before(maxOf(64, continuation.reach))
        // Enough to see past spaces whether the line goes on; the lab's anchors are its first characters.
        val after = target.after(maxOf(16, DictationTracker.anchorLength))
        val standalone = continuation.standalone(before)
        val joinable = !signature && !standalone
        val shaped = if (!joinable && !addressField) text else {
            // The keyboard's own word list for that language, when loaded, knows far more ordinary words than
            // the speech side's short list: a word it has in lowercase and the books rarely capitalise
            // loses Whisper's capital; a name, or a word with a spelling of its own ("ChatGPT"), keeps it (iOS asks
            // UITextChecker the same).
            val model = models[if (language == "no") "nb" else language]?.model
            // An address has no sentence to open, so it is cased as if mid-sentence.
            val lead = if (addressField) "a" else before
            val cased = if (model == null) SpokenText.continuing(text, lead, language)
            else SpokenText.continuing(text, lead, language) {
                model.index(it) >= 0 && (model.capitals?.percent(it) ?: -1) < 50 && model.spellings?.of(it) == null
            }
            if (addressField) uncapitalisedAddress(cased) else cased
        }
        // The formatter's full stop goes where it would cut a sentence in two, or end an address or a
        // search; one said by name stays.
        val stopless = !signature && (addressField || searchField || carriesOn(after)) &&
            !(heard != null && SpokenPunctuation.endsWithSpokenStop(heard, text, language))
        val kept = if (stopless) withoutFinalStop(shaped) else shaped
        // Spacing is decided on the straight quotes, as it always was, so a dictation's spacing is
        // unchanged: the same smart quotes as the keys and the strip then go in with their spacing.
        // An editor that gives no text before the cursor (a WebView or canvas bridge) leaves the spacing
        // blind; its cursor position still says whether anything precedes it. Past the field's start the
        // common case is a word ending there — a continuous dictation leaves one — so the dictation is
        // spaced as after one; at the start, or with no cursor known, no space is added, so an empty
        // field never begins with one.
        val context = if (before == null && !secure && selStart > 0) "a" else before
        val spaced = if (addressField) addressInsertion(kept, context, after?.firstOrNull(), emailField)
        else dictationInsertion(kept, context, after?.firstOrNull(), standalone)
        val result = if (smartQuotesHere()) SmartQuotes.text(spaced, before?.lastOrNull()) else spaced
        // The dictation before is judged against the field as it is now, never the one this call is about to add.
        tracker.settle()
        if (result.isNotEmpty() && commitToTarget(result)) {
            lastEditAt = System.currentTimeMillis()
            adaptive?.forget()
            // The dictated text is before the cursor now, so a word being typed is no longer there: the
            // typing state goes, as clearForDictation() does on a dictation's own path — a kept dictation
            // tapped mid-word reaches here without that call.
            resetTyping(); clearSpaces(); showStrip(emptyList())
            continuation.record(if (signature) result else null)
            if (!secure) offerUndo(Dictated(result, target.after(16).orEmpty()))
            val words = DictationText.words(result).size
            // A signed dictation carries a line Hox added, not just what was said: it is never tracked.
            if (learn && !signature && heard != null && !secure && wordField && !keyEventEditor && learnsTyping &&
                words in 1..DictationEdits.maxWords) tracker.inserted(heard, result, before, after?.take(DictationTracker.anchorLength))
            scheduleDictationCheck()
            return true
        }
        return result.isEmpty()
    }

    /** Keeps the tracker's clock while it follows a dictation or holds one for a redictation. */
    private fun scheduleDictationCheck() {
        main?.removeCallbacks(checkDictation)
        if (tracker.isTracking) main?.postDelayed(checkDictation, DictationTracker.checkInterval)
    }

    /** Whether the strip's Undo tool can revert the last autocorrection: it is still right before the
     * cursor with nothing selected. */
    val canUndoAutocorrection get() = undo?.let {
        !secure && target.connected && !hasSelection() && endsWith(it.committed)
    } == true

    /** The strip's Undo tool: the last autocorrection goes back to exactly what was typed, as Delete
     * right after it does, and what was typed shows as the literal chip. */
    fun undoAutocorrection() {
        if (!canUndoAutocorrection) { surface?.toolsChanged(); return }
        edited(); clearSpaces()
        val last = undo ?: return
        undo = null
        if (!revert(last)) { surface?.toolsChanged(); return }
        surface?.toolsChanged()
        showStrip(listOf(Suggestion(last.original.substringAfterLast(' '), Suggestion.Kind.Typed)))
    }
    /** Puts back what an autocorrection replaced, with its space or mark, if it is still right before the cursor. */
    private fun revert(last: Undo): Boolean {
        val b = before()
        if (!endsWith(last.committed)) return false
        val replaced = replace(last.committed, last.original)
        if (endAfterLoss(replaced) || replaced != ReplaceResult.Replaced) return false
        // A no-learning field still takes the undo; only the rejection is not remembered for next time.
        if (learnsTyping) {
            feedback.undo(last.language, last.refusal, last.replacement)
            firstWordAlone(last.refusal, last.replacement)?.let { feedback.undo(last.language, it.first, it.second) }
        }
        // Adaptive touch: the word kept as typed over the fix teaches where its taps meant to go.
        teacher?.undone(last.original)
        // Looser fast taps: an undone correction of a fast word says its taps were read too loosely.
        tuner?.undone(last.original, last.replacement, last.speed)
        val typed = last.original.substringAfterLast(' ')
        val after = advanceBefore(b, last.committed.length, last.original)
        prefix = after.dropLast(typed.length).takeLast(40); word?.restored(typed, prefix)
        // Labs › Keyboard › Learn new words: kept only once the word ends unchanged ([learnKept]); one of two words a
        // missed space joined is not a word the person kept.
        kept.undone(last.original, typed, last.language, prefix, after)
        if (expectedCaret >= 0) recordExpectedCaret(expectedCaret + last.original.length - last.committed.length)
        return true
    }

    /** Undo dictation: the last dictation goes, if it is still right before the cursor with nothing selected.
     * After a voice editing command took text out, the same chip puts that text back. */
    fun undoDictation() {
        val d = dictated ?: return
        offerUndo(null)
        if (d.removed) restoreDictated(d) else removeDictated(d)
    }

    /** The last dictation goes, exactly as the Undo chip has always taken it. */
    private fun removeDictated(d: Dictated): Boolean {
        if (!undoable(d) || replace(d.text, "") != ReplaceResult.Replaced) return false
        tracker.undone()
        resetTyping(); clearSpaces(); showPredictions(before())
        return true
    }

    /** What a voice editing command took out goes back at the cursor, if the field still looks as the
     * command left it. */
    private fun restoreDictated(d: Dictated): Boolean {
        if (!undoable(d) || !commitToTarget(d.text)) return false
        resetTyping(); clearSpaces(); showPredictions(before())
        return true
    }

    private fun undoable(d: Dictated): Boolean {
        if (secure || !target.connected || hasSelection()) return false
        val after = target.after(d.after.length).orEmpty()
        if (!after.startsWith(d.after) && !d.after.startsWith(after)) return false
        if (d.removed) {
            // The removed text goes back where the cursor still is, so the text before it must be what the
            // command left (an empty [d.before] — the field was emptied — always matches).
            return target.before(d.before.length).orEmpty().endsWith(d.before)
        }
        return endsWith(d.text)
    }
    private fun offerUndo(next: Dictated?, keepsRecord: Boolean = false) {
        main?.removeCallbacks(dropDictation)
        val shown = dictated != null
        dictated = next
        if (next != null) { lastSpoken = next; main?.postDelayed(dropDictation, UNDO_MS) }
        else if (!keepsRecord) lastSpoken = null
        if (shown || next != null) surface?.undoDictation(next != null)
    }
    /** Whether Undo dictation is still offered: a strip built again shows the chip again. */
    val offersUndoDictation get() = dictated?.let(::undoable) == true
    /** Any edit through the keys ends the Undo dictation offer, a signed dictation's effect on the next, and the
     * last key press's read of the text after the cursor. */
    /** When the person last changed the field through the keyboard (typed, deleted, pasted, dictated), in
     * System.currentTimeMillis(), as copies are dated: Offer what I just copied uses up a copy made before it. */
    var lastEditAt = 0L
        private set
    /** [byPerson] false: a field opening or the keyboard leaving resets typing without anything being typed. [keepsLate]: a
     * letter of the next word, which leaves the model's question about an earlier one open. */
    private fun edited(byPerson: Boolean = true, keepsLate: Boolean = false) {
        if (byPerson) { lastEditAt = System.currentTimeMillis(); fixer?.used() }
        afterRead = false
        edits++
        if (!keepsLate) fixer?.cancel()
        // What was offered for the word around the cursor goes before any key acts.
        if (inside != null) showStrip(emptyList())
        lastSpoken = null
        if (dictated != null) offerUndo(null); continuation.clear(); forgetSwipe(); retries.forget()
    }

    // MARK: Voice editing commands (a whole dictation that is one; VoiceCommands decided, on the raw words)

    /** A voice editing command on the field: it works on the text before the cursor through the target, in
     * small steps inside one batch edit, and whatever it removed is offered back on the same Undo chip a
     * dictation uses. [language] is the dictation's, for the sentence rules. The command's words are never
     * typed; [VoiceCommandResult.Nothing] means there was nothing to do. */
    fun voiceCommand(command: VoiceCommand, language: String?): VoiceCommandResult {
        if (secure || !target.connected) return VoiceCommandResult.Unavailable
        endComposing()
        // The dictation before is judged against the field as it is now, never after this command's edit.
        tracker.settle()
        // Both offers are read before [edited] ends them: the chip's, and the kept record past its 12 s.
        val d = dictated
        val spoken = lastSpoken
        edited(); adaptive?.forget(); resetTyping(); clearSpaces()
        return when (command) {
            VoiceCommand.DeleteLastWord -> deleteLastWordCommand()
            VoiceCommand.DeleteLastSentence -> deleteLastSentenceCommand(language)
            VoiceCommand.DeleteThat -> deleteThatCommand(d, spoken)
            VoiceCommand.UndoThat -> undoThatCommand(d, spoken)
            VoiceCommand.SelectAll -> selectAllCommand()
            VoiceCommand.DeleteEverything -> deleteEverythingCommand(d)
        }
    }

    private fun deleteLastWordCommand(): VoiceCommandResult {
        val before = target.before(VOICE_REACH) ?: return VoiceCommandResult.Unavailable
        val start = VoiceEdit.lastWordStart(before) ?: return VoiceCommandResult.Nothing
        // A word that reaches the edge of what was read may continue past it: leave it rather than cut it.
        if (start == 0 && before.length >= VOICE_REACH) return VoiceCommandResult.Nothing
        return deleteCommandRange(before, start)
    }

    private fun deleteLastSentenceCommand(language: String?): VoiceCommandResult {
        val before = target.before(VOICE_REACH) ?: return VoiceCommandResult.Unavailable
        val start = VoiceEdit.lastSentenceStart(before, language) ?: return VoiceCommandResult.Nothing
        if (start == 0 && before.length >= VOICE_REACH) return VoiceCommandResult.Nothing
        return deleteCommandRange(before, start)
    }

    /** Takes [before]'s range from [start] to the cursor out, nearest the cursor first, in small steps
     * inside one batch edit; whatever went out is offered back on the Undo chip. A selection is left to
     * "delete that": a surrounding-text delete with one active acts outside it, editor-dependent, and
     * which word "the last" is becomes ambiguous. */
    private fun deleteCommandRange(before: String, start: Int): VoiceCommandResult {
        if (hasSelection() || !target.selected().isNullOrEmpty()) return VoiceCommandResult.Nothing
        val steps = VoiceEdit.deletionSteps(before, start)
        if (steps.isEmpty()) return VoiceCommandResult.Nothing
        // A field known to ignore surrounding-text deletes takes whole Delete key presses from the start.
        val keysOnly = deleteTrust == DeleteTrust.Ignored
        if (keysOnly && steps.sumOf { it.clusters } > EditorPaste.KEYS_LIMIT) return VoiceCommandResult.Nothing
        tracker.keyboardRemoved()
        target.beginBatch()
        var done = 0
        var keyed = false
        try {
            for (step in steps) {
                if (!keysOnly && deleteBeforeTarget(step.chars)) { done++; continue }
                // The editor refused the surrounding-text delete: Delete key presses for this step's
                // characters, each a whole character as people see it.
                if (step.clusters > EditorPaste.KEYS_LIMIT) break
                repeat(step.clusters) { target.sendKey(KeyEvent.KEYCODE_DEL) }
                keyed = true
                done++
            }
        } finally { target.endBatch() }
        if (done == 0) return VoiceCommandResult.Nothing
        val removedChars = steps.take(done).sumOf { it.chars }
        val at = before.length - removedChars
        // A fresh read proves the range is really gone before it is offered back: an editor that answered
        // yes and deleted nothing must not get an Undo that would type the text in over the copy still there.
        // Key presses reach the field after this read, so they prove nothing here; the chip checks the field
        // again when it is tapped. A text longer than what was read shows earlier text in this second read.
        val now = target.before(before.length) ?: return VoiceCommandResult.Unavailable
        val left = before.substring(0, at)
        if (!keyed && now != left && !(before.length >= VOICE_REACH && now.endsWith(left))) {
            deleteLied()
            return VoiceCommandResult.Unavailable
        }
        offerUndo(Dictated(before.substring(at), target.after(16).orEmpty(),
            removed = true, before = before.substring(0, at).takeLast(32)))
        showPredictions(before())
        return VoiceCommandResult.Ran
    }

    /** An editor that answered yes to a delete and left the text in place is remembered as ignoring
     * surrounding-text deletes, as [deleteSurrounding] learns it, so the next delete takes the Delete key. */
    private fun deleteLied() {
        deleteTrust = DeleteTrust.Ignored
        deleteMemoryKey?.let { keyDeletingEditors[it] = Unit }
    }

    /** What stands before the cursor, far enough back to tell a removed [d] from one still there even when the
     * same words were dictated twice in a row. Not asked where deletes go as key presses: those land later. */
    private fun beforeRemoval(d: Dictated) = target.before(d.text.length * 2 + 32)

    private fun deleteThatCommand(d: Dictated?, spoken: Dictated?): VoiceCommandResult {
        // An existing selection goes first: "delete that" deletes what is selected.
        val live = target.selected()
        if (hasSelection() || !live.isNullOrEmpty()) {
            // A selection the field won't show can't be confirmed, so nothing is deleted.
            if (live.isNullOrEmpty()) return VoiceCommandResult.Unavailable
            val reach = minOf(live.length + 32, VOICE_REACH)
            val was = target.before(reach)
            val rest = target.after(reach)
            if (was == null || rest == null) return VoiceCommandResult.Unavailable
            var keyed = false
            tracker.keyboardRemoved()
            target.beginBatch()
            try {
                // Committing nothing over a confirmed selection removes it; a field known to ignore its
                // edits takes the Delete key instead, as the Delete key does.
                if (deleteTrust == DeleteTrust.Ignored || !commitToTarget("")) { sendDelete(); keyed = true }
            } finally { target.endBatch() }
            // Key presses land after these reads, so they prove nothing either way.
            if (!keyed && selectionKept(live, was, rest, reach)) { deleteLied(); return VoiceCommandResult.Unavailable }
            offerUndo(Dictated(live, target.after(16).orEmpty(), removed = true, before = before().takeLast(32)))
            showPredictions(before())
            return VoiceCommandResult.Ran
        }
        // No selection: the last dictation goes, exactly as the Undo dictation chip takes it — the chip's
        // offer, or past its 12 s the kept record while the field still proves it and nothing was edited.
        val offer = d ?: spoken
        if (offer == null || offer.removed) return VoiceCommandResult.Nothing
        val was = beforeRemoval(offer)
        if (!removeDictated(offer)) return VoiceCommandResult.Nothing
        // The chip must not offer back a text the editor never actually took out (it would type it in twice).
        if (deleteTrust != DeleteTrust.Ignored && beforeRemoval(offer) == was) { deleteLied(); return VoiceCommandResult.Unavailable }
        offerUndo(Dictated(offer.text, offer.after, removed = true, before = before().takeLast(32)))
        return VoiceCommandResult.Ran
    }

    /** Whether the field, read again, still holds the [selection] that stood between [was] and [rest]: still
     * selected, or left beside a cursor collapsed to either end of it. */
    private fun selectionKept(selection: String, was: String, rest: String, reach: Int): Boolean {
        val selected = target.selected()
        val before = target.before(reach) ?: return true
        val after = target.after(reach) ?: return true
        if (!selected.isNullOrEmpty()) return selected == selection && before == was
        return (before == was && after == (selection + rest).take(reach)) ||
            (after == rest && before == (was + selection).takeLast(reach))
    }

    /** "Undo that": the Undo chip's own action, on the chip's offer or past its 12 s on the kept record.
     * A voice command's removal goes back at the cursor; an ordinary dictation goes, as the chip has
     * always taken it, and the chip then offers it back. With a selection the chip is not offered either,
     * so there is nothing to undo. */
    private fun undoThatCommand(d: Dictated?, spoken: Dictated?): VoiceCommandResult {
        val offer = d ?: spoken ?: return VoiceCommandResult.Nothing
        if (offer.removed) return if (restoreDictated(offer)) VoiceCommandResult.Ran else VoiceCommandResult.Nothing
        val was = beforeRemoval(offer)
        if (!removeDictated(offer)) return VoiceCommandResult.Nothing
        if (deleteTrust != DeleteTrust.Ignored && beforeRemoval(offer) == was) { deleteLied(); return VoiceCommandResult.Unavailable }
        offerUndo(Dictated(offer.text, offer.after, removed = true, before = before().takeLast(32)))
        return VoiceCommandResult.Ran
    }

    private fun selectAllCommand(): VoiceCommandResult {
        val before = target.before(VOICE_REACH)
        val after = target.after(VOICE_REACH)
        if (before == null || after == null) return VoiceCommandResult.Unavailable
        val whole = before.length < VOICE_REACH && after.length < VOICE_REACH
        // With a selection, a field longer than what can be read, or no known cursor, the positions can't
        // be computed: the editor's own select-all chord. Likewise when the text just read before the cursor
        // doesn't reach back to the known position: the editor moved it unreported, or caps its reads.
        if (hasSelection() || !whole || selStart < 0 || selEnd != before.length)
            return if (target.sendChord(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)) VoiceCommandResult.Ran
            else VoiceCommandResult.Nothing
        val seq = selectionSeq
        val start = 0
        val end = before.length + after.length
        target.beginBatch()
        val ok = try { target.setSelection(start, end) } finally { target.endBatch() }
        // Text still left after the selection means the read after the cursor was capped.
        if (!ok || !target.after(1).isNullOrEmpty())
            return if (target.sendChord(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON)) VoiceCommandResult.Ran
            else VoiceCommandResult.Nothing
        if (selectionSeq == seq) { selStart = start; selEnd = end }
        return VoiceCommandResult.Ran
    }

    private fun deleteEverythingCommand(d: Dictated?): VoiceCommandResult {
        val before = target.before(VOICE_REACH)
        val after = target.after(VOICE_REACH)
        if (before == null || after == null) return VoiceCommandResult.Unavailable
        val whole = before.length < VOICE_REACH && after.length < VOICE_REACH
        // Dangerous, so it deletes by itself only when the field holds nothing but the last dictation,
        // still right before the cursor: that is exactly what Undo dictation removes, and the chip brings
        // it back.
        if (whole && !hasSelection() && d != null && !d.removed && before == d.text && after.isEmpty() && undoable(d)) {
            if (!removeDictated(d)) return VoiceCommandResult.Nothing
            if (endsWith(d.text)) { deleteLied(); return VoiceCommandResult.Unavailable }
            offerUndo(Dictated(d.text, d.after, removed = true, before = ""))
            return VoiceCommandResult.Ran
        }
        // More than the last dictation (or not provable): select all, delete nothing, so one tap on
        // Delete finishes it.
        return selectAllCommand()
    }

    // MARK: Swipe typing (Keyboard › Swipe typing; SwipeTyping.kt and KeyPlaneView)

    /** What a swipe here is read with: the layout's reader and the word before. [other], the second typing language's,
     * reads the path too while the sentence doesn't say yet which of the two it is in. */
    class SwipeContext(val reader: SwipeReader, val previous: String?, val other: SwipeReader? = null)

    /** Whether a letter touch may become a swipe now: the setting on, on the letters page of a word field
     * (not a password, email address or number, where Hox reads no words), with its typing model loaded and not
     * English's list standing in for a language without one. */
    val swipes get() = emojiQuery == null && feedback.swipe && !secure && word?.standIn == false && !symbols && pad == null && target.connected
    /** Where [swipes] would be but English's list only stands in for the dictation language's words, or the layout has
     * no model yet: a swipe types nothing, as before, and the strip says so ([swipeUnavailable]). */
    val swipeUnreadable get() = emojiQuery == null && feedback.swipe && !secure && (word?.standIn == true || (wordField && literalLayout)) &&
        !symbols && pad == null && target.connected
    /** The layout has keys but no typing model yet (Русский): no word is read, so taps type as tapped. */
    private var literalLayout = false

    /** A letter touch became a swipe: its key no longer types. Null when it can't be one here. */
    fun beginSwipe(): SwipeContext? {
        if (!swipes) {
            if (swipeUnreadable && !toldSwipe) { toldSwipe = true; swipeUnavailable() }
            return null
        }
        val w = word ?: return null
        settleFixer()
        // A word delete took back stays remembered for this swipe; anything else ends the Undo dictation offer.
        if (dictated != null) offerUndo(null)
        continuation.clear(); cancelChip(); forgetSwipe(); adaptive?.forget()
        swiping = true
        showStrip(emptyList())
        val b = before().let { if (swipeNeedsSpace(it)) "$it " else it }
        // Second typing language on: the sentence so far picks the list as it does for a tapped word, and until its
        // little words are clear the other list reads the swipe too. [endSwipe] moves the keyboard to the one that won.
        val current = w.decoder.model.language
        val second = otherLanguage(w)?.takeIf { it in models }
        val language = if (second != null) languageAfter(b, current, second) else current
        fun reader(of: String) = (if (of == current) w.decoder else models.getValue(of)).swipe.also { it.prepare(feedback.suggestSwearWords) }
        val unsure = if (second != null && TypingLanguages.clear(b, current, second) == null) (if (language == current) second else current) else null
        return SwipeContext(reader(language), TypingWord.previousWord(b).takeIf { it.isNotEmpty() }, unsure?.let(::reader))
    }

    /** The space a swipe puts after a word still being typed ends that word as the space bar would. Delete takes the
     * swiped word back first; after that it may undo what this space corrected, as if the bar had been pressed. Returns the
     * text before the cursor as the space left it, which an editor may still be a step behind in. */
    private fun spaceBeforeSwipe(): String {
        space()
        settleFixer()
        val b = spaceAnchor ?: before()
        if (coveredUndo == null) undo?.let { coveredUndo = CoveredUndo(it, b, cachedCaret) }
        return b
    }

    private fun swipeNeedsSpace(before: String) = SwipeText.needsSpace(before) { word?.startsWord(it) == true }

    /** The swipe under way reads as [readings] so far, best first: the strip shows the first, as it would go in. */
    fun swipePreview(readings: List<String>) {
        if (!swiping) return
        val b = before()
        val first = retries.reordered(readings, b).firstOrNull() ?: return
        showStrip(listOf(Suggestion(smartWord(swipeCased(first, swipeCapital(b, swipeNeedsSpace(b)))),
            Suggestion.Kind.Word)))
    }

    /** The swipe ended: its best reading goes in (none when [readings] is empty, as for a cancelled swipe), after a
     * space unless the text before ends in one or in opening punctuation, with a capital from shift or the sentence,
     * and the strip offers the next three. The next tapped letter goes in after a space; a closing mark against it. */
    fun endSwipe(readings: List<String>, by: SwipeReader? = null) {
        if (!swiping) return
        swiping = false
        val w = word
        if (!target.connected || w == null || readings.isEmpty()) { showStrip(emptyList()); return }
        var b = before()
        // Shift as it is before a tapped word's space uses it up.
        val capital = swipeCapital(b, swipeNeedsSpace(b))
        if (w.token.isNotEmpty() && swipeNeedsSpace(b) && wordBeforeCursorMatches(w, b)) b = spaceBeforeSwipe()
        if (by != null && by !== w.decoder.swipe) models.values.find { it.swipe === by }?.let {
            resetTyping(); w.use(it); lastLanguage = it.model.language
        }
        val ordered = retries.typing(readings, b)
        val space = swipeNeedsSpace(b)
        val text = smartWord(swipeCased(ordered.first(), capital, b))
        val alternatives = swipeAlternatives(w, ordered, capital, b).map(::smartWord)
        val inserted = if (space) " $text" else text
        clearSpaces(); resetTyping()
        if (!commitToTarget(inserted)) return
        lastEditAt = System.currentTimeMillis()
        swiped = Swiped(text, alternatives); takenBack = null
        swipeAnchor = advanceBefore(b, 0, inserted)
        showStrip(alternatives.map { Suggestion(it, Suggestion.Kind.Word) })
        inputDone()
    }

    /** A swipe that read as nothing, was cancelled, or was a tap that slid: nothing goes in. */
    fun cancelSwipe() {
        if (!swiping) return
        swiping = false
        showStrip(emptyList())
    }

    /** Whether a swiped word starts with a capital: shift (one-shot, held, caps lock, or the field's own capital at
     * the cursor), or the capital the space the swipe adds brings to a sentence ("Hi." then a swipe types " There"). */
    private fun swipeCapital(before: String, space: Boolean): Boolean {
        if (shift.uppercase) return true
        if (!space || !feedback.autoCapitalize) return false
        val mask = (editor?.inputType ?: 0) and
            (InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        if (mask == 0) return false
        return mask != InputType.TYPE_TEXT_FLAG_CAP_SENTENCES || TypingWord.startsSentence("$before ")
    }

    /** A reading as it goes in: all capitals with caps lock, a capital first letter with [capital] unless it has
     * internal capitals ("iPhone", "ChatGPT"), else as the word list writes it mid-sentence. */
    private fun swipeCased(reading: String, capital: Boolean, beforeText: String = before()): String {
        if (shift.locked) return reading.uppercase(java.util.Locale.ROOT)
        val shown = word?.swiped(reading, TypingWord.previousWord(beforeText).takeIf { it.isNotEmpty() }) ?: reading
        // Capitals after an apostrophe ("l'Angleterre") leave the first letter free to take one.
        return if (capital && shown.substringBefore('\'').drop(1).none { it.isUpperCase() })
            shown.replaceFirstChar { it.uppercase(java.util.Locale.ROOT) }
        else shown
    }

    /** The strip's other readings after a swipe, cased as its word is; a reading that is one of your shortcuts shows
     * as its phrase (the swiped word's first), which space never puts in. */
    private fun swipeAlternatives(w: TypingWord, readings: List<String>, capital: Boolean, beforeText: String): List<String> {
        val out = ArrayList<String>(3)
        fun phrase(reading: String) = w.decoder.personal?.shortcut(
            if (capital) reading.replaceFirstChar { it.uppercase(java.util.Locale.ROOT) } else reading)
        phrase(readings.first())?.let(out::add)
        for (r in readings.drop(1)) {
            val item = phrase(r) ?: swipeCased(r, capital, beforeText)
            if (out.none { it == item }) out.add(item)
            if (out.size == 3) break
        }
        return out
    }

    /** The strip tapped right after a swipe: another reading takes the swiped word's place, or a word delete took
     * back goes in again. False when [text] isn't one of them. */
    private fun pickSwiped(text: String): Boolean {
        val back = takenBack
        if (back != null && back.first == text) {
            val b = before()
            if (!sameAnchor(back.second, b) || !commitToTarget(text)) { forgetSwipe(); return false }
            takenBack = null
            swiped = Swiped(text, emptyList()); swipeAnchor = advanceBefore(b, 0, text)
            showStrip(emptyList()); inputDone(); return true
        }
        val s = swiped ?: return false
        if (text !in s.alternatives) return false
        val b = before()
        if (!sameAnchor(swipeAnchor, b)) { forgetSwipe(); return false }
        val replaced = replace(s.word, text)
        if (endAfterLoss(replaced)) return true
        if (replaced != ReplaceResult.Replaced) { forgetSwipe(); return false }
        val alternatives = (listOf(s.word) + s.alternatives.filter { it != text }).take(3)
        swiped = Swiped(text, alternatives); swipeAnchor = advanceBefore(b, s.word.length, text)
        showStrip(alternatives.map { Suggestion(it, Suggestion.Kind.Word) })
        return true
    }

    /** Right after a swipe, delete takes back its whole word, as Gboard's does: the space before it stays, the strip
     * offers the word again, and the next swipe there types its next reading. */
    private fun deleteSwiped(): Boolean {
        val s = swiped ?: return false
        val b = before()
        if (!SwipeText.takesBack(b, swipeAnchor, s.word, feedback.swipeDeleteLetters) || replace(s.word, "") != ReplaceResult.Replaced) return false
        adaptive?.forget()
        if (dictated != null) offerUndo(null)
        continuation.clear(); clearSpaces(); resetTyping()
        val left = advanceBefore(b, s.word.length, "")
        swiped = null
        retries.tookBack(s.word, left)
        takenBack = s.word to left
        exposeCoveredUndo()
        showStrip(listOf(Suggestion(s.word, Suggestion.Kind.Word)))
        refreshCaps()
        return true
    }
}
