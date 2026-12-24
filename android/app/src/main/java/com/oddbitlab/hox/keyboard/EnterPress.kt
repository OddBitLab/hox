package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo

/** What Enter did in a field: ran the field's action, pressed the Enter key, or left a line break for the
 * keyboard to type as text. */
internal enum class EnterPress {
    Action, Key, LineBreak;

    companion object {
        /** Enter in a field with [inputType] and [imeOptions], and the editor's own [actionLabel] and [actionId]:
         * the labelled action first (unless the field asks for no Enter action), then the field's standard one
         * (Search, Go, Send, Done), else what a field without an action takes. The action is invoked through the
         * editor's own performEditorAction. A false answer to an explicit action ends there — the editor may have
         * run it anyway — while an unspecified action keeps the Enter-key fallback for editors that ignore actions.
         * A label with no action id of its own (UNSPECIFIED) that the editor refused keeps that fallback too; a
         * labelled action with its own id ends at the action, and the standard action behind a label never runs.
         *
         * A multi-line field gets its line break as text, as it always did: Android marks every multi-line field
         * IME_FLAG_NO_ENTER_ACTION, so no action runs there, and an Enter key press in a chat app or a web text
         * area can mean Send. A field that holds one line can't take a line break as text, and one with no
         * action of its own (a launcher's search box, #2864) may still be waiting for the Enter key to search, so
         * it gets the key press. So does a TYPE_NULL editor (a terminal), whose text can't be edited at all and
         * which is never sent an editor action. */
        fun run(target: KeyboardTextTarget, inputType: Int, imeOptions: Int, actionLabel: CharSequence?,
                actionId: Int): EnterPress {
            val keysOnly = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
            val noAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            if (!keysOnly && !noAction) {
                val action = imeOptions and EditorInfo.IME_MASK_ACTION
                if (actionLabel != null) {
                    if (target.performEditorAction(actionId)) return Action
                    if (target.editorActionThrew) return Action
                    if (actionId != EditorInfo.IME_ACTION_UNSPECIFIED) return Action
                    // An unspecified action the editor ignored: what a field without an action takes, below.
                } else if (action != EditorInfo.IME_ACTION_NONE) {
                    if (target.performEditorAction(action)) return Action
                    if (target.editorActionThrew) return Action
                    // Send, Search, Go and their kin are not keys to fall back to: an editor can perform its action
                    // and still answer false, so adding Enter could send the message and then type a newline in the
                    // next field. Unspecified (and none) keep the fallback for grid cells and other editors that
                    // answer every action false because they only take the key.
                    if (explicit(action)) return Action
                }
            }
            if (multiLine(inputType)) return LineBreak
            target.sendKey(KeyEvent.KEYCODE_ENTER)
            return Key
        }

        /** Whether Enter here is a line break and nothing else, known before it is pressed: a multi-line field that asks for
         * no action, or has none. */
        fun breaksLine(inputType: Int, imeOptions: Int, actionLabel: CharSequence?) = multiLine(inputType) &&
            (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 ||
                (actionLabel == null && imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_NONE))

        private fun explicit(action: Int) = action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_SEARCH ||
            action == EditorInfo.IME_ACTION_GO || action == EditorInfo.IME_ACTION_DONE ||
            action == EditorInfo.IME_ACTION_NEXT || action == EditorInfo.IME_ACTION_PREVIOUS

        /** A text field that holds more than one line: the app's own (MULTI_LINE) or only in the keyboard's
         * full-screen editor (IME_MULTI_LINE). Every other class (number, phone, date, TYPE_NULL) holds one. */
        fun multiLine(inputType: Int) = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT &&
            inputType and (InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE) != 0
    }
}
