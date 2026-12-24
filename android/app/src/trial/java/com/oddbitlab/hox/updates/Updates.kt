package com.oddbitlab.hox.updates

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.oddbitlab.hox.keyboard.StripNotice

/** Hox Test has no updater: it checks no feed, shows no update and installs nothing. */
internal object Updates {
    fun appOpened(context: Context) = Unit
    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit) = show(null)
    @Composable fun HomeCard(modifier: Modifier = Modifier, seeAll: () -> Unit = {}) = Unit
}
