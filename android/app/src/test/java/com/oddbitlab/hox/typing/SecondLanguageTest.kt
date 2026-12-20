package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import com.oddbitlab.hox.keyboard.KeyboardLetters

/** Settings › Keyboard › Second typing language (Hox): English and French typed in one field. */
class SecondLanguageTest {
    private fun decoder(language: String) =
        SpatialDecoder(TypingModel.file(File("src/main/assets/typing/$language.hextm"), language))
    private val en = decoder("en")
    private val fr = decoder("fr")
    private fun spells(language: String, word: String) =
        (if (language == "en") en else fr).model.let { it.index(word) >= 0 || it.known(word) }
    private fun choose(before: String, current: String) =
        TypingLanguages.choose(before, current, if (current == "en") "fr" else "en", ::spells)

    @Test fun theSentenceSaysWhichLanguageComesNext() {
        assertEquals("en", choose("the cat and ", "fr"))
        assertEquals("fr", choose("je pense que ", "en"))
        assertEquals("en", choose("Je pense que oui. Can you ", "fr"))
        assertEquals("fr", choose("I think so. Tu viens ", "en"))
    }

    @Test fun aSharedWordKeepsTheLanguage() {
        assertEquals("fr", choose("", "fr"))
        assertEquals("en", choose("", "en"))
        assertEquals("fr", choose("taxi ", "fr"))
        assertEquals("en", choose("taxi ", "en"))
    }

    @Test fun aWordOnlyTheOtherListSpellsSwitches() {
        assertTrue(spells("en", "btw") && !spells("fr", "btw"))
        assertEquals("en", choose("btw ", "fr"))
        assertTrue(spells("fr", "aujourd'hui") && !spells("en", "aujourd'hui"))
        assertEquals("fr", choose("Aujourd'hui ", "en"))
    }

    private fun french(other: Boolean): TypingWord = TypingWord(fr, spatial = true).also { w ->
        if (other) w.otherKnows = { en.model.index(it) >= 0 || en.model.known(it) }
    }
    // Gboard's rows as KeyPlaneView draws them (ElisionSuggestionTest), tapped dead centre.
    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }
    private val azerty = layout("fr")
    private val qwerty = layout("en")
    private fun TypingWord.spaced(text: String, keys: KeyGrid = azerty): String? {
        reset("")
        for (c in text) { val p = keys.centres.getValue(c); letter(c.toString(), p.x, p.y, keys) }
        return replacement()
    }

    @Test fun anEnglishWordIsNeverMadeFrench() {
        // English-only words the French list alone still turns into others on a cheap one-letter
        // reading ("omw" -> "oms", "fyi" -> "fui", "ngl" -> "angl"). A rewrite two letters off
        // ("gimme" -> "homme", "smh" -> "msh") no longer fires on the cheap margin: the spelling
        // no dictionary knows stays as typed rather than being rewritten on weak evidence.
        val words = listOf("omw", "gimme", "fyi", "ngl", "smh")
        val off = french(other = false)
        for (word in listOf("omw", "fyi", "ngl")) assertNotNull(word, off.spaced(word))
        for (word in listOf("gimme", "smh")) assertNull(word, off.spaced(word))
        val on = french(other = true)
        for (word in words) assertNull(word, on.spaced(word))
        // Only an apostrophe goes in.
        assertEquals("won't", on.spaced("wont"))
    }

    @Test fun anAccentOrApostropheStillGoesIn() {
        val on = french(other = true)
        assertEquals("ça", on.spaced("ca"))
        assertEquals("c'est", on.spaced("cest"))
    }

    @Test fun aTypoInEnglishIsFixedWithTheEnglishList() {
        val w = TypingWord(fr, spatial = true).also { it.otherKnows = { s -> fr.model.index(s) >= 0 || fr.model.known(s) } }
        w.use(en)
        assertSame(en, w.decoder)
        assertEquals("can't", w.spaced("cannt", qwerty))
        assertEquals("because", w.spaced("becuase", qwerty))
    }
}
