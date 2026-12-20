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
import com.oddbitlab.hox.speech.SpeechPhase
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

/** A field without a package name must not lose a dictation in silence; it shows a note when the
 * field is gone, and offers a kept dictation only while it is certain to be the exact same field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NullPackageDictationTest {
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
        override fun sendKeyEvent(event: android.view.KeyEvent?): Boolean = false
    }

    @Before fun setUp() {
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = RecordingConnection(edit)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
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

    private fun finishField() {
        ime.onFinishInput()
        ShadowLooper.idleMainLooper()
    }

    private fun currentFieldNumber(): Int {
        val field = HexKeyboard::class.java.getDeclaredField("field").apply { isAccessible = true }.get(ime) as DictationField
        return field.current
    }

    private fun completeSpeech(text: String, spokenIn: Int) {
        val commit = HexKeyboard::class.java.getDeclaredMethod(
            "commitSpeech", String::class.java, String::class.java, SpeechOptions::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        commit.invoke(ime, text, text, options, spokenIn)
        // MicCapture.complete always calls publish(Idle, null) right after insert(...).
        val status = HexKeyboard::class.java.getDeclaredMethod(
            "showStatus", SpeechPhase::class.java, String::class.java
        ).apply { isAccessible = true }
        status.invoke(ime, SpeechPhase.Idle, null)
        ShadowLooper.idleMainLooper()
    }

    private fun view(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    @Test fun nullPackageFieldGoneShowsNoteAndNeverOffersInAnotherField() {
        val field1 = bindField(null, 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        // Field 1 finishes and another field (also with null package) opens before transcription completes.
        finishField()
        val field2 = bindField(null, 2)
        showView(field2)
        completeSpeech("Lost text.", spokenIn)

        assertEquals("", ic.committed.toString())
        assertNull("Must not offer kept text in an unverified field", view().shownNotice)
        assertEquals("Must show a note instead of losing the dictation silently",
            ime.getString(R.string.keyboard_note_not_inserted), view().shownNote)
    }

    @Test fun nullPackageSameFieldRefusesCommitThenOffersOnlyInThatExactField() {
        ic.acceptCommits = false
        val field1 = bindField(null, 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        completeSpeech("Same field text.", spokenIn)
        val notice = view().shownNotice
        assertNotNull("Must keep and offer while certain it is the exact same field", notice)
        assertEquals(ime.getString(R.string.keyboard_kept), notice!!.text)

        ic.acceptCommits = true
        notice.tap()
        assertEquals("Same field text.", ic.committed.toString())
    }

    @Test fun nullPackageKeptDictationIsNeverOfferedAfterMovingToAnotherField() {
        ic.acceptCommits = false
        val field1 = bindField(null, 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        completeSpeech("Only for field one.", spokenIn)
        assertNotNull(view().shownNotice)

        // Move to another field (even also with null packageName).
        setImsField("mDecorViewVisible", false)
        ime.onFinishInputView(true)
        ime.onWindowHidden()
        finishField()
        val field2 = bindField(null, 2)
        showView(field2)
        assertNull("Kept text from a null-package field must never be offered in another field", view().shownNotice)
    }
}
