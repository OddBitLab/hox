package com.oddbitlab.hox

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every settings page of the new layout opens, shows exactly its own rows, and Back returns to its
 * parent. A row that appears or disappears fails the test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h892dp-xxhdpi")
class SettingsPagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun open(page: String) {
        val activity = compose.activity
        activity.setContent {
            HexTheme {
                HexSettings(
                    setup = Setup(mic = true, enabled = true, chosen = true),
                    speech = SpeechPreferences(activity),
                    typing = TypingPreferences(activity),
                    model = ModelStore.State.Available,
                    download = {}, phase = SpeechPhase.Idle, transcript = "", notice = null,
                    dictate = {}, cancel = {}, clear = {}, setupPage = {},
                    startPage = page,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun rows(vararg titles: String) {
        titles.forEach { compose.onAllNodesWithText(it).assertCountEquals(1) }
    }

    /** Same, for titles that legitimately appear more than once (a page title plus its row, a
     * toggle plus the row that only shows while it is on). */
    private fun rowsWithCounts(vararg titles: Pair<String, Int>) {
        titles.forEach { (title, count) -> compose.onAllNodesWithText(title).assertCountEquals(count) }
    }

    /** Rows the new layout removed, on every page: none of them may come back. */
    private val removed = listOf(
        "Advanced", "Faster English dictation", "Pick the English model for this phone",
        "Automatic listens for the language", "Translate what I say", "CPU threads",
        "Auto-stop dictation after", "Lowercase", "End with a period", "Format lists",
        "Spatial autocorrect", "Custom vocabulary", "Keyboard tools", "Emoji suggestions",
        "Emoji search", "Emoji favourites", "Local currency", "Learn new words", "Looser fast taps",
        "Letters over the space bar as spaces", "Whole word one key off", "Adaptive touch",
        "Reset touch learning", "Delete swiped words letter by letter", "Punctuation after autocorrect",
        "Space after punctuation", "No space before closing quotes", "SwiftKey layout",
        "Compact German layout", "Hungarian QWERTY layout", "Arabic layout",
        "Keyboard tools between words", "Volume in the Hox menu", "Recent languages first",
        "Key colors", "Test keyboard on Home", "SwiftKey words", "Try new versions early",
        "Check for updates automatically", "Voice-only mode", "Voice bar from the Hox menu",
        "Open as the voice bar", "Speech recognizer for apps", "Answer apps’ speech requests",
        "Dictation sounds", "Clipboard diagnostics",
        "Keyboard settings", "Type here to test", "Initial delay", "Acceleration",
    )

    private fun noneRemoved() {
        removed.forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun homeRows() {
        open("Home")
        rows("Dictation", "Keyboard", "My words", "Theme", "About and help", "Dictate")
        noneRemoved()
    }

    private val dictationGroup = arrayOf("Sounds", "Signature", "Hox key on the left", "Small voice bar",
        "Quick Settings tile", "Let other apps dictate with Hox")

    @Test fun dictationRows() {
        open("Dictation")
        rows("Speech model", "Language", "Style", "Clean up what I say", "Say the punctuation",
            "Noise reduction", "Learn from my fixes")
        rows(*dictationGroup)
        // The page title plus the heading of the group at its end.
        rowsWithCounts("Dictation" to 2)
        // At the end of the page, in this order.
        val tops = (listOf("Learn from my fixes") + dictationGroup)
            .map { compose.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        noneRemoved()
    }

    @Test fun keyboardRows() {
        open("Keyboard")
        rows("Keys", "Layout", "Second language", "Height", "Number row", "Symbols on letter keys",
            "Typing", "Autocorrect", "Swipe typing", "Capitals at sentence start",
            "Vibration and sound", "Clipboard", "More options")
        noneRemoved()
    }

    @Test fun myWordsRows() {
        open("MyWords")
        rows("Names and terms", "Replacements", "Learned from my fixes", "Personal dictionary",
            "Import or export", "Forget everything learned")
        noneRemoved()
    }

    @Test fun aboutHelpRows() {
        open("AboutHelp")
        rows("Updates", "Check", "What’s new", "Setup", "Report a problem",
            "What Hox keeps", "Licences")
        noneRemoved()
    }

    @Test fun moreOptionsRows() {
        open("MoreOptions")
        rows("Typing", "Hold the space bar", "Hold time", "Delete words when held", "Smart quotes",
            "Suggest swear words", "Emoji extras", "Physical keyboard")
        // With Type in the app, its row is on the Models page.
        compose.onAllNodesWithText("Type").assertCountEquals(if (BuildConfig.FIXER) 0 else 1)
        // This group is on the Dictation page.
        (dictationGroup + "Dictation").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        // The toggle plus the service chooser row that only shows while it is on.
        rows("Password manager", "Choose the manager")
        noneRemoved()
        // No milliseconds anywhere on the Hold time row or page.
        compose.onAllNodesWithText("Default").assertCountEquals(1)
    }

    @Test fun vibrationSoundRows() {
        open("VibrationSound")
        rows("Vibration", "Key sound", "Key pop-ups")
        noneRemoved()
    }

    @Test fun clipboardRows() {
        open("ClipboardSettings")
        rows("History", "Clipboard history", "Offer what I just copied", "Offer a new screenshot",
            "Show clipboard in password fields")
        noneRemoved()
    }

    @Test fun styleRows() {
        open("Styles")
        rows("Polished", "Casual", "Notes", "Verbatim",
            "Capitals and full stops", "Lowercase sentence starts; short messages end without a full stop",
            "Turns a multi-sentence dictation into bullet points", "The model’s words, with your replacements and spellings")
    }

    @Test fun pickOneRowsAnnounceTheCurrentChoiceAsSelected() {
        open("Styles")
        // The default style is Polished: its row is selected, the others are not.
        compose.onNodeWithText("Polished").assertIsSelected()
        compose.onNodeWithText("Casual").assertIsNotSelected()
        compose.onNodeWithText("Verbatim").assertIsNotSelected()
        open("Height")
        // The default height is Normal.
        compose.onNodeWithText("Normal").assertIsSelected()
        compose.onNodeWithText("Tall").assertIsNotSelected()
    }

    @Test fun languageRows() {
        open("Language")
        rows("Automatic", "English", "Español", "Français")
    }

    @Test fun layoutRows() {
        open("Layout")
        rows("Automatic", "English", "Français")
        compose.onNodeWithText("العربية").assertDoesNotExist()
    }

    @Test fun soundRows() {
        open("Sounds")
        rows("Off", "Classic keys", "Kalimba", "Click", "Soft tone", "Wood", "Warm synth", "Thock")
    }

    @Test fun voiceBarRows() {
        open("VoiceBar")
        rows("Off", "From the Hox menu", "Every time Hox opens", "As a separate voice keyboard")
    }

    @Test fun holdRows() {
        open("Holds")
        rows("Change language", "Move the cursor", "Dictate")
    }

    @Test fun holdDelayRowsHaveNoMilliseconds() {
        open("HoldDelays")
        rows("Very short", "Short", "Default", "Long")
        compose.onNodeWithText("ms", substring = true).assertDoesNotExist()
    }

    @Test fun signatureRows() {
        open("Signature")
        // The page title plus the signature toggle row.
        rowsWithCounts("Signature" to 2)
    }

    @Test fun namesAndTermsRows() {
        open("NamesAndTerms")
        rows("One name or term per line")
    }

    @Test fun learnedFixesEmptyText() {
        open("LearnedFixes")
        rows("Nothing learned yet. Fix the same word twice and Hox remembers it.")
    }

    @Test fun privacyKeepsRows() {
        open("PrivacyKeeps")
        rows("Learn from my fixes", "Clipboard history", "Typing", "Personal dictionary", "Privacy policy",
            "Names and terms", "Replacements", "Signature", "Pinned emoji")
        compose.onNodeWithText("Adaptive touch").assertDoesNotExist()
        compose.onNodeWithText("Looser fast taps").assertDoesNotExist()
    }

    @Test fun whatsNewRows() {
        open("WhatsNew")
        rows("What’s new")
    }

    @Test fun backReturnsToTheParent() {
        open("Holds")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        rows("Hold time", "Hold the space bar")

        for (page in listOf("Sounds", "Signature", "VoiceBar")) {
            open(page)
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitForIdle()
            rows("Speech model", "Small voice bar")
        }

        open("Language")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        rows("Speech model", "Clean up what I say")

        open("NamesAndTerms")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        rows("Names and terms", "Forget everything learned")

        open("Dictation")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        rows("Dictate", "About and help")

        open("Problems")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        rows("Updates", "Report a problem")
    }

    @Test fun deepLinkPagesOpen() {
        open(MainActivity.PAGE_KEYBOARD)
        rows("Symbols on letter keys", "More options")
        open(MainActivity.PAGE_CLIPBOARD)
        rows("Clipboard history", "Offer what I just copied")
    }
}
