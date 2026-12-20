package com.oddbitlab.hox.keyboard

import android.content.ClipDescription
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Labs › Keyboard › Clipboard history (ClipboardHistory.kt): what is never kept, how long the rest stays, pins, the
 * limits, Clear, and that off means no listener, no read and nothing kept. */
class ClipboardHistoryTest {
    private val hour = ClipboardRules.LIFETIME_MS
    private fun keeps(text: String? = "a copy", isText: Boolean = true, sensitive: Boolean = false, own: Boolean = false,
                      privateField: Boolean = false) =
        ClipboardRules.keeps(text, isText, sensitive, own, privateField)
    /** A description's extras as the store reads them: one boolean per key. */
    private fun extras(vararg set: String): (String) -> Boolean = { it in set }

    @Test fun aPlainCopyIsKept() = assertTrue(keeps())

    // What is never kept, one case each.

    @Test fun aClipMarkedSensitiveWithAndroid13sConstantIsNotKept() {
        // ClipDescription.EXTRA_IS_SENSITIVE (Android 13 and later) is the key the store reads.
        assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, ClipboardRules.SENSITIVE)
        assertTrue(ClipboardRules.sensitive(extras(ClipDescription.EXTRA_IS_SENSITIVE)))
        assertFalse(keeps(sensitive = true))
    }

    @Test fun aClipMarkedSensitiveWithTheLiteralKeyOlderPasswordManagersSetIsNotKept() {
        // Below Android 13 password managers put the key as a string (KeePassDX; Bitwarden does both).
        assertTrue(ClipboardRules.sensitive(extras("android.content.extra.IS_SENSITIVE")))
        assertFalse(ClipboardRules.sensitive(extras()))
        assertFalse(ClipboardRules.sensitive(extras(ClipboardRules.OWN)))
    }

    @Test fun aCopyMadeWhileAPrivateFieldIsOpenIsNotKept() = assertFalse(keeps(privateField = true))

    @Test fun aCopyIsAttributedToAPrivateFieldShownNowOrAMomentAgo() {
        val now = 100_000L
        val window = ClipboardRules.PRIVATE_FIELD_WINDOW_MS
        assertTrue(ClipboardRules.privateFieldCopy(shownPrivate = true, lastPrivateAt = 0L, now = now))
        assertTrue(ClipboardRules.privateFieldCopy(shownPrivate = false, lastPrivateAt = now - 1, now = now))
        assertTrue(ClipboardRules.privateFieldCopy(shownPrivate = false, lastPrivateAt = now - window + 1, now = now))
        assertFalse(ClipboardRules.privateFieldCopy(shownPrivate = false, lastPrivateAt = now - window, now = now))
        assertFalse(ClipboardRules.privateFieldCopy(shownPrivate = false, lastPrivateAt = 0L, now = now))
        // A clock set back leaves the moment in the future: not attributed, as the other time rules here treat it.
        assertFalse(ClipboardRules.privateFieldCopy(shownPrivate = false, lastPrivateAt = now + 1, now = now))
    }

    @Test fun aClipThatIsNotTextIsNotKept() = assertFalse(keeps(isText = false))

    @Test fun aClipWithNoTextIsNotKept() = assertFalse(keeps(text = null))

    @Test fun blankTextIsNotKept() {
        assertFalse(keeps(text = ""))
        assertFalse(keeps(text = " \n\t"))
    }

    @Test fun textOverTheLengthLimitIsNotKept() {
        assertFalse(keeps(text = "x".repeat(ClipboardRules.MAX_LENGTH + 1)))
        assertTrue(keeps(text = "x".repeat(ClipboardRules.MAX_LENGTH)))
    }

    @Test fun hexsOwnCopiesAreNotKept() {
        assertTrue(ClipboardRules.own(extras(ClipboardRules.OWN)))
        assertFalse(ClipboardRules.own(extras(ClipboardRules.SENSITIVE)))
        assertFalse(keeps(own = true))
    }

    // The lab off.

    @Test fun withTheLabOffTheClipboardIsNeverListenedToOrRead() {
        var listens = 0; var reads = 0; var forgets = 0
        val keeper = ClipboardKeeper(enabled = { false }, listen = { listens++ }, read = { reads++ }, forget = { forgets++ })
        keeper.sync(); keeper.copied(); keeper.copied(); keeper.stop()
        assertEquals(listOf(0, 0, 0), listOf(listens, reads, forgets))
        assertFalse(keeper.listening)
    }

    @Test fun turningItOffRemovesTheListenerAndDeletesEverything() {
        var on = true
        val calls = mutableListOf<String>()
        val keeper = ClipboardKeeper(enabled = { on }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read" }, forget = { calls += "forget" })
        keeper.sync(); keeper.sync(); keeper.copied()
        on = false
        keeper.copied() // a copy announced as the lab turns off is not read
        keeper.sync(); keeper.copied()
        assertEquals(listOf("add", "read", "remove", "forget"), calls)
        assertFalse(keeper.listening)
    }

    @Test fun theKeyboardGoingAwayRemovesTheListenerButKeepsTheTexts() {
        val calls = mutableListOf<String>()
        val keeper = ClipboardKeeper(enabled = { true }, listen = { calls += if (it) "add" else "remove" },
            read = { calls += "read" }, forget = { calls += "forget" })
        keeper.sync(); keeper.stop(); keeper.copied()
        assertEquals(listOf("add", "remove"), calls)
    }

    // How long texts stay, pins, limits and Clear.

    @Test fun anUnpinnedTextGoesAnHourAfterItWasCopied() {
        val items = listOf(CopiedText("old", 0), CopiedText("new", hour / 2))
        assertEquals(listOf("new", "old"), ClipboardRules.current(items, hour - 1).map { it.text })
        assertEquals(listOf("new"), ClipboardRules.current(items, hour).map { it.text })
    }

    @Test fun theTimerIsSetForTheOldestUnpinnedTextAndMovesOnOnceItIsDue() {
        val items = listOf(CopiedText("pin", 0, pinned = true), CopiedText("new", hour / 2), CopiedText("old", hour / 4))
        assertEquals(hour / 4 + hour, ClipboardRules.nextExpiry(items, hour / 2))
        // At that moment "old" is due; the pin stays and the timer moves to "new".
        assertEquals(listOf("pin", "new"), ClipboardRules.current(items, hour / 4 + hour).map { it.text })
        assertEquals(hour / 2 + hour, ClipboardRules.nextExpiry(items, hour / 4 + hour))
    }

    @Test fun noTimerWhileNothingUnpinnedIsKept() {
        assertNull(ClipboardRules.nextExpiry(emptyList(), 0))
        assertNull(ClipboardRules.nextExpiry(listOf(CopiedText("pin", 0, pinned = true)), 2 * hour))
        assertNull(ClipboardRules.nextExpiry(listOf(CopiedText("old", 0)), hour))
    }

    @Test fun aPinnedTextOutlivesTheHour() {
        val items = listOf(CopiedText("kept", 0, pinned = true), CopiedText("old", 0))
        assertEquals(listOf("kept"), ClipboardRules.current(items, 30 * 24 * hour).map { it.text })
    }

    @Test fun aTextDatedInTheFutureByAClockSetBackGoes() {
        assertEquals(emptyList<CopiedText>(), ClipboardRules.current(listOf(CopiedText("later", 5_000)), 1_000))
    }

    @Test fun pinningAndUnpinningMoveATextBetweenTheTwoGroups() {
        val items = listOf(CopiedText("b", 20), CopiedText("a", 10))
        val pinned = ClipboardRules.pin(items, "a", true)
        assertEquals(listOf(CopiedText("a", 10, pinned = true), CopiedText("b", 20)), pinned)
        assertEquals(listOf(CopiedText("b", 20), CopiedText("a", 10)), ClipboardRules.pin(pinned, "a", false))
    }

    @Test fun aRepeatedCopyMovesToTheTopAndKeepsItsPin() {
        val start = listOf(CopiedText("b", 20), CopiedText("a", 10, pinned = true))
        assertEquals(listOf(CopiedText("a", 30, pinned = true), CopiedText("b", 20)), ClipboardRules.add(start, "a", 30))
        assertEquals(listOf("c", "b"), ClipboardRules.add(listOf(CopiedText("b", 20)), "c", 30).map { it.text })
    }

    @Test fun twentyRecentAndTwentyPinnedAreKeptPinnedFirst() {
        val recent = (1..25).map { CopiedText("r$it", it.toLong()) }
        val pinned = (1..25).map { CopiedText("p$it", it.toLong(), pinned = true) }
        val kept = ClipboardRules.current(recent + pinned, 30)
        assertEquals((25 downTo 6).map { "p$it" } + (25 downTo 6).map { "r$it" }, kept.map { it.text })
    }

    @Test fun theTwentyFirstCopyPushesOutTheOldest() {
        val items = (1..20).fold(emptyList<CopiedText>()) { list, i -> ClipboardRules.add(list, "t$i", i.toLong()) }
        val after = ClipboardRules.add(items, "t21", 21)
        assertEquals(20, after.size)
        assertFalse(after.any { it.text == "t1" })
        assertEquals("t21", after.first().text)
    }

    @Test fun deleteRemovesOneTextPinnedOrNot() {
        val items = listOf(CopiedText("a", 2, pinned = true), CopiedText("b", 1))
        assertEquals(listOf("b"), ClipboardRules.delete(items, "a").map { it.text })
        assertEquals(listOf("a"), ClipboardRules.delete(items, "b").map { it.text })
    }

    @Test fun clearLeavesThePinnedTexts() {
        val items = listOf(CopiedText("p", 1, pinned = true), CopiedText("a", 3), CopiedText("b", 2))
        assertEquals(listOf(CopiedText("p", 1, pinned = true)), ClipboardRules.clear(items))
    }

    @Test fun thePanelShowsATextsOwnLinesWithoutBlankOnes() {
        assertEquals("first\nsecond\nthird", ClipboardRules.preview("  first\n\n\n  second\nthird \n"))
    }

    // The chosen keep time (Settings › Clipboard › Keep copied items).

    @Test fun theDefaultLifetimeIsOneHour() {
        assertEquals(ClipboardRules.LIFETIME_MS, ClipboardKeep.OneHour.lifetimeMs)
        val items = listOf(CopiedText("old", 0), CopiedText("new", ClipboardRules.LIFETIME_MS / 2))
        assertEquals(ClipboardRules.current(items, ClipboardRules.LIFETIME_MS - 1),
            ClipboardRules.current(items, ClipboardRules.LIFETIME_MS - 1, ClipboardRules.LIFETIME_MS))
        assertEquals(ClipboardRules.nextExpiry(items, 0),
            ClipboardRules.nextExpiry(items, 0, ClipboardRules.LIFETIME_MS))
    }

    @Test fun anUnknownStoredNumberMeansOneHour() {
        assertEquals(ClipboardKeep.OneHour, ClipboardKeep.of(60))
        assertEquals(ClipboardKeep.OneHour, ClipboardKeep.of(7))
        assertEquals(ClipboardKeep.OneHour, ClipboardKeep.of(-5))
        assertEquals(ClipboardKeep.TenMinutes, ClipboardKeep.of(10))
        assertEquals(ClipboardKeep.SixHours, ClipboardKeep.of(360))
        assertEquals(ClipboardKeep.OneDay, ClipboardKeep.of(1440))
        assertEquals(ClipboardKeep.OneWeek, ClipboardKeep.of(10080))
        assertEquals(ClipboardKeep.ThirtyDays, ClipboardKeep.of(43200))
        assertEquals(ClipboardKeep.UntilDeleted, ClipboardKeep.of(0))
    }

    @Test fun everyTimedChoiceKeepsAnItemUntilItsTimeAndNotAfter() {
        for (keep in ClipboardKeep.entries.filter { it.minutes > 0 }) {
            val lifetime = keep.lifetimeMs
            val items = listOf(CopiedText("item", 1_000))
            assertEquals("kept one millisecond before its time: $keep", listOf("item"),
                ClipboardRules.current(items, 1_000 + lifetime - 1, lifetime).map { it.text })
            assertEquals("gone at its time: $keep", emptyList<String>(),
                ClipboardRules.current(items, 1_000 + lifetime, lifetime).map { it.text })
            assertEquals("the timer is set for its time: $keep",
                1_000L + lifetime, ClipboardRules.nextExpiry(items, 1_000, lifetime))
            assertNull("no timer once it is due: $keep",
                ClipboardRules.nextExpiry(items, 1_000 + lifetime, lifetime))
        }
    }

    @Test fun untilDeletedKeepsEverythingEvenAfterTenYearsAndNeverSetsATimer() {
        val tenYears = 10L * 365 * 24 * 60 * 60 * 1000
        val items = listOf(CopiedText("old", 0), CopiedText("pin", 0, pinned = true))
        assertEquals(listOf("pin", "old"),
            ClipboardRules.current(items, tenYears, ClipboardKeep.UntilDeleted.lifetimeMs).map { it.text })
        assertNull(ClipboardRules.nextExpiry(items, tenYears, ClipboardKeep.UntilDeleted.lifetimeMs))
        assertNull(ClipboardRules.nextExpiry(items, 0, ClipboardKeep.UntilDeleted.lifetimeMs))
    }

    @Test fun aClockSetBackDropsAFutureItemForEveryTimedChoiceButNotUntilDeleted() {
        for (keep in ClipboardKeep.entries.filter { it.minutes > 0 }) {
            assertEquals("a timed choice drops a future-dated item: $keep", emptyList<String>(),
                ClipboardRules.current(listOf(CopiedText("later", 5_000)), 1_000, keep.lifetimeMs).map { it.text })
        }
        assertEquals(listOf("later"),
            ClipboardRules.current(listOf(CopiedText("later", 5_000)), 1_000,
                ClipboardKeep.UntilDeleted.lifetimeMs).map { it.text })
    }

    @Test fun aPinnedItemStaysWithEveryChoice() {
        val farFuture = 30L * 365 * 24 * 60 * 60 * 1000
        val items = listOf(CopiedText("pin", 0, pinned = true), CopiedText("old", 0))
        for (keep in ClipboardKeep.entries.filter { it.minutes > 0 }) {
            assertEquals("the pin stays and the unpinned item goes: $keep", listOf("pin"),
                ClipboardRules.current(items, farFuture, keep.lifetimeMs).map { it.text })
        }
        assertEquals(listOf("pin", "old"),
            ClipboardRules.current(items, farFuture, ClipboardKeep.UntilDeleted.lifetimeMs).map { it.text })
    }

    @Test fun theScreenshotLookBackStaysAnHourButNeverExceedsTheChosenTime() {
        assertEquals(ClipboardRules.LIFETIME_MS,
            ClipboardRules.screenshotLookBackMs(ClipboardKeep.OneHour.lifetimeMs))
        assertEquals(ClipboardKeep.TenMinutes.lifetimeMs,
            ClipboardRules.screenshotLookBackMs(ClipboardKeep.TenMinutes.lifetimeMs))
        assertEquals(ClipboardRules.LIFETIME_MS,
            ClipboardRules.screenshotLookBackMs(ClipboardKeep.SixHours.lifetimeMs))
        assertEquals(ClipboardRules.LIFETIME_MS,
            ClipboardRules.screenshotLookBackMs(ClipboardKeep.UntilDeleted.lifetimeMs))
    }

    @Test fun persistenceRunsOffTheCallerThreadCoalescesBurstsAndHonorsDelete() {
        val dir = Files.createTempDirectory("hex-clipboard-persist").toFile()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-clipboard-writer").apply { isDaemon = true } }
        try {
            val target = File(dir, "clipboard-history.json")
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val settled = CountDownLatch(2)
            val writerThread = AtomicReference<Thread>()
            val events = Collections.synchronizedList(ArrayList<String>())

            val persistence = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    writerThread.set(Thread.currentThread())
                    if (snapshot == "v1") {
                        firstStarted.countDown()
                        assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText(snapshot)
                    events.add("write:$snapshot")
                    settled.countDown()
                },
                remove = { file ->
                    file.delete()
                    events.add("delete")
                },
            )

            // v1 starts on the background thread; caller returns immediately without blocking on fsync.
            persistence.save(target, "v1")
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS))
            assertNotEquals(Thread.currentThread(), writerThread.get())

            // Rapid intermediate snapshots v2..v19 coalesce into v20 while v1 is in flight.
            for (i in 2..20) persistence.save(target, "v$i")
            releaseFirst.countDown()
            assertTrue(settled.await(5, TimeUnit.SECONDS))
            executor.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf("write:v1", "write:v20"), events.toList())
            assertEquals("v20", target.readText())

            // A delete queued after a write removes the file and never lets an earlier queued write win.
            val blockWrite = CountDownLatch(1)
            val writeEntered = CountDownLatch(1)
            val log = Collections.synchronizedList(ArrayList<String>())
            val deleting = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    if (snapshot == "hold") {
                        writeEntered.countDown()
                        assertTrue(blockWrite.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText(snapshot)
                    log.add("write:$snapshot")
                },
                remove = { file ->
                    file.delete()
                    log.add("delete")
                },
            )

            deleting.save(target, "hold")
            assertTrue(writeEntered.await(5, TimeUnit.SECONDS))
            deleting.save(target, "superseded")
            deleting.delete(target)
            blockWrite.countDown()
            executor.submit {}.get(5, TimeUnit.SECONDS)

            assertEquals(listOf("write:hold", "delete"), log.toList())
            assertFalse(target.exists())
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test fun aCopyEventDoesNotWaitForABlockedDiskWrite() {
        val dir = Files.createTempDirectory("hex-clipboard-blocked").toFile()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-clipboard-blocked").apply { isDaemon = true } }
        val historyStarted = CountDownLatch(1)
        val releaseHistory = CountDownLatch(1)
        try {
            val history = File(dir, "clipboard-history.json")
            val offer = File(dir, "clipboard-offer.json")
            val events = Collections.synchronizedList(ArrayList<String>())
            val persistence = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    if (snapshot == "history") {
                        historyStarted.countDown()
                        assertTrue(releaseHistory.await(5, TimeUnit.SECONDS))
                    }
                    file.writeText(snapshot)
                    events.add(snapshot)
                },
            )
            val copyDone = CountDownLatch(1)
            Thread({
                persistence.save(history, "history")
                persistence.save(offer, "offer")
                copyDone.countDown()
            }, "test-copy-event").apply { isDaemon = true; start() }

            assertTrue("the copy path waited for the blocked disk write", copyDone.await(2, TimeUnit.SECONDS))
            assertTrue(historyStarted.await(2, TimeUnit.SECONDS))
            assertTrue("nothing is written while the history write is blocked", events.isEmpty())
            releaseHistory.countDown()
            executor.submit {}.get(5, TimeUnit.SECONDS)
            assertEquals(listOf("history", "offer"), events.toList())
        } finally {
            releaseHistory.countDown()
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test fun queuedWritesKeepHistoryBeforeTheOfferReference() {
        val dir = Files.createTempDirectory("hex-clipboard-order").toFile()
        try {
            val history = File(dir, "clipboard-history.json")
            val offer = File(dir, "clipboard-offer.json")
            val tasks = ArrayList<Runnable>()
            val events = ArrayList<String>()
            val persistence = ClipboardPersistence<String>(
                executor = Executor { runnable -> tasks.add(runnable); Unit },
                write = { _, snapshot -> events.add("write:$snapshot") },
                remove = { file -> events.add("delete:${file.name}") },
            )
            // A pending offer delete from an earlier paste must not overtake a newer history-then-offer pair.
            persistence.delete(offer)
            persistence.save(history, "history")
            persistence.save(offer, "offer")
            assertTrue("the caller returned before any disk work ran", events.isEmpty())
            while (tasks.isNotEmpty()) tasks.removeAt(0).run()
            assertEquals(listOf("write:history", "write:offer"), events)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aFailedHistoryWriteSuppressesAnOfferWriteInALaterDrain() {
        val dir = Files.createTempDirectory("hex-clipboard-history-fail").toFile()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-clipboard-fail").apply { isDaemon = true } }
        try {
            val history = File(dir, "clipboard-history.json")
            val offer = File(dir, "clipboard-offer.json")
            val events = Collections.synchronizedList(ArrayList<String>())
            val persistence = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    if (file == history) throw IOException("disk full")
                    file.writeText(snapshot)
                    events.add("write:${file.name}:$snapshot")
                },
                remove = { file ->
                    file.delete()
                    events.add("delete:${file.name}")
                },
                isOffer = { it.name == "clipboard-offer.json" },
            )
            persistence.save(history, "history")
            persistence.flush()
            offer.writeText("stale offer")
            persistence.save(offer, "offer")
            persistence.flush()
            assertFalse("an offer write after a failed history write is not written", offer.exists())
            assertTrue("no offer write reached the disk", events.none { it.startsWith("write:${offer.name}") })
            assertTrue("the stale offer was removed", events.contains("delete:${offer.name}"))
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test fun aThrowingHistoryDeleteDoesNotClearAFailedHistoryWrite() {
        val dir = Files.createTempDirectory("hex-clipboard-history-delete-fail").toFile()
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-clipboard-delete-fail").apply { isDaemon = true } }
        try {
            val history = File(dir, "clipboard-history.json")
            val offer = File(dir, "clipboard-offer.json")
            val events = Collections.synchronizedList(ArrayList<String>())
            val persistence = ClipboardPersistence<String>(
                executor = executor,
                write = { file, snapshot ->
                    if (file == history) throw IOException("disk full")
                    file.writeText(snapshot)
                    events.add("write:${file.name}:$snapshot")
                },
                remove = { file ->
                    if (file == history) throw IOException("delete failed")
                    file.delete()
                    events.add("delete:${file.name}")
                },
                isOffer = { it.name == "clipboard-offer.json" },
            )
            persistence.save(history, "history")
            persistence.flush()
            persistence.delete(history)
            persistence.flush()
            offer.writeText("stale offer")
            persistence.save(offer, "offer")
            persistence.flush()
            assertFalse("a throwing history delete must not clear the failed history write", offer.exists())
            assertTrue("no offer write reached the disk", events.none { it.startsWith("write:${offer.name}") })
            assertTrue("the stale offer was removed", events.contains("delete:${offer.name}"))
        } finally {
            executor.shutdownNow()
            dir.deleteRecursively()
        }
    }
}
