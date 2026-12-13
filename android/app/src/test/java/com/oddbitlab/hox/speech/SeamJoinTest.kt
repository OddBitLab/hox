package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Desktop's pause_casing.rs and join_transcripts cases, and what other languages keep. */
class SeamJoinTest {
    private fun english(expected: String, vararg pieces: String, terms: List<String> = emptyList()) =
        assertEquals(expected, SeamJoin.join(pieces.toList(), terms, DictationLanguage.English))
    private fun french(expected: String, vararg pieces: String, terms: List<String> = emptyList()) =
        assertEquals(expected, SeamJoin.join(pieces.toList(), terms, DictationLanguage.French))

    @Test fun anOrdinaryWordStartedMidSentenceLosesItsCapital() {
        english("along the lines that they no longer allow it.", "along the lines that they", "No longer allow it.")
        english("let someone know in the right place.", "let someone know", "In the right place.")
        english("and then he said how will that work?", "and then he said", "How will that work?")
        english("he told me it's fine.", "he told me", "It's fine.")
        english("he said \"yeah, sure.\"", "he said", "\"Yeah, sure.\"")
        english("we should keep going.", "we should", "keep going.")
        english("I said \"3 items\".", "I said", "\"3 items\".")
    }

    @Test fun aCapitalAfterASentenceEndIsKept() {
        english("finish the work. No longer needed.", "finish the work.", "No longer needed.")
        english("Is it done? No.", "Is it done?", "No.")
        english("we are done! Then we ship.", "we are done!", "Then we ship.")
        english("he said \"stop.\" Then left.", "he said \"stop.\"", "Then left.")
    }

    @Test fun namesAcronymsAndYourWordsKeepTheirCapital() {
        english("talk to I think so.", "talk to", "I think so.")
        english("talk to I’m sure.", "talk to", "I’m sure.")
        english("swap the API keys.", "swap the", "API keys.")
        english("open it in OpenCode now.", "open it in", "OpenCode now.")
        english("see you on Friday then.", "see you on", "Friday then.")
        english("ask Alice about it.", "ask", "Alice about it.", terms = listOf("Alice"))
        english("the Onboarding starts.", "the", "Onboarding starts.", terms = listOf("Onboarding audits"))
    }

    @Test fun aBogusPeriodAfterADanglingWordIsDropped() {
        english("we should probably do onboarding audits every so often.", "we should probably do.", "Onboarding audits every so often.")
        english("so it can easily audit that once in a while.", "so it can easily.", "Audit that once in a while.")
        english("send it to the team first.", "send it to.", "the team first.")
    }

    @Test fun aRealPeriodIsKept() {
        english("I think we should. So let's start tomorrow.", "I think we should.", "So let's start tomorrow.")
        english("I know he did. Wait for it.", "I know he did.", "Wait for it.")
        english("that is what it is. I agree.", "that is what it is.", "I agree.")
        english("we use etc. and more.", "we use etc.", "and more.")
        english("and then... And then again.", "and then...", "And then again.")
        english("he said \"do.\" Next.", "he said \"do.\"", "Next.")
        english("we need 3. More items.", "we need 3.", "More items.")
    }

    @Test fun frenchOnlyLowersSmallWords() {
        french("je pense que c'est bon.", "je pense que", "C'est bon.")
        french("je pense qu’il viendra.", "je pense", "Qu’il viendra.")
        french("on ira voir la mer.", "on ira voir", "La mer.")
        // A name, or a word the list doesn't hold, keeps its capital; so does a saved word.
        french("on ira voir Jean demain.", "on ira voir", "Jean demain.")
        french("j'habite à Lyon.", "j'habite à", "Lyon.")
        french("écoute La Poste.", "écoute", "La Poste.", terms = listOf("La Poste"))
        french("C'est fini. Alors on y va.", "C'est fini.", "Alors on y va.")
        // English's dangling words mean something else in French.
        french("Dis-le comme on. Demain.", "Dis-le comme on.", "Demain.")
    }

    @Test fun otherLanguagesKeepTheirText() {
        assertEquals("ich sehe Haus und Hof.", SeamJoin.join(listOf("ich sehe", "Haus und Hof."), emptyList(), DictationLanguage.German))
        assertEquals("a Word", SeamJoin.join(listOf("a", "Word"), emptyList(), null))
        assertEquals("帮我把这个功能测试一下再合并", SeamJoin.join(listOf("帮我把这个功能", "测试一下", "再合并"), emptyList(), null))
        assertEquals("帮我把这个 PR merge 一下", SeamJoin.join(listOf("帮我把这个", "PR merge 一下"), emptyList(), null))
        assertEquals("完成了。No.", SeamJoin.join(listOf("完成了。", "No."), emptyList(), null))
    }

    @Test fun emptyPiecesAddNothing() = english("One. Two.", "One.", "  ", "", " Two. ")

    @Test fun aQuestionMarkAtTheEndOfAPieceIsSeen() {
        for (piece in listOf("did the backup finish?", "he asked \"why?\"", "好吗？", "is it done? ")) assertTrue(piece, SeamJoin.asks(piece))
        for (piece in listOf("I tried it.", "what? no", "send it to", "wow!", "")) assertFalse(piece, SeamJoin.asks(piece))
    }
}
