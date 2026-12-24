package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.oddbitlab.hox.speech.ModelImportJob
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Setup at very large text: the keyboard step's text keeps the card's width, and no step title is cut off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xhdpi")
class SetupLargeTextTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun step(step: SetupStep) = compose.setContent {
        HexTheme {
            SetupFlowScreen(step = step, snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true),
                transfer = ModelImportJob.State.Idle, partialMoxBytes = 0L, onBack = {}, accept = {}, microphone = {},
                openMicSettings = {}, enableKeyboard = {}, chooseKeyboard = {},
                downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {})
        }
    }

    private fun text(id: Int) = compose.activity.getString(id)
    // Unclipped: at large text a row can reach below the fold.
    private fun whole(node: SemanticsNode) = Rect(node.positionInRoot, node.size.toSize())
    private fun bounds(text: String) = whole(compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode())
    private fun card() = whole(compose.onNodeWithTag("setup-checklist-item-1", useUnmergedTree = true)
        .fetchSemanticsNode())

    @Test @Config(qualifiers = "fr-rFR-w360dp-h800dp-xhdpi", fontScale = 2f)
    fun atLargeTextTheButtonGoesUnderTheText() {
        step(SetupStep.Keyboard)
        val detail = bounds(text(R.string.setup_keyboard_step1_detail))
        val button = bounds(text(R.string.setup_keyboard_step1_button))
        assertTrue("$detail in ${card()}", detail.width > card().width / 2)
        assertTrue("$button under $detail", button.top >= detail.bottom)
    }

    @Test fun atNormalTextTheButtonStaysBesideTheText() {
        step(SetupStep.Keyboard)
        val detail = bounds(text(R.string.setup_keyboard_step1_detail))
        val button = bounds(text(R.string.setup_keyboard_step1_button))
        assertTrue("$button beside $detail", button.left >= detail.right)
    }

    @Test @Config(qualifiers = "es-rES-w360dp-h800dp-xhdpi", fontScale = 2f)
    fun theKeyboardStepsTitleIsWhole() {
        step(SetupStep.Keyboard)
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text(R.string.setup_keyboard_title), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val title = results.single()
        assertFalse(title.hasVisualOverflow)
        assertFalse((0 until title.lineCount).any { title.isLineEllipsized(it) })
    }
}
