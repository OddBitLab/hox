package com.oddbitlab.hox

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.keyboard.ClipboardKeep
import com.oddbitlab.hox.keyboard.ScreenshotRules

private val ClipboardKeep.label: Int
    get() = when (this) {
        ClipboardKeep.TenMinutes -> R.string.clipboard_keep_10_minutes
        ClipboardKeep.OneHour -> R.string.clipboard_keep_1_hour
        ClipboardKeep.SixHours -> R.string.clipboard_keep_6_hours
        ClipboardKeep.OneDay -> R.string.clipboard_keep_1_day
        ClipboardKeep.OneWeek -> R.string.clipboard_keep_1_week
        ClipboardKeep.ThirtyDays -> R.string.clipboard_keep_30_days
        ClipboardKeep.UntilDeleted -> R.string.clipboard_keep_until_deleted
    }

/** Settings › Clipboard: the clipboard features in one quiet, grouped page. All rows write the long-standing
 * typing preferences; this page adds no storage of its own. */
@Composable
internal fun ClipboardSettingsPage(
    historyOn: Boolean,
    keep: ClipboardKeep,
    itemCount: Int,
    unpinnedCount: Int,
    offerCopied: Boolean,
    offerScreenshot: Boolean,
    inPasswords: Boolean,
    screenshotAccess: ScreenshotRules.Access,
    clearing: Boolean,
    onHistoryChange: (Boolean) -> Unit,
    onKeepChange: (ClipboardKeep) -> Unit,
    onOfferCopiedChange: (Boolean) -> Unit,
    onOfferScreenshotChange: (Boolean) -> Unit,
    onInPasswordsChange: (Boolean) -> Unit,
    onClearAsk: () -> Unit,
    onClearCancel: () -> Unit,
    onClearConfirm: () -> Unit,
    onGrantPhotos: () -> Unit,
) {
    var choosingKeep by remember { mutableStateOf(false) }
    var turningOff by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Section(stringResource(R.string.clipboard_section_history))
    Card(mod = Modifier.testTag("clipboard-settings-history")) {
        // Off deletes everything saved, pinned items too, so it asks first; the switch stays on until the answer.
        Toggle(stringResource(R.string.clipboard_history), stringResource(R.string.clipboard_history_detail),
            historyOn, change = { on ->
                turningOff = !on && itemCount > 0
                if (turningOff) onClearCancel() else onHistoryChange(on)
            })
        if (turningOff && historyOn) ConfirmRow(stringResource(R.string.clipboard_history_off_confirm),
            stringResource(R.string.keyboard_clipboard_delete), { turningOff = false }) { turningOff = false; onHistoryChange(false) }
        Rule()
        Entry(stringResource(R.string.clipboard_retention), stringResource(R.string.clipboard_retention_detail),
            value = stringResource(keep.label), action = { choosingKeep = true })
        Rule()
        StaticRow(stringResource(R.string.clipboard_items_stored),
            trailing = pluralStringResource(R.plurals.keyboard_clipboard_items, itemCount, itemCount))
        if (unpinnedCount > 0 || clearing) {
            Rule()
            if (clearing) {
                ConfirmRow(pluralStringResource(R.plurals.keyboard_clipboard_clear_confirm, unpinnedCount, unpinnedCount),
                    stringResource(R.string.keyboard_clipboard_clear), onClearCancel, onClearConfirm)
            } else {
                Entry(stringResource(R.string.clipboard_clear_history), action = { turningOff = false; onClearAsk() })
            }
        }
    }

    Section(stringResource(R.string.clipboard_section_suggestions))
    Card(mod = Modifier.testTag("clipboard-settings-suggestions")) {
        // The offer is read from history, so without it the switch is locked; the stored choice is kept.
        Toggle(stringResource(R.string.offer_copied),
            stringResource(if (historyOn) R.string.offer_copied_detail else R.string.offer_copied_needs_history),
            offerCopied && historyOn, enabled = historyOn, change = onOfferCopiedChange)
        Rule()
        // Without the photo permission the offer cannot work, so the switch shows off and disabled until the
        // Grant below gives access; the stored choice is kept and shows as soon as access exists.
        Toggle(stringResource(R.string.offer_screenshot), stringResource(R.string.offer_screenshot_detail),
            offerScreenshot && screenshotAccess != ScreenshotRules.Access.None,
            enabled = screenshotAccess != ScreenshotRules.Access.None,
            change = onOfferScreenshotChange)
        Rule()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Label(stringResource(R.string.clipboard_gallery_access), weight = FontWeight.Medium)
                Label(stringResource(when (screenshotAccess) {
                    ScreenshotRules.Access.Full -> R.string.clipboard_permission_granted
                    ScreenshotRules.Access.Partial -> R.string.clipboard_permission_partial_detail
                    ScreenshotRules.Access.None -> R.string.clipboard_permission_not_granted
                }), size = 13, muted = true)
            }
            if (screenshotAccess != ScreenshotRules.Access.Full) {
                Action(stringResource(R.string.clipboard_grant), onGrantPhotos)
            }
        }
    }

    Section(stringResource(R.string.clipboard_section_privacy))
    Card(mod = Modifier.testTag("clipboard-settings-privacy")) {
        // Password fields show the saved clips, so without history the switch is locked; the stored choice is kept.
        Toggle(stringResource(R.string.clipboard_in_passwords),
            stringResource(if (historyOn) R.string.clipboard_in_passwords_detail else R.string.offer_copied_needs_history),
            inPasswords && historyOn, enabled = historyOn, change = onInPasswordsChange)
    }
    }
    if (choosingKeep) {
        ChoiceDialog(
            title = stringResource(R.string.clipboard_retention),
            options = ClipboardKeep.entries,
            selected = keep,
            label = { stringResource(it.label) },
            onSelect = { chosen ->
                onKeepChange(chosen)
                choosingKeep = false
            },
            onDismiss = { choosingKeep = false },
        )
    }
}

/** The question gets the full width: beside the two buttons it is cut off in longer languages. */
@Composable
private fun ConfirmRow(question: String, confirm: String, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 13.dp)) {
        Label(question, size = 14, mod = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
            Action(stringResource(R.string.keyboard_clipboard_cancel), onCancel)
            Action(confirm, onConfirm)
        }
    }
}

@Composable
private fun StaticRow(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Label(title, weight = FontWeight.Medium)
        }
        if (trailing != null) Label(trailing, muted = true, size = 14)
    }
}
