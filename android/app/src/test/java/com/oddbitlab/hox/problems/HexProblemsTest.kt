package com.oddbitlab.hox.problems

import android.content.Context
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** HexProblems' ring, persistence, crash chaining and privacy boundary. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HexProblemsTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() = HexProblems.clearForTest(context)
    @After fun clean() = HexProblems.clearForTest(context)

    private fun writer(): ExecutorService =
        HexProblems::class.java.getDeclaredField("writer").apply { isAccessible = true }.get(HexProblems) as ExecutorService

    private fun fileLock(): Any =
        HexProblems::class.java.getDeclaredField("fileLock").apply { isAccessible = true }.get(HexProblems)

    private fun awaitWritten(vararg parts: String): Boolean {
        val file = File(context.filesDir, "hex-problems.json")
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end) {
            val text = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
            if (parts.all { it in text }) return true
            Thread.sleep(5)
        }
        return false
    }

    @Test fun theRingKeepsTheNewestFiveHundredAcrossRotation() {
        for (i in 1..505) HexProblems.record(context, ProblemArea.Keyboard, ProblemLevel.Info, "event_$i")
        val entries = HexProblems.entries(context)
        assertEquals(HexProblems.LIMIT, entries.size)
        assertEquals("event_505", entries.first().message)
        assertEquals("event_6", entries.last().message)
        assertFalse(entries.any { it.message == "event_5" })
    }

    private val day = 86_400_000L

    @Test fun anEntryOlderThanThirtyDaysGoesWhenTheNextOneIsRecorded() {
        val now = System.currentTimeMillis()
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "too_old", at = now - 31 * day)
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "still_recent", at = now - 29 * day)
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Info, "today", at = now)
        assertEquals(listOf("today", "still_recent"), HexProblems.entries(context).map { it.message })
    }

    @Test fun entriesOlderThanThirtyDaysGoWhenHoxStarts() {
        val now = System.currentTimeMillis()
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "too_old", at = now - 31 * day)
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "still_recent", at = now - 29 * day)
        assertTrue(awaitWritten("too_old", "still_recent"))
        (context as com.oddbitlab.hox.HexApplication).onCreate()
        writer().submit {}.get(5, TimeUnit.SECONDS)
        assertEquals(listOf("still_recent"), HexProblems.entries(context).map { it.message })
        assertFalse("too_old" in File(context.filesDir, "hex-problems.json").readText())
    }

    @Test fun hoursOfRoutineLinesNeverPushOutAnError() {
        HexProblems.record(context, ProblemArea.SpeechModel, ProblemLevel.Error, "the_cause")
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Warn, "a_warning")
        for (i in 1..2_000) HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Info, "event_$i")
        val entries = HexProblems.entries(context)
        assertEquals(HexProblems.LIMIT, entries.size)
        assertEquals(listOf("a_warning", "the_cause"), entries.takeLast(2).map { it.message })
        assertEquals("event_2000", entries.first().message)
        // A list of nothing but errors still makes room for what happens now.
        for (i in 1..600) HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "error_$i")
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Info, "now")
        assertEquals("now", HexProblems.entries(context).first().message)
        assertEquals(HexProblems.LIMIT, HexProblems.entries(context).size)
    }

    @Test fun routineLinesReachTheDiskWithoutTheCallerWaiting() {
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Info, "soon")
        val end = System.nanoTime() + 5_000_000_000
        val file = File(context.filesDir, "hex-problems.json")
        while (System.nanoTime() < end && !(file.isFile && "soon" in file.readText())) Thread.sleep(5)
        val field = HexProblems::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(HexProblems, null)
        assertEquals(listOf("soon"), HexProblems.entries(context).map { it.message })
    }

    @Test fun errorRecordsAreWrittenByTheWriterThreadWithoutBlockingTheCaller() {
        val writer = writer()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        val writerThread = AtomicReference<Thread>()
        writer.execute {
            writerThread.set(Thread.currentThread())
            blocked.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "error_off_main")
            val file = File(context.filesDir, "hex-problems.json")
            val before = if (file.isFile) file.readText() else ""
            assertFalse("the error write must not run on the caller", "error_off_main" in before)
        } finally {
            release.countDown()
        }
        assertTrue(awaitWritten("error_off_main"))
        assertEquals("Hox problem log", writerThread.get()?.name)
    }

    @Test fun anErrorFromAWorkerIsOnDiskBeforeRecordReturns() {
        val writer = writer()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        writer.execute {
            blocked.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val failure = AtomicReference<Throwable?>()
            val recorded = AtomicReference<HexProblem?>()
            val worker = Thread({
                try {
                    recorded.set(HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "worker_error_sync"))
                } catch (t: Throwable) {
                    failure.set(t)
                } finally {
                    done.countDown()
                }
            }, "Hex test worker")
            worker.start()
            assertTrue("the worker record completed without waiting for the blocked writer thread", done.await(2, TimeUnit.SECONDS))
            failure.get()?.let { throw AssertionError("worker record failed: ${it.javaClass.name}") }
            assertNotNull(recorded.get())
            val file = File(context.filesDir, "hex-problems.json")
            assertTrue("the worker Error is on disk before record returns",
                file.isFile && "worker_error_sync" in file.readText())
            worker.join(2_000)
        } finally {
            release.countDown()
        }
    }

    @Test fun aWorkerErrorReleasesTheMonitorWhileItsWriteWaitsForTheFileLock() {
        val fileLock = fileLock()
        val lockHeld = CountDownLatch(1)
        val releaseLock = CountDownLatch(1)
        val holder = Thread({
            synchronized(fileLock) {
                lockHeld.countDown()
                releaseLock.await(5, TimeUnit.SECONDS)
            }
        }, "Hex test file lock")
        holder.start()
        val workerFailure = AtomicReference<Throwable?>()
        val worker = Thread({
            try {
                HexProblems.record(context, ProblemArea.Storage, ProblemLevel.Error, "worker_error_blocked_on_write")
            } catch (t: Throwable) {
                workerFailure.set(t)
            }
        }, "Hex test blocked worker")
        try {
            assertTrue(lockHeld.await(5, TimeUnit.SECONDS))
            worker.start()
            val stateEnd = System.nanoTime() + 5_000_000_000
            while (System.nanoTime() < stateEnd && worker.state != Thread.State.BLOCKED) Thread.sleep(5)
            assertEquals("the worker waits for the file lock, not the monitor", Thread.State.BLOCKED, worker.state)
            val read = CountDownLatch(1)
            val observer = Thread({
                HexProblems.entries(context)
                read.countDown()
            }, "Hex test observer")
            observer.start()
            assertTrue("entries() must not wait for the worker's blocked write", read.await(2, TimeUnit.SECONDS))
            observer.join(2_000)
        } finally {
            releaseLock.countDown()
            worker.join(5_000)
            holder.join(5_000)
        }
        workerFailure.get()?.let { throw AssertionError("worker record failed: ${it.javaClass.name}") }
        assertTrue("the worker's error is on disk once its write completes", awaitWritten("worker_error_blocked_on_write"))
    }

    @Test fun anOlderWorkerSnapshotNeverOverwritesANewerOne() {
        val fileLock = fileLock()
        val lockHeld = CountDownLatch(1)
        val releaseLock = CountDownLatch(1)
        val holder = Thread({
            synchronized(fileLock) {
                lockHeld.countDown()
                releaseLock.await(5, TimeUnit.SECONDS)
            }
        }, "Hex test file lock")
        holder.start()
        val firstError = AtomicReference<Throwable?>()
        val secondError = AtomicReference<Throwable?>()
        val first = Thread({
            try {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "older_snapshot")
            } catch (t: Throwable) { firstError.set(t) }
        }, "Hex test older snapshot")
        val second = Thread({
            try {
                HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "newer_snapshot")
            } catch (t: Throwable) { secondError.set(t) }
        }, "Hex test newer snapshot")
        try {
            assertTrue(lockHeld.await(5, TimeUnit.SECONDS))
            first.start()
            val firstEnd = System.nanoTime() + 5_000_000_000
            while (System.nanoTime() < firstEnd && first.state != Thread.State.BLOCKED) Thread.sleep(5)
            assertEquals(Thread.State.BLOCKED, first.state)
            second.start()
            val secondEnd = System.nanoTime() + 5_000_000_000
            while (System.nanoTime() < secondEnd && second.state != Thread.State.BLOCKED) Thread.sleep(5)
            assertEquals(Thread.State.BLOCKED, second.state)
            releaseLock.countDown()
            first.join(5_000)
            second.join(5_000)
        } finally {
            releaseLock.countDown()
            first.join(5_000)
            second.join(5_000)
            holder.join(5_000)
        }
        firstError.get()?.let { throw AssertionError("first record failed: ${it.javaClass.name}") }
        secondError.get()?.let { throw AssertionError("second record failed: ${it.javaClass.name}") }
        val stored = File(context.filesDir, "hex-problems.json").readText()
        assertTrue("older snapshot must be kept only as part of the newer snapshot", "older_snapshot" in stored)
        assertTrue("newer snapshot must not be overwritten by an older one", "newer_snapshot" in stored)
    }

    @Test fun entriesPersistAndLoadAgainNewestFirst() {
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "first reason=one", at = 1_000)
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "second reason=two", at = 2_000)
        assertTrue(awaitWritten("first reason=one", "second reason=two"))
        val field = HexProblems::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(HexProblems, null)
        val entries = HexProblems.entries(context)
        assertEquals(listOf("second reason=two", "first reason=one"), entries.map { it.message })
        assertEquals(listOf(ProblemArea.Mic, ProblemArea.Clipboard), entries.map { it.area })
        assertEquals(listOf(2_000L, 1_000L), entries.map { it.at })
    }

    @Test fun concurrentFirstLoadParsesOnceAndKeepsARecordMadeDuringIt() {
        HexProblems.clearForTest(context)
        val loaded = HexProblems::class.java.getDeclaredField("loaded")
        loaded.isAccessible = true
        loaded.set(HexProblems, null)
        val parses = AtomicInteger(0)
        val inParse = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val recordStarted = CountDownLatch(1)
        val failures = AtomicReference<Throwable?>(null)
        HexProblems.readHookForTest = {
            parses.incrementAndGet()
            inParse.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val loader1 = Thread {
            try { HexProblems.entries(context) } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        val loader2 = Thread {
            secondStarted.countDown()
            try { HexProblems.entries(context) } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        val recorder = Thread {
            recordStarted.countDown()
            try {
                HexProblems.record(context, ProblemArea.Keyboard, ProblemLevel.Warn, "recorded_during_load")
            } catch (t: Throwable) { failures.compareAndSet(null, t) }
        }
        try {
            loader1.start()
            assertTrue("first load should reach the parse hook", inParse.await(5, TimeUnit.SECONDS))
            loader2.start()
            recorder.start()
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS))
            assertTrue(recordStarted.await(5, TimeUnit.SECONDS))
            // Let both waiting threads reach the holder's lock while the load is still paused.
            Thread.sleep(50)
            release.countDown()
            loader1.join(5_000)
            loader2.join(5_000)
            recorder.join(5_000)
        } finally {
            release.countDown()
            HexProblems.readHookForTest = null
            loader1.join(5_000)
            loader2.join(5_000)
            recorder.join(5_000)
        }
        assertTrue("worker failed: ${failures.get()}", failures.get() == null)
        assertEquals(1, parses.get())
        assertEquals(listOf("recorded_during_load"), HexProblems.entries(context).map { it.message })
    }

    @Test fun theCrashHandlerRecordsThenChainsToThePreviousHandler() {
        var chainedThread: Thread? = null
        var chainedError: Throwable? = null
        val previous = Thread.UncaughtExceptionHandler { thread, error -> chainedThread = thread; chainedError = error }
        val thread = Thread("Hex test crash")
        val error = IllegalStateException("an exception message that must not be persisted")
        HexProblemHandler(context, previous).uncaughtException(thread, error)

        assertTrue(chainedThread === thread)
        assertTrue(chainedError === error)
        val entry = HexProblems.entries(context).single()
        assertEquals(ProblemLevel.Error, entry.level)
        assertEquals(IllegalStateException::class.java.name, entry.exception)
        assertTrue(entry.frames.isNotEmpty())
        assertTrue(entry.message.startsWith("uncaught_exception thread=Hex test crash"))
        assertFalse(File(context.filesDir, "hex-problems.json").readText().contains("must not be persisted"))
    }

    @Test fun theCrashHandlerWritesSynchronouslyEvenWhenTheWriterIsBlocked() {
        val writer = writer()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        writer.execute {
            blocked.countDown()
            assertTrue(release.await(5, TimeUnit.SECONDS))
        }
        try {
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            var chained = false
            HexProblemHandler(context, Thread.UncaughtExceptionHandler { _, _ -> chained = true })
                .uncaughtException(Thread("Hex blocked crash"), IllegalStateException("crash detail"))
            assertTrue(chained)
            val file = File(context.filesDir, "hex-problems.json")
            assertTrue("crash handler wrote synchronously", file.isFile)
            assertTrue("uncaught_exception thread=Hex blocked crash" in file.readText())
        } finally {
            release.countDown()
        }
    }

    @Test fun longFreeTextIsRejectedRatherThanPersisted() {
        val secret = "this long dictated sentence must never appear in any exported diagnostics report " +
            "because free text can contain names addresses passwords clipboard contents or other private words " +
            "and even a prefix of it would still leak meaning"
        val entry = HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, secret)
        assertTrue(entry.message.startsWith("redacted_free_text length="))
        assertFalse(entry.message.contains("dictated sentence"))
        assertTrue(awaitWritten("redacted_free_text"))
        val stored = File(context.filesDir, "hex-problems.json").readText()
        assertFalse(stored.contains("dictated sentence"))
        assertFalse(ProblemReport.build(context).contains("dictated sentence"))
    }

    @Test fun shortStructuredMetadataSurvivesAndUnreadErrorsAreCountedThenSeen() {
        assertEquals(0, HexProblems.unreadErrorCount(context))
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "copy_skipped reason=sensitive length=42")
        assertEquals(0, HexProblems.unreadErrorCount(context))
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Error, "copy_failed error=SecurityException")
        assertEquals("copy_skipped reason=sensitive length=42", HexProblems.entries(context)[1].message)
        assertEquals(1, HexProblems.unreadErrorCount(context))
        HexProblems.markErrorsSeen(context)
        assertEquals(0, HexProblems.unreadErrorCount(context))
    }

    @Test fun clearRemovesEntriesAndTheBadge() {
        HexProblems.record(context, ProblemArea.Keyboard, ProblemLevel.Error, "keyboard_failed")
        assertNotNull(HexProblems.entries(context).firstOrNull())
        HexProblems.clear(context)
        assertEquals(emptyList<HexProblem>(), HexProblems.entries(context))
        assertEquals(0, HexProblems.unreadErrorCount(context))
    }

    @Test fun reportContainsRequiredFactsAndEntriesButNoExceptionMessages() {
        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_decode_failed",
            IllegalArgumentException("private exception detail"))
        val report = ProblemReport.build(context)
        assertTrue(report.contains("app=Hox "))
        assertTrue(report.contains("device="))
        assertTrue(report.contains("android="))
        assertTrue(report.contains("defaultKeyboard="))
        assertTrue(report.contains("speechModel="))
        assertTrue(report.contains("clipboardHistory="))
        assertTrue(report.contains("clipboardKeep="))
        assertTrue(report.contains("dictation_decode_failed"))
        assertTrue(report.contains("exception=java.lang.IllegalArgumentException"))
        assertFalse(report.contains("private exception detail"))
    }
}
