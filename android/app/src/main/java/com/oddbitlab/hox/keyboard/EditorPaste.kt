package com.oddbitlab.hox.keyboard

import android.view.KeyEvent

/** Paste into editors that answer oddly. The clipboard page's item goes in as text; the strip's Paste tool asks the
 * editor to paste the clipboard itself. A chosen item is only ever put in as that item's own text: the system clipboard
 * may hold something else by now (a password just copied), so it is never pasted in its place. */
internal object EditorPaste {
    /** Text may go in as key presses, when the editor rejects the commit, up to this many characters. */
    const val KEYS_LIMIT = 400

    /** A clipboard page item's [text]: committed; else typed as key presses (short text, every character with a key).
     * Never the editor's own paste or Ctrl+V, which would paste the system clipboard, not this item: when the editor
     * takes neither way in, this is false and the caller does nothing (no message). True when the editor took the text. */
    fun text(target: KeyboardTextTarget, text: String): Boolean {
        if (text.isEmpty()) return false
        if (target.commit(text)) return true
        return !target.commitThrew && text.length <= KEYS_LIMIT && target.typeKeys(text)
    }

    /** The strip's Paste tool: the editor's own paste, else Ctrl+V for an editor that takes key presses only
     * ([keysOnly]: TYPE_NULL). Any other editor that refuses its own paste gets nothing, rather than a stray key. */
    fun clipboard(target: KeyboardTextTarget, keysOnly: Boolean): Boolean =
        target.pasteFromEditor() || (keysOnly && target.sendChord(KeyEvent.KEYCODE_V, KeyEvent.META_CTRL_ON))
}
