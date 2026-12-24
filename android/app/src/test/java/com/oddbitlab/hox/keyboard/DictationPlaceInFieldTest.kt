package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A dictation against what surrounds it: the sentence going on after the cursor, and address and search fields. */
class DictationPlaceInFieldTest {

    private object NoPrefs : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = HashMap<String, Any?>()
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = false
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = this
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = this
            override fun clear() = this
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private class Field(before: String, private val rest: String) : KeyboardTextTarget {
        private var head = before
        val text get() = head + rest
        override val connected = true
        override fun before(length: Int) = head.takeLast(length)
        override fun after(length: Int) = rest.take(length)
        override fun selected() = ""
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String): Boolean { head += text; return true }
        override fun deleteBefore(length: Int): Boolean { head = head.dropLast(length); return true }
        override fun deleteCodePointsBefore(count: Int) = deleteBefore(count)
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int) = false
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {}
        override fun sendChord(code: Int, meta: Int) = false
    }

    private fun dictated(text: String, before: String = "", after: String = "", heard: String? = text,
                         type: Int = InputType.TYPE_CLASS_TEXT, action: Int = EditorInfo.IME_ACTION_UNSPECIFIED,
                         signature: Boolean = false): String {
        val field = Field(before, after)
        val engine = KeyboardEngine(field, TypingPreferences(NoPrefs), { Spoken.English }, { null }, { error("unused") },
            clock = { 0L })
        engine.startInput(EditorInfo().apply {
            inputType = type; imeOptions = action
            initialSelStart = before.length; initialSelEnd = before.length
        })
        assertTrue(engine.insertDictation(text, "en", signature, heard))
        return field.text
    }

    private val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    private val email = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    private val webEmail = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS

    @Test fun noFullStopWhereTheSentenceGoesOn() {
        assertEquals("I will be there tomorrow", dictated("Be there.", "I will ", " tomorrow"))
        assertEquals("I will be there tomorrow", dictated("Be there.", "I will ", "tomorrow"))
        assertEquals("Meet at noon 2 days later", dictated("At noon.", "Meet ", " 2 days later"))
    }

    @Test fun fullStopStaysWhereTheSentenceEnds() {
        assertEquals("I will be there. Then we go", dictated("Be there.", "I will ", " Then we go"))
        assertEquals("I will be there.\nand more", dictated("Be there.", "I will ", "\nand more"))
        assertEquals("I will be there.", dictated("Be there.", "I will "))
    }

    @Test fun otherMarksAndSpokenStopsStay() {
        assertEquals("I will be there? tomorrow", dictated("Be there?", "I will ", " tomorrow"))
        assertEquals("I will be there! tomorrow", dictated("Be there!", "I will ", " tomorrow"))
        assertEquals("I will be there... tomorrow", dictated("Be there...", "I will ", " tomorrow"))
        assertEquals("I will be there. tomorrow", dictated("Be there.", "I will ", " tomorrow", heard = "be there period"))
        assertEquals("I will be there. tomorrow", dictated("Be there.", "I will ", " tomorrow", heard = "Be there, full stop."))
        // The word stayed a word, so the dot after it is the formatter's.
        assertEquals("I will see the period tomorrow", dictated("The period.", "I will see ", " tomorrow"))
    }

    @Test fun addressFieldsTakeNoCapitalStopOrInnerSpace() {
        assertEquals("youtube.com", dictated("Youtube.com.", type = uri))
        assertEquals("www.youtube.com", dictated("Youtube.com.", "www.", type = uri))
        assertEquals("youtube.com", dictated(".com.", "youtube", type = uri))
        assertEquals("john@example.com", dictated("John@example.com.", type = email))
        assertEquals("john@example.com", dictated("@example.com.", "john", type = webEmail))
        assertEquals("johnDoe", dictated("Doe.", "john", type = email))
    }

    @Test fun addressFieldsKeepQuestionsWordsAndNames() {
        assertEquals("is it open?", dictated("Is it open?", type = uri))
        assertEquals("pizza and pasta", dictated("And pasta.", "pizza", type = uri))
        assertEquals("London", dictated("London.", type = uri))
    }

    @Test fun searchFieldsTakeNoFinalStopButKeepTheCapital() {
        assertEquals("Pizza near me", dictated("Pizza near me.", action = EditorInfo.IME_ACTION_SEARCH))
        assertEquals("Is it open?", dictated("Is it open?", action = EditorInfo.IME_ACTION_SEARCH))
        assertEquals("Pizza near me.",
            dictated("Pizza near me.", heard = "pizza near me period", action = EditorInfo.IME_ACTION_SEARCH))
    }

    @Test fun otherActionsKeepTheFullStop() {
        assertEquals("Pizza near me.", dictated("Pizza near me.", action = EditorInfo.IME_ACTION_SEND))
    }
}
