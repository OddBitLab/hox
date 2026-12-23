package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.*
import org.junit.Test

// Letters in the middle of a straight line, swiped fast with no slowing at them, read with the network.
class CrossedKeySwipeTest {
    private val net by lazy { SwipeNet.load(File("src/main/assets/typing/swipe.bin").readBytes()) }
    private val french by lazy { TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr") }
    private val grid = KeyGrid(buildMap {
        for ((r, row) in KeyboardLetters.rows("fr").withIndex()) for ((i, c) in row.withIndex())
            if (c.isLetter()) put(c, KeyPoint(i + 0.5, r + 0.5))
    }, 1.0, 1.0)

    /** Straight from key to key, the hand off by ([dx], [dy]), slowing at both ends alone: up to [speed] key pitches a
     * second, 120 points a second. */
    private fun path(word: String, speed: Double, dx: Double = 0.0, dy: Double = 0.0): Triple<DoubleArray, DoubleArray, DoubleArray> {
        val keys = word.map { grid.centres.getValue(it) }
        val at = keys.zipWithNext { a, b -> Math.hypot(b.x - a.x, b.y - a.y) }.runningFold(0.0, Double::plus)
        val xs = ArrayList<Double>(); val ys = ArrayList<Double>()
        var s = 0.0
        while (true) {
            val k = (1 until at.size - 1).firstOrNull { s <= at[it] } ?: (at.size - 1)
            val part = (s - at[k - 1]) / (at[k] - at[k - 1])
            xs.add(keys[k - 1].x + part * (keys[k].x - keys[k - 1].x) + dx); ys.add(keys[k - 1].y + part * (keys[k].y - keys[k - 1].y) + dy)
            if (s >= at.last()) break
            s = minOf(at.last(), s + speed / 120 * (0.25 + 0.75 * Math.sqrt(minOf(1.0, minOf(s, at.last() - s) / 0.9))))
        }
        return Triple(xs.toDoubleArray(), ys.toDoubleArray(), DoubleArray(xs.size) { it / 120.0 })
    }

    /** What [word] is read as at three speeds with the hand off by up to a fifth of a key, "read (how, dx, dy)". */
    private fun misread(word: String, parameters: SwipeDecoder.Parameters = SwipeDecoder.Parameters()): List<String> {
        val decoder = SwipeDecoder(french, parameters).also { it.net = net }
        val off = listOf(-0.2, 0.0, 0.2)
        return listOf(16.0, 28.0, 36.0).flatMap { speed -> off.flatMap { dx -> off.mapNotNull { dy ->
            val (xs, ys, times) = path(word, speed, dx, dy)
            val first = decoder.read(xs, ys, times, xs.size, grid, null, 8).candidates.first().text
            if (first == word) null else "$first ($speed, $dx, $dy)"
        } } }
    }

    @Test fun letterOnAStraightLineIsRead() {
        for (word in listOf("qui", "puis", "suis")) assertEquals(word, emptyList<String>(), misread(word))
    }

    /** The network's own cost is the only one for such a key: paying [SwipeDecoder.Parameters.straightKeyCost] too read
     * "nous" as "nos" and "vous" as "vos". */
    @Test fun straightKeyIsPaidOnce() {
        assertEquals(emptyList<String>(), misread("vous"))
        assertTrue("${misread("nous")}", misread("nous").size <= 5)
        assertTrue(misread("nous", SwipeDecoder.Parameters(netStraightKeyCost = 2.5)).size > 15)
    }

    @Test fun wordWithoutTheLetterStays() = assertEquals(emptyList<String>(), misread("si"))

    /** What a crossed key adds up to doesn't hang on the speed, and no other probability is touched. */
    @Test fun crossedKeyGetsItsShareAtAnySpeed() {
        val letters = grid.centres.keys.toList()
        val keyX = DoubleArray(letters.size) { grid.centres.getValue(letters[it]).x }
        val keyY = DoubleArray(letters.size) { grid.centres.getValue(letters[it]).y }
        for (speed in listOf(9.0, 28.0, 60.0)) {
            val (xs, ys, times) = path("qui", speed)
            val plain = net.emissions(xs, ys, times, xs.size, keyX, keyY)
            val raised = net.emissions(xs, ys, times, xs.size, keyX, keyY, 0.003)
            fun total(key: Char) = (0 until SwipeNet.STEPS).sumOf { raised[it * (1 + letters.size) + 1 + letters.indexOf(key)].toDouble() }
            for (key in "tyu") assertTrue("$key at $speed: ${total(key)}", total(key) > 0.0025)
            for (i in plain.indices) assertTrue(raised[i] == plain[i] || raised[i] > plain[i] && raised[i] <= 0.003f)
        }
    }
}
