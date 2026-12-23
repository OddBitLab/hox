package com.oddbitlab.hox.speech

/** Puts the pieces of one dictation, each transcribed on its own, back together. The Android twin of desktop's
 * pause_casing.rs and join_transcripts; keep the rules and the English lists the same (the French period rule is only here
 * so far).
 *
 * A piece decoded alone starts with a capital and sometimes ends with a period the person never said. Both are repaired
 * at the seam only, never inside a piece. French has shorter lists: it loses the capital of a small word that is never
 * a name, and the period after an article or preposition; every other language keeps its text as it came. */
internal object SeamJoin {
    /** [pieces] in order as one text. [terms] are the person's own spellings, which keep their capital. */
    fun join(pieces: List<String>, terms: List<String>, language: DictationLanguage?): String {
        val kept = mutableListOf<String>()
        for (raw in pieces) {
            val piece = raw.trim()
            if (piece.isEmpty()) continue
            val before = kept.lastOrNull()
            if (before == null) { kept += piece; continue }
            val previous = withoutDanglingPeriod(before, piece, language)
            kept[kept.lastIndex] = previous
            kept += lowerStart(previous, piece, terms, language)
        }
        return spaced(kept)
    }

    /** A piece that ends in a question mark: cut off from the words after it, half a sentence often gains one, and the
     * text alone can't tell it from a real question. The whole recording is transcribed instead. */
    fun asks(piece: String) = piece.trimEnd().trimEnd(*CLOSERS).lastOrNull().let { it == '?' || it == '\uff1f' }

    private fun lowerStart(previous: String, next: String, terms: List<String>, language: DictationLanguage?): String {
        if (endsSentence(previous)) return next
        val at = next.indexOfFirst { it.isLetter() }
        if (at < 0) return next
        val word = leadingWord(next.substring(at))
        val lower = when (language) {
            DictationLanguage.English -> next[at] in 'A'..'Z' && !keepsCapital(word, terms)
            DictationLanguage.French -> word.drop(1) == word.drop(1).lowercase() && !namesTerm(plain(word), terms) &&
                plain(word).let { it.substringBefore('\'') + if ('\'' in it) "'" else "" } in FRENCH_SMALL
            else -> false
        }
        return if (lower) next.substring(0, at) + next[at].lowercaseChar() + next.substring(at + 1) else next
    }

    /** Drops a period after a word that can't end a sentence, unless [next] plainly opens a new one. */
    private fun withoutDanglingPeriod(previous: String, next: String, language: DictationLanguage?): String {
        val text = previous.trimEnd()
        if (!text.endsWith('.') || text.endsWith("..")) return previous
        if (language == DictationLanguage.French) return if (frenchDangles(text, next)) text.dropLast(1).trimEnd() else previous
        if (language != DictationLanguage.English) return previous
        val word = text.dropLast(1).takeLastWhile { it.isLetter() }.lowercase()
        if (word !in DANGLING) return previous
        val first = next.indexOfFirst { it.isLetter() }
        if (first >= 0 && plain(leadingWord(next.substring(first))) in OPENERS) return previous
        return text.dropLast(1).trimEnd()
    }

    /** Whether the period that ends [text] cuts a French phrase [next] goes on with. A word joined by a hyphen or an
     * apostrophe is a pronoun that does end sentences ("Dis-le.", "Va-t'en."), and one in capitals a name ("Nestlé SA."). A start such as "je" or "Bon," after an
     * article is a new sentence: the speaker started over. */
    private fun frenchDangles(text: String, next: String): Boolean {
        val said = text.dropLast(1)
        val word = said.takeLastWhile { it.isLetter() }
        if (word.length > 1 && word.all(Char::isUpperCase)) return false
        if (word.lowercase() !in FRENCH_DANGLING || said.dropLast(word.length).lastOrNull()?.let { it in JOINING } == true) return false
        val first = next.indexOfFirst { it.isLetter() }
        if (first < 0) return true
        val opener = leadingWord(next.substring(first))
        val plain = plain(opener)
        if (plain in FRENCH_OPENERS && next.substring(first + opener.length).trimStart().firstOrNull()?.isLetter() != true) return false
        return word.lowercase() in FRENCH_CLAUSE || plain.substringBefore('\'') !in FRENCH_SUBJECTS
    }

    private fun endsSentence(text: String): Boolean {
        val end = text.trimEnd()
        if (text.substring(end.length).any { it == '\n' || it == '\r' }) return true
        return end.trimEnd(*CLOSERS).lastOrNull()?.let { it in ENDS } == true
    }

    private fun leadingWord(text: String) = text.takeWhile { it.isLetter() || it == '\'' || it == '\u2019' }

    private fun plain(word: String) = word.lowercase().replace('\u2019', '\'')

    private fun keepsCapital(word: String, terms: List<String>): Boolean {
        if (word == "I" || word.startsWith("I'") || word.startsWith("I\u2019")) return true
        // "API", "OpenCode", "McDonald".
        if (word.count { it.isUpperCase() } >= 2) return true
        return namesTerm(plain(word), terms) || plain(word) in PROPER
    }

    private fun namesTerm(word: String, terms: List<String>) = terms.any { term ->
        term.split(NOT_WORD).firstOrNull { it.isNotEmpty() }?.let { plain(it) == word } == true
    }

    /** One space between pieces, and none between two Chinese or Japanese characters or beside full-width marks. */
    private fun spaced(pieces: List<String>): String = buildString {
        for (piece in pieces) {
            if (isNotEmpty()) {
                val before = last(); val after = piece.first()
                if (!((spaceless(before) && spaceless(after)) || wide(before) || wide(after))) append(' ')
            }
            append(piece)
        }
    }

    /** Chinese and Japanese, which write no spaces between words. */
    private fun spaceless(c: Char) = c in '\u3400'..'\u4dbf' || c in '\u4e00'..'\u9fff' || c in '\uf900'..'\ufaff' ||
        c in '\u3040'..'\u30ff' || c in '\u31f0'..'\u31ff' || wide(c)

    private fun wide(c: Char) = c in '\u3000'..'\u303f' || c in '\uff01'..'\uff0f' || c in '\uff1a'..'\uff20' ||
        c in '\uff3b'..'\uff40' || c in '\uff5b'..'\uff65'

    private val CLOSERS = charArrayOf('\'', '"', '\u201d', '\u2019', ')', ']', '}', '\uff09', '\u3011', '\u300d',
        '\u300f', '\u300b', '\u2014')
    private const val ENDS = ".?!\u3002\uff1f\uff01\u2026:;\uff1a\uff1b"
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]")
    private val SPACES = Regex("\\s+")
    private fun words(text: String) = text.split(SPACES).filter { it.isNotEmpty() }.toSet()

    /** Days, months, languages and products that keep their capital at the start of a piece. */
    private val PROPER = words("""
    amazon android anthropic apple april arabic august british chinese cloudflare css december dutch elixir
    english february figma french friday german github gitlab greek haskell hebrew hex hindi html india iphone
    italian italy january japanese java javascript july june korean kotlin latin linux london macos march may
    microsoft monday november october openai paris php polish portuguese python ruby russian rust saturday scala
    september slack spanish sql sunday swedish swift thai thursday tokyo tuesday turkish typescript vercel
    vietnamese vue wednesday""")
    /** English words that dangle at a clause boundary far more often than they end a sentence. */
    private val DANGLING = words("""
    a about actually against almost although among an and any anyway are at automatically basically be because
    been being between but by can certainly cleanly clearly completely could definitely did directly do does
    during easily especially every exactly for from fully generally get got had has have her his however if in
    into is its keep let literally make may might mostly must my nearly need nor obviously of on onto or our
    particularly partly probably properly put quickly rarely really shall should simply since some store surely
    than the their though through to toward towards truly try unless until use usually want was were whether
    which while will with without would""")
    /** English words that open a new sentence, so a period before them is real. */
    private val OPENERS = words("""
    actually again alright also and anyway but finally first he here hey hi how however i if in it just lastly
    let's maybe meanwhile next no now oh ok okay or otherwise so somehow still suddenly then there therefore
    these they this those thus today tomorrow wait we well what when where whether which why yeah yes yesterday
    yet you""")
    private const val JOINING = "-'\u2019\u2010\u2011"
    /** French words that almost never end a sentence. Left out because they do end spoken ones: "avec", "pour", "contre",
     * "sans", "si", "très", "qui", "un", "une", "leur", "on", and the nouns "son" and "ton". */
    private val FRENCH_DANGLING = words("""
    à au aux ce ces cet cette chez dans de des du en et la le les ma mes mon notre par que sa ses ta tes votre""")
    /** The ones of [FRENCH_DANGLING] a whole clause may follow ("je crois que. Je viens"). */
    private val FRENCH_CLAUSE = words("et que")
    private val FRENCH_SUBJECTS = words("je j tu il ils on c")
    /** French words that open a new sentence when a mark follows them ("Bon, on verra."). */
    private val FRENCH_OPENERS = words("ah bon bonjour bref enfin euh merci non oh ok okay oui voilà")
    /** French words that are never a name, and the elisions (c', qu'), so their capital only came from the cut. */
    private val FRENCH_SMALL = words("""
    à afin ainsi alors après au aussi autre aux avant avec bien bref c' ça car ce cela celle celui ces cet cette
    chaque comme comment d' dans de des depuis dès donc du elle elles en encore enfin ensuite est et eux il ils
    j' je jusqu' l' la là le les leur leurs lorsque lui m' ma mais même mes moi mon n' ne non nos notre nous on
    ou où par parce pareil pas pendant plus pour pourquoi puis puisque qu' quand que quel quelle quelqu' qui
    quoi s' sa sans se ses si sinon son sont sous sur t' ta tes toi ton toujours tous tout toute toutes très tu
    un une vers voilà vos votre vous y""")
}
