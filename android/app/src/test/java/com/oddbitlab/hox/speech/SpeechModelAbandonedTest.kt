package com.oddbitlab.hox.speech

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The abandoned-job set only grew; entries now end with their decode and the set is capped, because job
 * numbers are never reused and a stale entry could never abort a future decode. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SpeechModelAbandonedTest {
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @After fun end() {
        SpeechModel.englishUsed = false
        abandonedSet().clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun abandonedSet(): MutableSet<Long> {
        val field = SpeechModel::class.java.getDeclaredField("abandoned")
        field.isAccessible = true
        return field.get(SpeechModel) as MutableSet<Long>
    }

    @Test fun abandonedJobsAreCapped() {
        val set = abandonedSet()
        set.clear()
        repeat(500) { SpeechModel.abort(it.toLong()) }
        assertTrue("the set is capped, not unbounded: ${set.size}", set.size <= 64)
    }

    @Test fun anAbandonedEntryEndsWithItsDecode() {
        val set = abandonedSet()
        set.clear()
        SpeechModel.abort(777L)
        assertTrue(777L in set)
        val app = RuntimeEnvironment.getApplication()
        // No native library in this JVM: the decode fails with a LinkageError, and its entry must still be erased.
        assertThrows(LinkageError::class.java) {
            SpeechModel.decode(app, ShortArray(1600), 1600, options, 777L)
        }
        assertFalse("the entry is erased when the decode ends", 777L in set)
    }
}
