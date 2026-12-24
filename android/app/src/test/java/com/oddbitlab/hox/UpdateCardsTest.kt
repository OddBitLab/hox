package com.oddbitlab.hox

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.update.UpdateCenter
import com.oddbitlab.hox.update.UpdateCenter.AppTransfer
import com.oddbitlab.hox.updates.UpdatesShared
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two update cards on Home, the What's new page they lead to, and the way back. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class UpdateCardsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val download = "Download update"
    private val install = "Install update"
    private val again = "Try again"
    private val website = "Get it from the website"
    private val failed = "The update could not be downloaded."
    private val noSpace = "Not enough storage for the update."
    private val seeAll = "See all changes"
    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val expandable = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
    private val collapsible = SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)

    @Before fun setUp() = UpdateCenter.resetForTest()
    @After fun tearDown() = UpdateCenter.resetForTest()

    private fun gone(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }

    private fun card(transfer: AppTransfer): Int {
        UpdateCenter.setStateForTest(UpdateFixtures.offer(transfer))
        compose.activity.setContent { HexTheme { UpdatesShared.HomeCard() } }
        compose.waitForIdle()
        compose.onNodeWithText("Hox 0.3.25 is available").assertExists().assert(heading)
        compose.onNodeWithText("Emoji search in your language").assertExists()
        compose.onNodeWithText("Build", substring = true).assertDoesNotExist()
        compose.onNodeWithText("New:", substring = true).assertDoesNotExist()
        return compose.onRoot().fetchSemanticsNode().children.first().size.height
    }

    private fun home(updated: Boolean = false, startPage: String? = null) {
        val activity = compose.activity
        val code = activity.packageManager.getPackageInfo(activity.packageName, 0).longVersionCode
        activity.getSharedPreferences("whatsNew", Context.MODE_PRIVATE).edit().clear().commit()
        WhatsNewStore(activity).noteCurrent(if (updated) code - 1 else code)
        activity.setContent {
            HexTheme {
                HexSettings(setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity), typing = TypingPreferences(activity),
                    model = ModelStore.State.Ready, download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {}, startPage = startPage)
            }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNodeWithText(text).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
    }

    @Test fun anOfferedUpdateHasItsSizeAndOneAction() {
        card(AppTransfer.Idle)
        compose.onNodeWithText("35 MB").assertExists()
        compose.onNodeWithText(download).assertHasClickAction()
        compose.onNodeWithText(seeAll).assertHasClickAction()
        gone(install, again, website, failed, noSpace)
    }

    @Test fun aRunningDownloadShowsItsProgressInTheButtonsPlace() {
        card(AppTransfer.Downloading(12_000_000, UpdateFixtures.SIZE))
        compose.onNodeWithTag("model-progress").assertExists()
        compose.onNodeWithText("12 of 35 MB").assertExists()
        gone(download, install, again, website, failed, noSpace)
    }

    @Test fun aFinishedDownloadOffersToInstall() {
        card(AppTransfer.Ready("hox.apk"))
        compose.onNodeWithText(install).assertHasClickAction()
        compose.onNodeWithText(website).assertHasClickAction()
        gone(download, again, failed, noSpace)
    }

    @Test fun aFailedDownloadSaysSoAndCanBeTriedAgain() {
        for ((transfer, line, other) in listOf(Triple(AppTransfer.Failed, failed, noSpace),
            Triple(AppTransfer.NoSpace, noSpace, failed))) {
            card(transfer)
            compose.onNodeWithText(line).assertExists()
            compose.onNodeWithText(again).assertHasClickAction()
            compose.onNodeWithText(website).assertHasClickAction()
            gone(download, install, other)
        }
    }

    @Test fun theCardKeepsItsHeightBetweenTheStates() {
        val heights = listOf(AppTransfer.Idle, AppTransfer.Downloading(12_000_000, UpdateFixtures.SIZE),
            AppTransfer.Ready("hox.apk"), AppTransfer.Failed, AppTransfer.NoSpace).map(::card)
        val density = compose.activity.resources.displayMetrics.density
        assertTrue("$heights", heights.max() - heights.min() <= 48 * density)
    }

    @Test fun removedThingsAreOnTheCardToo() {
        val changes = mapOf("New" to listOf("One.", "Two.", "Three.", "Four."), "Worse or removed" to listOf("Arabic is no longer offered. Sorry."))
        UpdateCenter.setStateForTest(UpdateFixtures.offer(update = UpdateFixtures.update(changes, changes)))
        compose.setContent { HexTheme { UpdatesShared.HomeCard() } }
        for (line in listOf("One", "Two", "Three", "Worse or removed", "Arabic is no longer offered")) compose.onNodeWithText(line).assertExists()
        gone("Four")
    }

    @Test fun seeAllChangesOpensTheComingVersionAndBackReturnsHome() {
        UpdateCenter.setStateForTest(UpdateFixtures.offer())
        home()
        tap(seeAll)
        compose.onNode(hasText("0.3.25") and heading).assertExists()
        compose.onNodeWithText("Update available").assertExists()
        compose.onNodeWithText("Large clipboard images open without a pause.").assertExists()
        back()
        compose.onNodeWithText("Hox 0.3.25 is available").assertExists()
        compose.onNodeWithText("About and help").assertExists()
    }

    @Test fun theCardAfterTheUpdateIsShortOpensTheListAndGoesAway() {
        home(updated = true)
        val entries = Changelog.load(compose.activity)
        val title = "Hox is updated to ${entries.first().version}"
        compose.onNodeWithText(title).assertExists().assert(heading)
        val top = compose.onNodeWithText(title).fetchSemanticsNode().positionInRoot.y
        val end = compose.onNodeWithText("Got it").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        assertTrue("card is ${end - top}", end - top < compose.activity.resources.displayMetrics.heightPixels * 0.4f)
        tap(seeAll)
        compose.onNodeWithText(entries[1].version).assertExists()
        back()
        tap("Got it")
        gone(title)
    }

    @Test fun olderVersionsOpenAndCloseInPlace() {
        home(startPage = "WhatsNew")
        val entries = Changelog.load(compose.activity)
        fun item(entry: ChangelogEntry) = entry.sections.filterKeys { it != ChangeSection.Fixed }.values.flatten().first()
        compose.onNodeWithText(item(entries[0])).assertExists()
        val older = entries.drop(1).first { entry -> entry.sections.any { it.key != ChangeSection.Fixed && it.value.isNotEmpty() } }
        gone(item(older))
        compose.onNodeWithText(older.version).assert(heading).assert(expandable).assertHasClickAction()
        tap(older.version)
        compose.onNodeWithText(item(older)).assertExists()
        compose.onNodeWithText(older.version).assert(collapsible)
        compose.onNodeWithText(older.version).performSemanticsAction(SemanticsActions.Collapse)
        compose.waitForIdle()
        gone(item(older))
        compose.onNodeWithText(older.version).assert(expandable)
    }

    @Test fun aLongListOfFixesStartsClosed() {
        UpdateCenter.setStateForTest(UpdateFixtures.offer())
        home(startPage = "WhatsNew")
        val fix = "Copying a very long text no longer slows the keyboard."
        gone(fix, "Fixed")
        // The bundled versions are closed, so this is the coming version's row.
        compose.onNodeWithText("5 fixes").assert(heading).assert(expandable)
        tap("5 fixes")
        compose.onNodeWithText(fix).assertExists()
        compose.onNodeWithText("5 fixes").assert(collapsible)
        tap("5 fixes")
        gone(fix)
    }

    private val sections = listOf("New", "Better", "Fixed", "Changed", "Worse or removed", "Future section")

    private fun sectionTitles(expected: List<String>) {
        val changes = sections.associateWith { listOf("About $it") }
        compose.setContent { HexTheme { WhatsNewPage(emptyList(), comingEntry("0.3.25", com.oddbitlab.hox.update.LocalizedChanges(changes, changes))) } }
        for ((wire, title) in sections.zip(expected)) {
            compose.onNodeWithText(title).assertExists().assert(heading)
            compose.onNodeWithText("About $wire").assertExists()
        }
    }

    @Test fun everySectionOfAnUpdateIsListedEvenAnUnknownOne() = sectionTitles(sections)

    @Test @Config(qualifiers = "fr-rFR-w412dp-h892dp-xxhdpi")
    fun sectionsAreNamedInFrench() =
        sectionTitles(listOf("Nouveau", "Amélioré", "Corrigé", "Modifié", "Moins bien ou retiré", "Future section"))

    @Test fun theUpdatesRowLeadsToTheUpdateAndWhatsNewComesBackToAboutAndHelp() {
        UpdateCenter.setStateForTest(UpdateFixtures.offer())
        home(startPage = "AboutHelp")
        gone("Check")
        tap("What’s new")
        compose.onNode(hasText("0.3.25") and heading).assertExists()
        back()
        compose.onNodeWithText("Report a problem").assertExists()
        tap("Updates")
        compose.onNodeWithText("Hox 0.3.25 is available").assertExists()
    }

    @Test fun theUpdatesRowLeadsToAModelUpdateWhereItIsOffered() {
        UpdateCenter.setStateForTest(UpdateCenter.Snapshot(modelOffer = UpdateFixtures.modelOffer))
        home(startPage = "AboutHelp")
        tap("Updates")
        compose.onNodeWithText("Mox 2.1.0 is available").assertExists()
        assertEquals(1, compose.onAllNodes(hasText("Download model")).fetchSemanticsNodes().size)
    }
}
