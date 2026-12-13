package com.oddbitlab.hox.speech

import android.content.Context
import java.util.Locale

/** A learned dictation fix: words the speech model keeps getting wrong, what the person meant, how often they
 * fixed it that way, and how often they kept it or fixed it back. iPhone Hox's TypingJournalDictationFix. */
internal data class DictationFix(val heard: String, val meant: String, val count: Int, val contradictions: Int,
                                 val lastAt: Long = 0,
                                 /** The words next to the heard ones each time it was fixed: "<word" before, ">word"
                                  * after, with how often. */
                                 val near: Map<String, Int> = emptyMap(),
                                 /** The same for each time the heard words were kept or the fix was taken back. */
                                 val against: Map<String, Int> = emptyMap()) {
    val id get() = DictationFixes.id(heard, meant)
}

/** Labs › Learn from my fixes: the rules that decide when a fixed word pair is applied, and the text rules that
 * apply it. Pure except [encode]/[decode], which keep the list in one escaped line per fix. */
internal object DictationFixes {
    const val maxRecords = 1000
    private const val minimumCount = 2
    /** How many neighbouring words a fix remembers on each of its two sides. */
    private const val maxContexts = 16
    /** A neighbouring word seen with a fix counts this many plain sightings. */
    private const val contextWeight = 2
    private val joiners = setOf('-', '_', '/', '\\', '@', '#', '&', '+', '=', '~', '*', '.')

    fun id(heard: String, meant: String) = DictationText.phraseKey(heard) + " → " + DictationText.phraseKey(meant)

    /** Folds one dictation into the records: a count for each plausible fix, then a contradiction for every fix
     * whose heard words were kept, changed to something else, or fixed the other way round. [disabled] fixes
     * are switched off in Settings and take no contradiction, so untouched dictations never retire them. */
    fun merge(records: List<DictationFix>, edit: DictationEdit, at: Long, disabled: Set<String> = emptySet()): List<DictationFix> {
        val out = records.toMutableList()
        for (pair in edit.pairs) {
            val heardKey = DictationText.phraseKey(pair.heard)
            val meantKey = DictationText.phraseKey(pair.meant)
            if (heardKey.isEmpty() || meantKey.isEmpty() || pair.meant.isBlank()) continue
            if (pair.meant == pair.heard) continue
            // A case change is not a fix, unless the capital is part of the spelling.
            if (heardKey == meantKey && pair.meant.none(Char::isUpperCase)) continue
            // A folded long phrase (a spoken number) is no fix; the classifier already leaves these out.
            if (DictationText.words(heardKey).size > DictationEdits.maxPairWords ||
                DictationText.words(meantKey).size > DictationEdits.maxPairWords) continue
            // The meant side matches regardless of case, so "claude" and "Claude" stay one record.
            val index = out.indexOfFirst { DictationText.phraseKey(it.heard) == heardKey && DictationText.phraseKey(it.meant) == meantKey }
            if (index >= 0) {
                val old = out[index]
                // The latest spelling wins, as it is the one the person last typed.
                out[index] = old.copy(meant = pair.meant.trim(), count = old.count + 1, lastAt = at,
                    near = counted(old.near, pair.before, pair.after))
            } else {
                out += DictationFix(heardKey, pair.meant.trim(), 1, 0, at, counted(emptyMap(), pair.before, pair.after))
            }
        }
        for (index in out.indices) {
            val fix = out[index]
            if (fix.id in disabled) continue
            val where = contradiction(edit, fix) ?: continue
            out[index] = fix.copy(contradictions = fix.contradictions + 1, against = counted(fix.against, where.first, where.second))
        }
        if (out.size > maxRecords) {
            val drop = out.indices.sortedWith(compareBy({ out[it].count }, { out[it].lastAt }))
                .take(out.size - maxRecords).sortedDescending()
            for (index in drop) out.removeAt(index)
        }
        return out
    }

    /** Fixes seen at least twice, never contradicted, and the only meaning for those heard words. */
    fun learned(records: List<DictationFix>): List<DictationFix> {
        class Group(val heard: String, var meant: String, var count: Int = 0, var contradictions: Int = 0,
                    var lastAt: Long = 0, var near: Map<String, Int> = emptyMap(), var against: Map<String, Int> = emptyMap())
        val groups = LinkedHashMap<String, Group>()
        for (record in records) {
            val heardKey = DictationText.phraseKey(record.heard)
            val meantKey = DictationText.phraseKey(record.meant)
            if (heardKey.isEmpty() || meantKey.isEmpty()) continue
            if (DictationText.words(heardKey).size > DictationEdits.maxPairWords ||
                DictationText.words(meantKey).size > DictationEdits.maxPairWords) continue
            val group = groups.getOrPut(heardKey + " → " + meantKey) { Group(heardKey, record.meant) }
            group.count += record.count
            group.contradictions += record.contradictions
            group.lastAt = maxOf(group.lastAt, record.lastAt)
            group.near = joined(group.near, record.near)
            group.against = joined(group.against, record.against)
            if (record.meant.any(Char::isUpperCase)) group.meant = record.meant
        }
        val meanings = HashMap<String, Int>()
        for (group in groups.values) meanings[group.heard] = (meanings[group.heard] ?: 0) + 1
        return groups.values.mapNotNull { group ->
            if (group.count < minimumCount || group.contradictions != 0 || meanings[group.heard] != 1) null
            else DictationFix(group.heard, group.meant, group.count, 0, group.lastAt, group.near)
        }
    }

    /** Every fix that may apply somewhere: seen at least once, within the word limits, and not switched off. Which
     * one applies, and where, [apply] decides from the words around each heard phrase. */
    fun usable(records: List<DictationFix>, disabled: Set<String>) = records.filter { record ->
        record.id !in disabled && record.count >= 1 &&
            DictationText.phraseKey(record.heard).isNotEmpty() && DictationText.phraseKey(record.meant).isNotEmpty() &&
            DictationText.words(record.heard).size <= DictationEdits.maxPairWords &&
            DictationText.words(record.meant).size <= DictationEdits.maxPairWords
    }

    /** How much the words around a heard phrase say it means [fix]: one a sighting, plus [contextWeight] for each
     * time it was fixed next to the same word before or after. */
    fun support(fix: DictationFix, before: String, after: String) =
        fix.count + contextWeight * ((fix.near["<$before"] ?: 0) + (fix.near[">$after"] ?: 0))

    /** The same, for keeping the heard words: the dictations that kept them or took the fix back. */
    fun doubt(fix: DictationFix, before: String, after: String) =
        fix.contradictions + contextWeight * ((fix.against["<$before"] ?: 0) + (fix.against[">$after"] ?: 0))

    /** The fix for one heard phrase between [before] and [after], or null to keep it: the best supported meaning,
     * when it has at least two points (two fixes, or one next to the same word), more than twice its doubt, and
     * no other meaning as strong. So "there" fixed to "their" after "see you" stays "there" after "went" when
     * that was kept, and a capital fixed in one phrase isn't forced on every other. */
    fun choose(fixes: List<DictationFix>, before: String, after: String): DictationFix? {
        var best: DictationFix? = null
        var bestScore = 0
        var tie = false
        for (fix in fixes) {
            val score = support(fix, before, after)
            if (score < minimumCount || score <= 2 * doubt(fix, before, after)) continue
            if (score > bestScore) { best = fix; bestScore = score; tie = false }
            else if (score == bestScore && DictationText.phraseKey(fix.meant) != DictationText.phraseKey(best!!.meant)) tie = true
        }
        return if (tie) null else best
    }

    /** The fixes Hox applies, with the ones switched off in Settings left out. */
    fun active(fixes: List<DictationFix>, disabled: Set<String>) = fixes.filter { it.id !in disabled }

    /** Learned spellings with capitals ("Claude", "OpenCode"), which formatting must not undo. */
    fun spellings(fixes: List<DictationFix>) = fixes.map { it.meant.trim() }.filter { it.any(Char::isUpperCase) }

    /** Replaces each heard word or phrase, whole words only and never inside a longer token. The meant spelling
     * is kept when it has capitals; otherwise it follows the original's case. */
    fun apply(fixes: List<DictationFix>, text: String): String {
        if (fixes.isEmpty() || text.isEmpty()) return text
        val table = HashMap<List<String>, MutableList<DictationFix>>()
        for (fix in fixes) {
            val keys = DictationText.words(fix.heard).map { DictationText.key(it.text) }
            val meant = fix.meant.trim()
            if (keys.isEmpty() || keys.size > DictationEdits.maxPairWords ||
                DictationText.words(meant).size > DictationEdits.maxPairWords || meant.isEmpty()) continue
            table.getOrPut(keys) { ArrayList() } += fix
        }
        return replace(table, text) { found, before, after -> choose(found, before, after)?.meant?.trim() }
    }

    /** Replaces each run of words whose keys are a key of [table] (longest first) with its value, by [apply]'s
     * whole-word and case rules. Word replacements share it. */
    fun replace(table: Map<List<String>, String>, text: String): String =
        replace(table, text) { meant, _, _ -> meant }

    /** [replace] with a [pick] that sees the keys of the words just before and after each match (empty at an
     * edge) and may keep the words by returning null. */
    fun <T> replace(table: Map<List<String>, T>, text: String, pick: (T, String, String) -> String?): String {
        if (table.isEmpty() || text.isEmpty()) return text
        val longest = table.keys.maxOf { it.size }
        val words = DictationText.words(text)
        val out = StringBuilder(text.length)
        var copied = 0
        var index = 0
        while (index < words.size) {
            var matched = 0
            for (count in minOf(longest, words.size - index) downTo 1) {
                val window = words.subList(index, index + count)
                if (!joinedBySpaces(window, text)) continue
                val keys = window.map { DictationText.key(it.text) }
                val found = table[keys] ?: continue
                val start = window.first().start
                val end = window.last().end
                if (!bounded(start, end, text)) continue
                val before = words.getOrNull(index - 1)?.let { DictationText.key(it.text) } ?: ""
                val after = words.getOrNull(index + count)?.let { DictationText.key(it.text) } ?: ""
                val meant = pick(found, before, after) ?: continue
                out.append(text, copied, start)
                out.append(matchCase(meant, text.substring(start, end)))
                copied = end
                matched = count
                break
            }
            index += maxOf(1, matched)
        }
        return out.append(text, copied, text.length).toString()
    }

    /** The custom vocabulary first, then the meant words of learned fixes, under the vocabulary's own rules:
     * trimmed, at least two characters, at most 64, deduplicated and capped at 100. Either list alone still
     * gives hints. */
    fun hints(vocabulary: List<String>, fixes: List<DictationFix>) =
        VocabularySpelling.sanitize(vocabulary + fixes.map { it.meant })

    /** One fix a line, tab-separated: heard, meant, count, contradictions, lastAt. Backslashes, tabs and newlines
     * in a word are escaped, so the list survives a SharedPreferences string. */
    fun encode(records: List<DictationFix>) = records.joinToString("\n") {
        val fields = mutableListOf(it.heard, it.meant, it.count.toString(), it.contradictions.toString(), it.lastAt.toString())
        // The words around each fix follow as two more fields, only when there are any, so older lines stay as they were.
        if (it.near.isNotEmpty() || it.against.isNotEmpty()) fields += listOf(contexts(it.near), contexts(it.against))
        fields.joinToString("\t") { value -> escape(value) }
    }

    /** Contexts as "<word" or ">word", a space, and the count, one per line inside the escaped field. */
    private fun contexts(map: Map<String, Int>) = map.entries.joinToString("\n") { it.key + " " + it.value }

    private fun contexts(field: String): Map<String, Int> = field.split('\n').mapNotNull { line ->
        val space = line.lastIndexOf(' ')
        if (space < 2 || (line[0] != '<' && line[0] != '>')) return@mapNotNull null
        val count = line.substring(space + 1).toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        line.substring(0, space) to count
    }.toMap()

    fun decode(text: String): List<DictationFix> = text.split('\n').mapNotNull { line ->
        if (line.isEmpty()) return@mapNotNull null
        val fields = line.split('\t')
        if (fields.size != 5 && fields.size != 7) return@mapNotNull null
        val heard = unescape(fields[0])
        val meant = unescape(fields[1])
        val count = fields[2].toIntOrNull() ?: return@mapNotNull null
        val contradictions = fields[3].toIntOrNull() ?: return@mapNotNull null
        val at = fields[4].toLongOrNull() ?: return@mapNotNull null
        if (heard.isBlank() || meant.isBlank() || count < 1 || contradictions < 0) null
        else if (fields.size == 7) DictationFix(heard, meant, count, contradictions, at,
            contexts(unescape(fields[5])), contexts(unescape(fields[6])))
        else DictationFix(heard, meant, count, contradictions, at)
    }

    /** Where [edit] says [fix] was wrong, as the words before and after, or null when it doesn't. */
    private fun contradiction(edit: DictationEdit, fix: DictationFix): Pair<String, String>? {
        val heardKey = DictationText.phraseKey(fix.heard)
        val meantKey = DictationText.phraseKey(fix.meant)
        val heardRun = heardKey.split(' ')
        if (heardKey != meantKey) for (run in edit.keptHeard) {
            val at = runAt(run, heardRun)
            if (at >= 0) return (run.getOrNull(at - 1) ?: "") to (run.getOrNull(at + heardRun.size) ?: "")
        }
        for (pair in edit.pairs) {
            val pairHeard = DictationText.phraseKey(pair.heard)
            val pairInserted = DictationText.phraseKey(pair.inserted)
            val pairMeant = DictationText.phraseKey(pair.meant)
            val extended = DictationText.letters(pair.meant).length > DictationText.letters(fix.meant).length &&
                DictationText.letters(pair.meant).startsWith(DictationText.letters(fix.meant))
            val changedFix = pairHeard == heardKey && pairInserted == meantKey && pair.meant != fix.meant && !extended
            val reversed = pairMeant == heardKey && pairMeant != meantKey &&
                (pairInserted == meantKey || pairHeard == meantKey)
            if (changedFix || reversed) return pair.before to pair.after
        }
        return null
    }

    private fun runAt(run: List<String>, phrase: List<String>): Int {
        if (phrase.isEmpty() || phrase.size > run.size) return -1
        for (start in 0..(run.size - phrase.size)) if (run.subList(start, start + phrase.size) == phrase) return start
        return -1
    }

    /** [map] with one more sighting next to [before] and [after], keeping the [maxContexts] most seen a side. */
    private fun counted(map: Map<String, Int>, before: String, after: String): Map<String, Int> {
        val out = LinkedHashMap(map)
        if (before.isNotEmpty()) out["<$before"] = (out["<$before"] ?: 0) + 1
        if (after.isNotEmpty()) out[">$after"] = (out[">$after"] ?: 0) + 1
        return trimmed(out)
    }

    private fun joined(a: Map<String, Int>, b: Map<String, Int>): Map<String, Int> {
        if (b.isEmpty()) return a
        val out = LinkedHashMap(a)
        for ((key, value) in b) out[key] = (out[key] ?: 0) + value
        return trimmed(out)
    }

    private fun trimmed(map: Map<String, Int>): Map<String, Int> {
        val sides = map.entries.groupBy { it.key.first() }
        if (sides.values.all { it.size <= maxContexts }) return map
        return sides.values.flatMap { side -> side.sortedByDescending { it.value }.take(maxContexts) }
            .associate { it.key to it.value }
    }

    private fun joinedBySpaces(window: List<DictationWord>, text: String) = window.indices.drop(1).all { index ->
        val gap = text.substring(window[index - 1].end, window[index].start)
        gap.isNotEmpty() && gap.all { it == ' ' || it == '\t' }
    }

    /** Not part of a longer token: no joiner right before, and none right after except a sentence-ending
     * period. */
    private fun bounded(start: Int, end: Int, text: String): Boolean {
        if (start > 0 && (text[start - 1] in joiners || DictationText.isMark(text[start - 1]))) return false
        if (end >= text.length) return true
        val next = text[end]
        // A combining mark after the match makes it part of a longer word ("cafe" in "cafe" + U+0301).
        if (next !in joiners && !DictationText.isMark(next)) return true
        if (next != '.') return false
        if (end + 1 >= text.length) return true
        val following = text[end + 1]
        return following.isWhitespace() || following == '.' || following in "\"”’')]"
    }

    private fun matchCase(meant: String, like: String): String {
        val letters = like.filter(Char::isLetter)
        if (letters.length >= 2 && letters == letters.uppercase(Locale.ROOT) && letters != letters.lowercase(Locale.ROOT))
            return meant.uppercase(Locale.ROOT)
        if (meant.any(Char::isUpperCase)) return meant
        val first = like.firstOrNull(Char::isLetter)
        return if (first?.isUpperCase() == true) meant.replaceFirstChar { it.uppercaseChar() } else meant
    }

    fun escape(value: String) = value.replace("\\", "\\\\").replace("\n", "\\n")
        .replace("\t", "\\t").replace("\r", "\\r")

    fun unescape(value: String): String {
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c != '\\' || i + 1 >= value.length) { out.append(c); i++; continue }
            when (value[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                '\\' -> out.append('\\')
                else -> out.append(value[i + 1])
            }
            i += 2
        }
        return out.toString()
    }
}

/** The fixes on this phone: one SharedPreferences string, plus the ids turned off in Settings. */
internal class DictationFixStore(context: Context) {
    private val prefs = context.getSharedPreferences("speech", Context.MODE_PRIVATE)
    private val records get() = DictationFixes.decode(prefs.getString(FIXES, null).orEmpty())

    fun learned() = DictationFixes.learned(records)

    /** Whether this phone keeps any fix at all, learned or still below the threshold. */
    fun hasRecords() = records.isNotEmpty()

    fun disabled(): Set<String> = prefs.getString(DISABLED, null).orEmpty().split('\n')
        .filter(String::isNotEmpty).toSet()

    /** The fixes Hox applies, with the ones turned off in Settings left out. */
    fun active() = DictationFixes.active(learned(), disabled())

    /** Every fix Hox may apply where the words around it agree, learned or seen once. */
    fun usable() = DictationFixes.usable(records, disabled())

    fun record(edit: DictationEdit) {
        val merged = DictationFixes.merge(records, edit, System.currentTimeMillis(), disabled())
        prefs.edit().putString(FIXES, DictationFixes.encode(merged)).apply()
    }

    fun disable(id: String, off: Boolean) {
        val ids = disabled().toMutableSet()
        if (off) ids += id else ids -= id
        val text = ids.joinToString("\n")
        val editor = prefs.edit()
        if (text.isEmpty()) editor.remove(DISABLED) else editor.putString(DISABLED, text)
        editor.apply()
    }

    fun clear() { prefs.edit().remove(FIXES).remove(DISABLED).apply() }

    private companion object {
        const val FIXES = "dictationFixes"
        const val DISABLED = "dictationFixesOff"
    }
}
