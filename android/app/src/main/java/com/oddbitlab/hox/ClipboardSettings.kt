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
import com.oddbitlab.hox.keyboard.ScreenshotRules

/** Settings › Clipboard: the clipboard features in one quiet, grouped page. All rows write the long-standing
 * typing preferences; this page adds no storage of its own. */
@Composable
internal fun ClipboardSettingsPage(
    historyOn: Boolean,
    itemCount: Int,
    unpinnedCount: Int,
    offerCopied: Boolean,
    offerScreenshot: Boolean,
    screenshotAccess: ScreenshotRules.Access,
    clearing: Boolean,
    onHistoryChange: (Boolean) -> Unit,
    onOfferCopiedChange: (Boolean) -> Unit,
    onOfferScreenshotChange: (Boolean) -> Unit,
    onClearAsk: () -> Unit,
    onClearCancel: () -> Unit,
    onClearConfirm: () -> Unit,
    onGrantPhotos: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    clipboardInPasswords: Boolean = false,
    onClipboardInPasswordsChange: (Boolean) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Section(stringResource(R.string.clipboard_section_history))
    Card(mod = Modifier.testTag("clipboard-settings-history")) {
        Toggle(stringResource(R.string.clipboard_history), stringResource(R.string.clipboard_history_detail),
            historyOn, change = onHistoryChange)
        Rule()
        StaticRow(stringResource(R.string.clipboard_retention), stringResource(R.string.clipboard_retention_detail))
        Rule()
        StaticRow(stringResource(R.string.clipboard_items_stored),
            trailing = pluralStringResource(R.plurals.keyboard_clipboard_items, itemCount, itemCount))
        if (unpinnedCount > 0 || clearing) {
            Rule()
            if (clearing) {
                // The question gets the full width: beside the two buttons it is cut off in longer languages.
                Column(Modifier.fillMaxWidth().padding(top = 13.dp)) {
                    Label(pluralStringResource(R.plurals.keyboard_clipboard_clear_confirm, unpinnedCount, unpinnedCount),
                        size = 14, mod = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                    Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
                        Action(stringResource(R.string.keyboard_clipboard_cancel), onClearCancel)
                        Action(stringResource(R.string.keyboard_clipboard_clear), onClearConfirm)
                    }
                }
            } else {
                Entry(stringResource(R.string.clipboard_clear_history), action = onClearAsk)
            }
        }
    }

    Section(stringResource(R.string.clipboard_section_suggestions))
    Card(mod = Modifier.testTag("clipboard-settings-suggestions")) {
        Toggle(stringResource(R.string.offer_copied), stringResource(R.string.offer_copied_detail),
            offerCopied, change = onOfferCopiedChange)
        Rule()
        Toggle(stringResource(R.string.offer_screenshot), stringResource(R.string.offer_screenshot_detail),
            offerScreenshot, change = onOfferScreenshotChange)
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
        Toggle(stringResource(R.string.clipboard_in_passwords), stringResource(R.string.clipboard_in_passwords_detail),
            clipboardInPasswords, change = onClipboardInPasswordsChange)
        Rule()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Image(painterResource(R.drawable.ic_lock), null, Modifier.padding(top = 2.dp).size(14.dp),
                colorFilter = ColorFilter.tint(colorResource(R.color.quiet)))
            Label(stringResource(R.string.clipboard_privacy_sensitive), size = 14, muted = true)
        }
    }

    Section(stringResource(R.string.clipboard_section_diagnostics))
    Card(mod = Modifier.testTag("clipboard-settings-diagnostics")) {
        Entry(stringResource(R.string.clipboard_diagnostics), stringResource(R.string.clipboard_diagnostics_detail),
            action = onOpenDiagnostics)
    }
    }
}

@Composable
private fun StaticRow(title: String, note: String? = null, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Label(title, weight = FontWeight.Medium)
            if (note != null) Label(note, size = 13, muted = true)
        }
        if (trailing != null) Label(trailing, muted = true, size = 14)
    }
}
