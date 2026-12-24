package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The voice editing commands count only as a WHOLE dictation: these tests pin the phrase table, the
 * trimming (case, accents, punctuation, fillers) and — with 60 ordinary sentences on each side — that
 * sentences merely containing command words are typed as always. */
class VoiceCommandsTest {

    @Test fun englishCommandsMatchTheirVariants() {
        for (phrase in listOf("delete the last word", "delete last word", "remove the last word", "erase the last word"))
            assertEquals(phrase, VoiceCommand.DeleteLastWord, VoiceCommands.match(phrase, "en"))
        for (phrase in listOf("delete the last sentence", "delete last sentence", "remove the last sentence", "erase the last sentence"))
            assertEquals(phrase, VoiceCommand.DeleteLastSentence, VoiceCommands.match(phrase, "en"))
        for (phrase in listOf("delete that", "delete this"))
            assertEquals(phrase, VoiceCommand.DeleteThat, VoiceCommands.match(phrase, "en"))
        for (phrase in listOf("undo that", "undo this"))
            assertEquals(phrase, VoiceCommand.UndoThat, VoiceCommands.match(phrase, "en"))
        for (phrase in listOf("select all", "select everything"))
            assertEquals(phrase, VoiceCommand.SelectAll, VoiceCommands.match(phrase, "en"))
        for (phrase in listOf("delete everything", "delete all", "erase everything", "remove everything"))
            assertEquals(phrase, VoiceCommand.DeleteEverything, VoiceCommands.match(phrase, "en"))
    }

    @Test fun frenchCommandsMatchTheirVariants() {
        for (phrase in listOf("efface le dernier mot", "supprime le dernier mot", "enlève le dernier mot",
            "effacer le dernier mot", "supprimer le dernier mot"))
            assertEquals(phrase, VoiceCommand.DeleteLastWord, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("efface la dernière phrase", "supprime la dernière phrase", "enlève la dernière phrase",
            "effacer la dernière phrase", "supprimer la dernière phrase"))
            assertEquals(phrase, VoiceCommand.DeleteLastSentence, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("efface ça", "supprime ça", "efface cela"))
            assertEquals(phrase, VoiceCommand.DeleteThat, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("annule ça", "annule cela"))
            assertEquals(phrase, VoiceCommand.UndoThat, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("tout sélectionner", "sélectionne tout", "selectionne tout"))
            assertEquals(phrase, VoiceCommand.SelectAll, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("efface tout", "supprime tout", "effacer tout", "supprimer tout", "enlève tout"))
            assertEquals(phrase, VoiceCommand.DeleteEverything, VoiceCommands.match(phrase, "fr"))
    }

    /** "Undo that" is its own command, never a delete: the delete phrases keep deleting only. */
    @Test fun undoPhrasesAreTheirOwnCommand() {
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("undo that", "en"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("Undo that.", "en"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("um undo this", "en"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("annule ça", "fr"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("annule ca", "fr"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("« annule cela »", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("delete that", "en"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("delete this", "en"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("efface ça", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("supprime ça", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("efface cela", "fr"))
    }

    @Test fun caseAccentsPunctuationAndFillersDoNotCount() {
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("Delete the last word.", "en"))
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("DELETE THE LAST WORD!", "en"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("  delete that  ", "en"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("« efface ça »", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("Efface ça.", "fr"))
        // Accents fold: the model may write "ca" for "ça" or drop them.
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("efface ca", "fr"))
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("tout selectionner", "fr"))
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("tout-sélectionner", "fr"))
        // Hesitation fillers, anywhere in the dictation.
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("um delete the last word", "en"))
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("delete the last word um", "en"))
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("delete, um, the last word", "en"))
        assertEquals(VoiceCommand.DeleteLastWord, VoiceCommands.match("euh efface le dernier mot", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("efface, euh, ça", "fr"))
        assertEquals(VoiceCommand.DeleteLastSentence, VoiceCommands.match("hmm supprime la dernière phrase", "fr"))
        // Regional language tags.
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("select all", "en-US"))
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("tout sélectionner", "fr-FR"))
    }

    @Test fun similarPhrasesStayDistinct() {
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("select all", "en"))
        assertEquals(VoiceCommand.DeleteEverything, VoiceCommands.match("delete all", "en"))
        assertEquals(VoiceCommand.SelectAll, VoiceCommands.match("tout sélectionner", "fr"))
        assertEquals(VoiceCommand.DeleteEverything, VoiceCommands.match("efface tout", "fr"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("undo that", "en"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("annule ça", "fr"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("delete that", "en"))
        assertEquals(VoiceCommand.DeleteThat, VoiceCommands.match("efface ça", "fr"))
    }

    @Test fun otherNaturalWaysOfSayingItAreCommandsToo() {
        for (phrase in listOf("delete it", "remove that", "erase that", "erase this", "Delete it."))
            assertEquals(phrase, VoiceCommand.DeleteThat, VoiceCommands.match(phrase, "en"))
        assertEquals(VoiceCommand.UndoThat, VoiceCommands.match("undo it", "en"))
        for (phrase in listOf("efface-le", "efface-la", "supprime-le", "enlève-le", "enlève ça", "enlève cela",
            "supprime cela"))
            assertEquals(phrase, VoiceCommand.DeleteThat, VoiceCommands.match(phrase, "fr"))
        for (phrase in listOf("annule-le", "annule-la"))
            assertEquals(phrase, VoiceCommand.UndoThat, VoiceCommands.match(phrase, "fr"))
        // Only as the whole dictation.
        for (sentence in listOf("delete it now", "please remove that", "I will undo it"))
            assertNull(sentence, VoiceCommands.match(sentence, "en"))
        for (sentence in listOf("efface-le du tableau", "annule-la demain", "enlève ça de là"))
            assertNull(sentence, VoiceCommands.match(sentence, "fr"))
    }

    @Test fun scratchThatDeletesTheLastDictationOnlyAlone() {
        for (phrase in listOf("scratch that", "Scratch that.", "um, scratch that"))
            assertEquals(phrase, VoiceCommand.DeleteThat, VoiceCommands.match(phrase, "en"))
        for (sentence in listOf("scratch that itch", "Don't scratch that.", "Scratch that, see you Monday", "scratch"))
            assertNull(sentence, VoiceCommands.match(sentence, "en"))
        assertNull(VoiceCommands.match("scratch that", "fr"))
        assertNull(VoiceCommands.match("scratch that", "en", verbatim = true))
    }

    @Test fun noCommandsOutsideFrenchAndEnglish() {
        assertNull(VoiceCommands.match("delete the last word", "de"))
        assertNull(VoiceCommands.match("delete the last word", "es"))
        assertNull(VoiceCommands.match("delete the last word", "tr"))
        assertNull(VoiceCommands.match("lösche das letzte Wort", "de"))
        assertNull(VoiceCommands.match("borra la última palabra", "es"))
        assertNull(VoiceCommands.match("efface le dernier mot", null))
        assertNull(VoiceCommands.match("efface le dernier mot", ""))
    }

    @Test fun noCommandsInVerbatim() {
        assertNull(VoiceCommands.match("delete the last word", "en", verbatim = true))
        assertNull(VoiceCommands.match("efface tout", "fr", verbatim = true))
    }

    @Test fun nothingButFillersOrPunctuationIsNoCommand() {
        assertNull(VoiceCommands.match("", "en"))
        assertNull(VoiceCommands.match("   ", "en"))
        assertNull(VoiceCommands.match("um uh", "en"))
        assertNull(VoiceCommands.match("euh hmm", "fr"))
        assertNull(VoiceCommands.match("...", "en"))
        assertNull(VoiceCommands.match("« »", "fr"))
    }

    @Test fun extraWordsMakeItOrdinaryDictation() {
        assertNull(VoiceCommands.match("delete the last word please", "en"))
        assertNull(VoiceCommands.match("please delete the last word", "en"))
        assertNull(VoiceCommands.match("delete the last word and the one before it", "en"))
        assertNull(VoiceCommands.match("efface le dernier mot s'il te plaît", "fr"))
        assertNull(VoiceCommands.match("delete le dernier mot", "en"))
        assertNull(VoiceCommands.match("delete the last word 2", "en"))
    }

    /** "Ben" is a common French first name: a dictation that is the name before a command is typed,
     * not run. The lowercase filler still is one, as the styling path already reads it
     * ([SpokenText.fillers]: a capital "Ben" is a name). */
    @Test fun aCapitalBenIsANameNotAFiller() {
        assertNull(VoiceCommands.match("Ben efface tout.", "fr"))
        assertNull(VoiceCommands.match("Ben annule ça.", "fr"))
        assertNull(VoiceCommands.match("Ben sélectionne tout.", "fr"))
        assertNull(VoiceCommands.match("Ben efface le dernier mot.", "fr"))
        assertNull(VoiceCommands.match("Ben, efface tout !", "fr"))
        assertNull(VoiceCommands.match("BEN EFFACE TOUT.", "fr"))
        // The lowercase Quebec filler still runs the command, as today.
        assertEquals(VoiceCommand.DeleteEverything, VoiceCommands.match("ben efface tout.", "fr"))
        assertEquals(VoiceCommand.DeleteEverything, VoiceCommands.match("ben efface tout", "fr"))
        // English never treated "ben" as a filler, and extra words still make it ordinary dictation.
        assertNull(VoiceCommands.match("Ben delete that.", "en"))
        assertNull(VoiceCommands.match("chez Ben efface tout.", "fr"))
    }

    /** Ordinary sentences that merely CONTAIN command words: every one must be typed as always. */
    private val ordinaryEnglish = listOf(
        "I said delete that file",
        "Please delete the last word from my essay",
        "I want to delete the last sentence of the letter",
        "Can you delete that for me",
        "Delete all the files in the folder",
        "Select all the text and copy it",
        "We should delete everything we wrote yesterday",
        "Undo that change you just made",
        "I will delete the last word if it is wrong",
        "Delete the last sentence and write a new one",
        "He told me to select all before printing",
        "She said delete that paragraph",
        "Please remove the last word of the title",
        "Erase the last sentence if it sounds odd",
        "Delete everything after the signature",
        "Select everything in the document",
        "Undo this edit before saving",
        "Delete this line when you are done",
        "I need to delete the last word twice",
        "Can you erase the last word please",
        "Delete last word from the list",
        "Remove the last sentence of the report",
        "Erase last sentence and start again",
        "Select all and make it bold",
        "Delete all and start over",
        "Erase everything in the draft",
        "Remove everything after the comma",
        "The teacher said delete that answer",
        "I always undo that mistake",
        "Delete that word and type the right one",
    )

    private val ordinaryFrench = listOf(
        "efface tout ce que tu as écrit hier",
        "Je veux effacer le dernier mot de ma phrase",
        "Supprime la dernière phrase de la lettre",
        "Efface ça et recommence",
        "Annule ça, je me suis trompé",
        "Tout sélectionner dans le document",
        "Efface tout le paragraphe",
        "Supprime tout ce qui est après la virgule",
        "Je vais effacer le dernier mot si c'est faux",
        "Peux-tu supprimer la dernière phrase et en écrire une nouvelle",
        "Efface le dernier mot du titre",
        "Enlève la dernière phrase si elle sonne bizarre",
        "Supprimer tout après la signature",
        "Sélectionne tout et mets en gras",
        "Annule cette modification avant d'enregistrer",
        "Efface cette ligne quand tu as fini",
        "Il m'a dit d'effacer ça",
        "Je dois effacer le dernier mot deux fois",
        "Supprime le dernier mot de la liste",
        "Enlever la dernière phrase du rapport",
        "Effacer la dernière phrase et recommencer",
        "Tout sélectionner et copier",
        "Effacer tout et recommencer à zéro",
        "Supprimer tout dans le brouillon",
        "Enlève tout après la virgule",
        "La professeure a dit d'effacer cette réponse",
        "J'annule ça à chaque fois",
        "Efface ce mot et tape le bon",
        "Peux-tu effacer le dernier mot s'il te plaît",
        "Supprime la dernière phrase s'il te plaît",
    )

    @Test fun ordinarySentencesContainingCommandWordsAreTypedNormally() {
        assertEquals(30, ordinaryEnglish.size)
        assertEquals(30, ordinaryFrench.size)
        for (sentence in ordinaryEnglish) {
            assertNull("EN: $sentence", VoiceCommands.match(sentence, "en"))
            assertNull("EN as FR dictation: $sentence", VoiceCommands.match(sentence, "fr"))
        }
        for (sentence in ordinaryFrench) {
            assertNull("FR: $sentence", VoiceCommands.match(sentence, "fr"))
            assertNull("FR as EN dictation: $sentence", VoiceCommands.match(sentence, "en"))
        }
    }
}
