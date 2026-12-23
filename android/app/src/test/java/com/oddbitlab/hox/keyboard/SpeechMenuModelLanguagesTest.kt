package com.oddbitlab.hox.keyboard

import android.content.Context
import android.view.View
import android.view.ViewGroup
import java.io.File
import java.io.RandomAccessFile
import org.json.JSONArray
import org.json.JSONObject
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
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPreferences

/** The Hox menu's Language page offers only what the chosen custom model writes, as Settings' Language page does:
 * a saved language the model cannot write stays listed, and with no custom model every language is offered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SpeechMenuModelLanguagesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private var ime: HexKeyboard? = null

    @Before fun reset() {
        context.getSharedPreferences("customModels", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.noBackupFilesDir, "custom-models").deleteRecursively()
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
    }

    @After fun clean() {
        runCatching { ime?.onDestroy() }
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
        context.getSharedPreferences("customModels", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("speech", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.noBackupFilesDir, "custom-models").deleteRecursively()
    }

    /** A custom model in the manifest, its file present at the recorded size, selected for dictation. */
    private fun seedModel(languages: List<String>, sha256: String = "abc", size: Long = 1234) {
        val dir = File(context.noBackupFilesDir, "custom-models")
        dir.mkdirs()
        RandomAccessFile(File(dir, "custom-test.gguf"), "rw").setLength(size)
        val item = JSONObject()
            .put("id", "custom-test").put("name", "test").put("variant", "cohere-transcribe-2.0-nano")
            .put("size", size).put("sha256", sha256).put("fileName", "custom-test.gguf")
            .put("languages", JSONArray(languages))
        context.getSharedPreferences("customModels", Context.MODE_PRIVATE).edit()
            .putString("models", JSONArray().put(item).toString())
            .putString("selected", "custom-test")
            .commit()
    }

    private fun rowsOf(menu: SpeechMenu): List<View> {
        val body = SpeechMenu::class.java.getDeclaredField("body").apply { isAccessible = true }
            .get(menu) as ViewGroup
        return (0 until body.childCount).map { body.getChildAt(it) }
    }

    private fun languageRows(): List<View> {
        val menu = SpeechMenu(ime!!, ime!!, title = {}, close = {})
        menu.language()
        return rowsOf(menu)
    }

    @Test fun theMenuOffersOnlyWhatTheChosenModelWrites() {
        seedModel(listOf("en", "fr"))
        val rows = languageRows()
        val descriptions = rows.map { it.contentDescription?.toString().orEmpty() }
        assertEquals("Automatic plus the two languages the model writes", 3, rows.size)
        assertTrue("English is offered", descriptions.any { it.startsWith("English") })
        assertTrue("French is offered", descriptions.any { it.startsWith("Français") })
        assertFalse("German is not offered", descriptions.any { it.startsWith("Deutsch") })
        assertFalse("Italian is not offered", descriptions.any { it.startsWith("Italiano") })
    }

    @Test fun aSavedLanguageTheModelCannotWriteStaysListed() {
        seedModel(listOf("en", "fr"))
        SpeechPreferences(context).language = DictationLanguage.German
        val rows = languageRows()
        val german = rows.firstOrNull { it.contentDescription?.toString()?.startsWith("Deutsch") == true }
        assertTrue("the saved language stays listed", german != null)
        assertTrue("and reads as the current choice", german!!.isSelected)
    }

    @Test fun aSavedLanguageMoxCannotWriteIsMarked() {
        seedModel(listOf("en", "fr"), sha256 = Mox.SHA256, size = Mox.SIZE_BYTES)
        SpeechPreferences(context).language = DictationLanguage.German
        val rows = languageRows()
        val german = rows.firstOrNull { it.contentDescription?.toString()?.startsWith("Deutsch") == true }
        assertTrue("the saved language stays listed", german != null)
        assertTrue("and the mark names what Mox cannot write",
            german!!.contentDescription.toString().contains("Mox can’t write this language"))
    }

    @Test fun withNoCustomModelEveryLanguageIsOffered() {
        val rows = languageRows()
        assertEquals("Automatic plus all thirteen languages", 1 + DictationLanguage.entries.size, rows.size)
    }

    @Test fun anImportThatRecordedNoLanguagesOffersEveryLanguage() {
        seedModel(emptyList())
        val rows = languageRows()
        assertEquals("Automatic plus all thirteen languages", 1 + DictationLanguage.entries.size, rows.size)
    }
}
