package com.oddbitlab.hox

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.oddbitlab.hox.diagnostics.DiagnosticsPage
import com.oddbitlab.hox.keyboard.ClipboardHistory
import com.oddbitlab.hox.keyboard.LateFixerHost
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.keyboard.Screenshots
import com.oddbitlab.hox.keyboard.hexClip
import com.oddbitlab.hox.keyboard.VoiceOnly
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.ProblemsPage
import com.oddbitlab.hox.keyboard.HoldDelay
import com.oddbitlab.hox.keyboard.HoldSpace
import com.oddbitlab.hox.keyboard.KeyboardHeight
import com.oddbitlab.hox.speech.*
import com.oddbitlab.hox.typing.AdaptiveTouchStore
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.updates.Updates
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.UpdateCenter
import com.oddbitlab.hox.words.WordReplacementsPage
import com.oddbitlab.hox.words.WordsFilePage
import com.oddbitlab.hox.words.WordsStore

/** The settings pages. [parent] is where Back goes; a deep link, a rotation and a process death keep the
 * page (the saved state stores the name, and a name an older version saved falls back to Home). */
internal enum class Page(val title: Int) {
    Home(R.string.app_name), Dictation(R.string.settings_dictation), Keyboard(R.string.settings_keyboard),
    MyWords(R.string.my_words), AboutHelp(R.string.about_help), MoreOptions(R.string.advanced_more),
    ClipboardSettings(R.string.keyboard_menu_clipboard), VibrationSound(R.string.vibration_and_sound),
    Theme(R.string.theme),
    Language(R.string.settings_dictation_language), Layout(R.string.settings_keyboard_layout),
    Height(R.string.settings_keyboard_height), SecondLanguage(R.string.second_language),
    Styles(R.string.settings_style), SpeechModels(R.string.speech_models), SpeechLink(R.string.link_page_title),
    Sounds(R.string.dictation_sound), Signature(R.string.signature), Holds(R.string.hold_space),
    HoldDelays(R.string.hold_delay), VoiceBar(R.string.small_voice_bar),
    NamesAndTerms(R.string.names_and_terms), Replacements(R.string.replacements_row),
    LearnedFixes(R.string.learned_fixes_row), WordsFile(R.string.import_or_export),
    Problems(R.string.report_problem), PrivacyKeeps(R.string.what_hox_keeps),
    Policy(R.string.settings_privacy_policy), Licences(R.string.settings_licences), Licence(R.string.settings_licences),
    Diagnostics(R.string.diagnostics), WhatsNew(R.string.whats_new_row), SetupStates(R.string.setup_page_title),
    Models(R.string.setup_models_title);

    val parent get() = when (this) {
        Dictation, Keyboard, MyWords, AboutHelp, Theme -> Home
        Language, Styles, SpeechModels, Sounds, Signature, VoiceBar -> Dictation
        SpeechLink -> SpeechModels
        Layout, Height, SecondLanguage, ClipboardSettings, VibrationSound, MoreOptions, Models -> Keyboard
        Holds, HoldDelays -> MoreOptions
        NamesAndTerms, Replacements, LearnedFixes, WordsFile -> MyWords
        Problems, PrivacyKeeps, Licences, WhatsNew, SetupStates -> AboutHelp
        Policy -> PrivacyKeeps
        Licence -> Licences
        Diagnostics -> Problems
        Home -> Home
    }
}

/** The saved page, by name: a name this version does not know (an older version's page) restores Home. */
private val PageStateSaver = Saver<Page, String>(
    save = { it.name },
    restore = { runCatching { Page.valueOf(it) }.getOrDefault(Page.Home) },
)

internal fun initialPage(startPage: String?): Page = when (startPage) {
    MainActivity.PAGE_KEYBOARD -> Page.Keyboard
    MainActivity.PAGE_CLIPBOARD -> Page.ClipboardSettings
    MainActivity.PAGE_SPEECH_MODELS -> Page.SpeechModels
    MainActivity.PAGE_DIAGNOSTICS -> if (BuildConfig.DIAGNOSTICS) Page.Diagnostics else Page.Home
    else -> runCatching { Page.valueOf(startPage ?: "") }.getOrDefault(Page.Home)
}

/** A dictation style's name, in the app and the keyboard's menu. */
internal val Style.label get() = when (this) {
    Style.Polished -> R.string.style_polished
    Style.Casual -> R.string.style_casual
    Style.Notes -> R.string.style_notes
    Style.Verbatim -> R.string.style_verbatim
}

/** A dictation style's one-line explanation, under its name on the Style page and as the Dictation
 * page's Style row note. Read from what each style does in SpokenText. */
internal val Style.detail get() = when (this) {
    Style.Polished -> R.string.style_polished_detail
    Style.Casual -> R.string.style_casual_detail
    Style.Notes -> R.string.style_notes_detail
    Style.Verbatim -> R.string.style_verbatim_detail
}

/** A Settings › Keyboard › Height step's name, as Gboard names its keyboard heights. */
internal val KeyboardHeight.label get() = when (this) {
    KeyboardHeight.ExtraShort -> R.string.keyboard_height_extra_short
    KeyboardHeight.Short -> R.string.keyboard_height_short
    KeyboardHeight.MidShort -> R.string.keyboard_height_mid_short
    KeyboardHeight.Normal -> R.string.keyboard_height_normal
    KeyboardHeight.MidTall -> R.string.keyboard_height_mid_tall
    KeyboardHeight.Tall -> R.string.keyboard_height_tall
    KeyboardHeight.ExtraTall -> R.string.keyboard_height_extra_tall
}

/** A More options › Hold time step's name. */
internal val HoldDelay.label get() = when (this) {
    HoldDelay.VeryShort -> R.string.hold_delay_very_short
    HoldDelay.Short -> R.string.hold_delay_short
    HoldDelay.Default -> R.string.hold_delay_default
    HoldDelay.Long -> R.string.hold_delay_long
}

/** A More options › Hold the space bar choice's name. */
internal val HoldSpace.label get() = when (this) {
    HoldSpace.Languages -> R.string.hold_space_languages
    HoldSpace.Cursor -> R.string.hold_space_cursor_choice
    HoldSpace.Dictation -> R.string.hold_space_dictation
}

/** A More options › Hold the space bar choice's line under its name. */
private val HoldSpace.detail get() = when (this) {
    HoldSpace.Languages -> R.string.hold_space_languages_detail
    HoldSpace.Cursor -> R.string.hold_space_cursor_detail_choice
    HoldSpace.Dictation -> R.string.hold_space_dictation_detail
}

/** A Small voice bar choice's name. */
internal val VoiceBarChoice.label get() = when (this) {
    VoiceBarChoice.Off -> R.string.keyboard_off
    VoiceBarChoice.FromMenu -> R.string.voice_bar_choice_from_menu
    VoiceBarChoice.AlwaysOpen -> R.string.voice_bar_choice_always
    VoiceBarChoice.SeparateKeyboard -> R.string.voice_bar_choice_separate
}

/** Licence files the credits name, in the order they appear in assets/licenses. */
private fun licenceFiles(context: Context) =
    context.assets.list("licenses").orEmpty().filter { it != "credits.txt" }.sorted()

/** The active model's name, as the Home and Dictation rows show it: "No model yet" while no model can dictate, so a
 * row never names a model that is not on the phone. */
@Composable private fun modelName(activeModel: ActiveSpeechModel, selectedCustomModel: ImportedModel?,
                                   canDictate: Boolean, moxOn: Boolean): String =
    if (!canDictate) stringResource(if (moxOn) R.string.model_none_yet else R.string.home_mox_off) else when (activeModel.kind) {
        SpeechModelKind.Custom -> selectedCustomModel?.shownName ?: ""
        SpeechModelKind.Parakeet -> stringResource(R.string.speech_model_parakeet)
        SpeechModelKind.WhisperSmall -> stringResource(R.string.speech_model_whisper_small)
        SpeechModelKind.WhisperTiny -> stringResource(R.string.speech_model_whisper_tiny)
    }

/** Home's status line under the title: what is left before dictation works, in plain words. */
internal enum class HomeStatus { FinishSetup, NoModel, Downloading, ReadyDownloading, WaitingForWifi, Failed, Ready }

internal data class HomeStatusLine(val status: HomeStatus, val value: Int = 0)

/** [steps] are the setup steps still open; [canDictate] whether a model that runs is on the phone now (from the
 * files, not from UI answers); [small] Whisper small's download state; [job] the process-wide import job. A first
 * download in progress says "downloading", never "ready" — unless another model can already dictate, in which case
 * "Ready, speech model at %" stays true. A refused or failed download says so, with the row's tap leading to the
 * model page where the one next action is. */
internal fun homeStatus(steps: Int, canDictate: Boolean, small: ModelStore.State,
                        job: ModelImportJob.State): HomeStatusLine {
    if (steps > 0) return HomeStatusLine(HomeStatus.FinishSetup, steps)
    if (canDictate) {
        return if (small is ModelStore.State.Loading) HomeStatusLine(HomeStatus.ReadyDownloading, small.percent)
            else HomeStatusLine(HomeStatus.Ready)
    }
    val moxJob = job.asMoxJob()
    return when {
        moxJob is ModelImportJob.State.Copying -> HomeStatusLine(HomeStatus.Downloading, Mox.percent(moxJob.copiedBytes))
        small is ModelStore.State.Loading -> HomeStatusLine(HomeStatus.Downloading, small.percent)
        moxJob is ModelImportJob.State.WaitingForWifi || small == ModelStore.State.WaitingForWifi ->
            HomeStatusLine(HomeStatus.WaitingForWifi)
        moxJob is ModelImportJob.State.Failed || small is ModelStore.State.Retry -> HomeStatusLine(HomeStatus.Failed)
        else -> HomeStatusLine(HomeStatus.NoModel)
    }
}

@Composable
internal fun HexSettings(setup: Setup, speech: SpeechPreferences, typing: TypingPreferences,
                         model: ModelStore.State, download: () -> Unit, phase: SpeechPhase, transcript: String,
                         notice: String?, dictate: () -> Unit, cancel: () -> Unit, clear: () -> Unit, setupPage: (Int) -> Unit,
                         startPage: String? = null,
                         /** Asks for the microphone, or opens Android's page for Hox where it is turned off. */
                         changeMicrophone: () -> Unit = {},
                         /** Whether this build carries Type, the typing model. */
                         typeInApp: Boolean = BuildConfig.FIXER) {
    var page by rememberSaveable(startPage, stateSaver = PageStateSaver) { mutableStateOf(initialPage(startPage)) }
    var licence by rememberSaveable { mutableStateOf("") }
    // TalkBack says the new page's title: the screen root is a polite live region whose description is the
    // title, so navigating changes it and the change is spoken (the first composition stays silent —
    // Android already speaks the window then).
    val pageTitle = if (page == Page.Licence) licence else stringResource(page.title)
    val context = LocalContext.current
    // The activity and the IME write the same preferences.
    // Observe them even while trying the keyboard inside this page.
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val stores = listOf("speech", "typing", com.oddbitlab.hox.Theme.FILE, AdaptiveTouchStore.FILE, "customModels").map { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
        val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        stores.forEach { it.registerOnSharedPreferenceChangeListener(changed) }
        onDispose { stores.forEach { it.unregisterOnSharedPreferenceChangeListener(changed) } }
    }
    // Android's chosen autofill service can change in Settings while Hox is in the back stack.
    var systemRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val lifecycle = (context as? ComponentActivity)?.lifecycle ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) systemRevision++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val automatic = remember(revision, LocalConfiguration.current) { speech.spoken }
    // What Automatic dictates in: one language, or the ones it chooses among.
    val automaticChoices = remember(revision, LocalConfiguration.current) { speech.automaticCandidates }
    val selectedLanguage = remember(revision) { speech.language }
    val languageList = automaticChoices.joinToString(stringResource(R.string.language_list_separator)) { it.label }
    // A layout the removed Arabic switch let someone pick is not read any more: Automatic, never a crash.
    val selectedLayout = remember(revision) { typing.layout?.takeIf { !it.labs } }
    // The layout's own language, as the keyboard draws it: a second typing language equal to it does nothing
    // (the engine ignores it), so it is neither offered nor shown as chosen.
    val layoutLanguageCode = (selectedLayout ?: automatic.layout ?: Spoken.English).layoutCode
    // Without a typing model for the layout the engine never reads a second language.
    val secondLanguageUsed = typingLayout(selectedLayout, automatic)
        ?.let { TypingModel.hasPack(context.assets, it.layoutCode) } == true
    val height = remember(revision) { typing.height }
    val style = remember(revision) { speech.style }
    val noiseReduction = remember(revision) { speech.noiseReduction }
    val clean = remember(revision) { speech.clean }
    // Automatic can choose among several: the switch works as soon as one of them has something to clean.
    val cleanAvailable = remember(revision, LocalConfiguration.current) {
        (if (selectedLanguage != null) listOf(selectedLanguage) else automaticChoices).any { SpokenText.cleans(it.code) }
    }
    val spokenPunctuation = remember(revision) { speech.spokenPunctuation }
    val voiceEdit = remember(revision) { speech.voiceEdit }
    // An import or its Undo changes the terms under the editor, so it reloads them.
    val words = remember(context) { WordsStore(context) }
    val imports = remember(revision) { words.imports }
    var vocabularyDraft by remember(imports) { mutableStateOf(speech.vocabularyTerms.joinToString("\n")) }
    val termCount = remember(revision, imports) { speech.vocabularyTerms.size }
    val replacementCount = remember(revision, imports) { speech.wordReplacements.size }
    val signature = remember(revision) { speech.signature }
    val signatureSameLine = remember(revision) { speech.signatureSameLine }
    val signatureText = remember(revision) { speech.signatureText }
    val learnFixes = remember(revision) { speech.learnFixes }
    val fixStore = remember(context) { DictationFixStore(context) }
    val learnedCount = remember(revision) { fixStore.learned().size }
    var forgetting by remember { mutableStateOf(false) }
    val updateModelJob = ModelUpdateJob.state.collectAsState().value
    val importedModels = remember(revision, updateModelJob) { CustomModels.list(context) }
    val selectedCustomModel = remember(revision, updateModelJob) { CustomModels.selected(context) }
    val rollbackModel = remember(revision, updateModelJob) {
        UpdateCenter.moxPrevious(context)?.let { previous -> importedModels.firstOrNull { it.id == previous } }
    }
    val modelJob = ModelImportJob.state.collectAsState().value
    val moxOn = remember(revision) { speech.mox }
    val typeState = rememberTypeState()
    val switchType = { on: Boolean ->
        typing.lateCorrection = on
        // Switched off, a download on its way is dropped too.
        if (!on) TypeModel.cancel(context)
    }
    // A tap a running transfer refused is answered with the existing busy message, never ignored in silence.
    // Progress ticks keep the same Copying state, so the note stays until the transfer ends or a new one starts.
    var importBusy by remember { mutableStateOf(false) }
    LaunchedEffect(modelJob, updateModelJob, model, importBusy) {
        // A cancelled download can outlast its last state change while a stalled read times out.
        while (importBusy && ModelStorage.transferActive()) delay(500)
        importBusy = false
    }
    val chooseCustomModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && ModelImportJob.startFile(context, uri, CustomModels.details(context, uri)) == null) importBusy = true
    }
    var linkDraft by rememberSaveable { mutableStateOf("") }
    var linkInvalid by rememberSaveable { mutableStateOf(false) }
    var lastLink by remember { mutableStateOf<ModelLink?>(null) }
    fun pasteLink() {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        // Nothing to paste is said as a link that is not one, never met with silence.
        if (!clip.isNullOrBlank()) { linkDraft = clip.trim(); linkInvalid = false } else linkInvalid = true
    }
    fun downloadLink() {
        when (val parsed = ModelLinks.parse(linkDraft)) {
            is LinkParse.Accepted -> {
                linkInvalid = false
                lastLink = parsed.link
                if (ModelImportJob.startLink(context, parsed.link) == null) importBusy = true
            }
            is LinkParse.Rejected -> linkInvalid = true
        }
    }
    // The bundled Whisper tiny asset, when this build carries one (a Gradle build always does).
    val tinyBundled = remember { tinyBundled(context) }
    // The active model, and while it is Mox the languages Mox writes (its own metadata), so the Language
    // page can offer only those. Faster English dictation is fixed off, so it never names the model.
    val activeModel = remember(revision, updateModelJob, model) {
        activeSpeechModel(selectedCustomModel?.id, false, false, model == ModelStore.State.Ready, tinyBundled)
    }
    // Whether a model that runs is on the phone now, from the files themselves: Home, the Dictation rows and the
    // model page must not say or look ready while nothing can dictate.
    val canDictate = remember(revision, updateModelJob, model, modelJob) {
        canDictateNow(selectedCustomModel != null, speech.fastEnglish,
            ModelStore.english.installed(context) != null, model == ModelStore.State.Ready, tinyBundled)
    }
    // Home's button offers no second download while one runs or waits for Wi-Fi.
    val modelComing = modelJob is ModelImportJob.State.Copying || modelJob is ModelImportJob.State.WaitingForWifi ||
        model is ModelStore.State.Loading || model == ModelStore.State.WaitingForWifi
    val moxActive = activeModel.kind == SpeechModelKind.Custom && selectedCustomModel?.let { Mox.isMox(it) } == true
    val moxCodes = remember(revision, moxActive) { if (moxActive) Mox.languages(context) else emptyList() }
    val packageInfo = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val changelogEntries = remember { Changelog.load(context) }
    val whatsNewStore = remember { WhatsNewStore(context) }
    var showWhatsNew by rememberSaveable {
        mutableStateOf(whatsNewShown(whatsNewStore, packageInfo.longVersionCode,
            Changelog.current(context, packageInfo.versionName ?: "") != null))
    }
    var modelsRevision by remember { mutableIntStateOf(0) }
    var signatureDraft by remember { mutableStateOf(speech.signatureText) }
    val emojiSuggestions = remember(revision) { typing.emojiSuggestions }
    val emojiSearch = remember(revision) { typing.emojiSearch }
    val emojiFavourites = remember(revision) { typing.emojiFavourites }
    val clipboardHistory = remember(revision) { typing.clipboardHistory }
    val clipboardKeep = remember(revision) { typing.clipboardKeep }
    val offerCopied = remember(revision) { typing.offerCopied }
    val offerScreenshot = remember(revision) { typing.offerScreenshot }
    val clipboardInPasswords = remember(revision) { typing.clipboardInPasswords }
    val smartQuotes = remember(revision) { typing.smartQuotes }
    val lateCorrection = remember(revision) { typing.lateCorrection }
    val typeFailed = LateFixerHost.failed.collectAsState().value
    // Read here, not in the row: Type stays Ready while its files are fetched again, and the row must still be redrawn.
    val typeAgain = TypeModel.again(context)
    /** Type's whole row, on the Models page and the Setup page. */
    val typeRow = @Composable {
        TypeRow(typeState, lateCorrection, switchType, { TypeModel.download(context) }, { TypeModel.cancel(context) },
            { TypeModel.useMobileData(context) }, { TypeModel.delete(context) }, typeFailed, { LateFixerHost.retry(context) },
            typeAgain, { TypeModel.downloadAgain(context) })
    }
    val holdSpace = remember(revision) { typing.holdSpace }
    val holdDelay = remember(revision) { typing.holdDelay }
    val secondLanguage = remember(revision) { typing.secondLanguage }
    val theme = remember(revision) { com.oddbitlab.hox.Theme.current(context) }
    val passwordManager = remember(revision) { typing.passwordManagerSuggestions }
    val autofillService = remember(systemRevision) { AutofillSettings.serviceLabel(context) }
    var photosRevision by remember { mutableIntStateOf(0) }
    // Android 14 asks for the selected-photos permission together with the images one, so its dialog can offer
    // "Select photos" again. A refusal Android will not ask again would leave the Grant button dead, so it
    // opens Hox's own settings page instead, as the microphone's does.
    val photoPermissions = remember { ScreenshotRules.permissionsFor(Build.VERSION.SDK_INT) }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        photosRevision++
        if (context is Activity && ScreenshotRules.refusedForGood(results) { context.shouldShowRequestPermissionRationale(it) }) {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + context.packageName)))
        }
    }
    // Android's own Settings can grant or revoke the photos permission while Hox is in the back stack, so the
    // row re-reads on every return (systemRevision), not only after the in-app dialog (photosRevision).
    val screenshotAccess = remember(photosRevision, systemRevision) { Screenshots.access(context) }
    val voiceOnly = remember(revision) { typing.voiceOnly }
    val voiceBarFromMenu = remember(revision) { typing.voiceBarFromMenu }
    val voiceBarFirst = remember(revision) { typing.voiceBarFirst }
    val voiceBar = remember(voiceOnly, voiceBarFromMenu, voiceBarFirst) { voiceBarChoice(voiceOnly, voiceBarFromMenu, voiceBarFirst) }
    val hexKeyLeft = remember(revision) { typing.hexKeyLeft }
    // Dictation › Quick Settings tile is the tile service's enabled state, not a preference.
    var quickDictation by remember { mutableStateOf(QuickDictation.enabled(context)) }
    // Dictation › Let other apps dictate with Hox joins the recognition service's and the speech
    // activity's enabled states, neither of which is a preference.
    var speechRequests by remember { mutableStateOf(SpeechRequests.enabled(context)) }
    var speechRecognizer by remember { mutableStateOf(SpeechRecognizerLab.enabled(context)) }
    val dictationSounds = remember(revision) { speech.dictationSounds }
    val soundSet = remember(revision) { speech.soundSet }
    val hardwareKeyboard = remember(revision) { typing.hardwareKeyboard }
    val autoCapitalize = remember(revision) { typing.autoCapitalize }
    val autocorrect = remember(revision) { typing.autocorrect }
    val swearWords = remember(revision) { typing.suggestSwearWords }
    val swipe = remember(revision) { typing.swipe }
    val popups = remember(revision) { typing.popups }
    val letterSymbols = remember(revision) { typing.letterSymbols }
    val numberRow = remember(revision) { typing.numberRow }
    val deleteWords = remember(revision) { typing.deleteWords }
    val problemsRevision by HexProblems.revision.collectAsState()
    val unreadProblems = remember(problemsRevision) { HexProblems.unreadErrorCount(context) }
    var problemsInitialArea by rememberSaveable { mutableStateOf<ProblemArea?>(null) }
    var problemsParent by rememberSaveable { mutableStateOf(Page.AboutHelp) }
    var whatsNewParent by rememberSaveable { mutableStateOf(Page.AboutHelp) }
    var speechModelsParent by rememberSaveable { mutableStateOf(Page.Dictation) }
    /** The page opened from the Setup page's rows, which Back leaves to it and not to the page's usual parent. */
    var fromSetup by rememberSaveable { mutableStateOf<Page?>(null) }
    var clearingClipboard by remember { mutableStateOf(false) }
    // Read on composition: opening the page, a switch or the inline clear confirmation recomputes it. Only counts are used.
    val clipboardItems = ClipboardHistory.items(context)
    var copied by remember(transcript) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2000); copied = false } }
    // What each page saved (where it was scrolled to), for Back to find again.
    val pageStates = rememberSaveableStateHolder()
    fun open(next: Page, back: Boolean = false) {
        if (phase != SpeechPhase.Idle) cancel()
        // Going forward to a page opens it at the top.
        if (!back) pageStates.removeState(next.name)
        if (!back && page == Page.SetupStates) fromSetup = next else if (!back && next == fromSetup) fromSetup = null
        if (!back && next == Page.SpeechModels) speechModelsParent = if (page == Page.Models) Page.Models else Page.Dictation
        page = next
    }
    fun parentOf(current: Page) = if (current == fromSetup) Page.SetupStates else when (current) {
        Page.Problems -> problemsParent
        Page.WhatsNew -> whatsNewParent
        Page.SpeechModels -> speechModelsParent
        else -> current.parent
    }
    fun openWhatsNew(from: Page) { whatsNewParent = from; open(Page.WhatsNew) }
    // A Speech models choice, mapped onto the existing settings exactly as the old page wrote them.
    fun chooseModel(kind: SpeechModelKind, customId: String? = null) {
        // Choosing Mox switches it on; another model leaves the switch as it is.
        if (customId != null && importedModels.any { it.id == customId && Mox.isFamily(it) }) Mox.setOn(context, true)
        val settings = settingsForModelChoice(kind, customId, speech.fastEnglish)
        CustomModels.select(context, settings.selectedCustomId)
        if (settings.fastEnglish != speech.fastEnglish) {
            speech.fastEnglish = settings.fastEnglish
            speech.fastEnglishOffByHand = ModelChoice.offByHandWhenFasterEnglishTurned(settings.fastEnglish, speech.fastEnglishOffByHand)
        }
    }
    // A hidden field or leaving the Signature page shows the saved line again, never an unsaved draft.
    LaunchedEffect(page, signature) { if (page != Page.Signature || !signature) signatureDraft = speech.signatureText }
    LaunchedEffect(page) { if (page != Page.MyWords) forgetting = false }
    BackHandler(page != Page.Home) { open(parentOf(page), back = true) }

    Box(Modifier.fillMaxSize().background(colorResource(R.color.page)).safeDrawingPadding()
        .semantics { paneTitle = pageTitle }
        .testTag("settings-page-title"),
        contentAlignment = Alignment.TopCenter) {
        key(page) { pageStates.SaveableStateProvider(page.name) {
            // The whole width scrolls, so a swipe in a wide screen's margins moves the page too.
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column {
                    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (page == Page.Home) Image(painterResource(R.drawable.hex_mark), null, Modifier.size(27.dp),
                            colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
                        else {
                            val back = stringResource(R.string.back)
                            Box(Modifier.size(48.dp).clickable(role = Role.Button) { open(parentOf(page), back = true) }
                                .semantics { contentDescription = back },
                                contentAlignment = Alignment.CenterStart) {
                                Image(painterResource(R.drawable.ic_back), null, Modifier.size(24.dp),
                                    colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
                            }
                        }
                        if (page == Page.Home) Spacer(Modifier.width(10.dp))
                        Label(pageTitle, size = 26, weight = FontWeight.SemiBold,
                            mod = Modifier.semantics { heading() })
                    }
                    if (page == Page.Home) {
                        val steps = listOf(setup.mic, setup.chosen).count { !it }
                        val line = homeStatus(steps, canDictate, model, if (moxOn) modelJob else ModelImportJob.State.Idle)
                        val todo = line.status != HomeStatus.Ready && line.status != HomeStatus.ReadyDownloading
                        val status = when (line.status) {
                            HomeStatus.FinishSetup -> pluralStringResource(R.plurals.home_finish_setup, line.value, line.value)
                            HomeStatus.NoModel -> null // the big button says it
                            HomeStatus.Downloading -> stringResource(R.string.home_model_downloading, line.value)
                            HomeStatus.ReadyDownloading -> stringResource(R.string.home_ready_downloading, line.value)
                            HomeStatus.WaitingForWifi -> stringResource(R.string.home_model_waiting_wifi)
                            HomeStatus.Failed -> stringResource(R.string.home_model_failed)
                            HomeStatus.Ready -> stringResource(R.string.home_ready)
                        }
                        if (status != null) Row((if (todo) Modifier.clickable(role = Role.Button) {
                            if (line.status == HomeStatus.FinishSetup) setupPage(1) else open(Page.SpeechModels)
                        } else Modifier)
                            .heightIn(min = if (todo) 48.dp else 26.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!todo) {
                                Image(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp),
                                    colorFilter = ColorFilter.tint(colorResource(R.color.quiet)))
                                Spacer(Modifier.width(4.dp))
                            }
                            Label(status, muted = true, size = 14, mod = Modifier.weight(1f, fill = false))
                            if (todo) Label("  ›", muted = true)
                        }
                    }
                }
                when (page) {
                    Page.Home -> {
                        // TalkBack hears the dictation move: the button is a polite live region whose state
                        // description carries the keyboard's phase word or the failure note, so starting,
                        // ending and failing are spoken; its label swaps are announced too.
                        val dictationState = when {
                            notice != null -> notice
                            phase == SpeechPhase.Opening || phase == SpeechPhase.Listening ->
                                stringResource(R.string.keyboard_recording)
                            phase == SpeechPhase.Transcribing -> stringResource(R.string.keyboard_transcribing)
                            else -> ""
                        }
                        // Nothing can dictate yet: the same button opens the models, or the running download.
                        val needsModel = phase == SpeechPhase.Idle && !canDictate
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colorResource(R.color.ink))
                            .heightIn(min = 52.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).fillMaxHeight()
                                .clickable(phase != SpeechPhase.Transcribing, role = Role.Button) {
                                    if (needsModel) open(Page.SpeechModels) else dictate()
                                }
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    if (dictationState.isNotEmpty()) stateDescription = dictationState
                                }
                                .testTag("home-dictate-button"),
                                contentAlignment = Alignment.Center) {
                                Label(stringResource(when {
                                    needsModel -> if (modelComing) R.string.home_show_progress
                                        else if (moxOn) R.string.home_get_model else R.string.home_turn_on_mox
                                    phase == SpeechPhase.Idle -> R.string.home_dictate
                                    phase == SpeechPhase.Transcribing -> R.string.home_transcribing
                                    else -> R.string.home_finish
                                }), inverted = true, weight = FontWeight.SemiBold,
                                    mod = Modifier.padding(vertical = 4.dp), align = wrappedAlign())
                            }
                            if (phase != SpeechPhase.Idle) Box(Modifier.fillMaxHeight().widthForWord(68.dp, 12.dp)
                                .clickable(role = Role.Button) { cancel() },
                                contentAlignment = Alignment.Center) { Label(stringResource(R.string.home_cancel), inverted = true, size = 14) }
                        }
                        if (transcript.isNotEmpty()) Card {
                            SelectionContainer { Label(transcript, mod = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite }) }
                            // iPhone Hox's Copy and Clear. Android 13 and later show their own copied preview.
                            Row(Modifier.padding(horizontal = 4.dp)) {
                                Action(stringResource(if (copied) R.string.home_copied else R.string.home_copy)) {
                                    context.getSystemService(ClipboardManager::class.java)
                                        ?.setPrimaryClip(hexClip(context.getString(R.string.app_name), transcript))
                                    copied = true
                                }
                                Action(stringResource(R.string.home_clear), clear)
                            }
                        }
                        // "Mox is off" no longer holds once it was switched on.
                        if (notice != null && !(moxOn && notice == stringResource(R.string.keyboard_hint_mox_off)))
                            Label(notice, muted = true, size = 14, mod = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        // A microphone refused for good: the Quick sheet's Settings action.
                        if (setup.micNeedsSettings && notice == stringResource(R.string.keyboard_hint_microphone))
                            Action(stringResource(R.string.setup_settings)) {
                                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + context.packageName)))
                            }
                        Updates.HomeCard(seeAll = { openWhatsNew(Page.Home) })
                        if (showWhatsNew) Changelog.current(context, packageInfo.versionName ?: "")?.let { entry ->
                            WhatsNewCard(entry, seeAll = { openWhatsNew(Page.Home) }) { whatsNewStore.dismiss(); showWhatsNew = false }
                        }
                        // The everyday pages, each with what it is set to now.
                        Card {
                            Entry(stringResource(R.string.settings_dictation), stringResource(R.string.home_dictation_note,
                                modelName(activeModel, selectedCustomModel, canDictate, moxOn), selectedLanguage?.label ?: stringResource(R.string.settings_automatic)),
                                action = { open(Page.Dictation) })
                            Rule(); Entry(stringResource(R.string.settings_keyboard), stringResource(R.string.home_keyboard_note,
                                selectedLayout?.label ?: stringResource(R.string.settings_automatic)), action = { open(Page.Keyboard) })
                            Rule(); Entry(stringResource(R.string.my_words), stringResource(R.string.my_words_note),
                                action = { open(Page.MyWords) })
                            Rule(); Entry(stringResource(R.string.theme), value = stringResource(theme.label), action = { open(Page.Theme) })
                        }
                        // Help, updates and the report, one tap further. The badge counts real errors only.
                        Card {
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open(Page.AboutHelp) }
                                .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                RowTitle(stringResource(R.string.about_help), stringResource(R.string.about_help_note))
                                if (unreadProblems > 0) {
                                    Box(Modifier.clip(RoundedCornerShape(50)).background(colorResource(R.color.ink))
                                        .heightIn(min = 22.dp).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                                        Label(unreadProblems.toString(), size = 12, weight = FontWeight.SemiBold, inverted = true)
                                    }
                                }
                                Label("›", muted = true, size = 22)
                            }
                        }
                    }
                    Page.Dictation -> {
                        Card {
                            Entry(stringResource(R.string.model_title),
                                value = modelName(activeModel, selectedCustomModel, canDictate, moxOn),
                                action = { open(Page.SpeechModels) })
                            Rule(); Entry(stringResource(R.string.settings_dictation_language),
                                value = selectedLanguage?.label ?: stringResource(R.string.settings_automatic),
                                action = { open(Page.Language) })
                            Rule(); Entry(stringResource(R.string.settings_style), stringResource(style.detail),
                                value = stringResource(style.label), action = { open(Page.Styles) })
                        }
                        Card {
                            Toggle(stringResource(R.string.settings_clean),
                                stringResource(if (cleanAvailable) R.string.settings_clean_detail else R.string.settings_clean_unavailable),
                                clean && cleanAvailable, enabled = cleanAvailable) { speech.clean = it }
                            Rule(); Toggle(stringResource(R.string.dictation_spoken_punctuation),
                                stringResource(R.string.dictation_spoken_punctuation_detail),
                                spokenPunctuation) { speech.spokenPunctuation = it }
                            Rule(); Toggle(stringResource(R.string.dictation_voice_edit),
                                stringResource(R.string.dictation_voice_edit_detail),
                                voiceEdit) { speech.voiceEdit = it }
                            Rule(); Toggle(stringResource(R.string.dictation_noise_reduction),
                                stringResource(R.string.dictation_noise_reduction_detail),
                                noiseReduction) { speech.noiseReduction = it }
                            Rule(); Toggle(stringResource(R.string.learn_fixes), stringResource(R.string.learn_fixes_detail),
                                learnFixes) { speech.learnFixes = it }
                        }
                        Section(stringResource(R.string.settings_dictation))
                        Card {
                            Entry(stringResource(R.string.dictation_sound),
                                value = if (dictationSounds) stringResource(soundSet.label) else stringResource(R.string.keyboard_off),
                                action = { open(Page.Sounds) })
                            Rule(); Entry(stringResource(R.string.signature),
                                value = if (signature) signatureText else stringResource(R.string.keyboard_off),
                                action = { open(Page.Signature) })
                            Rule(); Toggle(stringResource(R.string.hex_key_left), stringResource(R.string.hex_key_left_detail),
                                hexKeyLeft) { typing.hexKeyLeft = it }
                            Rule(); Entry(stringResource(R.string.small_voice_bar), stringResource(R.string.small_voice_bar_detail),
                                value = stringResource(voiceBar.label),
                                action = { open(Page.VoiceBar) })
                            Rule(); Toggle(stringResource(R.string.quick_dictation), stringResource(R.string.quick_dictation_detail),
                                quickDictation) {
                                QuickDictation.setEnabled(context, it); quickDictation = it
                            }
                            // One toggle for the speech recognizer and speech requests: on while either is on, sets both.
                            Rule(); Toggle(stringResource(R.string.let_other_apps), null,
                                letOtherAppsDictateOn(speechRecognizer, speechRequests)) { on ->
                                SpeechRecognizerLab.setEnabled(context, on); speechRecognizer = on
                                SpeechRequests.setEnabled(context, on); speechRequests = on
                            }
                        }
                    }
                    Page.Keyboard -> {
                        Section(stringResource(R.string.section_keys))
                        Card {
                            Entry(stringResource(R.string.settings_keyboard_layout),
                                if (selectedLayout == null) stringResource(R.string.settings_layout_follows, automatic.label) else null,
                                selectedLayout?.label ?: stringResource(R.string.settings_automatic), { open(Page.Layout) })
                            // Hox: a second word list for autocorrect and suggestions, followed word by word.
                            if (secondLanguageUsed) {
                                Rule(); Entry(stringResource(R.string.second_language), stringResource(R.string.second_language_detail),
                                    secondLanguage?.takeIf { it.layoutCode != layoutLanguageCode }?.label ?: stringResource(R.string.keyboard_off),
                                    { open(Page.SecondLanguage) })
                            }
                            Rule(); Entry(stringResource(R.string.settings_keyboard_height), value = stringResource(height.label),
                                action = { open(Page.Height) })
                            Rule(); Toggle(stringResource(R.string.number_row), stringResource(R.string.number_row_detail),
                                numberRow) { typing.numberRow = it }
                            Rule(); Toggle(stringResource(R.string.letter_symbols), stringResource(R.string.letter_symbols_detail),
                                letterSymbols) { typing.letterSymbols = it }
                        }
                        Section(stringResource(R.string.section_typing))
                        Card {
                            Toggle(stringResource(R.string.settings_autocorrect), stringResource(R.string.settings_autocorrect_detail),
                                autocorrect) { typing.autocorrect = it }
                            Rule(); Toggle(stringResource(R.string.settings_swipe), stringResource(R.string.settings_swipe_detail),
                                swipe) { typing.swipe = it }
                            Rule(); Toggle(stringResource(R.string.settings_auto_capitalisation),
                                stringResource(R.string.settings_auto_capitalisation_detail),
                                autoCapitalize) { typing.autoCapitalize = it }
                        }
                        Card {
                            Entry(stringResource(R.string.vibration_and_sound), action = { open(Page.VibrationSound) })
                            Rule()
                            val items = pluralStringResource(R.plurals.keyboard_clipboard_items, clipboardItems.size, clipboardItems.size)
                            Entry(stringResource(Page.ClipboardSettings.title), if (clipboardHistory)
                                stringResource(R.string.clipboard_summary_on, items) else stringResource(R.string.clipboard_summary_off),
                                action = { open(Page.ClipboardSettings) })
                            if (typeInApp) { Rule(); Entry(stringResource(Page.Models.title), action = { open(Page.Models) }) }
                            Rule(); Entry(stringResource(R.string.advanced_more), stringResource(R.string.advanced_row_detail),
                                action = { open(Page.MoreOptions) })
                        }
                    }
                    Page.Models -> {
                        if (typeInApp) Card { typeRow() }
                        Card {
                            Entry(stringResource(R.string.speech_models),
                                value = modelName(activeModel, selectedCustomModel, canDictate, moxOn),
                                action = { open(Page.SpeechModels) })
                        }
                    }
                    Page.VibrationSound -> {
                        Card { VibrationSoundRows(typing, revision) }
                        Card {
                            Toggle(stringResource(R.string.settings_popups), stringResource(R.string.settings_popups_detail),
                                popups) { typing.popups = it }
                        }
                    }
                    Page.ClipboardSettings -> ClipboardSettingsPage(
                        historyOn = clipboardHistory,
                        keep = clipboardKeep,
                        itemCount = clipboardItems.size,
                        unpinnedCount = clipboardItems.count { !it.pinned },
                        offerCopied = offerCopied,
                        offerScreenshot = offerScreenshot,
                        inPasswords = clipboardInPasswords,
                        screenshotAccess = screenshotAccess,
                        clearing = clearingClipboard,
                        onHistoryChange = {
                            typing.clipboardHistory = it
                            if (it) ClipboardHistory.begin(context) else ClipboardHistory.deleteAll(context)
                            clearingClipboard = false
                        },
                        onKeepChange = {
                            typing.clipboardKeep = it
                            ClipboardHistory.keepChanged(context)
                        },
                        onOfferCopiedChange = { typing.offerCopied = it },
                        onOfferScreenshotChange = { typing.offerScreenshot = it },
                        onInPasswordsChange = { typing.clipboardInPasswords = it },
                        onClearAsk = { clearingClipboard = true },
                        onClearCancel = { clearingClipboard = false },
                        onClearConfirm = { ClipboardHistory.clearUnpinned(context); clearingClipboard = false },
                        onGrantPhotos = { askPhotos.launch(photoPermissions) },
                    )
                    Page.MyWords -> {
                        Card {
                            Entry(stringResource(R.string.names_and_terms), stringResource(R.string.names_and_terms_note),
                                value = termCount.toString(), action = { open(Page.NamesAndTerms) })
                            Rule(); Entry(stringResource(R.string.replacements_row), stringResource(R.string.replacements_row_note),
                                value = replacementCount.toString(), action = { open(Page.Replacements) })
                            Rule(); Entry(stringResource(R.string.learned_fixes_row), stringResource(R.string.learned_fixes_row_note),
                                value = learnedCount.toString(), action = { open(Page.LearnedFixes) })
                            // The words the keyboard keeps and suggests are Android's own personal dictionary.
                            Rule(); Entry(stringResource(R.string.settings_personal_dictionary),
                                stringResource(R.string.settings_personal_dictionary_detail), "↗",
                                { try { context.startActivity(Intent(Settings.ACTION_USER_DICTIONARY_SETTINGS)) } catch (_: android.content.ActivityNotFoundException) {} })
                        }
                        Card {
                            Entry(stringResource(R.string.import_or_export), action = { open(Page.WordsFile) })
                            Rule()
                            if (forgetting) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                    .padding(start = 16.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Label(stringResource(R.string.learn_fixes_delete_confirm), size = 14,
                                        mod = Modifier.weight(1f))
                                    Action(stringResource(R.string.learn_fixes_cancel)) { forgetting = false }
                                    Action(stringResource(R.string.learn_fixes_delete_action)) {
                                        forgetEverythingLearned(context, typing, fixStore)
                                        forgetting = false
                                    }
                                }
                            } else {
                                Entry(stringResource(R.string.forget_learned), stringResource(R.string.forget_learned_note),
                                    action = { forgetting = true })
                            }
                        }
                    }
                    Page.NamesAndTerms -> {
                        Card {
                            val ink = colorResource(R.color.ink)
                            BasicTextField(value = vocabularyDraft, onValueChange = {
                                vocabularyDraft = it; speech.vocabularyTerms = it.split('\n'); words.edited()
                            }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(vertical = 14.dp),
                                textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
                                cursorBrush = SolidColor(ink), decorationBox = { field ->
                                    Box { if (vocabularyDraft.isEmpty()) Label(stringResource(R.string.dictation_vocabulary_hint), muted = true); field() }
                                })
                        }
                        if (VocabularySpelling.leavesOut(vocabularyDraft.split('\n')))
                            Label(stringResource(R.string.dictation_vocabulary_left_out), muted = true, size = 13)
                    }
                    Page.Replacements -> WordReplacementsPage(speech, words, revision)
                    Page.LearnedFixes -> {
                        // The learned pairs, each with its switch. The list and its switches stay reachable
                        // whatever the Learn from my fixes switch says: the records are on the phone either way.
                        val fixes = remember(revision) { fixStore.learned() }
                        val off = remember(revision) { fixStore.disabled() }
                        if (fixes.isEmpty()) {
                            Label(stringResource(R.string.learn_fixes_empty), muted = true, size = 14)
                        } else Card {
                            fixes.forEachIndexed { index, fix ->
                                if (index != 0) Rule()
                                Toggle(fix.heard + " → " + fix.meant,
                                    pluralStringResource(R.plurals.learn_fixes_count, fix.count, fix.count),
                                    fix.id !in off) { on -> fixStore.disable(fix.id, !on) }
                            }
                        }
                    }
                    Page.WordsFile -> WordsFilePage(speech, words, revision)
                    Page.AboutHelp -> {
                        val snapshot = UpdateCenter.state
                        val found = (snapshot.appUpdate != null || snapshot.modelOffer != null) && !snapshot.checking
                        val updateState = when {
                            snapshot.checking -> stringResource(R.string.publisher_update_checking)
                            snapshot.appUpdate != null || snapshot.modelOffer != null -> stringResource(R.string.publisher_update_ready)
                            snapshot.checkFailed -> stringResource(R.string.publisher_update_check_failed)
                            UpdateCenter.upToDate(context) -> stringResource(R.string.publisher_update_current)
                            else -> null
                        }
                        Card {
                            if (BuildConfig.UPDATES) {
                                Entry(stringResource(R.string.updates_row), updateState,
                                    // With an update found the row leads to it: Home's card, or the model page's.
                                    value = if (found) "›" else stringResource(R.string.update_check),
                                    action = {
                                        if (!found) UpdateCenter.check(context, manual = true)
                                        else open(if (snapshot.appUpdate != null) Page.Home else Page.SpeechModels)
                                    })
                                Rule()
                            }
                            Entry(stringResource(R.string.whats_new_row), action = { openWhatsNew(Page.AboutHelp) })
                            Rule(); Entry(stringResource(R.string.setup_page_title), action = { open(Page.SetupStates) })
                            Rule(); Entry(stringResource(R.string.report_problem), stringResource(R.string.report_problem_note),
                                action = { problemsInitialArea = null; problemsParent = Page.AboutHelp; open(Page.Problems) })
                        }
                        Card {
                            Entry(stringResource(R.string.what_hox_keeps), stringResource(R.string.privacy_row_note),
                                action = { open(Page.PrivacyKeeps) })
                            Rule(); Entry(stringResource(R.string.settings_licences), action = { open(Page.Licences) })
                        }
                        Label(stringResource(R.string.about_version, packageInfo.versionName ?: ""), muted = true, size = 14)
                    }
                    // What setup asked for, as it is now: each row goes where it is changed.
                    Page.SetupStates -> Card {
                        fun android(action: String) = context.startActivity(Intent(action))
                        fun appSettings() = context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + context.packageName)))
                        Entry(stringResource(R.string.setup_row_microphone),
                            value = stringResource(if (setup.mic) R.string.setup_allowed else R.string.setup_not_allowed),
                            action = changeMicrophone)
                        Rule(); Entry(stringResource(R.string.settings_keyboard), value = stringResource(when {
                            setup.chosen -> R.string.setup_keyboard_in_use
                            setup.enabled -> R.string.setup_keyboard_not_chosen
                            else -> R.string.keyboard_off
                        }), action = {
                            // Turned on but not chosen: Android's switcher. Else its list, where Hox is turned on and off.
                            if (setup.enabled && !setup.chosen) context.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                            else android(Settings.ACTION_INPUT_METHOD_SETTINGS)
                        })
                        Rule(); Entry(stringResource(R.string.settings_keyboard_layout),
                            value = selectedLayout?.label ?: stringResource(R.string.settings_automatic), action = { open(Page.Layout) })
                        Rule(); Entry(stringResource(R.string.setup_row_photos), value = stringResource(when (screenshotAccess) {
                            ScreenshotRules.Access.Full -> R.string.setup_photos_all
                            ScreenshotRules.Access.Partial -> R.string.setup_photos_some
                            ScreenshotRules.Access.None -> R.string.setup_photos_none
                        }), action = {
                            if (screenshotAccess == ScreenshotRules.Access.Full) appSettings() else askPhotos.launch(photoPermissions)
                        })
                        Rule(); Entry(stringResource(R.string.model_title),
                            value = modelName(activeModel, selectedCustomModel, canDictate, moxOn),
                            action = { open(Page.SpeechModels) })
                        Rule(); Toggle(Mox.DISPLAY_NAME, stringResource(R.string.mox_switch_detail), moxOn) { Mox.setOn(context, it) }
                        if (typeInApp) { Rule(); typeRow() }
                        Rule(); Entry(stringResource(R.string.home_run_setup), action = { setupPage(1) })
                    }
                    Page.WhatsNew -> {
                        val update = UpdateCenter.state.appUpdate
                        WhatsNewPage(changelogEntries, remember(update) {
                            update?.let { comingEntry(it.version, it.changelog) }?.takeUnless { it.empty }
                        })
                    }
                    Page.PrivacyKeeps -> {
                        // Everything kept, one row per kind: rows with no arrow, so they read as a list, not as links.
                        Label(stringResource(R.string.settings_privacy_labs), muted = true, size = 14)
                        Card {
                            listOf(R.string.learn_fixes to R.string.settings_privacy_lab_fixes,
                                R.string.clipboard_history to R.string.settings_privacy_lab_clipboard,
                                R.string.section_typing to R.string.settings_privacy_typing,
                                R.string.settings_personal_dictionary to R.string.settings_privacy_dictionary,
                                R.string.names_and_terms to R.string.settings_privacy_names,
                                R.string.replacements_row to R.string.settings_privacy_replacements,
                                R.string.signature to R.string.settings_privacy_signature,
                                R.string.pinned_emoji to R.string.settings_privacy_pinned_emoji).forEachIndexed { i, (name, keeps) ->
                                if (i != 0) Rule()
                                Entry(stringResource(name), stringResource(keeps))
                            }
                        }
                        Label(stringResource(R.string.settings_privacy_speech_requests), muted = true, size = 14)
                        Label(stringResource(R.string.settings_privacy_feedback), muted = true, size = 14)
                        // Hox Preview's update check; Play builds have none.
                        stringResource(R.string.settings_privacy_updates).takeIf { it.isNotEmpty() }?.let {
                            Label(it, muted = true, size = 14)
                        }
                        Card { Entry(stringResource(R.string.settings_privacy_policy), action = { open(Page.Policy) }) }
                    }
                    Page.MoreOptions -> {
                        Section(stringResource(R.string.section_typing))
                        Card {
                            Entry(stringResource(R.string.hold_space), stringResource(R.string.hold_space_detail),
                                value = stringResource(holdSpace.label), action = { open(Page.Holds) })
                            Rule(); Entry(stringResource(R.string.hold_delay), stringResource(R.string.hold_delay_detail),
                                value = stringResource(holdDelay.label), action = { open(Page.HoldDelays) })
                            Rule(); Toggle(stringResource(R.string.delete_words), stringResource(R.string.delete_words_detail),
                                deleteWords) { typing.deleteWords = it }
                            Rule(); Toggle(stringResource(R.string.smart_quotes), stringResource(R.string.smart_quotes_detail),
                                smartQuotes) { typing.smartQuotes = it }
                            // With Type in the app, its row is on the Models page.
                            if (!typeInApp) {
                                Rule(); Toggle(stringResource(R.string.late_correction), stringResource(R.string.late_correction_detail),
                                    lateCorrection, change = switchType)
                            }
                            Rule(); Toggle(stringResource(R.string.settings_swear_words), stringResource(R.string.settings_swear_words_detail),
                                swearWords) { typing.suggestSwearWords = it }
                            // One toggle for the three emoji switches: on while any is on, and it sets all three.
                            Rule(); Toggle(stringResource(R.string.emoji_extras), stringResource(R.string.emoji_extras_detail),
                                emojiExtrasOn(emojiSuggestions, emojiSearch, emojiFavourites)) { on ->
                                typing.emojiSuggestions = on; typing.emojiSearch = on; typing.emojiFavourites = on
                            }
                            Rule(); Toggle(stringResource(R.string.password_manager_suggestions),
                                stringResource(R.string.password_manager_suggestions_detail),
                                passwordManager) { typing.passwordManagerSuggestions = it }
                            if (passwordManager) {
                                Rule(); Entry(stringResource(R.string.password_manager_service),
                                    stringResource(R.string.password_manager_service_detail),
                                    autofillService ?: stringResource(R.string.password_manager_none),
                                    { AutofillSettings.openChooser(context) }, titleLines = 2, noteLines = 6)
                            }
                            Rule(); Toggle(stringResource(R.string.hardware_keyboard), stringResource(R.string.hardware_keyboard_detail),
                                hardwareKeyboard) { typing.hardwareKeyboard = it }
                        }
                    }
                    Page.Sounds -> SoundsPage(dictationSounds, soundSet) { on, set ->
                        speech.dictationSounds = on
                        if (set != null) speech.soundSet = set
                        if (!on) DictationSounds.release()
                    }
                    Page.Signature -> {
                        Card {
                            Toggle(stringResource(R.string.signature), stringResource(R.string.signature_detail),
                                signature) { speech.signature = it }
                            if (signature) {
                                Rule()
                                val ink = colorResource(R.color.ink)
                                val problem = Signature.textProblem(signatureDraft)
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    BasicTextField(value = signatureDraft, onValueChange = {
                                        signatureDraft = it
                                        // An invalid draft never replaces the saved line.
                                        if (Signature.textProblem(it) == null) speech.signatureText = it.trim()
                                    }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                                        textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
                                        cursorBrush = SolidColor(ink), decorationBox = { field ->
                                            Box { if (signatureDraft.isEmpty()) Label(stringResource(R.string.signature_default), muted = true); field() }
                                        })
                                    if (problem != null) Label(stringResource(when (problem) {
                                        Signature.Problem.Line -> R.string.signature_one_line
                                        Signature.Problem.Length -> R.string.signature_too_long
                                    }), size = 13, muted = true)
                                }
                                Rule()
                                Toggle(stringResource(R.string.signature_same_line), null,
                                    signatureSameLine) { speech.signatureSameLine = it }
                            }
                        }
                    }
                    Page.VoiceBar -> Card {
                        VoiceBarChoice.entries.forEachIndexed { i, choice ->
                            if (i != 0) Rule()
                            Entry(stringResource(choice.label), value = if (choice == voiceBar) "✓" else "", selected = choice == voiceBar, action = {
                                val (only, fromMenu, first) = voiceBarFlags(choice)
                                val tap = voiceBarTap(choice, voiceBar, voiceOnly)
                                // Re-tapping the shown choice re-applies the voice subtype (Android's own settings
                                // may have unticked it) but rewrites nothing: a combination an older version saved
                                // keeps its hidden switches.
                                if (tap.applySubtype) VoiceOnly.setEnabledFromSettings(context, only)
                                if (tap.writeFlags) {
                                    typing.voiceOnly = only
                                    typing.voiceBarFromMenu = fromMenu
                                    typing.voiceBarFirst = first
                                }
                                open(Page.Dictation)
                            })
                        }
                    }
                    Page.Holds -> Card {
                        HoldSpace.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), stringResource(it.detail),
                                value = if (it == holdSpace) "✓" else "", selected = it == holdSpace, action = { typing.holdSpace = it; open(Page.MoreOptions) })
                        }
                    }
                    Page.HoldDelays -> Card {
                        // Names only: no milliseconds anywhere.
                        HoldDelay.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label),
                                value = if (it == holdDelay) "✓" else "", selected = it == holdDelay, action = { typing.holdDelay = it; open(Page.MoreOptions) })
                        }
                    }
                    Page.Styles -> Card {
                        Style.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), stringResource(it.detail),
                                value = if (it == style) "✓" else "", selected = it == style, action = { speech.style = it; open(Page.Dictation) })
                        }
                    }
                    Page.Language -> Card {
                        // While Mox is the active model, only Automatic plus the languages Mox writes; a saved
                        // language Mox cannot write stays listed and marked.
                        val writes = remember(moxCodes) { moxCodes.mapNotNull { DictationLanguage.matching(it) }.toSet() }
                        val choices = if (moxActive) moxLanguageChoices(moxCodes, selectedLanguage)
                            else listOf(null) + DictationLanguage.entries
                        // The page opens with the chosen language in view; a rotation keeps the person's place.
                        val chosen = remember { BringIntoViewRequester() }
                        var shown by rememberSaveable { mutableStateOf(false) }
                        LaunchedEffect(Unit) {
                            if (shown) return@LaunchedEffect
                            withFrameNanos {}
                            chosen.bringIntoView()
                            shown = true
                        }
                        choices.forEachIndexed { i, choice ->
                            if (i != 0) Rule()
                            val moxCannotWrite = moxActive && choice != null && writes.isNotEmpty() && choice !in writes
                            Box(if (choice == selectedLanguage) Modifier.bringIntoViewRequester(chosen) else Modifier) {
                                Entry(choice?.label ?: stringResource(R.string.settings_automatic),
                                    when {
                                        moxCannotWrite -> stringResource(R.string.mox_cannot_write)
                                        choice != null -> null
                                        automaticChoices.size > 1 -> languageList
                                        else -> languageList + ". " + stringResource(R.string.dictation_language_automatic_detail)
                                    },
                                    if (choice == selectedLanguage) "✓" else "",
                                    selected = choice == selectedLanguage,
                                    action = { speech.language = choice; open(Page.Dictation) })
                            }
                        }
                    }
                    Page.Layout -> Card {
                        // Layouts and dictation languages are separate lists that happen to match today. The
                        // removed Arabic switch's layout is not offered; a saved one already fell back above.
                        val choices = listOf(null) + Spoken.available(false)
                        choices.forEachIndexed { i, choice ->
                            if (i != 0) Rule()
                            Entry(choice?.label ?: stringResource(R.string.settings_automatic),
                                if (choice != null) null else stringResource(R.string.settings_layout_automatic_detail),
                                if (choice == selectedLayout) "✓" else "",
                                selected = choice == selectedLayout,
                                action = { typing.layout = choice; if (fromSetup == Page.Layout) open(Page.SetupStates, back = true) else open(Page.Keyboard) })
                        }
                    }
                    Page.SecondLanguage -> Card {
                        // The layout's own language is not offered: the engine ignores a second language equal to
                        // the primary one, so offering it would show a choice that does nothing. A stored one is
                        // ignored the same way, and Off shows as chosen.
                        val effective = secondLanguage?.takeIf { it.layoutCode != layoutLanguageCode }
                        Entry(stringResource(R.string.keyboard_off), value = if (effective == null) "✓" else "", selected = effective == null,
                            action = { typing.secondLanguage = null; open(Page.Keyboard) })
                        Spoken.available(false).filter { it.hasModel && TypingModel.hasPack(context.assets, it.layoutCode) && it.layoutCode != layoutLanguageCode }.forEach {
                            Rule(); Entry(it.label, value = if (it == effective) "✓" else "", selected = it == effective,
                                action = { typing.secondLanguage = it; open(Page.Keyboard) })
                        }
                    }
                    Page.Height -> Card {
                        // Gboard's list of heights, Normal in the middle; the keyboard changes the next time it opens.
                        KeyboardHeight.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == height) "✓" else "", selected = it == height,
                                action = { typing.height = it; open(Page.Keyboard) })
                        }
                    }
                    Page.Theme -> Card {
                        com.oddbitlab.hox.Theme.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == theme) "✓" else "", selected = it == theme,
                                action = { com.oddbitlab.hox.Theme.choose(context, it); open(Page.Home) })
                        }
                    }
                    Page.SpeechModels -> {
                        val cleanupStore = remember { ModelCleanupStore(context) }
                        val storedModels = remember(modelsRevision, revision, activeModel) { ModelStorage.list(context, activeModel) }
                        val activeKey = activeModel.customId ?: activeModel.kind.name
                        val loadedOnce = activeModel.customId?.let(cleanupStore::loaded) == true
                        val cleanup = ModelStorage.replacementOffer(activeModel, storedModels, loadedOnce,
                            cleanupStore.offered(activeKey))
                        val builtins = storedModels.filter { !it.custom }.mapNotNull { stored ->
                            when (stored.id) {
                                "whisper-small" -> SpeechModelKind.WhisperSmall
                                "parakeet" -> SpeechModelKind.Parakeet
                                else -> null
                            }?.let { it to megabytes(stored.sizeBytes) }
                        }.toMap()
                        SpeechModelsPage(
                            importedModels = importedModels,
                            activeModel = activeModel,
                            whisper = model,
                            tinyBundled = tinyBundled,
                            importJob = modelJob,
                            moxAction = {
                                if (parakeetSupported()) {
                                    // Null with a transfer running means the tap was refused: answer it, don't ignore it.
                                    if (Mox.download(context) == null && ModelStorage.transferActive()) importBusy = true
                                    revision++
                                }
                            },
                            chooseModel = { kind, customId -> chooseModel(kind, customId); revision++ },
                            whisperAction = {
                                if (model !is ModelStore.State.Loading && model != ModelStore.State.Ready) {
                                    if (ModelStorage.transferActive()) importBusy = true else download()
                                }
                            },
                            chooseFile = { chooseCustomModel.launch(arrayOf("*/*")) },
                            openLink = { open(Page.SpeechLink) },
                            cancelImport = { ModelImportJob.cancel() },
                            renameModel = { id, name -> CustomModels.rename(context, id, name); revision++ },
                            deleteModel = { id -> CustomModels.delete(context, id); UpdateCenter.moxChanged(context); revision++ },
                            moxOn = moxOn,
                            onMox = { Mox.setOn(context, it); revision++ },
                            modelUpdate = UpdateCenter.state.modelOffer,
                            modelUpdateJob = updateModelJob,
                            modelUpdateAction = {
                                UpdateCenter.state.modelOffer?.let {
                                    if (ModelStorage.transferActive()) importBusy = true else ModelUpdateJob.start(context, it)
                                }
                            },
                            modelUpdateMobileData = { ModelUpdateJob.useMobileData(context) },
                            modelUpdateCancel = { ModelUpdateJob.cancel() },
                            modelUpdateKeep = { ModelUpdateJob.keepFailedFile(context); revision++ },
                            modelUpdateDiscard = { ModelUpdateJob.discardFailedFile(context); revision++ },
                            // Nothing about Mox's versions is offered while it is switched off.
                            rollbackLabel = rollbackModel?.shownName?.takeIf { moxOn },
                            rollbackAction = { UpdateCenter.rollbackMox(context); revision++ },
                            appUpdateAction = { open(Page.Home) },
                            storageTotalMb = if (storedModels.isEmpty()) null else megabytes(ModelStorage.totalBytes(storedModels)),
                            downloadedBuiltins = builtins,
                            deleteBuiltin = { kind ->
                                val id = if (kind == SpeechModelKind.Parakeet) "parakeet" else "whisper-small"
                                storedModels.firstOrNull { it.id == id }?.let { stored ->
                                    if (ModelStorage.delete(context, stored)) { modelsRevision++; revision++ }
                                }
                            },
                            parakeetSupported = parakeetSupported(),
                            header = {
                                ModelCleanupCard(cleanup,
                                    deleteCleanup = {
                                        cleanup.forEach { ModelStorage.delete(context, it) }
                                        UpdateCenter.moxChanged(context)
                                        cleanupStore.markOffered(activeKey)
                                        modelsRevision++; revision++
                                    },
                                    dismissCleanup = { cleanupStore.markOffered(activeKey); modelsRevision++ })
                            },
                            importMobileData = { ModelImportJob.useMobileData(context) },
                            importBusy = importBusy,
                        )
                    }
                    Page.SpeechLink -> {
                        val uiState = when (val job = modelJob) {
                            is ModelImportJob.State.WaitingForWifi -> if (job.source == ModelImportJob.Source.Link) ModelLinkUiState.WaitingForWifi(job.totalBytes) else ModelLinkUiState.Empty
                            is ModelImportJob.State.Copying -> if (job.source == ModelImportJob.Source.Link) ModelLinkUiState.Downloading(job.copiedBytes, job.totalBytes) else ModelLinkUiState.Empty
                            is ModelImportJob.State.Done -> if (job.source == ModelImportJob.Source.Link) ModelLinkUiState.Done(job.model.shownName) else ModelLinkUiState.Empty
                            is ModelImportJob.State.Failed -> if (job.source == ModelImportJob.Source.Link) {
                                if (job.problem == ModelJobProblem.PrivateFile) ModelLinkUiState.PrivateFile else ModelLinkUiState.Failed(job.problem, job.neededBytes)
                            } else ModelLinkUiState.Empty
                            else -> if (linkInvalid) ModelLinkUiState.Invalid
                                else if (importBusy) ModelLinkUiState.Busy else ModelLinkUiState.Empty
                        }
                        ModelLinkSheet(linkDraft, uiState,
                            changeText = { linkDraft = it; linkInvalid = false }, paste = ::pasteLink, download = ::downloadLink,
                            useMobileData = { ModelImportJob.useMobileData(context) }, cancel = { ModelImportJob.cancel() },
                            openInDrive = {
                                lastLink?.let { link -> context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link.original))) }
                            })
                    }
                    Page.Problems -> ProblemsPage(initialArea = problemsInitialArea,
                        onOpenDiagnostics = if (BuildConfig.DIAGNOSTICS) ({ open(Page.Diagnostics) }) else null)
                    Page.Diagnostics -> if (BuildConfig.DIAGNOSTICS) DiagnosticsPage()
                    Page.Policy, Page.Licences, Page.Licence -> {
                        val asset = when (page) { Page.Policy -> privacyPolicyAsset(); Page.Licences -> "licenses/credits.txt"; else -> "licenses/$licence" }
                        val text = remember(asset) { context.assets.open(asset).bufferedReader().use { it.readText() } }
                        SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { Document(text) } }
                        // The credits name these files; each opens here.
                        if (page == Page.Licences) Card {
                            licenceFiles(context).forEachIndexed { i, file ->
                                if (i != 0) Rule()
                                Entry(file, action = { licence = file; open(Page.Licence) })
                            }
                        }
                    }
                }
            }
            }
        } }
    }
}

/** A big button's label is centred line by line at large text only, where it can wrap: at normal size a centred
 * line lands a fraction of a pixel off. */
@Composable internal fun wrappedAlign() = if (LocalDensity.current.fontScale > 1f) TextAlign.Center else null

/** [width] wide; only a word that does not fit in it widens the box, with [side] on each side of the word. */
private fun Modifier.widthForWord(width: Dp, side: Dp) = layout { measurable, constraints ->
    val word = measurable.maxIntrinsicWidth(constraints.maxHeight)
    val wanted = if (word <= width.roundToPx()) width.roundToPx() else word + 2 * side.roundToPx()
    val fixed = wanted.coerceAtMost(constraints.maxWidth)
    val placeable = measurable.measure(constraints.copy(minWidth = fixed, maxWidth = fixed))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/** The Sounds page: Off, then the sets. Off silences dictation and frees the loaded sounds; a set turns
 * sounds on and plays a short dictation in it, and the page stays open to try another. */
@Composable private fun SoundsPage(on: Boolean, chosen: SoundSet, choose: (Boolean, SoundSet?) -> Unit) {
    val context = LocalContext.current
    Card {
        Entry(stringResource(R.string.keyboard_off), value = if (!on) "✓" else "", selected = !on, action = { choose(false, null) })
        SoundSet.entries.forEach { set ->
            Rule()
            Entry(stringResource(set.label), stringResource(set.character),
                value = if (on && set == chosen) "✓" else "", selected = on && set == chosen,
                action = { choose(true, set); DictationSounds.audition(context, set) })
        }
    }
}

/** Text that wraps: at Android's largest font size, or in a longer language, a line cut off with … says nothing. */
@Composable internal fun Label(text: String, size: Int = 16, weight: FontWeight = FontWeight.Normal,
                              muted: Boolean = false, inverted: Boolean = false, lines: Int = Int.MAX_VALUE, mod: Modifier = Modifier,
                              align: TextAlign? = null) {
    BasicText(text, mod, style = TextStyle(fontFamily = inter, fontWeight = weight, fontSize = size.sp,
        lineHeight = (size + 5).sp, color = colorResource(if (inverted) R.color.page else if (muted) R.color.quiet else R.color.ink),
        textAlign = align ?: TextAlign.Unspecified), maxLines = lines, overflow = TextOverflow.Ellipsis)
}
/** Plain text as paragraphs: hard-wrapped lines joined so they wrap to the screen, and a short first line
 * with no closing punctuation (the policy's section names) set as a heading. */
@Composable private fun Document(text: String) {
    for (block in text.trim().split(Regex("\\n\\s*\\n"))) {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) continue
        val titled = lines.size > 1 && lines[0].length <= 40 && lines[0].last() !in ".,:;!?)"
        if (titled) Column { Label(lines[0], size = 15, weight = FontWeight.SemiBold); Label(reflow(lines.drop(1)), size = 14) }
        else Label(reflow(lines), size = 14)
    }
}
/** Joins a line to the next unless it ends a sentence or a list entry, or ends with an address. */
private fun reflow(lines: List<String>) = buildString {
    for ((i, line) in lines.withIndex()) {
        append(line)
        if (i == lines.lastIndex) break
        val ends = line.last() in ".:;!?)" || line.substringAfterLast(' ').startsWith("http")
        append(if (ends) "\n" else " ")
    }
}
/** A small title over a group of rows. */
@Composable internal fun Section(title: String, mod: Modifier = Modifier) {
    Label(title, muted = true, size = 13, weight = FontWeight.SemiBold,
        mod = mod.padding(start = 16.dp, top = 4.dp).offset(y = 8.dp).semantics { heading() })
}
@Composable internal fun Action(text: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center) { Label(text, weight = FontWeight.Medium, size = 15) }
}
@Composable internal fun Card(mod: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(mod.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colorResource(R.color.sheet)), content = content)
}
@Composable internal fun Rule() {
    Spacer(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(colorResource(R.color.rule)))
}
@Composable internal fun RowScope.RowTitle(title: String, note: String?, noteLines: Int = Int.MAX_VALUE, titleLines: Int = Int.MAX_VALUE,
                                           muted: Boolean = false) {
    Column(Modifier.weight(1f)) {
        Label(title, weight = FontWeight.Medium, lines = titleLines, muted = muted)
        if (note != null) Label(note, size = 13, muted = true, lines = noteLines)
    }
}
@Composable internal fun Entry(title: String, note: String? = null, value: String = "›", action: (() -> Unit)? = null,
                               titleLines: Int = Int.MAX_VALUE, noteLines: Int = Int.MAX_VALUE,
                               selected: Boolean? = null) {
    // A pick-one row (selected given) announces the current choice as selected, with the radio role setup's
    // choices use; every other row stays a plain button. The visible ✓ is unchanged either way.
    val click = if (action == null) Modifier
    else if (selected != null) Modifier.selectable(selected, role = Role.RadioButton, onClick = action)
    else Modifier.clickable(role = Role.Button, onClick = action)
    // At the largest text sizes a word has no room beside the title and would break in the middle: it goes under it.
    if (action != null && value.length > 3 && LocalDensity.current.fontScale >= 1.5f) {
        Column(Modifier.fillMaxWidth().then(click).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.Center) {
            Row { RowTitle(title, note, noteLines, titleLines) }
            Label(value, muted = true, size = 15)
        }
        return
    }
    Row(Modifier.fillMaxWidth().then(click).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, note, noteLines, titleLines)
        if (action != null && value.isNotEmpty()) Label(value, muted = true, size = if (value == "›") 22 else 15,
            mod = Modifier.widthIn(max = 140.dp), align = TextAlign.End)
    }
}
@Composable internal fun Toggle(title: String, note: String?, on: Boolean, enabled: Boolean = true, noteLines: Int = Int.MAX_VALUE,
                                change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RowTitle(title, note, noteLines, muted = !enabled)
        SwitchMark(on)
    }
}

/** The switch drawn at the end of a [Toggle] row. */
@Composable internal fun SwitchMark(on: Boolean) {
    Box(Modifier.size(38.dp, 23.dp).background(colorResource(if (on) R.color.ink else R.color.modifier), RoundedCornerShape(50))
        .padding(3.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        // Off, the quiet colour is 4.3:1 or more on the track in both themes; the key colour was 1.5:1 or less.
        Spacer(Modifier.size(17.dp).background(colorResource(if (on) R.color.page else R.color.quiet), RoundedCornerShape(50)))
    }
}
