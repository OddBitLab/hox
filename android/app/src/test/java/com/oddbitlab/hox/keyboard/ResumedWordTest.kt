package com.oddbitlab.hox.keyboard

import android.text.InputType
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** With the cursor at the end of a word already in the text the strip reads that word again, and space leaves it alone. */
class ResumedWordTest {
    private fun KeysHarness.assertReads(token: String, completion: String) {
        assertTrue("$offered for $token", completion in offered.map { it.lowercase() })
        assertTrue("$offered for $token", offers(Suggestion.Kind.Next).isEmpty() && offers(Suggestion.Kind.Fix).isEmpty())
    }

    @Test fun deletingBackIntoAWordAndTypingOnReadsIt() {
        val h = KeysHarness()
        h.tap("hello "); h.engine.delete(); h.engine.delete()
        assertEquals("hell", h.text)
        h.assertReads("hell", "hello")
        h.tap("o")
        assertTrue(h.offers(Suggestion.Kind.Next).isEmpty())
        h.engine.delete(); h.engine.delete(); h.tap("p")
        assertEquals("help", h.text)
        h.assertReads("help", "helping")
        h.engine.pickSuggestion("helping")
        assertEquals("helping ", h.text)
    }

    @Test fun theFixesOfTheWordAreOfferedButSpaceNeverWritesOne() {
        for (end in listOf<KeysHarness.() -> Unit>({ space() }, { engine.type(".") }, { engine.enter() })) {
            val h = KeysHarness()
            h.tap("hello "); h.engine.delete(); h.engine.delete(); h.tap("p")
            h.end()
            assertEquals("hellp", h.text.trimEnd(' ', '.', '\n'))
        }
        // A typo left in the text and accepted then: the cursor put behind it changes nothing, and nor does the word before.
        val h = KeysHarness(initial = "well se and teh")
        h.moveTo(7); h.space()
        assertEquals("well se  and teh", h.text)
        h.moveTo(h.text.length); h.space()
        assertEquals("well se  and teh ", h.text)
    }

    @Test fun aTapAtTheEndOfAWordBringsItsCompletionsBack() {
        val h = KeysHarness(initial = "say hel now")
        h.moveTo(7)
        h.assertReads("hel", "help")
        h.engine.pickSuggestion("help")
        assertEquals("say help now", h.text)
        val field = KeysHarness(initial = "say hel")
        field.assertReads("hel", "help")
        field.space()
        assertEquals("say hel ", field.text)
    }

    // Inside a plain word: CursorInsideWordTest.
    @Test fun insideAWordAnAddressOrANumberNothingIsOffered() {
        for ((text, at) in listOf("me@hel" to 6, "www.hel" to 7, "x86hel" to 6, "12" to 2, "" to 0)) {
            val h = KeysHarness(initial = "$text ")
            h.moveTo(at)
            assertTrue("$text at $at: ${h.offered}", h.slots.none { it.kind == Suggestion.Kind.Word || it.kind == Suggestion.Kind.Typed })
        }
        val selected = KeysHarness(initial = "say hel"); selected.moveTo(4, 7)
        assertTrue(selected.offered.isEmpty())
        val password = KeysHarness(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, initial = "hel ")
        password.editor.reads = 0
        password.moveTo(3)
        assertTrue(password.offered.isEmpty()); assertEquals(0, password.editor.reads)
    }

    @Test fun lettersInsideAWordNeverBringNextWords() {
        val h = KeysHarness(initial = "helo there", cursor = 3)
        h.tap("l")
        assertEquals("hello there", h.text)
        assertTrue(h.offered.toString(), h.offered.isEmpty())
    }

    @Test fun shortcutsAndYourOwnWordsStayAsTheyWereAccepted() {
        fun field(text: String) = KeysHarness(initial = text, words = listOf("GitHub"), shortcuts = mapOf("omw" to "on my way"))
        val h = field("omw and github here")
        h.moveTo(3)
        assertTrue(h.offered.toString(), "on my way" in h.offers(Suggestion.Kind.Word))
        h.space()
        assertEquals("omw  and github here", h.text)
        h.moveTo("omw  and github".length); h.space()
        assertEquals("omw  and github  here", h.text)
        // Typed on: a shortcut as ever.
        val typed = field("om x"); typed.moveTo(2); typed.tap("w"); typed.space()
        assertEquals("on my way  x", typed.text)
        // A field that starts again on every key still takes the shortcut being typed.
        val keep = field(""); for (c in "omw") { keep.tap(c.toString()); keep.open() }
        keep.space()
        assertEquals("on my way ", keep.text)
    }

    @Test fun contractionsAndElisionsGoOnWhereTheKeysWouldHaveThem() {
        val h = KeysHarness(); h.tap("i don't "); h.engine.delete(); h.engine.delete()
        assertEquals("don't", h.offered.first { it.lowercase() == "don't" }.lowercase())
        h.tap("t "); assertEquals("i don't ", h.text.lowercase())
        val fr = KeysHarness(Spoken.French, initial = "l'homm x")
        fr.moveTo(6)
        fr.assertReads("homm", "homme")
        fr.engine.pickSuggestion("homme")
        assertEquals("l'homme x", fr.text)
    }

    @Test fun textThatWasNotTypedIsLeftToTheOtherStrips() {
        val spoken = KeysHarness(); spoken.engine.insertDictation("say hel", "en"); spoken.report()
        assertTrue(spoken.offered.toString(), spoken.offered.isEmpty())
        val pasted = KeysHarness(); pasted.editor.commit("say hel"); pasted.engine.pasted(); pasted.report()
        assertTrue(pasted.offered.toString(), pasted.offered.isEmpty())
        val held = KeysHarness(initial = " world", cursor = 0); held.tap("hel"); held.engine.pickSuggestion("help"); held.report()
        assertFalse(held.offers(Suggestion.Kind.Next).isEmpty())
    }
}
