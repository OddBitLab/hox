package com.oddbitlab.hox.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** whisper.cpp's side remembers one cancelled job (hexspeech.cpp `abandoned`, a single atomic): [slot] stands in for it,
 * and [decoding] is a decode that checks it as the real one's abort callback does. */
class StandardDecodesTest {
    private val slot = AtomicLong(0)
    private val abandoned: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val decodes = StandardDecodes(abandoned, 64) { slot.set(it) }
    private val finish = CountDownLatch(1)
    private val threads = mutableListOf<Thread>()

    @After fun end() {
        finish.countDown()
        threads.forEach { it.join(5_000) }
    }

    /** Starts [job]'s decode on its own thread; its outcome is "stopped", "whole" (it ran to its end) or "refused". */
    private fun decoding(job: Long, holdChecks: CountDownLatch? = null): AtomicReference<String?> {
        val outcome = AtomicReference<String?>()
        val started = CountDownLatch(1)
        threads += thread {
            val text = decodes.run(job) {
                started.countDown()
                holdChecks?.await(10, TimeUnit.SECONDS)
                var result: String? = null
                while (result == null) result = when {
                    slot.get() == job -> "stopped"
                    finish.await(1, TimeUnit.MILLISECONDS) -> "whole"
                    else -> null
                }
                result
            }
            outcome.set(text ?: "refused")
            started.countDown()
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))
        return outcome
    }

    private fun ended(outcome: AtomicReference<String?>): String? {
        val end = System.nanoTime() + 2_000_000_000L
        while (outcome.get() == null && System.nanoTime() < end) Thread.sleep(2)
        return outcome.get()
    }

    @Test fun cancellingAWaitingDictationElsewhereNeverLetsACancelledOneRunOn() {
        // The running decode is cancelled, and before its next check another part of Hox cancels one still waiting.
        val checks = CountDownLatch(1)
        val running = decoding(1, holdChecks = checks)
        decodes.abort(1)
        decodes.abort(2)
        checks.countDown()
        assertEquals("the cancelled decode stops", "stopped", ended(running))
        assertEquals("the waiting one never starts", "refused", ended(decoding(2)))
    }

    @Test fun aDecodeCancelledWhileItRunsStops() {
        val running = decoding(1)
        decodes.abort(1)
        assertEquals("stopped", ended(running))
    }

    @Test fun aJobCancelledBeforeItsDecodeNeverStartsIt() {
        decodes.abort(1)
        assertNull(decodes.run(1) { "decoded" })
    }

    @Test fun cancellingAnotherDictationLeavesTheRunningOneAlone() {
        val running = decoding(1)
        decodes.abort(2)
        Thread.sleep(50)
        assertNull("still decoding", running.get())
        finish.countDown()
        assertEquals("whole", ended(running))
        assertFalse(1L in abandoned)
    }

    @Test fun aCancelAfterTheDecodeEndedStopsNothing() {
        assertEquals("one", decodes.run(1) { "one" })
        decodes.abort(1)
        assertEquals("nothing runs, so nothing is stopped", 0L, slot.get())
        assertEquals("the next decode runs whole", "two", decodes.run(2) { "two" })
    }

    @Test fun aDecodeThatThrowsIsNoLongerTheRunningOne() {
        try { decodes.run<String>(1) { throw IllegalStateException("decode") } } catch (_: IllegalStateException) {}
        decodes.abort(1)
        assertEquals(0L, slot.get())
    }

    @Test fun manyCancelsNeverForgetTheRunningCancelledOne() {
        val checks = CountDownLatch(1)
        val running = decoding(1, holdChecks = checks)
        decodes.abort(1)
        for (job in 2L..500L) decodes.abort(job)
        assertTrue("the set stays capped: ${abandoned.size}", abandoned.size <= 64)
        assertTrue("its empty text is still known to be a cancel", 1L in abandoned)
        checks.countDown()
        assertEquals("stopped", ended(running))
    }
}
