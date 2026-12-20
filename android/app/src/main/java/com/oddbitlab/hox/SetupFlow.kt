package com.oddbitlab.hox

import android.content.Context
import com.oddbitlab.hox.keyboard.KeyboardLetters
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.speech.DictationLanguage
import com.oddbitlab.hox.speech.Spoken
import java.util.Locale

internal enum class SetupStep {
    Welcome, Microphone, Keyboard, KeyboardLayout, PhotosClipboard, Mox, Try;

    val number get() = ordinal + 1
    companion object { const val COUNT = 7 }
}

internal data class SetupSnapshot(
    val disclaimerAccepted: Boolean = false,
    val manualDone: Set<SetupStep> = emptySet(),
    val skipped: Set<SetupStep> = emptySet(),
    val microphone: Boolean = false,
    val microphoneNeedsSettings: Boolean = false,
    val keyboardEnabled: Boolean = false,
    val keyboardChosen: Boolean = false,
    val photosAccess: ScreenshotRules.Access = ScreenshotRules.Access.None,
    val moxInstalled: Boolean = false,
) {
    fun complete(step: SetupStep) = when (step) {
        SetupStep.Welcome -> disclaimerAccepted
        SetupStep.Microphone -> microphone
        SetupStep.Keyboard -> keyboardEnabled && keyboardChosen
        SetupStep.Mox -> moxInstalled
        SetupStep.KeyboardLayout, SetupStep.PhotosClipboard, SetupStep.Try -> step in manualDone
    }

    fun finished(step: SetupStep) = complete(step) || step in skipped
    val firstUnfinished get() = SetupStep.entries.firstOrNull { !finished(it) }

    /** The first step a re-entry into setup lands on: the first not complete, where a skipped state-based step
     * still counts as unfinished while its real state is missing. Home's "Finish setup" row counts the
     * microphone and the chosen keyboard, so a re-entry must land on the step that is actually missing instead
     * of looping on Welcome; a skipped manual step (layout, photos, Try) stays skipped — skipping it was a
     * real choice. */
    val firstUnfinishedOnReentry get() = SetupStep.entries.firstOrNull { step ->
        !complete(step) && (step !in skipped || step in stateReportedSteps)
    }
    val ready get() = microphone && keyboardEnabled && keyboardChosen
}

/** Steps whose state the phone reports rather than the person's tap: a skip mark on one goes stale the moment
 * the real state changes, so a re-entry must be able to land on it again. */
private val stateReportedSteps = setOf(SetupStep.Microphone, SetupStep.Keyboard, SetupStep.Mox)

internal class SetupProgressStore(context: Context) {
    private val prefs = context.getSharedPreferences("setup", Context.MODE_PRIVATE)

    val disclaimerAccepted get() = prefs.getLong("noticeAcceptedVersionCode", 0L) > 0L
    val manualDone get() = steps("doneSteps")
    val skipped get() = steps("skippedSteps")

    var awaitingStep: SetupStep?
        get() = prefs.getString("awaitingStep", null)?.let { name ->
            runCatching { SetupStep.valueOf(name) }.getOrNull()
        }
        set(value) {
            if (value == null) prefs.edit().remove("awaitingStep").apply()
            else prefs.edit().putString("awaitingStep", value.name).apply()
        }

    fun snapshot(
        microphone: Boolean,
        microphoneNeedsSettings: Boolean,
        keyboardEnabled: Boolean,
        keyboardChosen: Boolean,
        moxInstalled: Boolean,
        photosAccess: ScreenshotRules.Access = ScreenshotRules.Access.None,
    ) = SetupSnapshot(
        disclaimerAccepted = disclaimerAccepted,
        manualDone = manualDone,
        skipped = skipped,
        microphone = microphone,
        microphoneNeedsSettings = microphoneNeedsSettings,
        keyboardEnabled = keyboardEnabled,
        keyboardChosen = keyboardChosen,
        photosAccess = photosAccess,
        moxInstalled = moxInstalled,
    )

    fun acceptNotice(versionCode: Long) {
        prefs.edit().putLong("noticeAcceptedVersionCode", versionCode).apply()
    }

    fun markDone(step: SetupStep) = writeSteps("doneSteps", manualDone + step)
    fun markSkipped(step: SetupStep) = writeSteps("skippedSteps", skipped + step)

    private fun steps(key: String): Set<SetupStep> {
        val raw = prefs.getStringSet(key, emptySet()).orEmpty()
        val parsed = raw.mapNotNull { runCatching { SetupStep.valueOf(it) }.getOrNull() }.toMutableSet()
        // Round 8 had separate EnableKeyboard and ChooseKeyboard steps; map both skipped to the merged step.
        if (key == "skippedSteps" && "EnableKeyboard" in raw && "ChooseKeyboard" in raw) {
            parsed += SetupStep.Keyboard
        }
        return parsed
    }

    private fun writeSteps(key: String, steps: Set<SetupStep>) {
        prefs.edit().putStringSet(key, steps.map { it.name }.toSet()).apply()
    }
}

/** Step N fills exactly N segments in the setup progress bar (never off by one). */
internal fun filledProgressSegments(step: SetupStep): Int = step.number

/** The title of a setup step, announced to TalkBack when the step changes. */
internal fun setupStepTitle(step: SetupStep): Int = when (step) {
    SetupStep.Welcome -> R.string.setup_welcome_heading
    SetupStep.Microphone -> R.string.setup_mic_title
    SetupStep.Keyboard -> R.string.setup_keyboard_title
    SetupStep.KeyboardLayout -> R.string.setup_layout_title
    SetupStep.PhotosClipboard -> R.string.setup_photos_title
    SetupStep.Mox -> R.string.setup_mox_title
    SetupStep.Try -> R.string.setup_voice_title
}

/** System Back and the top-left Back arrow move to the previous step; on Welcome they return null so Android exits. */
internal fun previousSetupStep(current: SetupStep): SetupStep? =
    if (current.ordinal > 0) SetupStep.entries[current.ordinal - 1] else null

/** Next unfinished step after [current], or null once all steps are done or skipped. */
internal fun nextSetupStep(snapshot: SetupSnapshot, current: SetupStep): SetupStep? {
    val rest = SetupStep.entries.drop(current.ordinal + 1)
    return rest.firstOrNull { !snapshot.finished(it) } ?: snapshot.firstUnfinished
}

/** True when returning from Android permissions/settings just completed the current step and setup should auto-advance. */
internal fun shouldAutoAdvanceSetup(
    step: SetupStep,
    wasComplete: Boolean,
    isComplete: Boolean,
    awaitingStep: SetupStep?,
): Boolean = when (step) {
    SetupStep.Microphone, SetupStep.Keyboard -> isComplete && (!wasComplete || awaitingStep == step)
    else -> false
}

/** Users who finished setup in round 8 (or later) have saved page == 3 and must not be forced back into setup. */
internal fun shouldLaunchSetup(savedPage: Int): Boolean = savedPage != 3

/** Writing the launch page: entering setup never overwrites a finished mark, so re-running setup stays
 * transient and the next cold launch still opens Home. */
internal fun pageToSave(savedPage: Int, next: Int): Int = if (next == 1 && savedPage == 3) savedPage else next

/** Whether a cold launch persists the page it opened: always when it differs from the saved one, and also
 * when no page was saved yet. A fresh install that opened setup must save that page, so a restart mid-setup
 * finds setup still in progress instead of reading the notice setup itself accepted as an upgrader's
 * "prior use" and landing on Home. An upgrader with no saved page still takes the hasPriorUse path and
 * saves Home. */
internal fun shouldSaveLaunchPage(restored: Boolean, page: Int, savedPage: Int, noSavedPage: Boolean): Boolean =
    !restored && (page != savedPage || noSavedPage)

/** Back on setup's first step: a re-run of an already finished setup returns Home instead of leaving the app;
 * a first run still exits, as the notice asks. */
internal fun backOnFirstSetupStepLeavesToHome(savedPage: Int): Boolean = savedPage == 3

/** An install with no saved page is a fresh install only when nothing on the phone says Hox was used before:
 * an update from a version that saved no page must not throw a working user back into setup. */
internal fun hasPriorUse(noticeAccepted: Boolean, typingKeys: Int, speechKeys: Int): Boolean =
    noticeAccepted || typingKeys > 0 || speechKeys > 0

/** The page a cold launch opens: Home once setup has finished — saved, nothing left to finish, or never owed by
 * an install with signs of prior use — and setup only for a fresh install with steps left. */
internal fun launchPage(savedPage: Int, priorUse: Boolean, nothingLeftToFinish: Boolean): Int =
    if (savedPage == 3 || priorUse || nothingLeftToFinish) 3 else savedPage.coerceIn(1, 3)

/** The Try step's success state appears only after real non-whitespace text has arrived in the test box. */
internal fun hasRealTryText(text: String): Boolean = text.any { !it.isWhitespace() }

/** What keyboard layout the keyboard would use today before the user picks one in setup. */
internal fun defaultKeyboardLayout(pinned: Spoken?, spoken: DictationLanguage): Spoken =
    pinned ?: spoken.layout ?: Spoken.English

/** What keyboard layout card starts selected in setup: null means Automatic, matching Settings. */
internal fun setupSelectedLayout(pinned: Spoken?, arabicLayout: Boolean = false): Spoken? =
    pinned?.takeIf { !it.labs || (it == Spoken.Arabic && arabicLayout) }

/** Human-readable layout family name shown on layout cards in setup and Settings. */
internal fun layoutShortName(spoken: Spoken): String = when (spoken.layoutCode) {
    "fr" -> "AZERTY"
    "de", "hu" -> "QWERTZ"
    "ru" -> "ЙЦУКЕН"
    "ar" -> "العربية"
    "tr" -> "Türkçe Q"
    else -> "QWERTY"
}

/** Primary explicit layouts shown after Automatic on the Keyboard layout step (QWERTY, AZERTY, QWERTZ, plus any pinned layout). */
internal fun primarySetupLayouts(selected: Spoken? = null): List<Spoken> = buildList {
    val core = listOf(Spoken.English, Spoken.French, Spoken.German)
    if (selected != null && selected !in core) add(selected)
    core.forEach { add(it) }
}

/** Uppercase top letter row from [KeyboardLetters] for miniature card previews. */
internal fun setupLayoutTopRow(spoken: Spoken): String =
    KeyboardLetters.rows(spoken.layoutCode).first().uppercase(Locale.ROOT)
