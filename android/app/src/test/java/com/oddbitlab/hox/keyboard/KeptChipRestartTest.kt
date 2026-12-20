package com.oddbitlab.hox.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.view.inputmethod.InputConnection
import android.widget.EditText
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.SpeechOptions
import com.oddbitlab.hox.speech.Style
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A kept dictation whose chip typing dismissed must be offered again when the same app moves to
 * another input by restarting the view (a WebView or Compose screen changing fields), without a hide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeptChipRestartTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: BaseInputConnection
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, false, false)

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): android.text.Editable = edit.text
        }
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun bindField(pkg: String, fieldId: Int, restarting: Boolean = false): EditorInfo {
        val info = EditorInfo().apply {
            packageName = pkg
            this.fieldId = fieldId
            inputType = InputType.TYPE_CLASS_TEXT
        }
        setImsField("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        setImsField("mStartedInputConnection", ic)
        setImsField("mInputEditorInfo", info)
        setImsField("mInputStarted", true)
        ime.onStartInput(info, restarting)
        return info
    }

    private fun showView(info: EditorInfo, restarting: Boolean = false) {
        setImsField("mDecorViewVisible", true)
        ime.onStartInputView(info, restarting)
        ShadowLooper.idleMainLooper()
    }

    private fun currentFieldNumber(): Int {
        val field = HexKeyboard::class.java.getDeclaredField("field").apply { isAccessible = true }.get(ime) as DictationField
        return field.current
    }

    private fun commitSpeech(text: String, spokenIn: Int) {
        val method = HexKeyboard::class.java.getDeclaredMethod(
            "commitSpeech", String::class.java, String::class.java, SpeechOptions::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        method.invoke(ime, text, text, options, spokenIn)
        ShadowLooper.idleMainLooper()
    }

    private fun view(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    @Test fun theChipReturnsWhenTheSameAppRestartsIntoAnotherInput() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        // Field 1 goes away before the transcription completes; field 2 of the same app opens.
        ime.onFinishInput()
        ShadowLooper.idleMainLooper()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Kept across inputs.", spokenIn)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        // Typing dismisses the chip for the moment; the dictation is still kept.
        view().notice(null)
        ShadowLooper.idleMainLooper()
        assertNull(view().shownNotice)

        // The app moves to another input by restarting the same view: no hide, no finish.
        val field3 = bindField("com.example.notes", 3, restarting = true)
        showView(field3, restarting = true)

        assertEquals("The kept dictation must be offered again in the new input",
            ime.getString(R.string.keyboard_kept), view().shownNotice?.text)
    }

    @Test fun theChipStillNeverReturnsInAnotherApp() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()
        ime.onFinishInput()
        ShadowLooper.idleMainLooper()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Private note.", spokenIn)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)
        view().notice(null)

        val other = bindField("com.example.other", 1, restarting = true)
        showView(other, restarting = true)
        assertNull("Another app must never be offered the kept dictation", view().shownNotice)
    }
}
