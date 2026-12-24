package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Test

/** A fix the next word brings to the word before, refused twice, is not made again whatever that next word is. */
class RefusedFirstWordTest {
    private val prefs = KeysHarness().prefs
    private fun typed(text: String, lang: Spoken = Spoken.English, smart: Boolean = false) =
        KeysHarness(lang, prefs = prefs.also { it.smartQuotes = smart }).also { it.tap(text) }

    @Test fun twoRefusalsWithDifferentNextWordsStopTheThird() {
        val nexts = listOf("see", "go", "be")
        for (next in nexts) assertEquals("we'll $next ", typed("well $next ").text)
        for (next in nexts.take(2)) typed("well $next ").engine.delete()
        assertEquals("well be ", typed("well be ").text)
        assertEquals("the smart apostrophe is the same fix", "well be ", typed("well be ", smart = true).text)
        // Another word's fix is another matter.
        assertEquals("it's going ", typed("its going ").text)
    }

    @Test fun oneRefusalOrOneOfTheWordAloneStopsNothing() {
        typed("well see ").engine.delete()
        assertEquals("we'll go ", typed("well go ").text)
        val alone = KeysHarness().prefs
        repeat(2) { alone.undo("en", "well", "we'll") }
        val h = KeysHarness(prefs = alone); h.tap("well see ")
        assertEquals("we'll see ", h.text)
    }

    @Test fun aFixOfBothWordsIsNoRefusalOfTheFirst() {
        // The fix of the word just typed was refused with it: which of the two was wrong is not known.
        repeat(2) { typed("well hvae ").also { assertEquals("we'll have ", it.text) }.engine.delete() }
        assertEquals("we'll go ", typed("well go ").text)
    }
}
