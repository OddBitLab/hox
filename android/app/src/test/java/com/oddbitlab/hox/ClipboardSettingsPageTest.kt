package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.oddbitlab.hox.keyboard.ClipboardKeep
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

    @Test fun sectionsCountsAndPermissionStatusAreShown() {
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, keep = ClipboardKeep.OneHour, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = true, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.None, clearing = false,
                    onHistoryChange = {}, onKeepChange = {}, onOfferCopiedChange = {}, onOfferScreenshotChange = {},
                    onInPasswordsChange = {},
                    onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {},
                )
                }
            }
        }
        compose.onNodeWithTag("clipboard-settings-history").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("clipboard-settings-suggestions").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("History").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Keep copied items").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1 hour").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("4 items").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gallery access").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Not granted").performScrollTo().assertIsDisplayed()
    }

    @Test fun rowsCallTheirExistingPreferenceAndActionCallbacks() {
        val calls = mutableListOf<String>()
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, keep = ClipboardKeep.OneHour, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = true, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.None, clearing = false,
                    onHistoryChange = { calls += "history:$it" }, onKeepChange = { calls += "keep:$it" },
                    onOfferCopiedChange = { calls += "copied:$it" },
                    onOfferScreenshotChange = { calls += "shot:$it" },
                    onInPasswordsChange = { calls += "passwords:$it" },
                    onClearAsk = { calls += "clear" }, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = { calls += "grant" },
                )
                }
            }
        }
        compose.onNodeWithText("Clear history").performScrollTo().performClick()
        compose.onNodeWithText("Grant").performScrollTo().performClick()
        compose.onNodeWithText("Show clipboard in password fields").performScrollTo().performClick()
        assertEquals(listOf("clear", "grant", "passwords:true"), calls)
    }

    @Test fun inlineClearConfirmationExplainsPinnedItemsStay() {
        compose.setContent {
            HexTheme {
                ClipboardSettingsPage(
                    historyOn = true, keep = ClipboardKeep.OneHour, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = false, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.Full, clearing = true,
                    onHistoryChange = {}, onKeepChange = {}, onOfferCopiedChange = {}, onOfferScreenshotChange = {},
                    onInPasswordsChange = {},
                    onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {},
                )
            }
        }
        compose.onNodeWithText("Remove 3 items? Pinned items stay.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Clear").assertIsDisplayed()
    }

    private fun history(items: Int, calls: MutableList<String>) = compose.setContent {
        HexTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, keep = ClipboardKeep.OneHour, itemCount = items, unpinnedCount = 0,
                    offerCopied = false, offerScreenshot = false, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.Full, clearing = false,
                    onHistoryChange = { calls += "history:$it" }, onKeepChange = {}, onOfferCopiedChange = {},
                    onOfferScreenshotChange = {}, onInPasswordsChange = {}, onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {},
                )
            }
        }
    }

    @Test fun turningHistoryOffWithSavedItemsAsksFirst() {
        val calls = mutableListOf<String>()
        history(items = 2, calls)
        val question = "Turn off and delete all saved items? Pinned items go too."
        compose.onNodeWithText("Clipboard history").performClick()
        compose.onNodeWithText(question).assertIsDisplayed()
        compose.onNodeWithText("Clipboard history").assertIsOn()
        compose.onNodeWithText("Cancel").performClick()
        compose.onAllNodesWithText(question).assertCountEquals(0)
        compose.onNodeWithText("Clipboard history").assertIsOn()
        assertEquals(emptyList<String>(), calls)

        compose.onNodeWithText("Clipboard history").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("history:false"), calls)
    }

    @Test fun turningHistoryOffWithNothingSavedDoesNotAsk() {
        val calls = mutableListOf<String>()
        history(items = 0, calls)
        compose.onNodeWithText("Clipboard history").performClick()
        assertEquals(listOf("history:false"), calls)
    }

    private fun suggestions(historyOn: Boolean, calls: MutableList<String>) {
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = historyOn, keep = ClipboardKeep.OneHour, itemCount = 0, unpinnedCount = 0,
                    offerCopied = true, offerScreenshot = false, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.Full, clearing = false,
                    onHistoryChange = {}, onKeepChange = {}, onOfferCopiedChange = { calls += "copied:$it" },
                    onOfferScreenshotChange = {}, onInPasswordsChange = {}, onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {},
                )
                }
            }
        }
    }

    @Test fun theCopyOfferIsLockedAndSaysWhyWhileHistoryIsOff() {
        val calls = mutableListOf<String>()
        suggestions(historyOn = false, calls)
        compose.onNodeWithText("Offer what I just copied").performScrollTo().assertIsOff().assertIsNotEnabled()
            .performClick()
        // The password-field switch reads the same history, so it is locked with the same words.
        compose.onNodeWithText("Show clipboard in password fields").performScrollTo().assertIsOff().assertIsNotEnabled()
        compose.onAllNodesWithText("Needs clipboard history").assertCountEquals(2)
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun theCopyOfferWorksWhileHistoryIsOn() {
        val calls = mutableListOf<String>()
        suggestions(historyOn = true, calls)
        compose.onNodeWithText("Offer what I just copied").performScrollTo().assertIsOn().assertIsEnabled()
            .performClick()
        compose.onNodeWithText("Shows a fresh copy once in the strip").assertIsDisplayed()
        assertEquals(listOf("copied:false"), calls)
    }

    @Test fun theKeepRowOpensTheSameChoiceDialogWithSevenChoicesAndCallsBack() {
        val calls = mutableListOf<ClipboardKeep>()
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                ClipboardSettingsPage(
                    historyOn = true, keep = ClipboardKeep.OneHour, itemCount = 4, unpinnedCount = 3,
                    offerCopied = false, offerScreenshot = true, inPasswords = false,
                    screenshotAccess = ScreenshotRules.Access.None, clearing = false,
                    onHistoryChange = {}, onKeepChange = { calls += it },
                    onOfferCopiedChange = {}, onOfferScreenshotChange = {},
                    onInPasswordsChange = {},
                    onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                    onGrantPhotos = {},
                )
                }
            }
        }
        // The row shows the current choice's label and opens the dialog.
        compose.onNodeWithText("Keep copied items").performScrollTo().performClick()
        compose.waitForIdle()
        // The same ChoiceDialog Vibration strength uses: all seven choices, the row's value still behind it.
        compose.onAllNodesWithText("10 minutes").assertCountEquals(1)
        compose.onAllNodesWithText("1 hour").assertCountEquals(2)
        compose.onAllNodesWithText("6 hours").assertCountEquals(1)
        compose.onAllNodesWithText("1 day").assertCountEquals(1)
        compose.onAllNodesWithText("1 week").assertCountEquals(1)
        compose.onAllNodesWithText("30 days").assertCountEquals(1)
        compose.onAllNodesWithText("Until I delete them").assertCountEquals(1)
        compose.onNodeWithText("6 hours").performClick()
        compose.waitForIdle()
        assertEquals(listOf(ClipboardKeep.SixHours), calls)
    }
}
