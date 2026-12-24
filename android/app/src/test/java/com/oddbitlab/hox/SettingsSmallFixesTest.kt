package com.oddbitlab.hox

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.VocabularySpelling
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.update.UpdateCenter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Small things settings and setup say or let you touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SettingsSmallFixesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val leftOut = "Some entries are not kept: 2 to 64 characters each, 100 at most."

    @After fun clean() {
        UpdateCenter.resetForTest()
        compose.activity.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun open(page: String) {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Available, download = {}, phase = SpeechPhase.Idle, transcript = "",
                    notice = null, dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = page,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun anEntryIsLeftOutWhenTooShortTooLongOrOverTheLimit() {
        val hundred = List(100) { "term$it" }
        assertFalse(VocabularySpelling.leavesOut(listOf("")))
        assertFalse(VocabularySpelling.leavesOut(hundred + ""))
        assertFalse("a repeated entry is kept once", VocabularySpelling.leavesOut(hundred + "Term1"))
        assertFalse("still being typed", VocabularySpelling.leavesOut(listOf("Hox", "a")))
        assertTrue(VocabularySpelling.leavesOut(listOf("a", "Hox")))
        assertTrue(VocabularySpelling.leavesOut(listOf("a", "")))
        assertTrue(VocabularySpelling.leavesOut(listOf("x".repeat(65))))
        assertFalse(VocabularySpelling.leavesOut(listOf("x".repeat(64))))
        assertTrue(VocabularySpelling.leavesOut(hundred + "one more"))
    }

    @Test fun namesAndTermsSaysWhenAnEntryIsNotKept() {
        open("NamesAndTerms")
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("Hox\nb")
        compose.onAllNodesWithText(leftOut).assertCountEquals(0)
        field.performTextReplacement("Hox\nb\n")
        compose.onNodeWithText(leftOut).assertIsDisplayed()
        field.performTextReplacement("Hox\nbe\n")
        compose.onAllNodesWithText(leftOut).assertCountEquals(0)
    }

    @Test fun aboutSaysUpToDateOnlyAfterACheckThatWorked() {
        open("AboutHelp")
        compose.onNodeWithText("Updates").assertExists()
        compose.onAllNodesWithText("Up to date").assertCountEquals(0)
        compose.activity.getSharedPreferences("hoxUpdates", Context.MODE_PRIVATE).edit()
            .putLong("currentVersionCode", BuildConfig.VERSION_CODE.toLong()).commit()
        open("Home")
        open("AboutHelp")
        compose.onAllNodesWithText("Up to date").assertCountEquals(1)
    }

    @Test fun aLockedSwitchRowHasAQuietTitle() {
        compose.activity.setContent {
            HexTheme { Column { Toggle("Locked", null, false, enabled = false) {}; Toggle("Free", null, false) {} } }
        }
        fun colour(text: String): Int {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            return results.single().layoutInput.style.color.toArgb()
        }
        assertEquals(compose.activity.getColor(R.color.quiet), colour("Locked"))
        assertEquals(compose.activity.getColor(R.color.ink), colour("Free"))
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-xhdpi", fontScale = 2f)
    fun aPickOneWindowTallerThanTheScreenScrollsToItsLastRow() {
        var picked = ""
        compose.activity.setContent {
            HexTheme { ChoiceDialog("Strength", List(8) { "Choice $it" }, "Choice 0", { it }, { picked = it }, {}) }
        }
        compose.onNodeWithText("Choice 7").performScrollTo().assertIsDisplayed().performClick()
        assertEquals("Choice 7", picked)
    }

    @Test fun aStoppedMoxDownloadSaysSoOnceAndTheButtonsHaveA48DpTouchArea() {
        compose.activity.setContent {
            HexTheme {
                Column {
                    HoxTextButton("Quiet button", {}, androidx.compose.ui.Modifier)
                    SetupFlowScreen(
                        step = SetupStep.Mox,
                        snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                        transfer = ModelImportJob.State.Idle, partialMoxBytes = 106_573_465L,
                        onBack = {}, accept = {}, microphone = {}, openMicSettings = {}, enableKeyboard = {},
                        chooseKeyboard = {}, downloadMox = {}, mobileData = {},
                        cancelMox = {}, done = {}, skip = {},
                    )
                }
            }
        }
        compose.onAllNodesWithText("Stopped at 42%", substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("Paused at", substring = true).assertCountEquals(0)
        compose.onNodeWithTag("setup-back").assertWidthIsEqualTo(44.dp).assertHeightIsEqualTo(44.dp)
            .assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        compose.onNodeWithText("Quiet button").assertTouchHeightIsEqualTo(48.dp)
    }
}
