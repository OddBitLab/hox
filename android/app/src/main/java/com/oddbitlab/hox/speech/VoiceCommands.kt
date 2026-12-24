package com.oddbitlab.hox.speech

import java.util.Locale

/** A voice editing command: what a dictation does when its whole text is one of the phrases below.
 * [DeleteThat] deletes only — the selection when there is one, else the last dictation as the Undo chip
 * takes it; [UndoThat] is the chip's own action — a command's removal goes back, an ordinary dictation
 * goes; [DeleteEverything] deletes by itself only when the field holds nothing but the last dictation,
 * and otherwise only selects all, so one tap on Delete finishes it. */
internal enum class VoiceCommand { DeleteLastWord, DeleteLastSentence, DeleteThat, UndoThat, SelectAll, DeleteEverything }

/** The voice editing commands, matched on the raw recognised words before any cleanup or styling: a command
 * counts ONLY when it is the whole dictation, so an ordinary sentence that merely contains these words is
 * typed as always. Case, accents, punctuation and hesitation fillers ("um", "euh") don't count; extra words
 * do. Only French and English have commands, and never in the Verbatim style, which keeps the model's exact
 * words. The keyboard decides what a command does; this file only says whether the words are one. */
internal object VoiceCommands {
    /** Hesitation sounds trimmed before comparing, as whole words anywhere in the dictation: the same sounds
     * the styles strip ([SpokenText.fillers]), at word level. Declared before [table], whose initialization
     * reads it through [key]. */
    private val fillers = mapOf(
        "en" to setOf("um", "uh", "er", "erm", "ah", "hmm", "mm"),
        "fr" to setOf("euh", "heu", "hum", "hmm", "ben", "bah"),
    )

    /** The phrases people say, per language, as whole dictations. Compared folded (case and accents don't
     * count) and word by word, so hyphens, commas and a final period in the model's writing don't matter. */
    private val table = mapOf(
        "en" to phrases("en",
            VoiceCommand.DeleteLastWord to listOf(
                "delete the last word", "delete last word", "remove the last word", "erase the last word"),
            VoiceCommand.DeleteLastSentence to listOf(
                "delete the last sentence", "delete last sentence", "remove the last sentence", "erase the last sentence"),
            VoiceCommand.DeleteThat to listOf(
                "delete that", "delete this", "delete it", "remove that", "erase that", "erase this", "scratch that"),
            VoiceCommand.UndoThat to listOf(
                "undo that", "undo this", "undo it"),
            VoiceCommand.SelectAll to listOf(
                "select all", "select everything"),
            VoiceCommand.DeleteEverything to listOf(
                "delete everything", "delete all", "erase everything", "remove everything"),
        ),
        "fr" to phrases("fr",
            VoiceCommand.DeleteLastWord to listOf(
                "efface le dernier mot", "supprime le dernier mot", "enlève le dernier mot",
                "effacer le dernier mot", "supprimer le dernier mot"),
            VoiceCommand.DeleteLastSentence to listOf(
                "efface la dernière phrase", "supprime la dernière phrase", "enlève la dernière phrase",
                "effacer la dernière phrase", "supprimer la dernière phrase"),
            VoiceCommand.DeleteThat to listOf(
                "efface ça", "supprime ça", "efface cela", "supprime cela", "enlève ça", "enlève cela",
                "efface-le", "efface-la", "supprime-le", "enlève-le"),
            VoiceCommand.UndoThat to listOf(
                "annule ça", "annule cela", "annule-le", "annule-la"),
            VoiceCommand.SelectAll to listOf(
                "tout sélectionner", "sélectionne tout", "selectionne tout"),
            VoiceCommand.DeleteEverything to listOf(
                "efface tout", "supprime tout", "effacer tout", "supprimer tout", "enlève tout"),
        ),
    )

    /** [raw] as one comparison key: its words folded, the fillers dropped, joined by single spaces.
     * "ben" drops only written lowercase — a capital "Ben" is a first name, as [SpokenText.fillers]
     * already reads it for styling, and a name before a command must not run it. */
    private fun key(raw: String, language: String): String {
        val sounds = fillers[language].orEmpty()
        return DictationText.words(raw).map { it.text to DictationText.folded(it.text) }
            .filterNot { (original, folded) -> folded in sounds && (folded != "ben" || original == "ben") }
            .joinToString(" ") { it.second }
    }

    private fun phrases(language: String, vararg entries: Pair<VoiceCommand, List<String>>): Map<String, VoiceCommand> {
        val out = HashMap<String, VoiceCommand>()
        for ((command, variants) in entries)
            for (variant in variants) out[key(variant, language)] = command
        return out
    }

    /** The command [raw] is, or null when it is ordinary dictation: not French or English, the Verbatim
     * style, fillers or punctuation alone, or any words beyond a phrase. */
    fun match(raw: String, language: String?, verbatim: Boolean = false): VoiceCommand? {
        if (verbatim || raw.isBlank()) return null
        val code = language?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT) ?: return null
        val phrases = table[code] ?: return null
        val said = key(raw, code)
        return if (said.isEmpty()) null else phrases[said]
    }
}
