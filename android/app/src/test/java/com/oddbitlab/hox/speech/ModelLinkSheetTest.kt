package com.oddbitlab.hox.speech

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.files.ModelOpenSheet
import com.oddbitlab.hox.files.ModelPageProblem
import com.oddbitlab.hox.files.ModelPageState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The paste-a-link page answers a refused download with the existing busy message. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class ModelLinkSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun aRefusedDownloadShowsAnotherModelIsCopying() {
        compose.setContent {
            HexTheme {
                ModelLinkSheet("", ModelLinkUiState.Busy,
                    changeText = {}, paste = {}, download = {}, useMobileData = {}, cancel = {}, openInDrive = {})
            }
        }
        compose.onNodeWithText("Another model is copying").assertIsDisplayed()
        compose.onNodeWithText("Wait for that copy or cancel it, then try this file again.").assertIsDisplayed()
    }

    @Test fun noSpaceWithoutASizeSaysStorageIsShortNotZeroMegabytes() {
        var needed by mutableStateOf<Long?>(null)
        compose.setContent {
            HexTheme {
                ModelLinkSheet("", ModelLinkUiState.Failed(ModelJobProblem.Space, needed),
                    changeText = {}, paste = {}, download = {}, useMobileData = {}, cancel = {}, openInDrive = {})
            }
        }
        compose.onNodeWithText("Not enough storage. Free some space and try again.").assertIsDisplayed()
        compose.onNodeWithText("0 MB", substring = true).assertDoesNotExist()
        compose.runOnIdle { needed = 349_000_000L }
        compose.onNodeWithText("This model needs 349 MB free.").assertIsDisplayed()
    }

    @Test fun theOpenedFilePageDoesTheSame() {
        var needed by mutableStateOf<Long?>(null)
        compose.setContent {
            HexTheme {
                ModelOpenSheet(ModelPageState.Problem(ModelPageProblem.Space, needed), addAndUse = {}, useExisting = {},
                    cancelCopy = {}, tryAgain = {}, close = {}, openSettings = {})
            }
        }
        compose.onNodeWithText("Not enough storage. Free some space and try again.").assertIsDisplayed()
        compose.onNodeWithText("0 MB", substring = true).assertDoesNotExist()
        compose.runOnIdle { needed = 349_000_000L }
        compose.onNodeWithText("This model needs 349 MB free.").assertIsDisplayed()
    }
}
