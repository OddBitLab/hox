package com.oddbitlab.hox.speech

import com.oddbitlab.hox.diagnostics.languageWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomLanguageTest {
    @Test fun automaticEnglishOrFrenchDecodesEnglishAgainstNoLanguage() {
        val frenchFirst = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.French), automatic = true)
        assertEquals(listOf(DictationLanguage.French, DictationLanguage.English), frenchFirst)
        val french = SpeechModel.customLanguageSelection(frenchFirst, listOf("en", "fr"), automatic = true)
        assertEquals("en,auto", french.argument)
        assertEquals(listOf(DictationLanguage.French, DictationLanguage.English), french.languages)

        val englishFirst = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.English), automatic = true)
        val english = SpeechModel.customLanguageSelection(englishFirst, listOf("en", "fr"), automatic = true)
        assertEquals("en,auto", english.argument)
        assertEquals(listOf(DictationLanguage.English, DictationLanguage.French), english.languages)
    }

    @Test fun automaticWithAnyOtherLanguageSendsNoLanguage() {
        val languages = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.German), automatic = true)
        assertEquals(listOf(DictationLanguage.German, DictationLanguage.English, DictationLanguage.French), languages)
        val selection = SpeechModel.customLanguageSelection(languages, listOf("de", "en", "fr"), automatic = true)
        assertNull(selection.argument)
        assertEquals(languages, selection.languages)
    }

    @Test fun automaticFormattingIsNotCappedAtThreeLanguages() {
        val three = listOf(DictationLanguage.German, DictationLanguage.Spanish, DictationLanguage.Italian)
        assertEquals(three + listOf(DictationLanguage.English, DictationLanguage.French),
            SpeechModel.customWrittenLanguages(three, automatic = true))
    }

    @Test fun aHandPickedLanguageDecodesAgainstNoLanguage() {
        val languages = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.Spanish), automatic = false)
        assertEquals(listOf(DictationLanguage.Spanish), languages)
        val selection = SpeechModel.customLanguageSelection(languages, listOf("es", "en", "fr"), automatic = false)
        assertEquals(listOf(DictationLanguage.Spanish), selection.languages)
        assertEquals("es,auto", selection.argument)
    }

    @Test fun aLanguageTheModelDoesNotListLeavesNoLanguage() {
        val handPicked = SpeechModel.customLanguageSelection(listOf(DictationLanguage.Russian), listOf("en", "fr"), automatic = false)
        assertEquals(listOf(DictationLanguage.Russian), handPicked.languages)
        assertNull(handPicked.argument)

        val automaticLanguages = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.French), automatic = true)
        val automatic = SpeechModel.customLanguageSelection(automaticLanguages, listOf("fr"), automatic = true)
        assertEquals(listOf(DictationLanguage.French), automatic.languages)
        assertNull(automatic.argument)
    }

    @Test fun unsupportedAutomaticCandidatesAreDroppedFromFormatting() {
        val languages = SpeechModel.customWrittenLanguages(listOf(DictationLanguage.French), automatic = true)
        val selection = SpeechModel.customLanguageSelection(languages, listOf("en"), automatic = true)
        assertEquals(listOf(DictationLanguage.English), selection.languages)
        assertEquals("en,auto", selection.argument)
        assertEquals(listOf("en", "auto"), selection.passes)
    }

    @Test fun norwegianUsesTheModelsOwnSpelling() {
        assertEquals("nb,auto", SpeechModel.customLanguageSelection(listOf(DictationLanguage.Norwegian), listOf("en", "nb"), automatic = false).argument)
        assertEquals("nn,auto", SpeechModel.customLanguageSelection(listOf(DictationLanguage.Norwegian), listOf("en", "nn"), automatic = false).argument)
        assertEquals("no,auto", SpeechModel.customLanguageSelection(listOf(DictationLanguage.Norwegian), listOf("en", "no", "nb"), automatic = false).argument)
    }

    @Test fun theWrittenLanguageComesFromTheTextNotTheWinningPass() {
        val languages = listOf(DictationLanguage.French, DictationLanguage.English)
        val selection = SpeechModel.CustomLanguageSelection(languages, "en,auto")
        val choice = SpeechModel.customLanguagePick("c'est le moment\n0\t10\tc'est\n\u001flang\t1\t12345\t-0.0025\t-0.0012\t0.0", selection)!!
        assertEquals(DictationLanguage.French, choice.language)
        assertEquals(0, choice.chosen)
        assertEquals(1, choice.engineChosen)
        assertEquals(listOf("en", "auto"), choice.enginePasses)
        assertEquals(12_345, choice.micros)
        assertEquals(listOf(-0.0025, -0.0012), choice.scores)
        assertNull(choice.probabilities)
    }

    @Test fun frenchTextWithAnEnglishWinningPassIsWrittenAndFormattedAsFrench() {
        val languages = listOf(DictationLanguage.English, DictationLanguage.French)
        val selection = SpeechModel.CustomLanguageSelection(languages, "en,auto")
        val decoded = "c'est le moment !\n\u001flang\t0\t12345\t-0.0010\t-0.0020\t0.0"
        val choice = SpeechModel.customLanguagePick(decoded, selection)!!
        assertEquals(DictationLanguage.French, choice.language)
        assertEquals(0, choice.engineChosen)
        val options = SpeechOptions(Style.Polished, DictationLanguage.English, clean = false, translate = false,
            candidates = languages, automatic = true).writtenIn(choice.language)
        assertEquals(DictationLanguage.French, options.spoken)
        assertEquals("C'est le moment\u202F!", SpokenText.format("c'est le moment !", options))
    }

    @Test fun englishTextOnAFrenchKeyboardIsWrittenAndFormattedAsEnglish() {
        val languages = listOf(DictationLanguage.French, DictationLanguage.English)
        val selection = SpeechModel.CustomLanguageSelection(languages, "en,auto")
        val decoded = "i am gonna go\n\u001flang\t1\t12345\t-0.0010\t-0.0020\t0.0"
        val choice = SpeechModel.customLanguagePick(decoded, selection)!!
        assertEquals(DictationLanguage.English, choice.language)
        assertEquals(1, choice.engineChosen)
        val options = SpeechOptions(Style.Polished, DictationLanguage.French, clean = false, translate = false,
            candidates = languages, automatic = true).writtenIn(choice.language)
        assertEquals(DictationLanguage.English, options.spoken)
        assertEquals("I am going to go.", SpokenText.format("i am gonna go", options))
    }

    @Test fun aHandPickedLanguageStillFormatsAsThatLanguage() {
        val selection = SpeechModel.CustomLanguageSelection(listOf(DictationLanguage.French), "fr,auto")
        val decoded = "this is the text\n\u001flang\t1\t12345\t-0.0010\t-0.0020\t0.0"
        val choice = SpeechModel.customLanguagePick(decoded, selection)!!
        assertEquals(DictationLanguage.French, choice.language)
    }

    @Test fun automaticNoLanguageStillUsesTheTextToFormat() {
        val languages = listOf(DictationLanguage.German, DictationLanguage.English, DictationLanguage.French)
        val selection = SpeechModel.CustomLanguageSelection(languages, null)
        val choice = SpeechModel.customLanguagePick("this is the text", selection)!!
        assertEquals(DictationLanguage.English, choice.language)
        assertEquals(emptyList<Double>(), choice.scores)
        assertEquals(-1, choice.engineChosen)
    }

    @Test fun customDiagnosticsNameThePassAndItsScore() {
        val languages = listOf(DictationLanguage.French, DictationLanguage.English)
        val englishPass = LanguageChoice(languages, 0, null, 1_234,
            scores = listOf(-0.0012, -0.0020), engineChosen = 0, enginePasses = listOf("en", "auto"))
        assertEquals("language Français, written in the keyboard's language; English pass, score -0.0012; scored in 1.2 ms",
            languageWords(englishPass, 2_400))
        val automaticPass = LanguageChoice(languages, 0, null, 1_234,
            scores = listOf(-0.0012, -0.0020), engineChosen = 1, enginePasses = listOf("en", "auto"))
        assertEquals("language Français, written in the keyboard's language; no language given, score -0.0020; scored in 1.2 ms",
            languageWords(automaticPass, 2_400))
    }

    @Test fun thePickLineDoesNotBecomeAWordTimestamp() {
        val decoded = "hello World\n0\t100\thello\n200\t300\tWorld\n\u001flang\t0\t1\t-1.0\t-2.0\t0.0"
        val plain = decoded.substringBefore("\u001flang\t").trimEnd()
        assertEquals(SentenceEnds.restore(plain, ShortArray(4800), 4800) { true }, SentenceEnds.restore(decoded, ShortArray(4800), 4800) { true })
    }
}
