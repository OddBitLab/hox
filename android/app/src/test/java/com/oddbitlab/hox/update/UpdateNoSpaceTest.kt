package com.oddbitlab.hox.update

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.updates.UpdatesShared
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** An update that failed for lack of room says so; any other failure keeps its own line. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class UpdateNoSpaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val noSpace = "Not enough storage for the update."
    private val failed = "The update could not be downloaded."

    @Before fun setUp() = UpdateCenter.resetForTest()
    @After fun tearDown() = UpdateCenter.resetForTest()

    // The address is on no approved host, so nothing is ever contacted.
    private fun download(size: Long) {
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot(appUpdate = PlatformUpdate("android", "9.9.9", 999_999,
            "https://example.com/hox.apk", size, "a".repeat(64), "1", LocalizedChanges(emptyMap(), emptyMap()))))
        UpdateCenter.downloadAppUpdate(context)
        val until = System.currentTimeMillis() + 5_000
        while (UpdateCenter.state.transfer is UpdateCenter.AppTransfer.Downloading && System.currentTimeMillis() < until) {
            Thread.sleep(20)
        }
    }

    private fun card() = compose.setContent { HexTheme { UpdatesShared.HomeCard() } }

    @Test fun anUpdateLargerThanTheFreeSpaceSaysSo() {
        download(Long.MAX_VALUE / 2)
        assertEquals(UpdateCenter.AppTransfer.NoSpace, UpdateCenter.state.transfer)
        card()
        compose.onNodeWithText(noSpace).assertIsDisplayed()
        compose.onNodeWithText(failed).assertDoesNotExist()
    }

    @Test fun anotherFailureKeepsItsLine() {
        download(1_000)
        assertEquals(UpdateCenter.AppTransfer.Failed, UpdateCenter.state.transfer)
        card()
        compose.onNodeWithText(failed).assertIsDisplayed()
        compose.onNodeWithText(noSpace).assertDoesNotExist()
    }
}
