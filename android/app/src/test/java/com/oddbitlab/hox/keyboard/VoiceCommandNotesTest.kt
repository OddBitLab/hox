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
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.Style
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** A voice editing command never vanishes in silence: a command that had nothing to do shows its note, a
 * command whose field is gone shows the blocked note, and "delete that" / "undo that" still work after the
 * Undo chip's 12 seconds while the field provably still holds the dictation and nothing was edited since. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCommandNotesTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: RecordingConnection
    private val options = SpeechOptions(Style.Polished, DictationLanguage.English, false, false)

    /** A connection that keeps its own field: commits and deletes land in [field] and every read answers
     * from it, so the engine under test sees one consistent field through the real commitSpeech wiring.
     * (The EditText widget itself never receives text in this setup, so the field lives here.) */
    private class RecordingConnection(view: EditText) : BaseInputConnection(view, true) {
        val field = StringBuilder()
        var selStart = 0
        var selEnd = 0
        val committed = StringBuilder()
        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
            committed.append(text ?: "")
            val lo = minOf(selStart, selEnd); val hi = maxOf(selStart, selEnd)
            field.replace(lo, hi, text?.toString() ?: "")
            selStart = lo + (text?.length ?: 0); selEnd = selStart
            return true
        }
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence =
            field.substring(maxOf(0, selStart - n), selStart)
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence =
            field.substring(selEnd, minOf(field.length, selEnd + n))
        override fun getSelectedText(flags: Int): CharSequence? =
            if (selStart == selEnd) null else field.substring(minOf(selStart, selEnd), maxOf(selStart, selEnd))
        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val lo = (selStart - beforeLength).coerceAtLeast(0)
            val hi = (selEnd + afterLength).coerceAtMost(field.length)
            field.delete(lo, hi)
            selStart = lo; selEnd = lo
            return true
        }
        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
            deleteSurroundingText(beforeLength, afterLength)
        override fun setSelection(start: Int, end: Int): Boolean {
            selStart = start.coerceIn(0, field.length); selEnd = end.coerceIn(0, field.length)
            return true
        }
        override fun beginBatchEdit(): Boolean = true
        override fun endBatchEdit(): Boolean = true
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
            initialSelStart = 0; initialSelEnd = 0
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

    @Test fun aCommandThatDidNothingShowsTheNote() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        val spokenIn = currentFieldNumber()
        completeSpeech("delete the last word", spokenIn)
        assertEquals("", ic.field.toString())
        assertEquals("", ic.committed.toString())
        assertEquals(ime.getString(R.string.keyboard_note_voice_edit_nothing), view().shownNote)
    }

    @Test fun aCommandWhoseFieldWentAwayShowsTheBlockedNote() {
        val field1 = bindField("com.example.notes", 1)
        showView(field1)
        val spokenIn = currentFieldNumber()
        // The field finishes while the command is being transcribed; another field of the same app opens.
        finishField()
        val field2 = bindField("com.example.notes", 2)
        showView(field2)
        completeSpeech("delete that", spokenIn)
        assertEquals("the command's words are never typed", "", ic.committed.toString())
        assertEquals("", ic.field.toString())
        assertEquals(ime.getString(R.string.keyboard_note_voice_edit_blocked), view().shownNote)
    }

    @Test fun aCommandInAPasswordFieldShowsTheBlockedNote() {
        val field = bindField("com.example.notes", 1,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        showView(field)
        val spokenIn = currentFieldNumber()
        completeSpeech("delete the last word", spokenIn)
        assertEquals("", ic.committed.toString())
        assertEquals(ime.getString(R.string.keyboard_note_voice_edit_blocked), view().shownNote)
    }

    @Test fun deleteThatStillWorksAfterTheChipsTwelveSeconds() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        val spokenIn = currentFieldNumber()
        completeSpeech("Hello world.", spokenIn)
        assertEquals("Hello world.", ic.field.toString())
        // The chip's 12 s pass: the visible offer ends.
        ShadowLooper.idleMainLooper(13, TimeUnit.SECONDS)
        assertFalse("the chip's offer has ended", ime.engine.offersUndoDictation)
        completeSpeech("delete that", spokenIn)
        assertEquals("", ic.field.toString())
        assertNull("a command that ran shows no note", view().shownNote)
    }

    @Test fun undoThatStillWorksAfterTheChipsTwelveSeconds() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        val spokenIn = currentFieldNumber()
        completeSpeech("Hello world.", spokenIn)
        ShadowLooper.idleMainLooper(13, TimeUnit.SECONDS)
        assertFalse(ime.engine.offersUndoDictation)
        completeSpeech("undo that", spokenIn)
        assertEquals("", ic.field.toString())
    }

    @Test fun deleteThatAfterAnEditSinceShowsTheNote() {
        val field = bindField("com.example.notes", 1)
        showView(field)
        val spokenIn = currentFieldNumber()
        completeSpeech("Hello world.", spokenIn)
        ShadowLooper.idleMainLooper(13, TimeUnit.SECONDS)
        assertFalse(ime.engine.offersUndoDictation)
        ime.engine.pasted() // any edit through the keyboard ends the kept record too
        completeSpeech("delete that", spokenIn)
        assertEquals("Hello world.", ic.field.toString())
        assertEquals(ime.getString(R.string.keyboard_note_voice_edit_nothing), view().shownNote)
    }
}
