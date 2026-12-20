package com.oddbitlab.hox.keyboard

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import java.util.Locale
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.SpeechOptions
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.SpokenText
import com.oddbitlab.hox.speech.Style
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/** Settings › Dictation › Edit by voice ([SpeechOptions.voiceEdit]): off, a whole dictation that is one of the
 * voice editing phrases is typed like any other dictation, with its normal cleanup — the match is never made,
 * so nothing is deleted or selected — and the value read with a dictation's other options is the one that
 * counts, so a change applies to the next dictation without restarting the keyboard. On, the commands run as
 * they always did. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceEditSwitchTest {
    private lateinit var ime: HexKeyboard
    private lateinit var edit: EditText
    private lateinit var ic: RecordingConnection
    private var fieldId = 0

    /** A connection that keeps its own field, as VoiceCommandNotesTest's does, and counts every edit a command
     * could make: surrounding-text deletes, range selections and key presses. */
    private class RecordingConnection(view: EditText) : BaseInputConnection(view, true) {
        val field = StringBuilder()
        var selStart = 0
        var selEnd = 0
        var deletes = 0
        var selections = 0
        val keys = ArrayList<Int>()

        override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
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
            deletes++
            val lo = (selStart - beforeLength).coerceAtLeast(0)
            val hi = (selEnd + afterLength).coerceAtMost(field.length)
            field.delete(lo, hi)
            selStart = lo; selEnd = lo
            return true
        }
        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
            deleteSurroundingText(beforeLength, afterLength)
        override fun setSelection(start: Int, end: Int): Boolean {
            if (start != end) selections++
            selStart = start.coerceIn(0, field.length); selEnd = end.coerceIn(0, field.length)
            return true
        }
        override fun beginBatchEdit(): Boolean = true
        override fun endBatchEdit(): Boolean = true
        override fun sendKeyEvent(event: KeyEvent?): Boolean {
            if (event?.action == KeyEvent.ACTION_DOWN) keys += event.keyCode
            return false
        }
        fun resetEdits() { deletes = 0; selections = 0; keys.clear() }
    }

    @Before fun setUp() {
        // The store starts empty, as on a fresh install: nothing stored means Edit by voice on.
        RuntimeEnvironment.getApplication().getSharedPreferences("speech", Context.MODE_PRIVATE)
            .edit().clear().commit()
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        edit = EditText(ime)
        ic = RecordingConnection(edit)
    }

    @After fun tearDown() {
        runCatching { ime.onDestroy() }
        RuntimeEnvironment.getApplication().getSharedPreferences("speech", Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    private fun bindField(pkg: String?, id: Int, inputType: Int = InputType.TYPE_CLASS_TEXT): EditorInfo {
        val info = EditorInfo().apply {
            packageName = pkg
            fieldId = id
            this.inputType = inputType
            initialSelStart = 0; initialSelEnd = 0
        }
        setImsField("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        setImsField("mStartedInputConnection", ic)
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

    private fun currentFieldNumber(): Int {
        val field = HexKeyboard::class.java.getDeclaredField("field").apply { isAccessible = true }.get(ime) as DictationField
        return field.current
    }

    /** A fresh empty field, and the number a dictation spoken in it carries. */
    private fun freshField(): Int {
        ic.field.clear(); ic.selStart = 0; ic.selEnd = 0; ic.resetEdits()
        val info = bindField("com.example.notes", ++fieldId)
        showView(info)
        return currentFieldNumber()
    }

    private fun commit(text: String, heard: String, options: SpeechOptions, spokenIn: Int) {
        val commit = HexKeyboard::class.java.getDeclaredMethod(
            "commitSpeech", String::class.java, String::class.java, SpeechOptions::class.java, Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        commit.invoke(ime, text, heard, options, spokenIn)
        // MicCapture.complete always calls publish(Idle, null) right after insert(...).
        val status = HexKeyboard::class.java.getDeclaredMethod(
            "showStatus", SpeechPhase::class.java, String::class.java
        ).apply { isAccessible = true }
        status.invoke(ime, SpeechPhase.Idle, null)
        ShadowLooper.idleMainLooper()
    }

    private fun options(language: DictationLanguage, voiceEdit: Boolean, style: Style = Style.Polished) =
        SpeechOptions(style, language, clean = true, translate = false, voiceEdit = voiceEdit)

    /** A phrase as the speech package delivers it: the raw words heard, and the text their normal cleanup and
     * styling wrote. */
    private fun dictate(heard: String, options: SpeechOptions, spokenIn: Int) =
        commit(SpokenText.format(heard, options), heard, options, spokenIn)

    private fun folded(text: String) = text.lowercase(Locale.ROOT).filter { it.isLetter() }

    /** Off: the phrase is typed, the text before it stays, and no delete, selection or Delete key happens. */
    private fun assertTypedAsText(phrase: String, prior: String, options: SpeechOptions, spokenIn: Int) {
        ic.resetEdits()
        dictate(phrase, options, spokenIn)
        assertTrue("off, the words are typed: $phrase", folded(ic.field.toString()).contains(folded(phrase)))
        assertTrue("off, the text before is untouched: $phrase", ic.field.toString().startsWith(prior))
        assertEquals("off, nothing is deleted: $phrase", 0, ic.deletes)
        assertEquals("off, nothing is selected: $phrase", 0, ic.selections)
        assertTrue("off, no Delete key is sent: $phrase", KeyEvent.KEYCODE_DEL !in ic.keys)
    }

    /** The phrases of VoiceCommands' table, English and French, as whole dictations. */
    private val englishPhrases = listOf(
        "delete the last word", "delete last word", "remove the last word", "erase the last word",
        "delete the last sentence", "delete last sentence", "remove the last sentence", "erase the last sentence",
        "delete that", "delete this",
        "undo that", "undo this",
        "select all", "select everything",
        "delete everything", "delete all", "erase everything", "remove everything")

    private val frenchPhrases = listOf(
        "efface le dernier mot", "supprime le dernier mot", "enlève le dernier mot",
        "effacer le dernier mot", "supprimer le dernier mot",
        "efface la dernière phrase", "supprime la dernière phrase", "enlève la dernière phrase",
        "effacer la dernière phrase", "supprimer la dernière phrase",
        "efface ça", "supprime ça", "efface cela",
        "annule ça", "annule cela",
        "tout sélectionner", "sélectionne tout", "selectionne tout",
        "efface tout", "supprime tout", "effacer tout", "supprimer tout", "enlève tout")

    @Test fun offTypesEveryEnglishPhraseAsTextAndNeverDeletesOrSelects() {
        val options = options(DictationLanguage.English, voiceEdit = false)
        for (phrase in englishPhrases) {
            val spokenIn = freshField()
            commit("Hello world.", "Hello world.", options, spokenIn)
            assertTypedAsText(phrase, ic.field.toString(), options, spokenIn)
        }
    }

    @Test fun offTypesEveryFrenchPhraseAsTextAndNeverDeletesOrSelects() {
        val options = options(DictationLanguage.French, voiceEdit = false)
        for (phrase in frenchPhrases) {
            val spokenIn = freshField()
            commit("Bonjour.", "Bonjour.", options, spokenIn)
            assertTypedAsText(phrase, ic.field.toString(), options, spokenIn)
        }
    }

    @Test fun offTypesThePhrasesInVerbatimToo() {
        val options = options(DictationLanguage.English, voiceEdit = false, style = Style.Verbatim)
        val spokenIn = freshField()
        commit("Hello world.", "Hello world.", options, spokenIn)
        assertTypedAsText("delete that", ic.field.toString(), options, spokenIn)
        assertTypedAsText("select all", ic.field.toString(), options, spokenIn)
    }

    @Test fun onRunsTheCommandsAsBefore() {
        val options = options(DictationLanguage.English, voiceEdit = true)
        val spokenIn = freshField()
        commit("Hello world.", "Hello world.", options, spokenIn)
        assertEquals("Hello world.", ic.field.toString())
        ic.resetEdits()
        dictate("delete that", options, spokenIn)
        assertEquals("on, the command runs and its words are not typed", "", ic.field.toString())
        assertTrue("on, the command deleted", ic.deletes > 0)

        val spokenIn2 = freshField()
        commit("Hello world.", "Hello world.", options, spokenIn2)
        ic.resetEdits()
        dictate("select all", options, spokenIn2)
        assertEquals("on, select all leaves the text", "Hello world.", ic.field.toString())
        assertEquals("on, select all selects the whole field", 1, ic.selections)
        assertEquals(0, ic.selStart)
        assertEquals("Hello world.".length, ic.selEnd)
    }

    @Test fun turningItOffAppliesToTheNextDictationOnTheSameKeyboard() {
        val speech = SpeechPreferences(ime)
        speech.language = DictationLanguage.English
        val spokenIn = freshField()

        // Nothing stored: on, and the command runs.
        var options = speech.options(null)
        assertTrue(options.voiceEdit)
        commit("Hello world.", "Hello world.", options, spokenIn)
        dictate("delete that", options, spokenIn)
        assertEquals("", ic.field.toString())

        // Off: the next dictation reads the new value together with its other options, no restart.
        speech.voiceEdit = false
        options = speech.options(null)
        assertFalse(options.voiceEdit)
        commit("Hello world.", "Hello world.", options, spokenIn)
        assertTypedAsText("delete that", ic.field.toString(), options, spokenIn)

        // On again, still the same keyboard.
        speech.voiceEdit = true
        options = speech.options(null)
        val spokenIn2 = freshField()
        commit("Hello world.", "Hello world.", options, spokenIn2)
        ic.resetEdits()
        dictate("delete that", options, spokenIn2)
        assertEquals("on again, the command runs", "", ic.field.toString())
    }
}
