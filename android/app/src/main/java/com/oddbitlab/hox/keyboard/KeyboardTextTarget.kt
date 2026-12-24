package com.oddbitlab.hox.keyboard

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemLevel

/** Everything the keyboard engine may read from or do to the editor. The IME passes its live
 * InputConnection; a test can pass a fake. Each call reaches the field focused at that moment. */
internal interface KeyboardTextTarget {
    val connected: Boolean
    fun before(length: Int): String?
    fun after(length: Int): String?
    fun selected(): String?
    fun capsMode(mask: Int): Int
    fun commit(text: String): Boolean
    /** Sets [text] as the editor's composing text, to be replaced whole by a later [commit] or finished as text
     * ([finishComposing]). A target that keeps no composing region (a fake, a terminal) commits it instead. */
    fun compose(text: String): Boolean = commit(text)
    /** The composing text is done: the editor keeps it as its own text (Labs › Keyboard › Hardware keyboard). */
    fun finishComposing() {}
    fun deleteBefore(length: Int): Boolean
    /** Deletes [before] characters before the cursor and [after] after it in one call. False when the editor can't. */
    fun deleteAround(before: Int, after: Int): Boolean = false
    fun deleteCodePointsBefore(count: Int): Boolean
    fun beginBatch()
    fun endBatch()
    fun setSelection(start: Int, end: Int): Boolean
    fun performEditorAction(id: Int): Boolean
    /** The last [performEditorAction] threw: the editor may still have run the action before it did, so Enter
     * must not add a key press or line break after it. */
    val editorActionThrew: Boolean get() = false
    fun sendKey(code: Int)
    /** Types [text] as key presses, for an editor that rejects commitText or keeps its own text (TYPE_NULL, a terminal's,
     * a canvas editor's). Only when every character of [text] has a key: otherwise nothing is sent and the answer is false.
     * Every key-up is sent for each key-down, so no modifier is left held. True once any character's key down was accepted: a
     * partly delivered text is not typed again (a key-up or a modifier alone is no delivery). False when none could be sent. */
    fun typeKeys(text: String): Boolean = false
    /** Whether every character of [text] has a key, without sending anything: a KEYCODE_UNKNOWN or characters-only
     * placeholder the key map answers is not one. Lets a replacement decide its channel before any delete is sent. */
    fun canTypeKeys(text: String): Boolean = false
    /** Sends [text] as one key event of characters (what an accented letter or emoji needs when it has no key). The answer
     * only says the event was handed over: an app that does not handle it drops it, so it is never proof of insertion. */
    fun sendCharacters(text: String): Boolean = false
    /** The last [commit] threw: the editor may have applied the text before it did, so the text is not sent again. */
    val commitThrew: Boolean get() = false
    /** A key press with modifiers held ([meta], KeyEvent.META_*_ON), such as Ctrl+V. False when none could be sent. */
    fun sendChord(code: Int, meta: Int): Boolean = false
    /** The editor's own paste of the clipboard (its context menu's Paste). */
    fun pasteFromEditor(): Boolean = false
}

/** The current editor's InputConnection, looked up on every call: it changes with each field. An editor is another app's
 * code: any call may find no connection, get null or false back, or throw (a dead binding, a buggy editor), and none of
 * those may stop a key, so each answers as "nothing there" instead. */
internal class InputConnectionTarget(
    private val connection: () -> InputConnection?,
    private val problem: (String, RuntimeException) -> Unit = { call, e ->
        HexProblems.record(ProblemArea.Keyboard, ProblemLevel.Warn, "editor_call_threw call=$call", e)
    },
    /** The key events that type a text on the virtual keyboard, or null when a character has no key. */
    private val keyEvents: (CharArray) -> Array<KeyEvent>? = { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(it) },
) : KeyboardTextTarget {
    constructor(ime: InputMethodService) : this({ ime.currentInputConnection })

    // One line per call name per minute: an editor that throws on every key must not flood the problem list.
    private val reportedAt = HashMap<String, Long>()
    private fun failed(call: String, e: RuntimeException) {
        val now = SystemClock.uptimeMillis()
        val last = reportedAt[call]
        if (last != null && now - last < PROBLEM_GAP_MS) return
        reportedAt[call] = now
        try { problem(call, e) } catch (_: RuntimeException) {}
    }

    private val ic get() = try { connection() } catch (e: RuntimeException) { failed("connection", e); null }
    private inline fun <T> safe(call: String, fallback: T, block: (InputConnection) -> T?): T {
        val c = ic ?: return fallback
        return try { block(c) ?: fallback } catch (e: RuntimeException) { failed(call, e); fallback }
    }

    override val connected get() = ic != null
    override fun before(length: Int) = safe<String?>("getTextBeforeCursor", null) { it.getTextBeforeCursor(length, 0)?.toString() }
    override fun after(length: Int) = safe<String?>("getTextAfterCursor", null) { it.getTextAfterCursor(length, 0)?.toString() }
    override fun selected() = safe<String?>("getSelectedText", null) { it.getSelectedText(0)?.toString() }
    override fun capsMode(mask: Int) = safe("getCursorCapsMode", 0) { it.getCursorCapsMode(mask) }
    override var commitThrew = false
        private set
    override fun commit(text: String): Boolean {
        commitThrew = false
        val c = ic ?: return false
        return try { c.commitText(text, 1) } catch (e: RuntimeException) { commitThrew = true; failed("commitText", e); false }
    }
    // The word a physical keyboard is typing (Labs › Keyboard › Hardware keyboard), replaced whole each letter.
    override fun compose(text: String) = safe("setComposingText", false) { it.setComposingText(text, 1) }
    override fun finishComposing() { safe("finishComposingText", false) { it.finishComposingText() } }
    override fun deleteBefore(length: Int) = safe("deleteSurroundingText", false) { it.deleteSurroundingText(length, 0) }
    override fun deleteAround(before: Int, after: Int) = safe("deleteSurroundingText", false) { it.deleteSurroundingText(before, after) }
    override fun deleteCodePointsBefore(count: Int) = safe("deleteSurroundingTextInCodePoints", false) { it.deleteSurroundingTextInCodePoints(count, 0) }
    override fun beginBatch() { safe("beginBatchEdit", false) { it.beginBatchEdit() } }
    override fun endBatch() { safe("endBatchEdit", false) { it.endBatchEdit() } }
    override fun setSelection(start: Int, end: Int) = safe("setSelection", false) { it.setSelection(start, end) }
    override var editorActionThrew = false
        private set
    override fun performEditorAction(id: Int): Boolean {
        editorActionThrew = false
        val c = ic ?: return false
        return try { c.performEditorAction(id) }
        catch (e: RuntimeException) { editorActionThrew = true; failed("performEditorAction", e); false }
    }
    override fun sendKey(code: Int) { sendChord(code, 0) }

    /** What InputMethodService.sendDownUpKeyEvents sends: the down and the up (a little later) of a soft keyboard's key,
     * which keeps touch mode. No batch around them: a batch call that threw would lose the key, and one pair needs none.
     * The up is sent whatever became of the down. */
    override fun sendChord(code: Int, meta: Int) = safe("sendKeyEvent", false) { c ->
        val down = SystemClock.uptimeMillis()
        var pressed = false
        try { pressed = c.sendKeyEvent(key(down, down, KeyEvent.ACTION_DOWN, code, meta)) }
        catch (e: RuntimeException) { failed("sendKeyEvent", e) }
        try { c.sendKeyEvent(key(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, meta)) }
        catch (e: RuntimeException) { failed("sendKeyEvent", e) }
        pressed
    }

    private fun key(downTime: Long, time: Long, action: Int, code: Int, meta: Int) = KeyEvent(downTime, time, action, code, 0, meta,
        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, SOFT_KEY_FLAGS)

    private var keysText: String? = null
    private var keysEvents: Array<KeyEvent>? = null

    /** The key presses [text] maps to, or null when it is not key-mappable at all: a character with no key (an accented
     * letter or emoji on the virtual keyboard map), or the map's placeholder for one — a KEYCODE_UNKNOWN down, or an
     * ACTION_MULTIPLE event carrying characters, which sent here would type them once as "keys" and once as characters.
     * A checked mapping is kept for the send that follows it, so the events sent are exactly the events validated. */
    private fun keysFor(text: String): Array<KeyEvent>? {
        if (text == keysText) return keysEvents
        if (text.isEmpty()) return null
        var threw = false
        val events = try { keyEvents(text.toCharArray()) }
            catch (e: RuntimeException) { threw = true; failed("getEvents", e); null }
        val valid = events?.takeUnless {
            it.isEmpty() || it.none { event -> event.action == KeyEvent.ACTION_DOWN } ||
                it.any { event -> event.keyCode == KeyEvent.KEYCODE_UNKNOWN } ||
                it.any { event -> event.action == KeyEvent.ACTION_MULTIPLE && !event.characters.isNullOrEmpty() }
        }
        if (!threw) {
            keysText = text; keysEvents = valid
        }
        return valid
    }

    override fun canTypeKeys(text: String) = keysFor(text) != null

    override fun typeKeys(text: String): Boolean {
        // A character with no key makes the whole text unmappable: it is then not typed as keys at all,
        // so no half of it is ever sent as keys.
        val events = keysFor(text) ?: return false
        if (text == keysText) {
            keysText = null; keysEvents = null
        }
        val c = ic ?: return false
        var delivered = false
        try { c.beginBatchEdit() } catch (e: RuntimeException) { failed("beginBatchEdit", e) }
        // Every event goes, key-ups included, whatever an earlier one answered: a Shift down is never left held. Only an
        // accepted down of a character's own key is a delivery: a key-up or a Shift down says nothing about the text.
        val downs = HashMap<Int, Long>()
        for (e in events) {
            val now = SystemClock.uptimeMillis()
            val down = if (e.action == KeyEvent.ACTION_DOWN) now.also { downs[e.keyCode] = it } else downs[e.keyCode] ?: now
            val soft = KeyEvent(down, now, e.action, e.keyCode, 0, e.metaState, e.deviceId, e.scanCode,
                e.flags or SOFT_KEY_FLAGS, e.source)
            try {
                if (c.sendKeyEvent(soft) && e.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(e.keyCode)) delivered = true
            } catch (x: RuntimeException) { failed("sendKeyEvent", x) }
        }
        try { c.endBatchEdit() } catch (e: RuntimeException) { failed("endBatchEdit", e) }
        return delivered
    }

    override fun sendCharacters(text: String) = safe("sendKeyEvent", false) {
        it.sendKeyEvent(KeyEvent(SystemClock.uptimeMillis(), text, KeyCharacterMap.VIRTUAL_KEYBOARD, 0))
    }

    override fun pasteFromEditor() = safe("performContextMenuAction", false) { it.performContextMenuAction(android.R.id.paste) }

    private companion object {
        const val PROBLEM_GAP_MS = 60_000L
        const val SOFT_KEY_FLAGS = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
    }
}
