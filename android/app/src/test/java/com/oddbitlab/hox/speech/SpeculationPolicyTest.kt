package com.oddbitlab.hox.speech

import android.content.ComponentCallbacks2
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeculationPolicyTest {
    private val options = SpeechOptions(Style.entries.first(), DictationLanguage.English, clean = false, translate = false)

    @Test fun powerGatesArePureAndCheap() {
        fun power(saver: Boolean = false, hot: Boolean = false, battery: Int = 100, charging: Boolean = true) =
            speculationBlock(SpeculationPower(saver, hot, battery, charging))
        assertNull(power())
        assertEquals("power saver", power(saver = true))
        assertEquals("hot", power(hot = true))
        assertEquals("battery", power(battery = 15, charging = false))
        assertNull(power(battery = 15, charging = true))
        assertNull(power(battery = 16, charging = false))
    }

    @Test fun modelKeepTimeFollowsAvailableMemory() {
        assertEquals(SpeechModel.KEEP_LONG_MS, keepMsFor(2_000_000_000L))
        assertEquals(SpeechModel.KEEP_LONG_MS, keepMsFor(3_500_000_000L))
        assertEquals(SpeechModel.KEEP_SHORT_MS, keepMsFor(1_999_999_999L))
        assertEquals(SpeechModel.KEEP_SHORT_MS, keepMsFor(0L))
    }

    @Test fun hidingTheKeyboardReleasesOnlyUnderRealMemoryPressure() {
        assertFalse(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, false, 3_000_000_000L))
        assertFalse(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, false, 1_000_000_000L))
        assertTrue(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, false, 999_999_999L))
        assertTrue(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, true, 3_000_000_000L))
        assertTrue(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, false, 8_000_000_000L))
        assertTrue(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, false, 8_000_000_000L))
        assertTrue(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, false, 8_000_000_000L))
        assertFalse(trimReleasesModel(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, false, 8_000_000_000L))
    }

    @Test fun predictedCutsAreExactlyTheCutsPauseSegmenterLaterMakes() {
        for ((speechMs, expectedCutMs) in listOf(5_200 to 5_530, 18_500 to 18_740)) {
            val pcm = Utterance().say(speechMs, 900).say(1_000, 0).pcm()
            val segmenter = PauseSegmenter()
            var predicted = -1
            var actual = -1
            for (at in pcm.indices step 640) {
                val cut = segmenter.push(pcm, at, minOf(at + 640, pcm.size))
                if (predicted < 0) predicted = segmenter.predictedCut()
                if (cut >= 0) { actual = cut; break }
            }
            assertEquals(expectedCutMs * 16, actual)
            assertEquals("speech $speechMs", actual, predicted)
        }
    }

    @Test fun speculationIdentityNeedsEveryBitOfTheInput() {
        val audio = ShortArray(1_000) { it.toShort() }
        val same = audio.copyOf()
        val changed = audio.copyOf().also { it[999] = 7 }
        val spec = Speculation(SpeculationKind.Whole, audio, audio.size, options, "mox", 42, 800)
        spec.state = SpeculationState.Running
        spec.finish(Heard("text"), null)
        assertTrue(spec.matches(same, same.size, options, "mox"))
        assertFalse(spec.matches(changed, changed.size, options, "mox"))
        assertFalse(spec.matches(same, same.size - 1, options, "mox"))
        assertFalse(spec.matches(same, same.size, options.copy(clean = true), "mox"))
        assertFalse(spec.matches(same, same.size, options, "other"))
        assertNotNull(spec.predecoded())
        assertNull(spec.predecoded())
    }

    @Test fun customTimingControlLineIsDurationsOnly() {
        val times = SpeechModel.customEngineTimings("text\n0\t10\tword\n\u001ftime\t1200\t3400\t5600")
        assertArrayEquals(longArrayOf(1200, 3400, 5600, 0, 0, 0, 0), times)
        assertNull(SpeechModel.customEngineTimings("text\n0\t10\tword"))
    }
}
