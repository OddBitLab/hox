package com.oddbitlab.hox.speech

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The keep timer must never free the model while a dictation is running. Its decision and a dictation start
 * used to race: [SpeechModel.releaseIfIdle] read `dictating` once and then freed, and a start landing after
 * that read still got Free — the model was freed out from under the new dictation and its first words waited
 * for a full reload. Bumping the generation on a start cannot fix that (a timer past its check is never
 * re-asked); the decision and the start must be decided under one lock. These tests drive the real private
 * [SpeechModel.releaseIfIdle] through reflection. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class KeepTimerStartRaceTest {
    private fun field(name: String) = SpeechModel::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun generation(): Long = (field("keepGeneration").get(SpeechModel) as AtomicLong).get()
    private fun setLoaded(value: String?) = field("loaded").set(SpeechModel, value)
    private fun getLoaded(): String? = field("loaded").get(SpeechModel) as String?

    private fun invokeReleaseIfIdle(mine: Long) {
        val method = SpeechModel::class.java.getDeclaredMethod("releaseIfIdle", Long::class.javaPrimitiveType)
        method.isAccessible = true
        method.invoke(SpeechModel, mine)
    }

    @After fun reset() {
        SpeechModel.resetDictatingForTest()
        setLoaded(null)
    }

    @Test fun aDictationStartedBeforeTheTimersCheckKeepsTheModel() {
        SpeechModel.resetDictatingForTest()
        SpeechModel.dictationStarted()
        setLoaded("fake-model")
        invokeReleaseIfIdle(generation())
        assertEquals("a timer firing under a dictation defers and keeps the model", "fake-model", getLoaded())
    }

    @Test fun aTimerFiringWithNoDictationFreesTheModel() {
        SpeechModel.resetDictatingForTest()
        setLoaded("fake-model")
        invokeReleaseIfIdle(generation())
        assertNull("the newest timer with nothing dictating frees the model", getLoaded())
    }

    @Test fun theTimersDecisionAndAStartAreDecidedUnderOneLock() {
        // The one lock the decision and a start must share. Before the fix there is none: a start lands
        // inside the timer's decision window and the model is freed under it.
        val lock = field("dictationStartLock").get(SpeechModel) as Any
        SpeechModel.resetDictatingForTest()
        setLoaded("fake-model")
        val mine = generation()
        val fired = CountDownLatch(1)
        val timer = Thread({ invokeReleaseIfIdle(mine); fired.countDown() }, "keep timer under test")
        synchronized(lock) {
            timer.start()
            assertFalse("the firing timer decided while a start held the one lock",
                fired.await(300, TimeUnit.MILLISECONDS))
            // A start that lands now is counted before the timer's decision, so the timer must defer.
            SpeechModel.dictationStarted()
        }
        assertTrue("the timer finishes once the lock is free", fired.await(5, TimeUnit.SECONDS))
        timer.join(5_000)
        assertEquals("the start landed before the decision, so the timer defers and keeps the model",
            "fake-model", getLoaded())
    }
}
