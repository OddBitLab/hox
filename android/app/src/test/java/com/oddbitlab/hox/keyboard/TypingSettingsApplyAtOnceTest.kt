package com.oddbitlab.hox.keyboard

import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingWord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings › Keyboard changes must reach a keyboard that is already open: the IME's preference listener has a
 * branch for each of these keys, so the change applies at once instead of at the next field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TypingSettingsApplyAtOnceTest {
    private lateinit var ime: HexKeyboard

    @Before fun create() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
    }

    @After fun destroy() {
        runCatching { ime.onDestroy() }
    }

    private fun openField() {
        val field = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "example.app"
        }
        ime.onStartInput(field, false)
        ime.onStartInputView(field, false)
    }

    /** Fires the IME's typing-preference listener for [key], as the preference write would. */
    private fun fireTypingChanged(key: String) {
        val prefs = ime.getSharedPreferences("typing", Context.MODE_PRIVATE)
        val listener = HexKeyboard::class.java.getDeclaredField("typingChanged").apply { isAccessible = true }
            .get(ime) as SharedPreferences.OnSharedPreferenceChangeListener
        listener.onSharedPreferenceChanged(prefs, key)
    }

    private fun engineField(name: String): Any? =
        KeyboardEngine::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ime.engine)

    @Test fun pickingALayoutReconfigsTheOpenKeyboardAtOnce() {
        openField()
        assertEquals("en", engineField("primaryLanguage"))
        // Settings › Keyboard › Keyboard layout picks Français while the keyboard is open.
        ime.feedback.layout = Spoken.French
        fireTypingChanged("layout")
        assertEquals("fr", engineField("primaryLanguage"))
    }

    @Test fun spatialAutocorrectStaysOnWhateverIsStored() {
        openField()
        assertTrue(wordSpatial())
        // The tap-position switch went away: spatial autocorrect is fixed on, so a stored off no
        // longer reaches the decoder of a keyboard that is already open.
        ime.feedback.spatial = false
        fireTypingChanged("spatial")
        assertTrue("spatial autocorrect is fixed on; the stored value no longer changes the open keyboard",
            wordSpatial())
    }

    private fun wordSpatial(): Boolean {
        val word = engineField("word") ?: return false
        return TypingWord::class.java.getDeclaredField("spatial").apply { isAccessible = true }.getBoolean(word)
    }

    @Test fun symbolsOnLetterKeysRedrawTheOpenKeyboardAtOnce() {
        openField()
        assertTrue("symbols on letter keys are on by default", letterSymbolsDrawn())
        ime.feedback.letterSymbols = false
        fireTypingChanged("letterSymbols")
        assertFalse("the drawn keys drop their held symbols and corner hints at once", letterSymbolsDrawn())
    }

    private fun letterSymbolsDrawn(): Boolean {
        val view = HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime)
            ?: return false
        val keys = KeyboardView::class.java.getDeclaredField("keys").apply { isAccessible = true }.get(view)
        return KeyPlaneView::class.java.getDeclaredField("letterSymbolsDrawn").apply { isAccessible = true }
            .getBoolean(keys)
    }
}
