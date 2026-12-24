package com.oddbitlab.hox.files

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.HexTheme
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule
import com.oddbitlab.hox.speech.ImportedModel

/** The shared opened-file page shape: a quiet header, scrolling content, and one full-width primary action fixed
 * above Android's navigation bar. The scroll field continues underneath the footer rather than moving it away. */
@Composable
internal fun OpenedFileScaffold(
    icon: Int,
    title: String,
    explanation: String?,
    primaryText: String?,
    onPrimary: () -> Unit,
    secondaryText: String? = null,
    onSecondary: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize().background(colorResource(R.color.page)).safeDrawingPadding()) {
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 520.dp).fillMaxWidth().fillMaxHeight()
            .padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(12.dp))
            FileHeader(icon, title, explanation)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 18.dp, bottom = 132.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
            }
        }
        if (primaryText != null || secondaryText != null) {
            Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 520.dp).fillMaxWidth()
                .background(colorResource(R.color.page)).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (primaryText != null) PrimaryButton(primaryText, onPrimary)
                if (secondaryText != null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Action(secondaryText, onSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileHeader(icon: Int, title: String, explanation: String?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(colorResource(R.color.sheet)),
            contentAlignment = Alignment.Center) {
            Image(painterResource(icon), null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
        }
        Column(Modifier.weight(1f)) {
            Label(title, size = 26, weight = FontWeight.SemiBold, mod = Modifier.semantics { heading() })
            if (explanation != null) Label(explanation, size = 14, muted = true)
        }
    }
}

@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp))
        .background(colorResource(R.color.ink)).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 20.dp).testTag("opened-file-primary"), contentAlignment = Alignment.Center) {
        Label(text, inverted = true, weight = FontWeight.SemiBold, align = TextAlign.Center)
    }
}

/** A centered loading, completion or problem shape: icon, short title and one helpful sentence. */
@Composable
internal fun CenteredFileState(icon: Int, title: String?, message: String, below: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().heightIn(min = 280.dp).padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(colorResource(R.color.sheet)),
            contentAlignment = Alignment.Center) {
            Image(painterResource(icon), null, Modifier.size(30.dp), colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
        }
        Spacer(Modifier.height(16.dp))
        if (title != null) {
            Label(title, size = 20, weight = FontWeight.SemiBold,
                mod = Modifier.fillMaxWidth().semantics { heading() }, align = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
        }
        Label(message, size = 14, muted = true, mod = Modifier.fillMaxWidth(), align = TextAlign.Center)
        if (below != null) {
            Spacer(Modifier.height(18.dp))
            below()
        }
    }
}

/** The model half of the exported file page. All installation is deferred to the primary callback. */
@Composable
internal fun ModelOpenSheet(
    state: ModelPageState,
    addAndUse: () -> Unit,
    useExisting: (ImportedModel) -> Unit,
    cancelCopy: () -> Unit,
    tryAgain: () -> Unit,
    close: () -> Unit,
    openSettings: () -> Unit,
) {
    var icon = R.drawable.ic_model
    var title = stringResource(R.string.model_review_title)
    var explanation = stringResource(R.string.model_review_detail)
    var primary: String? = null
    var primaryAction: () -> Unit = {}
    var secondary: String? = null
    var secondaryAction: () -> Unit = {}
    var centerTitle: String? = null
    when (state) {
        ModelPageState.Checking -> {
            icon = R.drawable.ic_file
            explanation = stringResource(R.string.open_checking_detail)
            centerTitle = stringResource(R.string.open_checking_title)
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = close
        }
        is ModelPageState.Review -> {
            primary = stringResource(R.string.model_add_use)
            primaryAction = addAndUse
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = close
        }
        is ModelPageState.Already -> {
            explanation = stringResource(R.string.model_already_detail)
            primary = stringResource(R.string.model_use_it)
            primaryAction = { useExisting(state.model) }
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = close
        }
        is ModelPageState.Copying -> {
            icon = R.drawable.ic_download
            explanation = state.name ?: stringResource(R.string.model_copying_detail)
            centerTitle = stringResource(R.string.model_copying_title)
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = cancelCopy
        }
        is ModelPageState.Done -> {
            explanation = stringResource(R.string.model_ready_detail, state.model.shownName)
            centerTitle = stringResource(R.string.model_ready_title)
            primary = stringResource(R.string.words_done)
            primaryAction = close
            secondary = stringResource(R.string.model_open_settings)
            secondaryAction = openSettings
        }
        is ModelPageState.Problem -> {
            icon = R.drawable.ic_warning
            explanation = problemDetail(state).let { stringResource(it.first, *it.second) }
            centerTitle = problemTitle(state.why).let { stringResource(it) }
            if (state.why == ModelPageProblem.ReadFailed) {
                primary = stringResource(R.string.model_try_again)
                primaryAction = tryAgain
                secondary = stringResource(R.string.words_cancel)
                secondaryAction = close
            } else {
                primary = stringResource(R.string.words_done)
                primaryAction = close
            }
        }
    }
    // The middle of these pages says it already.
    val header = explanation.takeUnless { state is ModelPageState.Checking || state is ModelPageState.Already ||
        state is ModelPageState.Done || state is ModelPageState.Problem }
    OpenedFileScaffold(icon, title, header, primary, primaryAction, secondary, secondaryAction) {
        when (state) {
            ModelPageState.Checking -> CenteredFileState(R.drawable.ic_file, centerTitle ?: title, explanation)
            is ModelPageState.Review -> ModelReviewCard(state.details.name, state.details.size, state.variant, already = false)
            is ModelPageState.Already -> {
                ModelReviewCard(state.details.name, state.details.size, state.variant, already = true)
                CenteredFileState(R.drawable.ic_check, stringResource(R.string.model_already_title),
                    stringResource(R.string.model_already_note, state.model.shownName))
            }
            is ModelPageState.Copying -> CenteredFileState(R.drawable.ic_download,
                centerTitle ?: title, stringResource(R.string.model_copying_keep_open)) {
                    ModelProgress(state.copiedBytes, state.totalBytes)
                }
            is ModelPageState.Done -> CenteredFileState(R.drawable.ic_check, centerTitle ?: title, explanation)
            is ModelPageState.Problem -> CenteredFileState(R.drawable.ic_warning, centerTitle ?: title, explanation)
        }
    }
}

@Composable
private fun ModelReviewCard(name: String?, size: Long?, variant: String, already: Boolean) {
    Card(mod = Modifier.testTag("model-review-card")) {
        MetaRow(stringResource(R.string.model_file_name), name ?: stringResource(R.string.model_file_unknown))
        Rule()
        MetaRow(stringResource(R.string.model_file_size), size?.let { stringResource(R.string.model_size_mb, it / 1_000_000f) }
            ?: stringResource(R.string.model_size_unknown))
        Rule()
        MetaRow(stringResource(R.string.model_file_variant), variant)
        Rule()
        MetaRow(stringResource(R.string.model_file_effect), stringResource(
            if (already) R.string.model_effect_already else R.string.model_effect_new))
    }
}

@Composable
private fun MetaRow(title: String, value: String) {
    if (LocalConfiguration.current.fontScale > 1.25f) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Label(title, muted = true, size = 14)
            Label(value, size = 15, weight = FontWeight.Medium)
        }
    } else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(title, muted = true, size = 14, mod = Modifier.weight(0.38f))
        Label(value, size = 15, weight = FontWeight.Medium, mod = Modifier.weight(0.62f))
    }
}

@Composable
internal fun ModelProgress(copied: Long, total: Long?) {
    val text = if (total != null) stringResource(R.string.model_progress_known, copied / 1_000_000f, total / 1_000_000f)
    else stringResource(R.string.model_progress_unknown, copied / 1_000_000f)
    Column(Modifier.fillMaxWidth().testTag("model-progress"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp)).background(colorResource(R.color.modifier))) {
            val fraction = if (total != null && total > 0) (copied.toFloat() / total).coerceIn(0f, 1f) else 0.08f
            Box(Modifier.fillMaxWidth(fraction).height(8.dp).clip(RoundedCornerShape(8.dp)).background(colorResource(R.color.ink)))
        }
        Label(text, muted = true, size = 14, mod = Modifier.fillMaxWidth().semantics { stateDescription = text },
            align = TextAlign.Center)
    }
}

private fun problemTitle(problem: ModelPageProblem) = when (problem) {
    ModelPageProblem.NotReadable -> R.string.model_problem_not_model_title
    ModelPageProblem.WrongArchitecture -> R.string.model_problem_wrong_title
    ModelPageProblem.Space -> R.string.model_problem_space_title
    ModelPageProblem.ReadFailed -> R.string.model_problem_read_title
    ModelPageProblem.Busy -> R.string.model_problem_busy_title
    ModelPageProblem.OldProcessor -> R.string.model_problem_old_processor_title
}

@Composable
private fun problemDetail(state: ModelPageState.Problem): Pair<Int, Array<Any>> = when (state.why) {
    ModelPageProblem.NotReadable -> R.string.model_problem_not_model_detail to emptyArray()
    ModelPageProblem.WrongArchitecture -> R.string.model_problem_wrong_detail to emptyArray()
    ModelPageProblem.Space -> state.neededBytes
        ?.let { R.string.model_problem_space_detail to arrayOf<Any>(it / 1_000_000f) }
        ?: (R.string.setup_mox_failed_space to emptyArray())
    ModelPageProblem.ReadFailed -> R.string.model_problem_read_detail to emptyArray()
    ModelPageProblem.Busy -> R.string.model_problem_busy_detail to emptyArray()
    ModelPageProblem.OldProcessor -> R.string.custom_model_old_processor to emptyArray()
}
