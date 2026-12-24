package com.oddbitlab.hox.speech

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.files.CenteredFileState
import com.oddbitlab.hox.files.ModelProgress
import com.oddbitlab.hox.files.PrimaryButton
import com.oddbitlab.hox.inter

internal sealed interface ModelLinkUiState {
    data object Empty : ModelLinkUiState
    data object Invalid : ModelLinkUiState
    /** A download was refused because another transfer is still running: answered, never ignored in silence. */
    data object Busy : ModelLinkUiState
    data class WaitingForWifi(val totalBytes: Long?) : ModelLinkUiState
    data class Downloading(val copiedBytes: Long, val totalBytes: Long?) : ModelLinkUiState
    data object PrivateFile : ModelLinkUiState
    data class Done(val name: String) : ModelLinkUiState
    data class Failed(val problem: ModelJobProblem, val neededBytes: Long?) : ModelLinkUiState
}

/** Settings' paste-a-link page. Paste reads the clipboard only because the person tapped Paste; downloading starts
 * only because the person tapped Download. */
@Composable
internal fun ModelLinkSheet(
    text: String,
    state: ModelLinkUiState,
    changeText: (String) -> Unit,
    paste: () -> Unit,
    download: () -> Unit,
    useMobileData: () -> Unit,
    cancel: () -> Unit,
    openInDrive: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(mod = Modifier.testTag("model-link-entry")) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Label(stringResource(R.string.link_page_detail), muted = true, size = 14)
                val ink = colorResource(R.color.ink)
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
                    .background(colorResource(R.color.page)).padding(horizontal = 12.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart) {
                    BasicTextField(text, changeText, singleLine = true,
                        textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp),
                        cursorBrush = SolidColor(ink), modifier = Modifier.fillMaxWidth().testTag("model-link-field"),
                        decorationBox = { field ->
                            Box { if (text.isEmpty()) Label(stringResource(R.string.link_field_hint), muted = true); field() }
                        })
                }
                // One download at a time: while it runs or waits, the card below has its Cancel.
                if (state !is ModelLinkUiState.Downloading && state !is ModelLinkUiState.WaitingForWifi) {
                    Action(stringResource(R.string.link_paste), paste)
                    PrimaryButton(stringResource(R.string.link_download), download)
                }
            }
        }
        when (state) {
            ModelLinkUiState.Empty -> Unit
            ModelLinkUiState.Invalid -> MessageCard(stringResource(R.string.link_invalid_title), stringResource(R.string.link_invalid_detail))
            ModelLinkUiState.Busy -> MessageCard(stringResource(R.string.model_problem_busy_title),
                stringResource(R.string.model_problem_busy_detail))
            is ModelLinkUiState.WaitingForWifi -> {
                MessageCard(stringResource(R.string.link_mobile_title),
                    state.totalBytes?.let { stringResource(R.string.link_mobile_detail, it / 1_000_000f) } ?: stringResource(R.string.link_mobile_detail_unknown)) {
                    Action(stringResource(R.string.words_cancel), cancel)
                    Action(stringResource(R.string.model_use_mobile_data), useMobileData)
                }
            }
            is ModelLinkUiState.Downloading -> Card {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label(stringResource(R.string.link_downloading_title), weight = FontWeight.SemiBold)
                    ModelProgress(state.copiedBytes, state.totalBytes)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { Action(stringResource(R.string.words_cancel), cancel) }
                }
            }
            ModelLinkUiState.PrivateFile -> {
                Card(mod = Modifier.testTag("model-link-private")) {
                    Box(Modifier.padding(horizontal = 8.dp)) {
                        CenteredFileState(R.drawable.ic_link, stringResource(R.string.link_private_title),
                            stringResource(R.string.link_private_detail)) {
                            PrimaryButton(stringResource(R.string.link_open_drive), openInDrive)
                        }
                    }
                }
            }
            is ModelLinkUiState.Done -> MessageCard(stringResource(R.string.model_ready_title),
                stringResource(R.string.model_ready_detail, state.name))
            is ModelLinkUiState.Failed -> MessageCard(linkProblemTitle(state.problem), linkProblemDetail(state))
        }
    }
}

@Composable private fun MessageCard(title: String, message: String, actions: (@Composable () -> Unit)? = null) {
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Label(title, weight = FontWeight.SemiBold)
            Label(message, muted = true, size = 14)
            if (actions != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { actions() }
        }
    }
}

@Composable private fun linkProblemTitle(problem: ModelJobProblem) = stringResource(linkProblemTitleRes(problem))

internal fun linkProblemTitleRes(problem: ModelJobProblem) = when (problem) {
    ModelJobProblem.PrivateFile -> R.string.link_private_title
    ModelJobProblem.WrongArchitecture -> R.string.model_problem_wrong_title
    ModelJobProblem.Space -> R.string.model_problem_space_title
    ModelJobProblem.TooLarge -> R.string.link_too_large_title
    ModelJobProblem.OldProcessor -> R.string.model_problem_old_processor_title
    else -> R.string.link_problem_title
}

@Composable private fun linkProblemDetail(state: ModelLinkUiState.Failed) = when (state.problem) {
    // With no size known, "0 MB" would be wrong: say only that storage is short.
    ModelJobProblem.Space -> state.neededBytes?.let { stringResource(R.string.model_problem_space_detail, it / 1_000_000f) }
        ?: stringResource(R.string.setup_mox_failed_space)
    else -> stringResource(linkProblemDetailRes(state.problem))
}

internal fun linkProblemDetailRes(problem: ModelJobProblem) = when (problem) {
    ModelJobProblem.PrivateFile -> R.string.link_private_detail
    ModelJobProblem.WrongArchitecture -> R.string.model_problem_wrong_detail
    ModelJobProblem.TooLarge -> R.string.link_too_large_detail
    ModelJobProblem.OldProcessor -> R.string.custom_model_old_processor
    ModelJobProblem.Server -> R.string.link_not_model_detail
    else -> R.string.link_problem_detail
}
