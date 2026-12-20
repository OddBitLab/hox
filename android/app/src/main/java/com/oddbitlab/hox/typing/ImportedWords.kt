package com.oddbitlab.hox.typing

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream
import com.oddbitlab.hox.words.Json
import com.oddbitlab.hox.words.JsonRefusal
import com.oddbitlab.hox.words.StrictJson

/** The removed word-list import's parsing and merging, pinned by its test: another keyboard's export (SwiftKey's
 * data portal, View data › Export all, gives a ZIP whose `services/sync_words.json` holds `{"terms": [...]}`,
 * or any plain list of words) read into single words (letters and apostrophes, 2 to [TypingWord.MAX_LENGTH]
 * letters; numbers, addresses, links and phrases are left out) and merged. No screen offers the import or
 * reads the saved list any more, and the storage cleanup removes the leftover file. */
internal object ImportedWords {
    /** The most a file (or a ZIP's word list) may be. */
    const val MAX_BYTES = 16 * 1024 * 1024
    /** The most words Hox keeps. */
    const val LIMIT = 50_000

    /** What one import did: words new to Hox, words it already had, and new words left out because the
     * list was full. */
    data class Result(val words: List<String>, val added: Int, val already: Int, val full: Int)

    /** The words in a SwiftKey export: its ZIP, its JSON, or a plain list. Null when the file holds none
     * Hox can read (an empty list, a ZIP without `sync_words.json`, malformed JSON). */
    fun parse(bytes: ByteArray): List<String>? = if (isZip(bytes)) zip(bytes) else text(bytes)

    private fun isZip(bytes: ByteArray) = bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /** A file's words read as JSON or plain text, never as a ZIP: a ZIP inside one holds no words. */
    private fun text(bytes: ByteArray): List<String>? {
        if (isZip(bytes)) return null
        val text = bytes.decodeToString().removePrefix("\uFEFF")
        val first = text.firstOrNull { !it.isWhitespace() }
        val words = if (first == '{' || first == '[') json(text) ?: return null else plain(text)
        return words.takeIf { it.isNotEmpty() }
    }

    private fun zip(bytes: ByteArray): List<String>? {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: return null
                if (entry.isDirectory || !entry.name.substringAfterLast('/').equals("sync_words.json", ignoreCase = true)) continue
                return text(bounded(zip) ?: return null)
            }
        }
    }

    /** All of [input], or null past [MAX_BYTES]. */
    internal fun bounded(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            if (out.size() + count > MAX_BYTES) return null
            out.write(buffer, 0, count)
        }
    }

    private fun json(text: String): List<String>? {
        val value = try { StrictJson.parse(text, maxDepth = 4) } catch (_: JsonRefusal) { return null }
        val terms = when (value) {
            is Json.Obj -> value.members["terms"] as? Json.Arr ?: return null
            is Json.Arr -> value
            else -> return null
        }
        return terms.items.mapNotNull { (it as? Json.Str)?.value?.trim()?.let { s -> word(s) } }
    }

    // A list's other columns (counts, dates) are not words, so whatever splits them apart doesn't matter.
    private fun plain(text: String) = text.split(Regex("[\\s,;]+")).mapNotNull { word(it) }

    /** The word as Hox keeps it (a curly apostrophe made straight), or null when it isn't a single word. */
    fun word(text: String): String? {
        val w = text.replace('\u2019', '\'')
        if (w.length !in 2..TypingWord.MAX_LENGTH || w.any { !it.isLetter() && it != '\'' }) return null
        return w.takeIf { it.count(Char::isLetter) >= 2 }
    }

    /** [incoming] added to [existing], which stays as it is: one copy of each word whatever its case, a
     * lowercase spelling preferred among the new ones (so learned sentence starts don't force capitals),
     * up to [LIMIT]. */
    fun merge(existing: List<String>, incoming: List<String>): Result {
        val have = existing.mapTo(HashSet()) { it.lowercase() }
        val chosen = LinkedHashMap<String, String>()
        for (w in incoming) {
            val lower = w.lowercase()
            if (lower in have) continue
            val before = chosen[lower]
            if (before == null || (w == lower && before != lower)) chosen[lower] = w
        }
        val already = incoming.map { it.lowercase() }.distinct().count { it in have }
        val room = (LIMIT - existing.size).coerceAtLeast(0)
        val added = chosen.values.take(room)
        return Result(existing + added, added.size, already, chosen.size - added.size)
    }

    private data class Cached(val path: String, val lastModified: Long, val length: Long, val words: List<String>)
    private var cached: Cached? = null

    /** The imported words, one per line; none when the file can't be read.
     * Memoized by `(lastModified, length)` so learning a personal word doesn't re-parse 50,000 lines. */
    @Synchronized internal fun read(file: File): List<String> = try {
        if (!file.isFile) {
            if (cached?.path == file.path) cached = null
            emptyList()
        } else {
            val lastModified = file.lastModified()
            val length = file.length()
            val hit = cached
            if (hit != null && hit.path == file.path && hit.lastModified == lastModified && hit.length == length) {
                hit.words
            } else {
                val words = file.useLines { lines -> lines.mapNotNull(::word).take(LIMIT).toList() }
                cached = Cached(file.path, lastModified, length, words)
                words
            }
        }
    } catch (_: Exception) { emptyList() }
}
