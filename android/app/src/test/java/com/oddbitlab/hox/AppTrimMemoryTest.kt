package com.oddbitlab.hox

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import org.robolectric.Shadows.shadowOf
import com.oddbitlab.hox.speech.SpeechModel
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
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

/** Memory running short gives the speech model back from any Hox screen, not only the keyboard's process callbacks.
 * No native model here: a release is seen by the keep timer it cancels. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = HexApplication::class)
class AppTrimMemoryTest {
    private fun field(name: String) = SpeechModel::class.java.getDeclaredField(name).apply { isAccessible = true }
    private val timer get() = field("timer").get(SpeechModel) as ScheduledExecutorService

    @Before fun reset() {
        SpeechModel.resetDictatingForTest()
        // A phone with memory to spare.
        val memory = ActivityManager.MemoryInfo().apply { availMem = 3_000_000_000L }
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(ActivityManager::class.java)).setMemoryInfo(memory)
    }
    @After fun clean() = SpeechModel.resetDictatingForTest()

    /** Whether a trim at [level] released the model. */
    private fun releasedBy(level: Int): Boolean {
        val keep = timer.schedule({}, 1, TimeUnit.HOURS)
        field("pending").set(SpeechModel, keep)
        (RuntimeEnvironment.getApplication() as HexApplication).onTrimMemory(level)
        timer.submit {}.get(5, TimeUnit.SECONDS)
        return keep.isCancelled.also { keep.cancel(false) }
    }

    @Test fun backgroundPressureReleasesTheModel() {
        assertTrue(releasedBy(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }

    @Test fun anOrdinaryHideWithMemoryToSpareKeepsTheModel() {
        assertFalse(releasedBy(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
    }

    @Test fun nothingIsReleasedDuringADictation() {
        SpeechModel.dictationStarted()
        assertFalse(releasedBy(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }
}
