package com.oddbitlab.hox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tapping a Small voice bar row: re-tapping the shown choice rewrites nothing (a combination an older
 * version saved keeps its hidden switches) but re-applies the voice subtype; a different choice writes its
 * complete combination and re-applies the subtype when its on/off state changes. */
class VoiceBarTapTest {

    @Test fun retappingTheShownChoiceWritesNothing() {
        VoiceBarChoice.entries.forEach { choice ->
            val tap = voiceBarTap(choice, shown = choice, voiceOnly = voiceBarFlags(choice).first)
            assertFalse("re-tapping $choice rewrites nothing", tap.writeFlags)
        }
    }

    @Test fun retappingTheVoiceKeyboardChoiceReappliesTheSubtype() {
        // The ticked "As a separate voice keyboard" row re-runs the enable, because Android's own subtype
        // settings may have unticked it — the old guard skipped exactly this re-tap.
        val tap = voiceBarTap(VoiceBarChoice.SeparateKeyboard, shown = VoiceBarChoice.SeparateKeyboard, voiceOnly = true)
        assertTrue(tap.applySubtype)
        assertFalse(tap.writeFlags)
    }

    @Test fun retappingANonVoiceChoiceDoesNotTouchTheSubtype() {
        // Re-applying "off" would hand Android an empty explicit list; a re-tap of a non-voice choice does nothing.
        listOf(VoiceBarChoice.Off, VoiceBarChoice.FromMenu, VoiceBarChoice.AlwaysOpen).forEach { choice ->
            val tap = voiceBarTap(choice, shown = choice, voiceOnly = false)
            assertFalse("re-tapping $choice leaves the subtype alone", tap.applySubtype)
        }
    }

    @Test fun aLegacyCombinationKeepsItsHiddenSwitchesOnRetap() {
        // voiceOnly + fromMenu saved by an older version shows as SeparateKeyboard; re-tapping that row
        // must not silently turn the menu bar off.
        val shown = voiceBarChoice(voiceOnly = true, fromMenu = true, first = false)
        assertEquals(VoiceBarChoice.SeparateKeyboard, shown)
        val tap = voiceBarTap(VoiceBarChoice.SeparateKeyboard, shown = shown, voiceOnly = true)
        assertFalse(tap.writeFlags)
        assertTrue(tap.applySubtype)
    }

    @Test fun aDifferentChoiceWritesItsCompleteCombination() {
        val tap = voiceBarTap(VoiceBarChoice.FromMenu, shown = VoiceBarChoice.SeparateKeyboard, voiceOnly = true)
        assertTrue(tap.writeFlags)
        assertTrue("turning the voice keyboard off re-applies the subtype", tap.applySubtype)
        assertEquals(Triple(false, true, false), voiceBarFlags(VoiceBarChoice.FromMenu))
    }

    @Test fun aDifferentChoiceWithTheSameSubtypeStateDoesNotReapply() {
        val tap = voiceBarTap(VoiceBarChoice.AlwaysOpen, shown = VoiceBarChoice.FromMenu, voiceOnly = false)
        assertTrue(tap.writeFlags)
        assertFalse(tap.applySubtype)
    }
}
