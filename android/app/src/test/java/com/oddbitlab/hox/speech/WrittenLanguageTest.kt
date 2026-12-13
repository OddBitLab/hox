package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WrittenLanguageTest {
    private val frenchFirst = listOf(DictationLanguage.French, DictationLanguage.English)
    private val englishFirst = listOf(DictationLanguage.English, DictationLanguage.French)

    @Test fun frenchTextReadsAsFrench() {
        assertEquals(DictationLanguage.French,
            writtenLanguage("Le président dit que c'est vrai.", frenchFirst))
    }

    @Test fun anEnglishSentenceOnAFrenchKeyboardReadsAsEnglish() {
        assertEquals(DictationLanguage.English,
            writtenLanguage("This is the sentence that we are writing.", frenchFirst))
    }

    @Test fun oneWordWithoutEvidenceKeepsTheKeyboardsLanguage() {
        assertEquals(DictationLanguage.French, writtenLanguage("Bonjour", frenchFirst))
        assertEquals(DictationLanguage.English, writtenLanguage("Bonjour", englishFirst))
    }

    @Test fun emptyTextKeepsTheKeyboardsLanguage() {
        assertEquals(DictationLanguage.French, writtenLanguage("", frenchFirst))
        assertEquals(DictationLanguage.French, writtenLanguage("  \n\t", frenchFirst))
    }

    @Test fun theHigherCountWinsAMixedSentence() {
        assertEquals(DictationLanguage.French,
            writtenLanguage("The main point est que nous sommes d'accord.", englishFirst))
    }

    @Test fun straightAndCurlyApostropheElisionsCount() {
        assertEquals(DictationLanguage.French, writtenLanguage("L'amour et l’amitié", englishFirst))
        assertEquals(DictationLanguage.French, writtenLanguage("J'ai dit qu’il viendrait", englishFirst))
    }

    @Test fun evidenceIsWholeWordsOnly() {
        assertEquals(DictationLanguage.English, writtenLanguage("leopard thereabouts", englishFirst))
        assertEquals(DictationLanguage.French, writtenLanguage("theoretically undo", frenchFirst))
    }

    @Test fun sharedSpellingsDoNotDecide() {
        assertEquals(DictationLanguage.English, writtenLanguage("on a me son", englishFirst))
        assertEquals(DictationLanguage.French, writtenLanguage("on a me son", frenchFirst))
        val germanFirst = listOf(DictationLanguage.German, DictationLanguage.French)
        val frenchBeforeGerman = listOf(DictationLanguage.French, DictationLanguage.German)
        assertEquals(DictationLanguage.German, writtenLanguage("des", germanFirst))
        assertEquals(DictationLanguage.French, writtenLanguage("des", frenchBeforeGerman))
    }

    @Test fun threeCandidatesCanChooseAnyOfThem() {
        val candidates = listOf(DictationLanguage.French, DictationLanguage.English, DictationLanguage.German)
        assertEquals(DictationLanguage.German, writtenLanguage("Der Hund ist hier.", candidates))
        assertEquals(DictationLanguage.English, writtenLanguage("The dog is here.", candidates))
    }

    @Test fun everyDictationLanguageHasEvidenceAndRussianUsesCyrillic() {
        assertEquals(DictationLanguage.entries.toSet(), writtenLanguageWords.keys)
        assertTrue(writtenLanguageWords.values.all { it.isNotEmpty() })
        val candidates = listOf(DictationLanguage.English, DictationLanguage.French, DictationLanguage.Russian)
        assertEquals(DictationLanguage.Russian, writtenLanguage("Это не для нас.", candidates))
    }
}
