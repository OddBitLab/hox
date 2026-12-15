package com.oddbitlab.hox.updates

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.oddbitlab.hox.keyboard.StripNotice
import com.oddbitlab.hox.update.UpdateCenter

/** The publisher-controlled updater, shared by every Android build. */
internal object Updates {
    /** Compatibility for the retired channel client still compiled in this flavor. */
    enum class Problem { Connection, Server }

    fun appOpened(context: Context) = UpdateCenter.appOpened(context)
    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit) = UpdatesShared.keyboardShown(context, secure, show)
    @Composable fun HomeCard(modifier: Modifier = Modifier) = UpdatesShared.HomeCard(modifier)
    @Composable fun SettingsCard(showUpdate: () -> Unit = {}) = UpdatesShared.SettingsCard(showUpdate)
}
