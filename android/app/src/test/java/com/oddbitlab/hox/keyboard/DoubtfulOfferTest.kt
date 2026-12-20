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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A doubtful dictation (the speech package's doubt rule) is offered, not typed: the strip shows the doubt
 * note instead of inserting, a tap inserts the text, Discard drops it, and the offer keeps the kept
 * dictation's privacy rules: the same app only, never a password field. A normal dictation still types
 * at once with no notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DoubtfulOfferTest {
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

    private fun commit(text: String, spokenIn: Int, doubtful: Boolean) {
        val name = if (doubtful) "commitDoubtful" else "commitSpeech"
        val method = HexKeyboard::class.java.getDeclaredMethod(
            name, String::class.java, String::class.java, SpeechOptions::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        method.invoke(ime, text, text, options, spokenIn)
        ShadowLooper.idleMainLooper()
    }

    private fun view(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    @Test fun doubtfulDictationIsOfferedNotTypedAndATapInsertsIt() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        commit("Maybe I said this.", currentFieldNumber(), doubtful = true)

        assertEquals("a doubtful dictation is not typed", "", ic.committed.toString())
        val notice = view().shownNotice
        assertNotNull("the doubtful text is offered", notice)
        assertEquals(ime.getString(R.string.keyboard_doubtful), notice!!.text)

        notice.tap()
        assertEquals("Maybe I said this.", ic.committed.toString())
        assertNull("the offer is gone once inserted", view().shownNotice)
    }

    @Test fun dismissDropsTheDoubtfulDictation() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        commit("Drop me.", currentFieldNumber(), doubtful = true)
        view().shownNotice!!.dismiss()
        assertEquals("", ic.committed.toString())
        assertNull(view().shownNotice)
        hideView(finishingInput = false)
        showView(field)
        assertNull("a dismissed doubtful dictation stays gone", view().shownNotice)
    }

    @Test fun doubtfulDictationKeepsTheKeptPrivacyRules() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()
        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        commit("Private note.", spokenIn, doubtful = true)
        assertEquals(ime.getString(R.string.keyboard_doubtful), view().shownNotice?.text)

        // Another app: never offered there.
        hideView(finishingInput = true)
        finishField()
        val otherApp = bindField("com.example.other", 1)
        showView(otherApp)
        assertNull("never offered in another app", view().shownNotice)

        // A password field of the same app: never offered there.
        hideView(finishingInput = true)
        finishField()
        val passwordField = bindField("com.example.notes", 3,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        showView(passwordField)
        assertNull("never offered in a password field", view().shownNotice)

        // Back to a normal field of the same app: offered again, still with the doubt note.
        hideView(finishingInput = true)
        finishField()
        val backHome = bindField("com.example.notes", 4)
        showView(backHome)
        assertEquals(ime.getString(R.string.keyboard_doubtful), view().shownNotice?.text)
    }

    @Test fun aDoubtfulPartKeepsTheJoinedOfferDoubtful() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn1 = currentFieldNumber()
        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        // A normal dictation whose field went away is kept with the ordinary note.
        commit("First part.", spokenIn1, doubtful = false)
        assertEquals(ime.getString(R.string.keyboard_kept), view().shownNotice?.text)
        // A doubtful dictation in the same app joins it, and the joined offer keeps the doubt note.
        commit("Second part.", currentFieldNumber(), doubtful = true)
        val notice = view().shownNotice
        assertEquals(ime.getString(R.string.keyboard_doubtful), notice?.text)
        notice!!.tap()
        assertEquals("First part. Second part.", ic.committed.toString())
    }

    @Test fun aNormalDictationStillTypesAtOnceWithNoNotice() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        commit("Typed right away.", currentFieldNumber(), doubtful = false)
        assertEquals("Typed right away.", ic.committed.toString())
        assertNull("no offer for a normal dictation", view().shownNotice)
    }
}
