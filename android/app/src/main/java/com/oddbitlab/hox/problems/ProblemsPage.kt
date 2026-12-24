package com.oddbitlab.hox.problems

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.delay
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Entry
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule

/** Settings › About and help › Report a problem: every privacy-safe problem in one place, filtered and exportable by hand. */
@Composable
internal fun ProblemsPage(initialArea: ProblemArea? = null, onOpenDiagnostics: (() -> Unit)? = null) {
    val context = LocalContext.current
    val revision by HexProblems.revision.collectAsState()
    val entries = remember(revision) { HexProblems.entries(context) }
    val report = remember(revision) { ProblemReport.build(context, entries) }
    val facts = remember(revision) { ProblemReport.readableSummary(context) }
    var filter by remember { mutableStateOf<ProblemArea?>(initialArea) }
    // What the last tap did, said on the page itself: some phones (HyperOS) show no "copied" bubble of their own.
    var done by remember { mutableStateOf<Int?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(done) { if (done != null) { delay(2500); done = null } }

    LaunchedEffect(entries) {
        if (HexProblems.unreadErrorCount(context) > 0) HexProblems.markErrorsSeen(context)
    }

    Label(stringResource(R.string.problems_detail), muted = true, size = 14)

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(stringResource(R.string.problems_share), primary = true, mod = Modifier.weight(1f)) {
            done = if (ProblemReport.share(context, report)) null else R.string.problems_share_failed
        }
        Button(stringResource(if (done == R.string.home_copied) R.string.home_copied else R.string.problems_copy),
            primary = false, mod = Modifier.weight(1f)) {
            done = if (ProblemReport.copy(context, report)) R.string.home_copied else R.string.problems_copy_failed
        }
    }
    done?.takeIf { it != R.string.home_copied }?.let { Label(stringResource(it), size = 14) }

    Card(mod = Modifier.testTag("problems-summary")) {
        facts.forEachIndexed { index, (name, value) ->
            if (index != 0) Rule()
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Label(name, size = 14, muted = true, mod = Modifier.weight(0.42f))
                Label(value, size = 14, weight = FontWeight.Medium, mod = Modifier.weight(0.58f))
            }
        }
    }

    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(null, stringResource(R.string.problems_all), entries.size, filter == null) { filter = null }
        ProblemArea.entries.forEach { area ->
            val count = entries.count { it.area == area }
            if (count > 0) FilterChip(area, areaLabel(area), count, filter == area) { filter = area }
        }
    }

    val shown = entries.filter { filter == null || it.area == filter }
    // The time takes its own line at large text: beside it, "Captures d’écran" broke in the middle of a word.
    val largeText = LocalDensity.current.fontScale > 1.3f
    if (shown.isEmpty()) {
        Label(stringResource(R.string.problems_empty), muted = true, size = 14)
    } else Card(mod = Modifier.testTag("problems-entries")) {
        shown.forEachIndexed { index, entry ->
            if (index != 0) Rule()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LevelTag(entry.level)
                    Label(areaLabel(entry.area), size = 13, weight = FontWeight.Medium, mod = Modifier.weight(1f))
                    if (!largeText) Label(HexProblems.localTime(entry.at).drop(5).dropLast(3), size = 12, muted = true)
                }
                if (largeText) Label(HexProblems.localTime(entry.at).drop(5).dropLast(3), size = 12, muted = true)
                BasicText(entry.message, Modifier.testTag("problem-entry-${entry.id}"),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp,
                        color = colorResource(R.color.ink)))
                entry.exception?.let { Label(it, size = 12, muted = true) }
            }
        }
    }

    // Diagnostics, where this build carries it, is reachable from the report page.
    if (onOpenDiagnostics != null) Card {
        Entry(stringResource(R.string.diagnostics), stringResource(R.string.diagnostics_detail), action = onOpenDiagnostics)
    }

    // Clearing is the one thing here that cannot be undone, so it sits apart and asks first.
    if (entries.isNotEmpty()) Card {
        if (clearing) Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Label(stringResource(R.string.problems_clear_confirm), size = 14, mod = Modifier.weight(1f))
            Action(stringResource(R.string.learn_fixes_cancel)) { clearing = false }
            Action(stringResource(R.string.problems_clear)) { HexProblems.clear(context); clearing = false; done = null }
        } else Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { clearing = true }
            .heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(stringResource(R.string.problems_clear), weight = FontWeight.Medium)
        }
    }
}

/** A filled (primary) or outlined button that fills its share of a row; its words never shrink to dots. */
@Composable
private fun Button(text: String, primary: Boolean, mod: Modifier = Modifier, onClick: () -> Unit) {
    Box(mod.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .background(colorResource(if (primary) R.color.ink else R.color.sheet))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center) {
        Label(text, size = 15, weight = FontWeight.SemiBold, inverted = primary)
    }
}

@Composable
private fun LevelTag(level: ProblemLevel) {
    val strong = level == ProblemLevel.Error
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(colorResource(if (strong) R.color.ink else R.color.modifier))
        .padding(horizontal = 6.dp, vertical = 2.dp)) {
        Label(stringResource(when (level) {
            ProblemLevel.Error -> R.string.problem_level_error
            ProblemLevel.Warn -> R.string.problem_level_warning
            ProblemLevel.Info -> R.string.problem_level_info
        }), size = 11, weight = FontWeight.SemiBold, inverted = strong)
    }
}

@Composable
private fun FilterChip(area: ProblemArea?, label: String, count: Int, chosen: Boolean, choose: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(colorResource(if (chosen) R.color.ink else R.color.sheet))
        .selectable(chosen, role = Role.RadioButton) { choose() }
        .heightIn(min = 36.dp).padding(horizontal = 13.dp).testTag("problem-filter-${area?.wire ?: "all"}"),
        contentAlignment = Alignment.Center) {
        Label("$label $count", size = 13, weight = FontWeight.Medium, inverted = chosen)
    }
}

@Composable
private fun areaLabel(area: ProblemArea) = stringResource(when (area) {
    ProblemArea.Keyboard -> R.string.problem_area_keyboard
    ProblemArea.Suggestions -> R.string.problem_area_suggestions
    ProblemArea.Clipboard -> R.string.problem_area_clipboard
    ProblemArea.Screenshots -> R.string.problem_area_screenshots
    ProblemArea.Dictation -> R.string.problem_area_dictation
    ProblemArea.SpeechModel -> R.string.problem_area_speech_model
    ProblemArea.Mic -> R.string.problem_area_mic
    ProblemArea.Settings -> R.string.problem_area_settings
    ProblemArea.Storage -> R.string.problem_area_storage
})
