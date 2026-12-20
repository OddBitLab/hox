package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Typing improvements: restored and personal words are never revised or joined, and a physical keyboard
 * splits a missed space between two known words. */
class TypingBetterTest {
    private fun model(language: String = "en"): TypingModel =
        TypingModel.file(File("src/main/assets/typing/$language.hextm"), language)

    private fun word(language: String = "en", spatial: Boolean = false): TypingWord =
        TypingWord(SpatialDecoder(model(language)), spatial)

    private val grid = KeyGrid(buildMap {
        for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex())
            for ((i, c) in letters.withIndex()) put(c, KeyPoint(201 + (i - (letters.length - 1) / 2.0) * 39.5, 66.5 + 56 * row))
    }, 39.5, 56.0)

    // The benchmark's 402 pt layout with its space bar, per language.
    private fun layout(language: String): KeyGrid {
        val rows = when (language) {
            "de" -> listOf("qwertzuiopü", "asdfghjklöä", "yxcvbnm")
            "es" -> listOf("qwertyuiop", "asdfghjklñ", "zxcvbnm")
            "fr" -> listOf("azertyuiop", "qsdfghjklm", "wxcvbn")
            "nb" -> listOf("qwertyuiopå", "asdfghjkløæ", "zxcvbnm")
            else -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        val pitch = if (language == "de" || language == "nb") 36.0 else 39.5
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                put(c, KeyPoint(201 + (i - (letters.length - 1) / 2.0) * pitch, 66.5 + 56 * row))
        }, pitch, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private fun TypingWord.tap(g: KeyGrid, c: Char) {
        val p = g.centres.getValue(c)
        letter(c.toString(), p.x, p.y, g)
    }

    private fun TypingWord.typeInto(g: KeyGrid, text: String) {
        reset("")
        for (c in text) tap(g, c)
    }

    private fun TypingWord.typed(g: KeyGrid, text: String): String {
        val out = StringBuilder()
        reset("")
        for ((i, c) in text.withIndex()) {
            if (c == ' ' || TypingWord.endsWord(c)) {
                val fix = if (c == ' ') finish(' ', KeyPoint(183.93, 234.5), g) else finish(c)
                if (fix != null) {
                    assertTrue(text, out.endsWith(fix.original))
                    out.setLength(out.length - fix.original.length); out.append(fix.replacement)
                }
                out.append(c); reset(out.toString())
            } else if (c == '\'') { explicit("'"); out.append(c) }
            else { tap(g, c); out.append(c) }
        }
        return out.toString()
    }

    @Test fun restoredWordIsNotRevisedByTheNextWord() {
        val w = word("en", spatial = false)
        w.reset("yes ")
        w.restored("id", "yes ")
        assertNull(w.finish(' '))
        w.reset("yes id ")
        for (c in "love") w.tap(grid, c)
        assertNull(w.finish(' '))
    }

    @Test fun normalContextRevisionStillWorks() {
        val w = word("en", spatial = false)
        assertEquals("yes I'd love ", w.typed(layout("en"), "yes id love "))
    }

    @Test fun personalWordIsNotRevisedByTheNextWord() {
        val m = model("en")
        val decoder = SpatialDecoder(m)
        decoder.personal = PersonalWords(m, listOf("id"), emptyMap())
        val w = TypingWord(decoder, spatial = false)
        w.reset("yes ")
        for (c in "id") w.tap(grid, c)
        assertNull(w.finish(' '))
        w.reset("yes id ")
        for (c in "love") w.tap(grid, c)
        assertNull(w.finish(' '))
    }

    @Test fun aPersonalWordIsNotJoinedWithTheNextWord() {
        val g = layout("en")
        val m = model("en")
        val decoder = SpatialDecoder(m)
        decoder.personal = PersonalWords(m, listOf("deli"), emptyMap())
        val w = TypingWord(decoder, spatial = true)
        w.reset("")
        for (c in "the") w.tap(g, c)
        assertNull(w.finish(' ', KeyPoint(183.93, 234.5), g))
        w.reset("the ")
        for (c in "deli") w.tap(g, c)
        assertNull(w.finish(' ', KeyPoint(183.93, 234.5), g))
        w.reset("the deli ")
        for (c in "ate") w.tap(g, c)
        assertNull("a personal word is not joined", w.finish(' ', KeyPoint(g.centres.getValue('c').x, 207.5), g))
    }

    @Test fun hardwareKeyboardSplitsAMissedSpaceBetweenWords() {
        val en = model("en")
        val fr = model("fr")
        assertEquals("the cat", HardwareFixes.fix(en, null, "thecat", "", false))
        assertEquals("avec elle", HardwareFixes.fix(fr, null, "avecelle", "", false))
        assertNull("a known word is not split", HardwareFixes.fix(en, null, "hello", "", false))
        assertNull("no split into unknown halves", HardwareFixes.fix(en, null, "qzxv", "", false))
        assertNull("blocked fixes stay blocked", HardwareFixes.fix(en, null, "thecat", "", false) { true })
        val physical = TypingWord(SpatialDecoder(en), spatial = true)
        physical.reset("")
        physical.hardwareLetter("thecat")
        val fix = physical.finish(' ')
        assertEquals("thecat", fix?.original)
        assertEquals("the cat", fix?.replacement)
        val physicalFr = TypingWord(SpatialDecoder(fr), spatial = true)
        physicalFr.reset("")
        physicalFr.hardwareLetter("avecelle")
        assertEquals("avec elle", physicalFr.finish(' ')?.replacement)
        physical.reset("")
        physical.hardwareLetter("hello")
        assertNull("a known word on a physical keyboard stays", physical.finish(' '))
    }

    @Test fun mixedEnglishAndFrenchIsUnchanged() {
        val en = model("en")
        val w = TypingWord(SpatialDecoder(model("fr")), spatial = true).also {
            it.otherKnows = { spelling -> en.index(spelling) >= 0 || en.known(spelling) }
        }
        val fr = layout("fr")
        fun spaced(text: String): String? {
            w.reset("")
            for (c in text) w.tap(fr, c)
            return w.replacement()
        }
        assertNull("an English word is not made French", spaced("omw"))
        assertEquals("won't", spaced("wont"))
        assertEquals("ça", spaced("ca"))
        assertEquals("c'est", spaced("cest"))
    }

    @Test fun printingBenchmarkCountsFixedBrokenAndUnchanged() {
        var fixed = 0
        var broken = 0
        var unchanged = 0
        fun check(input: String, expected: String, actual: String) {
            when {
                actual == expected && expected != input -> fixed++
                actual == expected -> unchanged++
                else -> broken++
            }
        }
        for ((language, typed, expected) in listOf(
            Triple("en", "yes id love to ", "yes I'd love to "),
            Triple("en", "the id in this ", "the id in this "),
            Triple("fr", "je vais a paris ", "je vais à Paris "),
            Triple("fr", "il a faim ", "il a faim "),
        )) {
            check(typed, expected, word(language, spatial = true).typed(layout(language), typed))
        }
        val en = model("en")
        val fr = model("fr")
        check("recieve", "receive", HardwareFixes.fix(en, null, "recieve", "", false) ?: "recieve")
        check("helllo", "hello", HardwareFixes.fix(en, null, "helllo", "", false) ?: "helllo")
        check("woudl", "would", HardwareFixes.fix(en, null, "woudl", "", false) ?: "woudl")
        check("hwllo", "hello", HardwareFixes.fix(en, null, "hwllo", "", false) ?: "hwllo")
        check("thecat", "the cat", HardwareFixes.fix(en, null, "thecat", "", false) ?: "thecat")
        check("thecat", "thecat", HardwareFixes.fix(en, null, "thecat", "", false) { true } ?: "thecat")
        check("avecelle", "avec elle", HardwareFixes.fix(fr, null, "avecelle", "", false) ?: "avecelle")
        check("qzxv", "qzxv", HardwareFixes.fix(en, null, "qzxv", "", false) ?: "qzxv")
        check("hello", "hello", HardwareFixes.fix(en, null, "hello", "", false) ?: "hello")
        val mixed = TypingWord(SpatialDecoder(fr), spatial = true).also {
            it.otherKnows = { spelling -> en.index(spelling) >= 0 || en.known(spelling) }
        }
        mixed.reset("")
        for (c in "omw") mixed.tap(layout("fr"), c)
        check("omw", "omw", mixed.replacement() ?: "omw")
        mixed.reset("")
        for (c in "wont") mixed.tap(layout("fr"), c)
        check("wont", "won't", mixed.replacement() ?: "wont")

        val restoredDecoder = SpatialDecoder(model("en"))
        val restored = TypingWord(restoredDecoder, spatial = false)
        restored.restored("recieve", "")
        restored.typeInto(grid, "recieve")
        check("recieve", "receive", restored.replacement() ?: "recieve")

        println("typing-better benchmark: fixed=$fixed broken=$broken unchanged=$unchanged")
        assertEquals("benchmark broken cases", 0, broken)
        assertTrue("benchmark fixed at least one case", fixed > 0)
        assertTrue("benchmark has unchanged cases", unchanged > 0)
    }
}
