package com.oddbitlab.hox.problems

import android.content.Context
import java.io.File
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

    @Test fun theRingKeepsTheNewestFiveHundredAcrossRotation() {
        for (i in 1..505) HexProblems.record(context, ProblemArea.Keyboard, ProblemLevel.Info, "event_$i")
        val entries = HexProblems.entries(context)
        assertEquals(HexProblems.LIMIT, entries.size)
        assertEquals("event_505", entries.first().message)
        assertEquals("event_6", entries.last().message)
        assertFalse(entries.any { it.message == "event_5" })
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

    @Test fun entriesPersistAndLoadAgainNewestFirst() {
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "first reason=one", at = 1_000)
        HexProblems.record(context, ProblemArea.Mic, ProblemLevel.Error, "second reason=two", at = 2_000)
        val field = HexProblems::class.java.getDeclaredField("loaded")
        field.isAccessible = true
        field.set(HexProblems, null)
        val entries = HexProblems.entries(context)
        assertEquals(listOf("second reason=two", "first reason=one"), entries.map { it.message })
        assertEquals(listOf(ProblemArea.Mic, ProblemArea.Clipboard), entries.map { it.area })
        assertEquals(listOf(2_000L, 1_000L), entries.map { it.at })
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

    @Test fun longFreeTextIsRejectedRatherThanPersisted() {
        val secret = "this long dictated sentence must never appear in any exported diagnostics report " +
            "because free text can contain names addresses passwords clipboard contents or other private words " +
            "and even a prefix of it would still leak meaning"
        val entry = HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, secret)
        assertTrue(entry.message.startsWith("redacted_free_text length="))
        assertFalse(entry.message.contains("dictated sentence"))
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
        assertTrue(report.contains("dictation_decode_failed"))
        assertTrue(report.contains("exception=java.lang.IllegalArgumentException"))
        assertFalse(report.contains("private exception detail"))
    }
}
