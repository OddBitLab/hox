package com.oddbitlab.hox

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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oddbitlab.hox.keyboard.KeyboardPreview
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.SpeechPreferences
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.megabytes
import com.oddbitlab.hox.speech.moxFailureRes
import com.oddbitlab.hox.typing.TypingPreferences

internal val setupTryMicIcon: Int get() = R.drawable.hex_mark

private val setupColumn = 520.dp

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
    transfer: ModelImportJob.State,
    partialMoxBytes: Long,
    /** Whether a model that runs is on the phone now: with none, the voice-test step offers the download instead of
     * a try that can only fail. */
    canDictate: Boolean = true,
    /** The Type switch, or null in a build that does not carry Type: its row is then left out. */
    typeOn: Boolean? = null,
    onType: (Boolean) -> Unit = {},
    typeState: TypeModel.State = TypeModel.State.Missing(),
    downloadType: () -> Unit = {},
    cancelType: () -> Unit = {},
    typeMobileData: () -> Unit = {},
    /** The Mox switch: off, Mox is not downloaded and not used. */
    moxOn: Boolean = true,
    onMox: (Boolean) -> Unit = {},
    autoAdvancing: Boolean = false,
    initialTryText: String = "",
    onBack: (() -> Unit)?,
    accept: () -> Unit,
    microphone: () -> Unit,
    openMicSettings: () -> Unit,
    enableKeyboard: () -> Unit,
    chooseKeyboard: () -> Unit,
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
    val stepTitle = stringResource(setupStepTitle(step, typeInApp = typeOn != null))

    Box(
        modifier = Modifier.fillMaxSize().background(pageBg).safeDrawingPadding()
            .semantics { paneTitle = stepTitle }
            .testTag("setup-step-title"),
        contentAlignment = Alignment.TopCenter,
    ) {
        // The steps take the whole width, so a swipe in a wide screen's margins scrolls them; what they draw
        // stays in the centred column.
        val columnPx = with(LocalDensity.current) { setupColumn.roundToPx() }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = setupColumn).fillMaxWidth()) {
                SetupTopBar(step = step, onBack = onBack)
            }

            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val forward = targetState.ordinal >= initialState.ordinal
                    val offset = { full: Int -> minOf(full, columnPx).let { if (forward) it / 4 else -it / 4 } }
                    val exitOffset = { full: Int -> minOf(full, columnPx).let { if (forward) -it / 5 else it / 5 } }
                    (slideInHorizontally(tween(250), offset) + fadeIn(tween(250))) togetherWith
                        (slideOutHorizontally(tween(200), exitOffset) + fadeOut(tween(180)))
                },
                label = "setup-step",
            ) { activeStep ->
                val title = stringResource(setupStepTitle(activeStep, typeInApp = typeOn != null))
                when (activeStep) {
                    SetupStep.Welcome -> SetupStepScaffold(
                        body = { room ->
                            WelcomeBody(
                                room = room,
                                header = { StepHeader(title, stringResource(R.string.setup_welcome_subtitle), mark = true) },
                                keyboard = { SetupKeyboard() },
                                notice = { WelcomeNotice() },
                            )
                        },
                        primaryText = stringResource(R.string.setup_accept_notice),
                        onPrimary = accept,
                        keepsRoom = false,
                    )

                    SetupStep.Microphone -> SetupStepScaffold(
                        body = {
                            StepHeader(title, stringResource(R.string.setup_mic_detail))
                            Card {
                                SetupRow(
                                    title = stringResource(R.string.setup_row_microphone),
                                    note = stringResource(when {
                                        snapshot.microphone -> R.string.setup_allowed
                                        snapshot.microphoneNeedsSettings -> R.string.setup_mic_settings_hint
                                        else -> R.string.setup_not_allowed
                                    }),
                                    done = snapshot.microphone,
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
                        body = {
                            StepHeader(title, stringResource(R.string.setup_keyboard_detail))
                            Card {
                                SetupRow(
                                    title = stringResource(R.string.setup_keyboard_step1_title),
                                    note = stringResource(R.string.setup_keyboard_step1_detail),
                                    done = snapshot.keyboardEnabled,
                                    action = stringResource(R.string.setup_keyboard_step1_button),
                                    onAction = enableKeyboard,
                                    mod = Modifier.testTag("setup-checklist-item-1"),
                                )
                                Rule()
                                SetupRow(
                                    title = stringResource(R.string.setup_keyboard_step2_title),
                                    note = stringResource(R.string.setup_keyboard_step2_detail),
                                    done = snapshot.keyboardChosen,
                                    // Android's switcher lists Hox only once it is turned on.
                                    action = if (snapshot.keyboardEnabled) stringResource(R.string.setup_keyboard_step2_button) else null,
                                    onAction = chooseKeyboard,
                                    mod = Modifier.testTag("setup-checklist-item-2"),
                                )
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

                    SetupStep.Mox -> {
                        // A download belongs to the process, not to this step: setup goes on while it runs.
                        val moxAction = moxStepPrimary(snapshot.moxInstalled, transfer, partialMoxBytes).second
                        val moxLoading = !snapshot.moxInstalled && moxAction == MoxPrimaryAction.Pause
                        val moxWaiting = !snapshot.moxInstalled && moxAction == MoxPrimaryAction.MobileData
                        val typeLoading = typeState == TypeModel.State.Queued || typeState is TypeModel.State.Downloading
                        val typeWaiting = typeState == TypeModel.State.WaitingForWifi
                        // What a tap on the button starts: switched on, not here, and not already on its way.
                        val startMox = moxOn && !snapshot.moxInstalled && !moxLoading && !moxWaiting
                        val startType = typeOn == true && typeState != TypeModel.State.Ready && !typeLoading && !typeWaiting
                        val startBytes = (if (startMox) Mox.SIZE_BYTES else 0L) + (if (startType) TypeModel.sizeBytes else 0L)
                        val start = startMox || startType
                        val flying = moxLoading || moxWaiting || typeLoading || typeWaiting
                        SetupStepScaffold(
                            body = {
                                StepHeader(title, stringResource(if (typeOn != null) R.string.setup_models_detail
                                    else R.string.setup_mox_detail))
                                Card {
                                    val moxState = when {
                                        !moxOn -> null
                                        snapshot.moxInstalled -> stringResource(R.string.setup_mox_ready)
                                        moxWaiting -> stringResource(R.string.setup_mox_waiting_wifi)
                                        else -> (transfer as? ModelImportJob.State.Failed)
                                            ?.takeIf { it.source == ModelImportJob.Source.Link }
                                            ?.let { stringResource(moxFailureRes(it.problem)) }
                                    }
                                    ModelChoice(Mox.DISPLAY_NAME, stringResource(R.string.setup_mox_line), Mox.megabytes,
                                        moxOn, onMox, moxState,
                                        waiting = moxOn && moxWaiting, mobileData = mobileData, cancel = cancelMox) {
                                        if (snapshot.moxInstalled) MoxNote(stringResource(R.string.setup_mox_ready))
                                        else MoxTransfer(transfer, partialMoxBytes)
                                    }
                                    if (typeOn != null) {
                                        Rule()
                                        ModelChoice(stringResource(R.string.late_correction),
                                            stringResource(R.string.late_correction_detail), TypeModel.megabytes,
                                            typeOn, onType, if (typeOn) typeSpoken(typeState) else null,
                                            waiting = typeOn && typeWaiting, mobileData = typeMobileData, cancel = cancelType) {
                                            if (typeState == TypeModel.State.Ready) MoxNote(stringResource(R.string.type_ready))
                                            else TypeProgress(typeState, aboutWifi = false)
                                        }
                                    }
                                }
                                if (start || moxWaiting || typeWaiting) MoxNote(stringResource(R.string.setup_mox_wifi))
                            },
                            primaryText = if (start) stringResource(R.string.models_download_size,
                                stringResource(R.string.models_size, megabytes(startBytes)))
                                else stringResource(R.string.setup_continue),
                            onPrimary = when {
                                // Mox first: Type waits its turn behind it.
                                start -> ({
                                    if (startMox) downloadMox()
                                    if (startType) downloadType()
                                })
                                flying -> ({ skip(activeStep) })
                                else -> ({ done(activeStep) })
                            },
                            secondaryText = when {
                                start -> stringResource(R.string.setup_not_now)
                                moxLoading || typeLoading -> stringResource(R.string.setup_mox_pause_short)
                                flying -> stringResource(R.string.setup_not_now)
                                else -> null
                            },
                            onSecondary = {
                                if (!start && (moxLoading || typeLoading)) {
                                    if (typeLoading || typeWaiting) cancelType()
                                    if (moxLoading || moxWaiting) cancelMox()
                                } else skip(activeStep)
                            },
                        )
                    }

                    SetupStep.Try -> {
                        // "It worked" only when the text came through Hox itself: typed with another keyboard
                        // it proves nothing, so the success line and the Finish primary wait for Hox to be the
                        // keyboard in use. The system picker lists only enabled keyboards, so while Hox is not
                        // enabled this step offers enabling it, as the Keyboard step does, never a picker that
                        // cannot list Hox.
                        val tried = hasRealTryText(tryText) && snapshot.keyboardChosen
                        val keyboardReady = snapshot.keyboardChosen
                        // With no model that can run, the step says so and offers the download instead of a try
                        // that can only fail; the model row shows how that download is going. With Mox switched off
                        // that was a choice: the step invites to type instead.
                        val (moxLabel, moxAction) = moxStepPrimary(snapshot.moxInstalled, transfer, partialMoxBytes)
                        val typeInstead = !canDictate && !moxOn
                        val canTry = canDictate || typeInstead
                        SetupStepScaffold(
                            body = {
                                StepHeader(title, stringResource(if (typeInstead) R.string.setup_try_type_detail
                                    else R.string.setup_voice_detail))
                                if (!canTry) {
                                    Label(stringResource(if (moxAction == MoxPrimaryAction.Pause)
                                        R.string.setup_try_downloading else R.string.setup_try_needs_model), size = 15)
                                    Card {
                                        MoxRow(
                                            installed = snapshot.moxInstalled,
                                            transfer = transfer,
                                            partialBytes = partialMoxBytes,
                                            onCancelWaiting = cancelMox,
                                        )
                                    }
                                }
                                TryField(text = tryText, onTextChange = { tryText = it }, success = tried, ink = ink,
                                    typing = typeInstead)
                            },
                            primaryText = stringResource(when {
                                keyboardReady && canTry -> R.string.setup_finish_short
                                keyboardReady -> moxLabel
                                !snapshot.keyboardEnabled -> R.string.setup_keyboard_enable_action
                                else -> R.string.setup_try_choose_keyboard
                            }),
                            onPrimary = when {
                                keyboardReady && canTry -> ({ done(activeStep) })
                                keyboardReady -> when (moxAction) {
                                    MoxPrimaryAction.Continue -> ({ done(activeStep) })
                                    MoxPrimaryAction.Pause -> cancelMox
                                    MoxPrimaryAction.MobileData -> mobileData
                                    else -> downloadMox
                                }
                                !snapshot.keyboardEnabled -> enableKeyboard
                                else -> chooseKeyboard
                            },
                            secondaryText = if (tried && canTry) null else stringResource(R.string.setup_not_now),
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

    Column(Modifier.fillMaxWidth().padding(start = if (onBack != null) 12.dp else HoxSpace.lg, end = HoxSpace.lg, top = 8.dp, bottom = 4.dp)) {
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

/** One step: its [body] from the top, scrolling when it must, and its buttons always in view under it. [body] is given
 * the height it has before it scrolls. */
@Composable
private fun SetupStepScaffold(
    body: @Composable (Dp) -> Unit,
    primaryText: String,
    onPrimary: () -> Unit,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null,
    /** Whether the step has a second button in another state: its room is kept, so the first one never moves. */
    keepsRoom: Boolean = true,
) {
    val scrollState = rememberScrollState()
    val pageBg = colorResource(R.color.page)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val room = maxHeight - HoxSpace.md * 2
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .wrapContentWidth()
                    .widthIn(max = setupColumn)
                    .fillMaxWidth()
                    .padding(horizontal = HoxSpace.lg, vertical = HoxSpace.md),
                verticalArrangement = Arrangement.spacedBy(HoxSpace.lg),
            ) {
                body(room)
            }
            if (scrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .widthIn(max = setupColumn)
                        .fillMaxWidth()
                        .height(28.dp)
                        .background(Brush.verticalGradient(listOf(pageBg.copy(alpha = 0f), pageBg)))
                        .testTag("setup-scroll-fade"),
                )
            }
        }

        Column(
            modifier = Modifier
                .widthIn(max = setupColumn)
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
            } else if (keepsRoom) Spacer(Modifier.height(48.dp))
        }
    }
}

/** A step's title and its one line, as a settings page's title is set; [mark] puts the Hox mark before it, as on Home. */
@Composable
private fun StepHeader(title: String, line: String, mark: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HoxSpace.sm)) {
        Row {
            if (mark) {
                // The drawing has empty sides: its capsule stands on the left edge, not its box.
                LineMark(size = 27.dp, line = 31, color = R.color.ink, mod = Modifier.offset(x = (-7).dp))
            }
            Label(title, size = 26, weight = FontWeight.SemiBold, mod = Modifier.semantics { heading() })
        }
        Label(line, size = 15, muted = true)
    }
}

/** The Hox mark beside a text whose lines are [line] sp high: in the middle of the first one at any text size. */
@Composable
private fun LineMark(size: Dp, line: Int, color: Int, mod: Modifier = Modifier) {
    Box(mod.height(with(LocalDensity.current) { line.sp.toDp() }), contentAlignment = Alignment.Center) {
        Image(painterResource(setupTryMicIcon), null, Modifier.size(size), colorFilter = ColorFilter.tint(colorResource(color)))
    }
}

/** The first step: the notice ends the page, right above the button that accepts it, and the keyboard is shown between
 * it and the title only where all three fit in [room]. The notice never has to be scrolled to for a picture's sake. */
@Composable
private fun WelcomeBody(
    room: Dp,
    header: @Composable () -> Unit,
    keyboard: @Composable () -> Unit,
    notice: @Composable () -> Unit,
) {
    Layout(contents = listOf(header, keyboard, notice), modifier = Modifier.fillMaxWidth()) { (top, middle, end), constraints ->
        val free = Constraints(minWidth = constraints.maxWidth, maxWidth = constraints.maxWidth)
        val gap = HoxSpace.lg.roundToPx()
        val title = top.first().measure(free)
        val text = end.first().measure(free)
        val board = middle.first().measure(free)
        val height = maxOf(room.roundToPx(), title.height + gap + text.height)
        val left = height - title.height - text.height
        layout(constraints.maxWidth, height) {
            title.place(0, 0)
            if (board.height + 2 * gap <= left) board.place(0, title.height + gap)
            text.place(0, height - text.height)
        }
    }
}

/** The person's own keyboard, drawn by the keyboard's code ([KeyboardPreview]): a picture, silent to TalkBack. */
@Composable
private fun SetupKeyboard() {
    // Dark mode does not recreate the screen, and the caps read their colours once: another configuration draws it again.
    key(LocalConfiguration.current) {
        AndroidView(
            factory = { context ->
                val typing = TypingPreferences(context)
                val spoken = SpeechPreferences(context).spoken
                KeyboardPreview(context, typing, defaultKeyboardLayout(typing.layout, spoken), spoken)
            },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(HoxRadius.button))
                .clearAndSetSemantics { testTag = "setup-keyboard" },
        )
    }
}

@Composable
private fun WelcomeNotice() {
    Column(verticalArrangement = Arrangement.spacedBy(HoxSpace.xs)) {
        Label(stringResource(R.string.about_notice_title), size = 13, muted = true, weight = FontWeight.SemiBold)
        Label(stringResource(R.string.setup_welcome_notice), size = 13, muted = true)
    }
}

/** A row of a setup card, in the shape of the Speech models rows: what it is, its state under it, and at the end a tick
 * once it is done or the one word that does it. TalkBack hears it when it is done: the tick is silent, and the action it
 * replaces just disappears. */
@Composable
private fun SetupRow(title: String, note: String, done: Boolean, mod: Modifier = Modifier, action: String? = null,
                     onAction: () -> Unit = {}) {
    val doneText = stringResource(R.string.setup_item_done, title)
    val offered = action.takeIf { !done }
    // At the largest text sizes the action leaves the text no room beside it: it goes under it, as Entry's value does.
    val below = LocalDensity.current.fontScale >= 1.5f
    Row(
        mod.fillMaxWidth().semantics {
            liveRegion = LiveRegionMode.Polite
            if (done) contentDescription = doneText
        }.heightIn(min = 62.dp).padding(start = 16.dp, end = if (offered != null && !below) 4.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Label(title, weight = FontWeight.Medium)
            Label(note, size = 13, muted = true)
            if (offered != null && below) Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onAction),
                contentAlignment = Alignment.CenterStart) { Label(offered, weight = FontWeight.Medium, size = 15) }
        }
        if (done) DoneTick()
        else if (offered != null && !below) Action(offered, onAction)
    }
}

@Composable
private fun DoneTick() = Image(painterResource(R.drawable.ic_check), null, Modifier.size(22.dp),
    colorFilter = ColorFilter.tint(colorResource(R.color.ink)))

/** Mox as on Speech models: its name, its size or how its download is going, and a tick once it is here. */
@Composable
private fun MoxRow(
    installed: Boolean,
    transfer: ModelImportJob.State,
    partialBytes: Long,
    onCancelWaiting: () -> Unit,
) {
    val copying = (transfer as? ModelImportJob.State.Copying)?.takeIf { it.source == ModelImportJob.Source.Link }
    val waiting = transfer is ModelImportJob.State.WaitingForWifi && transfer.source == ModelImportJob.Source.Link
    val failed = (transfer as? ModelImportJob.State.Failed)?.takeIf { it.source == ModelImportJob.Source.Link }
    // TalkBack hears the download end or stall: these states only, never the percentage.
    val state = when {
        installed -> stringResource(R.string.setup_mox_ready)
        waiting -> stringResource(R.string.setup_mox_waiting_wifi)
        failed != null -> stringResource(moxFailureRes(failed.problem))
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp)
            .padding(start = 16.dp, end = if (waiting && !installed) 4.dp else 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Label(Mox.DISPLAY_NAME, weight = FontWeight.Medium, mod = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                if (state != null) stateDescription = state
            })
            when {
                installed -> MoxNote(stringResource(R.string.models_size, Mox.megabytes))
                waiting -> {
                    MoxNote(stringResource(R.string.setup_mox_waiting_wifi) + "\n" + stringResource(R.string.setup_mox_wifi))
                }
                else -> {
                    if (copying == null && failed == null && partialBytes <= 0L) {
                        MoxNote(stringResource(R.string.speech_model_mox_detail, Mox.megabytes) +
                            "\n" + stringResource(R.string.setup_mox_wifi))
                    }
                    MoxTransfer(transfer, partialBytes)
                }
            }
        }
        if (installed) DoneTick() else if (waiting) Action(stringResource(R.string.words_cancel), onCancelWaiting)
    }
}

/** How a Mox download stands, under its row's lines: nothing when none was started. */
@Composable
private fun MoxTransfer(transfer: ModelImportJob.State, partialBytes: Long) {
    val link = when (transfer) {
        is ModelImportJob.State.Copying -> transfer.takeIf { it.source == ModelImportJob.Source.Link }
        is ModelImportJob.State.WaitingForWifi -> transfer.takeIf { it.source == ModelImportJob.Source.Link }
        is ModelImportJob.State.Failed -> transfer.takeIf { it.source == ModelImportJob.Source.Link }
        else -> null
    }
    val failed = link as? ModelImportJob.State.Failed
    when (link) {
        is ModelImportJob.State.Copying -> {
            val total = link.totalBytes?.takeIf { it > 0 } ?: Mox.SIZE_BYTES
            val percent = Mox.percent(link.copiedBytes)
            SetupProgress(percent, stringResource(R.string.setup_mox_downloading, percent), link.copiedBytes, megabytes(total))
        }
        is ModelImportJob.State.WaitingForWifi -> MoxNote(stringResource(R.string.setup_mox_waiting_wifi))
        else -> {
            if (partialBytes > 0L) {
                val percent = Mox.percent(partialBytes)
                SetupProgress(percent, if (failed != null) stringResource(R.string.setup_mox_paused, percent)
                    else stringResource(R.string.setup_mox_interrupted, percent), partialBytes, Mox.megabytes, under = failed == null)
            }
            if (failed != null) MoxNote(stringResource(moxFailureRes(failed.problem)))
        }
    }
}

/** One of the models to choose on the model step: its switch, which means "I want this one", and under it how it
 * stands while the switch is on. Waiting for Wi-Fi, its two ways on. */
@Composable
private fun ModelChoice(
    name: String,
    line: String,
    size: Int,
    on: Boolean,
    change: (Boolean) -> Unit,
    /** What TalkBack hears when the download ends or stalls. */
    spoken: String?,
    waiting: Boolean,
    mobileData: () -> Unit,
    cancel: () -> Unit,
    status: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().semantics {
        liveRegion = LiveRegionMode.Polite
        if (spoken != null) stateDescription = spoken
    }) {
        Toggle(name, line + "\n" + stringResource(R.string.models_size, size), on, change = change)
        if (on) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { StatusRoom(status) }
        if (on && waiting) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
            Action(stringResource(R.string.model_use_mobile_data), mobileData)
            Action(stringResource(R.string.words_cancel), cancel)
        }
    }
}

/** Room under a status, taken only when there is one. */
@Composable
private fun StatusRoom(status: @Composable () -> Unit) {
    Layout(content = { Column { status() } }) { measurables, constraints ->
        val placed = measurables.first().measure(constraints)
        val room = if (placed.height == 0) 0 else 10.dp.roundToPx()
        layout(placed.width, placed.height + room) { placed.place(0, 0) }
    }
}

@Composable
internal fun MoxNote(text: String) = Label(text, size = 13, muted = true)

/** A download's line, and the megabytes and [status] below it: side by side, or the status [under] the megabytes when it
 * is a sentence, and at the largest text sizes, where a long word has no room beside a number. */
@Composable
internal fun SetupProgress(percent: Int, status: String, bytes: Long, totalMb: Int, under: Boolean = false) {
    Column(Modifier.padding(top = HoxSpace.sm), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(colorResource(R.color.rule))) {
            Spacer(Modifier.fillMaxWidth(percent.coerceIn(0, 100) / 100f).height(8.dp).clip(RoundedCornerShape(50))
                .background(colorResource(R.color.ink)))
        }
        val amount = stringResource(R.string.setup_mox_progress_mb, megabytes(bytes), totalMb)
        if (under || LocalDensity.current.fontScale >= 1.5f) MoxNote(amount + "\n" + status)
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(status, size = 13, muted = true, mod = Modifier.weight(1f))
            Label(amount, size = 13, muted = true)
        }
    }
}

@Composable
private fun TryField(text: String, onTextChange: (String) -> Unit, success: Boolean, ink: androidx.compose.ui.graphics.Color,
                     /** No dictation by choice: the field invites to type, with no mark for the key to hold. */
                     typing: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(HoxSpace.md)) {
        Card {
            BasicTextField(
                value = text,
                onValueChange = onTextChange,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 104.dp).testTag("setup-try-field"),
                textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(ink),
                decorationBox = { field ->
                    Box {
                        // The mark shows which key is the Hox key.
                        if (text.isEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!typing) LineMark(size = 20.dp, line = 21, color = R.color.quiet)
                            Label(stringResource(if (typing) R.string.setup_try_type_hint else R.string.keyboard_hint_hold),
                                muted = true)
                        }
                        field()
                    }
                },
            )
        }
        AnimatedVisibility(visible = success, enter = fadeIn(tween(240)) + expandVertically(tween(240))) {
            Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DoneTick()
                Label(stringResource(R.string.setup_try_success), size = 15, weight = FontWeight.Medium)
            }
        }
    }
}
