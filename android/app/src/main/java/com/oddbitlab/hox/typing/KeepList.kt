package com.oddbitlab.hox.typing

import java.nio.ByteBuffer

/** Words Hox never rewrites (`<lang>.keep`, beside the model): brands, apps, file types, tech terms,
 * first names, slang and SMS spellings, and the other language's everyday words — spellings people
 * type exactly as intended, which space must leave alone instead of re-reading as a common word.
 * One `word` line per entry (never rewritten: no decoder fix, no split, no elision, no context
 * revision), or `word<TAB>c` (also never given a capital from the name-share list alone: ordinary
 * words that share their spelling with a name, "peter" or "nice"). Sorted by the word's UTF-8
 * bytes, memory-mapped and searched in place like `.valid`, so lookup allocates nothing and does
 * not scale with the list. Written and checked by hand; no downloaded data. */
internal class KeepList(private val data: ByteBuffer) {
    /** Whether `word` (lowercase) is never rewritten into another word, split or joined. */
    fun kept(word: String): Boolean = flag(word) != null
    /** Whether `word` (lowercase) also never takes a capital from the name-share list alone. */
    fun neverCapital(word: String): Boolean = flag(word) == true

    /** null when the list doesn't have `word`, false for a plain entry, true with the `c` flag. */
    private fun flag(word: String): Boolean? {
        val key = word.toByteArray(Charsets.UTF_8)
        var lo = 0
        var hi = data.limit()
        while (lo < hi) {
            var at = (lo + hi) ushr 1
            while (at > lo && data.get(at - 1) != NEWLINE) at--
            var end = at
            while (data.get(end) != NEWLINE) end++
            var keyEnd = at
            while (keyEnd < end && data.get(keyEnd) != TAB) keyEnd++
            var cmp = 0
            for (i in 0 until minOf(key.size, keyEnd - at)) {
                cmp = (data.get(at + i).toInt() and 255) - (key[i].toInt() and 255)
                if (cmp != 0) break
            }
            if (cmp == 0) cmp = (keyEnd - at) - key.size
            if (cmp == 0) return keyEnd < end && data.get(keyEnd + 1).toInt() == 'c'.code
            if (cmp < 0) lo = end + 1 else hi = at
        }
        return null
    }

    private companion object {
        const val NEWLINE: Byte = 10
        const val TAB: Byte = 9
    }
}
