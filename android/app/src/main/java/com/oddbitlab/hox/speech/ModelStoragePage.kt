package com.oddbitlab.hox.speech

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Entry
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule

internal fun megabytes(bytes: Long) = ((bytes + 500_000L) / 1_000_000L).toInt()

@Composable
internal fun ModelStoragePage(models: List<StoredSpeechModel>, cleanup: List<StoredSpeechModel>,
                              delete: (StoredSpeechModel) -> Unit, deleteCleanup: () -> Unit,
                              dismissCleanup: () -> Unit) {
    var confirm by remember { mutableStateOf<StoredSpeechModel?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        val total = ModelStorage.totalBytes(models)
        Label(if (models.isEmpty()) stringResource(R.string.models_empty)
            else stringResource(R.string.models_total, megabytes(total)), muted = true, size = 14)
        ModelCleanupCard(cleanup, deleteCleanup, dismissCleanup)
        if (models.isNotEmpty()) Card {
            models.forEachIndexed { index, model ->
                if (index != 0) Rule()
                Entry(model.name, stringResource(if (model.active) R.string.models_active else R.string.models_inactive) +
                    ", " + stringResource(R.string.models_size, megabytes(model.sizeBytes)),
                    value = if (model.active) "" else stringResource(R.string.speech_model_delete),
                    action = if (model.active) null else ({ confirm = model }))
            }
        }
    }
    confirm?.let { model ->
        AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.speech_model_delete_title)) },
            text = { Text(stringResource(R.string.speech_model_delete_detail, model.name, megabytes(model.sizeBytes))) },
            confirmButton = {
                TextButton(onClick = { delete(model); confirm = null }) { Text(stringResource(R.string.speech_model_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.home_cancel)) }
            })
    }
}

/** The offer to remove older model files a newer model replaced, shown on Speech models. */
@Composable
internal fun ModelCleanupCard(cleanup: List<StoredSpeechModel>, deleteCleanup: () -> Unit, dismissCleanup: () -> Unit) {
    if (cleanup.isNotEmpty()) Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label(stringResource(R.string.models_cleanup_title), weight = FontWeight.SemiBold)
            Label(stringResource(R.string.models_cleanup_detail, megabytes(ModelStorage.totalBytes(cleanup))),
                size = 14, muted = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Action(stringResource(R.string.models_not_now), dismissCleanup)
                Action(stringResource(R.string.models_cleanup_action), deleteCleanup)
            }
        }
    }
}
