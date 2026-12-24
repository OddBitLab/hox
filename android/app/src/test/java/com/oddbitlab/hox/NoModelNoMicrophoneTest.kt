package com.oddbitlab.hox

import android.Manifest
import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Binder
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.text.Editable
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputBinding
import android.widget.EditText
import com.oddbitlab.hox.keyboard.HexKeyboard
import com.oddbitlab.hox.keyboard.KeyboardView
import com.oddbitlab.hox.keyboard.VoiceBarView
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.tinyBundledOverride
import java.io.File
import java.io.RandomAccessFile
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** With no model that can write, nothing opens the microphone: each place says so instead, and a model that lands
 * later works at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NoModelNoMicrophoneTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val noModel get() = context.getString(R.string.keyboard_hint_no_model)
    private val small get() = File(context.noBackupFilesDir, ModelStore.small.fileName)

    @Before fun setUp() {
        tinyBundledOverride = false
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowAudioRecord.setSourceProvider {
            object : ShadowAudioRecord.AudioRecordSource {
                override fun readInShortArray(data: ShortArray, offset: Int, size: Int, blocking: Boolean): Int {
                    Thread.sleep(20)
                    return size
                }
            }
        }
    }

    @After fun tearDown() {
        tinyBundledOverride = null
        small.delete()
        ShadowAudioRecord.clearSource()
    }

    private fun <T> field(owner: Any, name: String): T = ReflectionHelpers.getField(owner, name)
    private fun phase(owner: Any) = field<MicCapture>(owner, "capture").phase
    private fun installSmall() = RandomAccessFile(small, "rw").use { it.setLength(190_085_487L) }
    private fun recording(owner: Any) = phase(owner) == SpeechPhase.Opening || phase(owner) == SpeechPhase.Listening

    private fun keyboard(): HexKeyboard {
        val ime = Robolectric.buildService(HexKeyboard::class.java).create().get()
        val edit = EditText(ime)
        val ic = object : BaseInputConnection(edit, true) {
            override fun getEditable(): Editable = edit.text
        }
        val info = EditorInfo().apply {
            packageName = "com.example.notes"
            fieldId = 1
            inputType = InputType.TYPE_CLASS_TEXT
        }
        fun set(name: String, value: Any) = ReflectionHelpers.setField(InputMethodService::class.java, ime, name, value)
        set("mInputBinding", InputBinding(ic, Binder(), 0, 0))
        set("mStartedInputConnection", ic)
        set("mInputEditorInfo", info)
        set("mInputStarted", true)
        set("mDecorViewVisible", true)
        ime.onStartInput(info, false)
        ime.onStartInputView(info, false)
        ShadowLooper.idleMainLooper()
        return ime
    }

    @Test fun theKeyboardKeySaysSoAndAModelThatLandsLaterWorksAtOnce() {
        val ime = keyboard()
        try {
            assertFalse(ime.beginSpeech())
            assertEquals(SpeechPhase.Idle, phase(ime))
            assertEquals(noModel, field<Any>(field<KeyboardView>(ime, "view"), "strip").let { field<String>(it, "hint") })

            installSmall()
            assertTrue("the same keyboard dictates once the model is there", ime.beginSpeech())
            assertTrue(recording(ime))
        } finally { runCatching { ime.onDestroy() } }
    }

    @Test fun theVoiceBarSaysSo() {
        val ime = keyboard()
        try {
            val bar = VoiceBarView(ime, tap = {}, cancel = {})
            ReflectionHelpers.setField(ime, "bar", bar)
            ReflectionHelpers.callInstanceMethod<Unit>(ime, "beginVoice")
            assertEquals(SpeechPhase.Idle, phase(ime))
            assertEquals(noModel, field<android.widget.TextView>(bar, "statusText").text.toString())
        } finally { runCatching { ime.onDestroy() } }
    }

    @Test fun theQuickSettingsSheetSaysSo() {
        QuickDictation.setEnabled(context, true)
        val controller = Robolectric.buildActivity(QuickDictationActivity::class.java).create()
        try {
            val sheet = controller.get()
            assertEquals(SpeechPhase.Idle, phase(sheet))
            assertEquals(noModel, ReflectionHelpers.callInstanceMethod<String?>(sheet, "getNote"))
            installSmall()
            ReflectionHelpers.callInstanceMethod<Unit>(sheet, "primary")
            assertTrue(recording(sheet))
        } finally { controller.destroy() }
    }

    @Test fun homeSaysSo() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val home = controller.get()
            ReflectionHelpers.callInstanceMethod<Unit>(home, "dictate")
            assertEquals(SpeechPhase.Idle, phase(home))
            assertEquals(noModel, ReflectionHelpers.callInstanceMethod<String?>(home, "getNotice"))
        } finally { controller.destroy() }
    }

    @Test fun anAppsSpeechRequestSaysSo() {
        SpeechRequests.setEnabled(context, true)
        val controller = Robolectric.buildActivity(SpeechRequestActivity::class.java).create()
        try {
            val sheet = controller.get()
            assertEquals(SpeechPhase.Idle, phase(sheet))
            assertEquals(noModel, field<android.widget.TextView>(field<Any>(sheet, "bar"), "statusText").text.toString())
        } finally { controller.destroy() }
    }

    @Test fun theSpeechRecognizerAnswersWithItsError() {
        SpeechRecognizerLab.setEnabled(context, true)
        val service = Robolectric.buildService(HexRecognitionService::class.java).create().get()
        val errors = ArrayList<Int>()
        val listener = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader,
            arrayOf(Class.forName("android.speech.IRecognitionListener"))) { _, method, args ->
            if (method.name == "onError") errors += args[0] as Int
            null
        }
        val callback = RecognitionService.Callback::class.java.declaredConstructors.first { it.parameterCount in 2..3 }
            .apply { isAccessible = true }
        val given = if (callback.parameterCount == 3) callback.newInstance(service, listener, context.attributionSource)
            else callback.newInstance(service, listener)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onStartListening",
            ReflectionHelpers.ClassParameter.from(android.content.Intent::class.java, android.content.Intent()),
            ReflectionHelpers.ClassParameter.from(RecognitionService.Callback::class.java, given))
        assertEquals(listOf(SpeechRecognizer.ERROR_CLIENT), errors)
        assertEquals(SpeechPhase.Idle, phase(service))
        service.onDestroy()
    }
}
