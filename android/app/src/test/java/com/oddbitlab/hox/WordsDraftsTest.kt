package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.words.WordReplacementsPage
import com.oddbitlab.hox.words.WordsStore
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** My words › Replacements: a half-typed heard → write pair survives a recreation (rotation, process
 * reclaim) instead of coming back empty with no warning. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class WordsDraftsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun setPage(activity: ComponentActivity) {
        activity.setContent {
            HexTheme {
                WordReplacementsPage(SpeechPreferences(activity), WordsStore(activity), 0)
            }
        }
    }

    @Test fun theHalfTypedPairSurvivesARecreation() {
        setPage(compose.activity)
        compose.onAllNodesWithText("Words Hox hears").assertCountEquals(1)
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("teh")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("the")
        compose.waitForIdle()

        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { activity -> setPage(activity) }
        compose.waitForIdle()

        compose.onNodeWithText("teh").assertExists()
        compose.onNodeWithText("the").assertExists()
    }

    @Test fun anEmptyDraftStaysEmpty() {
        setPage(compose.activity)
        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.onActivity { activity -> setPage(activity) }
        compose.waitForIdle()
        assertEquals(2, compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size)
    }
}
