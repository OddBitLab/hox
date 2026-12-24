package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** What stands between the text before the cursor and a swiped word. */
class SwipeJoinsTest {
    private fun KeysHarness.swipe(vararg readings: String) {
        assertNotNull(engine.beginSwipe()); engine.swipePreview(readings.toList()); engine.endSwipe(readings.toList()); now += 500
    }

    @Test fun anElisionOrAHyphenTakesTheSwipedWordWithoutASpace() {
        for ((lang, typed, word) in listOf(Triple(Spoken.French, "l'", "homme"), Triple(Spoken.French, "je crois qu\u2019", "elle"),
                Triple(Spoken.Italian, "dell'", "anno"), Triple(Spoken.French, "rendez-", "vous"), Triple(Spoken.English, "well-", "known"))) {
            val h = KeysHarness(lang, initial = typed)
            h.swipe(word)
            assertEquals(typed + word, h.text)
            h.engine.delete()
            assertEquals("the swiped word alone goes", typed, h.text)
        }
    }

    @Test fun aSwipeEndsTheTappedWordAsSpaceWould() {
        for ((lang, typed) in listOf(Spoken.English to "teh", Spoken.English to "i", Spoken.English to "dont", Spoken.English to "house",
                Spoken.French to "cest")) {
            val spaced = KeysHarness(lang); spaced.tap("$typed ")
            val h = KeysHarness(lang); h.tap(typed); h.swipe("animal")
            assertEquals(spaced.text + "animal", h.text)
        }
        val h = KeysHarness(shortcuts = mapOf("omw" to "on my way")); h.tap("omw"); h.swipe("today")
        assertEquals("on my way today", h.text)
    }

    @Test fun deleteTakesTheSwipedWordAndThenTheFixOnce() {
        val h = KeysHarness()
        h.tap("see teh"); h.swipe("weather")
        assertEquals("see the weather", h.text)
        h.engine.delete(); assertEquals("see the ", h.text)
        h.engine.delete(); assertEquals("see teh", h.text)
        h.engine.delete(); assertEquals("see te", h.text)
        // The word put back stays as typed when another swipe ends it.
        val again = KeysHarness()
        again.tap("teh"); again.space(); again.engine.delete(); again.swipe("weather")
        assertEquals("teh weather", again.text)
    }

    @Test fun aSwipeThatTypesNothingOrAWordAlreadyThereChangesNoWord() {
        val h = KeysHarness(); h.tap("teh"); assertNotNull(h.engine.beginSwipe()); h.engine.endSwipe(emptyList())
        assertEquals("teh", h.text)
        val cancelled = KeysHarness(); cancelled.tap("teh"); cancelled.engine.beginSwipe(); cancelled.engine.cancelSwipe()
        assertEquals("teh", cancelled.text)
        val there = KeysHarness(initial = "see teh"); there.moveTo(7); there.swipe("weather")
        assertEquals("see teh weather", there.text)
        val off = KeysHarness(); off.prefs.autocorrect = false; off.tap("teh"); off.swipe("weather")
        assertEquals("teh weather", off.text)
        val shifted = KeysHarness(); shifted.tap("see teh"); shifted.engine.shiftDown(); shifted.engine.shiftUp(); shifted.swipe("weather")
        assertEquals("see the Weather", shifted.text)
    }

    @Test fun elsewhereTheSpaceStays() {
        for ((typed, word) in listOf("the dogs'" to "bones", "l'" to "home", "a -" to "home", "hello" to "there", "10-" to "minute")) {
            val h = KeysHarness(initial = typed)
            h.swipe(word)
            assertEquals("$typed $word", h.text)
        }
    }
}
