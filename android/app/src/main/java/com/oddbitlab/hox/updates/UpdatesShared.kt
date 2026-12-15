package com.oddbitlab.hox.updates

import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.BuildConfig
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Entry
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.MainActivity
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule
import com.oddbitlab.hox.Toggle
import com.oddbitlab.hox.keyboard.StripNotice
import com.oddbitlab.hox.update.UpdateCenter
import com.oddbitlab.hox.update.UpdateChangeLabels
import java.util.Locale

/** Shared publisher-controlled update UI. It is made only from the settings screen's existing Card, Label,
 * Entry, Toggle, Rule and Action pieces. */
internal object UpdatesShared {
    fun keyboardShown(context: Context, secure: Boolean, show: (StripNotice?) -> Unit) {
        if (secure) { show(null); return }
        val update = UpdateCenter.state.appUpdate
        if (update == null) { show(null); return }
        val app = context.applicationContext
        show(StripNotice(context.getString(R.string.publisher_update_strip), context.getString(R.string.publisher_update_strip_dismiss), tap = {
            app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }, dismiss = { show(null) }))
    }

    @Composable fun HomeCard(modifier: Modifier = Modifier) {
        val context = LocalContext.current
        val snapshot = UpdateCenter.state
        val update = snapshot.appUpdate ?: return
        val french = Locale.getDefault().language.startsWith("fr")
        Card(modifier) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(stringResource(R.string.publisher_update_available, update.version), weight = FontWeight.SemiBold, lines = 2)
                Label(stringResource(R.string.publisher_update_size_build, update.versionCode.toString(),
                    Formatter.formatShortFileSize(context, update.size)), muted = true, size = 14)
                update.changelog.language(french).take(8).forEach { (section, line) ->
                    Label("${UpdateChangeLabels.label(context, section)}: $line", size = 14, lines = 4)
                }
                Spacer(Modifier.height(2.dp))
                when (val transfer = snapshot.transfer) {
                    UpdateCenter.AppTransfer.Idle -> Row {
                        Action(stringResource(R.string.publisher_update_download)) { UpdateCenter.downloadAppUpdate(context) }
                    }
                    is UpdateCenter.AppTransfer.Downloading -> Label(stringResource(R.string.publisher_update_downloading,
                        Formatter.formatShortFileSize(context, transfer.done), Formatter.formatShortFileSize(context, transfer.total)), size = 14)
                    is UpdateCenter.AppTransfer.Ready -> Row {
                        Action(stringResource(R.string.publisher_update_install)) { UpdateCenter.installDownloaded(context) }
                        Action(stringResource(R.string.publisher_update_website)) { UpdateCenter.openWebsite(context) }
                    }
                    UpdateCenter.AppTransfer.Failed -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Label(stringResource(R.string.publisher_update_download_failed), size = 14)
                        Row {
                            Action(stringResource(R.string.publisher_update_try_again)) { UpdateCenter.downloadAppUpdate(context) }
                        }
                    }
                }
            }
        }
    }

    /** [showUpdate] brings the home update card, with its Download button, into view. */
    @Composable fun SettingsCard(showUpdate: () -> Unit = {}) {
        val context = LocalContext.current
        val snapshot = UpdateCenter.state
        var automatic by remember { mutableStateOf(UpdateCenter.automatic(context)) }
        var beta by remember { mutableStateOf(UpdateCenter.beta(context)) }
        Card {
            Toggle(stringResource(R.string.publisher_update_auto), stringResource(R.string.publisher_update_auto_detail), automatic) {
                automatic = it
                UpdateCenter.setAutomatic(context, it)
            }
            Rule()
            Toggle(stringResource(R.string.publisher_update_beta), stringResource(R.string.publisher_update_beta_detail), beta) {
                beta = it
                UpdateCenter.setBeta(context, it)
                if (it) UpdateCenter.check(context, manual = true)
            }
            Rule()
            Entry(stringResource(R.string.publisher_update_check_now),
                stringResource(R.string.publisher_update_installed, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toString()),
                when {
                    snapshot.checking -> stringResource(R.string.publisher_update_checking)
                    snapshot.appUpdate != null || snapshot.modelOffer != null -> stringResource(R.string.publisher_update_ready)
                    snapshot.checkFailed -> stringResource(R.string.publisher_update_check_failed)
                    else -> stringResource(R.string.publisher_update_current)
                }, action = {
                    if (snapshot.appUpdate != null && !snapshot.checking) showUpdate()
                    else UpdateCenter.check(context, manual = true)
                })
        }
    }
}
