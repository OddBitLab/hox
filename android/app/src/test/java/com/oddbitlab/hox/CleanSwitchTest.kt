package com.oddbitlab.hox

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.SpeechMenu
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Clean up what I say shows what really happens: where a dictation language has cleanup rules or hesitation
 * sounds that are removed, the switch shows the stored choice; where nothing is ever cleaned, it is unavailable. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rUS-w412dp-h892dp-xxhdpi")
class CleanSwitchTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val speech get() = SpeechPreferences(compose.activity)

    @Before fun reset() {
        compose.activity.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun openDictation() {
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
                    startPage = "Dictation",
                )
            }
        }
        compose.waitForIdle()
    }

    private fun switch() = compose.onNodeWithText("Clean up what I say")

    /** What the keyboard menu's row reads. */
    private fun menuRow(): String {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val menu = SpeechMenu(ime, ime, title = {}, close = {})
        menu.home()
        val body = SpeechMenu::class.java.getDeclaredField("body").apply { isAccessible = true }.get(menu) as ViewGroup
        return (0 until body.childCount).map { body.getChildAt(it) }.map(View::getContentDescription)
            .first { it.startsWith("Clean up") }.toString()
    }

    @Test fun swedishLosesItsHesitationSoundsSoTheSwitchReadsOn() {
        speech.language = DictationLanguage.Swedish
        openDictation()
        switch().assertIsOn().assertIsEnabled()
        assertEquals("Clean up what I say, On", menuRow())
    }

    @Test fun turkishCanBeTurnedOff() {
        speech.language = DictationLanguage.Turkish
        speech.clean = false
        openDictation()
        switch().assertIsOff().assertIsEnabled()
        assertEquals("Clean up what I say, Off", menuRow())
    }

    @Test fun automaticWithOneCleanableLanguageReadsOn() {
        speech.language = DictationLanguage.Italian
        speech.language = null
        openDictation()
        switch().assertIsOn().assertIsEnabled()
        assertEquals("Clean up what I say, On", menuRow())
    }

    @Test fun italianHasNothingToCleanSoTheSwitchIsUnavailable() {
        speech.language = DictationLanguage.Italian
        openDictation()
        switch().assertIsOff().assertIsNotEnabled()
        assertEquals("Clean up what I say, Not for this language", menuRow())
    }

    @Test fun englishStaysOn() {
        speech.language = DictationLanguage.English
        openDictation()
        switch().assertIsOn().assertIsEnabled()
        assertEquals("Clean up what I say, On", menuRow())
    }
}
