package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which models SpeechModel.prepare opens before a dictation: the faster or imported one only when the dictation runs
 * on it, so today's dictations never pay for a load that is freed straight away. */
class PrepareModelsTest {
    private class Calls {
        var openedFaster = 0
        var loadedStandard = 0
        fun prepare(engine: Engine, faster: EnglishResult.Unavailable? = null) =
            prepareModels(engine, { openedFaster++; faster }, { loadedStandard++ })
    }

    @Test fun aStandardDictationGoesStraightToTodaysModel() {
        val calls = Calls()
        calls.prepare(Engine.Standard)
        assertEquals(0, calls.openedFaster)
        assertEquals(1, calls.loadedStandard)
    }

    @Test fun anEnglishDictationOpensTheFasterModelAndKeepsTodaysModelUnloaded() {
        val calls = Calls()
        calls.prepare(Engine.English)
        assertEquals(1, calls.openedFaster)
        assertEquals(0, calls.loadedStandard)
    }

    @Test fun anEnglishDictationLoadsTodaysModelOnlyWhenTheFasterOneCannotRun() {
        for (why in Unready.entries) {
            val calls = Calls()
            calls.prepare(Engine.English, EnglishResult.Unavailable(why))
            assertEquals(1, calls.openedFaster)
            assertEquals(1, calls.loadedStandard)
        }
    }
}
