package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.*
import org.junit.Test

// French joined forms ("l'armée") read from one swipe, on clean paths through the keys' centres.
class ElisionSwipeTest {
    private fun model(language: String) = TypingModel.file(File("src/main/assets/typing/$language.hextm"), language)
    private val french by lazy { model("fr") }
    private val reader by lazy { SwipeReader(SpatialDecoder(french)).also { it.prepare(false) } }
    private val grid = grid("fr")

    private fun grid(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = maxOf(rows[0].length, rows[1].length)
        return KeyGrid(buildMap {
            for ((r, row) in rows.withIndex()) for ((i, c) in row.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - row.length) / 2.0 + i + 0.5) * 107.2, (r + 0.5) * 155.0))
        }, 107.2, 155.0)
    }

    private fun path(word: String, grid: KeyGrid): Pair<DoubleArray, DoubleArray> {
        val keys = ArrayList<KeyPoint>()
        for (c in word) {
            if (c == '\'') continue
            val letters = if (c == 'œ') "oe" else grid.centres[c]?.let { c.toString() }
                ?: java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD).take(1)
            for (l in letters) grid.centres[l]?.let { if (keys.lastOrNull() != it) keys.add(it) }
        }
        val xs = arrayListOf(keys[0].x); val ys = arrayListOf(keys[0].y)
        for (k in 1 until keys.size) {
            val a = keys[k - 1]; val b = keys[k]
            val n = maxOf(1, kotlin.math.ceil(Math.hypot(b.x - a.x, b.y - a.y) / 16).toInt())
            for (i in 1..n) { xs.add(a.x + (b.x - a.x) * i / n); ys.add(a.y + (b.y - a.y) * i / n) }
        }
        return xs.toDoubleArray() to ys.toDoubleArray()
    }

    private fun read(word: String, previous: String? = null): List<String> {
        val (xs, ys) = path(word, grid)
        return reader.ranked(reader.decode(xs, ys, null, xs.size, grid, previous, 8).candidates)
    }

    private fun candidates(model: TypingModel, joined: Boolean, word: String, grid: KeyGrid): List<SwipeDecoder.Candidate> {
        val (xs, ys) = path(word, grid)
        return SwipeDecoder(model, SwipeDecoder.Parameters(joinedForms = joined)).read(xs, ys, null, xs.size, grid, null, 8).candidates
    }

    @Test fun joinedFormsReadFromOneSwipe() {
        for (w in listOf("l'armée", "d'autres", "l'état", "d'un", "qu'elle", "l'homme", "jusqu'ici", "l'ont", "l'est"))
            assertEquals(w, read(w).first())
    }

    @Test fun muteHJoins() {
        for (w in listOf("l'huître", "l'herbe", "l'huile", "l'hiver")) assertTrue("$w: ${read(w)}", w in read(w).take(2))
    }

    @Test fun aspiratedHAndBarredWordsAreNeverOffered() {
        for (w in listOf("l'haricot", "l'il")) assertFalse("$w: ${read(w)}", w in read(w))
    }

    @Test fun otherWordsStayAsTheyWere() {
        for (w in listOf("dans", "les", "des", "lait", "de", "la", "mais"))
            assertEquals(w, candidates(french, false, w, grid).first().text, candidates(french, true, w, grid).first().text)
    }

    // The same paths, and the joined form is far commoner: it goes first and the word stays on offer.
    @Test fun luneAndDuneGiveWayToTheirJoinedForms() {
        for ((word, joined) in listOf("lune" to "l'une", "dune" to "d'une"))
            for (previous in listOf(null, "de")) assertEquals("$previous $word", listOf(joined, word), read(word, previous).take(2))
    }

    @Test fun noElisionAfterADeterminer() {
        for ((word, joined) in listOf("lune" to "l'une", "dune" to "d'une")) {
            val read = read(word, "la")
            assertEquals(word, read.first())
            assertFalse("$read", joined in read)
        }
        assertTrue("d'entre" in read("d'entre", "un"))
        assertTrue("d'elles" in read("d'elles", "une"))
    }

    @Test fun englishAndSpanishAreUnchanged() {
        for ((language, words) in listOf("en" to listOf("hello", "the", "world", "dont"), "es" to listOf("gracias", "también", "de"))) {
            val m = model(language); val g = grid(language)
            for (w in words) assertEquals(w, candidates(m, false, w, g), candidates(m, true, w, g))
        }
    }

    @Test fun theWordAfterTheApostropheKeepsItsCapital() {
        val typing = TypingWord(SpatialDecoder(french), true)
        assertEquals("l'Angleterre", typing.swiped("l'angleterre", "de"))
        assertEquals("l'armée", typing.swiped("l'armée", "de"))
    }
}
