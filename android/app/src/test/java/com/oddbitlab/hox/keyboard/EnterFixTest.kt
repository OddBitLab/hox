package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Enter puts in the fix the strip shows for the word it ends, as space would, and then its line break or action. */
class EnterFixTest {
    private val send = EditorInfo.IME_ACTION_SEND

    @Test fun aLineBreakTakesTheShownFixAndOneDeletePutsTheWordBack() {
        val h = KeysHarness()
        h.tap("see teh")
        assertEquals(listOf("the"), h.offers(Suggestion.Kind.Fix))
        h.engine.enter()
        assertEquals("see the\n", h.text)
        assertEquals(h.text.length, h.engine.cachedCaret)
        assertTrue(h.engine.canUndoAutocorrection)
        h.engine.delete()
        assertEquals("see teh", h.text)
        // Refused: the same Enter leaves it now.
        h.engine.enter()
        assertEquals("see teh\n", h.text)
        assertTrue(h.editor.actions.isEmpty())
    }

    @Test fun anActionRunsOnceWithTheFixInTheField() {
        for (type in listOf(KeysHarness.MESSAGE, InputType.TYPE_CLASS_TEXT)) for (action in listOf(send, EditorInfo.IME_ACTION_SEARCH)) {
            val h = KeysHarness(inputType = type, imeOptions = action)
            h.tap("see teh"); h.engine.enter()
            assertEquals(listOf(action to "see the"), h.editor.actions)
            assertEquals("see the", h.text)
            // The message is gone: there is no fix to take back.
            assertFalse(h.engine.canUndoAutocorrection)
        }
    }

    @Test fun aFieldThatOnlyTakesTheEnterKeyGetsTheFixFirst() {
        val h = KeysHarness(inputType = InputType.TYPE_CLASS_TEXT, imeOptions = EditorInfo.IME_ACTION_NONE)
        h.tap("see teh"); h.engine.enter()
        assertEquals("see the\n", h.text)
    }

    @Test fun anActionTheEditorIgnoresLeavesALineBreakThatDeleteTakesBackWithTheFix() {
        val h = KeysHarness(imeOptions = EditorInfo.IME_ACTION_UNSPECIFIED)
        h.editor.actionAnswer = false
        h.tap("see teh"); h.engine.enter()
        assertEquals("see the\n", h.text)
        assertEquals(1, h.editor.actions.size)
        h.engine.delete()
        assertEquals("see teh", h.text)
    }

    @Test fun anActionNeverOvertakesKeyPresses() {
        // Deletes only by key: the fix could reach the field after the message is sent, so the word goes as typed.
        val slow = KeysHarness(imeOptions = send)
        slow.editor.deleteRefused = true
        slow.tap("see teh"); slow.engine.enter()
        assertEquals(listOf(send to "see teh"), slow.editor.actions)
        assertEquals("see teh", slow.text)
        // Commits refused once the word is gone: it is back, as key presses, before the action runs.
        val refusing = KeysHarness(imeOptions = send)
        refusing.tap("see teh")
        refusing.editor.commitRefused = true
        refusing.engine.enter()
        assertEquals(listOf(send to "see teh"), refusing.editor.actions)
        // A line break goes by the same channel as the fix, in order.
        val note = KeysHarness()
        note.editor.deleteRefused = true
        note.tap("see teh"); note.engine.enter()
        assertEquals("see the\n", note.text)
    }

    @Test fun fieldsThatAreNotCorrectedKeepTheWord() {
        val text = InputType.TYPE_CLASS_TEXT
        for (type in listOf(text or InputType.TYPE_TEXT_VARIATION_URI, text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                text or InputType.TYPE_TEXT_VARIATION_PASSWORD, text or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                text or InputType.TYPE_TEXT_VARIATION_FILTER, InputType.TYPE_NULL)) for (options in listOf(send, EditorInfo.IME_FLAG_NO_ENTER_ACTION)) {
            val h = KeysHarness(inputType = type, imeOptions = options)
            h.tap("teh"); h.engine.enter()
            assertEquals("$type $options", "teh", h.text.trimEnd('\n'))
        }
        val off = KeysHarness(); off.prefs.autocorrect = false
        off.tap("teh"); off.engine.enter()
        assertEquals("teh\n", off.text)
    }

    @Test fun onlyTheFixTheStripShowsGoesIn() {
        // Space would make "we'll see" of this; the strip shows nothing of it, so Enter leaves it.
        val spaced = KeysHarness(); spaced.tap("well see "); assertEquals("we'll see ", spaced.text.lowercase())
        val h = KeysHarness(); h.tap("well see")
        assertTrue(h.offers(Suggestion.Kind.Fix).isEmpty())
        h.engine.enter()
        assertEquals("well see\n", h.text)
        // A word with letters after the cursor, a known word, a word already accepted.
        val inside = KeysHarness(initial = "x", cursor = 0); inside.tap("teh"); inside.engine.enter()
        assertEquals("teh\nx", inside.text)
        val known = KeysHarness(); known.tap("house"); known.engine.enter()
        assertEquals("house\n", known.text)
        // The symbol page, where space leaves the word too.
        val symbols = KeysHarness(); symbols.tap("teh"); symbols.engine.mode(); symbols.engine.enter()
        assertEquals("teh\n", symbols.text)
    }

    @Test fun theFixIsTheOneSpacePutsInWithItsApostrophe() {
        for (smart in listOf(false, true)) for (word in listOf("dont", "im")) {
            val a = KeysHarness(); a.prefs.smartQuotes = smart; a.tap("$word ")
            val b = KeysHarness(); b.prefs.smartQuotes = smart; b.tap(word); b.engine.enter()
            assertEquals(a.text.trimEnd() + "\n", b.text)
            assertTrue(b.text, b.text.contains(if (smart) '\u2019' else '\''))
        }
        val fr = KeysHarness(Spoken.French); fr.tap("cest"); fr.engine.enter()
        assertEquals("c'est\n", fr.text.lowercase())
    }

    @Test fun shiftHeldWithEnterBreaksTheLineWhereEnterSends() {
        val h = KeysHarness(imeOptions = send)
        h.tap("see teh"); h.engine.shiftDown(); h.engine.enter(); h.engine.shiftUp()
        assertEquals("see the\n", h.text); assertTrue(h.editor.actions.isEmpty())
        assertFalse("shift was used up", h.engine.uppercase)
        h.engine.delete(); assertEquals("see teh", h.text)
        val labelled = KeysHarness(imeOptions = send); labelled.tap("hi"); labelled.engine.enter(lineBreak = true)
        assertEquals("hi\n", labelled.text)
        // A tapped shift, caps lock or a capital the field asked for is no held shift.
        val tapped = KeysHarness(imeOptions = send); tapped.tap("hi"); tapped.engine.shiftDown(); tapped.engine.shiftUp(); tapped.engine.enter()
        assertEquals(1, tapped.editor.actions.size)
        val caps = KeysHarness(inputType = KeysHarness.MESSAGE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, imeOptions = send)
        assertTrue(caps.engine.uppercase); caps.engine.enter(); assertEquals(1, caps.editor.actions.size)
        // One line holds no break.
        val line = KeysHarness(inputType = InputType.TYPE_CLASS_TEXT, imeOptions = send)
        line.tap("hi"); line.engine.shiftDown(); line.engine.enter()
        assertEquals(listOf(send to "hi"), line.editor.actions); assertEquals("hi", line.text)
    }

    @Test fun aRefusedFixCountsAsAfterSpace() {
        val prefs = KeysHarness().prefs
        repeat(2) { val h = KeysHarness(prefs = prefs); h.tap("teh"); h.engine.enter(); h.engine.delete() }
        val h = KeysHarness(prefs = prefs); h.tap("teh"); h.engine.enter()
        assertEquals("teh\n", h.text)
    }
}
