package com.oddbitlab.hox

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oddbitlab.hox.keyboard.ScreenshotRules
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.speech.megabytes
import com.oddbitlab.hox.speech.moxFailureRes

internal val setupTryMicIcon: Int get() = R.drawable.hex_mark

/** The model step's one primary action for the transfer state: what the button says and what it does. Shared by the
 * model step and, while no model can run, the voice-test step. */
internal enum class MoxPrimaryAction { Continue, Pause, MobileData, Retry, Resume, Download }

internal fun moxStepPrimary(installed: Boolean, transfer: ModelImportJob.State,
                            partialBytes: Long): Pair<Int, MoxPrimaryAction> {
    val isCopying = transfer is ModelImportJob.State.Copying && transfer.source == ModelImportJob.Source.Link
    val isWaitingWifi = transfer is ModelImportJob.State.WaitingForWifi && transfer.source == ModelImportJob.Source.Link
    val isFailed = transfer is ModelImportJob.State.Failed && transfer.source == ModelImportJob.Source.Link
    val hasPartial = !installed && !isCopying && !isWaitingWifi && partialBytes > 0L
    return when {
        installed -> R.string.setup_continue to MoxPrimaryAction.Continue
        isCopying -> R.string.setup_mox_pause to MoxPrimaryAction.Pause
        isWaitingWifi -> R.string.setup_mox_mobile_data to MoxPrimaryAction.MobileData
        isFailed -> R.string.setup_mox_retry to MoxPrimaryAction.Retry
        hasPartial -> R.string.setup_mox_resume to MoxPrimaryAction.Resume
        else -> R.string.setup_mox_download to MoxPrimaryAction.Download
    }
}

@Composable
internal fun SetupFlowScreen(
    step: SetupStep,
    snapshot: SetupSnapshot,
    selectedLayout: Spoken?,
    arabicLayout: Boolean,
    photosDenied: Boolean,
    transfer: ModelImportJob.State,
    partialMoxBytes: Long,
    /** Whether a model that runs is on the phone now: with none, the voice-test step offers the download instead of
     * a try that can only fail. */
    canDictate: Boolean = true,
    /** The stored "Show clipboard in password fields" choice, the same one as in Settings, Clipboard. */
    clipboardInPasswords: Boolean = false,
    clipboardHistoryOn: Boolean = true,
    onClipboardInPasswords: (Boolean) -> Unit = {},
    autoAdvancing: Boolean = false,
    initialTryText: String = "",
    onBack: (() -> Unit)?,
    accept: () -> Unit,
    microphone: () -> Unit,
    openMicSettings: () -> Unit,
    enableKeyboard: () -> Unit,
    chooseKeyboard: () -> Unit,
    chooseLayout: (Spoken?) -> Unit,
    requestPhotos: () -> Unit,
    downloadMox: () -> Unit,
    mobileData: () -> Unit,
    cancelMox: () -> Unit,
    done: (SetupStep) -> Unit,
    skip: (SetupStep) -> Unit,
) {
    var tryText by rememberSaveable(initialTryText) { mutableStateOf(initialTryText) }
    val pageBg = colorResource(R.color.page)
    val ink = colorResource(R.color.ink)
    // TalkBack says the new step's title: the screen root is a pane named after the step, so a step change is
    // spoken without the root becoming a focus stop of its own.
    val stepTitle = stringResource(setupStepTitle(step))

    Box(
        modifier = Modifier.fillMaxSize().background(pageBg).safeDrawingPadding()
            .semantics { paneTitle = stepTitle }
            .testTag("setup-step-title"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxSize()) {
            SetupTopBar(step = step, onBack = onBack)

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val offset = { width: Int -> if (forward) width / 4 else -width / 4 }
                    val exitOffset = { width: Int -> if (forward) -width / 5 else width / 5 }
                    (slideInHorizontally(tween(250), offset) + fadeIn(tween(250))) togetherWith
                        (slideOutHorizontally(tween(200), exitOffset) + fadeOut(tween(180)))
                },
                label = "setup-step",
            ) { activeStep ->
                when (activeStep) {
                    SetupStep.Welcome -> SetupStepScaffold(
                        hero = {
                            WelcomeHero(
                                title = stringResource(R.string.setup_welcome_heading),
                                subtitle = stringResource(R.string.setup_welcome_subtitle),
                            )
                        },
                        body = { WelcomeNoticeCard() },
                        primaryText = stringResource(R.string.setup_accept_notice),
                        onPrimary = accept,
                    )

                    SetupStep.Microphone -> SetupStepScaffold(
                        hero = {
                            StepHero(
                                icon = R.drawable.ic_mic,
                                title = stringResource(R.string.setup_mic_title),
                                subtitle = stringResource(R.string.setup_mic_detail),
                                completed = snapshot.microphone || autoAdvancing,
                            )
                        },
                        body = {
                            if (snapshot.microphone) {
                                CompletedStatusCard(stringResource(R.string.setup_mic_ready))
                            } else if (snapshot.microphoneNeedsSettings) {
                                InfoNoteCard(
                                    icon = R.drawable.ic_info,
                                    text = stringResource(R.string.setup_mic_settings_hint),
                                )
                            }
                        },
                        primaryText = stringResource(when {
                            snapshot.microphone -> R.string.setup_continue
                            snapshot.microphoneNeedsSettings -> R.string.setup_mic_settings_action
                            else -> R.string.setup_mic_action
                        }),
                        onPrimary = when {
                            snapshot.microphone -> ({ done(activeStep) })
                            snapshot.microphoneNeedsSettings -> openMicSettings
                            else -> microphone
                        },
                        secondaryText = if (snapshot.microphone) null else stringResource(R.string.setup_not_now),
                        onSecondary = { skip(activeStep) },
                    )

                    SetupStep.Keyboard -> SetupStepScaffold(
                        hero = {
                            StepHero(
                                icon = R.drawable.ic_keyboard,
                                title = stringResource(R.string.setup_keyboard_title),
                                subtitle = stringResource(R.string.setup_keyboard_detail),
                                completed = snapshot.complete(SetupStep.Keyboard) || autoAdvancing,
                            )
                        },
                        body = {
                            KeyboardChecklistCard(
                                enabled = snapshot.keyboardEnabled,
                                chosen = snapshot.keyboardChosen,
                                onEnable = enableKeyboard,
                                onChoose = chooseKeyboard,
                            )
                            if (snapshot.complete(SetupStep.Keyboard)) {
                                Spacer(Modifier.height(HoxSpace.md))
                                CompletedStatusCard(stringResource(R.string.setup_keyboard_ready))
                            }
                        },
                        primaryText = stringResource(when {
                            snapshot.complete(SetupStep.Keyboard) -> R.string.setup_continue
                            !snapshot.keyboardEnabled -> R.string.setup_keyboard_enable_action
                            else -> R.string.setup_keyboard_choose_action
                        }),
                        onPrimary = when {
                            snapshot.complete(SetupStep.Keyboard) -> ({ done(activeStep) })
                            !snapshot.keyboardEnabled -> enableKeyboard
                            else -> chooseKeyboard
                        },
                        secondaryText = if (snapshot.complete(SetupStep.Keyboard)) null else stringResource(R.string.setup_not_now),
                        onSecondary = { skip(activeStep) },
                    )

                    SetupStep.KeyboardLayout -> SetupStepScaffold(
                        hero = {
                            StepHero(
                                icon = R.drawable.ic_layout,
                                title = stringResource(R.string.setup_layout_title),
                                subtitle = stringResource(R.string.setup_layout_detail),
                                compact = true,
                            )
                        },
                        body = {
                            KeyboardLayoutStepBody(
                                selected = selectedLayout,
                                arabicLayout = arabicLayout,
                                onChoose = chooseLayout,
                            )
                        },
                        primaryText = stringResource(R.string.setup_continue),
                        onPrimary = { done(activeStep) },
                        secondaryText = stringResource(R.string.setup_skip_action),
                        onSecondary = { skip(activeStep) },
                        compact = true,
                    )

                    SetupStep.PhotosClipboard -> SetupStepScaffold(
                        hero = {
                            StepHero(
                                icon = R.drawable.ic_image,
                                title = stringResource(R.string.setup_photos_title),
                                subtitle = stringResource(R.string.setup_photos_detail),
                            )
                        },
                        body = {
                            PhotosClipboardStepBody(
                                access = snapshot.photosAccess,
                                denied = photosDenied,
                                onRequestPhotos = requestPhotos,
                                inPasswords = clipboardInPasswords,
                                historyOn = clipboardHistoryOn,
                                onInPasswordsChange = onClipboardInPasswords,
                            )
                        },
                        primaryText = stringResource(R.string.setup_continue),
                        onPrimary = { done(activeStep) },
                        secondaryText = stringResource(R.string.setup_skip_action),
                        onSecondary = { skip(activeStep) },
                    )

                    SetupStep.Mox -> {
                        val (moxLabel, moxAction) = moxStepPrimary(snapshot.moxInstalled, transfer, partialMoxBytes)
                        SetupStepScaffold(
                            hero = {
                                StepHero(
                                    icon = R.drawable.ic_download,
                                    title = stringResource(R.string.setup_mox_title),
                                    subtitle = stringResource(R.string.setup_mox_detail),
                                    completed = snapshot.moxInstalled,
                                )
                            },
                            body = {
                                MoxStepCard(
                                    installed = snapshot.moxInstalled,
                                    transfer = transfer,
                                    partialBytes = partialMoxBytes,
                                    onCancelWaiting = cancelMox,
                                )
                            },
                            primaryText = stringResource(moxLabel),
                            onPrimary = when (moxAction) {
                                MoxPrimaryAction.Continue -> ({ done(activeStep) })
                                MoxPrimaryAction.Pause -> cancelMox
                                MoxPrimaryAction.MobileData -> mobileData
                                else -> downloadMox
                            },
                            secondaryText = if (snapshot.moxInstalled) null else stringResource(R.string.setup_not_now),
                            onSecondary = { skip(activeStep) },
                        )
                    }

                    SetupStep.Try -> {
                        val hasText = hasRealTryText(tryText)
                        // "It worked" only when the text came through Hox itself: typed with another keyboard
                        // it proves nothing, so the success card, the done badge and the Finish primary wait
                        // for Hox to be the keyboard in use. The system picker lists only enabled keyboards,
                        // so while Hox is not enabled this step offers enabling it, as the Keyboard step does,
                        // never a picker that cannot list Hox.
                        val tried = hasText && snapshot.keyboardChosen
                        val keyboardReady = snapshot.keyboardChosen
                        // With no model that can run, the step says so and offers the download instead of a try
                        // that can only fail; the model card shows how that download is going.
                        val (moxLabel, moxAction) = moxStepPrimary(snapshot.moxInstalled, transfer, partialMoxBytes)
                        SetupStepScaffold(
                            hero = {
                                StepHero(
                                    icon = setupTryMicIcon,
                                    title = stringResource(R.string.setup_voice_title),
                                    subtitle = stringResource(R.string.setup_voice_detail),
                                    completed = tried,
                                )
                            },
                            body = {
                                if (!canDictate) {
                                    InfoNoteCard(icon = R.drawable.ic_info,
                                        text = stringResource(R.string.setup_try_needs_model))
                                    Spacer(Modifier.height(HoxSpace.md))
                                    MoxStepCard(
                                        installed = snapshot.moxInstalled,
                                        transfer = transfer,
                                        partialBytes = partialMoxBytes,
                                        onCancelWaiting = cancelMox,
                                    )
                                    Spacer(Modifier.height(HoxSpace.md))
                                }
                                TryStepBody(
                                    text = tryText,
                                    onTextChange = { tryText = it },
                                    hasText = hasText,
                                    success = tried,
                                    ink = ink,
                                )
                            },
                            primaryText = stringResource(when {
                                keyboardReady && canDictate -> R.string.setup_finish_short
                                keyboardReady -> moxLabel
                                !snapshot.keyboardEnabled -> R.string.setup_keyboard_enable_action
                                else -> R.string.setup_try_choose_keyboard
                            }),
                            onPrimary = when {
                                keyboardReady && canDictate -> ({ done(activeStep) })
                                keyboardReady -> when (moxAction) {
                                    MoxPrimaryAction.Continue -> ({ done(activeStep) })
                                    MoxPrimaryAction.Pause -> cancelMox
                                    MoxPrimaryAction.MobileData -> mobileData
                                    else -> downloadMox
                                }
                                !snapshot.keyboardEnabled -> enableKeyboard
                                else -> chooseKeyboard
                            },
                            secondaryText = if (tried && canDictate) null else stringResource(R.string.setup_not_now),
                            onSecondary = { skip(activeStep) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupTopBar(step: SetupStep, onBack: (() -> Unit)?) {
    val filledCount = filledProgressSegments(step)
    val accent = colorResource(R.color.ink)
    val track = colorResource(R.color.rule)
    val ink = colorResource(R.color.ink)
    val backLabel = stringResource(R.string.back)
    val stepAnnouncement = stringResource(R.string.setup_step_count, step.number, SetupStep.COUNT)

    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onBack != null) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .semantics { contentDescription = backLabel }
                        .testTag("setup-back"),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(R.drawable.ic_back),
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        colorFilter = ColorFilter.tint(ink),
                    )
                }
            } else {
                Spacer(Modifier.size(44.dp))
            }

            Row(
                modifier = Modifier.weight(1f).testTag("setup-progress-bar"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(SetupStep.COUNT) { index ->
                    val filled = index < filledCount
                    val color by animateColorAsState(
                        targetValue = if (filled) accent else track,
                        animationSpec = tween(220),
                        label = "segment-$index",
                    )
                    Spacer(
                        Modifier
                            .weight(1f)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(color)
                            .testTag(if (filled) "setup-segment-filled-$index" else "setup-segment-empty-$index"),
                    )
                }
            }

            Spacer(Modifier.width(4.dp))
            Label(
                text = "${step.number}/${SetupStep.COUNT}",
                size = 13,
                muted = true,
                weight = FontWeight.SemiBold,
                mod = Modifier.semantics {
                    contentDescription = stepAnnouncement
                },
            )
        }
    }
}

@Composable
private fun SetupStepScaffold(
    hero: @Composable () -> Unit,
    body: @Composable () -> Unit,
    primaryText: String,
    onPrimary: () -> Unit,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val scrollState = rememberScrollState()
    val pageBg = colorResource(R.color.page)
    Column(Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = HoxSpace.lg, vertical = if (compact) HoxSpace.sm else HoxSpace.md),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(
                    if (compact) HoxSpace.md else HoxSpace.lg,
                    if (compact) Alignment.Top else Alignment.CenterVertically,
                ),
            ) {
                hero()
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    body()
                }
            }
            if (scrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(Brush.verticalGradient(listOf(pageBg.copy(alpha = 0f), pageBg)))
                        .testTag("setup-scroll-fade"),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HoxSpace.lg)
                .padding(top = HoxSpace.sm, bottom = HoxSpace.md),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(HoxSpace.xs),
        ) {
            HoxPrimaryButton(
                text = primaryText,
                onClick = onPrimary,
                modifier = Modifier.testTag("setup-primary"),
            )
            if (secondaryText != null && onSecondary != null) {
                HoxTextButton(
                    text = secondaryText,
                    onClick = onSecondary,
                    modifier = Modifier.fillMaxWidth().testTag("setup-secondary"),
                )
            }
        }
    }
}

@Composable
private fun WelcomeHero(title: String, subtitle: String) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(HoxSpace.md),
    ) {
        Box(
            modifier = Modifier
                .size(104.dp)
                .clip(RoundedCornerShape(HoxRadius.hero))
                .background(colorResource(R.color.launcher_background))
                .border(1.dp, colorResource(R.color.rule).copy(alpha = 0.35f), RoundedCornerShape(HoxRadius.hero)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painterResource(R.drawable.hox_launcher_mark),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier.size(74.dp),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(HoxSpace.sm),
        ) {
            Label(
                text = title,
                size = 28,
                weight = FontWeight.Bold,
                align = TextAlign.Center,
                mod = Modifier.semantics { heading() },
            )
            Label(
                text = subtitle,
                size = 16,
                muted = true,
                align = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StepHero(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    completed: Boolean = false,
    compact: Boolean = false,
) {
    val accent = colorResource(R.color.ink)
    val accentSoft = colorResource(R.color.sheet)
    val boxSize = if (compact) 56.dp else 104.dp
    val iconSize = if (compact) 32.dp else 64.dp
    val boxRadius = if (compact) HoxRadius.card else HoxRadius.hero
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compact) HoxSpace.sm else HoxSpace.md),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(boxSize)
                    .clip(RoundedCornerShape(boxRadius))
                    .background(accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    colorFilter = ColorFilter.tint(accent),
                )
            }
            AnimatedCheckBadge(
                visible = completed,
                size = if (compact) 24.dp else 32.dp,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) HoxSpace.xs else HoxSpace.sm),
        ) {
            Label(
                text = title,
                size = if (compact) 22 else 26,
                weight = FontWeight.Bold,
                align = TextAlign.Center,
                lines = if (compact) 1 else Int.MAX_VALUE,
                mod = Modifier.semantics { heading() },
            )
            Label(
                text = subtitle,
                size = if (compact) 14 else 15,
                muted = true,
                align = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun WelcomeNoticeCard() {
    val rule = colorResource(R.color.rule)
    val sheet = colorResource(R.color.sheet)
    val quiet = colorResource(R.color.quiet)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(sheet)
            .border(1.dp, rule, RoundedCornerShape(HoxRadius.card))
            .padding(HoxSpace.md),
        verticalArrangement = Arrangement.spacedBy(HoxSpace.sm),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HoxSpace.sm),
        ) {
            Image(
                painterResource(R.drawable.ic_info),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                colorFilter = ColorFilter.tint(quiet),
            )
            Label(
                text = stringResource(R.string.about_notice_title),
                size = 14,
                weight = FontWeight.SemiBold,
            )
        }
        Label(
            text = stringResource(R.string.setup_welcome_notice),
            size = 14,
            muted = true,
        )
    }
}

@Composable
private fun CompletedStatusCard(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(colorResource(R.color.sheet))
            .padding(horizontal = HoxSpace.md, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedCheckBadge(visible = true, size = 28.dp)
        Label(text = text, size = 15, weight = FontWeight.SemiBold, mod = Modifier.weight(1f))
    }
}

@Composable
private fun InfoNoteCard(@DrawableRes icon: Int, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(colorResource(R.color.sheet))
            .border(1.dp, colorResource(R.color.rule), RoundedCornerShape(HoxRadius.card))
            .padding(HoxSpace.md),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(
            painterResource(icon),
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp).size(18.dp),
            colorFilter = ColorFilter.tint(colorResource(R.color.quiet)),
        )
        Label(text = text, size = 14, muted = true, mod = Modifier.weight(1f))
    }
}

@Composable
private fun KeyboardChecklistCard(
    enabled: Boolean,
    chosen: Boolean,
    onEnable: () -> Unit,
    onChoose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(colorResource(R.color.sheet))
            .border(1.dp, colorResource(R.color.rule), RoundedCornerShape(HoxRadius.card)),
    ) {
        ChecklistItemRow(
            number = 1,
            title = stringResource(R.string.setup_keyboard_step1_title),
            detail = stringResource(R.string.setup_keyboard_step1_detail),
            done = enabled,
            actionText = stringResource(R.string.setup_keyboard_step1_button),
            actionEnabled = true,
            onAction = onEnable,
        )
        Rule()
        ChecklistItemRow(
            number = 2,
            title = stringResource(R.string.setup_keyboard_step2_title),
            detail = stringResource(R.string.setup_keyboard_step2_detail),
            done = chosen,
            actionText = stringResource(R.string.setup_keyboard_step2_button),
            actionEnabled = enabled,
            onAction = onChoose,
        )
    }
}

@Composable
private fun ChecklistItemRow(
    number: Int,
    title: String,
    detail: String,
    done: Boolean,
    actionText: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
) {
    // TalkBack hears the item when it completes: the check badge alone is silent and the action button
    // it replaces simply disappears, so the row is a polite live region that names the done item.
    val doneText = stringResource(R.string.setup_item_done, title)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HoxSpace.md, vertical = 14.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (done) contentDescription = doneText
            }
            .testTag("setup-checklist-item-$number"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            if (done) {
                AnimatedCheckBadge(visible = true, size = 32.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(colorResource(R.color.page))
                        .border(1.5.dp, colorResource(if (actionEnabled) R.color.ink else R.color.rule), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Label(number.toString(), size = 14, weight = FontWeight.Bold, muted = !actionEnabled)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(title, size = 15, weight = FontWeight.SemiBold)
            Label(detail, size = 13, muted = true)
        }
        if (!done) {
            HoxTonalButton(
                text = actionText,
                onClick = onAction,
                enabled = actionEnabled,
                compact = true,
            )
        }
    }
}

@Composable
private fun KeyboardLayoutStepBody(
    selected: Spoken?,
    arabicLayout: Boolean,
    onChoose: (Spoken?) -> Unit,
) {
    var showMore by rememberSaveable { mutableStateOf(false) }
    val primary = primarySetupLayouts(selected)
    val others = Spoken.available(arabicLayout).filter { it !in primary }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(HoxSpace.sm),
    ) {
        LayoutChoiceCard(
            title = stringResource(R.string.settings_automatic),
            subtitle = stringResource(R.string.setup_layout_automatic_detail),
            selected = selected == null,
            testTag = "setup-layout-auto",
            previewSpoken = null,
            onSelect = { onChoose(null) },
        )
        primary.forEach { spoken ->
            LayoutChoiceCard(
                title = layoutShortName(spoken),
                subtitle = spoken.label,
                selected = spoken == selected,
                testTag = "setup-layout-${spoken.layoutCode}",
                previewSpoken = spoken,
                onSelect = { onChoose(spoken) },
            )
        }
        if (others.isNotEmpty()) {
            AnimatedVisibility(visible = showMore, enter = fadeIn() + expandVertically()) {
                Column(verticalArrangement = Arrangement.spacedBy(HoxSpace.sm)) {
                    others.forEach { spoken ->
                        LayoutChoiceCard(
                            title = layoutShortName(spoken),
                            subtitle = spoken.label,
                            selected = spoken == selected,
                            testTag = "setup-layout-${spoken.layoutCode}",
                            previewSpoken = spoken,
                            onSelect = { onChoose(spoken) },
                        )
                    }
                }
            }
            HoxTextButton(
                text = stringResource(if (showMore) R.string.setup_layout_less else R.string.setup_layout_more),
                onClick = { showMore = !showMore },
                modifier = Modifier.fillMaxWidth().testTag("setup-layout-toggle-more"),
                accent = true,
            )
        }
    }
}

@Composable
private fun LayoutChoiceCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    testTag: String,
    previewSpoken: Spoken?,
    onSelect: () -> Unit,
) {
    val accent = colorResource(R.color.ink)
    val bg = colorResource(R.color.sheet)
    val borderColor = if (selected) accent else colorResource(R.color.rule)
    val borderWidth = if (selected) 2.dp else 1.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(bg)
            .border(borderWidth, borderColor, RoundedCornerShape(HoxRadius.card))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Label(title, size = 15, weight = FontWeight.SemiBold, lines = 1)
                Label(subtitle, size = 12, muted = true, lines = 1)
            }
            if (selected) {
                AnimatedCheckBadge(visible = true, size = 22.dp)
            } else {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, colorResource(R.color.rule), CircleShape),
                )
            }
        }
        if (previewSpoken != null) {
            LayoutTopRowPreview(spoken = previewSpoken, selected = selected)
        }
    }
}

@Composable
private fun PhotosClipboardStepBody(
    access: ScreenshotRules.Access,
    denied: Boolean,
    onRequestPhotos: () -> Unit,
    inPasswords: Boolean,
    historyOn: Boolean,
    onInPasswordsChange: (Boolean) -> Unit,
) {
    val sheet = colorResource(R.color.sheet)
    val rule = colorResource(R.color.rule)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Photos access card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HoxRadius.card))
                .background(sheet)
                .border(1.dp, rule, RoundedCornerShape(HoxRadius.card))
                .padding(HoxSpace.md),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LeadingIconBadge(icon = R.drawable.ic_image, tinted = access == ScreenshotRules.Access.Full)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Label(stringResource(R.string.setup_photos_card_title), size = 15, weight = FontWeight.SemiBold)
                    Label(stringResource(R.string.setup_photos_card_detail), size = 13, muted = true)
                }
                if (access == ScreenshotRules.Access.Full) {
                    AnimatedCheckBadge(visible = true, size = 26.dp)
                }
            }
            when {
                access == ScreenshotRules.Access.Full -> {
                    StatusPill(text = stringResource(R.string.setup_photos_allowed))
                }
                access == ScreenshotRules.Access.Partial -> {
                    Label(stringResource(R.string.setup_photos_partial), size = 13, muted = true)
                    HoxTonalButton(
                        text = stringResource(R.string.setup_photos_allow),
                        onClick = onRequestPhotos,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> {
                    if (denied) {
                        Label(stringResource(R.string.setup_photos_denied), size = 13, muted = true)
                    }
                    HoxTonalButton(
                        text = stringResource(R.string.setup_photos_allow),
                        onClick = onRequestPhotos,
                        modifier = Modifier.fillMaxWidth().testTag("setup-allow-photos"),
                    )
                }
            }
        }

        // Password fields show the saved clips, so without history the switch is locked, as in Settings.
        val showInPasswords = inPasswords && historyOn
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HoxRadius.card))
                .background(sheet)
                .border(1.dp, rule, RoundedCornerShape(HoxRadius.card))
                .toggleable(showInPasswords, enabled = historyOn, role = Role.Switch,
                    onValueChange = onInPasswordsChange)
                .testTag("setup-clipboard-in-passwords")
                .padding(HoxSpace.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LeadingIconBadge(icon = R.drawable.ic_clipboard, modifier = Modifier.align(Alignment.Top))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(stringResource(R.string.clipboard_in_passwords), size = 15, weight = FontWeight.SemiBold)
                Label(stringResource(if (historyOn) R.string.clipboard_in_passwords_detail
                    else R.string.offer_copied_needs_history), size = 13, muted = true)
            }
            SwitchMark(showInPasswords)
        }
    }
}

@Composable
private fun MoxStepCard(
    installed: Boolean,
    transfer: ModelImportJob.State,
    partialBytes: Long,
    onCancelWaiting: () -> Unit,
) {
    val isCopying = transfer is ModelImportJob.State.Copying && transfer.source == ModelImportJob.Source.Link
    val isWaitingWifi = transfer is ModelImportJob.State.WaitingForWifi && transfer.source == ModelImportJob.Source.Link
    val isFailed = transfer is ModelImportJob.State.Failed && transfer.source == ModelImportJob.Source.Link
    val sheet = colorResource(R.color.sheet)
    val rule = colorResource(R.color.rule)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(HoxRadius.card))
            .background(if (installed) colorResource(R.color.sheet) else sheet)
            .border(1.dp, if (installed) colorResource(R.color.ink).copy(alpha = 0.35f) else rule, RoundedCornerShape(HoxRadius.card))
            .padding(HoxSpace.md),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Label(Mox.DISPLAY_NAME, size = 17, weight = FontWeight.SemiBold)
                StatusPill(
                    text = stringResource(R.string.models_size, Mox.megabytes),
                    accent = false,
                )
            }
            when {
                installed -> AnimatedCheckBadge(visible = true, size = 26.dp)
                isWaitingWifi -> StatusPill(
                    text = stringResource(R.string.setup_mox_waiting_wifi),
                    icon = R.drawable.ic_wifi,
                )
                else -> StatusPill(
                    text = stringResource(R.string.setup_mox_wifi_badge),
                    accent = false,
                    icon = R.drawable.ic_wifi,
                )
            }
        }

        when {
            installed -> {
                Label(stringResource(R.string.setup_mox_ready), size = 15, weight = FontWeight.Medium)
            }
            isCopying -> {
                val copying = transfer as ModelImportJob.State.Copying
                val totalBytes = copying.totalBytes?.takeIf { it > 0 } ?: Mox.SIZE_BYTES
                val percent = Mox.percent(copying.copiedBytes)
                val copiedMb = megabytes(copying.copiedBytes)
                val totalMb = megabytes(totalBytes)
                SetupProgressLine(percent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Label(stringResource(R.string.setup_mox_downloading, percent), size = 14, weight = FontWeight.SemiBold)
                    Label(stringResource(R.string.setup_mox_progress_mb, copiedMb, totalMb), size = 13, muted = true)
                }
            }
            isWaitingWifi -> {
                Label(stringResource(R.string.setup_mox_wifi), size = 14, muted = true)
                HoxOutlinedButton(
                    text = stringResource(R.string.setup_mox_cancel),
                    onClick = onCancelWaiting,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            isFailed -> {
                val failed = transfer as ModelImportJob.State.Failed
                if (partialBytes > 0L) {
                    val percent = Mox.percent(partialBytes)
                    SetupProgressLine(percent)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Label(stringResource(R.string.setup_mox_paused, percent), size = 13, muted = true)
                        Label(stringResource(R.string.setup_mox_progress_mb, megabytes(partialBytes), Mox.megabytes), size = 13, muted = true)
                    }
                }
                Label(stringResource(moxFailureRes(failed.problem)), size = 14, muted = true)
            }
            partialBytes > 0L -> {
                val percent = Mox.percent(partialBytes)
                SetupProgressLine(percent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Label(stringResource(R.string.setup_mox_paused, percent), size = 14, weight = FontWeight.SemiBold)
                    Label(stringResource(R.string.setup_mox_progress_mb, megabytes(partialBytes), Mox.megabytes), size = 13, muted = true)
                }
                Label(stringResource(R.string.setup_mox_interrupted, percent), size = 13, muted = true)
            }
            else -> {
                Label(stringResource(R.string.setup_mox_size, Mox.megabytes), size = 14, weight = FontWeight.Medium)
                Label(stringResource(R.string.setup_mox_wifi), size = 13, muted = true)
            }
        }
    }
}

@Composable
private fun SetupProgressLine(percent: Int) {
    val fraction = percent.coerceIn(0, 100) / 100f
    Box(
        Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(50))
            .background(colorResource(R.color.rule)),
    ) {
        Spacer(
            Modifier
                .fillMaxWidth(fraction)
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(colorResource(R.color.ink)),
        )
    }
}

@Composable
private fun TryStepBody(
    text: String,
    onTextChange: (String) -> Unit,
    hasText: Boolean,
    success: Boolean,
    ink: androidx.compose.ui.graphics.Color,
) {
    val borderColor = colorResource(if (hasText) R.color.ink else R.color.rule)
    val sheet = colorResource(R.color.sheet)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(HoxRadius.card))
                .background(sheet)
                .border(if (hasText) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(HoxRadius.card))
                .padding(HoxSpace.md),
        ) {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).testTag("setup-try-field"),
                textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 17.sp, lineHeight = 24.sp),
                cursorBrush = SolidColor(colorResource(R.color.ink)),
                decorationBox = { field ->
                    Box {
                        if (text.isEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Image(
                                    painterResource(setupTryMicIcon),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    colorFilter = ColorFilter.tint(colorResource(R.color.quiet)),
                                )
                                Label(stringResource(R.string.setup_try_hint_mic), size = 15, muted = true)
                            }
                        }
                        field()
                    }
                },
            )
        }

        AnimatedVisibility(
            visible = success,
            enter = fadeIn(tween(240)) + expandVertically(tween(240)),
        ) {
            CompletedStatusCard(stringResource(R.string.setup_try_success))
        }
    }
}
