package com.oddbitlab.hox.update

import android.app.Application
import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The update card's state is written from several threads — the check thread, the download thread, the open
 * and install workers, main — and every write is a read-modify-write (`state = state.copy(...)`). With no common
 * lock a concurrent write lands inside another's read and is lost: the card freezes on "Downloading…" with no
 * Install button and the retry tap is refused until the process restarts. Every write must therefore funnel
 * through the one lock [UpdateCenter]'s synchronized entries already take. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCenterStateThreadsTest {
    private val context: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE)

    @Before fun cleanBefore() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
    }

    @After fun cleanAfter() {
        UpdateCenter.resetForTest()
        prefs.edit().clear().commit()
    }

    @Test fun aStateWriteWaitsForTheOneLockEveryWriterTakes() {
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot(automatic = true))
        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        val writer = Thread {
            started.countDown()
            UpdateCenter.setAutomatic(context, false)
            done.countDown()
        }
        // Holding the one lock every writer must take: the write cannot land while this thread holds it.
        synchronized(UpdateCenter) {
            writer.start()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse("a state write landed while another thread held the writers' one lock: " +
                "a read-modify-write landing inside another writer's read is a lost update",
                done.await(2, TimeUnit.SECONDS))
        }
        assertTrue("the write goes through once the lock is free", done.await(5, TimeUnit.SECONDS))
        assertFalse(UpdateCenter.state.automatic)
        writer.join(5_000)
    }

    @Test fun aWriteFromTheOpenWorkerAlsoTakesTheOneLock() {
        // The open worker restores a downloaded card with its own read-modify-write; it must take the same lock.
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot())
        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        val writer = Thread {
            started.countDown()
            UpdateCenter.recordMoxInstalled(context, "2.1.0", null)
            done.countDown()
        }
        synchronized(UpdateCenter) {
            writer.start()
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertFalse("the open worker's state write bypassed the writers' one lock",
                done.await(2, TimeUnit.SECONDS))
        }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        writer.join(5_000)
    }
}
