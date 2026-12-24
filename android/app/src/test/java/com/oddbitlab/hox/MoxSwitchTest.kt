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
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.ModelStorage
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechModelKind
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.activeSpeechModel
import com.oddbitlab.hox.speech.canDictateNow
import com.oddbitlab.hox.speech.installFakeModel
import com.oddbitlab.hox.speech.installFakeMox
import com.oddbitlab.hox.speech.tinyBundledOverride
import com.oddbitlab.hox.update.UpdateCenter
import java.io.File
import java.io.RandomAccessFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadows.ShadowAudioRecord
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers

/** Mox switched off stays on the phone, and every place that dictates behaves as if it was not chosen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoxSwitchTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val moxOff get() = context.getString(R.string.keyboard_hint_mox_off)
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
        CustomModels.list(context).forEach { CustomModels.delete(context, it.id) }
        SpeechPreferences(context).mox = true
        ShadowAudioRecord.clearSource()
    }

    private fun <T> field(owner: Any, name: String): T = ReflectionHelpers.getField(owner, name)
    private fun phase(owner: Any) = field<MicCapture>(owner, "capture").phase
    private fun installSmall() = RandomAccessFile(small, "rw").use { it.setLength(190_085_487L) }
    private fun recording(owner: Any) = phase(owner) == SpeechPhase.Opening || phase(owner) == SpeechPhase.Listening

    private fun offMox() {
        installFakeMox(context)
        Mox.setOn(context, false)
    }

    @Test fun offGivesNoModelAndKeepsTheChoice() {
        val mox = installFakeMox(context)
        assertEquals(mox.id, CustomModels.selected(context)?.id)
        assertTrue(canDictateNow(context))

        Mox.setOn(context, false)
        assertNull(CustomModels.selected(context))
        assertFalse(canDictateNow(context))
        assertEquals("the stored choice is kept", mox.id, CustomModels.chosen(context)?.id)
        assertTrue("the file stays", mox.file(context).isFile)
        assertEquals(R.string.keyboard_hint_mox_off, com.oddbitlab.hox.speech.noModelNote(context))

        Mox.setOn(context, true)
        assertEquals(mox.id, CustomModels.selected(context)?.id)
        assertTrue(canDictateNow(context))
    }

    @Test fun aDictationInProgressKeepsItsOwnAnswer() {
        val mox = installFakeMox(context)
        val started = SpeechPreferences(context).options(null)
        Mox.setOn(context, false)
        assertEquals(mox.id, CustomModels.selected(context, started.mox)?.id)
        assertNull(CustomModels.selected(context, SpeechPreferences(context).options(null).mox))
    }

    @Test fun offWithWhisperSmallThereUsesIt() {
        offMox()
        installSmall()
        assertTrue(canDictateNow(context))
        assertEquals(SpeechModelKind.WhisperSmall,
            activeSpeechModel(CustomModels.selected(context)?.id, false, false, true, false).kind)
    }

    @Test fun anotherImportedModelIsNotTouchedByTheSwitch() {
        installFakeMox(context)
        val other = installFakeModel(context, "other.gguf", "nano")
        Mox.setOn(context, false)
        assertEquals(other.id, CustomModels.selected(context)?.id)
        assertFalse("choosing another model leaves the switch alone", SpeechPreferences(context).mox)
        assertTrue(canDictateNow(context))
    }

    @Test fun moxDownloadTurnsItOnAndSelectsTheFileAlreadyThere() {
        val mox = installFakeMox(context)
        CustomModels.select(context, null)
        Mox.setOn(context, false)
        Mox.forgetAnswer()
        assertNull(Mox.download(context))
        assertTrue(SpeechPreferences(context).mox)
        assertEquals(mox.id, CustomModels.selected(context)?.id)
    }

    @Test fun moxOffIsInTheStorageListAsKeptNotAsLeftOver() {
        offMox()
        val stored = ModelStorage.list(context, activeSpeechModel(null, false, false, false, false))
        val mox = stored.single { it.custom }
        assertTrue(mox.kept)
        assertTrue(ModelStorage.inactive(stored).none { it.id == mox.id })
    }

    @Test fun anUpdateIsOfferedOnlyToSomebodyWhoHasMoxAndUsesIt() {
        val offers = UpdateCenter::class.java.getDeclaredField("latestModelOffer").apply { isAccessible = true }
        offers.set(UpdateCenter, UpdateFixtures.modelOffer)
        try {
            UpdateCenter.moxChanged(context)
            assertNull("no Mox on the phone", UpdateCenter.state.modelOffer)
            installFakeMox(context)
            UpdateCenter.moxChanged(context)
            assertNotNull(UpdateCenter.state.modelOffer)
            Mox.setOn(context, false)
            assertNull("switched off", UpdateCenter.state.modelOffer)
            Mox.setOn(context, true)
            assertNotNull(UpdateCenter.state.modelOffer)
        } finally {
            offers.set(UpdateCenter, null)
            UpdateCenter.setStateForTest(UpdateCenter.Snapshot())
        }
    }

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

    @Test fun theKeyboardKeySaysMoxIsOffAndWorksOnceItIsOn() {
        offMox()
        val ime = keyboard()
        try {
            assertFalse(ime.beginSpeech())
            assertEquals(SpeechPhase.Idle, phase(ime))
            assertEquals(moxOff, field<String>(field<Any>(field<KeyboardView>(ime, "view"), "strip"), "hint"))
            Mox.setOn(context, true)
            assertTrue(ime.beginSpeech())
        } finally { runCatching { ime.onDestroy() } }
    }

    @Test fun theVoiceBarSaysMoxIsOff() {
        offMox()
        val ime = keyboard()
        try {
            val bar = VoiceBarView(ime, tap = {}, cancel = {})
            ReflectionHelpers.setField(ime, "bar", bar)
            ReflectionHelpers.callInstanceMethod<Unit>(ime, "beginVoice")
            assertEquals(SpeechPhase.Idle, phase(ime))
            assertEquals(moxOff, field<android.widget.TextView>(bar, "statusText").text.toString())
        } finally { runCatching { ime.onDestroy() } }
    }

    @Test fun theQuickSettingsSheetSaysMoxIsOff() {
        offMox()
        QuickDictation.setEnabled(context, true)
        val controller = Robolectric.buildActivity(QuickDictationActivity::class.java).create()
        try {
            val sheet = controller.get()
            assertEquals(SpeechPhase.Idle, phase(sheet))
            assertEquals(moxOff, ReflectionHelpers.callInstanceMethod<String?>(sheet, "getNote"))
            installSmall()
            ReflectionHelpers.callInstanceMethod<Unit>(sheet, "primary")
            assertTrue(recording(sheet))
        } finally { controller.destroy() }
    }

    @Test fun homeDictateSaysMoxIsOff() {
        offMox()
        val controller = Robolectric.buildActivity(MainActivity::class.java).create()
        try {
            val home = controller.get()
            ReflectionHelpers.callInstanceMethod<Unit>(home, "dictate")
            assertEquals(SpeechPhase.Idle, phase(home))
            assertEquals(moxOff, ReflectionHelpers.callInstanceMethod<String?>(home, "getNotice"))
        } finally { controller.destroy() }
    }

    @Test fun anAppsSpeechRequestSaysMoxIsOff() {
        offMox()
        SpeechRequests.setEnabled(context, true)
        val controller = Robolectric.buildActivity(SpeechRequestActivity::class.java).create()
        try {
            val sheet = controller.get()
            assertEquals(SpeechPhase.Idle, phase(sheet))
            assertEquals(moxOff, field<android.widget.TextView>(field<Any>(sheet, "bar"), "statusText").text.toString())
        } finally { controller.destroy() }
    }

    @Test fun theSpeechRecognizerAnswersWithItsErrorWhileMoxIsOff() {
        offMox()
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
        service.onDestroy()
    }
}
