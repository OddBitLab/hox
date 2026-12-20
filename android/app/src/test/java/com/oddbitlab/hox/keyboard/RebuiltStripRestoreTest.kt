package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.SpeechPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A keyboard view built again in the same field (theme change, hardware keyboard) shows the dictation note,
 * Undo dictation and the notice the old one showed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RebuiltStripRestoreTest {
    @Test fun aRebuiltStripKeepsADictationsNoteAndUndoDictation() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val old = ime.onCreateInputView() as KeyboardView
            val note = "Recording stopped at its limit"
            old.status(SpeechPhase.Idle, note, note = true)
            old.undoDictation(true)

            val fresh = ime.onCreateInputView() as KeyboardView
            ime.restoreRebuilt(old.shownNote, old.shownNotice, old.showingUndo)

            assertEquals(note, fresh.shownNote)
            assertTrue(fresh.showingUndo)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    @Test fun aRebuiltStripKeepsTheNoticeIncludingAKeptDictation() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val old = ime.onCreateInputView() as KeyboardView
            val notice = StripNotice(ime.getString(R.string.keyboard_kept),
                ime.getString(R.string.keyboard_kept_discard), tap = {}, dismiss = {})
            old.notice(notice)

            val fresh = ime.onCreateInputView() as KeyboardView
            ime.restoreRebuilt(old.shownNote, old.shownNotice, old.showingUndo)

            assertSame(notice, fresh.shownNotice)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }

    @Test fun aRebuiltStripInventsNothingTheOldOneDidNotShow() {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        try {
            val old = ime.onCreateInputView() as KeyboardView

            val fresh = ime.onCreateInputView() as KeyboardView
            ime.restoreRebuilt(old.shownNote, old.shownNotice, old.showingUndo)

            assertNull(fresh.shownNotice)
            assertNull(fresh.shownNote)
            assertFalse(fresh.showingUndo)
        } finally {
            runCatching { ime.onDestroy() }
        }
    }
}
