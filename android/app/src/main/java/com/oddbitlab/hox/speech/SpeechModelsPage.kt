package com.oddbitlab.hox.speech

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.HighlightLines
import com.oddbitlab.hox.Highlights
import com.oddbitlab.hox.HoxPrimaryButton
import com.oddbitlab.hox.HoxTextButton
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule
import com.oddbitlab.hox.Section
import com.oddbitlab.hox.Toggle
import com.oddbitlab.hox.files.ModelProgress
import com.oddbitlab.hox.inter
import com.oddbitlab.hox.modelAction
import com.oddbitlab.hox.modelStatus
import com.oddbitlab.hox.shortened
import com.oddbitlab.hox.update.ModelUpdateJob
import com.oddbitlab.hox.update.UpdateCenter
import java.util.Locale

internal fun modelTitle(name: String) = if (name.endsWith(".gguf", ignoreCase = true)) name.dropLast(5) else name
/** File names have no spaces, so let a long one wrap after "-" or "_" and never in the middle of a word. */
internal fun breakable(name: String) = name.replace(Regex("(?<=[-_])(?=[^-_])"), "\u200B")
internal fun readableVariant(variant: String) = variant.split('-', '_').filter { it.isNotBlank() && !it.equals("transcribe", ignoreCase = true) }.joinToString(" ") { part ->
    when (part.lowercase()) {
        "cohere" -> "Cohere"
        else -> part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }
}
internal fun validModelName(name: String) = name.trim().length in 1..60

internal fun modelJobProblemRes(problem: ModelJobProblem) = when (problem) {
    ModelJobProblem.ReadFailed -> R.string.custom_model_read_failed
    ModelJobProblem.NotGguf -> R.string.custom_model_bad_file
    ModelJobProblem.WrongArchitecture -> R.string.custom_model_wrong_architecture
    ModelJobProblem.Space -> R.string.custom_model_no_space
    ModelJobProblem.TooLarge -> R.string.link_too_large_title
    ModelJobProblem.OldProcessor -> R.string.custom_model_old_processor
    else -> R.string.link_problem_title
}

/** Settings › Dictation › Speech models. Production supplies the state so tests can draw every row and dialog. */
@Composable
internal fun SpeechModelsPage(
    importedModels: List<ImportedModel>,
    activeModel: ActiveSpeechModel,
    whisper: ModelStore.State,
    tinyBundled: Boolean,
    importJob: ModelImportJob.State,
    moxAction: () -> Unit,
    chooseModel: (SpeechModelKind, String?) -> Unit,
    whisperAction: () -> Unit,
    chooseFile: () -> Unit,
    openLink: () -> Unit,
    cancelImport: () -> Unit,
    renameModel: (String, String) -> Unit,
    deleteModel: (String) -> Unit,
    modelUpdate: UpdateCenter.ModelOffer? = null,
    modelUpdateJob: ModelUpdateJob.State = ModelUpdateJob.State.Idle,
    modelUpdateAction: () -> Unit = {},
    modelUpdateMobileData: () -> Unit = {},
    modelUpdateCancel: () -> Unit = {},
    modelUpdateKeep: () -> Unit = {},
    modelUpdateDiscard: () -> Unit = {},
    rollbackLabel: String? = null,
    rollbackAction: () -> Unit = {},
    appUpdateAction: () -> Unit = {},
    storageTotalMb: Int? = null,
    downloadedBuiltins: Map<SpeechModelKind, Int> = emptyMap(),
    deleteBuiltin: (SpeechModelKind) -> Unit = {},
    parakeetSupported: Boolean = true,
    header: @Composable () -> Unit = {},
    importMobileData: () -> Unit = {},
    importBusy: Boolean = false,
    /** The Mox switch, off keeping its file on the phone. */
    moxOn: Boolean = true,
    onMox: (Boolean) -> Unit = {},
) {
    var menuFor by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<ImportedModel?>(null) }
    var deleting by remember { mutableStateOf<ImportedModel?>(null) }
    var deletingBuiltin by remember { mutableStateOf<Pair<SpeechModelKind, String>?>(null) }

    val sortedImported = importedModels.sortedByDescending { Mox.isFamily(it) }
    val lastMox = sortedImported.indexOfLast { Mox.isFamily(it) }
    val moxSwitch: @Composable () -> Unit = {
        Rule()
        Toggle(stringResource(R.string.mox_switch), stringResource(R.string.mox_switch_detail), moxOn, change = onMox)
    }
    storageTotalMb?.let { Label(stringResource(R.string.models_total, it), muted = true, size = 14,
        mod = Modifier.padding(horizontal = 4.dp).testTag("speech-models-total")) }
    header()
    // TalkBack hears a Mox download end or stall, never its percentage. On the heading, which stays while the
    // download's row turns into the model's.
    val moxState = if (importJob is ModelImportJob.State.Done) {
        if (importJob.source == ModelImportJob.Source.Link && Mox.isMox(importJob.model)) stringResource(R.string.setup_mox_ready)
        else null
    } else when (val job = importJob.asMoxJob()) {
        is ModelImportJob.State.WaitingForWifi -> stringResource(R.string.setup_mox_waiting_wifi)
        is ModelImportJob.State.Failed -> stringResource(moxFailureRes(job.problem))
        else -> null
    }
    Section(stringResource(R.string.speech_models_yours), Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        if (moxState != null) stateDescription = moxState
    })
    Card(mod = Modifier.testTag("speech-models-yours")) {
        if (lastMox < 0) {
            // A Mox download started here or in setup: the row says how it goes and keeps its one action.
            val moxJob = if (parakeetSupported) importJob.asMoxJob() else null
            BuiltinRow("Mox",
                when (moxJob) {
                    is ModelImportJob.State.Copying -> stringResource(R.string.setup_mox_downloading, Mox.percent(moxJob.copiedBytes))
                    is ModelImportJob.State.WaitingForWifi -> stringResource(R.string.setup_mox_waiting_wifi)
                    is ModelImportJob.State.Failed -> stringResource(moxFailureRes(moxJob.problem))
                    else -> if (parakeetSupported) stringResource(R.string.speech_model_mox_detail, Mox.megabytes)
                        else stringResource(R.string.custom_model_old_processor)
                },
                false,
                when (moxJob) {
                    is ModelImportJob.State.Copying -> stringResource(R.string.words_cancel)
                    is ModelImportJob.State.WaitingForWifi -> stringResource(R.string.model_use_mobile_data)
                    is ModelImportJob.State.Failed -> stringResource(R.string.model_try_again)
                    else -> if (parakeetSupported) stringResource(R.string.setup_mox_download) else null
                },
                when (moxJob) {
                    // Only the word Cancel stops the download, never a tap elsewhere on the row.
                    is ModelImportJob.State.Copying -> null
                    is ModelImportJob.State.WaitingForWifi -> importMobileData
                    is ModelImportJob.State.Failed -> moxAction
                    else -> if (parakeetSupported) moxAction else null
                },
                actionClick = if (moxJob is ModelImportJob.State.Copying) cancelImport else null)
            // Switched off with no file: the switch is still here, where the keyboard's note sends people.
            if (!moxOn) moxSwitch()
            if (sortedImported.isNotEmpty()) Rule()
        }
        sortedImported.forEachIndexed { index, model ->
            if (index != 0) Rule()
            ImportedModelRow(model, activeModel.kind == SpeechModelKind.Custom && activeModel.customId == model.id && parakeetSupported,
                unsupported = !parakeetSupported,
                menuOpen = menuFor == model.id,
                openMenu = { menuFor = model.id }, closeMenu = { menuFor = null },
                choose = if (parakeetSupported) ({ chooseModel(SpeechModelKind.Custom, model.id) }) else null,
                rename = { menuFor = null; renaming = model },
                delete = { menuFor = null; deleting = model })
            if (index == lastMox) moxSwitch()
        }
    }

    if (modelUpdate != null || modelUpdateJob !is ModelUpdateJob.State.Idle || rollbackLabel != null) {
        Section(stringResource(R.string.model_update_section))
        Card(mod = Modifier.testTag("speech-models-update")) {
            val needsApp = modelUpdate?.needsAppUpdate == true
            val block = modelUpdateJob !is ModelUpdateJob.State.Idle || (modelUpdate != null && !needsApp)
            if (modelUpdate != null && needsApp) ActionRow(
                stringResource(R.string.model_update_needs_app, Mox.DISPLAY_NAME + " " + modelUpdate.model.version),
                stringResource(R.string.publisher_update_ready), appUpdateAction)
            if (needsApp && block) Rule()
            if (block) ModelUpdateBlock(modelUpdate?.takeUnless { needsApp }, modelUpdateJob, modelUpdateAction, modelUpdateMobileData,
                modelUpdateCancel, modelUpdateKeep, modelUpdateDiscard)
            if (rollbackLabel != null) {
                if (modelUpdate != null || block) Rule()
                ActionRow(stringResource(R.string.model_update_go_back, rollbackLabel),
                    stringResource(R.string.model_update_rollback_detail), rollbackAction)
            }
        }
    }

    Section(stringResource(R.string.speech_models_builtin))
    Card(mod = Modifier.testTag("speech-models-builtin")) {
        // Faster English dictation is fixed off, so Parakeet cannot be chosen; Whisper small and tiny stay.
        val whisperSmallName = stringResource(R.string.speech_model_whisper_small)
        // In use only once its file is here: before that the row offers the download, never a tick.
        val smallInUse = activeModel.kind == SpeechModelKind.WhisperSmall && whisper == ModelStore.State.Ready
        BuiltinRow(whisperSmallName,
            if (whisper == ModelStore.State.Available) stringResource(R.string.model_small_detail, ModelStore.small.megabytes)
            else modelStatus(whisper),
            smallInUse,
            if (!smallInUse) modelAction(whisper)?.let { stringResource(it) } else null,
            // Until its file is here, the model in use stays in use: a tap only starts the download.
            if (whisper is ModelStore.State.Loading) null
            else ({ if (whisper == ModelStore.State.Ready) chooseModel(SpeechModelKind.WhisperSmall, null) else whisperAction() }),
            if (activeModel.kind != SpeechModelKind.WhisperSmall && SpeechModelKind.WhisperSmall in downloadedBuiltins &&
                whisper == ModelStore.State.Ready) ({ deletingBuiltin = SpeechModelKind.WhisperSmall to whisperSmallName }) else null,
            whisperSmallName)
        if (tinyBundled) {
            Rule()
            // The bundled tiny model is the fallback Whisper small replaces, never a choice of its own: a row that
            // looked tappable but wrote nothing (or deselected a custom model) was a trap, so it stays static text.
            BuiltinRow(stringResource(R.string.speech_model_whisper_tiny), stringResource(R.string.speech_model_tiny_note),
                activeModel.kind == SpeechModelKind.WhisperTiny, null, null)
        }
        // An older Hox's English model: no use any more, shown only while its file takes space, to delete it.
        downloadedBuiltins[SpeechModelKind.Parakeet]?.takeIf { activeModel.kind != SpeechModelKind.Parakeet }?.let { size ->
            val name = stringResource(R.string.speech_model_parakeet)
            val ask = { deletingBuiltin = SpeechModelKind.Parakeet to name }
            Rule()
            BuiltinRow(name, stringResource(R.string.models_size, size), false, null, ask, ask)
        }
    }

    Section(stringResource(R.string.speech_models_add))
    Card(mod = Modifier.testTag("speech-models-actions")) {
        if (!parakeetSupported) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Label(stringResource(R.string.speech_models_add_old_processor), size = 14, muted = true)
            }
        } else {
            ActionRow(stringResource(R.string.custom_model_import), stringResource(R.string.custom_model_import_detail), chooseFile)
            Rule()
            ActionRow(stringResource(R.string.link_page_title), stringResource(R.string.link_page_detail), openLink)
            if (importBusy) {
                Rule()
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Label(stringResource(R.string.model_problem_busy_title), weight = FontWeight.Medium)
                    Label(stringResource(R.string.model_problem_busy_detail), size = 14, muted = true)
                }
            }
            when (val job = importJob) {
                is ModelImportJob.State.Copying -> if (job.source == ModelImportJob.Source.File) {
                    Rule()
                    ActionRow(stringResource(R.string.custom_model_importing),
                        job.totalBytes?.let { stringResource(R.string.model_progress_known, job.copiedBytes / 1_000_000f, it / 1_000_000f) }
                            ?: stringResource(R.string.model_progress_unknown, job.copiedBytes / 1_000_000f),
                        cancelImport, action = stringResource(R.string.words_cancel))
                }
                is ModelImportJob.State.Failed -> if (job.source == ModelImportJob.Source.File) {
                    Rule()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Label(stringResource(modelJobProblemRes(job.problem)), size = 14, muted = true)
                    }
                }
                else -> Unit
            }
        }
    }

    renaming?.let { model -> RenameModelDialog(model, dismiss = { renaming = null }, save = { name ->
        renameModel(model.id, name); renaming = null
    }) }
    deletingBuiltin?.let { (kind, title) ->
        ModelDialog(stringResource(R.string.speech_model_delete_title), { deletingBuiltin = null }) {
            Label(stringResource(R.string.speech_model_delete_detail, title, downloadedBuiltins[kind] ?: 0), muted = true, size = 14)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Action(stringResource(R.string.words_cancel)) { deletingBuiltin = null }
                Action(stringResource(R.string.speech_model_delete)) { deleteBuiltin(kind); deletingBuiltin = null }
            }
        }
    }
    deleting?.let { model -> DeleteModelDialog(model,
        active = activeModel.kind == SpeechModelKind.Custom && activeModel.customId == model.id,
        dismiss = { deleting = null }, confirm = { deleteModel(model.id); deleting = null }) }
}

/** A new Mox, offered the way the app's own update is on Home: what it is, one button, and in the button's place
 * the download's progress. */
@Composable
private fun ModelUpdateBlock(offer: UpdateCenter.ModelOffer?, job: ModelUpdateJob.State, download: () -> Unit,
                             mobileData: () -> Unit, cancel: () -> Unit, keep: () -> Unit, discard: () -> Unit) {
    // A quiet text button at the end brings its own room.
    val quietEnd = job is ModelUpdateJob.State.Downloading || job is ModelUpdateJob.State.ValidationFailed
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (quietEnd) 4.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val line = when (job) {
            ModelUpdateJob.State.WaitingForWifi -> stringResource(R.string.home_model_waiting_wifi)
            ModelUpdateJob.State.Validating -> stringResource(R.string.model_update_validating)
            is ModelUpdateJob.State.Done -> stringResource(R.string.model_update_ready)
            is ModelUpdateJob.State.ValidationFailed -> stringResource(R.string.model_update_validation_failed)
            ModelUpdateJob.State.Failed -> stringResource(R.string.model_update_failed)
            else -> offer?.let { stringResource(R.string.model_update_size,
                stringResource(R.string.models_size, ((it.variant.size + 500_000) / 1_000_000).toInt())) }
        }
        if (offer != null || line != null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (offer != null) Label(stringResource(R.string.model_update_available, offer.model.version), weight = FontWeight.SemiBold)
            if (line != null) Label(line, size = 14, muted = true, mod = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (offer != null) {
            val french = Locale.getDefault().language.startsWith("fr")
            val better = (if (french) offer.model.betterFr else offer.model.betterEn).filter { it.isNotBlank() }
            if (better.isNotEmpty()) HighlightLines(Highlights(better.take(2).map(::shortened), emptyList()))
        }
        when (job) {
            ModelUpdateJob.State.Idle -> HoxPrimaryButton(stringResource(R.string.model_update_download), download)
            ModelUpdateJob.State.WaitingForWifi -> HoxPrimaryButton(stringResource(R.string.model_use_mobile_data), mobileData)
            is ModelUpdateJob.State.Downloading -> Column {
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
                    ModelProgress(job.done, job.total)
                }
                HoxTextButton(stringResource(R.string.words_cancel), cancel, Modifier.fillMaxWidth())
            }
            ModelUpdateJob.State.Failed -> HoxPrimaryButton(stringResource(R.string.model_update_try_again), download)
            is ModelUpdateJob.State.ValidationFailed -> Row {
                HoxTextButton(stringResource(R.string.model_update_keep_file), keep, Modifier.weight(1f), accent = true)
                HoxTextButton(stringResource(R.string.model_update_delete_file), discard, Modifier.weight(1f), accent = true)
            }
            else -> Unit
        }
    }
}

@Composable
private fun ImportedModelRow(model: ImportedModel, active: Boolean, unsupported: Boolean = false,
                             menuOpen: Boolean, openMenu: () -> Unit,
                             closeMenu: () -> Unit, choose: (() -> Unit)?, rename: () -> Unit, delete: () -> Unit) {
    val title = modelTitle(model.shownName)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().then(if (choose != null) Modifier.clickable(role = Role.Button, onClick = choose) else Modifier)
            .heightIn(min = 64.dp)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Label(breakable(title), weight = FontWeight.Medium)
                val detail = stringResource(R.string.speech_model_custom_detail,
                    (model.size + 500_000) / 1_000_000, readableVariant(model.variant))
                Label(if (unsupported) stringResource(R.string.custom_model_old_processor)
                    else if (Mox.isMox(model)) stringResource(R.string.speech_model_recommended) + ", " +
                        stringResource(R.string.models_size, ((model.size + 500_000) / 1_000_000).toInt()) else detail,
                    size = 13, muted = true)
            }
            if (active) Image(painterResource(R.drawable.ic_check), stringResource(R.string.speech_model_active),
                Modifier.size(22.dp), colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
            ModelMenu(title, "speech-model-menu-" + model.id, "speech-model-open-menu", menuOpen, openMenu, closeMenu,
                listOf(stringResource(R.string.speech_model_rename) to rename,
                    stringResource(R.string.speech_model_delete) to delete))
        }
    }
}

/** A model row's three dots and the menu they open. */
@Composable
internal fun ModelMenu(title: String, tag: String, menuTag: String, open: Boolean, onOpen: () -> Unit, close: () -> Unit,
                       items: List<Pair<String, () -> Unit>>) {
    val more = stringResource(R.string.speech_model_more, title)
    // The menu floats over the list, anchored to the dots, so the card keeps its size.
    Box {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = more }.testTag(tag),
            contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_more), null, Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
        }
        DropdownMenu(open, close, Modifier.testTag(menuTag),
            shape = RoundedCornerShape(14.dp), containerColor = colorResource(R.color.menu),
            tonalElevation = 0.dp, shadowElevation = 8.dp) {
            items.forEach { (text, click) -> MenuItem(text, click) }
        }
    }
}

@Composable
private fun MenuItem(text: String, click: () -> Unit) {
    DropdownMenuItem(text = { Label(text, weight = FontWeight.Medium) }, onClick = click,
        contentPadding = PaddingValues(horizontal = 18.dp))
}

@Composable
private fun BuiltinRow(title: String, note: String, active: Boolean, actionText: String?, choose: (() -> Unit)?,
                       delete: (() -> Unit)? = null, deleteName: String = title, actionClick: (() -> Unit)? = null) {
    val deleteLabel = stringResource(R.string.speech_model_delete_named, deleteName)
    Row(Modifier.fillMaxWidth().then(if (choose != null) Modifier.clickable(role = Role.Button, onClick = choose) else Modifier)
        .heightIn(min = 62.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Label(title, weight = FontWeight.Medium)
            Label(note, size = 13, muted = true)
        }
        if (active) Image(painterResource(R.drawable.ic_check), stringResource(R.string.speech_model_active), Modifier.size(22.dp),
            colorFilter = ColorFilter.tint(colorResource(R.color.ink)))
        else if (actionText != null) Label(actionText, muted = true, size = 14,
            mod = if (actionClick != null) Modifier.clickable(role = Role.Button, onClick = actionClick) else Modifier)
        else if (delete != null) Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = delete)
            .semantics { contentDescription = deleteLabel }.testTag("speech-model-delete-builtin")
            .padding(horizontal = 8.dp, vertical = 8.dp)) {
            Label(stringResource(R.string.speech_model_delete), muted = true, size = 14)
        }
    }
}


@Composable
private fun ActionRow(title: String, note: String, click: (() -> Unit)?, action: String? = null) {
    Row(Modifier.fillMaxWidth().then(if (click != null) Modifier.clickable(role = Role.Button, onClick = click) else Modifier)
        .heightIn(min = 56.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Label(title, weight = FontWeight.Medium)
            Label(note, size = 13, muted = true)
        }
        Label(action ?: "›", muted = true, size = if (action == null) 22 else 15)
    }
}

@Composable
private fun ModelDialog(title: String, dismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        ModelDialogCard(title, content)
    }
}

@Composable
internal fun ModelDialogCard(title: String, content: @Composable () -> Unit) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(colorResource(R.color.sheet)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Label(title, size = 20, weight = FontWeight.SemiBold)
            content()
        }
}

@Composable
private fun RenameModelDialog(model: ImportedModel, dismiss: () -> Unit, save: (String) -> Unit) {
    var text by remember(model.id) { mutableStateOf(modelTitle(model.shownName).take(60)) }
    ModelDialog(stringResource(R.string.speech_model_rename_title), dismiss) {
        RenameModelDialogContent(text, { if (it.length <= 60) text = it }, dismiss) { save(text.trim()) }
    }
}

@Composable
internal fun RenameModelDialogContent(text: String, change: (String) -> Unit, cancel: () -> Unit, save: () -> Unit) {
    val valid = validModelName(text)
    val ink = colorResource(R.color.ink)
    Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(10.dp))
        .background(colorResource(R.color.page)).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
        BasicTextField(text, change, singleLine = true,
            textStyle = TextStyle(color = ink, fontFamily = inter, fontSize = 16.sp), cursorBrush = SolidColor(ink),
            modifier = Modifier.fillMaxWidth().testTag("speech-model-rename-field"))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Action(stringResource(R.string.words_cancel), cancel)
        Box(Modifier.testTag("speech-model-rename-save")) {
            if (valid) Action(stringResource(R.string.speech_model_save), save)
            else Label(stringResource(R.string.speech_model_save), muted = true, size = 15,
                mod = Modifier.padding(horizontal = 12.dp, vertical = 14.dp))
        }
    }
}

@Composable
private fun DeleteModelDialog(model: ImportedModel, active: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    val title = modelTitle(model.shownName)
    ModelDialog(stringResource(R.string.speech_model_delete_title), dismiss) {
        Label(stringResource(R.string.speech_model_delete_detail, title, (model.size + 500_000) / 1_000_000),
            muted = true, size = 14)
        if (active) Label(stringResource(R.string.speech_model_delete_active), muted = true, size = 14)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Action(stringResource(R.string.words_cancel), dismiss)
            Action(stringResource(R.string.speech_model_delete), confirm)
        }
    }
}
