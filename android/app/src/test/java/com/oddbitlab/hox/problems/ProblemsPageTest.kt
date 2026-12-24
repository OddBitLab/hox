package com.oddbitlab.hox.problems

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.HexTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real Compose page rendered by Robolectric's native graphics. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ProblemsPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    @Before fun reset() = HexProblems.clearForTest(context)
    @After fun clean() = HexProblems.clearForTest(context)

    @Test fun theProblemsPageRendersEntriesNewestFirstWithActions() {
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "copy_skipped reason=sensitive length=42", at = 1_000)
        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_decode_failed", at = 2_000)
        compose.setContent { HexTheme { ProblemsPage() } }
        compose.waitForIdle()

        compose.onNodeWithTag("problems-summary").assertIsDisplayed()
        compose.onNodeWithTag("problems-entries").assertIsDisplayed()
        compose.onNodeWithText("dictation_decode_failed").assertIsDisplayed()
        compose.onNodeWithText("copy_skipped reason=sensitive length=42").assertIsDisplayed()
        compose.onNodeWithText("Share report").assertIsDisplayed()
        compose.onNodeWithText("Copy report").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
    }

    @Test fun thePageCanOpenAlreadyFilteredToClipboard() {
        HexProblems.record(context, ProblemArea.Clipboard, ProblemLevel.Warn, "copy_skipped reason=sensitive length=42", at = 1_000)
        HexProblems.record(context, ProblemArea.Dictation, ProblemLevel.Error, "dictation_decode_failed", at = 2_000)
        compose.setContent { HexTheme { ProblemsPage(initialArea = ProblemArea.Clipboard) } }
        compose.waitForIdle()

        compose.onNodeWithTag("problem-filter-clipboard").assertIsDisplayed().assertIsSelected()
            .assertHeightIsEqualTo(36.dp).assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithTag("problem-filter-all").assertIsNotSelected()
        compose.onNodeWithText("copy_skipped reason=sensitive length=42").assertIsDisplayed()
        compose.onAllNodesWithText("dictation_decode_failed").assertCountEquals(0)
    }
}
