package com.oddbitlab.hox

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun ChangeSection.label() = stringResource(when (this) {
    ChangeSection.New -> R.string.changelog_new
    ChangeSection.Better -> R.string.changelog_better
    ChangeSection.Fixed -> R.string.changelog_fixed
    ChangeSection.Changed -> R.string.changelog_changed
    ChangeSection.Worse -> R.string.changelog_worse
})

@Composable internal fun ChangelogSections(entry: ChangelogEntry) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ChangeSection.entries.forEach { section ->
            val lines = entry.sections[section].orEmpty()
            if (lines.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Label(section.label(), size = 14, weight = FontWeight.SemiBold)
                lines.forEach { Label("• $it", size = 14, muted = true) }
            }
        }
    }
}

@Composable internal fun WhatsNewCard(entry: ChangelogEntry, dismiss: () -> Unit) {
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(stringResource(R.string.whats_new_title, entry.version), size = 18, weight = FontWeight.SemiBold)
            ChangelogSections(entry)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Action(stringResource(R.string.whats_new_dismiss), dismiss)
            }
        }
    }
}

@Composable internal fun AboutPage(
    versionName: String,
    entries: List<ChangelogEntry>,
    credits: String,
    openPrivacyKeeps: () -> Unit = {},
    openPolicy: () -> Unit = {},
    openLicences: () -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Label(stringResource(R.string.about_version, versionName), size = 17, weight = FontWeight.SemiBold)
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(stringResource(R.string.about_notice_title), weight = FontWeight.SemiBold)
                Label(stringResource(R.string.setup_welcome_notice), size = 14, muted = true)
            }
        }
        Label(stringResource(R.string.about_privacy_title), size = 19, weight = FontWeight.SemiBold)
        Card {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Image(
                        painterResource(R.drawable.ic_lock),
                        null,
                        with(LocalDensity.current) { Modifier.padding(top = 3.sp.toDp()).size(15.sp.toDp()) },
                        colorFilter = ColorFilter.tint(colorResource(R.color.ink)),
                    )
                    Spacer(Modifier.width(8.dp))
                    Label(stringResource(R.string.settings_privacy_line), weight = FontWeight.Medium)
                }
                Label(stringResource(R.string.settings_privacy_detail), muted = true, size = 14)
            }
        }
        Card {
            Entry(stringResource(R.string.privacy_what_kept), stringResource(R.string.privacy_what_kept_detail),
                action = openPrivacyKeeps)
            Rule(); Entry(stringResource(R.string.settings_privacy_policy), action = openPolicy)
            Rule(); Entry(stringResource(R.string.settings_licences), action = openLicences)
        }
        Label(stringResource(R.string.about_changelog_title), size = 19, weight = FontWeight.SemiBold)
        entries.forEach { entry ->
            Card {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label(entry.version, weight = FontWeight.SemiBold)
                    ChangelogSections(entry)
                }
            }
        }
        Label(stringResource(R.string.about_credits_title), size = 19, weight = FontWeight.SemiBold)
        Card {
            SelectionContainer {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Label(credits.trim(), size = 13, muted = true)
                }
            }
        }
    }
}
