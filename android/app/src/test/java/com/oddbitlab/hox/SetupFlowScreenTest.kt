package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class SetupFlowScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun stepOneFillsExactlyOneSegmentEvenWhenLaterStepsAreComplete() {
        val snapshot = SetupSnapshot(
            disclaimerAccepted = false,
            microphone = true,
            keyboardEnabled = true,
            keyboardChosen = true,
            moxInstalled = true,
        )
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Welcome,
                    snapshot = snapshot,
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = null,
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onNodeWithTag("setup-segment-filled-0").assertExists()
        for (i in 1 until SetupStep.COUNT) {
            compose.onAllNodesWithTag("setup-segment-filled-$i").assertCountEquals(0)
            compose.onNodeWithTag("setup-segment-empty-$i").assertExists()
        }
        compose.onAllNodesWithTag("setup-back").assertCountEquals(0)
        compose.onNodeWithText("I understand, continue").assertIsDisplayed()
    }

    @Test fun tryStepHidesSuccessMessageUntilRealTextArrives() {
        assertEquals(R.drawable.hex_mark, setupTryMicIcon)
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.Try,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onAllNodesWithText("It worked. You can use Hox in any app.").assertCountEquals(0)
        compose.onNodeWithTag("setup-try-field").performTextInput("Hello Hox")
        compose.waitForIdle()
        compose.onNodeWithText("It worked. You can use Hox in any app.").assertIsDisplayed()
    }

    @Test fun keyboardLayoutDefaultsToAutomaticAndSkipKeepsAutomatic() {
        val typing = TypingPreferences(compose.activity)
        typing.layout = null
        var skippedStep: SetupStep? = null
        var doneStep: SetupStep? = null
        compose.setContent {
            var revision by remember { mutableIntStateOf(0) }
            val selected = remember(revision) { setupSelectedLayout(typing.layout, typing.arabicLayout) }
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.KeyboardLayout,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                    selectedLayout = selected,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {},
                    chooseLayout = { typing.layout = it; revision++ },
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {},
                    done = { doneStep = it }, skip = { skippedStep = it },
                )
            }
        }
        compose.onNodeWithTag("setup-layout-auto").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Automatic").assertIsDisplayed()
        compose.onNodeWithText("Matches your language").assertIsDisplayed()
        compose.onNodeWithTag("setup-layout-en").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithTag("setup-layout-fr").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithTag("setup-layout-de").assertIsDisplayed().assertIsNotSelected()
        compose.onNodeWithTag("setup-layout-toggle-more").assertIsDisplayed()

        // Expanding more layouts makes the list scrollable and shows the bottom fade hint.
        compose.onNodeWithTag("setup-layout-toggle-more").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("setup-scroll-fade").assertExists()

        compose.onNodeWithTag("setup-primary").performClick()
        assertEquals(SetupStep.KeyboardLayout, doneStep)
        assertNull(typing.layout)

        compose.onNodeWithTag("setup-secondary").performClick()
        assertEquals(SetupStep.KeyboardLayout, skippedStep)
        assertNull(typing.layout)
    }

    @Test fun keyboardLayoutPickingACardStoresItAndAutomaticClearsIt() {
        val typing = TypingPreferences(compose.activity)
        typing.layout = null
        var backTapped = false
        compose.setContent {
            var revision by remember { mutableIntStateOf(0) }
            val selected = remember(revision) { setupSelectedLayout(typing.layout, typing.arabicLayout) }
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.KeyboardLayout,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, microphone = true, keyboardEnabled = true, keyboardChosen = true),
                    selectedLayout = selected,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = { backTapped = true },
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {},
                    chooseLayout = { typing.layout = it; revision++ },
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onAllNodesWithText("Done").assertCountEquals(0)
        compose.onNodeWithTag("setup-layout-fr").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(Spoken.French, typing.layout)
        compose.onNodeWithTag("setup-layout-fr").assertIsSelected()
        compose.onNodeWithTag("setup-layout-auto").assertIsNotSelected()

        compose.onNodeWithTag("setup-layout-auto").performScrollTo().performClick()
        compose.waitForIdle()
        assertNull(typing.layout)
        compose.onNodeWithTag("setup-layout-auto").assertIsSelected()

        compose.onNodeWithTag("setup-back").performClick()
        assertTrue(backTapped)
    }

    @Test fun photosAndClipboardStepShowsDeniedHint() {
        var photosRequested = false
        compose.setContent {
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.PhotosClipboard,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, photosAccess = ScreenshotRules.Access.None),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = true,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = { photosRequested = true },
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
        compose.onNodeWithText("No problem. You can turn this on later in Settings.").assertIsDisplayed()
        compose.onNodeWithTag("setup-allow-photos").performScrollTo().performClick()
        assertTrue(photosRequested)
    }

    @Test fun photosClipboardStepTurnsOnTheClipboardInPasswordFields() {
        val typing = TypingPreferences(compose.activity)
        assertFalse(typing.clipboardInPasswords)
        showPhotosClipboard(typing, historyOn = true)
        val card = compose.onNodeWithTag("setup-clipboard-in-passwords")
        card.performScrollTo().assertIsDisplayed().assertIsOff()
        compose.onNodeWithText("Show clipboard in password fields").assertIsDisplayed()
        card.performClick()
        card.assertIsOn()
        assertTrue(typing.clipboardInPasswords)
        card.performClick()
        card.assertIsOff()
        assertFalse(typing.clipboardInPasswords)
    }

    @Test fun clipboardInPasswordFieldsIsLockedWithoutHistory() {
        val typing = TypingPreferences(compose.activity)
        typing.clipboardInPasswords = true
        showPhotosClipboard(typing, historyOn = false)
        compose.onNodeWithTag("setup-clipboard-in-passwords").performScrollTo().assertIsOff().assertIsNotEnabled()
        assertTrue(typing.clipboardInPasswords)
    }

    private fun showPhotosClipboard(typing: TypingPreferences, historyOn: Boolean) {
        compose.setContent {
            var on by remember { mutableStateOf(typing.clipboardInPasswords) }
            HexTheme {
                SetupFlowScreen(
                    step = SetupStep.PhotosClipboard,
                    snapshot = SetupSnapshot(disclaimerAccepted = true, photosAccess = ScreenshotRules.Access.None),
                    selectedLayout = null,
                    arabicLayout = false,
                    photosDenied = false,
                    transfer = ModelImportJob.State.Idle,
                    partialMoxBytes = 0L,
                    clipboardInPasswords = on,
                    clipboardHistoryOn = historyOn,
                    onClipboardInPasswords = { typing.clipboardInPasswords = it; on = it },
                    onBack = {},
                    accept = {}, microphone = {}, openMicSettings = {},
                    enableKeyboard = {}, chooseKeyboard = {}, chooseLayout = {},
                    requestPhotos = {},
                    downloadMox = {}, mobileData = {}, cancelMox = {}, done = {}, skip = {},
                )
            }
        }
    }
}
