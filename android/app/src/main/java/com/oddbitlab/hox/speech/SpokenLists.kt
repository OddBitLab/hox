package com.oddbitlab.hox.speech

import java.text.Normalizer
import java.util.Locale

/** Dictated lists and line breaks as lines, in English, Spanish and French; other languages stay as said.
 * Mirrors iOS SpokenLists: runs inside a style, after its fillers and before its punctuation.
 * - "new line", "new paragraph" ("nueva línea", "nuevo párrafo", "salto de línea") become line
 *   breaks, never at the start, after "a", "the", "una", … or before "of", "is", "de", … .
 * - "first … second …", "number one … number two …", "one, … two, …" become "1. …" lines when
 *   the markers count up from one, every marker starts a clause and no item is empty;
 *   "finally" ends a list of two or more.
 * - "bullet", "next item", "dash" ("viñeta", "guion") said twice or more become "- …" lines.
 * - Text before the list is its own line, given a colon unless it ends a sentence; the last item
 *   ends at its first sentence and what follows is its own line. */
internal object SpokenLists {
    fun format(text: String, language: String?): String {
        val table = Table.forLanguage(language) ?: return text
        return if (text.isEmpty()) text else listing(breaking(text, table), table)
    }

    /** True when [line] is solely a greeting or sign-off (e.g. "Bonjour Marc", "Best regards")
     * with no sentence-ending mark and no verb- or clause-like continuation. */
    fun isGreetingOrSignOff(line: String, language: String?): Boolean {
        val greetings = Table.forLanguage(language)?.greetings ?: return false
        val tokens = tokenize(line)
        val start = tokens.indexOfFirst { it.isWord }
        if (start != 0) return false
        val match = matchGreetingPrefix(tokens, greetings) ?: return false
        val (phrase, afterPrefix) = match
        var extra = 0
        var lowercaseNames = 0
        var prevWord = ""
        var prevRaw = ""
        var i = afterPrefix
        while (i < tokens.size) {
            val token = tokens[i]
            if (!token.isWord) {
                val sep = token.text
                if (sep.any { !hspace(it) && it !in ",-–" && !(it == '.' && prevWord in greetings.honorifics) }) return false
                i++
                continue
            }
            extra++
            if (extra > greetings.maxExtraWords) return false
            val folded = token.folded
            val rawLower = Normalizer.normalize(token.text.lowercase(Locale.ROOT), Normalizer.Form.NFC)
            val nextWord = (i + 1 until tokens.size).firstOrNull { tokens[it].isWord }?.let { tokens[it].folded }
            val afterFrenchA = prevRaw == "à"
            if (rawLower == "à") { if (nextWord !in greetings.frenchAPrepositionRecipients) return false }
            else if (folded in greetings.frenchAfterAOnly) { if (!afterFrenchA) return false }
            else if (folded in greetings.blocked) return false
            if (folded in greetings.blockedLowercaseOnly && token.text.firstOrNull()?.isUpperCase() != true) return false
            if (greetings.blockedPrefixes.any { folded.startsWith(it) }) return false
            if (greetings.blockedSuffixes.any { folded.endsWith(it) }) return false
            val recipientGrammar = rawLower == "à" || afterFrenchA || folded in greetings.honorifics ||
                folded in greetings.lowercaseRecipients
            if (!recipientGrammar && token.text.firstOrNull()?.isUpperCase() != true) {
                // "hi tom", "dear hiring manager": a name or a role heard in lowercase, right after the greeting.
                lowercaseNames++
                if (lowercaseNames > (greetings.lowercaseNames[phrase] ?: 0) || !token.text.all(Char::isLetter) ||
                    !tokens[i - 1].text.all { hspace(it) || it == '.' }) return false
            }
            prevWord = folded; prevRaw = rawLower; i++
        }
        if (extra == 0 && phrase in greetings.needsRecipient) return false
        if (extra > 0 && phrase in greetings.aloneOnly) return false
        if (extra > 0 && prevWord in trailingConjunctions) return false
        return true
    }

    private val trailingConjunctions = setOf("et", "and", "or")

    private fun matchGreetingPrefix(tokens: List<Token>, greetings: Greetings): Pair<List<String>, Int>? {
        for (phrase in greetings.phrases) {
            val allowComma = phrase in greetings.commaPhrases
            var p = 0
            var matched = true
            for ((n, word) in phrase.withIndex()) {
                if (n > 0) {
                    if (p >= tokens.size || tokens[p].isWord) { matched = false; break }
                    val sep = tokens[p].text
                    val validSep = if (allowComma) sep.all { hspace(it) || it == ',' } && sep.count { it == ',' } <= 1
                    else sep.all(::hspace)
                    if (!validSep) { matched = false; break }
                    p++
                }
                if (p >= tokens.size || !tokens[p].isWord || tokens[p].folded != word) { matched = false; break }
                p++
            }
            if (matched) return phrase to p
        }
        return null
    }

    private class Token(val text: String, val isWord: Boolean, val folded: String)

    private val marks = Regex("\\p{M}+")
    /** Lowercased, accents and "ñ" folded: "Viñeta" reads "vineta". */
    private fun fold(s: String) = marks.replace(
        Normalizer.normalize(s.lowercase(Locale.ROOT).replace('’', '\''), Normalizer.Form.NFD), ""
    )
    private fun letterOrNumber(cp: Int) = Character.isLetter(cp) || Character.getType(cp).toByte().let {
        it == Character.DECIMAL_DIGIT_NUMBER || it == Character.LETTER_NUMBER || it == Character.OTHER_NUMBER
    }
    private fun isMark(cp: Int) = Character.getType(cp).toByte().let {
        it == Character.NON_SPACING_MARK || it == Character.ENCLOSING_MARK || it == Character.COMBINING_SPACING_MARK
    }
    private fun hspace(c: Char) = c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    /** Alternating words (letters, digits, apostrophes) and the separators between them. Combining
     * marks stay with the character before them, as in a Swift Character. */
    private fun tokenize(text: String): List<Token> {
        val tokens = mutableListOf<Token>()
        val current = StringBuilder()
        var currentIsWord: Boolean? = null
        fun flush() {
            val isWord = currentIsWord ?: return
            val s = current.toString()
            tokens += Token(s, isWord, if (isWord) fold(s) else s)
        }
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isWord = currentIsWord?.takeIf { isMark(cp) } ?: (letterOrNumber(cp) || cp == '\''.code || cp == '’'.code)
            if (currentIsWord != isWord) { flush(); current.setLength(0); currentIsWord = isWord }
            current.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        flush()
        return tokens
    }

    private fun joined(tokens: List<Token>, from: Int, to: Int = tokens.size) =
        tokens.subList(from, to).joinToString("") { it.text }

    /** Marks that end a clause, so a marker after them starts one. */
    private const val boundaries = ".,;:!?…—–\n(¿¡"

    private fun small(digits: String) =
        if (digits.length in 1..2 && digits.all { it in '0'..'9' }) digits.toInt().takeIf { it in 1..20 } else null

    private class Words(val tokens: List<Token>, val table: Table) {
        fun isWord(i: Int) = i in tokens.indices && tokens[i].isWord
        fun spacesOnly(i: Int) = i in tokens.indices && !tokens[i].isWord && tokens[i].text.all(::hspace)

        /** Where the words said one after another (spaces between) from "at" end. */
        fun phrase(words: List<String>, at: Int): Int? {
            var p = at
            for ((n, word) in words.withIndex()) {
                if (n > 0) { if (!spacesOnly(p)) return null; p++ }
                if (!isWord(p) || tokens[p].folded != word) return null
                p++
            }
            return p
        }
        fun nextWord(end: Int) = if (spacesOnly(end) && isWord(end + 1)) tokens[end + 1].folded else null
        fun nextTokenLooseIndex(end: Int): Int? {
            var p = end
            while (p < tokens.size && !tokens[p].isWord) p++
            return if (p < tokens.size) p else null
        }
        fun nextTokenLoose(end: Int) = nextTokenLooseIndex(end)?.let { tokens[it] }
        fun nextWordLoose(end: Int) = nextTokenLoose(end)?.folded
        fun previousWord(i: Int) = if (i >= 2 && spacesOnly(i - 1) && isWord(i - 2)) tokens[i - 2].folded else null

        /** The word before a phrase in the same clause, looking across commas but never across a sentence or colon. */
        fun previousTokenLoose(i: Int): Token? {
            var p = i - 1
            while (p >= 0) {
                val token = tokens[p]
                if (token.isWord) return token
                if (token.text.any { it in ".!?…\n:" }) return null
                p--
            }
            return null
        }

        /** A comma or colon after a spoken number or bullet, then a space: the pause that makes it a marker. */
        fun separatedListMark(end: Int): Boolean {
            val sep = separator(end)
            val (mark, index) = markerMark(end) ?: return false
            if (mark != ',' && mark != ':') return false
            return sep.getOrNull(index + 1)?.let { it.isWhitespace() || hspace(it) } == true
        }

        /** A digit touching a decimal separator on either side, as in "1,5" or "1.5". */
        fun decimalDigit(i: Int): Boolean {
            if (!isWord(i) || !tokens[i].folded.all { it in '0'..'9' }) return false
            fun digits(at: Int) = isWord(at) && tokens[at].folded.all { it in '0'..'9' }
            val before = i >= 2 && !tokens[i - 1].isWord && tokens[i - 1].text in listOf(".", ",") && digits(i - 2)
            val after = i + 2 < tokens.size && !tokens[i + 1].isWord && tokens[i + 1].text in listOf(".", ",") && digits(i + 2)
            return before || after
        }

        /** The text's start, after a mark or a line break, or after connectors ("and then") that start one. */
        fun startsClause(i: Int): Boolean {
            var p = i
            while (p >= 2) {
                if (tokens[p - 1].text.any { it in boundaries }) return true
                val word = tokens[p - 2].folded
                if (word !in table.connectors && word !in table.leadingConnectors) return false
                p -= 2
            }
            return true
        }
        fun separator(end: Int) = if (end in tokens.indices && !tokens[end].isWord) tokens[end].text else ""
        /** First marker mark after "end" and its offset; French also allows horizontal space before ":". */
        fun markerMark(end: Int): Pair<Char, Int>? {
            val sep = separator(end)
            val first = sep.firstOrNull() ?: return null
            if (table.spacedColon && hspace(first)) {
                val colon = sep.indexOfFirst { !hspace(it) }
                if (colon >= 0 && sep[colon] == ':') return ':' to colon
            }
            return first to 0
        }
        fun number(i: Int) = if (!isWord(i)) null else tokens[i].folded.let { table.cardinals[it] ?: small(it) }
    }

    private fun Set<String>.has(word: String?) = word != null && word in this

    private class QuoteState {
        private var guillemets = 0
        private var curly = 0
        private var straight = false
        val inQuotes get() = guillemets > 0 || curly > 0 || straight
        fun scan(text: String) {
            for (c in text) when (c) {
                '«' -> guillemets++
                '»' -> guillemets = maxOf(0, guillemets - 1)
                '“' -> curly++
                '”' -> curly = maxOf(0, curly - 1)
                '"' -> straight = !straight
            }
        }
    }

    private fun breaking(text: String, table: Table): String {
        val words = Words(tokenize(text), table)
        val tokens = words.tokens
        val out = StringBuilder()
        var i = 0
        var sawWord = false
        val quotes = QuoteState()
        while (i < tokens.size) {
            val inQuotes = table.quoteBreakGuard && quotes.inQuotes
            val afterColon = table.colonBreakGuard && i > 0 && tokens[i - 1].text.trimEnd(::hspace).endsWith(':')
            val lineBreak = if (tokens[i].isWord && !inQuotes) lineBreak(i, words, sawWord, afterColon) else null
            if (lineBreak != null) {
                if (lineBreak.colon) {
                    // "La liste deux points à la ligne": the break proves that the two points are the mark.
                    val name = out.lastIndexOf("points").let { out.lastIndexOf(" ", (it - 2).coerceAtLeast(0)) }
                    if (name > 0) { out.setLength(name); out.append(':') }
                }
                if (lineBreak.isolated && !sawWord) out.setLength(0)
                else while (out.isNotEmpty() && (hspace(out.last()) || out.last() in ",;")) out.setLength(out.length - 1)
                out.append(lineBreak.breaks)
                i = lineBreak.end
                if (i < tokens.size && !tokens[i].isWord) {
                    val tail = tokens[i++].text.dropWhile {
                        hspace(it) || it in ",.;:" || (lineBreak.isolated && it in "!?")
                    }
                    quotes.scan(tail)
                    out.append(tail)
                }
                continue
            }
            val token = tokens[i++]
            sawWord = sawWord || token.isWord
            if (!token.isWord) quotes.scan(token.text)
            out.append(token.text)
        }
        return out.toString()
    }

    private class LineBreak(val breaks: String, val end: Int, val isolated: Boolean = false, val colon: Boolean = false)

    private const val ISOLATED_MARKS = ",.!?;"
    private val SAID_ALONE = setOf("new line", "new paragraph", "nouvelle ligne", "nouveau paragraphe")

    private fun lineBreak(i: Int, words: Words, sawWord: Boolean, afterColon: Boolean): LineBreak? {
        for ((phrase, breaks) in words.table.breaks) {
            val end = words.phrase(phrase, i) ?: continue
            if (afterColon && !words.separator(end).trimStart(::hspace).startsWith(',')) return null
            val previous = words.previousWord(i)
            if (words.table.determiners.has(previous) || words.table.breakWordBlockers.has(previous)) return null
            // "The second new line" is a noun; "First new line second new line" gives two commands.
            if (words.table.breakOrdinals.has(previous) && words.table.determiners.has(words.previousWord(i - 2))) return null
            val objectWord = words.previousTokenLoose(i)?.folded
            if (words.table.breakObjectBlockers.has(objectWord) ||
                words.table.breakObjectBlockers.has(objectWord?.substringAfterLast('\''))) return null
            if (words.table.breakFollowers.has(words.nextWord(end))) return null
            // Said alone, the English and French commands are the break itself; a question stays words.
            if (!sawWord && phrase.joinToString(" ") in SAID_ALONE &&
                (end until words.tokens.size).none { words.tokens[it].isWord || '?' in words.tokens[it].text })
                return LineBreak(breaks, end, isolated = true)
            // At the text start the words stay unless a later break command proves this is a command
            // too, not a noun phrase ("new line character"); an honored start command emits nothing,
            // never a leading blank line.
            if (!sawWord && !laterBreakCommand(words, end)) return null
            return LineBreak(if (sawWord) breaks else "", end)
        }
        for ((phrase, breaks) in words.table.isolatedBreaks) {
            val end = words.phrase(phrase, i) ?: continue
            val wholeText = !sawWord && (end until words.tokens.size).none { words.tokens[it].isWord }
            val beforeMark = i > 0 && !words.tokens[i - 1].isWord &&
                words.tokens[i - 1].text.trimEnd(::hspace).lastOrNull()?.let { it in ISOLATED_MARKS } == true
            val afterMark = end < words.tokens.size && !words.tokens[end].isWord &&
                words.tokens[end].text.trimStart(::hspace).firstOrNull()?.let { it in ISOLATED_MARKS } == true
            val nounUse = beforeMark && words.table.isolatedBreakBlockers.has(words.previousTokenLoose(i)?.folded)
            if (!nounUse && (wholeText || (beforeMark && afterMark))) return LineBreak(breaks, end, isolated = true)
            if (afterMarkName(i, end, words)) return LineBreak(breaks, end, colon = words.previousWord(i) == "points")
        }
        return null
    }

    /** Whether a break command follows [end] that the mid-text guards accept, proving a start
     * command is a command too and not the start of a noun phrase. Quoted phrases never count,
     * exactly as the mid-text pass skips them. */
    private fun laterBreakCommand(words: Words, end: Int): Boolean {
        val quotes = QuoteState()
        for (j in end until words.tokens.size) {
            val token = words.tokens[j]
            if (!token.isWord) { quotes.scan(token.text); continue }
            if (words.table.quoteBreakGuard && quotes.inQuotes) continue
            if (lineBreak(j, words, sawWord = true, afterColon = false) != null) return true
        }
        return false
    }

    /** "La liste deux points à la ligne du pain": a break right after a spoken mark's name. */
    private fun afterMarkName(i: Int, end: Int, w: Words): Boolean {
        val name = w.previousWord(i) ?: return false
        if (!w.table.breakAfterMarks.has(name)) return false
        val words = if (name == "virgule" && w.previousWord(i - 2) != "point") 1 else 2
        val start = i - 2 * words
        if (words == 2 && w.previousWord(i - 2) !in setOf("deux", "point")) return false
        val before = w.previousWord(start) ?: return false
        if (w.table.determiners.has(before)) return false
        val next = w.nextWord(end) ?: return true
        // "du pain" opens an item; a number or "suivante" names the line.
        return next.none(Char::isDigit) && !w.table.isolatedBreakFollowers.has(next)
    }

    private const val ORDINAL = "ordinal"
    private const val CARDINAL = "cardinal"
    private const val BULLET = "bullet"

    /** "value" is the item's number, 0 for "finally"; "family" is also "keyword <word>".
     * [separated] records a comma/colon-plus-space after the marker; [kind] is a bullet's folded phrase. */
    private class Marker(
        val family: String,
        val value: Int,
        val start: Int,
        val end: Int,
        val separated: Boolean = false,
        val kind: String = "",
        val strict: Boolean = false,
    )

    private fun markers(words: Words): List<Marker> {
        val found = mutableListOf<Marker>()
        val quotes = QuoteState()
        var i = 0
        while (i < words.tokens.size) {
            val token = words.tokens[i]
            if (!token.isWord) { quotes.scan(token.text); i++; continue }
            if (words.table.quoteBreakGuard && quotes.inQuotes) { i++; continue }
            val marker = marker(i, words)
            if (marker != null) {
                found += marker
                for (j in i until marker.end) if (!words.tokens[j].isWord) quotes.scan(words.tokens[j].text)
                i = marker.end
            } else i++
        }
        return found
    }

    private fun sentenceEndBefore(i: Int, w: Words): Boolean {
        if (i == 0 || w.tokens[i - 1].isWord) return false
        val separator = w.tokens[i - 1].text
        return '\n' in separator || separator.any { it in ".!?…" }
    }

    private fun marker(i: Int, w: Words): Marker? {
        val t = w.table
        val word = w.tokens[i].folded
        if (t.markerPreceders.has(w.previousTokenLoose(i)?.folded)) return null
        for ((phrase, needsMark) in t.finals) {
            val end = w.phrase(phrase, i) ?: continue
            if (!w.startsClause(i)) continue
            val follower = w.nextWordLoose(end)
            val guarded = t.guardedFinals.isEmpty() || (phrase.size == 1 && phrase[0] in t.guardedFinals)
            if ((guarded || sentenceEndBefore(i, w)) && t.finalFollowers.has(follower)) continue
            val after = w.separator(end)
            if (needsMark && !after.startsWith(",") && !after.startsWith(":")) continue
            return Marker(ORDINAL, 0, i, end)
        }
        for ((phrase, value) in t.ordinalPhrases) {
            val end = w.phrase(phrase, i) ?: continue
            if (!w.startsClause(i)) continue
            if (t.genitiveFollowerGuard && phrase.firstOrNull() != "en" && isGenitive(w.nextWord(end))) continue
            // "Premier point important : le délai." modifies "point" before the colon rather than marking an item.
            if (phrase.lastOrNull() == "point" && modifiedBeforeColon(end, w)) continue
            return Marker(ORDINAL, value, i, end)
        }
        if (word in t.keywords && w.spacesOnly(i + 1) && w.startsClause(i)) {
            val number = if (w.isWord(i + 2) && !w.decimalDigit(i + 2)) {
                t.keywordNumbers[w.tokens[i + 2].folded] ?: w.number(i + 2)
            } else null
            number?.let {
                val end = i + 3
                if (t.genitiveFollowerGuard && isGenitive(w.nextWord(end))) return null
                return Marker("keyword $word", it, i, end, separated = w.separatedListMark(end))
            }
        }
        for ((phrase, strict) in t.bullets) {
            val end = w.phrase(phrase, i) ?: continue
            if (t.bulletDeterminerGuard && t.determiners.has(w.previousTokenLoose(i)?.folded)) return null
            if (!w.startsClause(i) && (strict || t.determiners.has(w.previousTokenLoose(i)?.folded))) return null
            if (t.bulletFollowers.has(w.nextWord(end))) return null
            return Marker(BULLET, 1, i, end, separated = w.separatedListMark(end), kind = phrase.joinToString(" "),
                strict = strict)
        }
        val ordinal = t.ordinal(word)
        val allowed = word in t.freeOrdinals || w.startsClause(i)
        val mark = w.markerMark(i + 1)?.first
        if (ordinal != null && allowed && (word !in t.markedOrdinals || mark == ',' || mark == ':')) {
            if (t.digitOrdinalDeterminers.isNotEmpty() && word !in t.ordinals && mark != ',' && mark != ':' &&
                !t.digitOrdinalDeterminers.has(w.nextWord(i + 1))) return null
            if (t.genitiveFollowerGuard && word !in t.freeOrdinals && isGenitive(w.nextWord(i + 1))) return null
            if (t.ofAll.isNotEmpty() && w.spacesOnly(i + 1) && w.phrase(t.ofAll, i + 2) != null) {
                return Marker(ORDINAL, ordinal, i, i + 1 + 2 * t.ofAll.size)
            }
            if (t.ordinalFollowers.has(w.nextWord(i + 1))) return null
            return Marker(ORDINAL, ordinal, i, i + 1)
        }
        val number = w.number(i)
        if (number != null && w.startsClause(i) && !w.decimalDigit(i)) {
            // A bare number counts only with its mark and a space after: "one, eggs", never "1:30" or "1.5".
            val separator = w.separator(i + 1)
            val (markChar, markIdx) = w.markerMark(i + 1) ?: return null
            val spaced = separator.getOrNull(markIdx + 1)?.let { it.isWhitespace() || hspace(it) } ?: (i + 2 >= w.tokens.size)
            if (markChar in ",:.)" && spaced) {
                return Marker(CARDINAL, number, i, i + 1, separated = markChar in ",:")
            }
        }
        return null
    }

    private fun isGenitive(word: String?) =
        word != null && (word == "du" || word == "de" || word == "des" || word.startsWith("d'"))

    private fun modifiedBeforeColon(end: Int, w: Words): Boolean {
        val firstMark = w.markerMark(end)?.first
        if (firstMark == ',' || firstMark == ':') return false
        var pos = end
        repeat(2) {
            if (!w.spacesOnly(pos) || !w.isWord(pos + 1)) return false
            pos += 2
            if (w.markerMark(pos)?.first == ':') return true
        }
        return false
    }

    /** Numbered runs counting up from 1, and two bullets or more. */
    private fun lists(markers: List<Marker>, w: Words): List<List<Marker>> {
        val runs = mutableListOf<List<Marker>>()
        for ((position, first) in markers.withIndex()) {
            if (first.family == BULLET) {
                val run = markers.drop(position).filter { it.family == BULLET }
                if (run.size >= 2 && validRun(run, w)) runs += run
                continue
            }
            if (first.value != 1) continue
            val run = mutableListOf(first)
            for (marker in markers.drop(position + 1)) {
                if (marker.family != first.family) continue
                if (marker.value == run.size + 1) run += marker
                else if (marker.value == 0 && run.size >= 2) {
                    if (w.table.finalsMustContinue && hasInterveningSentenceOrParagraph(run.last().end, marker.start, w)) break
                    run += marker; break
                }
            }
            if (run.size >= 2 && validRun(run, w)) runs += run
        }
        return runs
    }

    private fun validRun(run: List<Marker>, w: Words): Boolean {
        val first = run.first()
        if (first.family == BULLET) return validBulletRun(run, w)
        val implicitFirstPause = first.family == ORDINAL && w.tokens[first.start].folded in w.table.freeOrdinals
        if (!w.startsClause(first.start) && !implicitFirstPause) return false
        for (marker in run.drop(1)) {
            if (!w.startsClause(marker.start) && marker.family != ORDINAL) return false
        }
        val counted = first.family == CARDINAL || first.family.startsWith("keyword ")
        if (counted && run.size < 3 && run.any { !it.separated }) return false
        return true
    }

    private fun validBulletRun(run: List<Marker>, w: Words): Boolean {
        if (run.any { !bulletContext(it, w) }) return false
        // A marker said at every clause start is a list, introduced or not ("Puce ferme la porte, puce …").
        if (run.all { w.startsClause(it.start) }) return true
        val first = run.first()
        val atStart = (0 until first.start).none { w.tokens[it].isWord }
        val before = if (first.start > 0 && !w.tokens[first.start - 1].isWord) w.tokens[first.start - 1].text else ""
        val afterColon = ':' in before
        val after = w.separator(first.end)
        val introduced = (0 until first.start).any { w.tokens[it].isWord } &&
            before.any { it in ",;" } && after.any { it in ",;:" }
        val implicitIntroduction = !first.strict && before.isNotEmpty() && before.all(::hspace) &&
            after.isNotEmpty() && after.all(::hspace)
        return atStart || afterColon || introduced || implicitIntroduction
    }

    private fun bulletContext(marker: Marker, w: Words): Boolean {
        val previous = w.previousTokenLoose(marker.start)
        if (marker.kind == "point suivant" && previous?.folded?.let { w.table.ordinal(it) != null } == true) return false
        // "Bullet-proof" is one compound, not a marker followed by an item.
        if (marker.kind.endsWith("bullet")) {
            val separator = w.separator(marker.end).trimStart { it.isWhitespace() || hspace(it) }
            val next = w.nextTokenLoose(marker.end)?.folded
            if (separator.firstOrNull()?.let { it in "-–—" } == true &&
                next?.let { it in w.table.bulletFollowers } == true) return false
        }
        if (marker.kind == "puce" && barePuceNounUse(marker, w)) return false
        if (marker.kind == "tiret") {
            val next = w.nextTokenLoose(marker.end)
            if (previous?.text?.firstOrNull()?.isUpperCase() == true &&
                next?.text?.firstOrNull()?.isUpperCase() == true) return false
        }
        return true
    }

    /** Bare "puce" is a spoken bullet before a determiner, an infinitive, a command or a question;
     * before a noun, an adjective, a capital or a name's comma it is the noun or a nickname. */
    private fun barePuceNounUse(marker: Marker, w: Words): Boolean {
        val next = w.nextTokenLoose(marker.end) ?: return false
        val word = next.folded
        val itemStart = word in w.table.bulletItemOpeners ||
            (word.length > 3 && (word.endsWith("er") || word.endsWith("ir") || word.endsWith("re")))
        // A comma right after "puce" opens a nickname ("Puce, viens manger"), unless the item is clear.
        if (w.separator(marker.end).trimStart { it.isWhitespace() || hspace(it) }.startsWith(",")) return !itemStart
        if (itemStart) return false
        if (next.text.firstOrNull()?.isUpperCase() == true) return true
        return !barePuceCommand(next, marker.end, w)
    }

    /** A command after bare "puce": a known imperative ("ferme la porte") or one with an article object. */
    private fun barePuceCommand(next: Token, end: Int, w: Words): Boolean {
        val word = next.folded
        val negated = word.removePrefix("n'")
        if (negated != word && negated in w.table.bulletCommandStarts) return true
        if (word in w.table.determiners) return false
        if (word in w.table.bulletCommandStarts) return true
        if (looksAdjective(word)) return false
        val at = w.nextTokenLooseIndex(end) ?: return false
        val objectWord = w.nextTokenLoose(at + 1)?.folded ?: return false
        return objectWord in objectArticles
    }

    private val adjectiveSuffixes = listOf("ique", "iques", "euse", "euses", "eux", "if", "ifs", "ive", "ives",
        "aire", "aires", "el", "els", "elle", "elles", "al", "als", "ale", "ales", "aux", "ien", "iens", "ienne",
        "iennes", "ais", "aise", "aises", "ois", "oise", "oises", "able", "ables", "ible", "ibles", "ant", "ants",
        "ante", "antes", "ent", "ents", "ente", "entes")
    private fun looksAdjective(word: String) = adjectiveSuffixes.any { word.endsWith(it) }

    private val objectArticles = words("le la les l un une mon ma mes ton ta tes son sa ses notre nos votre vos " +
        "leur leurs ce cet cette ces")

    /** True if a blank line or a full sentence stands between the last item marker and a final marker. */
    private fun hasInterveningSentenceOrParagraph(from: Int, to: Int, w: Words): Boolean {
        val tokens = w.tokens
        var sawWord = false
        var endedItem = false
        for (i in from until to) {
            if (tokens[i].isWord) {
                if (endedItem) return true
                sawWord = true
                continue
            }
            if (!sawWord) continue
            val separator = tokens[i].text
            if (separator.count { it == '\n' } >= 2) return true
            if ('\n' in separator || endsSentence(separator, tokens[i - 1].folded, w.table, tokens.getOrNull(i + 1))) endedItem = true
        }
        return false
    }

    private fun listing(text: String, table: Table): String {
        val words = Words(tokenize(text), table)
        // A run with an empty item ("one, two, three, go") is no list; a later one may be.
        for (run in lists(markers(words), words)) format(run, words)?.let { return it }
        return text
    }

    private fun format(run: List<Marker>, w: Words): String? {
        val tokens = w.tokens
        val table = w.table
        val last = run.last()

        // The last item ends at its first sentence (or line); what follows is its own line.
        var itemsEnd = tokens.size
        var tailBreak = "\n"
        var sawWord = false
        for (i in last.end until tokens.size) {
            if (tokens[i].isWord) { sawWord = true; continue }
            if (!sawWord || i + 1 >= tokens.size) continue
            val separator = tokens[i].text
            if ('\n' in separator || endsSentence(separator, tokens[i - 1].folded, table, tokens.getOrNull(i + 1))) {
                itemsEnd = i
                tailBreak = if (separator.count { it == '\n' } >= 2) "\n\n" else "\n"
                break
            }
        }

        var tailLeftover = ""
        val items = run.mapIndexed { n, marker ->
            var raw = joined(tokens, marker.end, if (n + 1 < run.size) run[n + 1].start else itemsEnd)
            // The last item keeps its sentence's mark ("?", "!") and any closing "»" but not what follows.
            if (n + 1 == run.size && itemsEnd < tokens.size) {
                val sep = tokens[itemsEnd].text
                val keepEnd = keptItemMark(sep)
                raw += sep.substring(0, keepEnd)
                tailLeftover = sep.substring(keepEnd).trimStart { it.isWhitespace() || hspace(it) }
            }
            cleanItem(raw, table, stripLeading = n + 1 < run.size).ifEmpty { return null }
                .also {
                    if (fold(it.substringAfterLast(' ')) in table.unfinished) return null
                    if (firstWord(it) in table.unfinishedItemStarts) return null
                    val counted = run[0].family == CARDINAL || run[0].family.startsWith("keyword ")
                    if (counted && countedItemClauseLike(it, table)) return null
                }
        }

        val output = StringBuilder()
        val leadIn = joined(tokens, 0, run[0].start)
        val leadTrimmed = leadIn.trimEnd(' ', '\t')
        if (leadTrimmed.endsWith("\n")) output.append(leadTrimmed)
        else {
            val leadInitialMark = leadIn.trimEnd { it.isWhitespace() || hspace(it) }
                .let { it.isNotEmpty() && !letterOrNumber(it.codePointBefore(it.length)) }
            var lead = stripConnectors(leadIn.trim(), table, stripLeading = true, initialMarkAfter = leadInitialMark)
            while (lead.isNotEmpty() && lead.last() in ",;-–—") lead = lead.dropLast(1).trim(::hspace)
            if (lead.isNotEmpty()) {
                if (lead.last() !in ".!?…" && lastWord(lead) in table.leadUnfinished) return null
                if (letterOrNumber(lead.codePointBefore(lead.length))) lead += ":"
                output.append(lead).append('\n')
            }
        }

        val bullet = run[0].family == BULLET
        items.forEachIndexed { n, item ->
            if (n > 0) output.append('\n')
            output.append(if (bullet) "- " else "${n + 1}. ").append(item)
        }

        if (itemsEnd < tokens.size) {
            val tail = (tailLeftover + joined(tokens, itemsEnd + 1)).trim()
            if (tail.isNotEmpty()) output.append(tailBreak).append(listing(tail, table))
        }
        return output.toString()
    }

    private fun firstWord(text: String) =
        fold(text.dropWhile { !it.isLetterOrDigit() }.takeWhile { it.isLetterOrDigit() || it == '\'' || it == '’' })

    private fun countedItemClauseLike(item: String, table: Table): Boolean {
        val first = firstWord(item)
        return first in table.countedItemBlockedStarts || table.countedItemBlockedPrefixes.any { first.startsWith(it) }
    }

    private fun lastWord(text: String) =
        fold(text.dropLastWhile { !it.isLetterOrDigit() }.takeLastWhile { it.isLetterOrDigit() || it == '\'' || it == '’' })

    /** Length of the prefix in a sentence-ending separator to keep on the last list item (" ?", " ! »", ". »"). */
    private fun keptItemMark(separator: String): Int {
        var end = separator.indexOfFirst { it in ".!?…»" }
        if (end < 0) return 0
        var i = end
        while (i < separator.length) {
            when {
                separator[i] in ".!?…»" -> { i++; end = i }
                hspace(separator[i]) -> i++
                else -> break
            }
        }
        return end
    }

    private val abbreviations = "mr mrs ms dr st jr sr prof vs etc inc ltd approx sra dra ud uds mme mlle".split(' ').toSet()

    /** ".", "!", "?" or "…" then a space, never after "Dr", a language abbreviation, or an initial.
     * Ambiguous short French words ("vol", "min") are abbreviations only before a lowercase word or digit. */
    private fun endsSentence(separator: String, word: String, table: Table, next: Token? = null): Boolean {
        val mark = separator.indexOfFirst { it in ".!?…" }
        if (mark < 0 || separator.getOrNull(mark + 1)?.let { it.isWhitespace() || hspace(it) } != true) return false
        if (separator[mark] != '.') return true
        val abbreviation = word in abbreviations || word in table.extraAbbreviations || (word.length == 1 && word[0].isLetter())
        if (!abbreviation) return true
        if (word in table.ambiguousAbbreviations) {
            val nextStartsSentence = next == null || next.text.firstOrNull()?.isUpperCase() == true
            return nextStartsSentence
        }
        return false
    }

    /** No leading marks, no trailing comma, period, "and" or "or", and a capital first letter. */
    private fun cleanItem(raw: String, table: Table, stripLeading: Boolean = false): String {
        val initialMarkAfter = raw.trimEnd { it.isWhitespace() || hspace(it) }
            .let { it.isNotEmpty() && !letterOrNumber(it.codePointBefore(it.length)) }
        var item = raw.dropWhile { it in " \t\n,:.;)-–—\u00a0\u202f" }
        var previous = ""
        var markAfter = initialMarkAfter
        while (previous != item) {
            previous = item
            item = item.trim()
            if (!item.endsWith("...") && item.isNotEmpty() && item.last() in ",;:.") item = item.dropLast(1)
            val stripped = stripConnectors(item, table, stripLeading, markAfter)
            if (stripped != item) markAfter = false
            item = stripped
        }
        return capitalized(item)
    }

    /** Without the connectors ("and", "y luego") a next item's marker leaves at the end. */
    private fun stripConnectors(
        text: String,
        table: Table,
        stripLeading: Boolean = false,
        initialMarkAfter: Boolean = false,
    ): String {
        var t = text
        var markAfter = initialMarkAfter
        while (true) {
            val space = t.indexOfLast { hspace(it) || it == ',' }
            val last = fold(t.substring(space + 1))
            val isTrailing = last in table.connectors || last in table.alternatives
            val isLeading = stripLeading && last in table.leadingConnectors && (!markAfter || precededByBoundary(t, space))
            if (!isTrailing && !isLeading) break
            if (space < 0) return ""
            val hadComma = t.substring(0, space + 1).trimEnd(::hspace).endsWith(',')
            t = t.substring(0, space).trim(::hspace).trimEnd(',')
            if (hadComma) markAfter = true
        }
        return t
    }

    private fun precededByBoundary(t: String, space: Int): Boolean {
        if (space < 0) return true
        val before = t.substring(0, space + 1).trimEnd(::hspace)
        return before.isEmpty() || before.last() in boundaries
    }

    /** Never on "iPhone" or an address. */
    private fun capitalized(text: String): String {
        val first = text.indexOfFirst(Char::isLetter)
        if (first < 0) return text
        val word = text.substring(first).takeWhile { !it.isWhitespace() }
        if ('@' in word || word.drop(1).any(Char::isUpperCase)) return text
        return text.substring(0, first) + text[first].toString().uppercase(Locale.ROOT) + text.substring(first + 1)
    }

    private fun words(s: String) = s.split(' ').toSet()
    private fun <T> phrases(vararg p: Pair<String, T>) = p.map { (phrase, v) -> phrase.split(' ') to v }

    private class Greetings(
        val phrases: List<List<String>>, val commaPhrases: Set<List<String>> = emptySet(),
        val needsRecipient: Set<List<String>> = emptySet(), val blocked: Set<String> = emptySet(),
        val blockedPrefixes: List<String> = emptyList(), val blockedSuffixes: List<String> = emptyList(),
        val blockedLowercaseOnly: Set<String> = emptySet(), val honorifics: Set<String> = emptySet(),
        val frenchAPrepositionRecipients: Set<String> = emptySet(), val frenchAfterAOnly: Set<String> = emptySet(),
        val lowercaseRecipients: Set<String> = emptySet(), val maxExtraWords: Int = 2,
        /** How many other lowercase words may follow a greeting as its recipient. */
        val lowercaseNames: Map<List<String>, Int> = emptyMap(),
        /** Sign-offs only when nothing follows on the line: "Best", never "Best Buy". */
        val aloneOnly: Set<List<String>> = emptySet(),
    )

    private class Table(
        /** Phrases that break a line. */
        val breaks: List<Pair<List<String>, String>>,
        /** Phrases that break a line only as the whole text or flanked by ", . ! ? ;". */
        val isolatedBreaks: List<Pair<List<String>, String>> = emptyList(),
        /** Greetings and sign-offs that keep a trailing comma before a line break in Polished style. */
        val greetings: Greetings? = null,
        /** Words before a phrase that make it a noun: "a new line", "the bullet". */
        val determiners: Set<String>,
        /** Nouns whose object a line-break phrase can be: "la touche retour à la ligne". */
        val breakObjectBlockers: Set<String> = emptySet(),
        /** Words right before a break phrase (no comma) that make it a noun phrase or object: "double saut de ligne", "insert new paragraph". */
        val breakWordBlockers: Set<String> = emptySet(),
        /** The same only when a determiner comes before them: "the last new line". */
        val breakOrdinals: Set<String> = emptySet(),
        /** Mark names said right before an isolated break: "deux points à la ligne". */
        val breakAfterMarks: Set<String> = emptySet(),
        /** Words after that break that make it a place: "une virgule à la ligne suivante". */
        val isolatedBreakFollowers: Set<String> = emptySet(),
        /** Words after "new line" that make it a noun: "new line of shoes". */
        val breakFollowers: Set<String>,
        val connectors: Set<String>,
        val alternatives: Set<String>,
        val ordinals: Map<String, Int>,
        val digitOrdinalSuffixes: List<String>,
        val ordinalPhrases: List<Pair<List<String>, Int>>,
        /** Words right after an ordinal that keep it prose: "first time", "second guess". */
        val ordinalFollowers: Set<String>,
        val ofAll: List<String>,
        /** "finally", "lastly"; the flag asks for a comma after ("last, …"). */
        val finals: List<Pair<List<String>, Boolean>>,
        val cardinals: Map<String, Int>,
        val keywords: Set<String>,
        /** Longest first; the flag asks for a clause start. */
        val bullets: List<Pair<List<String>, Boolean>>,
        /** Words right after "bullet" that keep it prose: "bullet points", "bullet train". */
        val bulletFollowers: Set<String>,
        /** Words after "à la ligne" is still noun use after one of these verbs. */
        val isolatedBreakBlockers: Set<String> = emptySet(),
        /** Conjunctions and prepositions after which a list word is grammatical prose, not a marker. */
        val markerPreceders: Set<String> = emptySet(),
        /** Determiner-, pronoun- and adverb-like words that can begin a spoken bullet item. */
        val bulletItemOpeners: Set<String> = emptySet(),
        /** Imperative forms that can begin a bare "puce" item ("puce ferme la porte"). */
        val bulletCommandStarts: Set<String> = emptySet(),
        /** Clause-like words that cannot begin an item after a bare number or keyword. */
        val countedItemBlockedStarts: Set<String> = emptySet(),
        /** Clause-like prefixes that cannot begin an item after a bare number or keyword. */
        val countedItemBlockedPrefixes: Set<String> = emptySet(),
        /** Number words accepted only after a keyword ("étape une"). */
        val keywordNumbers: Map<String, Int> = emptyMap(),
        /** Ordinals that need no clause start ("premièrement"), when a run counts up from one. */
        val freeOrdinals: Set<String> = emptySet(),
        /** Bare ordinals that count only when directly followed by "," or ":". */
        val markedOrdinals: Set<String> = emptySet(),
        /** Words after a final that keep it prose: "enfin bref". */
        val finalFollowers: Set<String> = emptySet(),
        /** Finals that apply [finalFollowers]; empty means every final does. */
        val guardedFinals: Set<String> = emptySet(),
        /** Connectors kept at the end of an item ("Marie aussi") but still stripped before a next marker. */
        val leadingConnectors: Set<String> = emptySet(),
        /** Never take a bullet after a determiner, even at a clause start ("Une puce"). */
        val bulletDeterminerGuard: Boolean = false,
        /** Words no item ends with: "trop chère et que, en second lieu, …" stays a sentence. */
        val unfinished: Set<String> = emptySet(),
        /** Words no lead ends with: "Je veux que premièrement …" stays a sentence. */
        val leadUnfinished: Set<String> = emptySet(),
        /** Words no item starts with: "… et deuxièmement que tu écrives" stays a sentence. */
        val unfinishedItemStarts: Set<String> = emptySet(),
        /** Never break a line inside quotes ("« nouvelle ligne »"). */
        val quoteBreakGuard: Boolean = false,
        /** Never break a line right after ":" unless a comma follows the command ("Bug : saut de ligne cassé."). */
        val colonBreakGuard: Boolean = false,
        /** Allow horizontal space before ":" on markers ("Premier : …", "Un : …"). */
        val spacedColon: Boolean = false,
        /** When non-empty, an unmarked digit ordinal counts only when followed by one of these determiners. */
        val digitOrdinalDeterminers: Set<String> = emptySet(),
        /** Block markers (other than free ordinals) directly followed by du/de/des/d'. */
        val genitiveFollowerGuard: Boolean = false,
        /** A final marker attaches only when no full sentence or blank line stands in between. */
        val finalsMustContinue: Boolean = false,
        /** Additional language-specific abbreviations that do not end a sentence. */
        val extraAbbreviations: Set<String> = emptySet(),
        /** Ambiguous short words which are abbreviations only when a lowercase word or digit follows. */
        val ambiguousAbbreviations: Set<String> = emptySet(),
    ) {
        fun ordinal(word: String) = ordinals[word]
            ?: digitOrdinalSuffixes.firstNotNullOfOrNull { if (word.endsWith(it)) small(word.dropLast(it.length)) else null }

        companion object {
            fun forLanguage(language: String?): Table? =
                when (language?.let { Locale.forLanguageTag(it.replace('_', '-')).language }?.ifEmpty { null } ?: "en") {
                    "en" -> english
                    "es" -> spanish
                    "fr" -> french
                    else -> null
                }

            val english = Table(
                breaks = phrases("new paragraph" to "\n\n", "new line" to "\n", "line break" to "\n"),
                determiners = words("a an the this that these those my your his her its our their one another every each " +
                    "any some no to of in on with for at by from after before during under over without silver magic rubber plastic stray whole entire"),
                breakWordBlockers = words("or small large big double single triple blank empty extra broken clean random missing " +
                    "automatic manual soft hard bad literal insert remove delete using avoid"),
                breakOrdinals = words("old first second third last next previous"),
                breakFollowers = words("of items item is was are were has had will would that which for from cook cooks " +
                    "worker workers manager managers staff employee employees supervisor supervisors up breaks"),
                connectors = words("and then also plus"),
                alternatives = words("or"),
                ordinals = mapOf("first" to 1, "firstly" to 1, "second" to 2, "secondly" to 2, "third" to 3, "thirdly" to 3,
                    "fourth" to 4, "fourthly" to 4, "fifth" to 5, "fifthly" to 5, "sixth" to 6, "seventh" to 7, "eighth" to 8,
                    "ninth" to 9, "tenth" to 10),
                digitOrdinalSuffixes = listOf("st", "nd", "rd", "th"),
                ordinalPhrases = emptyList(),
                ordinalFollowers = words("time times place thing things one ones day days week weeks month months year " +
                    "years half class person people hand floor grade round prize guess guessed guessing nature rate aid " +
                    "base cousin cousins date name impression choice language lady world edition gear love sight glance " +
                    "mate chance try attempt look night kiss draft opinion wave quarter season episode chapter page row " +
                    "team degree letter word words course act part period hour minute thought thoughts off up to in on " +
                    "at and or is was came come served last of string fiddle semester term born child son daughter baby " +
                    "wife husband job line generation step steps officer lieutenant amendment street avenue best most " +
                    "largest biggest"),
                ofAll = listOf("of", "all"),
                finals = phrases("last but not least" to false, "finally" to false, "lastly" to false, "last" to true),
                cardinals = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7,
                    "eight" to 8, "nine" to 9, "ten" to 10),
                keywords = words("number step item point"),
                bullets = phrases("bullet point" to false, "next bullet" to false, "next item" to false, "bullet" to false,
                    "dash" to true),
                bulletFollowers = words("points proof proofs train trains wound wounds hole holes journal journals casing " +
                    "casings shell shells ant ants is was hit hits went flew of in list lists"),
                countedItemBlockedStarts = words("i you he she it we they it's its this that these those in on at for with " +
                    "without and or but because if when then here there is are was were"),
                quoteBreakGuard = true,
                greetings = Greetings(
                    phrases = listOf("yours sincerely", "sincerely yours", "best regards", "kind regards", "warm regards",
                        "best wishes", "to whom it may concern", "dear sir or madam", "cheers",
                        "good morning", "good afternoon", "good evening", "best", "regards",
                        "hello", "hi", "hey", "dear", "thanks", "sincerely").map { it.split(' ') },
                    needsRecipient = setOf(listOf("dear")),
                    lowercaseNames = phrases("dear" to 2, "hello" to 1, "hi" to 1, "hey" to 1, "good morning" to 1,
                        "good afternoon" to 1, "good evening" to 1, "thanks" to 1, "cheers" to 1).toMap(),
                    aloneOnly = setOf(listOf("best"), listOf("regards")),
                    blocked = words("i you he she it we they me him her us them mine yours hers ours theirs " +
                        "myself yourself himself herself itself ourselves themselves this that these those who whom " +
                        "whose which what where when why how am is are was were be been being have has had do does did " +
                        "done would shall should can could might must go goes went going gone get gets got getting come " +
                        "comes came coming see saw seen call called calling send sent sending need needs needed want " +
                        "wants wanted know knew known think thought hope hoped find found thank thanks just please sorry " +
                        "yes no not never ok okay sure great good fine well let lets make made take took give gave tell " +
                        "told ask asked look looks looked work works worked meet met leave left start started stop stopped " +
                        "run running ran arrive arrived wait waiting waited forgot forget remember check checked hear " +
                        "heard say said says speak spoke write wrote read keep kept put bring brought buy bought pay paid " +
                        "love hate like liked miss missed help helped wish wished mean meant for from about with without " +
                        "into onto over under through during before after until since because although though unless " +
                        "while if then than so but yet nor to at in on of by as"),
                    blockedSuffixes = listOf("'m", "'re", "'ve", "'ll", "'d", "n't"),
                    blockedLowercaseOnly = words("will may"),
                    honorifics = words("mr mrs ms dr st prof"),
                    lowercaseRecipients = words("team teams everyone everybody all mom mum dad"),
                ),
            )

            val spanish = Table(
                breaks = phrases("nuevo parrafo" to "\n\n", "nueva linea" to "\n", "salto de linea" to "\n"),
                determiners = words("un una el la los las este esta estos estas ese esa eso mi mis tu tus su sus nuestra " +
                    "nuestro otra otro cada de del con en para por al a"),
                breakFollowers = words("de del es fue que para y"),
                connectors = words("y e luego despues tambien"),
                alternatives = words("o u"),
                ordinals = mapOf("primero" to 1, "primera" to 1, "primeramente" to 1, "segundo" to 2, "segunda" to 2,
                    "tercero" to 3, "tercera" to 3, "cuarto" to 4, "cuarta" to 4, "quinto" to 5, "quinta" to 5, "sexto" to 6,
                    "sexta" to 6, "septimo" to 7, "septima" to 7, "octavo" to 8, "octava" to 8, "noveno" to 9, "novena" to 9,
                    "decimo" to 10, "decima" to 10),
                digitOrdinalSuffixes = listOf("º", "ª"),
                ordinalPhrases = phrases("en primer lugar" to 1, "en segundo lugar" to 2, "en tercer lugar" to 3,
                    "en cuarto lugar" to 4, "en quinto lugar" to 5),
                ordinalFollowers = words("vez veces lugar dia dias plato piso mano grado premio parte nombre ano anos mes " +
                    "semana momento paso pasos hijo hija ministro ministra actor plano mundo tiempo ciclo curso nivel " +
                    "puesto de del en que es fue y o a con amor intento capitulo temporada clase fila"),
                ofAll = listOf("de", "todo"),
                finals = phrases("en ultimo lugar" to false, "por ultimo" to false, "finalmente" to false),
                cardinals = mapOf("uno" to 1, "una" to 1, "dos" to 2, "tres" to 3, "cuatro" to 4, "cinco" to 5, "seis" to 6,
                    "siete" to 7, "ocho" to 8, "nueve" to 9, "diez" to 10),
                keywords = words("numero paso"),
                bullets = phrases("siguiente vineta" to false, "siguiente elemento" to false, "vineta" to false,
                    "guion" to true),
                bulletFollowers = words("de del es fue que"),
            )

            val french = Table(
                breaks = phrases("nouveau paragraphe" to "\n\n", "nouvelle ligne" to "\n",
                    "retour a la ligne" to "\n", "saut de ligne" to "\n"),
                isolatedBreaks = phrases("a la ligne" to "\n"),
                greetings = Greetings(
                    phrases = listOf("bien cordialement", "tres cordialement", "bien a vous", "bien a toi",
                        "a tres bientot", "a bientot", "gros bisous", "madame monsieur", "mesdames messieurs",
                        "a qui de droit", "meilleures salutations",
                        "madame", "monsieur", "mesdames", "messieurs", "mademoiselle", "bonjour", "bonsoir", "salut",
                        "coucou", "cher", "chere", "chers", "cheres", "cordialement", "bisous", "bises").map { it.split(' ') },
                    commaPhrases = setOf(listOf("madame", "monsieur"), listOf("mesdames", "messieurs")),
                    needsRecipient = setOf(listOf("cher"), listOf("chere"), listOf("chers"), listOf("cheres")),
                    blocked = words("je tu il elle on nous ils elles moi lui leur eux celui celle ceux celles ceci cela " +
                        "ca ce se me te y en suis es est sommes etes sont etais etait etions etiez etaient serai seras " +
                        "sera serons serez seront serais serait sois soit soyez soyons ete ai as a avons avez ont avais " +
                        "avait aurai aura aurais aurait avoir vais vas va allons allez vont allais allait irai ira aller " +
                        "fais fait faisons faites font faire peux peut pouvons pouvez peuvent pourrai pourrait pouvoir " +
                        "dois doit devons devez doivent devrais devrait devoir veux veut voulons voulez veulent voudrais " +
                        "voudrait vouloir sais sait savons savez savent savoir viens vient venons venez viennent venir " +
                        "dis dit disons dites disent dire vois voit voyons voyez voient voir prends prend prenons prenez " +
                        "prennent pense penses pensons pensez crois croit espere souhaite demande rappelle confirme envoie " +
                        "arrive part pars partons partez passe reste reviens revient trouve donne laisse regarde ecoute " +
                        "parle ecris ecrit lis lit appelle attend attends oublie commence finis finit continue marche " +
                        "fonctionne manque pleut neige faut voila voici remercie merci desole desolee excuse excusez " +
                        "pardon bravo felicitations oui non pas plus jamais rien ne bien mal tres comment pourquoi quand " +
                        "ou combien quel quelle quels quelles qui que quoi dont parce puisque lorsque quoique car donc " +
                        "mais ni si sinon puis ensuite alors apres avant pendant depuis pour par dans sur sous avec sans " +
                        "chez vers entre contre malgre selon de du des"),
                    blockedPrefixes = listOf("j'", "c'", "n'", "s'", "qu'", "t'", "m'", "d'"),
                    honorifics = words("m mme mlle mr mrs ms dr st prof pr me"),
                    frenchAPrepositionRecipients = words("tous toutes tout toute vous toi"),
                    frenchAfterAOnly = words("vous toi"),
                    lowercaseRecipients = words("equipe tous toutes tout toute maman papa papi mamie cheri cherie " +
                        "cheris cheries amour monde mere pere frere soeur fils fille amis amies le la les mon ma mes " +
                        "ton ta tes son sa ses notre nos votre vos deux"),
                    maxExtraWords = 4,
                ),
                determiners = words("un une le la les des du au aux de d en ce cet cette ces mon ma mes ton ta tes " +
                    "son sa ses notre nos votre vos leur leurs chaque aucun aucune quelque plusieurs tout toute " +
                    "ceci cela sans avec pour par dans sur a sous chez vers entre apres avant pendant selon malgre " +
                    "d'un d'une l'un l'une qu'un qu'une d'aucun d'aucune d'autre d'autres"),
                breakObjectBlockers = words("touche commande bouton option menu reglage parametre caractere signe symbole raccourci case fonction entree"),
                breakWordBlockers = words("double simple triple petit petite grand grande mauvais mauvaise bon bonne faux fausse " +
                    "automatique manuel manuelle " +
                    "supprime supprimer insere inserer affiche afficher evite eviter enleve enlever"),
                breakFollowers = words("de du des est qui que pour et ou en dans sur avec sans"),
                connectors = words("et puis ensuite"),
                alternatives = words("ou"),
                ordinals = mapOf(
                    "premier" to 1, "premiere" to 1, "premierement" to 1,
                    "deuxieme" to 2, "deuxiemement" to 2, "second" to 2, "seconde" to 2, "secondement" to 2,
                    "troisieme" to 3, "troisiemement" to 3,
                    "quatrieme" to 4, "quatriemement" to 4,
                    "cinquieme" to 5, "cinquiemement" to 5,
                    "sixieme" to 6, "sixiemement" to 6,
                    "septieme" to 7, "septiemement" to 7,
                    "huitieme" to 8, "huitiemement" to 8,
                    "neuvieme" to 9, "neuviemement" to 9,
                    "dixieme" to 10, "dixiemement" to 10,
                ),
                digitOrdinalSuffixes = listOf("eme", "ere", "er", "re", "e"),
                ordinalPhrases = phrases(
                    "en premier lieu" to 1, "en deuxieme lieu" to 2, "en second lieu" to 2,
                    "en troisieme lieu" to 3, "en quatrieme lieu" to 4, "en cinquieme lieu" to 5,
                    "en sixieme lieu" to 6, "en septieme lieu" to 7, "en huitieme lieu" to 8,
                    "en neuvieme lieu" to 9, "en dixieme lieu" to 10,
                    "premier point" to 1, "deuxieme point" to 2, "second point" to 2,
                    "troisieme point" to 3, "quatrieme point" to 4, "cinquieme point" to 5,
                    "sixieme point" to 6, "septieme point" to 7, "huitieme point" to 8,
                    "neuvieme point" to 9, "dixieme point" to 10,
                ),
                ordinalFollowers = words("jour jours fois temps prix etage etages ministre place classe cours tour " +
                    "monde annees annee mois semaine heure heures minute minutes seconde secondes"),
                ofAll = emptyList(),
                finals = phrases("en dernier lieu" to false, "pour terminer" to false, "pour finir" to false,
                    "finalement" to false, "enfin" to false),
                cardinals = mapOf("un" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5, "six" to 6,
                    "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10),
                keywords = words("numero point etape"),
                bullets = phrases("nouvelle puce" to true, "prochain point" to false, "point suivant" to false,
                    "element suivant" to false, "tiret" to true, "puce" to true),
                bulletFollowers = words("du de des bas haut"),
                breakOrdinals = words("premier premiere deuxieme troisieme dernier derniere prochain prochaine"),
                breakAfterMarks = words("virgule points d'interrogation d'exclamation"),
                isolatedBreakFollowers = words("suivante precedente un deux trois quatre cinq six sept huit neuf dix"),
                isolatedBreakBlockers = words("peche pecher peches pechons pechez pechent"),
                markerPreceders = words("sans car qui que entre ni a parce puisque lorsque quoique si quand comme"),
                bulletItemOpeners = words("le la les l un une des du de d mon ma mes ton ta tes son sa ses notre nos " +
                    "votre vos leur leurs ce cet cette ces je tu il elle on nous vous ils elles y en ne pas plus moins " +
                    "bien mal vite ensemble ensuite d'abord qui que quoi comment pourquoi quand ou combien quel quelle " +
                    "quels quelles"),
                bulletCommandStarts = words("achete achetez achetons allume allumez allumons appelle appelez appelons " +
                    "arrete arretez arretons attends attendez attendons bois bouge bougez bougeons buvez buvons change " +
                    "changez changeons cherche cherchez cherchons choisis choisissez choisissons commence commencez " +
                    "commencons continue continuez continuons coupe coupez coupons couvre couvrez couvrons danse dansez " +
                    "dansons descends descendez descendons dis disons dites donne donnez donnons dors dormez dormons " +
                    "ecoute ecoutez ecoutons ecris ecrivez ecrivons eteins eteignez eteignons envoie envoyez envoyons " +
                    "fais faites faisons ferme fermez fermons finis finissez finissons garde gardez gardons imprime " +
                    "imprimez imprimons jette jetez jetons joue jouez jouons lave lavez lavons lis lisez lisons mange " +
                    "mangez mangeons mets mettez mettons monte montez montons note notez notons oublie oubliez oublions " +
                    "ouvre ouvrez ouvrons parle parlez parlons pars partez partons passe passez passons pense pensez " +
                    "pensons prends prenez prenons prepare preparez preparons range rangez rangeons regarde regardez " +
                    "regardons rentre rentrez rentrons reponds repondez repondons reste restez restons reviens revenez " +
                    "revenons saute sautez sautons scanne scannez scannons signe signez signons sors sortez sortons " +
                    "teste testez testons tire tirez tirons tourne tournez tournons trouvez trouve verifie verifiez " +
                    "verifions viens venez venons veux veuillez vis vivez vivons vois voyez voyons"),
                countedItemBlockedStarts = words("ce cela ca je tu il elle on nous vous ils elles en a au aux dans sur " +
                    "pour avec sans chez vers entre et ou mais car que qui parce puisque si quand comme hier " +
                    "demain aujourd'hui"),
                countedItemBlockedPrefixes = words("c' j' qu'"),
                keywordNumbers = mapOf("une" to 1),
                freeOrdinals = words("premierement deuxiemement secondement troisiemement quatriemement " +
                    "cinquiemement sixiemement septiemement huitiemement neuviemement dixiemement"),
                markedOrdinals = words("premier premiere deuxieme second seconde troisieme quatrieme cinquieme " +
                    "sixieme septieme huitieme neuvieme dixieme"),
                finalFollowers = words("bref voila je tu on il elle nous vous ils elles c'est ca cela ce tout toute tous toutes j'ai oui non quand si peu"),
                guardedFinals = words("enfin"),
                leadingConnectors = words("aussi"),
                bulletDeterminerGuard = true,
                unfinished = words("que parce"),
                leadUnfinished = words("que parce puisque lorsque quoique si quand comme"),
                unfinishedItemStarts = words("que qu'il qu'elle qu'on qu'ils qu'elles"),
                quoteBreakGuard = true,
                colonBreakGuard = true,
                spacedColon = true,
                digitOrdinalDeterminers = words("le la les un une mon ma mes ton ta tes son sa ses " +
                    "notre nos votre vos leur leurs ce cet cette ces"),
                genitiveFollowerGuard = true,
                finalsMustContinue = true,
                extraAbbreviations = words("ex ste tel pp ref ed cf me pr av bd min max chap art vol env"),
                ambiguousAbbreviations = words("ex tel min max art vol env"),
            )
        }
    }
}
