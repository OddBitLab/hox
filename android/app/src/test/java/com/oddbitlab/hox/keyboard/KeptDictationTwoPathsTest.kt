package com.oddbitlab.hox.keyboard

import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.KeyEvent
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
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Two paths that lose a kept dictation:
 * (a) a second kept dictation arriving after the first was already offered replaces it instead of merging;
 * (b) tapping the kept notice when the connection died or focus moved drops it before re-checking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeptDictationTwoPathsTest {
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
        override fun sendKeyEvent(event: KeyEvent?): Boolean = false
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

    private fun commitSpeech(text: String, spokenIn: Int) {
        val method = HexKeyboard::class.java.getDeclaredMethod(
            "commitSpeech", String::class.java, String::class.java, SpeechOptions::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        method.invoke(ime, text, text, options, spokenIn)
        ShadowLooper.idleMainLooper()
    }

    private fun view(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    @Test fun secondKeptDictationMergesWithAlreadyOfferedFirstDictation() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)

        // First kept dictation is offered on screen (offered == true).
        commitSpeech("First dictation.", spokenIn)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)

        // Second kept dictation arrives for the same app while the first is already offered.
        commitSpeech("Second dictation.", spokenIn)
        val notice = view().shownNotice
        assertNotNull(notice)
        assertEquals(ime.getString(R.string.keyboard_kept), notice!!.text)

        notice.tap()
        assertEquals("First dictation. Second dictation.", ic.committed.toString())
    }

    @Test fun tappingKeptNoticeWithDeadConnectionDoesNotDropDictation() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Survives dead connection.", spokenIn)
        val notice = view().shownNotice!!

        // Connection dies between offer and tap.
        setImsField("mStartedInputConnection", null)
        setImsField("mInputBinding", null)
        notice.tap()
        assertEquals("", ic.committed.toString())

        // Connection returns in the same app: dictation must still be offered and insertable.
        val field3 = bindField("com.example.notes", 3, conn = ic)
        showView(field3)
        val reoffered = view().shownNotice
        assertNotNull("Kept dictation must not be dropped when tap finds no connection", reoffered)
        reoffered!!.tap()
        assertEquals("Survives dead connection.", ic.committed.toString())
    }

    @Test fun tappingKeptNoticeWhenEditorRefusesDoesNotDropOrDouble() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()

        finishField()
        ic.acceptCommits = false
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commitSpeech("Once only.", spokenIn)

        // Tap while editor refuses commits: must stay kept once (not dropped, not doubled).
        view().shownNotice!!.tap()
        assertEquals("", ic.committed.toString())
        val reoffered = view().shownNotice
        assertNotNull("Refused insert must keep the dictation offered", reoffered)

        ic.acceptCommits = true
        reoffered!!.tap()
        assertEquals("Once only.", ic.committed.toString())
    }
}
