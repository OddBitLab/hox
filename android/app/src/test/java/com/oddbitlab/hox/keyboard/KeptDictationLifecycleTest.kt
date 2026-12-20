package com.oddbitlab.hox.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.view.inputmethod.InputConnection
import android.widget.EditText
import java.util.concurrent.TimeUnit
import com.oddbitlab.hox.R
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.SpeechOptions
import com.oddbitlab.hox.speech.Style
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Kept dictations survive plain hides and rotations and are re-offered in the same app until inserted,
 * discarded or expired — never in another app and never in a password field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeptDictationLifecycleTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: RecordingConnection
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, false, false)

    private class RecordingConnection(view: EditText, var acceptCommits: Boolean = true) :
        BaseInputConnection(view, true) {
        val committed = StringBuilder()
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            if (!acceptCommits) return false
            committed.append(text ?: "")
            return super.commitText(text, newCursorPosition)
        }
    }

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = RecordingConnection(edit)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun bindField(pkg: String?, fieldId: Int, inputType: Int = InputType.TYPE_CLASS_TEXT,
                          conn: InputConnection? = ic): EditorInfo {
        val info = EditorInfo().apply {
            packageName = pkg
            this.fieldId = fieldId
            this.inputType = inputType
        }
        setImsField("mInputBinding", conn?.let { InputBinding(it, Binder(), 0, 0) })
        setImsField("mStartedInputConnection", conn)
        setImsField("mInputEditorInfo", info)
        setImsField("mInputStarted", true)
        ime.onStartInput(info, false)
        return info
    }

    private fun showView(info: EditorInfo) {
        setImsField("mDecorViewVisible", true)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
    }

    private fun hideView(finishingInput: Boolean = false) {
        setImsField("mDecorViewVisible", false)
        ime.onFinishInputView(finishingInput)
        ime.onWindowHidden()
        ShadowLooper.idleMainLooper()
    }

    private fun finishField() {
        ime.onFinishInput()
        ShadowLooper.idleMainLooper()
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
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

    @Test fun keptDictationSurvivesPlainHideAndReoffersOnShow() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        // Field 1 finishes before the transcription completes; field 2 of the same app opens.
        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Hello from field one.", spokenIn)

        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        // Plain Back / hide: keyboard closes while field 2 stays.
        hideView(finishingInput = false)

        // Re-opening the keyboard in field 2 must re-offer the kept dictation.
        showView(field2)
        val notice = view().shownNotice
        assertNotNull("Kept dictation must survive a plain hide and be offered again", notice)
        assertEquals(ime.getString(R.string.keyboard_kept), notice!!.text)

        notice.tap()
        assertEquals("Hello from field one.", ic.committed.toString())
    }

    @Test fun keptDictationSurvivesRotationInSameApp() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Kept across rotation.", spokenIn)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        // Rotation tears down input view and input session, then starts a new one in the same app.
        hideView(finishingInput = true)
        finishField()
        val rotated = bindField("com.example.notes", 2)
        showView(rotated)

        val notice = view().shownNotice
        assertNotNull("Kept dictation must survive rotation in the same app", notice)
        assertEquals(ime.getString(R.string.keyboard_kept), notice!!.text)

        notice.tap()
        assertEquals("Kept across rotation.", ic.committed.toString())
    }

    @Test fun keptDictationIsNeverOfferedInAnotherAppOrPasswordField() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Private note.", spokenIn)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        // Switch to another app: never offered there.
        hideView(finishingInput = true)
        finishField()
        val otherApp = bindField("com.example.other", 1)
        showView(otherApp)
        assertNull("Kept dictation must never be offered in another app", view().shownNotice)

        // Switch to a password field in the original app: never offered there.
        hideView(finishingInput = true)
        finishField()
        val passwordField = bindField("com.example.notes", 3,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        showView(passwordField)
        assertNull("Kept dictation must never be offered in a password field", view().shownNotice)

        // Return to a normal field in the original app within KEPT_MS: offered again.
        hideView(finishingInput = true)
        finishField()
        val backHome = bindField("com.example.notes", 4)
        showView(backHome)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)
    }

    @Test fun discardAndExpiryStillRemoveKeptDictation() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn1 = currentFieldNumber()

        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Discard me.", spokenIn1)
        view().shownNotice!!.dismiss()
        hideView(finishingInput = false)
        showView(field2)
        assertNull("Discarded dictation must stay gone after hide/show", view().shownNotice)

        // Second kept dictation expires after KEPT_MS (120 s).
        val spokenIn2 = currentFieldNumber()
        finishField()
        val field3 = bindField("com.example.notes", 3)
        showView(field3)
        commitSpeech("Expire me.", spokenIn2)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        ShadowLooper.idleMainLooper(121, TimeUnit.SECONDS)
        assertNull("Expired dictation notice must clear", view().shownNotice)
        hideView(finishingInput = false)
        showView(field3)
        assertNull("Expired dictation must not be re-offered", view().shownNotice)
    }
}
