package com.oddbitlab.hox

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oddbitlab.hox.update.UpdateChangeLabels

@Composable internal fun ChangeSection.label() = UpdateChangeLabels.label(LocalContext.current, wire)

/** More fixes than this start as one closed row. */
internal const val OPEN_FIXES = 4

/** One version's changes. Its rows reach the card's edges, so it goes into a [Card] with no padding around it. */
@Composable internal fun ChangelogSections(entry: ChangelogEntry) {
    ChangeSection.entries.forEach { section ->
        val lines = entry.sections[section].orEmpty()
        if (section == ChangeSection.Fixed && lines.size > OPEN_FIXES) {
            var open by rememberSaveable(entry.version) { mutableStateOf(false) }
            FoldRow(pluralStringResource(R.plurals.changelog_fixes, lines.size, lines.size), open, size = 14) { open = !open }
            if (open) ChangeLines(lines)
        } else if (lines.isNotEmpty()) ChangeGroup(section.label(), lines)
    }
    entry.other.forEach { (name, lines) -> if (lines.isNotEmpty()) ChangeGroup(name, lines) }
}

@Composable private fun ChangeGroup(title: String, lines: List<String>) {
    Label(title, size = 14, weight = FontWeight.SemiBold,
        mod = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp).semantics { heading() })
    ChangeLines(lines)
}

@Composable private fun ChangeLines(lines: List<String>) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        lines.forEach { Bulleted { Label(it, size = 14, muted = true) } }
    }
}

/** A bullet beside its text, so that wrapped lines start under the text. */
@Composable private fun Bulleted(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Label("•", size = 14, muted = true, mod = Modifier.clearAndSetSemantics {})
        Box(Modifier.weight(1f)) { content() }
    }
}

/** A row that opens and closes what is under it. Its arrow points down while open; TalkBack hears it as
 * expanded or collapsed. */
@Composable private fun FoldRow(title: String, open: Boolean, size: Int = 16, toggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = toggle)
        .semantics {
            heading()
            if (open) collapse { toggle(); true } else expand { toggle(); true }
        }
        .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Label(title, size = size, weight = FontWeight.SemiBold, mod = Modifier.weight(1f))
        Label("›", muted = true, size = 22, mod = Modifier.rotate(if (open) 90f else 0f).clearAndSetSemantics {})
    }
}

/** Every version: the newest one open, each older one a closed row. [coming] is an update not installed yet. */
@Composable internal fun WhatsNewPage(entries: List<ChangelogEntry>, coming: ChangelogEntry? = null) {
    val newest = coming ?: entries.firstOrNull() ?: return
    Card {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
            .semantics(mergeDescendants = true) { heading() }) {
            Label(newest.version, size = 18, weight = FontWeight.SemiBold)
            if (coming != null) Label(stringResource(R.string.publisher_update_ready), size = 13, muted = true)
        }
        ChangelogSections(newest)
    }
    val older = if (coming == null) entries.drop(1) else entries.filterNot { it.matchesVersion(coming.version) }
    if (older.isNotEmpty()) Card {
        older.forEachIndexed { index, entry ->
            key(entry.version) {
                var open by rememberSaveable { mutableStateOf(false) }
                if (index != 0) Rule()
                FoldRow(entry.version, open) { open = !open }
                if (open) ChangelogSections(entry)
            }
        }
    }
}

/** A version's few lines on its Home card, each at most two lines on screen and cut only between words. */
@Composable internal fun HighlightLines(shown: Highlights) {
    if (shown.lines.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.lines.forEach { Bulleted { TwoLines(it) } }
    }
    if (shown.worse.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Label(ChangeSection.Worse.label(), size = 13, muted = true)
        shown.worse.forEach { Bulleted { TwoLines(it) } }
    }
}

@Composable private fun TwoLines(text: String) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val measurer = rememberTextMeasurer()
    val width = constraints.maxWidth
    val shown = remember(text, width, measurer) {
        val style = TextStyle(fontFamily = inter, fontSize = 14.sp, lineHeight = 19.sp)
        wholeWords(text) { measurer.measure(it, style, constraints = Constraints(maxWidth = width)).lineCount <= 2 }
    }
    Label(shown, size = 14, lines = 2)
}

/** The quiet way from a Home card to the full list. */
@Composable internal fun SeeAllChanges(modifier: Modifier = Modifier, open: () -> Unit) {
    Row(modifier.clickable(role = Role.Button, onClick = open).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(stringResource(R.string.see_all_changes), size = 14, muted = true, mod = Modifier.weight(1f, fill = false))
        Label("›", size = 18, muted = true, mod = Modifier.clearAndSetSemantics {})
    }
}

/** Once after an update: the version, a few of its changes, and the way to all of them. */
@Composable internal fun WhatsNewCard(entry: ChangelogEntry, seeAll: () -> Unit = {}, dismiss: () -> Unit) {
    Card {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Label(stringResource(R.string.whats_new_title, entry.version), size = 18, weight = FontWeight.SemiBold,
                mod = Modifier.semantics { heading() })
            HighlightLines(remember(entry) { highlights(entry) })
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, end = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SeeAllChanges(Modifier.weight(1f), seeAll)
            Action(stringResource(R.string.whats_new_dismiss), dismiss)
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
            Entry(stringResource(R.string.what_hox_keeps), stringResource(R.string.privacy_what_kept_detail),
                action = openPrivacyKeeps)
            Rule(); Entry(stringResource(R.string.settings_privacy_policy), action = openPolicy)
            Rule(); Entry(stringResource(R.string.settings_licences), action = openLicences)
        }
        Label(stringResource(R.string.about_changelog_title), size = 19, weight = FontWeight.SemiBold)
        WhatsNewPage(entries)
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
