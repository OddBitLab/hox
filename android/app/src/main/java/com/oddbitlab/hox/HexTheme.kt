package com.oddbitlab.hox

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import com.oddbitlab.hox.speech.ModelStore

@Composable
internal fun HexTheme(content: @Composable () -> Unit) {
    val ink = colorResource(R.color.ink)
    val page = colorResource(R.color.page)
    val rule = colorResource(R.color.rule)
    val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        typography = hexTypography,
        colorScheme = scheme.copy(
            primary = ink,
            onPrimary = page,
            primaryContainer = colorResource(R.color.sheet),
            onPrimaryContainer = ink,
            surface = page,
            background = page,
            onSurface = ink,
            onBackground = ink,
            onSurfaceVariant = colorResource(R.color.quiet),
            surfaceVariant = colorResource(R.color.sheet),
            outline = rule,
            outlineVariant = rule,
        ),
        content = content,
    )
}

@Composable internal fun modelStatus(state: ModelStore.State) = when (state) {
    ModelStore.State.Ready -> stringResource(R.string.model_ready)
    ModelStore.State.Available -> stringResource(R.string.model_available)
    is ModelStore.State.Retry -> stringResource(when (state.problem) {
        ModelStore.Problem.Connection -> R.string.model_no_connection
        ModelStore.Problem.Space -> R.string.model_no_space
        ModelStore.Problem.Server -> R.string.model_stopped
    })
    is ModelStore.State.Loading -> stringResource(R.string.model_loading, state.percent)
    ModelStore.State.WaitingForWifi -> stringResource(R.string.model_waiting_wifi)
}

internal fun modelAction(state: ModelStore.State) = when (state) {
    ModelStore.State.Available -> R.string.model_download
    is ModelStore.State.Retry -> R.string.model_try_again
    ModelStore.State.WaitingForWifi -> R.string.model_use_mobile_data
    else -> null
}
