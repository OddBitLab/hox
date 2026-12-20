package com.oddbitlab.hox.speech

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R

internal fun megabytes(bytes: Long) = ((bytes + 500_000L) / 1_000_000L).toInt()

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
