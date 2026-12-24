package com.oddbitlab.hox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.text.Editable
import android.text.InputType
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.KeyboardView
import com.oddbitlab.hox.speech.tinyBundledOverride
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** The strip's "No speech model yet" and microphone hints open Hox where that is fixed; no other hint has a tap. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StripHintTapTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val setupPrefs get() = app.getSharedPreferences("setup", Context.MODE_PRIVATE)

    @Before fun setUp() { tinyBundledOverride = false }
    @After fun tearDown() { tinyBundledOverride = null }

    private fun allowMicrophone() = Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
    private fun <T> field(owner: Any, name: String): T = ReflectionHelpers.getField(owner, name)

    private fun onHint(type: Int = InputType.TYPE_CLASS_TEXT, check: (TextView, KeyboardView) -> Unit) {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply { packageName = "com.example.notes"; fieldId = 1; inputType = type }
        fun set(name: String, value: Any) = ReflectionHelpers.setField(InputMethodService::class.java, ime, name, value)
        set("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        set("mStartedInputConnection", ic)
        set("mInputEditorInfo", info)
        set("mInputStarted", true)
        set("mDecorViewVisible", true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        try {
            val view = field<KeyboardView>(ime, "view")
            check(field(field<Any>(view, "strip"), "statusText"), view)
        } finally { runCatching { ime.onDestroy() } }
    }

    private fun TextView.role() = AccessibilityNodeInfo.obtain().also { onInitializeAccessibilityNodeInfo(it) }.className
    private fun opened() = Shadows.shadowOf(app).nextStartedActivity

    private fun opensOn(line: TextView, page: String) {
        assertTrue(line.isClickable)
        assertEquals(Button::class.java.name, line.role())
        line.performClick()
        val intent = opened()
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(page, intent.getStringExtra(MainActivity.EXTRA_PAGE))
    }

    private fun hasNoTap(line: TextView) {
        assertFalse(line.isClickable)
        assertNotEquals(Button::class.java.name, line.role())
        line.performClick()
        assertNull(opened())
    }

    @Test fun theModelHintOpensSpeechModels() {
        allowMicrophone()
        onHint { line, view ->
            assertEquals(app.getString(R.string.keyboard_hint_no_model), line.text.toString())
            opensOn(line, MainActivity.PAGE_SPEECH_MODELS)
            // The menu's title line is still its back button, and the hint works again after it.
            view.openMenu()
            line.performClick()
            assertNull(opened())
            view.closeMenu()
            opensOn(line, MainActivity.PAGE_SPEECH_MODELS)
        }
    }

    @Test fun theMicrophoneHintOpensThePermissionStep() = onHint { line, _ ->
        assertEquals(app.getString(R.string.keyboard_hint_microphone), line.text.toString())
        opensOn(line, MainActivity.PAGE_MICROPHONE)
    }

    /** With an item just copied in the strip: a tap on the Hox key says why it can't dictate, and the item comes back. */
    private fun answersOver(hint: Int, type: Int = InputType.TYPE_CLASS_TEXT, end: (KeyboardView) -> Unit) {
        val copied = com.oddbitlab.hox.keyboard.CopiedText("One two three", System.currentTimeMillis())
        try {
            onHint(type) { line, view ->
                ReflectionHelpers.setField(com.oddbitlab.hox.keyboard.ClipboardHistory, "loaded", listOf(copied))
                com.oddbitlab.hox.keyboard.ClipboardOffer.replace(app, copied)
                val strip = field<Any>(view, "strip")
                val item = field<android.view.View>(strip, "copyRow")
                field<HexKeyboard>(view, "ime").feedback.clipboardInPasswords = true
                view.status(com.oddbitlab.hox.speech.SpeechPhase.Idle, app.getString(hint))
                assertEquals("a hint nobody asked for waits", android.view.View.VISIBLE, item.visibility)
                assertEquals(android.view.View.GONE, line.visibility)
                field<android.view.View>(strip, "hexKey").performClick()
                assertEquals(app.getString(hint), line.text.toString())
                assertEquals(android.view.View.VISIBLE, line.visibility)
                assertEquals(android.view.View.GONE, item.visibility)
                end(view)
                assertEquals("the item is back", android.view.View.VISIBLE, item.visibility)
                assertEquals(android.view.View.GONE, line.visibility)
            }
        } finally {
            ReflectionHelpers.setField(com.oddbitlab.hox.keyboard.ClipboardHistory, "loaded", emptyList<Any>())
            com.oddbitlab.hox.keyboard.ClipboardOffer.clear(app)
        }
    }

    @Test fun aTapThatCannotDictateSaysWhyOverACopiedItem() {
        val later: (KeyboardView) -> Unit = { ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS) }
        answersOver(R.string.keyboard_hint_microphone, end = later)
        answersOver(R.string.keyboard_hint_password, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, later)
        allowMicrophone()
        answersOver(R.string.keyboard_hint_no_model, end = later)
        // The next hint of its own ends it too.
        answersOver(R.string.keyboard_hint_no_model) { it.status(com.oddbitlab.hox.speech.SpeechPhase.Idle, app.getString(R.string.keyboard_hint_no_model)) }
    }

    @Test fun anotherHintHasNoTap() {
        allowMicrophone()
        tinyBundledOverride = true
        onHint { line, _ -> hasNoTap(line) }
    }

    @Test fun aPasswordFieldHasNoTap() =
        onHint(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) { line, view ->
            hasNoTap(line)
            // Not even when a dictation's note says the same words there.
            view.status(com.oddbitlab.hox.speech.SpeechPhase.Idle, app.getString(R.string.keyboard_hint_microphone))
            hasNoTap(line)
        }

    private fun launched(page: String): MainActivity = Robolectric.buildActivity(MainActivity::class.java,
        Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_PAGE, page)).setup().get()
    private fun MainActivity.shown() = ReflectionHelpers.callInstanceMethod<Int>(this, "getPage")
    private fun MainActivity.step() = ReflectionHelpers.callInstanceMethod<SetupStep>(this, "getSetupStep")

    @Test fun hoxOpensOnTheMicrophoneStepAndAFinishedSetupStaysFinished() {
        setupPrefs.edit().putInt("page", 3).commit()
        val hox = launched(MainActivity.PAGE_MICROPHONE)
        assertEquals(1, hox.shown())
        assertEquals(SetupStep.Microphone, hox.step())
        assertEquals(3, setupPrefs.getInt("page", -1))
    }

    @Test fun anAllowedMicrophoneIsNotAskedAgain() {
        allowMicrophone()
        setupPrefs.edit().putInt("page", 3).commit()
        assertEquals(3, launched(MainActivity.PAGE_MICROPHONE).shown())
    }

    @Test fun speechModelsOpenDuringSetupWithoutEndingIt() {
        setupPrefs.edit().putInt("page", 1).putLong("noticeAcceptedVersionCode", 1L).commit()
        assertEquals(3, launched(MainActivity.PAGE_SPEECH_MODELS).shown())
        assertEquals(1, setupPrefs.getInt("page", -1))
    }

    @Test fun anUnreadNoticeComesFirst() {
        setupPrefs.edit().putInt("page", 1).commit()
        val hox = launched(MainActivity.PAGE_MICROPHONE)
        assertEquals(1, hox.shown())
        assertEquals(SetupStep.Welcome, hox.step())
    }
}
