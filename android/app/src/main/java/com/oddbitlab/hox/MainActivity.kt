package com.oddbitlab.hox

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.keyboard.Screenshots
import com.oddbitlab.hox.keyboard.speechNote
import com.oddbitlab.hox.speech.DictationPlace
import com.oddbitlab.hox.speech.LocalSpeech
import com.oddbitlab.hox.speech.MicCapture
import com.oddbitlab.hox.speech.ModelChoiceStore
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechModel
import com.oddbitlab.hox.speech.SpeechPhase
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.keepAwake
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.updates.Updates
import kotlinx.coroutines.delay

internal data class Setup(val mic: Boolean = false, val enabled: Boolean = false, val chosen: Boolean = false,
                         val micNeedsSettings: Boolean = false) {
    val ready get() = mic && enabled && chosen
}

class MainActivity : ComponentActivity() {
    companion object {
        /** The keyboard's Settings tool opens Hox on this page, not Home: [PAGE_KEYBOARD] names it. */
        const val EXTRA_PAGE = "com.oddbitlab.hox.extra.page"
        const val PAGE_KEYBOARD = "keyboard"
        /** The Clipboard panel's screenshot hint opens Settings › Clipboard. */
        const val PAGE_CLIPBOARD = "clipboard"
        /** The keyboard's "Speed test done" line opens Labs › Diagnostics. */
        const val PAGE_DIAGNOSTICS = "diagnostics"
        private const val KEY_SETUP_STEP = "setup_step"
        private const val KEY_PHOTOS_DENIED = "photos_denied"
    }
    private val prefs by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val setupStore by lazy { SetupProgressStore(this) }
    private val imm by lazy { getSystemService(InputMethodManager::class.java) }
    private var setup by mutableStateOf(Setup())
    private var setupSnapshot by mutableStateOf(SetupSnapshot())
    private var setupStep by mutableStateOf(SetupStep.Welcome)
    private var autoAdvancingStep by mutableStateOf<SetupStep?>(null)
    private var photosDenied by mutableStateOf(false)
    private var layoutRevision by mutableIntStateOf(0)
    private var page by mutableIntStateOf(1)
    private val speech by lazy { SpeechPreferences(this) }
    private val typing by lazy { TypingPreferences(this) }
    private var phase by mutableStateOf(SpeechPhase.Idle)
    private var transcript by mutableStateOf("")
    private var notice by mutableStateOf<String?>(null)
    /** Enable was tapped: back from Android's keyboard list with Hox on, the keyboard picker opens by itself. Kept in
     * preferences, so it still does when Android ended Hox's process while its list was open. */
    private var enabling: Boolean
        get() = prefs.getBoolean("enabling", false)
        set(value) { prefs.edit().putBoolean("enabling", value).apply() }
    private lateinit var capture: MicCapture
    private val changed = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshAndCheckAutoAdvance()
    }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshAndCheckAutoAdvance()
    }
    private val photosPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refresh()
        photosDenied = !granted && setupSnapshot.photosAccess == ScreenshotRules.Access.None
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        capture = MicCapture(applicationContext, LocalSpeech(applicationContext), DictationPlace.Home,
            // Home's Dictate bar too: onStop cancels, so the screen mustn't sleep mid-dictation.
            update = { next, reason -> phase = next; notice = speechNote(reason); window.keepAwake(next) },
            meter = {}, insert = { text, _, _, _ -> transcript = text })
        if (!prefs.contains("page")) {
            val info = packageManager.getPackageInfo(packageName, 0)
            WhatsNewStore(this).noteCurrent(info.longVersionCode)
        }
        page = prefs.getInt("page", 1).coerceIn(1, 3)
        // The keyboard's Settings tool opens Hox on its Keyboard page for the launch that carried the extra.
        // The task keeps its base intent, so a Recents relaunch still carries it: a restored or history
        // launch ignores it.
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        val startPage = if (savedInstanceState == null && !fromHistory) intent.getStringExtra(EXTRA_PAGE) else null
        intent.removeExtra(EXTRA_PAGE)
        // Debug builds only: am start --ez feedback_drop_first_response true loses Send feedback's first answer, to
        // show that the retry, with the same Idempotency-Key, gets the same issue back.
        if (BuildConfig.DEBUG) com.oddbitlab.hox.feedback.Feedback.dropFirstResponse = intent.getBooleanExtra("feedback_drop_first_response", false)
        // Debug builds only: am start --es cpu_capacity 300,300,1024,1024 (right after a force-stop, before any dictation)
        // rates the cores as given, so an emulator, which the kernel doesn't rate, keeps dictation's threads pinned.
        if (BuildConfig.DEBUG) intent.getStringExtra("cpu_capacity")?.let { given ->
            SpeechModel.capacityOverride = given.split(',').map { it.trim().toIntOrNull() }
        }
        // The same for cpufreq maximums in kHz: --es cpu_max_freq 1500000,1500000,2400000,2400000.
        if (BuildConfig.DEBUG) intent.getStringExtra("cpu_max_freq")?.let { given ->
            SpeechModel.maxFrequencyOverride = given.split(',').map { it.trim().toLongOrNull() }
        }
        for (name in listOf(Settings.Secure.DEFAULT_INPUT_METHOD, Settings.Secure.ENABLED_INPUT_METHODS))
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(name), false, changed)
        refresh()
        val restoredStep = savedInstanceState?.getString(KEY_SETUP_STEP)?.let { name ->
            runCatching { SetupStep.valueOf(name) }.getOrNull()
        }
        photosDenied = savedInstanceState?.getBoolean(KEY_PHOTOS_DENIED, false) ?: false
        setupStep = restoredStep ?: setupStore.awaitingStep ?: setupSnapshot.firstUnfinished ?: SetupStep.Try
        ModelStore.small.refresh(this)
        ModelStore.english.refresh(this)
        setContent {
            HexTheme {
                val inSetup = shouldLaunchSetup(page)
                BackHandler(inSetup && previousSetupStep(setupStep) != null) {
                    goBackInSetup()
                }
                val model = ModelStore.small.state.collectAsState().value
                val transfer = ModelImportJob.state.collectAsState().value
                LaunchedEffect(transfer) {
                    if (transfer is ModelImportJob.State.Done || transfer is ModelImportJob.State.Cancelled ||
                        transfer is ModelImportJob.State.Failed) {
                        refresh()
                    }
                }
                LaunchedEffect(autoAdvancingStep) {
                    val step = autoAdvancingStep ?: return@LaunchedEffect
                    delay(650)
                    if (autoAdvancingStep == step && setupStep == step && shouldLaunchSetup(page)) {
                        autoAdvancingStep = null
                        advance(step, skipped = false)
                    }
                }
                if (inSetup) {
                    val partialMox = remember(transfer) { Mox.partialBytes(this@MainActivity) }
                    val selectedLayout = remember(layoutRevision) {
                        setupSelectedLayout(typing.layout, typing.arabicLayout)
                    }
                    val clipboardInPasswords = remember(layoutRevision) { typing.clipboardInPasswords }
                    val arabicLayout = remember(layoutRevision) { typing.arabicLayout }
                    SetupFlowScreen(
                        step = setupStep,
                        snapshot = setupSnapshot,
                        selectedLayout = selectedLayout,
                        arabicLayout = arabicLayout,
                        clipboardInPasswords = clipboardInPasswords,
                        photosDenied = photosDenied,
                        transfer = transfer,
                        partialMoxBytes = partialMox,
                        autoAdvancing = autoAdvancingStep == setupStep,
                        onBack = if (previousSetupStep(setupStep) != null) ::goBackInSetup else null,
                        accept = {
                            val info = packageManager.getPackageInfo(packageName, 0)
                            setupStore.acceptNotice(info.longVersionCode, info.versionName ?: "")
                            advance(SetupStep.Welcome, skipped = false)
                        },
                        microphone = ::askForMic,
                        openMicSettings = ::openMicSettings,
                        enableKeyboard = {
                            setupStore.awaitingStep = SetupStep.Keyboard
                            enabling = true
                            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        },
                        chooseKeyboard = {
                            setupStore.awaitingStep = SetupStep.Keyboard
                            imm.showInputMethodPicker()
                        },
                        chooseLayout = { spoken: Spoken? ->
                            typing.layout = spoken
                            layoutRevision++
                        },
                        requestPhotos = {
                            photosDenied = false
                            photosPermission.launch(ScreenshotRules.permissionFor(Build.VERSION.SDK_INT))
                        },
                        setClipboardInPasswords = { enabled ->
                            typing.clipboardInPasswords = enabled
                            layoutRevision++
                        },
                        downloadMox = { Mox.download(this); refresh() },
                        mobileData = { ModelImportJob.useMobileData(this) },
                        cancelMox = { ModelImportJob.cancel(); refresh() },
                        done = { advance(it, skipped = false) },
                        skip = { advance(it, skipped = true) },
                    )
                } else HexSettings(setup, speech, typing, model, ::modelRowAction,
                    phase, transcript, notice, ::dictate, { capture.cancel(sound = true) }, { transcript = "" }, { go(it) },
                    { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                    startPage = startPage)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SETUP_STEP, setupStep.name)
        outState.putBoolean(KEY_PHOTOS_DENIED, photosDenied)
    }

    private fun goBackInSetup() {
        val prev = previousSetupStep(setupStep) ?: return
        autoAdvancingStep = null
        setupStore.awaitingStep = null
        setupStep = prev
    }

    private fun dictate() {
        when (phase) {
            SpeechPhase.Idle -> if (setup.mic) {
                transcript = ""; capture.start(speech.options(null))
            } else askForMic()
            SpeechPhase.Opening, SpeechPhase.Listening -> capture.finish()
            SpeechPhase.Transcribing -> Unit
        }
    }
    /** The speech model row's action: Download or Try again, or, while it waits for Wi-Fi, the download on mobile data. */
    private fun modelRowAction() {
        if (ModelStore.small.state.value == ModelStore.State.WaitingForWifi) ModelStore.small.useMobileData(this)
        else ModelStore.small.download(this)
    }
    private fun go(target: Int) {
        val next = target.coerceIn(1, 3)
        if (next == 1) {
            refresh()
            autoAdvancingStep = null
            setupStore.awaitingStep = null
            setupStep = setupSnapshot.firstUnfinished ?: SetupStep.Welcome
        }
        if (page == 3 && next != 3) { capture.cancel(); transcript = "" }
        page = next
        prefs.edit().putInt("page", next).apply()
    }
    private fun finishSetup() {
        autoAdvancingStep = null
        setupStore.awaitingStep = null
        go(3)
    }

    private fun advance(step: SetupStep, skipped: Boolean) {
        autoAdvancingStep = null
        if (setupStore.awaitingStep == step) setupStore.awaitingStep = null
        if (skipped) setupStore.markSkipped(step)
        else if (step == SetupStep.KeyboardLayout || step == SetupStep.PhotosClipboard || step == SetupStep.Try) {
            setupStore.markDone(step)
        }
        refresh()
        val adjusted = if (skipped) setupSnapshot.copy(skipped = setupSnapshot.skipped + step)
            else setupSnapshot.copy(manualDone = setupSnapshot.manualDone + step)
        val next = nextSetupStep(adjusted, step)
        if (next == null) finishSetup() else setupStep = next
    }

    private fun refresh() {
        val id = imm.enabledInputMethodList.firstOrNull { it.packageName == packageName }?.id
        val selected = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val granted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted && prefs.getBoolean("asked", false)) prefs.edit().remove("asked").apply()
        val needsSettings = prefs.getBoolean("asked", false) && !granted &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        val photos = Screenshots.access(this)
        if (photos != ScreenshotRules.Access.None) photosDenied = false
        setup = Setup(granted, id != null, id != null && id == selected, needsSettings)
        setupSnapshot = setupStore.snapshot(
            microphone = granted,
            microphoneNeedsSettings = needsSettings,
            keyboardEnabled = id != null,
            keyboardChosen = id != null && id == selected,
            moxInstalled = Mox.installed(this) != null,
            photosAccess = photos,
        )
    }

    private fun refreshAndCheckAutoAdvance() {
        val step = setupStep
        val wasComplete = setupSnapshot.complete(step)
        refresh()
        if (!shouldLaunchSetup(page)) return
        val awaiting = setupStore.awaitingStep
        val isComplete = setupSnapshot.complete(step)
        if (shouldAutoAdvanceSetup(step, wasComplete, isComplete, awaiting)) {
            setupStore.awaitingStep = null
            autoAdvancingStep = step
        }
    }

    private fun askForMic() {
        setupStore.awaitingStep = SetupStep.Microphone
        if (setup.micNeedsSettings) openAppSettings()
        else {
            prefs.edit().putBoolean("asked", true).apply()
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun openMicSettings() {
        setupStore.awaitingStep = SetupStep.Microphone
        openAppSettings()
    }

    private fun openAppSettings() =
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))

    override fun onResume() {
        super.onResume()
        refreshAndCheckAutoAdvance()
        Updates.appOpened(this)
        // Labs › Pick the English model for this phone acts here, on a Hox screen, never from the keyboard.
        ModelChoiceStore(this).opened()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        refreshAndCheckAutoAdvance()
        // Android asks for two steps (turn Hox on, then pick it); this saves the second tap. Android only shows
        // the picker to the window it already treats as focused, which it learns just after this call.
        if (enabling && shouldLaunchSetup(page)) {
            enabling = false
            if (setup.enabled && !setup.chosen) window.decorView.postDelayed({
                if (hasWindowFocus() && shouldLaunchSetup(page) && !setup.chosen) imm.showInputMethodPicker()
            }, 300)
        }
    }
    override fun onStop() { capture.cancel(); super.onStop() }
    override fun onDestroy() { capture.close(); contentResolver.unregisterContentObserver(changed); super.onDestroy() }
}
