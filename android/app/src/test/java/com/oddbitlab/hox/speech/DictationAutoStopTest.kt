package com.oddbitlab.hox.speech

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DictationAutoStopTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences get() = SpeechPreferences(context)

    @After fun reset() { preferences.autoStop = DictationAutoStop.Off }

    @Test fun autoStopIsFixedAtOffWhateverIsStored() {
        assertEquals(DictationAutoStop.Off, preferences.autoStop)
        for (choice in DictationAutoStop.entries) {
            preferences.autoStop = choice // stored, but the getter no longer reads it
            assertEquals(DictationAutoStop.Off, SpeechPreferences(context).autoStop)
        }
    }

    @Test fun unknownSavedValuesMeanOffAndLimitsAreInSeconds() {
        context.getSharedPreferences("speech", 0).edit().putInt("autoStopMinutes", 7).commit()
        assertEquals(DictationAutoStop.Off, preferences.autoStop)
        assertEquals(600, captureLimitSeconds(DictationAutoStop.Off))
        assertEquals(60, captureLimitSeconds(DictationAutoStop.One))
        assertEquals(120, captureLimitSeconds(DictationAutoStop.Two))
        assertEquals(300, captureLimitSeconds(DictationAutoStop.Five))
        assertEquals(600, captureLimitSeconds(DictationAutoStop.Ten))
    }
}
