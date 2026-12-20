package com.oddbitlab.hox.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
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

/** Copies made in a field that asked for privacy never enter Clipboard history: a password field, or one that
 * asks not to be learned from (IME_FLAG_NO_PERSONALIZED_LEARNING, a browser's private tab), whether Hox's
 * keyboard is shown in that field or closed a moment after Hox's own last such field. The text stays on the
 * system clipboard, so it can still be pasted right away; only Hox's history does not keep it. A copy made
 * while the keyboard is closed in another app cannot be attributed to any field and is kept unless the
 * copying app marks the clip sensitive. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardPrivateFieldTest {
    private lateinit var ime: HexKeyboard
    private val context get() = RuntimeEnvironment.getApplication()
    private val clipboard get() = context.getSystemService(ClipboardManager::class.java)
    private val historyFile get() = File(context.noBackupFilesDir, "clipboard-history.json")

    @Before fun keyboard() {
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        ClipboardOffer.clear(context)
        ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        ime.setClipboardHistory(false)
        ime.setClipboardHistory(true)
        // The setting was just turned on: only copies made after this moment count.
        Thread.sleep(5)
    }

    @After fun reset() {
        runCatching { ime.onDestroy() }
        ClipboardHistory.deleteAll(context)
        ClipboardHistory.flush()
        ClipboardOffer.clear(context)
    }

    @Test fun aCopyMadeWhileAFieldThatAsksNotToBeLearnedFromIsOpenIsNotKept() {
        showField(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        copy("private tab text")
        assertNotKept("private tab text")
    }

    @Test fun aCopyMadeWhileAPasswordFieldIsOpenIsNotKept() {
        showField(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        copy("password field text")
        assertNotKept("password field text")
    }

    @Test fun aCopyMadeWhileAnOrdinaryFieldIsOpenIsKept() {
        showField()
        copy("ordinary text")
        ClipboardHistory.flush()
        assertEquals("ordinary text", ClipboardHistory.items(ime).firstOrNull()?.text)
        assertTrue("written to disk", historyFile.isFile && historyFile.readText().contains("ordinary text"))
    }

    @Test fun aCopyMadeRightAfterHoxsOwnPasswordFieldClosedIsNotKept() {
        showField(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        hideKeyboard()
        copy("password echo")
        assertNotKept("password echo")
    }

    @Test fun aCopyMadeRightAfterHoxsOwnNoLearningFieldClosedIsNotKept() {
        showField(imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        hideKeyboard()
        copy("private tab echo")
        assertNotKept("private tab echo")
    }

    @Test fun aCopyMadeInANewOrdinaryFieldAfterAPasswordFieldIsKept() {
        showField(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        hideKeyboard()
        showField()
        copy("ordinary after password")
        ClipboardHistory.flush()
        assertEquals("ordinary after password", ClipboardHistory.items(ime).firstOrNull()?.text)
    }

    @Test fun aCopyMadeLongAfterHoxsOwnPasswordFieldIsKept() {
        showField(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        hideKeyboard()
        // The moment has passed: the memory is set back beyond the window, as time would leave it.
        setPrivateFieldAt(System.currentTimeMillis() - ClipboardRules.PRIVATE_FIELD_WINDOW_MS - 1_000L)
        copy("long after password")
        ClipboardHistory.flush()
        assertEquals("long after password", ClipboardHistory.items(ime).firstOrNull()?.text)
    }

    private fun setPrivateFieldAt(value: Long) {
        HexKeyboard::class.java.getDeclaredField("privateFieldAt").apply { isAccessible = true }.setLong(ime, value)
    }

    /** Hox's keyboard shown in a field, as on a phone: the input starts, the window becomes visible, then the
     * input view starts (Android sets the decor visible before onStartInputView). */
    private fun showField(inputType: Int = InputType.TYPE_CLASS_TEXT, imeOptions: Int = 0) {
        val info = EditorInfo().apply {
            this.inputType = inputType
            this.imeOptions = imeOptions
            packageName = "example.field"
            fieldId = 1
        }
        ime.onStartInput(info, false)
        setImsField("mDecorViewVisible", true)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
    }

    /** The keyboard closes and the field session ends. */
    private fun hideKeyboard() {
        setImsField("mDecorViewVisible", false)
        ime.onFinishInputView(false)
        ime.onWindowHidden()
        ime.onFinishInput()
        ShadowLooper.idleMainLooper()
    }

    private fun setImsField(name: String, value: Any?) {
        InputMethodService::class.java.getDeclaredField(name).apply { isAccessible = true }.set(ime, value)
    }

    /** Android dates a copy with the wall clock; under Robolectric the framework reads a fake clock that starts at
     * 1970, so it is set to the real time first, as on a phone. */
    private fun copy(text: String) {
        Thread.sleep(5)
        SystemClock.setCurrentTimeMillis(System.currentTimeMillis())
        clipboard.setPrimaryClip(ClipData.newPlainText("example", text))
        ShadowLooper.idleMainLooper()
    }

    private fun assertNotKept(text: String) {
        ClipboardHistory.flush()
        assertTrue("kept in memory: $text", ClipboardHistory.items(ime).none { it.text == text })
        if (historyFile.isFile) assertFalse("written to disk: $text", historyFile.readText().contains(text))
    }
}
