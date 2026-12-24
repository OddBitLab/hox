package com.oddbitlab.hox.problems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProblemReportSpaceTest {
    @Test fun theReportSaysHowMuchStorageIsFreeAndNoPaths() {
        val context = RuntimeEnvironment.getApplication()
        val line = ProblemReport.summary(context).single { it.startsWith("freeMb=") }
        assertTrue(line, Regex("freeMb=[0-9]+").matches(line))
        assertEquals(1, ProblemReport.build(context, emptyList()).lines().count { it.startsWith("freeMb=") })
    }
}
