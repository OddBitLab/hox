package com.oddbitlab.hox

import android.content.Context
import com.oddbitlab.hox.update.LocalizedChanges
import java.util.Locale

internal enum class ChangeSection(val wire: String) {
    New("New"), Better("Better"), Fixed("Fixed"), Changed("Changed"), Worse("Worse or removed");
    companion object {
        fun named(text: String) = entries.firstOrNull { it.wire == text }
    }
}

/** [other] holds the sections of a coming version that this one has no name for, under the names they came with. */
internal data class ChangelogEntry(val version: String, val sections: Map<ChangeSection, List<String>>,
                                   val other: Map<String, List<String>> = emptyMap()) {
    val empty get() = sections.values.all { it.isEmpty() } && other.values.all { it.isEmpty() }

    /** Whether this entry is the running version's: a suffix after the first "-" (test, preview) is ignored,
     * so "0.3.23-test" finds the "0.3.23" entry. */
    fun matchesVersion(versionName: String) = version.substringBefore('-') == versionName.substringBefore('-')
}

internal fun parseChangelog(text: String): List<ChangelogEntry> {
    val entries = mutableListOf<ChangelogEntry>()
    var version: String? = null
    var section: ChangeSection? = null
    val sections = linkedMapOf<ChangeSection, MutableList<String>>()
    fun finish() {
        version?.let { entries += ChangelogEntry(it, sections.mapValues { (_, lines) -> lines.toList() }) }
        sections.clear()
    }
    text.lines().forEach { raw ->
        val line = raw.trim()
        when {
            line.startsWith("# ") -> {
                finish()
                version = line.removePrefix("# ").trim()
                section = null
            }
            line.startsWith("[") && line.endsWith("]") -> {
                section = ChangeSection.named(line.removeSurrounding("[", "]"))
                section?.let { sections.getOrPut(it) { mutableListOf() } }
            }
            line.startsWith("- ") && section != null -> sections.getOrPut(section!!) { mutableListOf() }.add(line.removePrefix("- ").trim())
        }
    }
    finish()
    return entries.filter { it.version.isNotEmpty() }
}

/** The changes an update brings, as an entry like the bundled ones. */
internal fun comingEntry(version: String, changes: LocalizedChanges,
                         french: Boolean = Locale.getDefault().language == Locale.FRENCH.language): ChangelogEntry {
    val all = if (french) changes.fr else changes.en
    return ChangelogEntry(version,
        ChangeSection.entries.mapNotNull { section -> all[section.wire]?.let { section to it } }.toMap(),
        all.filterKeys { ChangeSection.named(it) == null })
}

internal object Changelog {
    fun load(context: Context): List<ChangelogEntry> {
        val french = Locale.getDefault().language == Locale.FRENCH.language
        val asset = if (french) "changelog/fr.txt" else "changelog/en.txt"
        return runCatching { parseChangelog(context.assets.open(asset).bufferedReader().use { it.readText() }) }
            .getOrDefault(emptyList())
    }
    fun current(context: Context, versionName: String) = load(context).firstOrNull { it.matchesVersion(versionName) }
}

/** The privacy policy asset for the phone's language, picked the way [Changelog.load] picks the changelog. */
internal fun privacyPolicyAsset() =
    if (Locale.getDefault().language == Locale.FRENCH.language) "privacy-policy-fr.txt" else "privacy-policy.txt"

internal class WhatsNewStore(context: Context) {
    private val prefs = context.getSharedPreferences("whatsNew", Context.MODE_PRIVATE)
    fun noteCurrent(versionCode: Long) = prefs.edit().putLong("seenVersionCode", versionCode).apply()
    fun shouldShow(versionCode: Long): Boolean {
        val seen = prefs.getLong("seenVersionCode", -1L)
        if (seen == versionCode) return false
        val shown = prefs.getLong("shownVersionCode", -1L) == versionCode
        prefs.edit().putLong("seenVersionCode", versionCode).putLong("shownVersionCode", versionCode).apply()
        return !shown
    }
    /** The card's Got it action; a dismissal is not read anywhere, so it stores nothing. */
    fun dismiss() = Unit
}

/** The What's New card's decision, in the order that matters: the entry check comes first, so a version
 * whose entry is missing is not marked shown and can still show its card once an entry exists. */
internal fun whatsNewShown(store: WhatsNewStore, versionCode: Long, hasEntry: Boolean): Boolean =
    hasEntry && store.shouldShow(versionCode)
