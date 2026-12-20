package com.oddbitlab.hox.keyboard

import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.typing.TypingModel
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
import org.robolectric.shadows.ShadowLooper

/** On a physical keyboard, spaces, digits, marks and quotes must fall back to the app
 * when the editor refuses the text, just as letters already do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HardwareKeyFallbackTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: RefusingConnection

    private class RefusingConnection(view: EditText, var accept: Boolean = false) :
        BaseInputConnection(view, true) {
        val committed = StringBuilder()
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (!accept) return false
            committed.append(text ?: "")
            return super.commitText(text, newCursorPosition)
        }
        override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = accept && super.setComposingText(text, newCursorPosition)
        override fun sendKeyEvent(event: KeyEvent?): Boolean = false
    }

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.feedback.hardwareKeyboard = true
        ime.resources.configuration.keyboard = Configuration.KEYBOARD_QWERTY
        ime.resources.configuration.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
        TypingModel.sharedAsset(ime.assets, "en", ime.noBackupFilesDir)
        edit = EditText(ime)
        ic = RefusingConnection(edit, accept = false)
        val info = EditorInfo().apply {
            packageName = "com.example.editor"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            initialSelStart = 0
            initialSelEnd = 0
        }
        InputMethodService::class.java.getDeclaredField("mInputBinding").apply { isAccessible = true }
            .set(ime, InputBinding(ic, Binder(), 0, 0))
        InputMethodService::class.java.getDeclaredField("mStartedInputConnection").apply { isAccessible = true }
            .set(ime, ic)
        InputMethodService::class.java.getDeclaredField("mInputEditorInfo").apply { isAccessible = true }
            .set(ime, info)
        InputMethodService::class.java.getDeclaredField("mInputStarted").apply { isAccessible = true }
            .set(ime, true)
        InputMethodService::class.java.getDeclaredField("mDecorViewVisible").apply { isAccessible = true }
            .set(ime, true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        assertTrue("hardwareTyping must be active for the test", ime.engine.hardwareTyping)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun keyEvent(action: Int, code: Int, unicode: Char): KeyEvent =
        object : KeyEvent(action, code) {
            override fun getUnicodeChar(): Int = unicode.code
            override fun getUnicodeChar(metaState: Int): Int = unicode.code
        }

    @Test fun refusedSpaceDigitMarkAndQuoteFallBackToApp() {
        val cases = listOf(
            KeyEvent.KEYCODE_SPACE to ' ',
            KeyEvent.KEYCODE_5 to '5',
            KeyEvent.KEYCODE_COMMA to ',',
            KeyEvent.KEYCODE_APOSTROPHE to '\'',
            KeyEvent.KEYCODE_APOSTROPHE to '"',
        )
        for ((code, ch) in cases) {
            assertFalse("Refused '$ch' must fall back to super.onKeyDown",
                ime.onKeyDown(code, keyEvent(KeyEvent.ACTION_DOWN, code, ch)))
            assertFalse("Unconsumed '$ch' must not swallow key-up",
                ime.onKeyUp(code, keyEvent(KeyEvent.ACTION_UP, code, ch)))
        }
    }

    @Test fun acceptedSpaceDigitMarkAndQuoteAreConsumedAndCommitted() {
        ic.accept = true
        assertTrue(ime.onKeyDown(KeyEvent.KEYCODE_5, keyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_5, '5')))
        assertTrue(ime.onKeyUp(KeyEvent.KEYCODE_5, keyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_5, '5')))
        assertTrue(ime.onKeyDown(KeyEvent.KEYCODE_SPACE, keyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, ' ')))
        assertTrue(ime.onKeyUp(KeyEvent.KEYCODE_SPACE, keyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE, ' ')))
        assertTrue(ime.onKeyDown(KeyEvent.KEYCODE_COMMA, keyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_COMMA, ',')))
        assertTrue(ime.onKeyUp(KeyEvent.KEYCODE_COMMA, keyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_COMMA, ',')))
        assertEquals("5 ,", ic.committed.toString())
    }
}
