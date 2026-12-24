package com.oddbitlab.hox

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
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
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.noModelNote
import com.oddbitlab.hox.speech.CustomModels
import com.oddbitlab.hox.speech.canDictateNow
import com.oddbitlab.hox.speech.keepAwake
import com.oddbitlab.hox.speech.tinyBundled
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
        /** The strip's "No speech model yet" and microphone hints. */
        const val PAGE_SPEECH_MODELS = "speechModels"
        const val PAGE_MICROPHONE = "microphone"
        private const val KEY_SETUP_STEP = "setup_step"
        private const val KEY_START_PAGE = "start_page"
        private const val KEY_PAGE = "page"
        private const val KEY_TRANSCRIPT = "transcript"
    }
    private val prefs by lazy { getSharedPreferences("setup", MODE_PRIVATE) }
    private val setupStore by lazy { SetupProgressStore(this) }
    private val imm by lazy { getSystemService(InputMethodManager::class.java) }
    private var setup by mutableStateOf(Setup())
    private var setupSnapshot by mutableStateOf(SetupSnapshot())
    private var setupStep by mutableStateOf(SetupStep.Welcome)
    private var autoAdvancingStep by mutableStateOf<SetupStep?>(null)
    private var page by mutableIntStateOf(1)
    /** Tracks when onResume last refreshed so a cold open refreshes only once. */
    private val focusRefresh = FocusRefreshGate()
    private val speech by lazy { SpeechPreferences(this) }
    private val typing by lazy { TypingPreferences(this) }
    private var phase by mutableStateOf(SpeechPhase.Idle)
    private var transcript by mutableStateOf("")
    private var notice by mutableStateOf<String?>(null)
    /** The deep-linked page this launch carries, kept across recreations so the page it opened survives them. */
    private var startPage: String? = null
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

    /** Dark mode no longer recreates the screen, so the system bars' icons are coloured again for the new mode. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirstUseWarmUp.start(applicationContext)
        enableEdgeToEdge()
        com.oddbitlab.hox.speech.ModelStorage.cleanLeftoversAsync(applicationContext)
        capture = MicCapture(applicationContext, LocalSpeech(applicationContext), DictationPlace.Home,
            // Home's Dictate bar too: onStop ends the recording, so the screen mustn't sleep mid-dictation.
            update = { next, reason -> phase = next; notice = speechNote(reason); window.keepAwake(next) },
            meter = {}, insert = { text, _, _, _ -> transcript = text })
        val noSavedPage = !prefs.contains("page")
        if (noSavedPage) {
            val info = packageManager.getPackageInfo(packageName, 0)
            WhatsNewStore(this).noteCurrent(info.longVersionCode)
        }
        // The keyboard's Settings tool opens Hox on its Keyboard page for the launch that carried the extra.
        // The task keeps its base intent, so a Recents relaunch still carries it: a history launch ignores it,
        // and a recreation keeps the page its saved state carried.
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        startPage = if (fromHistory) null
            else savedInstanceState?.getString(KEY_START_PAGE) ?: intent.getStringExtra(EXTRA_PAGE)
        intent.removeExtra(EXTRA_PAGE)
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
        // The launch page: a recreation keeps the page it had; a cold launch opens Home once setup has
        // finished — saved, nothing left to finish, or never owed by an install with signs of prior use —
        // and setup only for a fresh install with steps left.
        val savedPage = prefs.getInt("page", 1).coerceIn(1, 3)
        val restoredPage = savedInstanceState?.takeIf { it.containsKey(KEY_PAGE) }?.getInt(KEY_PAGE)
        page = restoredPage ?: launchPage(savedPage,
            noSavedPage && hasPriorUse(setupStore.disclaimerAccepted,
                getSharedPreferences("typing", MODE_PRIVATE).all.size,
                getSharedPreferences("speech", MODE_PRIVATE).all.size),
            setupSnapshot.firstUnfinished == null)
        // A fresh install that opened setup saves that page too: a cold restart mid-setup then resumes setup
        // instead of mistaking the install for an upgrader's (the notice setup itself accepted counts as
        // prior use). Someone who finished (page 3) or an old user (prior use) still lands on Home.
        if (shouldSaveLaunchPage(restoredPage != null, page, savedPage, noSavedPage))
            prefs.edit().putInt("page", page).apply()
        transcript = savedInstanceState?.getString(KEY_TRANSCRIPT) ?: ""
        checkMoxInstalled()
        val restoredStep = savedInstanceState?.getString(KEY_SETUP_STEP)?.let { name ->
            runCatching { SetupStep.valueOf(name) }.getOrNull()
        }
        setupStep = restoredStep ?: setupStore.awaitingStep ?: setupSnapshot.firstUnfinished ?: SetupStep.Welcome
        // The strip's hints, on a fresh launch only and never past an unread notice. Neither changes the saved
        // page: a setup still open goes on at the next cold launch, a finished one stays finished.
        if (savedInstanceState == null && (page == 3 || setupStore.disclaimerAccepted)) when (startPage) {
            PAGE_SPEECH_MODELS -> page = 3
            PAGE_MICROPHONE -> if (!setup.mic) { page = 1; setupStep = SetupStep.Microphone }
        }
        ModelStore.small.refresh(this)
        ModelStore.english.refresh(this)
        setContent {
            HexTheme {
                val inSetup = shouldLaunchSetup(page)
                // A re-run of a finished setup is transient: Back on its first step returns Home, not out of the app.
                val rerun = inSetup && backOnFirstSetupStepLeavesToHome(prefs.getInt("page", 1))
                BackHandler(inSetup && (rerun || previousSetupStep(setupStep) != null)) {
                    if (previousSetupStep(setupStep) != null) goBackInSetup() else finishSetup()
                }
                val model = ModelStore.small.state.collectAsState().value
                val transfer = ModelImportJob.state.collectAsState().value
                LaunchedEffect(transfer) {
                    if (transfer is ModelImportJob.State.Done || transfer is ModelImportJob.State.Cancelled ||
                        transfer is ModelImportJob.State.Failed) {
                        // A transfer just ended: the model may be installed now, so ask for a fresh answer.
                        if (transfer is ModelImportJob.State.Done) {
                            Mox.forgetAnswer()
                            // Home's "No speech model yet" no longer holds.
                            if (notice == getString(R.string.keyboard_hint_no_model) ||
                                notice == getString(R.string.keyboard_hint_mox_off)) notice = null
                        }
                        checkMoxInstalled()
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
                    // Whether a model that runs is on the phone now, from the files themselves: the voice-test step
                    // must not look ready while nothing can dictate. A finished download flips this at once.
                    val tinyBundled = remember { tinyBundled(this@MainActivity) }
                    // The two switches, read again on each step, so a choice changed in Settings shows when setup is
                    // opened again.
                    var moxOn by remember(setupStep) { mutableStateOf(speech.mox) }
                    var typeOn by remember(setupStep) { mutableStateOf(typing.lateCorrection) }
                    val typeState = rememberTypeState()
                    val canDictate = remember(setupSnapshot, model, transfer, moxOn) {
                        canDictateNow(CustomModels.selected(this@MainActivity) != null, speech.fastEnglish,
                            ModelStore.english.installed(this@MainActivity) != null,
                            model == ModelStore.State.Ready, tinyBundled)
                    }
                    SetupFlowScreen(
                        step = setupStep,
                        snapshot = setupSnapshot,
                        transfer = transfer,
                        partialMoxBytes = partialMox,
                        canDictate = canDictate,
                        typeOn = typeOn.takeIf { BuildConfig.FIXER },
                        onType = {
                            typing.lateCorrection = it
                            typeOn = it
                            if (!it) TypeModel.cancel(this)
                            refresh()
                        },
                        typeState = typeState,
                        downloadType = { TypeModel.download(this) },
                        cancelType = { TypeModel.cancel(this) },
                        typeMobileData = { TypeModel.useMobileData(this) },
                        moxOn = moxOn,
                        onMox = { Mox.setOn(this, it); moxOn = it; refresh() },
                        autoAdvancing = autoAdvancingStep == setupStep,
                        onBack = if (previousSetupStep(setupStep) != null) ::goBackInSetup else null,
                        accept = {
                            val info = packageManager.getPackageInfo(packageName, 0)
                            setupStore.acceptNotice(info.longVersionCode)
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
                        downloadMox = { downloadMoxFirst(this); moxOn = true; refresh() },
                        mobileData = { ModelImportJob.useMobileData(this) },
                        cancelMox = { ModelImportJob.cancel(); refresh() },
                        done = { advance(it, skipped = false) },
                        skip = { advance(it, skipped = true) },
                    )
                } else HexSettings(setup, speech, typing, model, ::modelRowAction,
                    phase, transcript, notice, ::dictate, { capture.cancel(sound = true) }, { transcript = "" }, { go(it) },
                    startPage = startPage, changeMicrophone = { if (setup.mic) openAppSettings() else askForMic() })
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SETUP_STEP, setupStep.name)
        outState.putString(KEY_START_PAGE, startPage)
        outState.putInt(KEY_PAGE, page)
        outState.putString(KEY_TRANSCRIPT, transcript)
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
                transcript = ""
                if (canDictateNow(this)) capture.start(speech.options(null))
                else notice = getString(noModelNote(this))
            } else if (setup.micNeedsSettings) {
                // Android will not ask again: say why before its app page opens, from the Settings row under it.
                notice = getString(R.string.keyboard_hint_microphone)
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
            // A re-entry lands on the step that is actually missing: a skipped microphone or keyboard step
            // counts as unfinished while its real state is missing, so Home's "Finish setup" row cannot
            // loop on Welcome forever.
            setupStep = setupSnapshot.firstUnfinishedOnReentry ?: SetupStep.Welcome
        }
        if (page == 3 && next != 3) { capture.cancel(); transcript = "" }
        page = next
        // Entering setup never overwrites a saved finished mark: a re-run is transient, so the next cold
        // launch still opens Home.
        prefs.edit().putInt("page", pageToSave(prefs.getInt("page", 1), next)).apply()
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
        else if (step == SetupStep.Try) setupStore.markDone(step)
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
        if (granted && notice == getString(R.string.keyboard_hint_microphone)) notice = null
        val needsSettings = prefs.getBoolean("asked", false) && !granted &&
            !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        setup = Setup(granted, id != null, id != null && id == selected, needsSettings)
        // The 253 MB hash never runs on this thread: the answer comes from Mox's worker-thread check, and until it
        // first answers the cheap manifest-and-size look decides, so an installed Mox never flashes as not installed.
        val moxNow = Mox.installedCheap(this) && Mox.installedAnswer != false
        setupSnapshot = setupStore.snapshot(
            microphone = granted,
            microphoneNeedsSettings = needsSettings,
            keyboardEnabled = id != null,
            keyboardChosen = id != null && id == selected,
            moxInstalled = moxNow,
            moxOff = !speech.mox,
            typeMissing = BuildConfig.FIXER && typing.lateCorrection && !TypeModel.installed(this),
        )
    }

    /** Asks Mox's worker thread for the installed answer and refreshes once it has; no-op while a check runs. */
    private fun checkMoxInstalled() {
        Mox.checkInstalledAsync(applicationContext, Handler(Looper.getMainLooper())) { refresh() }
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
        // Only setup's own step records what it waits for: Home's Dictate bar asks too, outside setup, and a
        // stale awaitingStep would decide which step a later launch lands on.
        if (shouldLaunchSetup(page)) setupStore.awaitingStep = SetupStep.Microphone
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
        checkMoxInstalled()
        focusRefresh.onResume(SystemClock.elapsedRealtime())
        Updates.appOpened(this)
        // Labs › Pick the English model for this phone acts here, on a Hox screen, never from the keyboard.
        ModelChoiceStore(this).opened()
    }
    override fun onPause() {
        focusRefresh.onPause()
        super.onPause()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            focusRefresh.onFocusLost()
            return
        }
        if (focusRefresh.shouldRefreshOnFocus(SystemClock.elapsedRealtime(), enabling = enabling)) {
            refreshAndCheckAutoAdvance()
        }
        // Android asks for two steps (turn Hox on, then pick it); this saves the second tap. Android only shows
        // the picker to the window it already treats as focused, which it learns just after this call.
        if (enabling && shouldLaunchSetup(page)) {
            enabling = false
            if (setup.enabled && !setup.chosen) window.decorView.postDelayed({
                if (hasWindowFocus() && shouldLaunchSetup(page) && !setup.chosen) imm.showInputMethodPicker()
            }, 300)
        }
    }
    // Leaving Home (another app, the screen off) stops the microphone as ✓ does: the text is in Home on return.
    // Closing Home discards it. A configuration change is not leaving: the manifest handles rotation, dark mode
    // and font size itself, so the activity — and the recording in it — carries on.
    override fun onStop() {
        if (!isChangingConfigurations) if (isFinishing) capture.cancel() else capture.finish()
        super.onStop()
    }
    override fun onDestroy() { capture.close(); contentResolver.unregisterContentObserver(changed); super.onDestroy() }
}
