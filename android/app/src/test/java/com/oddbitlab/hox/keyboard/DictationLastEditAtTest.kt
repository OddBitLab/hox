package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** InsertDictation must update lastEditAt only after the commit actually succeeded. */
class DictationLastEditAtTest {
    private class MemoryPrefs : SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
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

    private class ToggleTarget(var accept: Boolean) : KeyboardTextTarget {
        override val connected = true
        override fun before(length: Int) = ""
        override fun after(length: Int) = ""
        override fun selected() = ""
        override fun capsMode(mask: Int) = 0
        override fun commit(text: String) = accept
        override fun typeKeys(text: String) = false
        override fun sendCharacters(text: String) = false
        override fun deleteBefore(length: Int) = false
        override fun deleteCodePointsBefore(count: Int) = false
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int) = false
        override fun performEditorAction(id: Int) = false
        override fun sendKey(code: Int) {}
    }

    @Test fun failedDictationCommitDoesNotAdvanceLastEditAt() {
        val target = ToggleTarget(accept = false)
        val engine = KeyboardEngine(target, TypingPreferences(MemoryPrefs()), { Spoken.English }, { null }, { error("unused") })
        engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
        assertEquals(0L, engine.lastEditAt)

        assertFalse(engine.insertDictation("Hello world.", "en"))
        assertEquals("Refused dictation must not update lastEditAt", 0L, engine.lastEditAt)

        target.accept = true
        assertTrue(engine.insertDictation("Hello world.", "en"))
        assertTrue("Successful dictation must update lastEditAt", engine.lastEditAt > 0L)
    }
}
