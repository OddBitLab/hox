package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The copy-seen rule that makes default-on Clipboard history safe: the first keyboard opening reads the current
 * undated clip once, turning history on by hand does not import old clips, and listener announcements are not filtered
 * away by an unchanged clipboard. */
class ClipboardSeenTest {
    private val print = ClipboardSeen.fingerprint(listOf("text/plain"), "hello", null)

    @Test fun theDefaultOnInstallReadsOneUndatedClipAtItsFirstKeyboardOpening() {
        assertTrue(ClipboardSeen.shouldRead(seen = 0, print = null, at = 100, timestamped = false, print, announced = false))
    }

    @Test fun theSameUndatedClipIsNotReadAgainOnLaterOpenings() {
        assertFalse(ClipboardSeen.shouldRead(seen = 100, print = print, at = 100, timestamped = false, print, announced = false))
    }

    @Test fun afterBeginAnUndatedClipAlreadyThereIsNotImported() {
        assertFalse(ClipboardSeen.shouldRead(seen = 100, print = null, at = 101, timestamped = false, print, announced = false))
    }

    @Test fun anAnnouncementStillReadsAnUndatedChangedClip() {
        assertTrue(ClipboardSeen.shouldRead(seen = 100, print = print, at = 100, timestamped = false, print, announced = true))
    }

    @Test fun timestampedClipsUseTheirTimestampFirst() {
        assertFalse(ClipboardSeen.shouldRead(seen = 100, print = null, at = 100, timestamped = true, print, announced = true))
        assertTrue(ClipboardSeen.shouldRead(seen = 100, print = print, at = 101, timestamped = true, print, announced = false))
    }

    @Test fun aClockSetBackDoesNotSilenceNewCopies() {
        // Seen at 10:00, then the clock goes back to 09:00: a copy made at 09:00 counts, and only once.
        val mark = ClipboardSeen.mark(seen = 10_000, at = 8_990, now = 9_000)
        assertTrue(ClipboardSeen.shouldRead(mark, print, at = 8_990, timestamped = true, print, announced = true))
        assertFalse(ClipboardSeen.shouldRead(ClipboardSeen.mark(8_990, 8_990, 9_000), print, 8_990, true, print, announced = false))
        // The copy already looked at keeps its own later date and stays seen; a normal clock changes nothing.
        assertEquals(10_000, ClipboardSeen.mark(seen = 10_000, at = 10_000, now = 9_000))
        assertEquals(8_000, ClipboardSeen.mark(seen = 8_000, at = 8_990, now = 9_000))
    }
}
