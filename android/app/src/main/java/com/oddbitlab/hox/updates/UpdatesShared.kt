package com.oddbitlab.hox.updates

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.HighlightLines
import com.oddbitlab.hox.HoxPrimaryButton
import com.oddbitlab.hox.HoxTextButton
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.MainActivity
import com.oddbitlab.hox.R
import com.oddbitlab.hox.SeeAllChanges
import com.oddbitlab.hox.comingEntry
import com.oddbitlab.hox.files.ModelProgress
import com.oddbitlab.hox.highlights
import com.oddbitlab.hox.keyboard.StripNotice
import com.oddbitlab.hox.update.UpdateCenter

/** Shared publisher-controlled update UI. It is made only from the settings screen's existing pieces. */
internal object UpdatesShared {
    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit) {
        if (secure) { show(null); return }
        val update = UpdateCenter.state.appUpdate
        val app = context.applicationContext
        if (update == null || UpdateCenter.stripDismissed(app, update.versionCode)) { show(null); return }
        show(StripNotice(context.getString(R.string.publisher_update_strip), context.getString(R.string.publisher_update_strip_dismiss), tap = {
            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }, dismiss = { UpdateCenter.dismissStrip(app, update.versionCode); show(null) }))
    }

    /** The coming version on Home: what it is, a few of its changes, and one action, whose place the download's
     * progress and then the installation take. */
    @Composable fun HomeCard(modifier: Modifier = Modifier, seeAll: () -> Unit = {}) {
        val context = LocalContext.current
        val snapshot = UpdateCenter.state
        val update = snapshot.appUpdate ?: return
        val transfer = snapshot.transfer
        val entry = remember(update) { comingEntry(update.version, update.changelog) }
        Card(modifier) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Label(stringResource(R.string.publisher_update_available, update.version), size = 18, weight = FontWeight.SemiBold,
                        mod = Modifier.semantics { heading() })
                    // A download that failed says so where the size was, so the card keeps its height.
                    Label(when (transfer) {
                        UpdateCenter.AppTransfer.NoSpace -> stringResource(R.string.publisher_update_no_space)
                        UpdateCenter.AppTransfer.Failed -> stringResource(R.string.publisher_update_download_failed)
                        else -> Formatter.formatShortFileSize(context, update.size)
                    }, size = 14, muted = true, mod = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                HighlightLines(remember(entry) { highlights(entry) })
            }
            if (entry.empty) Spacer(Modifier.height(12.dp))
            else SeeAllChanges(Modifier.fillMaxWidth().padding(vertical = 4.dp), seeAll)
            val website = transfer is UpdateCenter.AppTransfer.Ready || transfer == UpdateCenter.AppTransfer.Failed ||
                transfer == UpdateCenter.AppTransfer.NoSpace
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = if (website) 4.dp else 16.dp)) {
                when (transfer) {
                    UpdateCenter.AppTransfer.Idle ->
                        HoxPrimaryButton(stringResource(R.string.publisher_update_download), { UpdateCenter.downloadAppUpdate(context) })
                    is UpdateCenter.AppTransfer.Downloading ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
                            ModelProgress(transfer.done, transfer.total)
                        }
                    is UpdateCenter.AppTransfer.Ready ->
                        HoxPrimaryButton(stringResource(R.string.publisher_update_install), { UpdateCenter.installDownloadedFromUi(context) })
                    UpdateCenter.AppTransfer.Failed, UpdateCenter.AppTransfer.NoSpace ->
                        HoxPrimaryButton(stringResource(R.string.publisher_update_try_again), { UpdateCenter.downloadAppUpdate(context) })
                }
                if (website) HoxTextButton(stringResource(R.string.publisher_update_website), { UpdateCenter.openWebsite(context) },
                    Modifier.fillMaxWidth())
            }
        }
    }
}
