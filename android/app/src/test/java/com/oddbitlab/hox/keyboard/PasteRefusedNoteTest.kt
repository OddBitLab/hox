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

/** Tapping a kept clip in an editor that takes neither its text nor its key presses says so on the strip, instead
 * of doing nothing silently; a paste that lands says nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PasteRefusedNoteTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: RecordingConnection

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

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun showField(conn: InputConnection) {
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
        }
        setImsField("mInputBinding", InputBinding(conn, Binder(), 0, 0))
        setImsField("mStartedInputConnection", conn)
        setImsField("mInputEditorInfo", info)
        setImsField("mInputStarted", true)
        setImsField("mDecorViewVisible", true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ime.onWindowShown()
        ShadowLooper.idleMainLooper()
    }

    private fun view(): KeyboardView =
        HexKeyboard::class.java.getDeclaredField("view").apply { isAccessible = true }.get(ime) as KeyboardView

    @Test fun aPasteTheEditorRefusesSaysSoOnTheStrip() {
        ic.acceptCommits = false
        showField(ic)
        // Over the key-press limit, so the editor that refuses the commit has no other way in.
        val item = CopiedText("x".repeat(EditorPaste.KEYS_LIMIT + 1), System.currentTimeMillis())

        ime.pasteCopied(item)
        ShadowLooper.idleMainLooper()

        assertEquals("", ic.committed.toString())
        val notice = view().shownNotice
        assertNotNull("a refused paste says so", notice)
        assertEquals(ime.getString(R.string.keyboard_text_not_accepted), notice!!.text)
    }

    @Test fun aPasteThatLandsSaysNothing() {
        showField(ic)
        ime.pasteCopied(CopiedText("copied text", System.currentTimeMillis()))
        ShadowLooper.idleMainLooper()

        assertEquals("copied text", ic.committed.toString())
        assertNull("an accepted paste shows no note", view().shownNotice)
    }
}
