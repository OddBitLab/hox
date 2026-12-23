package com.oddbitlab.hox.keyboard

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Test

/** The late-correction model's thread goes when it has nothing to do, and the next question gets a new one. */
class LateFixerThreadTest {
    @Test fun anIdleFixerThreadEndsAndLaterWorkStillRuns() {
        val executor = lateFixerExecutor(idleMs = 20)
        fun worker(): Thread {
            var ran: Thread? = null
            val done = java.util.concurrent.CountDownLatch(1)
            executor.execute { ran = Thread.currentThread(); done.countDown() }
            done.await(5, TimeUnit.SECONDS)
            return ran!!
        }
        val first = worker()
        first.join(5_000)
        assertFalse("nothing to do: the thread is gone", first.isAlive)
        assertNotSame(first, worker())
    }
}
