package com.oddbitlab.hox.problems

import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Hox feedback must be a local share action; no code that posts a report anywhere exists. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HoxFeedbackTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() = HexProblems.clearForTest(context)
    @After fun clean() = HexProblems.clearForTest(context)

    @Test fun feedbackOpensTheProblemReportShareSheet() {
        HexProblems.record(context, ProblemArea.Keyboard, ProblemLevel.Error, "keyboard_failed")
        val opened = HoxFeedback.open(context)
        assertTrue(opened)
        assertFalse(HoxFeedback.POSTS_UPSTREAM)
        assertTrue(File(context.cacheDir, "problem-reports/hox-problems.txt").readText().contains("keyboard_failed"))
    }
}
