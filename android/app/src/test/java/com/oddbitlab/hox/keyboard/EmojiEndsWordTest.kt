package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.EmojiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An emoji ends the word before it as a closing mark does. */
class EmojiEndsWordTest {
    @Test fun theWordIsPutRightFromThePanelTooAndDeletePutsItBack() {
        for (emoji in listOf("\uD83D\uDE02", "\u2764\uFE0F", "\uD83D\uDC4D\uD83C\uDFFD", "\uD83C\uDDEB\uD83C\uDDF7", "\u23F0")) {
            val h = KeysHarness()
            h.tap("see teh"); h.engine.openingEmoji(); h.engine.type(emoji)
            assertEquals("see the$emoji", h.text)
            h.engine.type(emoji)
            assertEquals("see the$emoji$emoji", h.text)
            val back = KeysHarness(); back.tap("see teh"); back.engine.type(emoji); back.engine.delete()
            assertEquals("see teh", back.text)
        }
        val fr = KeysHarness(Spoken.French); fr.tap("cest"); fr.engine.type("\uD83D\uDE02")
        assertEquals("c'est\uD83D\uDE02", fr.text)
    }

    @Test fun signsOfAWordAndOtherTextLeaveIt() {
        for (sign in listOf("™", "©", "°", "½", "•", "1\uFE0F\u20E3", "_")) {
            assertFalse(sign, EmojiText.isEmoji(sign))
            val h = KeysHarness(); h.tap("teh"); h.engine.type(sign)
            assertEquals("teh$sign", h.text)
        }
        assertTrue(EmojiText.isEmoji("\uD83E\uDD70")); assertFalse(EmojiText.isEmoji("")); assertFalse(EmojiText.isEmoji("a"))
        val known = KeysHarness(); known.tap("house"); known.engine.type("\uD83D\uDE02")
        assertEquals("house\uD83D\uDE02", known.text)
        val off = KeysHarness(); off.prefs.autocorrect = false; off.tap("teh"); off.engine.type("\uD83D\uDE02")
        assertEquals("teh\uD83D\uDE02", off.text)
    }

    @Test fun thePanelClosedAgainLeavesTheWordInProgress() {
        val h = KeysHarness(); h.tap("te"); h.engine.openingEmoji(); h.engine.letters(); h.tap("h ")
        assertEquals("the ", h.text)
    }
}
