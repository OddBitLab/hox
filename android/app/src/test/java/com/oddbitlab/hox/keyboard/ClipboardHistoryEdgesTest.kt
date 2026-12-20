package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edges of the clipboard-history rules the existing tests do not pin down: the keeper's opened path, the seen
 * fingerprint, and the clock-set-back boundaries. */
class ClipboardHistoryEdgesTest {
    @Test fun openingTheKeyboardReadsTheClipAsUnannounced() {
        val calls = mutableListOf<String>()
        var on = true
        val keeper = ClipboardKeeper(enabled = { on }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read:$it" }, forget = { calls += "forget" })
        keeper.opened() // not listening yet: nothing
        keeper.sync()
        keeper.opened()
        assertEquals(listOf("add", "read:false"), calls)
        on = false
        keeper.opened() // the setting went off without a sync: still not read
        assertEquals(listOf("add", "read:false"), calls)
    }

    @Test fun stoppingWhenNotListeningDoesNothing() {
        val calls = mutableListOf<String>()
        val keeper = ClipboardKeeper(enabled = { true }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read" }, forget = { calls += "forget" })
        keeper.stop()
        assertEquals(emptyList<String>(), calls)
        assertFalse(keeper.listening)
    }

    @Test fun theFingerprintChangesWithAnyInputChange() {
        val base = ClipboardSeen.fingerprint(listOf("text/plain"), "hello", null)
        assertEquals(64, base.length)
        assertEquals(base, ClipboardSeen.fingerprint(listOf("text/plain"), "hello", null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/plain"), "hellp", null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/html", "text/plain"), "hello", null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/plain", "text/html"), "hello", null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/plain"), null, null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/plain"), "", null))
        assertNotEquals(base, ClipboardSeen.fingerprint(listOf("text/plain"), "hello", "content://0"))
    }

    @Test fun theBootstrapReadNeedsNoFingerprintYet() {
        val print = ClipboardSeen.fingerprint(listOf("text/plain"), "hello", null)
        // seen == 0 but a fingerprint is already stored: no bootstrap read.
        assertFalse(ClipboardSeen.shouldRead(seen = 0, print = print, at = 5, timestamped = false,
            fingerprint = "other", announced = false))
        // The same clip announced by the listener is still read.
        assertTrue(ClipboardSeen.shouldRead(seen = 0, print = print, at = 5, timestamped = false,
            fingerprint = "other", announced = true))
    }

    @Test fun theMarkBoundariesAreInclusiveAtNow() {
        assertEquals(100L, ClipboardSeen.mark(seen = 100, at = 100, now = 100)) // seen == now: kept
        assertEquals(99L, ClipboardSeen.mark(seen = 200, at = 100, now = 100))   // seen ahead, copy at now: at - 1
        assertEquals(200L, ClipboardSeen.mark(seen = 200, at = 150, now = 100))  // copy dated after now: seen kept
        assertEquals(200L, ClipboardSeen.mark(seen = 200, at = 50, now = 200))   // seen == now exactly: kept
    }

    @Test fun aPinnedItemDatedInTheFutureIsStillKept() {
        val items = listOf(CopiedText("pin", 5_000, pinned = true), CopiedText("plain", 5_000))
        assertEquals(listOf("pin"), ClipboardRules.current(items, now = 1_000).map { it.text })
    }

    @Test fun anItemCopiedExactlyNowIsKept() {
        val items = listOf(CopiedText("now", 1_000))
        assertEquals(items, ClipboardRules.current(items, now = 1_000))
        assertEquals(1_000L + ClipboardRules.LIFETIME_MS, ClipboardRules.nextExpiry(items, now = 1_000))
    }

    @Test fun pinningAndDeletingAnUnknownIdChangeNothing() {
        // In the order the rules keep them: pinned first, then the newest.
        val items = listOf(CopiedText("b", 2, pinned = true), CopiedText("a", 1))
        assertEquals(items, ClipboardRules.pin(items, "missing", true))
        assertEquals(items, ClipboardRules.pin(items, "missing", false))
        assertEquals(items, ClipboardRules.delete(items, "missing"))
    }

    @Test fun thePreviewOfBlankTextIsEmpty() {
        assertEquals("", ClipboardRules.preview(""))
        assertEquals("", ClipboardRules.preview("  \n \n"))
        assertEquals("hi", ClipboardRules.preview("  hi  "))
    }
}
