package com.oddbitlab.hox

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.oddbitlab.hox.speech.ModelDialogCard
import com.oddbitlab.hox.speech.ModelImportJob
import com.oddbitlab.hox.speech.ModelMenu
import com.oddbitlab.hox.speech.ModelStore
import com.oddbitlab.hox.speech.Mox
import com.oddbitlab.hox.speech.TypeModel
import com.oddbitlab.hox.speech.megabytes
import com.oddbitlab.hox.update.ModelUpdateJob

/** Type's state, followed: its files, and the other transfers it may wait behind. */
@Composable
internal fun rememberTypeState(): TypeModel.State {
    TypeModel.stores.forEach { it.state.collectAsState().value }
    TypeModel.changes.collectAsState().value
    ModelImportJob.state.collectAsState().value
    ModelUpdateJob.state.collectAsState().value
    return TypeModel.state(LocalContext.current)
}

/** Starts Mox's download ahead of Type's: a Type download that runs gives way, and waits its turn behind it. */
internal fun downloadMoxFirst(context: Context) {
    val typeRunning = TypeModel.downloading
    if (typeRunning) TypeModel.giveWay()
    Mox.download(context)
    if (typeRunning) TypeModel.pump(context)
}

/** Why Type's download stopped. */
internal fun typeFailureRes(problem: ModelStore.Problem) = when (problem) {
    ModelStore.Problem.Space -> R.string.setup_mox_failed_space
    ModelStore.Problem.Connection -> R.string.setup_mox_failed_connection
    ModelStore.Problem.Server -> R.string.setup_mox_failed_server
}

/** What a screen reader hears when the download ends or stalls: these states only, never the percentage. */
@Composable
internal fun typeSpoken(state: TypeModel.State): String? = when (state) {
    TypeModel.State.Ready -> stringResource(R.string.type_ready)
    TypeModel.State.Queued -> stringResource(R.string.type_queued)
    TypeModel.State.WaitingForWifi -> stringResource(R.string.setup_mox_waiting_wifi)
    is TypeModel.State.Failed -> stringResource(typeFailureRes(state.problem))
    else -> null
}

/** How a download asked for is going, under a row's own line: nothing while there is none, or once it is here. */
@Composable
internal fun TypeProgress(state: TypeModel.State,
                          /** False where the screen says about Wi-Fi already. */
                          aboutWifi: Boolean = true) {
    when (state) {
        is TypeModel.State.Missing -> if (state.percent > 0) Progress(state.percent,
            stringResource(R.string.setup_mox_interrupted, state.percent), under = true)
        is TypeModel.State.Downloading -> Progress(state.percent, stringResource(R.string.setup_mox_downloading, state.percent))
        TypeModel.State.Queued -> MoxNote(stringResource(R.string.type_queued))
        TypeModel.State.WaitingForWifi -> MoxNote(stringResource(R.string.setup_mox_waiting_wifi) +
            if (aboutWifi) "\n" + stringResource(R.string.setup_mox_wifi) else "")
        is TypeModel.State.Failed -> MoxNote(stringResource(typeFailureRes(state.problem)))
        TypeModel.State.Ready -> Unit
    }
}

@Composable
private fun Progress(percent: Int, status: String, under: Boolean = false) =
    SetupProgress(percent, status, TypeModel.sizeBytes * percent / 100, TypeModel.megabytes, under)

/** Type in the app's settings, laid out as Mox on the speech models page. Not here: its size and the word that
 * downloads it, so nothing that big starts without the size on screen. While it downloads, how far it is and Cancel.
 * Once here, its row with Download again and Delete (which asks first) behind the three dots, and its switch under it.
 * A Download again that runs ([again]) says how far it is in the row, with Cancel. Here and on but [failed] to
 * start, it says so, with Try again. */
@Composable
internal fun TypeRow(
    state: TypeModel.State,
    on: Boolean,
    onSwitch: (Boolean) -> Unit,
    download: () -> Unit,
    cancel: () -> Unit,
    mobileData: () -> Unit,
    delete: () -> Unit,
    failed: Boolean,
    retry: () -> Unit,
    again: TypeModel.State? = null,
    downloadAgain: () -> Unit = {},
) {
    val name = stringResource(R.string.late_correction)
    val detail = stringResource(R.string.late_correction_detail) + "\n" + stringResource(R.string.models_size, TypeModel.megabytes)
    val stopped = failed && on && state == TypeModel.State.Ready
    val spoken = if (stopped) stringResource(R.string.type_failed) else typeSpoken(again ?: state)
    val heard = Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        if (spoken != null) stateDescription = spoken
    }
    val switch: @Composable () -> Unit = {
        Rule()
        Toggle(stringResource(R.string.type_switch), stringResource(R.string.type_switch_detail), on, change = onSwitch)
    }
    if (state == TypeModel.State.Ready) {
        Column(Modifier.fillMaxWidth().then(heard).testTag("type-row")) {
            var menu by remember { mutableStateOf(false) }
            var asking by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Label(name, weight = FontWeight.Medium)
                    Label(detail, size = 13, muted = true)
                    if (stopped) MoxNote(stringResource(R.string.type_failed))
                    if (again != null) TypeProgress(again)
                }
                val items = mutableListOf<Pair<String, () -> Unit>>()
                if (again == null) items += stringResource(R.string.model_download_again) to { menu = false; downloadAgain() }
                items += stringResource(R.string.speech_model_delete) to { menu = false; asking = true }
                ModelMenu(name, "type-menu", "type-open-menu", menu, { menu = true }, { menu = false }, items)
            }
            val words: List<Pair<Int, () -> Unit>> = when (again) {
                null, TypeModel.State.Ready -> if (stopped) listOf(R.string.model_try_again to retry) else emptyList()
                is TypeModel.State.Failed -> listOf(R.string.model_try_again to downloadAgain, R.string.words_cancel to cancel)
                TypeModel.State.WaitingForWifi ->
                    listOf(R.string.model_use_mobile_data to mobileData, R.string.words_cancel to cancel)
                else -> listOf(R.string.words_cancel to cancel)
            }
            if (words.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                words.forEach { (label, act) -> Action(stringResource(label), act) }
            }
            switch()
            if (asking) Dialog(onDismissRequest = { asking = false }) {
                DeleteTypeCard(dismiss = { asking = false }, confirm = { asking = false; delete() })
            }
        }
        return
    }
    val actions: List<Pair<Int, () -> Unit>> = when (state) {
        is TypeModel.State.Missing -> listOf(R.string.model_download to download)
        is TypeModel.State.Failed -> listOf(R.string.model_try_again to download)
        TypeModel.State.WaitingForWifi -> listOf(R.string.model_use_mobile_data to mobileData, R.string.words_cancel to cancel)
        else -> listOf(R.string.words_cancel to cancel)
    }
    // One short word stands beside the text; two, or any at the largest text sizes, go under it.
    val below = actions.size > 1 || LocalDensity.current.fontScale >= 1.5f
    Row(Modifier.fillMaxWidth().then(heard).heightIn(min = 62.dp)
        .padding(start = 16.dp, end = if (below) 16.dp else 4.dp, top = 10.dp, bottom = if (below) 0.dp else 10.dp)
        .testTag("type-row"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(name, weight = FontWeight.Medium)
            Label(detail, size = 13, muted = true)
            TypeProgress(state)
        }
        if (!below) actions.forEach { (label, act) -> Action(stringResource(label), act) }
    }
    if (below) Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        actions.forEach { (label, act) -> Action(stringResource(label), act) }
    }
    // Switched off with no file: the switch is still here, as Mox's is.
    if (!on) switch()
}

/** The question before Type's files go. */
@Composable
internal fun DeleteTypeCard(dismiss: () -> Unit, confirm: () -> Unit) {
    ModelDialogCard(stringResource(R.string.speech_model_delete_title)) {
        Label(stringResource(R.string.speech_model_delete_detail, stringResource(R.string.late_correction),
            megabytes(TypeModel.sizeBytes)), muted = true, size = 14)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Action(stringResource(R.string.words_cancel), dismiss)
            Action(stringResource(R.string.speech_model_delete), confirm)
        }
    }
}
