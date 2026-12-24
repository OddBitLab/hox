package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for common French misspellings ([frenchFixes]), the brief's reported words,
 * real missed spaces in French and English, and rare words, names, and slang that stay as typed.
 */
class FrenchFixesTest {
    private companion object {
        val models = HashMap<String, TypingModel>()
        val decoders = HashMap<String, SpatialDecoder>()
        val grids = HashMap<String, KeyGrid>()
        val spacePoint = KeyPoint(183.93, 234.5)

        fun model(lang: String) = models.getOrPut(lang) {
            TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)
        }

        fun decoder(lang: String) = decoders.getOrPut(lang) { SpatialDecoder(model(lang)) }

        fun layout(language: String): KeyGrid = grids.getOrPut(language) {
            val rows = KeyboardLetters.rows(language)
            val columns = rows.maxOf { it.length }
            KeyGrid(buildMap {
                for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                    if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
            }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
        }
    }

    private fun taps(d: SpatialDecoder, g: KeyGrid, word: String): List<SpatialDecoder.Tap> =
        word.map { c ->
            val lower = c.lowercaseChar()
            val point = g.centres[lower] ?: run {
                val code = d.model.code(lower)
                val base = if (code != 0) d.model.bases[code] else 0
                val baseChar = if (base != 0) d.model.character(base) else lower
                g.centres.getValue(baseChar)
            }
            d.score(g, point.x, point.y)
        }

    private fun spaceWord(
        typed: String,
        lang: String = "fr",
        before: String = "",
        second: String? = null,
        blocked: (String, String) -> Boolean = { _, _ -> false },
    ): Correction? {
        val d = decoder(lang)
        val g = layout(lang)
        val w = TypingWord(d, spatial = true)
        if (second != null) {
            val otherModel = model(second)
            w.otherKnows = { s -> otherModel.index(s) >= 0 || otherModel.known(s) }
        }
        w.reset(before)
        for (c in typed) {
            val lower = c.lowercaseChar()
            val p = g.centres[lower]
            if (p != null) w.letter(c.toString(), p.x, p.y, g) else w.explicit(c.toString())
        }
        return w.finish(' ', spacePoint, g, blocked = blocked)
    }

    private fun resultOf(
        typed: String,
        lang: String = "fr",
        before: String = "",
        second: String? = null,
        blocked: (String, String) -> Boolean = { _, _ -> false },
    ): String = spaceWord(typed, lang, before, second, blocked)?.replacement ?: typed

    @Test fun briefTableMisspellings() {
        val bad = ArrayList<String>()
        for ((typed, want) in listOf(
            "aufaite" to "au fait",
            "aufait" to "au fait",
            "aurjouduin" to "aujourd'hui",
            "aujourduin" to "aujourd'hui",
            "honettement" to "honnêtement",
        )) {
            val got = resultOf(typed)
            if (got != want) bad.add("'$typed' -> '$got', want '$want'")
        }
        val gotAun = resultOf("aunettement")
        if (gotAun == "au nettement") bad.add("'aunettement' -> 'au nettement'")
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun frenchFixesKeysAreSafeAndUnambiguous() {
        val fr = model("fr")
        val en = model("en")
        assertTrue("expected 40..120 entries, got ${frenchFixes.size}", frenchFixes.size in 40..120)
        val bad = ArrayList<String>()
        for ((key, value) in frenchFixes) {
            if (key != key.lowercase() || !key.all { it in 'a'..'z' }) bad.add("format: '$key'")
            if (key == value) bad.add("noop: '$key'")
            if (fr.index(key) >= 0) bad.add("in fr.index: '$key' -> '$value'")
            if (fr.known(key)) bad.add("in fr.known: '$key' -> '$value'")
            if (fr.kept(key)) bad.add("in fr.keep: '$key' -> '$value'")
            if (en.index(key) >= 0) bad.add("in en.index: '$key' -> '$value'")
            if (en.known(key)) bad.add("in en.known: '$key' -> '$value'")
            if (en.kept(key)) bad.add("in en.keep: '$key' -> '$value'")
            if (fr.neverSuggest.blocks(key, false, -1)) bad.add("fr neverSuggest key: '$key'")
            if (fr.neverSuggest.blocks(value, false, -1)) bad.add("fr neverSuggest value: '$value'")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun capitalsAllCapsUndoBlockedAndSecondLanguage() {
        assertEquals("Au fait", resultOf("Aufaite"))
        assertEquals("Aujourd'hui", resultOf("Aurjouduin"))
        assertEquals("Honnêtement", resultOf("Honettement"))
        assertEquals("AU FAIT", resultOf("AUFAITE"))
        assertEquals("AUJOURD'HUI", resultOf("AUJOURDUIN"))
        assertEquals("HONNÊTEMENT", resultOf("HONETTEMENT"))

        // Undo by Delete uses Correction.original to restore what was typed.
        val corr = spaceWord("aufaite")
        assertEquals("aufaite", corr?.original)
        assertEquals("au fait", corr?.replacement)

        // Blocked correction ("never correct this again") leaves the typed word alone.
        val blocked = spaceWord("aufaite", blocked = { orig, repl -> orig == "aufaite" && repl == "au fait" })
        assertNull(blocked)

        // Second typing language: active only while French is read, inactive while English is read.
        assertEquals("au fait", resultOf("aufaite", lang = "fr", second = "en"))
        assertEquals("aufaite", resultOf("aufaite", lang = "en", second = "fr"))
        assertEquals("because", resultOf("becuase", lang = "en", second = "fr"))
        assertEquals("becuase", resultOf("becuase", lang = "fr", second = "en"))
    }

    @Test fun decoderRejectsImplausibleSplitsEvenWithoutFrenchFixes() {
        val d = decoder("fr")
        // Both normal (56 pt) and shorter-row phone layouts (48 pt, where missedSpaceCost drops to 3.9).
        for (pitchY in listOf(56.0, 48.0)) {
            val rows = KeyboardLetters.rows("fr")
            val columns = rows.maxOf { it.length }
            val g = KeyGrid(buildMap {
                for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                    if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * pitchY))
            }, 40.0, pitchY, KeyRect(64.76, 212.0, 303.1, 257.0))
            assertNull("aufaite at pitchY=$pitchY", d.decide("aufaite", taps(d, g, "aufaite"), -1, false).replace)
            assertNull("aunettement at pitchY=$pitchY", d.decide("aunettement", taps(d, g, "aunettement"), -1, false).replace)
            assertEquals("aller plus", d.decide("allerplus", taps(d, g, "allerplus"), -1, false).replace)
            assertEquals("pense que", d.decide("penseque", taps(d, g, "penseque"), -1, false).replace)
        }
    }

    @Test fun briefAlreadyRightStayRight() {
        assertEquals("aujourdhui", resultOf("aujourdhui"))
        assertEquals("honnêtement", resultOf("honnetement"))
        assertEquals("aller plus", resultOf("allerplus"))
        assertEquals("pense que", resultOf("penseque"))
        assertEquals("silteplait", resultOf("silteplait"))
    }

    @Test fun realMissedSpacesStillSplit() {
        val frSpaces = listOf(
            "allerplus" to "aller plus",
            "penseque" to "pense que",
            "avecelle" to "avec elle",
            "pourlui" to "pour lui",
            "lamaison" to "la maison",
            "lejardin" to "le jardin",
            "unevoiture" to "une voiture",
            "lechat" to "le chat",
            "lesoir" to "le soir",
            "demainmatin" to "demain matin",
            "toutlemonde" to "tout le monde",
            "pourmoi" to "pour moi",
            "danslarue" to "dans la rue",
            "avecmoi" to "avec moi",
            "cheztoi" to "chez toi",
        )
        val enSpaces = listOf(
            "thecat" to "the cat",
            "withyou" to "with you",
            "forhim" to "for him",
            "fromhere" to "from here",
            "seeyou" to "see you",
            "thankyou" to "thank you",
            "righthere" to "right here",
            "rightnow" to "right now",
            "nextweek" to "next week",
            "inthis" to "in this",
        )
        val bad = ArrayList<String>()
        for ((typed, want) in frSpaces) {
            val got = resultOf(typed, "fr")
            if (got != want) bad.add("fr: '$typed' -> '$got', want '$want'")
        }
        for ((typed, want) in enSpaces) {
            val got = resultOf(typed, "en")
            if (got != want) bad.add("en: '$typed' -> '$got', want '$want'")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun rareWordsNamesAndSlangStayAsTyped() {
        val frKept = listOf(
            // slang
            "mdr", "tkt", "jsp", "chuis", "wsh", "frero",
            // names
            "karim", "amandine", "mehdi", "yanis", "morgane",
            // rare or ordinary French words / brands
            "vinted", "leboncoin", "decathlon", "oscilloscope",
        )
        val bad = ArrayList<String>()
        for (word in frKept) {
            val got = resultOf(word, "fr")
            if (!got.equals(word, ignoreCase = true)) bad.add("fr: '$word' -> '$got'")
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
