package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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

/** "Offer a new screenshot" cannot work without the photo permission, so the switch must not read as a working
 * On while access is missing: it shows off and cannot be flipped until Grant gives access. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class ClipboardScreenshotToggleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun page(access: ScreenshotRules.Access, offerScreenshot: Boolean, changes: MutableList<Boolean>) {
        compose.setContent {
            HexTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ClipboardSettingsPage(
                        historyOn = true, keep = ClipboardKeep.OneHour, itemCount = 0, unpinnedCount = 0,
                        offerCopied = true, offerScreenshot = offerScreenshot, inPasswords = false,
                        screenshotAccess = access, clearing = false,
                        onHistoryChange = {}, onKeepChange = {}, onOfferCopiedChange = {},
                        onOfferScreenshotChange = { changes += it }, onInPasswordsChange = {},
                        onClearAsk = {}, onClearCancel = {}, onClearConfirm = {},
                        onGrantPhotos = {},
                    )
                }
            }
        }
    }

    @Test fun theSwitchCannotBeFlippedWhileAccessIsMissing() {
        val changes = mutableListOf<Boolean>()
        page(ScreenshotRules.Access.None, offerScreenshot = true, changes)
        compose.onNodeWithText("Offer a new screenshot").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals("a switch with no photo permission must not flip", emptyList<Boolean>(), changes)
    }

    @Test fun theSwitchFlipsOnceAccessExists() {
        val changes = mutableListOf<Boolean>()
        page(ScreenshotRules.Access.Full, offerScreenshot = true, changes)
        compose.onNodeWithText("Offer a new screenshot").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(false), changes)
    }

    @Test fun partialAccessAlsoEnablesTheSwitch() {
        val changes = mutableListOf<Boolean>()
        page(ScreenshotRules.Access.Partial, offerScreenshot = false, changes)
        compose.onNodeWithText("Offer a new screenshot").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(true), changes)
    }
}
