package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.SpokenText

/** Add only the separators missing at the cursor (or on either side of a selection). */
internal fun insertion(transcript: String, before: Char?, after: Char?): String {
    val words = transcript.trim()
    if (words.isEmpty()) return ""
    val opening = "([{“‘"
    val closing = ".,!?:;)]}”’"
    val left = before != null && !before.isWhitespace() && before !in opening && words.first() !in closing
    val right = after != null && !after.isWhitespace() && after !in closing && words.last() !in opening
    return (if (left) " " else "") + words + (if (right) " " else "")
}

/** A dictation going in at the cursor: [insertion]'s spacing around [before], and, when it starts a line
 * below a signed dictation ([standalone]), the line break that puts it there. Its spacing treats that
 * line break as the previous character, so it adds no space in front; the trailing space is unchanged. */
internal fun dictationInsertion(transcript: String, before: String?, after: Char?, standalone: Boolean): String {
    // Dictated line breaks go in as said: [insertion] trims them, so they are set aside, and only the words
    // between are spaced, with no space beside a break.
    val words = transcript.trim()
    val lead = transcript.takeWhile(Char::isWhitespace).filter { it == '\n' }
    if (words.isEmpty()) return lead
    val trail = transcript.takeLastWhile(Char::isWhitespace).filter { it == '\n' }
    val spaced = insertion(words, if (standalone || lead.isNotEmpty()) '\n' else joiningEnd(before),
        if (trail.isNotEmpty()) '\n' else after)
    val start = if (standalone && lead.isEmpty()) "\n" else lead
    return start + spaced + trail
}

/** Whether the line's text [after] the cursor carries a sentence on: it starts in lowercase or with a digit. */
internal fun carriesOn(after: String?): Boolean {
    val next = after?.firstOrNull { it == '\n' || !it.isWhitespace() } ?: return false
    return next.isLowerCase() || next.isDigit()
}

private val DOMAIN_END = Regex("\\.\\p{L}{2,}\\.$")

/** [text] without the full stop the formatter added. [SpokenText.droppingFinalFullStop] takes a web or e-mail
 * address for an abbreviation and keeps its stop, so a domain's goes here. */
internal fun withoutFinalStop(text: String): String =
    if (DOMAIN_END.containsMatchIn(text)) text.dropLast(1) else SpokenText.droppingFinalFullStop(text)

/** The marks a web or e-mail address goes on after, so nothing is spaced onto them. */
private const val ADDRESS_JOINERS = "./@:-_=&#"

/** A dictation going into an address field: no space in an e-mail field, and none where it continues an
 * address in a web one, which also takes searches, so words there keep their spaces. */
internal fun addressInsertion(transcript: String, before: String?, after: Char?, email: Boolean): String {
    val words = transcript.trim()
    val joins = email || before?.lastOrNull()?.let { it in ADDRESS_JOINERS } == true ||
        words.firstOrNull()?.let { it in ".@/" } == true
    return if (joins) words else insertion(words, before?.lastOrNull(), after)
}

/** [text] without the capital that opens an address ("Youtube.com"): only a first word with a "." or "@"
 * inside and no other capital, so a proper name said alone keeps its own. */
internal fun uncapitalisedAddress(text: String): String {
    val first = text.takeWhile { !it.isWhitespace() }
    val body = first.trimEnd('.', ',', '!', '?')
    if (body.none { it == '.' || it == '@' } || first.drop(1).any { it.isUpperCase() }) return text
    return text.replaceFirstChar { it.lowercaseChar() }
}

/** The words an apostrophe elides in the languages Hox dictates, as the typing engine knows them: a
 * dictation right after one joins without a space ("l'" + "heure" -> "l'heure"), while an apostrophe
 * that closes a word keeps its space ("dogs'" + "house" -> "dogs' house"). */
private val ELIDED = setOf(
    "c", "d", "j", "l", "m", "n", "s", "t", "qu", "quelqu", "jusqu", "lorsqu", "puisqu", "quoiqu", "presqu",
    "v", "un", "all", "dall", "dell", "nell", "sull", "coll", "quest", "quell", "bell", "sant", "tutt",
    "nessun", "buon")

/** The character [insertion] reads as the text before the cursor: null where the dictation joins what is
 * there — an elision's apostrophe, or a hyphen with a word character before it — so no space goes in
 * front. A dash with a space before it is punctuation and keeps its space, as does an apostrophe that
 * closes a word rather than eliding one. */
private fun joiningEnd(before: String?): Char? {
    if (before == null) return null
    val last = before.lastOrNull() ?: return null
    if (last == '\'' || last == '\u2019') {
        if (before.dropLast(1).takeLastWhile { it.isLetter() }.lowercase(java.util.Locale.ROOT) in ELIDED) return null
    } else if (last == '-' && before.getOrNull(before.length - 2)?.isLetterOrDigit() == true) {
        return null
    }
    return last
}

/** The field a dictation's text may go into. Every start Hox gets is a new number, a restart included: a browser, a
 * WebView or a Compose screen moves between its inputs by restarting the same view, with the same package, field ID and
 * often the same EditorInfo, so a restart can't be told from another field. The field finishing retires its number.
 * A dictation keeps the number it was spoken in, and its text goes in only while that number is current, the editor is
 * connected and the field isn't a password one, whether or not the keyboard shows: an app hiding the keyboard keeps its
 * field (no start comes), so the text lands where it was spoken, and never in another field or app. */
internal class DictationField {
    var current = 0
        private set
    private var live = false
    /** The app of each recent field number, for a dictation whose field went away (its text is offered only there). */
    private val apps = LinkedHashMap<Int, String?>()

    fun started(app: String? = null, sameField: Boolean = false) {
        if (live && sameField) {
            apps[current] = app
            return
        }
        current++; live = true
        apps[current] = app
        if (apps.size > RECENT) apps.remove(apps.keys.first())
    }

    /** The app field [number] was in, while it is recent. */
    fun appOf(number: Int) = apps[number]

    fun finished() { current++; live = false }

    /** Whether a text spoken in field [spokenIn] goes in now. */
    fun takes(spokenIn: Int, connected: Boolean, secure: Boolean) = live && spokenIn == current && connected && !secure

    companion object {
        private const val RECENT = 8

        /** Whether the strip offers a kept dictation from [keptApp] in a field of [app]: only in the same app, never in
         * a password field. */
        fun offersKept(keptApp: String?, app: String?, secure: Boolean) = keptApp != null && keptApp == app && !secure

        /** A hold on the Hox key that Android cancelled: the keyboard going away under the finger finishes the dictation,
         * as the hide itself does; a cancel with the keyboard still up discards it. */
        fun cancelledHoldFinishes(keyboardShown: Boolean) = !keyboardShown
    }
}
