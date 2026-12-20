package com.oddbitlab.hox.keyboard

import java.io.File
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.EmojiKeywords
import com.oddbitlab.hox.typing.EmojiSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The French emoji wiring: a French typing language searches French first and
 * falls back to English when nothing French matches, TalkBack names follow the app's language, and French
 * typing suggests French emoji words. */
class EmojiFrenchWiringTest {
    private fun parseSearch(asset: String) =
        EmojiSearch.parse(File("src/main/assets/emoji/$asset").readLines(Charsets.UTF_8).asSequence())
    private val en by lazy { parseSearch("search-en.txt") }
    private val fr by lazy { parseSearch("search-fr.txt") }

    @Test fun frenchTypingSearchesFrenchFirstAndFallsBackToEnglish() {
        // A French word finds its emoji through the French index.
        assertEquals("❤️", emojiResults(en, fr, "coeur", emptyList(), 3, frenchTyping = true).first())
        // An English word nothing French matches falls back to the English index.
        assertEquals("❤️", emojiResults(en, fr, "heart", emptyList(), 3, frenchTyping = true).first())
        // Every other typing language keeps the English index alone.
        assertEquals("❤️", emojiResults(en, fr, "heart", emptyList(), 3, frenchTyping = false).first())
        assertTrue(emojiResults(en, fr, "coeur", emptyList(), 3, frenchTyping = false).isEmpty())
        // No index read yet: no results.
        assertTrue(emojiResults(null, null, "coeur", emptyList(), 3, frenchTyping = true).isEmpty())
    }

    @Test fun anEmptyQueryOffersTheStartersInEitherLanguage() {
        assertEquals(listOf("😂", "❤️", "👍"), emojiResults(en, fr, "", emptyList(), 3, frenchTyping = true))
        assertEquals(emojiResults(en, fr, "", emptyList(), 3, frenchTyping = false),
            emojiResults(en, fr, "  ", emptyList(), 3, frenchTyping = true))
    }

    @Test fun talkBackNamesFollowTheAppLanguage() {
        assertEquals("cœur rouge", emojiName(en, fr, "❤️", frenchApp = true))
        assertEquals("red heart", emojiName(en, fr, "❤️", frenchApp = false))
        // An emoji the French index has no name for falls back to the English name.
        val noFrench = EmojiSearch.parse(sequenceOf("🅰\ta"))
        assertEquals("red heart", emojiName(en, noFrench, "❤️", frenchApp = true))
        assertNull(emojiName(null, null, "❤️", frenchApp = true))
    }

    @Test fun frenchTypingSuggestsFrenchWords() {
        val keywords = EmojiKeywords.parse(
            File("src/main/assets/emoji/suggestions-fr.txt").readLines(Charsets.UTF_8).asSequence(),
            language = Spoken.French.layoutCode)
        assertEquals("☀️", keywords.match("soleil", Spoken.French.layoutCode))
        assertEquals("☀️", keywords.match("Soleil", Spoken.French.layoutCode))
        assertEquals("🎂", keywords.match("gâteau", Spoken.French.layoutCode))
        assertEquals("🎂", keywords.match("gateau", Spoken.French.layoutCode))
        assertEquals("😂", keywords.match("mdr", Spoken.French.layoutCode))
        assertEquals("😂", keywords.match("lol", Spoken.French.layoutCode))
        assertEquals("🤣", keywords.match("ptdr", Spoken.French.layoutCode))
        assertEquals("😘", keywords.match("bisous", Spoken.French.layoutCode))
        assertEquals("👏", keywords.match("bravo", Spoken.French.layoutCode))
        assertEquals("🎂", keywords.match("anniv", Spoken.French.layoutCode))
        assertEquals("❤️", keywords.match("coeur", Spoken.French.layoutCode))
        assertEquals("❤️", keywords.match("cœur", Spoken.French.layoutCode))
        // Another language's model never offers a French word, and French never offers an English one.
        assertNull(keywords.match("soleil", Spoken.English.layoutCode))
        assertNull(keywords.match("smile", Spoken.French.layoutCode))
        assertNull(keywords.match("soleil", "de"))
        val english = EmojiKeywords.parse(File("src/main/assets/emoji/suggestions-en.txt").readLines(Charsets.UTF_8).asSequence())
        assertNull(english.match("soleil", Spoken.French.layoutCode))
        assertEquals("😊", english.match("smile", Spoken.English.layoutCode))
    }
}
