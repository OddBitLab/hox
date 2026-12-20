package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Extra taps on horizontally adjacent keys (dead-centre or between keys) are kept in their own
 * beam and fixed without letting far-away deletions break elisions or ordinary words. */
class AdjacentExtraTapTest {
    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private fun decoder(lang: String) =
        SpatialDecoder(TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang))

    private fun taps(d: SpatialDecoder, g: KeyGrid, word: String): List<SpatialDecoder.Tap> =
        word.map { c ->
            val p = g.centres.getValue(c)
            d.score(g, p.x, p.y)
        }

    @Test fun fixesExtraHorizontalNeighbourTapsInEnglishAndFrench() {
        val en = decoder("en"); val enGrid = layout("en")
        for ((typed, expected) in listOf(
            "sdudden" to "sudden",
            "roioms" to "rooms",
            "inmventory" to "inventory",
            "productiopns" to "productions",
            "auistria" to "austria",
            "masrine" to "marine",
            "dsudden" to "sudden",
        )) {
            assertEquals("$typed", expected, en.decide(typed, taps(en, enGrid, typed), -1, false).replace)
        }

        val fr = decoder("fr"); val frGrid = layout("fr")
        for ((typed, expected) in listOf(
            "romprer" to "rompre",
            "asdsez" to "assez",
            "inbdividu" to "individu",
            "lkac" to "lac",
        )) {
            assertEquals("$typed", expected, fr.decide(typed, taps(fr, frGrid, typed), -1, false).replace)
        }
    }

    @Test fun fixesExtraTapBetweenNeighbourKeys() {
        val en = decoder("en"); val enGrid = layout("en")
        val typed = "sdudden"
        val ts = typed.mapIndexed { i, c ->
            val p = enGrid.centres.getValue(c)
            if (i == 1) {
                val prev = enGrid.centres.getValue(typed[0])
                en.score(enGrid, prev.x * 0.35 + p.x * 0.65, prev.y * 0.35 + p.y * 0.65)
            } else en.score(enGrid, p.x, p.y)
        }
        assertEquals("sudden", en.decide(typed, ts, -1, false).replace)
    }

    @Test fun leavesOrdinaryWordsWithAdjacentLettersAlone() {
        val en = decoder("en"); val enGrid = layout("en")
        for (word in listOf("tested", "started", "restarted", "departed", "sport", "fast", "last", "poet", "porter")) {
            assertNull(word, en.decide(word, taps(en, enGrid, word), -1, false).replace)
        }
    }

    @Test fun farAwayDeletionsStillDoNotReplaceElisions() {
        val fr = decoder("fr"); val frGrid = layout("fr")
        assertNull(fr.decide("daccord", taps(fr, frGrid, "daccord"), -1, false).replace)

        val it = decoder("it"); val itGrid = layout("it")
        for (typed in listOf("lho", "lha", "lhai", "lhanno", "lacqua", "lamico")) {
            val got = it.decide(typed, taps(it, itGrid, typed), -1, false).replace
            assertFalse("$typed -> $got", got != null && ' ' !in got)
        }
    }
}
