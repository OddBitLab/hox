package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.words.WordReplacementsPage
import com.oddbitlab.hox.words.WordsStore
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** My words › Replacements: the keyboard's Next goes from what Hox hears to what it writes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ReplacementsKeyboardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun nextMovesToTheSecondFieldWhichKeepsItsEnterKey() {
        val activity = compose.activity
        activity.setContent { HexTheme { WordReplacementsPage(SpeechPreferences(activity), WordsStore(activity), 0) } }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("hocks")
        fields[0].performImeAction()
        compose.waitForIdle()
        fields[1].assertIsFocused()
        fields[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Default))
    }
}
