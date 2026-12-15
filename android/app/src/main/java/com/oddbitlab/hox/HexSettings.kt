package com.oddbitlab.hox

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.oddbitlab.hox.diagnostics.DiagnosticsPage
import com.oddbitlab.hox.feedback.Feedback
import com.oddbitlab.hox.feedback.FeedbackForm
import com.oddbitlab.hox.keyboard.KeyColor
import com.oddbitlab.hox.keyboard.ClipboardHistory
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.keyboard.Screenshots
import com.oddbitlab.hox.keyboard.hexClip
import com.oddbitlab.hox.keyboard.VoiceOnly
import com.oddbitlab.hox.problems.HexProblems
import com.oddbitlab.hox.problems.ProblemArea
import com.oddbitlab.hox.problems.HoxFeedback
import com.oddbitlab.hox.problems.ProblemsPage
import com.oddbitlab.hox.keyboard.HoldDelay
import com.oddbitlab.hox.keyboard.HoldSpace
import com.oddbitlab.hox.keyboard.KeyboardHeight
import com.oddbitlab.hox.speech.*
import com.oddbitlab.hox.typing.AdaptiveTouchModel
import com.oddbitlab.hox.typing.AdaptiveTouchStore
import com.oddbitlab.hox.typing.TypingPreferences
import com.oddbitlab.hox.updates.Updates
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.UpdateCenter
import com.oddbitlab.hox.words.ImportedWordsRows
import com.oddbitlab.hox.words.WordReplacementsPage
import com.oddbitlab.hox.words.WordsFilePage
import com.oddbitlab.hox.words.WordsRows
import com.oddbitlab.hox.words.WordsStore

private enum class Page(val title: Int) {
    Home(R.string.app_name), Dictation(R.string.settings_dictation), Keyboard(R.string.settings_keyboard), ClipboardSettings(R.string.keyboard_menu_clipboard),
    Models(R.string.settings_models), About(R.string.settings_about),
    Labs(R.string.settings_labs),
    Language(R.string.settings_dictation_language), Layout(R.string.settings_keyboard_layout), Height(R.string.settings_keyboard_height),
    CpuThreads(R.string.cpu_threads), AutoStop(R.string.auto_stop_after),
    Styles(R.string.settings_style),
    Policy(R.string.settings_privacy_policy), Licences(R.string.settings_licences), Licence(R.string.settings_licences),
    Feedback(R.string.feedback_send_feedback), Diagnostics(R.string.diagnostics), Problems(R.string.problems_title),
    PrivacyKeeps(R.string.privacy_what_kept),
    Replacements(R.string.words_replacements), WordsFile(R.string.words_file), KeyColors(R.string.key_color),
    HoldDelays(R.string.hold_delay), Holds(R.string.hold_space), SecondLanguage(R.string.second_language), Theme(R.string.theme), Sounds(R.string.dictation_sound), SpeechModels(R.string.speech_models),
    SpeechLink(R.string.link_page_title);
    val parent get() = when (this) {
        Diagnostics, KeyColors, HoldDelays, Sounds, CpuThreads -> Labs
        Language, Styles, Replacements, WordsFile, SpeechModels, AutoStop -> Dictation
        SpeechLink -> SpeechModels
        Layout, Height, Holds, SecondLanguage -> Keyboard
        Policy, Licences, PrivacyKeeps -> About
        Models, About -> Home
        Licence -> Licences
        else -> Home
    }
}

/** A dictation style's name, in the app and the keyboard's menu. */
internal val Style.label get() = when (this) {
    Style.Polished -> R.string.style_polished
    Style.Casual -> R.string.style_casual
    Style.Notes -> R.string.style_notes
    Style.Verbatim -> R.string.style_verbatim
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

/** A Labs › Keyboard › Hold delay step's name. */
internal val HoldDelay.label get() = when (this) {
    HoldDelay.VeryShort -> R.string.hold_delay_very_short
    HoldDelay.Short -> R.string.hold_delay_short
    HoldDelay.Default -> R.string.hold_delay_default
    HoldDelay.Long -> R.string.hold_delay_long
}

/** A Labs › Keyboard › Hold space choice's name. */
internal val HoldSpace.label get() = when (this) {
    HoldSpace.Languages -> R.string.hold_space_languages
    HoldSpace.Cursor -> R.string.hold_space_cursor_choice
    HoldSpace.Dictation -> R.string.hold_space_dictation
}

/** A Labs › Keyboard › Hold space choice's line under its name. */
private val HoldSpace.detail get() = when (this) {
    HoldSpace.Languages -> R.string.hold_space_languages_detail
    HoldSpace.Cursor -> R.string.hold_space_cursor_detail_choice
    HoldSpace.Dictation -> R.string.hold_space_dictation_detail
}

/** Faster English dictation's download problem, on its Labs row and the Dictation page's line. */
private fun fastEnglishProblem(problem: ModelStore.Problem) = when (problem) {
    ModelStore.Problem.Connection -> R.string.fast_english_no_connection
    ModelStore.Problem.Space -> R.string.fast_english_no_space
    ModelStore.Problem.Server -> R.string.fast_english_stopped
}

/** Licence files the credits name, in the order they appear in assets/licenses. */
private fun licenceFiles(context: Context) =
    context.assets.list("licenses").orEmpty().filter { it != "credits.txt" }.sorted()

@Composable
internal fun HexSettings(setup: Setup, speech: SpeechPreferences, typing: TypingPreferences,
                         model: ModelStore.State, download: () -> Unit, phase: SpeechPhase, transcript: String,
                         notice: String?, dictate: () -> Unit, cancel: () -> Unit, clear: () -> Unit, setupPage: (Int) -> Unit,
                         systemSettings: () -> Unit, startPage: String? = null) {
    var page by rememberSaveable(startPage) {
        mutableStateOf(when (startPage) {
            MainActivity.PAGE_KEYBOARD -> Page.Keyboard
            MainActivity.PAGE_CLIPBOARD -> Page.ClipboardSettings
            MainActivity.PAGE_DIAGNOSTICS -> if (BuildConfig.DIAGNOSTICS) Page.Diagnostics else Page.Home
            else -> Page.Home
        })
    }
    var licence by rememberSaveable { mutableStateOf("") }
    var practice by remember { mutableStateOf("") }
    val context = LocalContext.current
    // The activity and the IME write the same preferences.
    // Observe them even while trying the keyboard inside this page.
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val stores = listOf("speech", "typing", com.oddbitlab.hox.Theme.FILE, AdaptiveTouchStore.FILE, ModelChoiceStore.FILE, "customModels").map { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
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
    // What Automatic dictates in: one language, or with Labs › Automatic listens for the language those it chooses among.
    val automaticChoices = remember(revision, LocalConfiguration.current) { speech.automaticCandidates }
    val listenForLanguage = remember(revision) { speech.listenForLanguage }
    val selectedLanguage = remember(revision) { speech.language }
    val listening = selectedLanguage == null && automaticChoices.size > 1
    val languageList = automaticChoices.joinToString(stringResource(R.string.language_list_separator)) { it.label }
    val selectedLayout = remember(revision) { typing.layout?.takeIf { !it.labs || (it == Spoken.Arabic && typing.arabicLayout) } }
    val height = remember(revision) { typing.height }
    val style = remember(revision) { speech.style }
    val translate = remember(revision) { speech.translation }
    val translatable = remember(revision, LocalConfiguration.current) { speech.translatable }
    val noiseReduction = remember(revision) { speech.noiseReduction }
    val autoStop = remember(revision) { speech.autoStop }
    val clean = remember(revision) { speech.clean }
    // Cleanup repairs English, Spanish, German and Norwegian. Automatic can choose among several:
    // one without rules is enough that a switch reading On would promise a cleanup nothing runs.
    val cleanAvailable = remember(revision, LocalConfiguration.current) {
        (if (selectedLanguage != null) listOf(selectedLanguage) else automaticChoices).all { SpokenCleanup.supports(it.code) }
    }
    val lowercase = remember(revision) { speech.lowercase }
    val endWithPeriod = remember(revision) { speech.endWithPeriod }
    val formatLists = remember(revision) { speech.formatLists }
    val spokenPunctuation = remember(revision) { speech.spokenPunctuation }
    val customVocabulary = remember(revision) { speech.customVocabulary }
    // An import or its Undo changes the terms under the editor, so it reloads them.
    val words = remember(context) { WordsStore(context) }
    val imports = remember(revision) { words.imports }
    var vocabularyDraft by remember(imports) { mutableStateOf(speech.vocabularyTerms.joinToString("\n")) }
    val signature = remember(revision) { speech.signature }
    val signatureSameLine = remember(revision) { speech.signatureSameLine }
    val fastEnglish = remember(revision) { speech.fastEnglish }
    val cpuThreads = remember(revision) { speech.cpuThreads }
    val updateModelJob = ModelUpdateJob.state.collectAsState().value
    val importedModels = remember(revision, updateModelJob) { CustomModels.list(context) }
    val selectedCustomModel = remember(revision, updateModelJob) { CustomModels.selected(context) }
    val rollbackModel = remember(revision, updateModelJob) {
        UpdateCenter.moxPrevious(context)?.let { previous -> importedModels.firstOrNull { it.id == previous } }
    }
    val modelJob = ModelImportJob.state.collectAsState().value
    val chooseCustomModel = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) ModelImportJob.startFile(context, uri, CustomModels.details(context, uri))
    }
    var linkDraft by rememberSaveable { mutableStateOf("") }
    var linkInvalid by rememberSaveable { mutableStateOf(false) }
    var lastLink by remember { mutableStateOf<ModelLink?>(null) }
    fun pasteLink() {
        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
            ?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!clip.isNullOrBlank()) { linkDraft = clip.trim(); linkInvalid = false }
    }
    fun downloadLink() {
        when (val parsed = ModelLinks.parse(linkDraft)) {
            is LinkParse.Accepted -> {
                linkInvalid = false
                lastLink = parsed.link
                ModelImportJob.startLink(context, parsed.link)
            }
            is LinkParse.Rejected -> linkInvalid = true
        }
    }
    val pickModel = remember(revision) { speech.pickModel }
    val learnFixes = remember(revision) { speech.learnFixes }
    val fixStore = remember(context) { DictationFixStore(context) }
    val learnedFixes = remember(revision, learnFixes) { if (learnFixes) fixStore.learned() else emptyList() }
    val disabledFixes = remember(revision, learnFixes) { if (learnFixes) fixStore.disabled() else emptySet() }
    // The lab off stops learning and applying, not the records already on the phone: Delete stays reachable.
    val storedFixes = remember(revision) { fixStore.hasRecords() }
    var forgetting by remember { mutableStateOf(false) }
    val english = ModelStore.english.state.collectAsState().value
    // The bundled Whisper tiny asset, when this build carries one (a Gradle build always does).
    val tinyBundled = remember { runCatching { context.assets.open("whisper-tiny.bin").close(); true }.getOrDefault(false) }
    val activeModel = activeSpeechModel(selectedCustomModel?.id, fastEnglish, english == ModelStore.State.Ready,
        model == ModelStore.State.Ready, tinyBundled)
    val packageInfo = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val changelogEntries = remember { Changelog.load(context) }
    val whatsNewStore = remember { WhatsNewStore(context) }
    var showWhatsNew by rememberSaveable {
        mutableStateOf(whatsNewStore.shouldShow(packageInfo.longVersionCode) &&
            Changelog.current(context, packageInfo.versionName ?: "") != null)
    }
    var modelsRevision by remember { mutableIntStateOf(0) }
    var signatureDraft by remember { mutableStateOf(speech.signatureText) }
    val emojiSuggestions = remember(revision) { typing.emojiSuggestions }
    val emojiSearch = remember(revision) { typing.emojiSearch }
    val emojiFavourites = remember(revision) { typing.emojiFavourites }
    val keyboardTools = remember(revision) { typing.keyboardTools }
    val toolsBetweenWords = remember(revision) { typing.toolsBetweenWords }
    val clipboardHistory = remember(revision) { typing.clipboardHistory }
    val offerCopied = remember(revision) { typing.offerCopied }
    val offerScreenshot = remember(revision) { typing.offerScreenshot }
    val clipboardInPasswords = remember(revision) { typing.clipboardInPasswords }
    val smartQuotes = remember(revision) { typing.smartQuotes }
    val swipeDeleteLetters = remember(revision) { typing.swipeDeleteLetters }
    val holdSpace = remember(revision) { typing.holdSpace }
    val secondLanguage = remember(revision) { typing.secondLanguage }
    val theme = remember(revision) { com.oddbitlab.hox.Theme.current(context) }
    val marksTakeFixSpace = remember(revision) { typing.marksTakeFixSpace }
    val marksKeepSpace = remember(revision) { typing.marksKeepSpace }
    val holdClick = remember(revision) { typing.holdClick }
    val slideTicks = remember(revision) { typing.slideTicks }
    val closingQuoteTakesSpace = remember(revision) { typing.closingQuoteTakesSpace }
    val swiftKeyLayout = remember(revision) { typing.swiftKeyLayout }
    val compactGerman = remember(revision) { typing.compactGerman }
    val hungarianQwerty = remember(revision) { typing.hungarianQwerty }
    val arabicLayout = remember(revision) { typing.arabicLayout }
    val learnWords = remember(revision) { typing.learnWords }
    val adaptiveTouch = remember(revision) { typing.adaptiveTouch }
    val fastTaps = remember(revision) { typing.fastTaps }
    val letterSpaces = remember(revision) { typing.letterSpaces }
    val shiftedWords = remember(revision) { typing.shiftedWords }
    // Labs › Keyboard › Adaptive touch: how far it has learned (labelled taps on one key plane, and whether any reads your
    // own centres), and whether the phone keeps averages, which Reset touch learning removes even with the lab off.
    val touchStatus = remember(revision, adaptiveTouch) {
        if (adaptiveTouch) AdaptiveTouchStore.get(context).let { it.taps to it.anyActive } else null
    }
    val touchStored = remember(revision) { AdaptiveTouchStore.stored(context) }
    var resettingTouch by remember { mutableStateOf(false) }
    val passwordManager = remember(revision) { typing.passwordManagerSuggestions }
    val autofillService = remember(systemRevision) { AutofillSettings.serviceLabel(context) }
    var photosRevision by remember { mutableIntStateOf(0) }
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { photosRevision++ }
    val screenshotAccess = remember(photosRevision) { Screenshots.access(context) }
    val voiceOnly = remember(revision) { typing.voiceOnly }
    val voiceBarFromMenu = remember(revision) { typing.voiceBarFromMenu }
    val voiceBarFirst = remember(revision) { typing.voiceBarFirst }
    val hexKeyLeft = remember(revision) { typing.hexKeyLeft }
    val volumeInMenu = remember(revision) { typing.volumeInMenu }
    val recentLanguagesFirst = remember(revision) { typing.recentLanguagesFirst }
    // Labs › Dictate from Quick Settings is the tile service's enabled state, not a preference.
    var quickDictation by remember { mutableStateOf(QuickDictation.enabled(context)) }
    // Labs › Keyboard › Answer apps' speech requests is the speech activity's enabled state, not a preference.
    var speechRequests by remember { mutableStateOf(SpeechRequests.enabled(context)) }
    // Labs › Dictation › Speech recognizer for apps is the recognition service's enabled state, not a preference.
    var speechRecognizer by remember { mutableStateOf(SpeechRecognizerLab.enabled(context)) }
    val dictationSounds = remember(revision) { speech.dictationSounds }
    val soundSet = remember(revision) { speech.soundSet }
    val keyColors = remember(revision) { typing.keyColors }
    val keyColor = remember(revision) { typing.keyColor }
    val hardwareKeyboard = remember(revision) { typing.hardwareKeyboard }
    val holdDelay = remember(revision) { typing.holdDelay }
    val testOnHome = remember(revision) { typing.testKeyboardOnHome }
    // A hidden field or leaving Labs shows the saved line again, never an unsaved draft.
    LaunchedEffect(page, signature) { if (page != Page.Labs || !signature) signatureDraft = speech.signatureText }
    LaunchedEffect(page, learnFixes) { if (page != Page.Labs || !learnFixes) forgetting = false }
    LaunchedEffect(page) { if (page != Page.Keyboard) resettingTouch = false }
    val autoCapitalize = remember(revision) { typing.autoCapitalize }
    val autocorrect = remember(revision) { typing.autocorrect }
    val swearWords = remember(revision) { typing.suggestSwearWords }
    val spatial = remember(revision) { typing.spatial }
    val swipe = remember(revision) { typing.swipe }
    val popups = remember(revision) { typing.popups }
    val haptics = remember(revision) { typing.haptics }
    val letterSymbols = remember(revision) { typing.letterSymbols }
    val numberRow = remember(revision) { typing.numberRow }
    val localCurrency = remember(revision) { typing.localCurrency }
    val problemsRevision by HexProblems.revision.collectAsState()
    val unreadProblems = remember(problemsRevision) { HexProblems.unreadErrorCount(context) }
    var problemsInitialArea by remember { mutableStateOf<ProblemArea?>(null) }
    var problemsParent by remember { mutableStateOf(Page.Home) }
    var clearingClipboard by remember { mutableStateOf(false) }
    // Read on composition: opening the page, a switch or the inline clear confirmation recomputes it. Only counts are used.
    val clipboardItems = ClipboardHistory.items(context)
    var copied by remember(transcript) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(2000); copied = false } }
    fun open(next: Page) {
        // A send in progress keeps the form; leaving it otherwise drops what was written.
        if (page == Page.Feedback && next != Page.Feedback) { if (Feedback.sending) return; Feedback.close() }
        if (phase != SpeechPhase.Idle) cancel(); page = next
    }
    fun parentOf(current: Page) = if (current == Page.Problems) problemsParent else current.parent
    // A Speech models choice, mapped onto the existing settings exactly as Labs' own switch writes them (including
    // Faster English dictation's off-by-hand record), so the two pages cannot disagree.
    fun chooseModel(kind: SpeechModelKind, customId: String? = null) {
        val settings = settingsForModelChoice(kind, customId, speech.fastEnglish)
        CustomModels.select(context, settings.selectedCustomId)
        if (settings.fastEnglish != speech.fastEnglish) {
            speech.fastEnglish = settings.fastEnglish
            speech.fastEnglishOffByHand = ModelChoice.offByHandWhenFasterEnglishTurned(settings.fastEnglish, speech.fastEnglishOffByHand)
        }
    }
    BackHandler(page != Page.Home) { open(parentOf(page)) }
    // Home's dictation result, painted over in the form's picture of Hox: a transcript never leaves the phone.
    var transcriptCard by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var transcriptCut by remember { mutableStateOf(false) }
    // With Labs › Keyboard › Test keyboard on Home, what was typed there is painted over too.
    var practiceCard by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var practiceCut by remember { mutableStateOf(false) }
    var capturing by remember { mutableStateOf(false) }
    val cardRadius = with(LocalDensity.current) { 14.dp.toPx() }
    fun sendFeedback() {
        // Hox never posts the person's report to upstream Hox. Send feedback opens the same user-controlled
        // Android share sheet as Problems & diagnostics; the upstream Feedback implementation remains unused.
        HoxFeedback.open(context)
    }

    Box(Modifier.fillMaxSize().background(colorResource(R.color.page)).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter) {
        key(page) {
            Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column {
                    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (page == Page.Home) Image(painterResource(R.drawable.hex_mark), null, Modifier.size(27.dp),
                            colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
                        else Box(Modifier.size(48.dp).clickable(role = Role.Button) { open(parentOf(page)) },
                            contentAlignment = Alignment.CenterStart) {
                            Image(painterResource(R.drawable.ic_back), stringResource(R.string.back), Modifier.size(24.dp),
                                colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
                        }
                        if (page == Page.Home) Spacer(Modifier.width(10.dp))
                        Label(when {
                            page == Page.Licence -> licence
                            page == Page.Feedback && Feedback.phase is Feedback.Phase.Sent -> stringResource(R.string.feedback_thanks_title)
                            else -> stringResource(page.title)
                        }, size = 26, weight = FontWeight.SemiBold,
                            mod = Modifier.semantics { heading() })
                    }
                    if (page == Page.Home) {
                        val steps = listOf(setup.mic, setup.chosen).count { !it }
                        val status = when {
                            steps > 0 -> pluralStringResource(R.plurals.home_finish_setup, steps, steps)
                            // Setup's download still running after it: the first dictations use the smaller built-in model.
                            model is ModelStore.State.Loading -> stringResource(R.string.home_ready_downloading, model.percent)
                            else -> stringResource(R.string.home_ready)
                        }
                        Row((if (steps > 0) Modifier.clickable(role = Role.Button) { setupPage(1) } else Modifier)
                            .heightIn(min = if (steps > 0) 48.dp else 26.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (steps == 0) {
                                Image(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp),
                                    colorFilter = ColorFilter.tint(colorResource(R.color.quiet)))
                                Spacer(Modifier.width(4.dp))
                            }
                            Label(status, muted = true, size = 14, mod = Modifier.weight(1f, fill = false))
                            if (steps > 0) Label("  ›", muted = true)
                        }
                    }
                }
                when (page) {
                    Page.Home -> {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colorResource(R.color.ink))
                            .height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f).fillMaxHeight().clickable(phase != SpeechPhase.Transcribing, role = Role.Button) { dictate() },
                                contentAlignment = Alignment.Center) {
                                Label(stringResource(when (phase) {
                                    SpeechPhase.Idle -> R.string.home_dictate
                                    SpeechPhase.Transcribing -> R.string.home_transcribing
                                    else -> R.string.home_finish
                                }), inverted = true, weight = FontWeight.SemiBold)
                            }
                            if (phase != SpeechPhase.Idle) Box(Modifier.fillMaxHeight().width(68.dp).clickable(role = Role.Button) { cancel() },
                                contentAlignment = Alignment.Center) { Label(stringResource(R.string.home_cancel), inverted = true, size = 14) }
                        }
                        if (transcript.isNotEmpty()) Card(Modifier.onGloballyPositioned {
                            transcriptCard = it.boundsInWindow()
                            transcriptCut = transcriptCard!!.height < it.size.height - 1 || transcriptCard!!.width < it.size.width - 1
                        }) {
                            SelectionContainer { Label(transcript, mod = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) }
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
                        if (notice != null) Label(notice, muted = true, size = 14)
                        if (testOnHome) PracticeCard(practice, Modifier.onGloballyPositioned {
                            practiceCard = it.boundsInWindow()
                            practiceCut = practiceCard!!.height < it.size.height - 1 || practiceCard!!.width < it.size.width - 1
                        }) { practice = it }
                        // The Update available row at the bottom scrolls back up to this card.
                        val updateCard = remember { BringIntoViewRequester() }
                        val updateScope = rememberCoroutineScope()
                        Updates.HomeCard(Modifier.bringIntoViewRequester(updateCard))
                        if (showWhatsNew) Changelog.current(context, packageInfo.versionName ?: "")?.let { entry ->
                            WhatsNewCard(entry) { whatsNewStore.dismiss(); showWhatsNew = false }
                        }
                        // What people change: the three everyday pages, each with what it is set to now.
                        Card {
                            Entry(stringResource(R.string.settings_dictation), stringResource(R.string.home_dictation_note,
                                when (activeModel.kind) {
                                    SpeechModelKind.Custom -> selectedCustomModel?.shownName ?: ""
                                    SpeechModelKind.Parakeet -> stringResource(R.string.speech_model_parakeet)
                                    SpeechModelKind.WhisperSmall -> stringResource(R.string.speech_model_whisper_small)
                                    SpeechModelKind.WhisperTiny -> stringResource(R.string.speech_model_whisper_tiny)
                                }, selectedLanguage?.label ?: stringResource(R.string.settings_automatic)),
                                action = { open(Page.Dictation) })
                            Rule(); Entry(stringResource(R.string.settings_keyboard), stringResource(R.string.home_keyboard_note,
                                selectedLayout?.label ?: stringResource(R.string.settings_automatic)), action = { open(Page.Keyboard) })
                            Rule()
                            val items = pluralStringResource(R.plurals.keyboard_clipboard_items, clipboardItems.size, clipboardItems.size)
                            Entry(stringResource(Page.ClipboardSettings.title), if (clipboardHistory)
                                stringResource(R.string.clipboard_summary_on, items) else stringResource(R.string.clipboard_summary_off),
                                action = { open(Page.ClipboardSettings) })
                            // Hox: the app and the keyboard in the phone's theme, or always dark or light.
                            Rule(); Entry(stringResource(R.string.theme), value = stringResource(theme.label), action = { open(Page.Theme) })
                        }
                        // Everything else, one tap further.
                        Card {
                            Entry(stringResource(R.string.settings_labs), stringResource(R.string.advanced_row_detail),
                                action = { open(Page.Labs) })
                            Rule()
                            Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                                problemsInitialArea = null; problemsParent = Page.Home; open(Page.Problems)
                            }
                                .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                RowTitle(stringResource(R.string.problems_title), stringResource(R.string.problems_row_detail))
                                if (unreadProblems > 0) {
                                    Box(Modifier.clip(RoundedCornerShape(50)).background(colorResource(R.color.ink))
                                        .heightIn(min = 22.dp).padding(horizontal = 7.dp), contentAlignment = Alignment.Center) {
                                        Label(unreadProblems.toString(), size = 12, weight = FontWeight.SemiBold, inverted = true)
                                    }
                                }
                                Label("›", muted = true, size = 22)
                            }
                            Rule(); Entry(stringResource(R.string.settings_about), action = { open(Page.About) })
                        }
                        Card {
                            Entry(stringResource(R.string.home_run_setup), action = { setupPage(1) })
                            Rule(); Entry(stringResource(R.string.home_keyboard_settings), value = "↗", action = systemSettings)
                        }
                        Updates.SettingsCard(showUpdate = { updateScope.launch { updateCard.bringIntoView() } })
                    }
                    Page.Dictation -> {
                        Section(stringResource(R.string.section_speech))
                        Card {
                            Entry(stringResource(R.string.model_title), when (activeModel.kind) {
                                SpeechModelKind.Custom -> selectedCustomModel?.shownName ?: ""
                                SpeechModelKind.Parakeet -> stringResource(R.string.speech_model_parakeet)
                                SpeechModelKind.WhisperSmall -> stringResource(R.string.speech_model_whisper_small)
                                SpeechModelKind.WhisperTiny -> stringResource(R.string.speech_model_whisper_tiny)
                            }, action = { open(Page.SpeechModels) })
                            Rule(); Entry(stringResource(R.string.settings_dictation_language),
                                if (selectedLanguage == null) languageList else null,
                                selectedLanguage?.label ?: stringResource(R.string.settings_automatic), { open(Page.Language) })
                            Rule(); Entry(stringResource(R.string.settings_style), value = stringResource(style.label), action = { open(Page.Styles) })
                            Rule(); Toggle(stringResource(R.string.dictation_noise_reduction), stringResource(R.string.dictation_noise_reduction_detail),
                                noiseReduction) { speech.noiseReduction = it }
                            Rule(); Entry(stringResource(R.string.auto_stop_after), stringResource(R.string.auto_stop_after_detail),
                                value = stringResource(autoStop.label), action = { open(Page.AutoStop) })
                        }
                        Section(stringResource(R.string.section_text))
                        Card {
                            Toggle(stringResource(R.string.dictation_spoken_punctuation), stringResource(R.string.dictation_spoken_punctuation_detail),
                                spokenPunctuation) { speech.spokenPunctuation = it }
                            Rule(); Toggle(stringResource(R.string.settings_clean),
                                stringResource(if (cleanAvailable) R.string.settings_clean_detail else R.string.settings_clean_unavailable),
                                clean && cleanAvailable, enabled = cleanAvailable) { speech.clean = it }
                            Rule(); Toggle(stringResource(R.string.dictation_format_lists), stringResource(R.string.dictation_format_lists_detail),
                                formatLists) { speech.formatLists = it }
                            Rule(); Toggle(stringResource(R.string.dictation_end_with_period), stringResource(R.string.dictation_end_with_period_detail),
                                endWithPeriod) { speech.endWithPeriod = it }
                            Rule(); Toggle(stringResource(R.string.dictation_lowercase), stringResource(R.string.dictation_lowercase_detail),
                                lowercase) { speech.lowercase = it }
                        }
                        Section(stringResource(R.string.section_words))
                        Card {
                            Toggle(stringResource(R.string.dictation_vocabulary), stringResource(R.string.dictation_vocabulary_detail),
                                customVocabulary) { speech.customVocabulary = it }
                            if (customVocabulary) {
                                val ink = colorResource(R.color.ink)
                                BasicTextField(value = vocabularyDraft, onValueChange = {
                                    vocabularyDraft = it; speech.vocabularyTerms = it.split('\n'); words.edited()
                                }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp),
                                    textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
                                    cursorBrush = SolidColor(ink), decorationBox = { field ->
                                        Box { if (vocabularyDraft.isEmpty()) Label(stringResource(R.string.dictation_vocabulary_hint), muted = true); field() }
                                    })
                            }
                            WordsRows(speech, words, revision, customVocabulary, { open(Page.Replacements) }, { open(Page.WordsFile) })
                        }
                        MoreInAdvanced { open(Page.Labs) }
                    }
                    Page.Keyboard -> {
                        Section(stringResource(R.string.section_layout))
                        Card {
                            Entry(stringResource(R.string.settings_keyboard_layout),
                                if (selectedLayout == null) stringResource(R.string.settings_layout_follows, automatic.label) else null,
                                selectedLayout?.label ?: stringResource(R.string.settings_automatic), { open(Page.Layout) })
                            // Hox: a second word list for autocorrect and suggestions, followed word by word.
                            Rule(); Entry(stringResource(R.string.second_language), stringResource(R.string.second_language_detail),
                                secondLanguage?.label ?: stringResource(R.string.keyboard_off), { open(Page.SecondLanguage) })
                            Rule(); Entry(stringResource(R.string.settings_keyboard_height), value = stringResource(height.label), action = { open(Page.Height) })
                            Rule(); Toggle(stringResource(R.string.number_row), stringResource(R.string.number_row_detail),
                                numberRow) { typing.numberRow = it }
                            Rule(); Toggle(stringResource(R.string.letter_symbols), stringResource(R.string.letter_symbols_detail),
                                letterSymbols) { typing.letterSymbols = it }
                        }
                        Section(stringResource(R.string.section_typing))
                        Card {
                            Toggle(stringResource(R.string.settings_autocorrect), stringResource(R.string.settings_autocorrect_detail), autocorrect) { typing.autocorrect = it }
                            // Shown under Autocorrect while it is on, as on iPhone (it was alone on an Experiments page, on by default).
                            if (autocorrect) { Rule(); Toggle(stringResource(R.string.settings_spatial), stringResource(R.string.settings_spatial_detail), spatial) { typing.spatial = it } }
                            Rule(); Toggle(stringResource(R.string.settings_swipe), stringResource(R.string.settings_swipe_detail), swipe) { typing.swipe = it }
                            Rule(); Toggle(stringResource(R.string.settings_auto_capitalisation), stringResource(R.string.settings_auto_capitalisation_detail),
                                autoCapitalize) { typing.autoCapitalize = it }
                            // Settings › Keyboard (Labs in Hox) › Hold space: Hox keeps Move the cursor as its everyday default;
                            // Change language and Dictate are upstream's new choices.
                            Rule(); Entry(stringResource(R.string.hold_space), stringResource(R.string.hold_space_detail),
                                value = stringResource(holdSpace.label), action = { open(Page.Holds) })
                            Rule(); Toggle(stringResource(R.string.learn_words), stringResource(R.string.learn_words_detail),
                                learnWords) { typing.learnWords = it }
                            // The words the keyboard keeps and suggests are Android's own personal dictionary.
                            Rule(); Entry(stringResource(R.string.settings_personal_dictionary), stringResource(R.string.settings_personal_dictionary_detail), "↗",
                                { try { context.startActivity(Intent(Settings.ACTION_USER_DICTIONARY_SETTINGS)) } catch (_: android.content.ActivityNotFoundException) {} })
                        }
                        Section(stringResource(R.string.section_suggestions))
                        Card {
                            Toggle(stringResource(R.string.keyboard_tools), stringResource(R.string.keyboard_tools_detail),
                                keyboardTools) { typing.keyboardTools = it }
                            Rule(); Toggle(stringResource(R.string.emoji_suggestions), stringResource(R.string.emoji_suggestions_detail),
                                emojiSuggestions) { typing.emojiSuggestions = it }
                            // Settings › Keyboard (Labs in Hox) › Emoji search: off, the emoji panel has no search bar.
                            Rule(); Toggle(stringResource(R.string.emoji_search), stringResource(R.string.emoji_search_detail),
                                emojiSearch) { typing.emojiSearch = it }
                            // Labs › Keyboard › Emoji favourites: off, the panel is the picker's alone and no pins are read.
                            Rule(); Toggle(stringResource(R.string.emoji_favourites), stringResource(R.string.emoji_favourites_detail),
                                emojiFavourites) { typing.emojiFavourites = it }
                            Rule(); Toggle(stringResource(R.string.password_manager_suggestions),
                                stringResource(R.string.password_manager_suggestions_detail),
                                passwordManager) { typing.passwordManagerSuggestions = it }
                            Rule(); Entry(stringResource(R.string.password_manager_service),
                                stringResource(R.string.password_manager_service_detail),
                                autofillService ?: stringResource(R.string.password_manager_none),
                                { AutofillSettings.openChooser(context) }, titleLines = 2, noteLines = 6)
                        }
                        Section(stringResource(R.string.section_feel))
                        Card {
                            Toggle(stringResource(R.string.settings_haptics), stringResource(R.string.settings_haptics_detail), haptics) { typing.haptics = it }
                            // Labs › Keyboard › Keypress vibration strength: off, typing taps are the phone's usual tap.
                            Rule(); KeyVibrationRows(typing, revision)
                            // Labs › Keyboard › Key click volume: off, the keys click at the phone's own level.
                            Rule(); KeyClickRows(typing, revision)
                            Rule(); Toggle(stringResource(R.string.settings_popups), stringResource(R.string.settings_popups_detail), popups) { typing.popups = it }
                        }
                        // With Labs › Keyboard › Test keyboard on Home, the field is on Home instead.
                        if (!testOnHome) {
                            Section(stringResource(R.string.section_try))
                            PracticeCard(practice) { practice = it }
                        }
                        MoreInAdvanced { open(Page.Labs) }
                    }
                    Page.ClipboardSettings -> ClipboardSettingsPage(
                        historyOn = clipboardHistory,
                        itemCount = clipboardItems.size,
                        unpinnedCount = clipboardItems.count { !it.pinned },
                        offerCopied = offerCopied,
                        offerScreenshot = offerScreenshot,
                        screenshotAccess = screenshotAccess,
                        clearing = clearingClipboard,
                        onHistoryChange = {
                            typing.clipboardHistory = it
                            if (it) ClipboardHistory.begin(context) else ClipboardHistory.deleteAll(context)
                            clearingClipboard = false
                        },
                        onOfferCopiedChange = { typing.offerCopied = it },
                        onOfferScreenshotChange = { typing.offerScreenshot = it },
                        onClearAsk = { clearingClipboard = true },
                        onClearCancel = { clearingClipboard = false },
                        onClearConfirm = { ClipboardHistory.clearUnpinned(context); clearingClipboard = false },
                        onGrantPhotos = { askPhotos.launch(ScreenshotRules.permissionFor(Build.VERSION.SDK_INT)) },
                        onOpenDiagnostics = {
                            problemsInitialArea = ProblemArea.Clipboard
                            problemsParent = Page.ClipboardSettings
                            open(Page.Problems)
                        },
                        clipboardInPasswords = clipboardInPasswords,
                        onClipboardInPasswordsChange = { typing.clipboardInPasswords = it },
                    )
                    Page.PrivacyKeeps -> {
                        // What each option keeps, one row per option under its own name: rows with no arrow, so they read
                        // as a list, not as links. The policy keeps the long form.
                        Label(stringResource(R.string.settings_privacy_labs), muted = true, size = 14)
                        Card {
                            listOf(R.string.learn_fixes to R.string.settings_privacy_lab_fixes,
                                R.string.adaptive_touch to R.string.settings_privacy_lab_touch,
                                R.string.fast_taps to R.string.settings_privacy_lab_fast_taps,
                                R.string.pick_model to R.string.settings_privacy_lab_model,
                                R.string.clipboard_history to R.string.settings_privacy_lab_clipboard,
                                R.string.imported_words to R.string.settings_privacy_lab_words,
                                R.string.learn_words to R.string.settings_privacy_lab_learned).forEachIndexed { i, (name, keeps) ->
                                if (i != 0) Rule()
                                Entry(stringResource(name), stringResource(keeps))
                            }
                        }
                        Label(stringResource(R.string.settings_privacy_speech_requests), muted = true, size = 14)
                        Label(stringResource(R.string.settings_privacy_speech_recognizer), muted = true, size = 14)
                        Label(stringResource(R.string.settings_privacy_feedback), muted = true, size = 14)
                        // Hox Preview's update check; Play builds have none.
                        stringResource(R.string.settings_privacy_updates).takeIf { it.isNotEmpty() }?.let {
                            Label(it, muted = true, size = 14)
                        }
                    }
                    Page.Feedback -> FeedbackForm(done = { open(Page.Home) })
                    Page.Diagnostics -> if (BuildConfig.DIAGNOSTICS) DiagnosticsPage()
                    Page.Problems -> ProblemsPage(initialArea = problemsInitialArea)
                    Page.Replacements -> WordReplacementsPage(speech, words, revision)
                    Page.WordsFile -> WordsFilePage(speech, words, revision)
                    Page.Labs -> {
                        Label(stringResource(R.string.advanced_intro), muted = true, size = 14)
                        Section(stringResource(R.string.labs_dictation))
                        Card {
                            val size = ModelStore.english.megabytes
                                            // Its line says what the download is and what stays as it was, and is never cut off, however
                            // large the font.
                            Toggle(stringResource(R.string.fast_english), stringResource(R.string.fast_english_detail, size),
                                fastEnglish) {
                                speech.fastEnglish = it
                                // Off is the person's choice: Labs › Pick the English model for this phone never turns it
                                // on again.
                                speech.fastEnglishOffByHand = ModelChoice.offByHandWhenFasterEnglishTurned(it, speech.fastEnglishOffByHand)
                                // Off stops a download under way and drops its partial file; a finished one stays
                                // until Delete download.
                                if (!it && english != ModelStore.State.Ready) ModelStore.english.delete(context)
                            }
                            if (fastEnglish) {
                                Rule()
                                // The download starts on this tap, with its size on the row, or by itself when Labs › Pick the
                                // English model for this phone chose it. Like the first model's, it waits for Wi-Fi on a
                                // network that charges for data, unless the person taps Use mobile data.
                                when (english) {
                                    ModelStore.State.Available -> Entry(stringResource(R.string.fast_english_download, size), value = "",
                                        action = { ModelStore.english.download(context) })
                                    ModelStore.State.WaitingForWifi -> Entry(stringResource(R.string.fast_english_waiting_wifi, size),
                                        value = stringResource(R.string.model_use_mobile_data), action = { ModelStore.english.useMobileData(context) })
                                    is ModelStore.State.Loading -> Entry(stringResource(R.string.fast_english_loading, size, english.percent))
                                    is ModelStore.State.Retry -> Entry(stringResource(fastEnglishProblem(english.problem)),
                                        value = stringResource(R.string.model_try_again), action = { ModelStore.english.download(context) })
                                    ModelStore.State.Ready -> Entry(stringResource(R.string.fast_english_ready, size),
                                        value = stringResource(R.string.fast_english_delete),
                                        action = {
                                            ModelStore.english.delete(context); speech.fastEnglish = false
                                            speech.fastEnglishOffByHand = ModelChoice.offByHandWhenFasterEnglishTurned(false, speech.fastEnglishOffByHand)
                                        })
                                }
                            }
                            Rule()
                            // Labs › Pick the English model for this phone: off, nothing is measured or kept, and turning it
                            // off deletes its numbers. A setting or download it already made stays, as an ordinary one.
                            // On is a new request: an earlier by-hand off of faster English dictation no longer holds it.
                            Toggle(stringResource(R.string.pick_model), stringResource(R.string.pick_model_detail, size),
                                pickModel) {
                                speech.fastEnglishOffByHand = ModelChoice.offByHandWhenLabTurned(it, speech.fastEnglishOffByHand)
                                speech.pickModel = it
                                if (!it) ModelChoiceStore(context).clear()
                            }
                            Rule()
                            // Labs › Automatic listens for the language: off, Automatic dictates in one language, as before.
                            Toggle(stringResource(R.string.listen_for_language), stringResource(R.string.listen_for_language_detail),
                                listenForLanguage) { speech.listenForLanguage = it }
                            Rule()
                            // Whisper translates only into English, and Hox offers it only for Spanish: say which pair, and when
                            // the Dictation language means the switch does nothing.
                            Toggle(stringResource(R.string.settings_translate), stringResource(when {
                                !translatable -> R.string.settings_translate_needs_spanish
                                listening -> R.string.settings_translate_heard
                                else -> R.string.settings_translate_detail
                            }), translate) { speech.translation = it }
                            Rule(); Entry(stringResource(R.string.cpu_threads), stringResource(R.string.cpu_threads_detail),
                                if (cpuThreads == 0) stringResource(R.string.settings_automatic) else cpuThreads.toString(),
                                { open(Page.CpuThreads) })
                            Rule()
                            // Labs › Learn from my fixes: off, the keyboard tracks nothing, applies nothing and
                            // offers no hints; on, the learned word pairs are listed with a switch each.
                            Toggle(stringResource(R.string.learn_fixes), stringResource(R.string.learn_fixes_detail),
                                learnFixes) {
                                speech.learnFixes = it
                                if (!it) forgetting = false
                            }
                            if (learnFixes) {
                                if (learnedFixes.isEmpty()) {
                                    Rule()
                                    Label(stringResource(R.string.learn_fixes_empty), muted = true, size = 13,
                                        mod = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                                } else {
                                    learnedFixes.forEach { fix ->
                                        Rule()
                                        Toggle(fix.heard + " → " + fix.meant,
                                            pluralStringResource(R.plurals.learn_fixes_count, fix.count, fix.count),
                                            fix.id !in disabledFixes) { on -> fixStore.disable(fix.id, !on) }
                                    }
                                }
                            }
                            if (learnFixes || storedFixes) {
                                Rule()
                                if (forgetting) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                        .padding(start = 16.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Label(stringResource(R.string.learn_fixes_delete_confirm), size = 14,
                                            mod = Modifier.weight(1f))
                                        Action(stringResource(R.string.learn_fixes_cancel)) { forgetting = false }
                                        Action(stringResource(R.string.learn_fixes_delete_action)) {
                                            fixStore.clear(); AdaptiveTouchStore.clear(context); typing.forgetFastTapsGain()
                                            forgetting = false
                                        }
                                    }
                                } else {
                                    Entry(stringResource(R.string.learn_fixes_delete), action = { forgetting = true })
                                }
                            }
                            Rule()
                            // Labs › Dictation sounds: off, dictation is silent and no sound is loaded.
                            DictationSoundRows(dictationSounds, soundSet, { speech.dictationSounds = it }) { open(Page.Sounds) }
                            Rule()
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
                                            Box { if (signatureDraft.isEmpty()) Label(Signature.DEFAULT_TEXT, muted = true); field() }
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
                        Section(stringResource(R.string.section_advanced_typing))
                        Card {
                            // Labs › Keyboard › Hardware keyboard: off, Android hides the input view with a
                            // physical keyboard attached and no key of it is read.
                            Toggle(stringResource(R.string.hardware_keyboard), stringResource(R.string.hardware_keyboard_detail),
                                hardwareKeyboard) { typing.hardwareKeyboard = it }
                            Rule(); Toggle(stringResource(R.string.smart_quotes), stringResource(R.string.smart_quotes_detail),
                                smartQuotes) { typing.smartQuotes = it }
                            Rule(); Toggle(stringResource(R.string.settings_swear_words), stringResource(R.string.settings_swear_words_detail),
                                swearWords) { typing.suggestSwearWords = it }
                            Rule(); Toggle(stringResource(R.string.local_currency), stringResource(R.string.local_currency_detail),
                                localCurrency) { typing.localCurrency = it }
                            Rule(); DeleteWordsRows(typing, revision)
                            Rule(); Toggle(stringResource(R.string.swipe_delete_letters), stringResource(R.string.swipe_delete_letters_detail),
                                swipeDeleteLetters) { typing.swipeDeleteLetters = it }
                            // Labs › Keyboard › Hold delay: Default is today's timing, so it is the lab off.
                            Rule(); Entry(stringResource(R.string.hold_delay), stringResource(R.string.hold_delay_detail),
                                value = stringResource(holdDelay.label), action = { open(Page.HoldDelays) })
                            Rule(); Toggle(stringResource(R.string.marks_take_fix_space), stringResource(R.string.marks_take_fix_space_detail),
                                marksTakeFixSpace) { typing.marksTakeFixSpace = it }
                            Rule(); Toggle(stringResource(R.string.marks_keep_space), stringResource(R.string.marks_keep_space_detail),
                                marksKeepSpace) { typing.marksKeepSpace = it }
                            Rule(); Toggle(stringResource(R.string.closing_quote_takes_space), stringResource(R.string.closing_quote_takes_space_detail),
                                closingQuoteTakesSpace) { typing.closingQuoteTakesSpace = it }
                            // Labs › Keyboard › Looser fast taps: off, every tap is read with the same spread, nothing is tuned,
                            // and what it tuned is forgotten.
                            Rule(); Toggle(stringResource(R.string.fast_taps), stringResource(R.string.fast_taps_detail),
                                fastTaps) { typing.fastTaps = it; if (!it) typing.forgetFastTapsGain() }
                            Rule(); Toggle(stringResource(R.string.letter_spaces), stringResource(R.string.letter_spaces_detail),
                                letterSpaces) { typing.letterSpaces = it }
                            Rule(); Toggle(stringResource(R.string.shifted_words), stringResource(R.string.shifted_words_detail),
                                shiftedWords) { typing.shiftedWords = it }
                            Rule()
                            // Settings › Keyboard (Labs in Hox) › Adaptive touch: off, the keys read the drawn centres and learn nothing;
                            // what was learned stays on the phone until Reset touch learning or Delete what Hox learned.
                            Toggle(stringResource(R.string.adaptive_touch), stringResource(R.string.adaptive_touch_detail),
                                adaptiveTouch) { typing.adaptiveTouch = it }
                            touchStatus?.let { (taps, active) ->
                                Label(if (active) stringResource(R.string.adaptive_touch_active) else stringResource(
                                    R.string.adaptive_touch_learning, minOf(taps, AdaptiveTouchModel.ACTIVE_TAPS), AdaptiveTouchModel.ACTIVE_TAPS),
                                    muted = true, size = 13, mod = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
                            }
                            if (adaptiveTouch || touchStored) {
                                Rule()
                                if (resettingTouch) {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Label(stringResource(R.string.adaptive_touch_reset_confirm), size = 14,
                                            mod = Modifier.weight(1f))
                                        Action(stringResource(R.string.learn_fixes_cancel)) { resettingTouch = false }
                                        Action(stringResource(R.string.adaptive_touch_reset_action)) {
                                            AdaptiveTouchStore.clear(context); resettingTouch = false
                                        }
                                    }
                                } else {
                                    Entry(stringResource(R.string.adaptive_touch_reset), action = { resettingTouch = true })
                                }
                            }
                            Rule()
                            ImportedWordsRows(typing, revision)
                        }
                        Section(stringResource(R.string.section_advanced_look))
                        Card {
                            Toggle(stringResource(R.string.swiftkey_layout), stringResource(R.string.swiftkey_layout_detail),
                                swiftKeyLayout) { typing.swiftKeyLayout = it }
                            Rule(); Toggle(stringResource(R.string.compact_german), stringResource(R.string.compact_german_detail),
                                compactGerman) { typing.compactGerman = it }
                            Rule(); Toggle(stringResource(R.string.hungarian_qwerty), stringResource(R.string.hungarian_qwerty_detail),
                                hungarianQwerty) { typing.hungarianQwerty = it }
                            // Labs › Keyboard › Arabic layout: off, العربية is not listed in Keyboard › Keyboard layout,
                            // and a layout chosen before is kept until the lab is on again.
                            Rule(); Toggle(stringResource(R.string.arabic_layout), stringResource(R.string.arabic_layout_detail),
                                arabicLayout) { typing.arabicLayout = it }
                            // Labs › Keyboard › Keyboard tools between words: needs Keyboard tools; off, the strip is as before.
                            Rule(); Toggle(stringResource(R.string.tools_between_words), stringResource(R.string.tools_between_words_detail),
                                toolsBetweenWords) { typing.toolsBetweenWords = it }
                            Rule(); Toggle(stringResource(R.string.hex_key_left), stringResource(R.string.hex_key_left_detail),
                                hexKeyLeft) { typing.hexKeyLeft = it }
                            Rule(); Toggle(stringResource(R.string.recent_languages_first), stringResource(R.string.recent_languages_first_detail),
                                recentLanguagesFirst) { typing.recentLanguagesFirst = it }
                            Rule(); Toggle(stringResource(R.string.hold_click), stringResource(R.string.hold_click_detail),
                                holdClick) { typing.holdClick = it }
                            Rule(); Toggle(stringResource(R.string.slide_ticks), stringResource(R.string.slide_ticks_detail),
                                slideTicks) { typing.slideTicks = it }
                            Rule(); Toggle(stringResource(R.string.test_keyboard_on_home), stringResource(R.string.test_keyboard_on_home_detail),
                                testOnHome) { typing.testKeyboardOnHome = it }
                            Rule()
                            // Labs › Keyboard › Key colors: iPhone Hox's key themes, the keys only. Off, the keys are
                            // Automatic's whatever Color says; the choice is kept for the next time it is on.
                            Toggle(stringResource(R.string.key_colors), null, keyColors) { typing.keyColors = it }
                            if (keyColors) {
                                Rule()
                                Entry(stringResource(R.string.key_color), value = stringResource(keyColor.label),
                                    action = { open(Page.KeyColors) })
                            }
                        }
                        Section(stringResource(R.string.section_advanced_voice))
                        Card {
                            Toggle(stringResource(R.string.voice_only_mode), stringResource(R.string.voice_only_detail),
                                voiceOnly) { typing.voiceOnly = it; VoiceOnly.setEnabledFromSettings(context, it) }
                            // Labs › Keyboard › Voice bar from the Hox menu: off, the Hox menu has no Voice only.
                            Rule(); Toggle(stringResource(R.string.voice_bar_from_menu), stringResource(R.string.voice_bar_from_menu_detail),
                                voiceBarFromMenu) { typing.voiceBarFromMenu = it }
                            // Labs › Keyboard › Open as the voice bar: needs Voice bar from the Hox menu; off, the keys show as before.
                            Rule(); Toggle(stringResource(R.string.voice_bar_first), stringResource(R.string.voice_bar_first_detail),
                                voiceBarFirst) { typing.voiceBarFirst = it }
                            Rule(); Toggle(stringResource(R.string.volume_in_menu), stringResource(R.string.volume_in_menu_detail),
                                volumeInMenu) { typing.volumeInMenu = it }
                            Rule()
                            Toggle(stringResource(R.string.quick_dictation), stringResource(R.string.quick_dictation_detail),
                                quickDictation) {
                                QuickDictation.setEnabled(context, it); quickDictation = it
                            }
                            Rule()
                            Toggle(stringResource(R.string.speech_recognizer), stringResource(R.string.speech_recognizer_detail),
                                speechRecognizer) {
                                SpeechRecognizerLab.setEnabled(context, it); speechRecognizer = it
                            }
                            Rule()
                            Toggle(stringResource(R.string.speech_requests), stringResource(R.string.speech_requests_detail),
                                speechRequests) {
                                SpeechRequests.setEnabled(context, it); speechRequests = it
                            }
                        }
                        // Hox Preview and debug builds only.
                        if (BuildConfig.DIAGNOSTICS) {
                            Section(stringResource(R.string.labs_troubleshooting))
                            Card {
                                Entry(stringResource(R.string.diagnostics), stringResource(R.string.diagnostics_detail),
                                    action = { open(Page.Diagnostics) })
                            }
                        }
                    }
                    // Gboard's list of heights, Normal in the middle; the keyboard changes the next time it opens.
                    Page.Height -> Card {
                        KeyboardHeight.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == height) "✓" else "", action = { typing.height = it; open(Page.Keyboard) })
                        }
                    }
                    Page.KeyColors -> Card {
                        KeyColor.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == keyColor) "✓" else "", action = { typing.keyColor = it; open(Page.Labs) })
                        }
                    }
                    Page.HoldDelays -> Card {
                        HoldDelay.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), stringResource(R.string.hold_delay_millis, it.millis),
                                value = if (it == holdDelay) "✓" else "", action = { typing.holdDelay = it; open(Page.Labs) })
                        }
                    }
                    Page.Holds -> Card {
                        HoldSpace.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), stringResource(it.detail),
                                value = if (it == holdSpace) "✓" else "", action = { typing.holdSpace = it; open(Page.Keyboard) })
                        }
                    }
                    Page.SecondLanguage -> Card {
                        Entry(stringResource(R.string.keyboard_off), value = if (secondLanguage == null) "✓" else "",
                            action = { typing.secondLanguage = null; open(Page.Keyboard) })
                        Spoken.available().filter { it.hasModel }.forEach {
                            Rule(); Entry(it.label, value = if (it == secondLanguage) "✓" else "",
                                action = { typing.secondLanguage = it; open(Page.Keyboard) })
                        }
                    }
                    Page.Theme -> Card {
                        com.oddbitlab.hox.Theme.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == theme) "✓" else "",
                                action = { com.oddbitlab.hox.Theme.choose(context, it); open(Page.Home) })
                        }
                    }
                    Page.Sounds -> SoundSetPage(soundSet) { speech.soundSet = it }
                    Page.CpuThreads -> Card {
                        listOf(0, 1, 2, 4, 6, 8).forEachIndexed { i, threads ->
                            if (i != 0) Rule()
                            Entry(if (threads == 0) stringResource(R.string.settings_automatic) else threads.toString(),
                                value = if (threads == cpuThreads) "✓" else "", action = {
                                    speech.cpuThreads = threads
                                    SpeechModel.releaseSoon()
                                    open(Page.Labs)
                                })
                        }
                    }
                    Page.AutoStop -> Card {
                        DictationAutoStop.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == autoStop) "✓" else "",
                                action = { speech.autoStop = it; open(Page.Dictation) })
                        }
                    }
                    Page.Styles -> Card {
                        Style.entries.forEachIndexed { i, it ->
                            if (i != 0) Rule()
                            Entry(stringResource(it.label), value = if (it == style) "✓" else "", action = { speech.style = it; open(Page.Dictation) })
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
                        english = english,
                        englishSize = ModelStore.english.megabytes,
                        whisper = model,
                        tinyBundled = tinyBundled,
                        importJob = modelJob,
                        moxAction = { Mox.download(context); revision++ },
                        chooseModel = { kind, customId -> chooseModel(kind, customId); revision++ },
                        englishAction = {
                            when (english) {
                                ModelStore.State.WaitingForWifi -> ModelStore.english.useMobileData(context)
                                is ModelStore.State.Loading, ModelStore.State.Ready -> Unit
                                else -> ModelStore.english.download(context)
                            }
                        },
                        whisperAction = { if (model !is ModelStore.State.Loading && model != ModelStore.State.Ready) download() },
                        chooseFile = { chooseCustomModel.launch(arrayOf("*/*")) },
                        openLink = { open(Page.SpeechLink) },
                        cancelImport = { ModelImportJob.cancel() },
                        renameModel = { id, name -> CustomModels.rename(context, id, name); revision++ },
                        deleteModel = { id -> CustomModels.delete(context, id); revision++ },
                        modelUpdate = UpdateCenter.state.modelOffer,
                        modelUpdateJob = updateModelJob,
                        modelUpdateAction = { UpdateCenter.state.modelOffer?.let { ModelUpdateJob.start(context, it) } },
                        modelUpdateKeep = { ModelUpdateJob.keepFailedFile(context); revision++ },
                        modelUpdateDiscard = { ModelUpdateJob.discardFailedFile(); revision++ },
                        rollbackLabel = rollbackModel?.shownName,
                        rollbackAction = { UpdateCenter.rollbackMox(context); revision++ },
                        appUpdateAction = { open(Page.Home) },
                        storageTotalMb = if (storedModels.isEmpty()) null else megabytes(ModelStorage.totalBytes(storedModels)),
                        downloadedBuiltins = builtins,
                        deleteBuiltin = { kind ->
                            val id = if (kind == SpeechModelKind.Parakeet) "parakeet" else "whisper-small"
                            storedModels.firstOrNull { it.id == id }?.let { if (ModelStorage.delete(context, it)) { modelsRevision++; revision++ } }
                        },
                        header = {
                            ModelCleanupCard(cleanup,
                                deleteCleanup = {
                                    cleanup.forEach { ModelStorage.delete(context, it) }
                                    cleanupStore.markOffered(activeKey)
                                    modelsRevision++; revision++
                                },
                                dismissCleanup = { cleanupStore.markOffered(activeKey); modelsRevision++ })
                        },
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
                            else -> if (linkInvalid) ModelLinkUiState.Invalid else ModelLinkUiState.Empty
                        }
                        ModelLinkSheet(linkDraft, uiState,
                            changeText = { linkDraft = it; linkInvalid = false }, paste = ::pasteLink, download = ::downloadLink,
                            useMobileData = { ModelImportJob.useMobileData(context) }, cancel = { ModelImportJob.cancel() },
                            openInDrive = {
                                lastLink?.let { link -> context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link.original))) }
                            })
                    }
                    Page.Language, Page.Layout -> Card {
                        val layout = page == Page.Layout
                        // Layouts and dictation languages are separate lists that happen to match today.
                        val choices: List<Triple<String?, Boolean, () -> Unit>> =
                            if (layout) (listOf(null) + Spoken.available(arabicLayout)).map { Triple(it?.label, it == selectedLayout, { typing.layout = it }) }
                            else (listOf(null) + DictationLanguage.entries).map { Triple(it?.label, it == selectedLanguage, { speech.language = it }) }
                        choices.forEachIndexed { i, (label, chosen, pick) ->
                            if (i != 0) Rule()
                            // Automatic dictates in one language it picks, never the one spoken: its entry says which, now.
                            // With Labs › Automatic listens for the language, it lists the ones it chooses among.
                            Entry(label ?: stringResource(R.string.settings_automatic),
                                if (label != null) null else if (layout) stringResource(R.string.settings_layout_automatic_detail)
                                else if (automaticChoices.size > 1) languageList
                                else languageList + ". " + stringResource(R.string.dictation_language_automatic_detail),
                                if (chosen) "✓" else "", { pick(); open(page.parent) })
                        }
                    }
                    Page.Models -> {
                        val cleanupStore = remember { ModelCleanupStore(context) }
                        val storedModels = remember(modelsRevision, activeModel) { ModelStorage.list(context, activeModel) }
                        val activeKey = activeModel.customId ?: activeModel.kind.name
                        val loadedOnce = activeModel.customId?.let(cleanupStore::loaded) == true
                        val cleanup = ModelStorage.replacementOffer(activeModel, storedModels, loadedOnce,
                            cleanupStore.offered(activeKey))
                        ModelStoragePage(storedModels, cleanup,
                            delete = { stored ->
                                if (ModelStorage.delete(context, stored)) modelsRevision++
                            },
                            deleteCleanup = {
                                cleanup.forEach { ModelStorage.delete(context, it) }
                                cleanupStore.markOffered(activeKey)
                                modelsRevision++
                            },
                            dismissCleanup = {
                                cleanupStore.markOffered(activeKey)
                                modelsRevision++
                            })
                    }
                    Page.About -> {
                        val credits = remember { context.assets.open("licenses/credits.txt").bufferedReader().use { it.readText() } }
                        AboutPage(
                            versionName = packageInfo.versionName ?: "",
                            entries = changelogEntries,
                            credits = credits,
                            openPrivacyKeeps = { open(Page.PrivacyKeeps) },
                            openPolicy = { open(Page.Policy) },
                            openLicences = { open(Page.Licences) },
                        )
                    }
                    Page.Policy, Page.Licences, Page.Licence -> {
                        val asset = when (page) { Page.Policy -> "privacy-policy.txt"; Page.Licences -> "licenses/credits.txt"; else -> "licenses/$licence" }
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
@Composable internal fun Section(title: String) {
    Label(title, muted = true, size = 13, weight = FontWeight.SemiBold,
        mod = Modifier.padding(start = 16.dp, top = 4.dp).offset(y = 8.dp).semantics { heading() })
}
/** The last row of an everyday page: where its rarer options went. */
@Composable private fun MoreInAdvanced(open: () -> Unit) {
    Card { Entry(stringResource(R.string.advanced_more), stringResource(R.string.advanced_more_detail), action = open) }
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
@Composable private fun RowScope.RowTitle(title: String, note: String?, noteLines: Int = Int.MAX_VALUE, titleLines: Int = Int.MAX_VALUE) {
    Column(Modifier.weight(1f)) {
        Label(title, weight = FontWeight.Medium, lines = titleLines)
        if (note != null) Label(note, size = 13, muted = true, lines = noteLines)
    }
}
@Composable internal fun Entry(title: String, note: String? = null, value: String = "›", action: (() -> Unit)? = null,
                               titleLines: Int = Int.MAX_VALUE, noteLines: Int = Int.MAX_VALUE) {
    val click = if (action != null) Modifier.clickable(role = Role.Button, onClick = action) else Modifier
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
        RowTitle(title, note, noteLines)
        Box(Modifier.size(38.dp, 23.dp).background(colorResource(if (on) R.color.ink else R.color.modifier), RoundedCornerShape(50))
            .padding(3.dp), contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Spacer(Modifier.size(17.dp).background(colorResource(if (on) R.color.page else R.color.key), RoundedCornerShape(50)))
        }
    }
}

/** The Test keyboard… field: Keyboard's practice field, or Home's with Labs › Keyboard › Test keyboard on Home. */
@Composable
private fun PracticeCard(practice: String, mod: Modifier = Modifier, change: (String) -> Unit) {
    val ink = colorResource(R.color.ink)
    Card(mod) {
        BasicTextField(value = practice, onValueChange = change, maxLines = 4,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
            cursorBrush = SolidColor(ink), decorationBox = { field ->
                Box { if (practice.isEmpty()) Label(stringResource(R.string.settings_test_keyboard), muted = true); field() }
            })
    }
}
