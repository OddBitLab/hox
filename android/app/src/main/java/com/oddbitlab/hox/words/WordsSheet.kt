package com.oddbitlab.hox.words

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oddbitlab.hox.Action
import com.oddbitlab.hox.Card
import com.oddbitlab.hox.Label
import com.oddbitlab.hox.R
import com.oddbitlab.hox.Rule
import com.oddbitlab.hox.Toggle
import com.oddbitlab.hox.files.CenteredFileState
import com.oddbitlab.hox.files.OpenedFileScaffold

private const val shownRows = 20
private const val shownExamples = 3

internal data class WordsSheetActions(
    val vocabulary: (Boolean) -> Unit,
    val replacements: (Boolean) -> Unit,
    val turnOn: (Boolean) -> Unit,
    val clash: (String, Boolean) -> Unit,
    val add: () -> Unit,
    val undo: () -> Unit,
    val close: () -> Unit,
)

/** The live sheet. Its state stays in WordsModel; the drawing below is stateless so screenshot tests can exercise
 * every state without touching a provider or the store. */
@Composable
internal fun WordsSheet(model: WordsModel, done: () -> Unit) {
    WordsSheetContent(model.state, model.vocabulary, model.replacements, model.turnOn, model.useTheirs,
        WordsSheetActions(
            vocabulary = { model.vocabulary = it },
            replacements = { model.replacements = it },
            turnOn = { model.turnOn = it },
            clash = { path, theirs -> model.useTheirs = if (theirs) model.useTheirs + path else model.useTheirs - path },
            add = model::add,
            undo = model::undo,
            close = { model.forget(); done() },
        ), done)
}

/** The review sheet: what a words file would add, what is already there, each clash, what this phone can't use
 * and what the file itself skipped, with a switch per part. Every string from the file is shown verbatim (plain
 * text, no links), shortened and in its own direction-isolated run ([WordsText.shown]). */
@Composable
internal fun WordsSheetContent(
    state: WordsModel.State?,
    vocabulary: Boolean,
    replacements: Boolean,
    turnOn: Boolean,
    useTheirs: Set<String>,
    actions: WordsSheetActions,
    done: () -> Unit,
) {
    val added = state as? WordsModel.State.Added
    val title = stringResource(if (added != null && !added.merged.summary.nothingNew) R.string.words_added_title else R.string.words_sheet_title)
    // Only where the middle of the page doesn't say what happened.
    val explanation = if (state is WordsModel.State.Review) stringResource(R.string.words_sheet_detail) else null
    var primary: String? = null
    var primaryAction = actions.close
    var secondary: String? = null
    var secondaryAction: () -> Unit = {}
    when (state) {
        null, WordsModel.State.Reading -> {
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = actions.close
        }
        is WordsModel.State.Refused -> {
            primary = stringResource(R.string.words_done)
        }
        is WordsModel.State.Review -> {
            primary = stringResource(R.string.words_add)
            primaryAction = actions.add
            secondary = stringResource(R.string.words_cancel)
            secondaryAction = actions.close
        }
        is WordsModel.State.Added -> {
            primary = stringResource(R.string.words_done)
            primaryAction = done
            secondary = stringResource(R.string.words_undo)
            secondaryAction = actions.undo
        }
        WordsModel.State.Undone -> {
            primary = stringResource(R.string.words_done)
            primaryAction = done
        }
    }
    OpenedFileScaffold(R.drawable.ic_file, title, explanation, primary, primaryAction, secondary, secondaryAction) {
        when (state) {
            null, WordsModel.State.Reading -> CenteredFileState(R.drawable.ic_file, null, stringResource(R.string.words_reading))
            is WordsModel.State.Refused -> {
                val message = stringResource(refusal(state.reason)) + " " + stringResource(R.string.words_supported_detail)
                CenteredFileState(R.drawable.ic_warning, stringResource(R.string.words_unsupported_title), message)
            }
            is WordsModel.State.Review -> Review(state, vocabulary, replacements, turnOn, useTheirs, actions)
            is WordsModel.State.Added -> CenteredFileState(R.drawable.ic_check, null, confirmation(state.merged.summary))
            WordsModel.State.Undone -> CenteredFileState(R.drawable.ic_check, null, stringResource(R.string.words_undone))
        }
    }
}

@Composable
private fun Review(review: WordsModel.State.Review, vocabulary: Boolean, replacements: Boolean, turnOn: Boolean,
                   useTheirs: Set<String>, actions: WordsSheetActions) {
    val read = review.read
    val before = review.before
    // Counts and rows show the whole file; what Add does follows the switches.
    val whole = remember(review, useTheirs) { WordsMerge.phone(before, read, useTheirs = useTheirs) }
    val merged = remember(review, vocabulary, replacements, useTheirs) {
        WordsMerge.phone(before, read, vocabulary, replacements, useTheirs)
    }
    val s = whole.summary
    Card(mod = Modifier.testTag("words-review-summary")) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(stringResource(R.string.words_review_summary), weight = FontWeight.SemiBold)
            Label(counts(s.addedTerms, s.alreadyHaveTerms, s.addedReplacements + s.alreadyHaveReplacements, whole.clashes.size),
                muted = true, size = 14)
        }
    }
    val madeBy = listOfNotNull(read.madeByApp, read.madeByVersion)
    if (madeBy.isNotEmpty()) Label(stringResource(R.string.words_made_by, WordsText.shown(madeBy.joinToString(" "))),
        muted = true, size = 14)
    if (read.newerVersion) Label(stringResource(R.string.words_newer), muted = true, size = 14)
    if (!review.customVocabulary) Card {
        Toggle(stringResource(R.string.words_turn_on), stringResource(R.string.words_turn_on_detail), turnOn,
            change = actions.turnOn)
    }
    if (read.vocabulary.isNotEmpty()) Card {
        Toggle(stringResource(R.string.words_part_vocabulary), counts(s.addedTerms, s.alreadyHaveTerms, 0, 0), vocabulary,
            change = actions.vocabulary)
        if (vocabulary) Rows(whole.after.terms.drop(before.terms.size).map(WordsText::shown))
    }
    if (read.replacements.isNotEmpty() || read.vocabulary.any { it.soundsLike.isNotEmpty() }) Card {
        Toggle(stringResource(R.string.words_replacements), counts(s.addedReplacements, s.alreadyHaveReplacements, 0, whole.clashes.size),
            replacements, change = actions.replacements)
        if (replacements) {
            Rows(whole.after.replacements.drop(before.replacements.size).map { WordsText.shown(it.heard) + " → " + WordsText.shown(it.write) })
            for (clash in whole.clashes) {
                Rule()
                Clash(clash, clash.path in useTheirs) { theirs -> actions.clash(clash.path, theirs) }
            }
        }
    }
    if (merged.notApplied.isNotEmpty()) Section(stringResource(R.string.words_not_usable)) {
        merged.notApplied.groupBy { it.reason }.entries.forEachIndexed { index, (reason, skips) ->
            if (index != 0) Rule()
            val texts = skips.map { WordsText.shown(text(read, it.path)) }
            val examples = texts.take(shownExamples).joinToString(", ") + if (texts.size > shownExamples) ", " + WordsText.ELLIPSIS else ""
            Line(pluralStringResource(notUsable(reason), skips.size, skips.size, examples))
        }
    }
    if (read.skipped.isNotEmpty()) Section(stringResource(R.string.words_skipped_title)) {
        read.skipped.groupingBy { it.reason }.eachCount().entries.forEachIndexed { index, (reason, count) ->
            if (index != 0) Rule()
            Line(pluralStringResource(R.plurals.words_skipped, count, count, stringResource(skipped(reason))))
        }
    }
}

/** What a file or one of its parts holds: how many are new, and the other counts where there are any. */
@Composable private fun counts(added: Int, there: Int, replacements: Int, clashes: Int) = buildList {
    add(pluralStringResource(R.plurals.words_count_new, added, added))
    if (there > 0) add(pluralStringResource(R.plurals.words_count_there, there, there))
    if (replacements > 0) add(pluralStringResource(R.plurals.words_count_replacements, replacements, replacements))
    if (clashes > 0) add(pluralStringResource(R.plurals.words_count_clash, clashes, clashes))
}.joinToString(", ")

@Composable private fun Rows(items: List<String>) {
    for (item in items.take(shownRows)) { Rule(); Line(item, size = 16) }
    if (items.size > shownRows) { Rule(); Line(pluralStringResource(R.plurals.words_more, items.size - shownRows, items.size - shownRows), muted = true) }
}

@Composable private fun Line(text: String, size: Int = 14, muted: Boolean = false) =
    Label(text, size = size, muted = muted, mod = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))

@Composable private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title, muted = true, size = 14, mod = Modifier.padding(start = 16.dp))
        Card(content = content)
    }
}

@Composable private fun Clash(clash: WordsClash, theirs: Boolean, choose: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp)) {
        Label(WordsText.shown(clash.heard), weight = FontWeight.Medium)
        Label(stringResource(R.string.words_yours, WordsText.shown(clash.yours)), muted = true, size = 13)
        Label(stringResource(R.string.words_theirs, WordsText.shown(clash.theirs)), muted = true, size = 13)
        Row(Modifier.selectableGroup()) {
            Choice(stringResource(R.string.words_keep_mine), !theirs) { choose(false) }
            Choice(stringResource(R.string.words_use_this), theirs) { choose(true) }
        }
    }
}

@Composable private fun Choice(text: String, selected: Boolean, pick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = pick).padding(end = 16.dp),
        contentAlignment = Alignment.CenterStart) {
        Label((if (selected) "✓ " else "") + text, size = 15, muted = !selected,
            weight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable private fun confirmation(s: WordsSummary): String {
    val terms = if (s.addedTerms > 0) pluralStringResource(R.plurals.words_terms, s.addedTerms, s.addedTerms) else null
    val replacements = if (s.addedReplacements > 0)
        pluralStringResource(R.plurals.words_replacement_count, s.addedReplacements, s.addedReplacements) else null
    val parts = ArrayList<String>()
    when {
        terms != null && replacements != null -> parts += stringResource(R.string.words_added_both, terms, replacements)
        terms != null || replacements != null -> parts += stringResource(R.string.words_added, terms ?: replacements!!)
        s.changedReplacements == 0 -> parts += stringResource(R.string.words_nothing_new)
    }
    val there = s.alreadyHaveTerms + s.alreadyHaveReplacements
    if (there > 0) parts += pluralStringResource(R.plurals.words_count_there, there, there)
    if (s.keptYours > 0) parts += pluralStringResource(R.plurals.words_kept_yours, s.keptYours, s.keptYours)
    if (s.changedReplacements > 0) parts += pluralStringResource(R.plurals.words_used_theirs, s.changedReplacements, s.changedReplacements)
    return parts.joinToString(", ")
}

/** The file's own text at a merge path: a term, a spelling or a replacement's heard words. */
private fun text(read: WordsRead.Read, path: String): String {
    val numbers = Regex("\\d+").findAll(path).map { it.value.toInt() }.toList()
    return when {
        path.startsWith("replacements[") -> read.replacements[numbers[0]].heard
        numbers.size == 2 -> read.vocabulary[numbers[0]].soundsLike[numbers[1]]
        else -> read.vocabulary[numbers[0]].term
    }
}

private fun refusal(reason: String) = when (reason) {
    "tooLarge" -> R.string.words_refused_too_large
    "notUTF8" -> R.string.words_refused_not_utf8
    "empty" -> R.string.words_refused_empty
    "tooDeep" -> R.string.words_refused_too_deep
    "duplicateKey" -> R.string.words_refused_duplicate_key
    "notJSON" -> R.string.words_refused_not_json
    "notAnObject", "notHexWords" -> R.string.words_refused_not_hex_words
    "badVersion" -> R.string.words_refused_bad_version
    else -> R.string.words_refused_cant_open
}

private fun notUsable(reason: String) = when (reason) {
    "tooShortForThisDevice" -> R.plurals.words_not_usable_short
    "overDeviceLimit" -> R.plurals.words_not_usable_full
    "deletionNotSupported" -> R.plurals.words_not_usable_deletion
    else -> R.plurals.words_not_usable_duplicate
}

internal fun skipped(reason: String) = when (reason) {
    "badPart" -> R.string.words_skip_bad_part
    "badEntry" -> R.string.words_skip_bad_entry
    "badField" -> R.string.words_skip_bad_field
    "unknownField" -> R.string.words_skip_unknown_field
    "hiddenCharacters" -> R.string.words_skip_hidden
    "noLetters" -> R.string.words_skip_no_letters
    "tooLong" -> R.string.words_skip_too_long
    "tooManyWords" -> R.string.words_skip_too_many_words
    "duplicate" -> R.string.words_skip_duplicate
    "sameAsTerm" -> R.string.words_skip_same_as_term
    else -> R.string.words_skip_over_limit
}
