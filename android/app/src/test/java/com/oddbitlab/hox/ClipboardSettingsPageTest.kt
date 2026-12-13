package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.keyboard.ScreenshotRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Semantic coverage for the dedicated Compose Clipboard settings page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ClipboardSettingsPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun sectionsCountsPrivacyAndPermissionStatusAreShown() {
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = true,
                    screenshotAccess = ScreenshotRules.Access.None, clearing = false,
                    onHistoryChange = {}, onOfferCopiedChange = {}, onOfferScreenshotChange = {},
                    onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {}, onOpenDiagnostics = {},
                )
                }
            }
        }
        compose.onNodeWithTag("clipboard-settings-history").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("clipboard-settings-suggestions").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("History").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("How long items are kept").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("4 items").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gallery access").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Not granted").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Show clipboard in password fields").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Password fields and apps that mark clips sensitive are never saved.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Open Problems & diagnostics filtered to Clipboard").performScrollTo().assertIsDisplayed()
    }

    @Test fun rowsCallTheirExistingPreferenceAndActionCallbacks() {
        val calls = mutableListOf<String>()
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = true,
                    screenshotAccess = ScreenshotRules.Access.None, clearing = false,
                    onHistoryChange = { calls += "history:$it" }, onOfferCopiedChange = { calls += "copied:$it" },
                    onOfferScreenshotChange = { calls += "shot:$it" },
                    onClearAsk = { calls += "clear" }, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = { calls += "grant" }, onOpenDiagnostics = { calls += "diagnostics" },
                    clipboardInPasswords = false,
                    onClipboardInPasswordsChange = { calls += "passwords:$it" },
                )
                }
            }
        }
        compose.onNodeWithText("Clear history").performScrollTo().performClick()
        compose.onNodeWithText("Grant").performScrollTo().performClick()
        compose.onNodeWithText("Show clipboard in password fields").performScrollTo().performClick()
        compose.onNodeWithText("Clipboard diagnostics").performScrollTo().performClick()
        assertEquals(listOf("clear", "grant", "passwords:true", "diagnostics"), calls)
    }

    @Test fun inlineClearConfirmationExplainsPinnedItemsStay() {
        compose.setContent {
            HexTheme {
                ClipboardSettingsPage(
                    historyOn = true, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = false,
                    screenshotAccess = ScreenshotRules.Access.Full, clearing = true,
                    onHistoryChange = {}, onOfferCopiedChange = {}, onOfferScreenshotChange = {},
                    onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {}, onOpenDiagnostics = {},
                )
            }
        }
        compose.onNodeWithText("Remove 3 items? Pinned items stay.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
    }
}
