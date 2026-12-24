package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** What a field lets typing do: [words] fields get the model's suggestions, next words, tap correction and
 * swipes, [corrects] fields also autocorrect on space and punctuation, [secure] fields are never read and type
 * literally, and [learns] fields let Hox remember what is typed there (an undone correction, an emoji pick).
 * A field that asks for no suggestions, completions or filtering still reads words: those flags describe what
 * the app offers, not whether its keyboard may offer suggestions of its own, and only an automatic correction
 * would speak over what the field asked for. A URL or web search field also reads words but never corrects, and
 * is [exact]: an address must keep what was typed, so Hox changes nothing there of its own (no double-space
 * period, no text replacement, no tap correction), and a mark that joins a word ("." or "/") takes the space a
 * picked suggestion added. Swipes and picks space as in any word field. A [keyEvents]
 * field keeps its own text on the other side (Android's TYPE_NULL, a terminal's), so nothing typed can be read back
 * or edited as text and only key presses reach it.
 * A person's name ([name]) is read and offered fixes as any word is, but never corrected: a surname no list has is
 * often one key from a common word.
 * Android's IME_FLAG_NO_PERSONALIZED_LEARNING only asks that nothing typed there be learned (a browser's
 * incognito tab), so such a field types as usual and keeps no such memory.
 * For dictation only: an [address] field (web or e-mail, [email]) takes no added capital, final stop or space
 * inside the address, and a [search] field no added final stop. */
internal data class FieldTyping(val secure: Boolean, val words: Boolean, val corrects: Boolean, val learns: Boolean,
                                 val keyEvents: Boolean, val exact: Boolean = false, val name: Boolean = false,
                                 val address: Boolean = false, val email: Boolean = false, val search: Boolean = false) {
    companion object {
        fun of(inputType: Int, imeOptions: Int): FieldTyping {
            val kind = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val secure = when (kind) {
                InputType.TYPE_CLASS_TEXT -> variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
                InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> false
            }
            val email = kind == InputType.TYPE_CLASS_TEXT &&
                variation in setOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
            val words = kind == InputType.TYPE_CLASS_TEXT && !secure && !email
            // A URL or web search field (Chrome's address bar) reads words, as Gboard's swipes and strip do there.
            val exact = words && variation == InputType.TYPE_TEXT_VARIATION_URI
            // A field asking for no suggestions, completions or filtering still reads words; only an automatic
            // correction is off there.
            val name = words && variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME
            val corrects = words && !exact && !name && variation != InputType.TYPE_TEXT_VARIATION_FILTER &&
                inputType and (InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE) == 0
            return FieldTyping(secure, words, corrects, imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0,
                keyEvents = kind == InputType.TYPE_NULL, exact = exact, name = name, address = exact || email, email = email,
                search = imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH)
        }
    }
}
