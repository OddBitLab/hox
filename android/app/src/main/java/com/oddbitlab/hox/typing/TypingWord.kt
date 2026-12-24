package com.oddbitlab.hox.typing

import java.util.Locale

/** What a space or closing mark does to the text before the cursor: [original], which that text
 * ends with, becomes [replacement]; the space or mark goes in after it. [original] may hold the
 * word before too ("well se" ... "well see" -> "we'll see"). */
internal data class Correction(val original: String, val replacement: String)

/** How wide late correction looks for other spellings of the word before: [LateWords]' candidate settings, and whether
 * a word the language's list lacks is looked at at all, and it or a rare one read as two or three glued ([unknown]). */
internal class LateSearch(val edits: Int, val editFallback: Double?, val rawTaps: Boolean,
                          val extra: Map<String, Map<String, List<String>>>?, val unknown: Boolean = false) {
    companion object {
        /** Late correction on its own. */
        fun narrow() = LateSearch(LateWords.EDIT_CANDIDATES, LateWords.EDIT_FALLBACK, LateWords.RAW_TAPS, LateWords.EXTRA)
        /** The candidates the late-correction model was trained to choose among. */
        fun forModel(extra: Map<String, Map<String, List<String>>>) = LateSearch(4, 8.0, true, extra, unknown = true)
    }
}

/** The word a space finished, left to the late-correction model: what it is asked, the word before as it reads
 * ([previous]), the word just finished as typed ([token]) and as it went in ([now]), and what Stage 1 would write
 * over [previous] without the model ([stage1], null to leave it). [cased] gives the words of a split their own capitals. */
internal class LateQuestion(val ask: LateAsk, val previous: String, val token: String, val now: String, val stage1: String?,
                            private val cased: (String) -> String = { it }) {
    /** [choice], one of [ask]'s candidates, as it replaces [previous]; null when that word stays. */
    fun revisedBy(choice: String): String? {
        if (choice == ask.candidates[0].word) return null
        val own = if (' ' in choice || (ask.language == "en" && '\'' in choice)) cased(choice) else choice
        val spelled = if (previous.firstOrNull()?.isUpperCase() == true) own.replaceFirstChar { it.uppercase(Locale.ROOT) }
            else own
        return spelled.takeIf { it != previous }
    }
}

/** Benchmark only: one late revision that reached candidate scoring, as [TypingWord.lateDump] reports
 * it. [left] is the text before the revised word, [word] the word as it read, [next] the word after
 * it, [candidates] the scored candidates (the current word first), and [chosen] what the revision
 * returned, null when it kept the word; [glued] the word again when it may be several. */
internal class LateDump(val left: String, val word: String, val next: String,
    val candidates: List<LateCandidate>, val chosen: String?, val glued: LateGlued? = null)

/** Benchmark only: a word late revision left alone without scoring: [left] the text before it, [word] as it
 * read, [next] the word after it, [reason] why. */
internal class LateExit(val left: String, val word: String, val next: String, val reason: String)

/** One scored candidate of a late revision: [spatial] its tap cost as used, [lm] its word-pair cost
 * (lmW times both pairs), [hasNextPair] whether the model stores its pair with the next word, and
 * [nextDelta] how much that pair favours it over the current word. */
internal class LateCandidate(val word: String, val spatial: Double, val lm: Double, val hasNextPair: Boolean, val nextDelta: Double)

/** One slot of the suggestion strip. [Kind.Typed] keeps what was typed as typed; [Kind.Fix] is what
 * space will put in its place (shown highlighted); [Kind.Word] a completion or another reading;
 * [Kind.Next] a word that may follow, offered after a space; [Kind.Emoji] the word's own emoji
 * (Labs › Keyboard › Emoji suggestions), kept in the last slot. */
internal data class Suggestion(val text: String, val kind: Kind) {
    enum class Kind { Typed, Fix, Word, Next, Emoji }

    companion object {
        /** The strip shows three slots. */
        const val SLOTS = 3
        /** [slots] with [emoji] appended, dropping the least likely word to make room. A null
         * [emoji] leaves [slots] exactly as they were. */
        fun withEmoji(slots: List<Suggestion>, emoji: String?): List<Suggestion> =
            if (emoji == null) slots else slots.take(SLOTS - 1) + Suggestion(emoji, Kind.Emoji)

        /** The strip's [SLOTS] slots in display order. With a [Kind.Typed] slot they show as given,
         * except that the emoji is padded into the last slot (so `[Typed]` plus an emoji leaves the
         * middle empty rather than putting it there). Without one, the likeliest word takes the
         * middle and the next the left, as Gboard and iPhone place them; the emoji keeps the last. */
        fun place(slots: List<Suggestion>): List<Suggestion?> {
            val shown = arrayOfNulls<Suggestion>(SLOTS)
            val emoji = slots.firstOrNull { it.kind == Kind.Emoji }
            val words = slots.filter { it.kind != Kind.Emoji }
            if (slots.any { it.kind == Kind.Typed }) {
                words.take(if (emoji == null) SLOTS else SLOTS - 1).forEachIndexed { i, slot -> shown[i] = slot }
            } else {
                shown[1] = words.getOrNull(0); shown[0] = words.getOrNull(1)
                shown[2] = words.getOrNull(2)
            }
            if (emoji != null) shown[2] = emoji
            return shown.toList()
        }
    }
}

/** The current word, and the one a space just finished while the next is typed. Both the keyboard
 * and replay feed the real tap at each letter. */
internal class TypingWord(decoder: SpatialDecoder, val spatial: Boolean) {
    /** The word list the word reads with: the layout's, or Settings › Keyboard › Second typing language's ([use]). */
    var decoder = decoder
        private set
    private var model = decoder.model
    // The model's letters folded to their base spellings, and the best spelling it has for a folded word.
    private var foldedChars: Array<String>? = null
    private val foldedWords = HashMap<String, Int>()
    /** Settings › Keyboard › Second typing language: whether the other language's word list spells a word (lowercase,
     * straight apostrophe). Space never turns such a word into another word, though it may still add the accent or
     * apostrophe this language writes it with ("ca" -> "ça"). Null with no second language. */
    var otherKnows: ((String) -> Boolean)? = null
    /** Settings › Keyboard › Second typing language: the next word reads with [other]'s word list. Only between words;
     * the word a space just finished stays revisable. */
    fun use(other: SpatialDecoder) {
        if (other === decoder || token.isNotEmpty()) return
        decoder = other; model = other.model; decision = null; physicalFix = null
        foldedChars = null; foldedWords.clear()
        previous = model.context(previousText.orEmpty())
    }
    var token = ""
        private set
    private var previous = -1
    private var literalOnly = false
    // Nothing but accented letters was held in the word.
    private var onlyAccents = false
    private val taps = ArrayList<SpatialDecoder.Tap>()
    // The same taps read on the drawn keys. Labs › Keyboard › Adaptive touch reads [taps] on your own centres once it
    // has them ([personalized]); these decide which of its corrections space may make, and every join.
    private val drawn = ArrayList<SpatialDecoder.Tap>()
    private var personalized = false
    // Where each of [drawn] landed, on [pointGrid] (the drawn keys), and how loosely it was read: Labs › Keyboard › Whole
    // word one key off reads them again moved by one key.
    private val points = ArrayList<KeyPoint>()
    private val loosening = ArrayList<Double>()
    private var pointGrid: KeyGrid? = null
    // How fast each of [taps] came (FastTaps.fast), while Labs › Keyboard › Looser fast taps is on.
    private val speeds = ArrayList<Double>()
    private var decision: SpatialDecoder.Decision? = null
    // The text before the word, the word before it (lowercase, null after punctuation) and
    // whether the word starts a sentence.
    private var before = ""
    private var previousText: String? = null
    private var sentenceStart = true
    /** The word a space finished, as it reads and as typed, with its taps and its space tap, while the
     * next word may still revise or join it; [anchor] is the text before the cursor right after its space. */
    private class Finished(val text: String, val typed: String, val taps: List<SpatialDecoder.Tap>?,
                           val space: SpatialDecoder.Tap?, val reach: Double, val anchor: String,
                           val kept: Boolean, val model: TypingModel? = null,
                           val rawTyped: String? = null, val rawTaps: List<SpatialDecoder.Tap>? = null,
                           /** [kept] only for the accents held in it: the late-correction model may still read it. */
                           val accented: Boolean = false)
    private var pending: Finished? = null
    private var finished: Finished? = null
    var suggestSwearWords = false
        set(value) {
            if (value != field) { field = value; decision = null }
        }
    /** Labs › Keyboard › Letters over the space bar as spaces (#3233): several bottom-row taps over the space bar in one
     * word, and one ending it, read as the spaces the thumb missed. */
    var letterSpaces = false
        set(value) {
            if (value != field) { field = value; decision = null }
        }
    /** Labs › Keyboard › Whole word one key off (#3378): a spelling no dictionary knows is also read with all its taps
     * moved by one key ([ShiftedHand]). */
    var shiftedWords = false
        set(value) {
            if (value != field) { field = value; decision = null }
        }
    /** Settings › Keyboard › Auto-capitalisation (iOS AutocorrectEngine.addsCapitals). Off, nothing adds a
     * capital you didn't type: "i" stays "i", "monday" "monday", German nouns as typed, the strip and its
     * predictions lowercase; your own words and shortcuts keep theirs. */
    var addsCapitals = true
    /** English's word list standing in for a dictation language with no layout or typing model of its own
     * (Nederlands, Polski, Русский): the keys' geometry and your personal dictionary still work,
     * but the model's completions, next words, autocorrection, tap correction and emoji keywords are English's
     * and stay off. */
    var standIn = false
    /** Late correction: the word after a word can still fix it. */
    var lateCorrection = false
    /** Set while the late-correction model can be asked: [finish] then leaves the word before to [question], when this
     * wider search finds it anything to choose among. */
    var modelSearch: LateSearch? = null
    /** What the last [finish] left to the model, or null. */
    var question: LateQuestion? = null
        private set
    /** After [finish] with a closing mark or a line break: the word before it, for the model to read without a next word, when
     * there is anything to ask. Its [LateQuestion.token] is the word as typed. */
    var last: LateQuestion? = null
        private set
    /** The most characters before the cursor this word is ever given: a longer text shows only its end. */
    var windowed = Int.MAX_VALUE
    /** Labs › Keyboard › Adaptive touch while it is on: taps are read on your own key centres once it has them. */
    var adaptive: AdaptiveTouch? = null
    /** Labs › Keyboard › Looser fast taps while it is on: a fast tap is read with a wider spread. Null reads every tap
     * as always. */
    var fastTaps: FastTaps? = null
    /** How fast the word's taps came on average (0…1), while Looser fast taps is on; 0 without taps. */
    val speed get() = if (speeds.isEmpty()) 0.0 else speeds.average()
    /** Labs › Keyboard › Hardware keyboard: the letters came from a physical keyboard, so there are no taps to read and
     * space corrects the spelling alone ([HardwareFixes]). */
    private var physical = false
    /** What [HardwareFixes] last read for [token], once per word: the strip and space ask again and again. */
    private var physicalFix: Pair<String, String?>? = null
    /** Starts a word after `before`. The word a space just finished stays revisable only when
     * `before` is still the text it left; an empty `before` keeps it for the next call. */
    fun reset(before: String = "") {
        token = ""; taps.clear(); drawn.clear(); points.clear(); loosening.clear(); speeds.clear(); personalized = false; decision = null; literalOnly = false
        physical = false; physicalFix = null; accepted = null
        this.before = before
        previousText = previousWord(before).takeIf { it.isNotEmpty() }
        previous = model.context(previousText.orEmpty())
        sentenceStart = startsSentence(before)
        finished = null
        if (before.isEmpty()) return
        finished = pending?.takeIf { sameText(before, it.anchor) }
        pending = null
    }
    /** A word as its taps alone, for reading it again with another word list: what was typed, where each letter's tap
     * landed on [grid], and the text before it. */
    class Replay(val typed: String, val points: List<KeyPoint>, val grid: KeyGrid, val before: String)

    /** The word in progress as a [Replay], or null when its letters aren't all taps on the keys (a held option, a
     * physical keyboard, an apostrophe, a word read as typed). */
    fun replay(): Replay? {
        val grid = pointGrid ?: return null
        if (!spatial || literalOnly || physical || token.isEmpty() || points.size != token.length || !token.all(Char::isLetter)) return null
        return Replay(token, ArrayList(points), grid, before)
    }

    fun restored(text: String, before: String) { reset(before); explicit(text); onlyAccents = false } // No taps: space keeps the undone spelling.
    // The word [resume] took up, while nothing was typed into it or deleted from it.
    private var accepted: String? = null
    private var movedTo = false
    private val untouched get() = accepted != null && accepted == token
    /** The word was in the text before the keys went on with it. */
    val resumed get() = accepted != null
    /** The cursor came back to the end of this word, unchanged since: space leaves it, your text shortcuts included. */
    val settled get() = movedTo && untouched
    /** Takes up a word already in the text ([wordAtEnd]) so the strip reads it again. It has no taps and was accepted
     * once: space never makes another word of it, nor of the one before it. [moved] false: only the field started again
     * around the word, so a shortcut you just typed still becomes its phrase. */
    fun resume(text: String, before: String, moved: Boolean) {
        restored(text, before)
        finished = null; accepted = text; movedTo = moved
    }
    /** What the strip offers for a word [resume] took up, beside the word itself: at most two [words], the likeliest first,
     * and the word as a [question] for the late-correction model, when there is anything to choose among. */
    class Reread(val words: List<String>, val question: LateQuestion?)

    /** A word of its own with this one's settings, reading with [list]: nothing done to it reaches this one. [others] is its
     * [otherKnows]. */
    fun apart(list: SpatialDecoder = decoder, others: ((String) -> Boolean)? = otherKnows) = TypingWord(list, true).also {
        it.suggestSwearWords = suggestSwearWords; it.letterSpaces = letterSpaces; it.shiftedWords = shiftedWords
        it.addsCapitals = addsCapitals; it.otherKnows = others; it.windowed = windowed
    }

    /** The word [resume] took up, read as if each of its letters had been tapped in the middle of its key on [grid], with
     * [next] the word after it ("" when none follows). It is a reading of its own, thrown away after: this word keeps
     * having no taps, and nothing is learned. Null when the keys can't type the word, or it is a shortcut of yours. */
    fun reread(grid: KeyGrid, next: String, search: LateSearch): Reread? {
        if (standIn || !settled || decoder.personal?.shortcut(lookup(token)) != null) return null
        val scratch = apart()
        scratch.reset(before)
        // Space leaves a word in capitals alone, so one no dictionary knows is read in lowercase and its capitals put back.
        val capitals = token.length >= 2 && token.all { it.isUpperCase() } && !knows(token)
        for (c in token) {
            if (c == '\'' || c == '\u2019') { scratch.apostrophe(c.toString()); continue }
            val lower = c.lowercaseChar()
            val key = grid.centres[lower] ?: grid.centres[keyOf(lower)] ?: return null
            scratch.letter((if (capitals) lower else c).toString(), key.x, key.y, grid)
        }
        val fix = scratch.replacement()
        val near = scratch.strip(autocorrect = false, nearWords = true).filter { it.kind == Suggestion.Kind.Word }.map { it.text }
        var question: LateQuestion? = null
        var beside: String? = null
        if (scratch.drawn.size == token.length && !before.endsWith('-')) {
            val text = scratch.token
            val word = Finished(text, text, ArrayList(scratch.drawn), null, Double.POSITIVE_INFINITY, "", false, model)
            if (next.isNotEmpty()) {
                scratch.reset("$before$token ")
                beside = scratch.revision(token, next)
                question = scratch.question(word, next, search, null)
                scratch.reset(before)
            }
            if (question == null) question = scratch.question(word, "", search, null, end = true)
        }
        val words = ArrayList<String>(2)
        fun add(reading: String) {
            val word = if (capitals) matchCase(token, reading) else reading
            if (words.size < 2 && word != token && !blocked(word) && words.none { it.equals(word, ignoreCase = true) }) words.add(word)
        }
        // A rare word is no help beside a likelier one, unless it is yours ("nexuses" for "becuase").
        fun common(word: String) = decoder.personal?.owns(word) == true ||
            model.index(lookup(word.lowercase(Locale.ROOT))).let { it < 0 || model.frequencyCost(it) <= SIMILAR_COST }
        // Nor is one with hardly a letter of this one: the whole word one key off, or a slip on each ("finite" for "tomorow").
        val own = letters(token)
        fun alike(word: String) = letters(word).let { other -> own.count { it in other } * 2 >= own.length }
        fix?.let(::add)
        beside?.let(::add)
        // The spellings late correction would weigh, by their taps and the words around: all of them for a spelling no
        // dictionary knows, only those nearly as likely for one that is a word.
        question?.ask?.candidates?.let { all ->
            val most = if (knows(token)) all[0].spatial + all[0].lm + SIMILAR_MARGIN else Double.POSITIVE_INFINITY
            for (c in all.drop(1).sortedBy { it.spatial + it.lm })
                if (c.spatial + c.lm <= most && alike(c.word) && (words.isEmpty() || common(c.word))) add(shown(c.word))
        }
        for (word in near) if (alike(word) && common(word)) add(word)
        // The model would give its choice without the capitals.
        return Reread(words, question.takeUnless { capitals })
    }
    // The key a letter with none of its own is held on: "é" on e, "œ" on o.
    private fun keyOf(c: Char): Char = when (c) {
        'œ' -> 'o'
        'æ' -> 'a'
        'ß' -> 's'
        else -> java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)[0]
    }
    /** The word that ends [before] as the keys would have it in progress: after an elision ("l'homme") the part after
     * its apostrophe, and one still waiting for the rest of its contraction ("don'") with it. Null when there is none. */
    fun wordAtEnd(before: String): String? {
        val open = before.lastOrNull()?.let { it == '\'' || it == '\u2019' } == true
        if (open && startsWord(before)) return null
        val body = if (open) before.dropLast(1) else before
        val word = currentToken(body) ?: currentToken(body.substringAfterLast('-'))
            ?.takeIf { it.length < body.length && startsWord(body.dropLast(it.length)) } ?: return null
        val rest = body.dropLast(word.length)
        val elision = word.indices.lastOrNull { (word[it] == '\'' || word[it] == '\u2019') && startsWord(rest + word.take(it + 1)) }
        val own = if (elision == null) word else word.drop(elision + 1)
        if (!open) return own
        return (own + before.last()).takeIf { model.completions(lookup(it.lowercase(Locale.ROOT)), suggestSwearWords, -1).isNotEmpty() }
    }
    /** Up to three words for the strip between words (iOS #2125): at a sentence's start three common
     * first words, after a comma or other mid-sentence mark words that start a clause, after a word
     * the likeliest next words from the word pairs with the language's commonest words filling the
     * rest; nothing after a handle, path, number or a second space, or before a space is typed.
     * `before` is the text before the cursor; a bare word counts as one just finished. Capitalised
     * as shift would be, by default at a sentence's start. */
    fun predictions(before: String, capitalize: Boolean? = null): List<String> {
        if (standIn) return emptyList()
        // An apostrophe on a word waits for the rest of it ("j'", "don'"): no next word goes there.
        if (before.lastOrNull().let { it == '\'' || it == '\u2019' } && before.getOrNull(before.length - 2)?.isLetter() == true) return emptyList()
        val text = if (endsBareWord(before)) "$before " else before
        val words = when {
            startsSentence(text) -> sentenceStarters[model.language]
            !text.last().isWhitespace() -> return emptyList()
            text.dropLast(1).lastOrNull()?.let { it in midSentenceMarks } == true -> clauseStarters[model.language]
            else -> {
                val finished = currentToken(text.dropLast(1)) ?: return emptyList()
                val previous = lookup(finished.lowercase())
                val index = model.context(previous)
                val next = if (index >= 0) model.nextWords(index, suggestSwearWords, fill = false) else emptyList()
                (next + commonWords[model.language].orEmpty()).filter {
                    it.lowercase() != previous && !model.neverSuggest.blocks(it.lowercase(), suggestSwearWords, index)
                }
            }
        }.orEmpty()
        val upper = addsCapitals && (capitalize ?: startsSentence(text))
        val out = ArrayList<String>(3)
        for (w in words) {
            val shown = if (upper) w.replaceFirstChar { it.uppercase() } else if (addsCapitals) displayed(w) else w.lowercase()
            if (out.none { it.equals(shown, ignoreCase = true) }) out.add(shown)
            if (out.size == 3) break
        }
        return out
    }

    // A model word as the strip shows it: English "i" and its contractions with their capital, own
    // spellings ("ChatGPT", "iPhone"), and a name the books nearly always capitalise ("monday" -> "Monday").
    private fun displayed(word: String): String = modelCased(word, allowDeterminer = false) ?: word

    // An Italian or French elision typed without its apostrophe, joined back up ("laltro" ->
    // "l'altro", "dellanno" -> "dell'anno", "lheure" -> "l'heure"), or null. The longest elision the
    // language has whose remainder is a reasonably common word of its own ("dellanno" gives
    // "dell'anno", never "d'ellanno"). Accents and ligatures come from the model's spelling of the
    // remainder ("lechine" -> "l'échine", "loeil" -> "l'œil"); the joined spelling itself when the books
    // list it ("neleve" -> "n'élève", "metre" -> "m'être"). A word of the model's own list stays when it
    // is no rarer than the remainder ("lune", "dune"); a run-together spelling joins when it is ("lhomme",
    // "lhistoire"). An accentless spelling of a common word keeps its spelling, and a name stays
    // ("lamoureux"), unless the decoder only adds a capital ("lorient" -> "l'orient"). Your own words
    // stay. The straight apostrophe is the strip's spelling, as suggestOnly's contractions are: shown()
    // and smartWord (KeyboardEngine) make it ’ when Labs › Keyboard › Smart quotes is on.
    private fun elided(word: String, fix: String? = null): String? {
        val elisions = ELISIONS[model.language] ?: return null
        // A spelling the keep list has (a brand, a name, slang) is typed exactly as intended: never joined.
        if (model.kept(word)) return null
        val personal = decoder.personal
        if ((personal?.index(word) ?: -1) >= 0 || personal?.owns(word) == true) return null
        val typedIndex = model.index(word)
        val foldIndex = folded(word)
        val typedValid = if (typedIndex < 0 && foldIndex < 0) model.validCost(word) else null
        val literalCost = if (typedIndex >= 0) model.unigramCost(typedIndex) else Double.POSITIVE_INFINITY
        val foldCost = if (foldIndex >= 0) model.unigramCost(foldIndex) else Double.POSITIVE_INFINITY
        // A name's own capital, except a lowercase word the decoder itself capitalises ("lorient").
        val named = model.capitals?.percent(word)?.let { it >= 95 } == true
        val caseOnly = fix != null && fix != word && fix.equals(word, ignoreCase = true) &&
            minOf(literalCost, foldCost) <= CASE_ONLY_JOIN
        for (cut in word.length - 1 downTo 1) {
            val prefix = word.substring(0, cut)
            if (prefix !in elisions) continue
            val rest = word.substring(cut)
            if (!elidesInto(model.language, prefix, rest)) continue
            // "une" is an article: "t'une" and "m'une" are no French ("tune" stays the noun).
            if (model.language == "fr" && prefix in "tmn" && rest == "une") continue
            if (truncated("$prefix'$rest")) continue
            val full = folded("$prefix'$rest")
            val fullCost = if (full >= 0) model.frequencyCost(full) else -1
            if (model.language == "fr" && typedIndex < 0 && full < 0) doubledElision(word, prefix)?.let { return it }
            val restIndex = folded(rest)
            val restFrequency = if (restIndex >= 0) model.frequencyCost(restIndex) else Int.MAX_VALUE
            val restCost: Double
            val joined: String
            if (restIndex < 0) {
                val valid = model.validCost(rest) ?: continue
                if (valid > VALID_REST_COST) continue
                restCost = valid
                joined = if (full >= 0) model.text(full) else "$prefix'$rest"
            } else {
                val common = restFrequency <= ELISION_REST_COST ||
                    (model.language == "fr" && restFrequency < FRENCH_ELISION_REST_COST && rest.length >= 3) ||
                    (full >= 0 && fullCost <= ELISION_REST_COST) ||
                    (full >= 0 && model.language == "fr" && fullCost <= FRENCH_ELISION_REST_COST)
                if (!common) continue
                if (rest.length < 2 && (full < 0 || fullCost > ELISION_REST_COST)) continue
                restCost = model.unigramCost(restIndex)
                joined = if (full >= 0) model.text(full)
                    else "$prefix'" + finite(prefix, rest, model.text(restIndex))
            }
            // A listed slur or swear stays out of an elision too (your own words are yours to offer).
            if (model.neverSuggest.blocks(rest, suggestSwearWords, -1) && personal?.owns(rest) != true) continue
            // An unknown spelling one slip from a much commoner word is that word ("noit" -> "noir", never
            // "n'oit"); the books' own joined spellings stay elisions. A rare fold-mate does not make the
            // spelling that word without its accent ("jaen" is a slip of "jean", not "jaén" unaccented).
            if (model.language == "fr" && typedIndex < 0 &&
                (foldIndex < 0 || model.frequencyCost(foldIndex) >= RARE_FOLD_MATE_COST) &&
                full < 0 && fix != null && '\'' !in fix && ' ' !in fix) {
                val fixIndex = model.index(fix.lowercase(Locale.ROOT))
                if (fixIndex >= 0 && model.unigramCost(fixIndex) + SLIP_OVER_ELISION < restCost) continue
            }
            // The letters as typed with a space in are those two words when the second is much commoner
            // than what the elision would leave ("lemois" is "le mois", not "l'émois").
            if (model.language == "fr" && typedIndex < 0 && full < 0 && fix != null &&
                fix.replace(" ", "") == word && fix.substringBefore(' ') in listOf("${prefix}e", "${prefix}a")) {
                val second = model.index(fix.substringAfter(' '))
                if (second >= 0 && model.unigramCost(second) + SLIP_OVER_ELISION < restCost) continue
            }
            if (typedIndex >= 0) {
                if (named) {
                    // A lowercase name the books also spell run together is the elision when its
                    // remainder is a common word and its own spelling is rare ("lorient", not "louvre").
                    if (literalCost < NAME_JOIN || literalCost >= NAME_JOIN_LIMIT ||
                        rest.length < NAME_REST_LENGTH || restFrequency > NAME_REST_COST) continue
                } else if (!caseOnly) {
                    // A common word typed without its accent ("tete" for "tête") is no elision, unless
                    // the joined spelling itself is a word of the model ("metre" -> "m'être").
                    if (full < 0 && foldCost + FOLDED_WORD_MARGIN < literalCost) continue
                    val high = model.language == "fr" && literalCost >= FRENCH_ELISION_JOIN_HIGH
                    val margin = if (high) FRENCH_ELISION_HIGH_MARGIN else ELISION_RUN_TOGETHER
                    if (literalCost < elisionJoinCost() || literalCost - restCost < margin) continue
                    // A pronoun elides before a verb, never a noun or a name: a spelling the model knows as
                    // typed ("sami", "tamis") joins only when the books list the joined one too.
                    if (model.language == "fr" && full < 0 && prefix in PRONOUN_ELISIONS) continue
                }
            } else if (foldIndex >= 0) {
                // A spelling only the accentless form has ("dores" for "dorés") joins when the remainder
                // is no rarer; an Italian accented form the decoder already knows stays.
                if (!caseOnly) {
                    val own = foldCost
                    val margin = if (model.language == "fr") FRENCH_FOLDED_MARGIN else ELISION_RUN_TOGETHER
                    val join = if (model.language == "fr") FRENCH_FOLDED_JOIN else elisionJoinCost()
                    if (own < join || own - restCost < margin) continue
                }
            } else if (typedValid != null) {
                val margin = when {
                    rest.length >= 4 && prefix == "d" -> FRENCH_D_LONG_MARGIN
                    rest.length >= 4 -> LONG_ELISION_MARGIN
                    else -> ELISION_MARGIN
                }
                if (typedValid - restCost < margin) continue
            }
            return joined
        }
        return null
    }
    // The likeliest reading only doubles a letter and the books list it joined, unlike the spelling as
    // typed: "lhome" is "l'homme", not "l'home".
    private fun doubledElision(word: String, prefix: String): String? {
        if (word != lookup(token.lowercase(Locale.ROOT))) return null
        val reading = decision().readings.firstOrNull()?.text ?: return null
        if (!reading.startsWith(prefix) || (1 until reading.length).none {
                reading[it] == reading[it - 1] && reading.removeRange(it, it + 1) == word }) return null
        val rest = folded(reading.substring(prefix.length))
        return if (model.index(reading) >= 0 && rest >= 0) "$prefix'" + model.text(rest) else null
    }
    // Right after j', m', n', s' or t' stands a verb, never its participle: "jeleve" is "j'élève" and
    // "mapprecie" "m'apprécie", though the books write "élevé" and "apprécié" more often.
    private fun finite(prefix: String, typed: String, spelled: String): String {
        if (model.language != "fr" || prefix !in PRONOUN_ELISIONS) return spelled
        val ending = listOf("é" to "e", "és" to "es").firstOrNull { typed.endsWith(it.second) && spelled.endsWith(it.first) } ?: return spelled
        val stem = spelled.dropLast(ending.first.length)
        val grave = stem.indexOfLast { it == 'é' || it == 'e' }.takeIf { it >= 0 }?.let { stem.replaceRange(it, it + 1, "è") }
        return listOfNotNull(stem, grave).map { it + ending.second }.firstOrNull { model.index(it) >= 0 || model.validCost(it) != null } ?: spelled
    }
    // A run-together spelling's own cost has to reach this for it to be an elision, in nats; an Italian
    // ordinary word ("duna", 13.875) is common enough to stay, a French one ("dun", 13.375) is not.
    private fun elisionJoinCost() = if (model.language == "it") ITALIAN_ELISION_JOIN else FRENCH_ELISION_JOIN
    // The model word whose letters fold to [word]'s, or -1. Walks the lexicon's trie itself, branching
    // over its accented spellings, so no second copy of the word list is held in memory.
    private fun folded(word: String): Int {
        val target = lookup(word.lowercase(Locale.ROOT))
        foldedWords[target]?.let { return it }
        val chars = baseChars()
        var best = -1
        var bestCost = Int.MAX_VALUE
        fun take(lo: Int, hi: Int, depth: Int) {
            for (i in lo until hi) if (model.length(i) == depth) {
                val cost = model.frequencyCost(i)
                if (cost < bestCost) { bestCost = cost; best = i }
            }
        }
        fun walk(lo: Int, hi: Int, depth: Int, at: Int) {
            if (at == target.length) { take(lo, hi, depth); return }
            for (code in 1..model.alphabet) {
                val piece = chars[code]
                if (piece.isEmpty() || !target.startsWith(piece, at)) continue
                val child = model.child(lo, hi, depth, code)
                if (child == 0L) continue
                val nextLo = (child ushr 32).toInt()
                val nextHi = child.toInt()
                val nextAt = at + piece.length
                if (nextAt == target.length) take(nextLo, nextHi, depth + 1)
                else walk(nextLo, nextHi, depth + 1, nextAt)
            }
        }
        walk(0, model.size, 0, 0)
        if (foldedWords.size >= 64) foldedWords.clear()
        foldedWords[target] = best
        return best
    }
    // The likeliest words that go on from [typed] once the accents left out are put in ("telepho" as "téléphone"), at
    // most two: an accent that was typed stays, and words that start just as typed are [TypingModel.completions]' own.
    // Walks the lexicon's trie as [folded] does; the strip asks twice per letter, so the last answer is kept.
    private fun accentedCompletions(typed: String): List<Int> {
        if (typed.length < ACCENT_FREE_LETTERS || '\'' in typed) return emptyList()
        accented?.let { if (it.model === model && it.typed == typed && it.swears == suggestSwearWords && it.previous == previous) return it.words }
        val chars = baseChars()
        var first = -1; var second = -1
        fun cost(i: Int) = if (i < 0) Int.MAX_VALUE else model.frequencyCost(i)
        fun walk(lo: Int, hi: Int, depth: Int, at: Int, changed: Boolean) {
            if (at == typed.length) {
                if (changed) for (i in lo until hi) {
                    val c = model.frequencyCost(i)
                    if (c >= cost(second) || model.neverSuggest.blocks(i, suggestSwearWords, previous)) continue
                    if (c < cost(first)) { second = first; first = i } else second = i
                }
                return
            }
            for (code in 1..model.alphabet) {
                val own = model.character(code) == typed[at]
                val piece = if (own) 1 else chars[code].length
                if (!own && (piece == 0 || !typed.startsWith(chars[code], at))) continue
                val child = model.child(lo, hi, depth, code)
                if (child != 0L) walk((child ushr 32).toInt(), child.toInt(), depth + 1, at + piece, changed || !own)
            }
        }
        walk(0, model.size, 0, 0, false)
        val words = listOf(first, second).filter { it >= 0 }
        accented = Accented(model, typed, suggestSwearWords, previous, words)
        return words
    }
    // An elision typed without its apostrophe whose word isn't whole yet ("lheu" as "l'heure"), only where what starts as
    // typed ([exact], the likeliest) is far rarer, as "lheureux" is. The article and the like alone: a pronoun wants a verb, which the list can't tell.
    private fun elidedCompletion(typed: String, exact: Int?): String? {
        val elisions = ELISIONS[model.language] ?: return null
        if ('\'' in typed || standIn || literalOnly || model.kept(typed)) return null
        val most = minOf(ELISION_REST_COST, if (exact == null) Int.MAX_VALUE else model.frequencyCost(exact) - ELIDED_LEAD)
        for (cut in typed.length - ACCENT_FREE_LETTERS downTo 1) {
            val prefix = typed.substring(0, cut); val rest = typed.substring(cut)
            if (prefix !in elisions || prefix in PRONOUN_ELISIONS || !elidesInto(model.language, prefix, rest)) continue
            val word = (model.completions(rest, suggestSwearWords, -1).map(::accentedTwin) + accentedCompletions(rest))
                .filter { model.frequencyCost(it) <= most }.map { model.text(it) }
                .firstOrNull { '\'' !in it && elidesInto(model.language, prefix, it) && !truncated("$prefix'$it") &&
                    it !in SwipeDecoder.Elision.BARRED[prefix].orEmpty() && it.removeSuffix("s") !in SwipeDecoder.Elision.ASPIRATED_H && it !in SwipeDecoder.Elision.ASPIRATED_H }
                ?: continue
            // One thing takes "l'": its plural is not meant.
            val one = word.dropLast(1)
            return "$prefix'" + if (prefix == "l" && word.endsWith('s') && one.length > rest.length && model.index(one) >= 0) one else word
        }
        return null
    }
    // A word the list also has without its accents, far rarer so ("evidemment"), is the accented one.
    private fun accentedTwin(word: Int): Int {
        val rare = model.frequencyCost(word)
        if (rare < ACCENT_TWIN_LEAD) return word
        val twin = folded(model.text(word))
        return if (twin >= 0 && model.frequencyCost(twin) + ACCENT_TWIN_LEAD < rare && !model.neverSuggest.blocks(twin, suggestSwearWords, previous)) twin else word
    }
    private class Accented(val model: TypingModel, val typed: String, val swears: Boolean, val previous: Int, val words: List<Int>)
    private var accented: Accented? = null
    private fun baseChars(): Array<String> {
        foldedChars?.takeIf { it.size == model.alphabet + 1 }?.let { return it }
        val chars = Array(model.alphabet + 1) { code ->
            when (val c = model.character(code)) {
                '\'' -> "'"
                'œ' -> "oe"
                'æ' -> "ae"
                'ß' -> "ss"
                else -> java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
                    .filter { it.isLetter() }.toString()
            }
        }
        foldedChars = chars
        return chars
    }
    // Whether [word] is an Italian truncation written as an elision ("un'anno", "un'altro", "buon'anno"):
    // "un", "nessun" and "buon" take no apostrophe before a masculine word ("un anno"). An elided spelling
    // counts only where the model has it, and is dropped when the two words apart, as a stored pair, are
    // TRUNCATION_MARGIN nats cheaper than it: "un'altro" 13.6 against "un" + "altro" 8.4. A word of either
    // gender stays ("un'importante" 12.0 against 11.25, "un'ulteriore" 11.25 against 10.75), as do "un'ora",
    // "un'idea" and "nessun'altra", with no masculine pair. Your own words are yours.
    private fun truncated(word: String): Boolean {
        val lower = word.lowercase(Locale.ROOT)
        val cut = lower.indexOf('\'')
        if (cut <= 0 || lower.substring(0, cut) !in TRUNCATIONS[model.language].orEmpty()) return false
        if (decoder.personal?.owns(word) == true) return false
        val elided = model.index(lower)
        if (elided < 0) return true
        val prefix = model.index(lower.substring(0, cut))
        val pair = model.pairCost(prefix, model.index(lower.substring(cut + 1)))
        return pair >= 0 && model.unigramCost(prefix) + pair + TRUNCATION_MARGIN < model.unigramCost(elided)
    }
    // Whether an elision runs into [rest]: a vowel, accents and ligatures included ("un'altra",
    // "l'uomo", "l'heure"), French y ("n'y"), and an h. Italian elides the h of the avere forms
    // alone (l'ho, l'hai, l'ha, l'hanno), never another ("l'hotel" is no elision); French elides h
    // generally ("l'homme"). "c" goes before an e ("c'est", "c'était", "c'è") and Italian's avere h
    // ("c'ho"), never "c'usage".
    private fun elidesInto(language: String, prefix: String, rest: String): Boolean {
        val c = rest[0].lowercaseChar()
        if (prefix == "c" && c !in "eéèêë" &&
            (language != "it" || c != 'h' || rest !in ITALIAN_AVERE)) return false
        if (c in "aeiouàèéìíîòóùúâêëïôûüÿœæ") return true
        if (c == 'y') return language != "it"
        return c == 'h' && (language != "it" || rest in ITALIAN_AVERE)
    }

    /** The strip while a word is typed (iOS AutocorrectEngine.suggestions): what was typed
     * ([Suggestion.Kind.Typed]), then what space will put in ([Suggestion.Kind.Fix]) or the likeliest
     * candidate, then the runner-up. An unfinished word that space leaves alone (no word yet, "th")
     * gets three candidates instead. Candidates: a suggest-only English contraction ("ill" ->
     * "I'll"), the fix of an Italian or French elision typed without its apostrophe ("laltro" ->
     * "l'altro"), the likeliest completions of a 1–3 letter word after the word before, then, for a
     * word of three letters or more, the decoder's other readings of the taps before completions by
     * frequency (after two letters the word is usually unfinished: completions first). Never what was
     * typed again. [autocorrect] off: no fix and no readings, completions only, unless [nearWords]: then what
     * space would put in and the readings are offered too, as plain words space never puts in (Keyboard ›
     * Autocorrect off, as Gboard keeps its suggestions with auto-correction off). */
    @JvmOverloads
    fun strip(autocorrect: Boolean = true, nearWords: Boolean = autocorrect): List<Suggestion> {
        if (token.length !in 1..MAX_LENGTH) return emptyList()
        val typed = Suggestion(token, Suggestion.Kind.Typed)
        // Your shortcut: what you typed and its phrase, which space puts in whatever autocorrect does.
        decoder.personal?.shortcut(lookup(token))?.let { return listOf(typed, Suggestion(it, if (settled) Suggestion.Kind.Word else Suggestion.Kind.Fix)) }
        val fix = if (autocorrect && !standIn) replacement() else null
        val near = if (!autocorrect && nearWords && !standIn) replacement() else null
        val pool = ArrayList<String>(4)
        val lower = lookup(token.lowercase())
        val showTyped = standIn || fix != null || near != null || blocked(token) || knows(lower)
        val size = if (showTyped) 2 else 3
        val lowered = !addsCapitals && token.none { it.isUpperCase() }
        fun add(word: String) {
            val s = if (lowered && decoder.personal?.owns(word) != true) word.lowercase() else word
            if (pool.size < size && !s.equals(token, ignoreCase = true) && pool.none { it.equals(s, ignoreCase = true) } &&
                !blocked(s)) pool.add(s)
        }
        fix?.let { pool.add(it) }
        near?.let {
            val s = if (lowered && decoder.personal?.owns(it) != true) it.lowercase(Locale.ROOT) else it
            if (pool.size < size && s != token && pool.none { p -> p.equals(s, ignoreCase = true) } && !blocked(s)) pool.add(s)
        }
        if (nearWords && fix == null && !standIn && model.language == "en") suggestOnly[lower]?.let { add(matchCase(token, it)) }
        // An elision typed without its apostrophe ("laltro", "dellanno"): Italian and French write the
        // article against the word. replacement() already puts it in, so with autocorrect on this adds
        // nothing; with autocorrect off it is the plain word the strip offers. A fix that splits the
        // token must be the elision's own two words ("l ho" for "l'ho"); another reading of the letters
        // ("non c'è" for "nonce", "la e" for "lae") is no elision.
        val elision = if (nearWords && !standIn && '\'' !in lower && canJoin()) elided(lower, fix) else null
        if (elision != null && (fix == null || fix.equals(elision.replace('\'', ' '), ignoreCase = true)))
            add(matchCase(token, elision))
        // Your own word, completed once two letters match, before the dictionary's: a word you added is
        // likelier what you mean than a reading's runner-up ("zor" offers "Zorbex" beside the fix "or").
        val personalCompletions = decoder.personal?.completions(lookup(token)).orEmpty()
        if (token.length >= 2) personalCompletions.firstOrNull()?.let { add(yours(it)) }
        val short = if (!standIn && token.length <= 3) model.completionsAfter(lower, previous, suggestSwearWords).map { shown(model.text(it)) } else emptyList()
        if (fix == null) short.firstOrNull { s -> pool.none { it.equals(s, ignoreCase = true) } }?.let(::add)
        val readings = nearWords && !standIn && spatial && token.length >= 2 && !protected()
        fun reading(text: String) = if (decoder.personal?.owns(text) == true) yours(text) else shown(text)
        // A reading of a token typed with no apostrophe gets no wrong truncation ("unaltro" never offers "un'altro").
        fun read() { for (r in decision().readings) if ('\'' in lower || !truncated(r.text)) add(reading(
            model.index(r.text).let { if (it >= 0 && token.length >= ACCENT_FREE_LETTERS) model.text(accentedTwin(it)) else r.text })) }
        // Nothing starts as typed, or only far rarer words, but something does with its accents ("telepho"): that first.
        val exact = if (standIn) emptyList() else model.completions(lower, suggestSwearWords, previous).map(::accentedTwin).distinct()
        val accents = if (standIn) emptyList() else accentedCompletions(lower)
        accents.firstOrNull()?.takeIf { exact.isEmpty() || model.frequencyCost(it) + ACCENT_LEAD < model.frequencyCost(exact[0]) }
            ?.let { add(shown(model.text(it))) }
        if (nearWords && !standIn) elidedCompletion(lower, exact.firstOrNull())?.let { add(shown(it)) }
        if (readings && token.length >= 3) read()
        for (s in short) add(s)
        // Your own words before the rest of the dictionary's (iOS lists UILexicon terms with them).
        for (w in personalCompletions) add(yours(w))
        for (w in exact) add(shown(model.text(w)))
        for (w in accents) add(shown(model.text(w)))
        if (readings && token.length < 3) read()
        if (pool.isEmpty()) return listOf(typed)
        val first = if (fix != null) Suggestion(fix, Suggestion.Kind.Fix) else Suggestion(pool[0], Suggestion.Kind.Word)
        val words = listOf(first) + pool.drop(1).map { Suggestion(it, Suggestion.Kind.Word) }
        return if (showTyped) listOf(typed) + words else words
    }

    // A candidate cased as the word was typed, with the capital the strip shows for names and brand spellings.
    private fun shown(word: String) = matchCase(token, displayed(word))
    /** A letter tapped at (x, y); [fast] is how fast it came after the last key (FastTaps.fast), read only while
     * Labs › Keyboard › Looser fast taps is on. */
    fun letter(text: String, x: Double, y: Double, grid: KeyGrid, fast: Double = 0.0) {
        token += text; decision = null
        if (spatial && !literalOnly && taps.size < MAX_LENGTH) {
            val loose = fastTaps?.loosening(fast) ?: 1.0
            val tap = decoder.score(grid, x, y, loose)
            val personal = adaptive?.personal(grid)
            taps.add(if (personal != null) decoder.score(personal, x, y, loose) else tap)
            drawn.add(tap)
            if (pointGrid !== grid) { pointGrid = grid; points.clear(); loosening.clear() }
            points.add(KeyPoint(x, y)); loosening.add(loose)
            if (fastTaps != null) speeds.add(fast)
            if (personal != null) personalized = true
        }
    }
    /** An apostrophe typed inside a contraction ("don't", "o'clock") keeps the word and its earlier letter taps. */
    fun apostrophe(mark: String) {
        token += mark; decision = null; physicalFix = null
    }
    /** Labs › Keyboard › Hardware keyboard: [text] as the physical keyboard made it (a capital, an accent). No tap says
     * which key was meant, so space and the closing marks read the spelling ([HardwareFixes]). */
    fun hardwareLetter(text: String) {
        physical = true; physicalFix = null
        token += text; decision = null
    }
    fun explicit(text: String) {
        onlyAccents = (onlyAccents || !literalOnly) && text.all { it.isLetter() && it.code > 127 }
        token += text; taps.clear(); drawn.clear(); points.clear(); loosening.clear(); speeds.clear(); decision = null; literalOnly = true; physicalFix = null
    }
    fun pop() {
        if (token.isEmpty()) return
        physicalFix = null
        val last = token.last()
        val letterCount = token.count { it != '\'' && it != '\u2019' }
        if (last != '\'' && last != '\u2019' && taps.size == letterCount) {
            taps.removeAt(taps.lastIndex); drawn.removeAt(drawn.lastIndex)
            if (points.isNotEmpty()) { points.removeAt(points.lastIndex); loosening.removeAt(loosening.lastIndex) }
            if (speeds.size > taps.size) speeds.removeAt(speeds.lastIndex)
        }
        token = token.dropLast(1); decision = null
    }
    private fun decision() = decision ?: guarded(decoder.decide(lookup(token.lowercase()), taps, previous, suggestSwearWords,
        letterSpaces, shifted())).also { decision = it }
    // The word's taps moved by one key, read on the drawn keys whether or not Adaptive touch reads [taps] on your own, made
    // only when the decoder asks; null while Whole word one key off is off or a tap's place on the keys isn't known.
    private fun shifted(): (() -> List<List<SpatialDecoder.Tap>>)? {
        val grid = pointGrid
        if (!shiftedWords || grid == null || points.size != drawn.size || drawn.size != token.length) return null
        var made: List<List<SpatialDecoder.Tap>>? = null
        return { made ?: ShiftedHand.taps(decoder, grid, points, loosening).also { made = it } }
    }
    // Adaptive touch's centres rank the readings, but space corrects a word only when the drawn centres would correct it
    // too, and puts in their reading unless yours also clears their margin: never a correction the keyboard wouldn't make
    // without them. Stricter than iPhone's AutocorrectEngine.decoderBaselineKeys, whose margin check alone let a reading
    // the drawn centres never consider change a word they leave ("sun" to "su", "Mary" to "Matt" in the gate).
    private fun guarded(personal: SpatialDecoder.Decision): SpatialDecoder.Decision {
        val replace = personal.replace
        if (!personalized || replace == null || adaptive?.guards == false) return personal
        val typed = lookup(token.lowercase())
        val own = decoder.decide(typed, drawn, previous, suggestSwearWords, letterSpaces, shifted()).replace
        val kept = when {
            own == null -> null
            own.equals(replace, ignoreCase = true) -> replace
            decoder.replaces(replace, typed, drawn, previous, suggestSwearWords) == true -> replace
            else -> own
        }
        return if (kept == replace) personal else SpatialDecoder.Decision(kept, personal.readings)
    }
    // Your own words are always yours to offer, as iOS offers UILexicon terms.
    private fun blocked(spelling: String) = model.neverSuggest.blocks(lookup(spelling.lowercase()), suggestSwearWords, previous) &&
        decoder.personal?.owns(spelling) != true
    /** The key a touch near a key's edge presses (iOS FullKeyboardEngine.key(at:), #2091): the key it
     * landed on ([hit]), or a neighbouring letter whose touch area is within [REACH] of it and which
     * is enough likelier to come next in the word, by the word list ("th" then a touch on the e/d
     * border types e). [near] gives each neighbouring letter's distance from the touch to its touch
     * area, in dp (iOS's points), only those under [REACH]; [keys] is every letter on the keyboard,
     * so a letter without a key of its own counts as its base letter's (é as e). Only while
     * autocorrect is on in a word field, never with caps lock; the keyboard decides that. */
    fun likelierKey(before: String, hit: Char, near: Map<Char, Double>, keys: Collection<Char>): Char {
        if (standIn || near.isEmpty()) return hit
        val token = currentToken(before)
        if (token == null && before.lastOrNull()?.let { it.isLetterOrDigit() || it == '\'' || it == '\u2019' } == true) return hit
        return likelierKey(token, if (token == null) before else before.dropLast(token.length), hit, near, keys)
    }
    /** [likelierKey]'s letter from the word this keyboard is already typing ([token]) and the text before it ([before],
     * as [reset] was given it), so the app's field is never read for it: getTextBeforeCursor waits on the app's main
     * thread, up to 2 s on a busy app. The keyboard resets the word whenever the caret moves where it did not expect it
     * ([KeyboardEngine.updateSelection]), so it is the field's word whenever this is asked. */
    fun likelierKey(hit: Char, near: Map<Char, Double>, keys: Collection<Char>): Char {
        if (standIn || near.isEmpty()) return hit
        val typed = token.takeIf { it.isNotEmpty() }
        if (typed == null && before.lastOrNull()?.let { it.isLetterOrDigit() || it == '\'' || it == '\u2019' } == true) return hit
        return likelierKey(typed, before, hit, near, keys)
    }
    // [token] is the word right before the cursor, or null; [rest] is the text before it.
    private fun likelierKey(token: String?, rest: String, hit: Char, near: Map<Char, Double>,
                            keys: Collection<Char>): Char {
        val continuations = model.continuations(lookup((token ?: "").lowercase())) ?: return hit
        val keyed = keys.mapTo(HashSet()) { model.code(it.lowercaseChar()) }
        val mass = DoubleArray(continuations.size)
        for (code in 1 until continuations.size) if (continuations[code] > 0)
            mass[if (code in keyed) code else model.bases[code]] += continuations[code]
        val total = mass.sum()
        // Right after an elided article or pronoun ("l", "qu"), the apostrophe key is the likeliest: the
        // books split the commonest elisions off ("l'", "d'"), so the word list can't say so itself.
        val elided = token != null && lookup(token.lowercase()) in ELISIONS[model.language].orEmpty() &&
            rest.lastOrNull().let { boundary(it) }
        if (elided && model.apostrophe != 0) mass[model.apostrophe] = maxOf(mass[model.apostrophe], total)
        fun odds(c: Char) = model.code(c.lowercaseChar()).takeIf { it != 0 }?.let { kotlin.math.ln(mass[it] + total * 1e-4) }
        var best = hit
        var bestScore = odds(hit) ?: return hit
        for ((c, distance) in near) {
            if (distance >= REACH) continue
            val score = (odds(c) ?: continue) - ODDS_PER_DP * distance
            if (score > bestScore) { best = c; bestScore = score }
        }
        return if (hit.isUpperCase()) best.uppercaseChar() else best
    }

    /** Whether a letter typed after `before` starts a word the keyboard should read: after a space or
     * an opening mark (`boundary`), and in French and Italian also right after an elided article
     * or pronoun ("l'", "qu'", "dell'"), so "l'hpmme" is read as "homme" after "l'". */
    fun startsWord(before: String): Boolean {
        val last = before.lastOrNull()
        if (last == '\'' || last == '\u2019') {
            val prev = before.getOrNull(before.length - 2)
            if (prev == null || !prev.isLetterOrDigit()) return true
            val elisions = ELISIONS[model.language] ?: return false
            val prefix = before.dropLast(1).takeLastWhile { it.isLetter() }.lowercase(Locale.ROOT)
            return prefix in elisions && before.dropLast(1 + prefix.length).lastOrNull().let { boundary(it) }
        }
        return boundary(last) || compound(before)
    }

    // Whether [before] ends in the hyphen of a compound still being typed ("well-", "peut-", "mother-in-"): words of
    // letters alone back to a space or an opening mark, never a flag, an address, a file name or a number.
    private fun compound(before: String): Boolean {
        if (before.lastOrNull() != '-') return false
        val first = before.dropLast(1).takeLastWhile { !boundary(it) }
        return first.firstOrNull()?.isLetter() == true && first.last().isLetter() && "--" !in first &&
            first.all { it.isLetter() || it == '-' || it == '\'' || it == '\u2019' }
    }
    // The second half of a compound changes less readily than a word: it needs four letters, stays one word, and takes no
    // capital of its own. A name's half ("Smith-Jonse") and the halves that are no words alone ("willy-nilly") stay.
    private fun compoundPart(fix: String): String? {
        if (token.length < COMPOUND_LETTERS || ' ' in fix || token.any { it.isUpperCase() } || lookup(token) in COMPOUND_ONLY) return null
        if (decoder.personal?.owns(fix) == true) return fix
        return fix.lowercase(Locale.ROOT).takeIf { it != token }
    }

    /** Your text replacement whose shortcut ends `before` (the text before the cursor), from the personal
     * dictionary: on space, a closing mark or return, put it in before anything else, autocorrect on
     * or off (iOS #2152, #2173). Null when no shortcut ends the text. */
    fun textReplacement(before: String): Correction? = decoder.personal?.replacement(before)
    // A capitalised word of yours that is also an ordinary lowercase word ("Will", "Bill") stays
    // lowercase when typed so, as iOS's withoutStrayCapital.
    private fun ordinary(word: String) = word.lowercase().let { model.index(it) >= 0 && (model.capitals?.percent(it) ?: -1) < 95 }
    private fun yours(word: String): String =
        if (token.firstOrNull()?.isUpperCase() != true && word.drop(1).none { it.isUpperCase() } && ordinary(word)) word.lowercase()
        else matchCase(token, word)
    fun literalChip(suggestions: List<String>) = token.takeIf { it.isNotEmpty() && (suggestions.isEmpty() || blocked(it)) }
    private fun protected() = token.drop(1).any { it.isUpperCase() } ||
        (model.language == "en" && token.lowercase() in shorthand)
    private fun cased(s: String) =
        if (token.firstOrNull()?.isUpperCase() == true && s.drop(1).none { it.isUpperCase() })
            s.replaceFirstChar { it.uppercase(Locale.ROOT) }
        else s
    /** What space puts in place of the word alone, or null. */
    fun replacement(): String? {
        if (untouched) return null
        val fix = wholeReplacement() ?: return null
        return if (before.endsWith('-')) compoundPart(fix) else fix
    }
    private fun wholeReplacement(): String? {
        val fix = withCapitals()
        val lower = lookup(token.lowercase(Locale.ROOT))
        val elision = if (canJoin()) elided(lower, fix) else null
        val chosen = when {
            elision != null -> cased(elision)
            fix == null -> return null
            othersWord(fix) -> sameLettersReading() ?: return null
            else -> articleAndWord(lower, fix) ?: fix
        }
        if (addsCapitals || token.any { it.isUpperCase() } || decoder.personal?.owns(chosen) == true)
            return chosen.takeIf { it != token }
        return chosen.lowercase(Locale.ROOT).takeIf { it != token }
    }
    // A French "le" run into a common word, typed in lowercase, is those two words rather than the very
    // rare surname spelled so ("lechat"); commoner surnames ("lenoir", "leroy") stay.
    private fun articleAndWord(word: String, fix: String): String? {
        if (model.language != "fr" || !word.startsWith("le") || word.length < 5) return null
        if (token.any { it.isUpperCase() } || fix == token || !fix.equals(word, ignoreCase = true) || !canJoin()) return null
        val name = model.index(word)
        if (name < 0 || model.frequencyCost(name) < RARE_SURNAME_COST) return null
        val rest = word.substring(2)
        val noun = model.index(rest)
        if (noun < 0 || model.frequencyCost(noun) > COMMON_AFTER_ARTICLE || (model.capitals?.percent(rest) ?: 0) >= 95) return null
        return "le $rest"
    }
    // Whether the word may become an elision at all: no capital of its own inside, no apostrophe yet, and
    // not your word, a shortcut, a blocked word, or one the second typing language owns.
    private fun canJoin(): Boolean {
        if (standIn || token.isEmpty() || literalOnly || ELISIONS[model.language] == null) return false
        if (blocked(token)) return false
        if (token.length < 2 || token.drop(1).any { it.isUpperCase() }) return false
        if (token.any { it.isDigit() }) return false
        val lower = lookup(token.lowercase(Locale.ROOT))
        if ('\'' in lower) return false
        if (lower in shorthand) return false
        val personal = decoder.personal
        if (personal?.shortcut(lookup(token)) != null) return false
        if (personal?.index(lower)?.let { it >= 0 } == true || personal?.owns(lower) == true) return false
        val other = otherKnows ?: return true
        val own = knows(token) && (model.language == "en" || lower !in shorthand)
        return own || !other(lower)
    }
    // When the second typing language owns the word and the decoder's top fix changes letters,
    // still allow the likeliest reading that only adds an accent or apostrophe ("wont" -> "won't").
    private fun sameLettersReading(): String? {
        if (!spatial || literalOnly || physical) return null
        val typed = lookup(token.lowercase(Locale.ROOT))
        val target = letters(token)
        for (r in decision().readings) {
            if (letters(r.text) != target || blocked(r.text)) continue
            if (decoder.replaces(r.text, typed, taps, previous, suggestSwearWords) == true) return cased(r.text)
        }
        return null
    }
    // A word the second typing language spells, and this one doesn't, is never made another word: only an accent or
    // an apostrophe may go in. Your shortcuts still expand.
    private fun othersWord(fix: String): Boolean {
        val other = otherKnows ?: return false
        // English's shorthand ("fyi", "ngl") keeps only English's own space from changing it, so it counts here only there.
        val own = knows(token) && (model.language == "en" || lookup(token.lowercase()) !in shorthand)
        if (decoder.personal?.shortcut(lookup(token)) != null || own) return false
        if (!other(lookup(token.lowercase(Locale.ROOT)))) return false
        return letters(fix) != letters(token)
    }
    private fun letters(text: String) =
        java.text.Normalizer.normalize(text.lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD).filter { it.isLetter() }
    private fun followsFrench() = before.takeLastWhile { it !in ".!?\n" }.lowercase(Locale.ROOT)
        .split(' ', ',').filter { it.isNotEmpty() }.takeLast(3).any { it in FRENCH_BEFORE_DONT }
    private fun withCapitals(): String? {
        // A stand-in changes nothing on space or a mark: English's fixes and your own spellings alike wait
        // for a layout or a language with a model. Your shortcuts go in through textReplacement before it.
        if (standIn || token.isEmpty()) return null
        val personal = decoder.personal
        personal?.shortcut(lookup(token))?.let { return it }
        // Your own word: never corrected into another, and spelled your way ("github" -> "GitHub").
        personal?.index(lookup(token))?.takeIf { it >= 0 }?.let { return yours(personal.text(it)).takeIf { s -> s != token } }
        if (literalOnly || blocked(token)) return null
        val lower = lookup(token.lowercase(Locale.ROOT))
        val allCaps = token.length >= 2 && token.all { it.isUpperCase() }
        if (token.drop(1).any { it.isUpperCase() } && !allCaps) return null
        if (model.language == "en" && lower in shorthand) return null
        // A Portuguese verb after a word that says a verb follows stays the verb ("ela pratica", not "prática").
        if (ContextWords.keepsVerb(model.language, lower, previousText)) return null
        // "dont" after French words is the French one, not a contraction missing its apostrophe.
        if (model.language == "en" && lower == "dont" && followsFrench()) return null
        // A word the same letters spell with an apostrophe or an accent, or one that sounds alike,
        // chosen by the word before when it says so clearly ("yes id" -> "yes I'd", "the id" stays).
        if (!allCaps && '\'' !in token && '\u2019' !in token) ContextWords.choice(model, token, previousText, null, sentenceStart)
            ?.takeUnless(::blocked)?.let { return it }
        if (model.language == "en") {
            englishFixes[lower]?.takeUnless(::blocked)?.let { return if (allCaps) {
                if (token.length >= 3) it.uppercase(Locale.ROOT) else null
            } else cased(it) }
        }
        if (model.language == "fr") {
            frenchFixes[lower]?.takeUnless(::blocked)?.let { return if (allCaps) {
                if (token.length >= 3) it.uppercase(Locale.ROOT) else null
            } else cased(it) }
        }
        if (allCaps) return null
        // A word typed on a physical keyboard has no taps to read: its spelling, the word before and the lists decide,
        // never the keys (Labs › Keyboard › Hardware keyboard).
        if (physical && taps.isEmpty()) return spellingFix() ?: capitalised(token)
        if (!spatial) return capitalised(token)
        // A name, day or place typed in lowercase takes its capital ("mary" -> "Mary", "paros" -> "Paris"),
        // a German noun takes its capital ("haus" -> "Haus"), English "i'm"/"i'll" take "I", and a word with
        // a spelling of its own takes it ("github" -> "GitHub", "Chatgpt" -> "ChatGPT").
        val fix = decision().replace?.let { if (decoder.personal?.owns(it) == true) yours(it) else cased(it) } ?: return capitalised(token)?.takeUnless { secondHalfOfLowercaseName() }
        if (' ' in fix) {
            val words = fix.split(' ')
            return words.mapIndexed { i, w ->
                val prev = if (i == 0) previousText else words[i - 1].lowercase(Locale.ROOT)
                val allowDet = letterSpaces && model.language == "de"
                modelCased(w, prev, allowDeterminer = allowDet) ?: w
            }.joinToString(" ")
        }
        return capitalised(fix) ?: fix
    }

    // "jean" and "marie" stay lowercase as ordinary words, so the name right after one typed that way does
    // too: never "jean Luc". A spelling of the word's own still applies.
    private fun secondHalfOfLowercaseName() = model.language == "fr" &&
        before.trimEnd().substringAfterLast(' ') in LOWERCASE_FIRST_NAMES &&
        model.spellings?.of(lookup(token.lowercase(Locale.ROOT))) == null

    /** Labs › Keyboard › Hardware keyboard: the word as space should spell it ([HardwareFixes]), cased as the strip shows
     * it — a name or a brand with its own spelling, a capital typed kept — or null to leave it exactly as typed. */
    private fun spellingFix(): String? {
        physicalFix?.let { if (it.first == token) return it.second }
        val now = HardwareFixes.fix(model, decoder.personal, lookup(token.lowercase(Locale.ROOT)), previousText,
            suggestSwearWords) { blocked(it) }?.let { capitalised(it) ?: cased(it) }
        physicalFix = token to now
        return now
    }

    /** A swiped reading ([SwipeReader]'s: the model's lowercase spelling, a contraction such as "I'm", or your own
     * word) as it goes in mid-sentence after [previous] (lowercase, or null), iPhone Hox's swipeCased: "i" and its
     * contractions, names the books nearly always capitalise and German nouns take their capital (as the tap decoder
     * gives them), your own words keep your spelling unless that is an ordinary word with a stray capital ("Will").
     * With Auto-capitalisation off, no capital you didn't type, your own spellings aside. */
    fun swiped(reading: String, previous: String?): String {
        val own = decoder.personal?.owns(reading) == true
        if (!addsCapitals) return if (own) reading else reading.lowercase(Locale.ROOT)
        if (own) return if (reading.drop(1).none { it.isUpperCase() } && ordinary(reading)) reading.lowercase(Locale.ROOT) else reading
        val lower = reading.lowercase(Locale.ROOT)
        modelCased(lower, previous, allowDeterminer = true)?.let { return it }
        // A joined form the list lacks ("l'angleterre"): the word after the apostrophe takes its own capital.
        val at = lower.indexOf('\'')
        if (model.language != "fr" || at <= 0 || model.index(lower) >= 0) return lower
        return lower.substring(0, at + 1) + swiped(lower.substring(at + 1), null)
    }

    // Canonical mid-sentence model casing across display, tap autocorrect, multi-word splits and swipes.
    private fun modelCased(word: String, before: String? = previousText, allowDeterminer: Boolean = true): String? {
        val lower = lookup(word.lowercase(Locale.ROOT))
        if (model.language == "en" && (lower == "i" || lower.startsWith("i'")))
            return ("I" + word.drop(1)).takeIf { it != word }
        if (lower.length < 2) return null
        model.spellings?.of(lower)?.let { return it.takeIf { s -> s != word } }
        if (word != word.lowercase(Locale.ROOT)) return null
        // An ordinary word that shares its spelling with a name ("peter", "nice") never takes a
        // capital from the name-share list alone; own spellings above still apply.
        if (model.neverCapital(lower)) return null
        val share = model.capitals?.percent(lower) ?: return null
        if (share < 95 && !(allowDeterminer && model.language == "de" && share >= 50 && before in germanDeterminers)) return null
        val first = word.first().uppercase(Locale.ROOT)
        return if (first.length == 1) (first + word.drop(1)).takeIf { it != word } else null
    }

    private fun capitalised(word: String, before: String? = previousText): String? =
        modelCased(word, before, allowDeterminer = true)

    /** What a space (or a closing mark, [ending]) does as it finishes the word: the word's own fix,
     * the word before revised now that this one follows ("well see" -> "we'll see"), or both words
     * joined when the space between them was tapped for a letter ("deli ate" -> "delicate"). Null
     * leaves the text as typed. [space] is where the space bar was tapped, in [grid]'s coordinates.
     * [commit] spells a replacement as it will actually go in (Labs › Keyboard › Smart quotes turns
     * its apostrophes into ’), so the word kept for the next word's revision is the one inserted.
     * Call it once per space or mark, then `reset` with the text after it. */
    @JvmOverloads
    fun finish(ending: Char = ' ', space: KeyPoint? = null, grid: KeyGrid? = null,
               commit: (String) -> String = { it },
               blocked: (String, String) -> Boolean = { _, _ -> false }): Correction? {
        val word = finished
        finished = null; pending = null; question = null; last = null
        if (standIn || token.isEmpty() || (ending == '.' && token.lowercase(Locale.ROOT) in abbreviations)) return null
        var result: Correction? = null
        // Joins read the taps on the drawn keys alone: Adaptive touch never joins two words its own way.
        if (word?.taps != null && word.space != null && spatial && !literalOnly && drawn.size == token.length &&
            !word.kept && listOf(word.typed, token).none {
                it.lowercase(Locale.ROOT) in shorthand || decoder.personal?.owns(it) == true ||
                    model.kept(it.lowercase(Locale.ROOT))
            }) {
            val prev = previousWord(before.dropLast(word.text.length + 1)).takeIf { it.isNotEmpty() }
            decoder.merge(word.typed.lowercase(Locale.ROOT), word.taps, word.space, word.reach, token.lowercase(Locale.ROOT), drawn,
                model.context(prev.orEmpty()), knows(word.typed), knows(token), suggestSwearWords)?.let { merged ->
                val joined = Correction(word.text + " " + token, matchCase(word.typed, merged))
                if (!blocked(joined.original, commit(joined.replacement))) result = joined
            }
        }
        if (result == null) {
            val fix = replacement()?.takeUnless { blocked(token, commit(it)) }
            val now = fix ?: token
            // A word typed or corrected with an apostrophe is left as it is, whether that apostrophe
            // is straight or the smart ’ (Labs › Keyboard › Smart quotes), and so is a Portuguese word
            // typed with an accent held for it.
            val revised = if (word != null && word.accented) {
                modelSearch?.takeIf { it.unknown }?.let { question = question(word, now, it, null) }
                if (question == null) lateSkip(word, now, "kept-flag")
                null
            } else if (word != null && !word.kept && '\'' !in lookup(word.typed) &&
                !ContextWords.keepsTypedAccent(model.language, word.typed)) {
                val own = revision(word.text, now)
                when {
                    own != null -> { lateSkip(word, now, "contextwords"); own.takeUnless { blocked(word.text + " " + token, commit("$it $now")) } }
                    lateCorrection -> {
                        val late = if (sampleLateRevision) {
                            val started = System.nanoTime()
                            lateRevision(word, now).also { lateRevisionSamples.add(System.nanoTime() - started) }
                        } else lateRevision(word, now)
                        modelSearch?.let { question = question(word, now, it, late) }
                        if (question != null) null else late?.takeUnless { blocked(word.text + " " + token, commit("$it $now")) }
                    }
                    else -> null
                }
            } else {
                if (word != null) lateSkip(word, now, if (word.kept) "kept-flag" else "typed-apostrophe-or-accent")
                null
            }
            if (ending in END_MARKS && revised == null && lateCorrection) last = lastQuestion(ending, now, fix)
            if (fix != null || revised != null)
                result = Correction((if (revised != null) word!!.text + " " else "") + token, (revised?.let { "$it " } ?: "") + now)
        }
        result = result?.let { Correction(it.original, commit(it.replacement)) }
            ?.takeUnless { blocked(it.original, it.replacement) }
        if (ending == ' ') remember(result, space, grid)
        return result
    }

    // The word before, revised now that `next` follows it, or null: words the context decides
    // (`ContextWords`); a word typed with its own apostrophe never gets here.
    private fun revision(text: String, next: String): String? {
        if (!ContextWords.decides(model.language) || text.isEmpty() || (model.language == "en" && text.length < 2)) return null
        if (decoder.personal?.owns(lookup(text)) == true) return null
        if (model.kept(lookup(text).lowercase(Locale.ROOT))) return null
        // ContextWords knows the straight spellings, so a word inserted with a smart apostrophe
        // ("it’s") is looked up by the straight one ("it's").
        val key = lookup(text)
        // Typed in capitals, left alone; one capital letter is a sentence's start ("E andato" -> "È andato").
        if (text.length >= 2 && text == text.uppercase() && text != text.lowercase() && !key.startsWith("I'")) return null
        val rest = before.dropLast(text.length + 1)
        val prev = previousWord(rest).takeIf { it.isNotEmpty() }
        val choice = ContextWords.choice(model, key, prev, next.substringBefore(' ').lowercase(), startsSentence(rest)) ?: return null
        if (model.neverSuggest.blocks(choice.lowercase(), suggestSwearWords, model.context(prev.orEmpty()))) return null
        return if (addsCapitals || text.first().isUpperCase()) choice else choice.lowercase().takeIf { it != key }
    }

    // The word a closing mark just finished, reading [now], as a question of its own.
    private fun lastQuestion(ending: Char, now: String, fix: String?): LateQuestion? {
        val search = modelSearch?.takeIf { it.unknown } ?: return null
        if (before.endsWith('-')) return null
        if (now.any { !it.isLetter() && it != '\'' && it != '\u2019' }) return null
        val sameLetters = now.count { it.isLetter() } == token.length
        val tapped = spatial && !literalOnly && drawn.size == token.length
        val owned = decoder.personal?.owns(now) == true
        val word = Finished(now, if (sameLetters) token else now, if (sameLetters && tapped) ArrayList(drawn) else null, null,
            Double.POSITIVE_INFINITY, before + now, fix == null && (literalOnly || owned), model,
            if (!sameLetters && tapped) token else null, if (!sameLetters && tapped) ArrayList(drawn) else null,
            fix == null && onlyAccents && literalOnly && model.language == "fr" && now.all(Char::isLetter) && !owned)
        return question(word, "", search, null, end = true)
    }

    // Benchmark only: tells [lateExit] why the word before was left alone without scoring; always null.
    private fun skip(word: Finished, next: String, reason: String): String? { lateSkip(word, next, reason); return null }
    private fun lateSkip(word: Finished, next: String, reason: String) {
        val hook = lateExit ?: return
        val left = if (before.length >= word.text.length + 1) before.dropLast(word.text.length + 1) else ""
        hook(LateExit(left, word.text, next.substringBefore(' '), reason))
    }

    // The same word before, read by the wider search for the model: null when there is nothing to choose among.
    private fun question(word: Finished, next: String, search: LateSearch, stage1: String?, end: Boolean = false): LateQuestion? {
        val started = if (sampleLateRevision) System.nanoTime() else 0L
        var scored: LateDump? = null
        lateRevision(word, next, search, quiet = true, end = end) { scored = it }
        if (sampleLateRevision) lateSearchSamples.add(System.nanoTime() - started)
        val d = scored ?: return null
        if (d.candidates.size < 2 && d.glued == null) return null
        return LateQuestion(LateAsk(model.language, d.left, d.word, d.next, d.candidates, before.length >= windowed,
            careful = end || model.index(d.candidates[0].word) < 0 || (d.glued != null && model.index(d.glued.word) < 0), glued = d.glued), word.text, token, next, stage1, ::partsCased)
    }

    // The words of a late split with the capitals each takes on its own ("I", "Paris"), as an instant split gives them.
    private fun partsCased(split: String): String {
        if (!addsCapitals) return split
        val words = split.split(' ')
        return words.mapIndexed { i, w -> modelCased(w, words.getOrNull(i - 1), allowDeterminer = false) ?: w }.joinToString(" ")
    }

    /** The word before the one just finished was rewritten after its space: the text before the cursor read
     * [previous], that word and a space, and now reads [revised] there. */
    fun lateApplied(previous: String, revised: String) {
        val p = pending ?: return
        val tail = p.text + " "
        if (!p.anchor.endsWith("$previous $tail")) return
        val anchor = p.anchor.dropLast(previous.length + 1 + tail.length) + "$revised $tail"
        pending = Finished(p.text, p.typed, p.taps, p.space, p.reach, anchor, p.kept, p.model, p.rawTyped, p.rawTaps, p.accented)
    }

    /** The text before the word in progress. */
    val textBefore get() = before

    /** Text on the left of the word in progress changed from [old] to [new], up to where the word starts. The word itself,
     * its taps and what it reads as stay: the word right before it is the same one. */
    fun leftChanged(old: String, new: String) {
        if (token.isNotEmpty() && before.endsWith(old)) before = before.dropLast(old.length) + new
    }

    // The word a space finished, revised now that `next` shows it was wrong ("I want to by some" ->
    // "buy"), or null to leave it. Candidates: the word as it reads, the typed letters, the taps'
    // own spatial readings and its LateWords confusion spellings, each scored by its taps plus the
    // word pairs on both sides. The cheapest beats the current reading by LateWords.margin, has a
    // stored pair with the next word, and that pair must favour it over the current reading.
    // With [end] a mark closed the word and nothing follows it: it is only ever scored for [report], never revised here.
    // [report] gets the scored candidates; [quiet] keeps the benchmark's exit hook out of a second search.
    private fun lateRevision(word: Finished, next: String, search: LateSearch = LateSearch.narrow(), quiet: Boolean = false, end: Boolean = false,
                             report: ((LateDump) -> Unit)? = lateDump): String? {
        fun skip(word: Finished, next: String, reason: String): String? { if (!quiet) lateSkip(word, next, reason); return null }
        if (standIn || (word.kept && !(search.unknown && word.accented)) || model.language !in LateWords.enabledLanguages) return skip(word, next, "disabled-or-standin")
        // A second-language switch keeps the finished word revisable, but it was read with the other model:
        // its taps' key codes are not this model's, and its words are not this language's.
        if (word.model !== model) return skip(word, next, "other-model")
        if ('\'' in lookup(word.typed)) return skip(word, next, "typed-apostrophe")
        val nextWord = next.substringBefore(' ').trimEnd { endsWord(it) }
        if (!end && (nextWord.isEmpty() || nextWord.any { !it.isLetter() && it != '\'' && it != '\u2019' })) return skip(word, next, "next-not-letters")
        val text = word.text
        val c0 = lookup(text.lowercase(Locale.ROOT))
        if (model.language == "en" && c0.length < 2) return skip(word, next, "c0-one-letter")
        val raw = search.rawTaps && word.taps == null && word.rawTaps != null
        val typedLower = lookup((if (raw) word.rawTyped!! else word.typed).lowercase(Locale.ROOT))
        // Your own words, the keep list, shorthand and capitals stay as they are.
        val personal = decoder.personal
        if (personal?.owns(text) == true || personal?.owns(lookup(word.typed)) == true) return skip(word, next, "kept-personal-keep")
        if ((personal?.index(c0) ?: -1) >= 0 || (personal?.index(typedLower) ?: -1) >= 0) return skip(word, next, "kept-personal-keep")
        if (model.kept(c0) || model.kept(typedLower)) return skip(word, next, "kept-personal-keep")
        if (model.language == "en" && c0 in shorthand) return skip(word, next, "kept-personal-keep")
        if (text.any { it.isLetter() } && text.all { !it.isLetter() || it.isUpperCase() }) return skip(word, next, "all-capitals")
        if (!end && before.length < text.length + 1) return skip(word, next, "before-too-short")
        val rest = if (end) before else before.dropLast(text.length + 1)
        // A capital mid-sentence is a name; one at a sentence's start carries over to the fix.
        if (text.any { it.isUpperCase() } && !startsSentence(rest)) return skip(word, next, "capital-mid-sentence")
        val prev = previousWord(rest).takeIf { it.isNotEmpty() }
        val prevIdx = if (prev == null) -1 else model.context(prev)
        val nextLower = lookup(nextWord.lowercase(Locale.ROOT))
        val nextIdx = if (end) -1 else model.index(nextLower)
        if (!end && nextIdx < 0) return skip(word, next, "next-word-unknown")
        val c0Idx = model.index(c0)
        // Without the model an unknown word stays; with it, one of three letters or more that is no name, no real word
        // outside the list and no word of your second typing language may be asked about.
        val contractions = if (search.unknown) LateWords.contractions(model.language, c0) else emptyList()
        // An accent held for a word the list has is the typist's choice.
        if (c0Idx >= 0 && word.accented) return skip(word, next, "kept-flag")
        if (c0Idx < 0 && !(search.unknown && (c0.length >= 3 || contractions.isNotEmpty()) && c0.all { it.isLetter() } && text.drop(1).none { it.isUpperCase() } &&
                !model.known(c0) && !model.known(typedLower) && otherKnows?.invoke(c0) != true))
            return skip(word, next, "c0-unknown")
        val taps = if (raw) word.rawTaps else word.taps
        val spatialC0 = if (taps == null) 0.0 else decoder.spatialCost(c0, taps)
        // The taps cannot read as the current word (a rule wrote it): no margin can be measured, leave it.
        if (spatialC0.isInfinite()) return skip(word, next, "spatialC0-infinite")
        // Each candidate with the spatial cost it reads at; a spelling reached twice keeps the cheaper read.
        val spatial = LinkedHashMap<String, Double>()
        val indices = HashMap<String, Int>()
        fun index(spelling: String) = indices.getOrPut(spelling) { model.index(spelling) }
        fun add(candidate: String, cost: Double) {
            val old = spatial[candidate]
            if (old == null || cost < old) spatial[candidate] = cost
        }
        fun usable(candidate: String): Boolean {
            val idx = index(candidate)
            return idx >= 0 && !model.neverSuggest.blocks(idx, suggestSwearWords, prevIdx) &&
                personal?.owns(candidate) != true
        }
        add(c0, spatialC0)
        if (typedLower != c0 && usable(typedLower))
            add(typedLower, if (taps == null) 0.0 else decoder.spatialCost(typedLower, taps))
        val lmW = decoder.lmWeight
        // A pair the model does not store after a known word costs LateWords.unseenPair more.
        val unseen = LateWords.unseenPair(model.language)
        fun pairs(a: Int, b: Int) = model.languageCost(a, b) +
            if (a >= 0 && model.pairCost(a, b) < 0) unseen else 0.0
        fun follows(idx: Int) = if (end) 0.0 else pairs(idx, nextIdx)
        // An unknown word has no pairs: the model learned it at this cost on each side.
        val leftC0 = if (c0Idx >= 0) pairs(prevIdx, c0Idx) else LateWords.UNKNOWN_PAIR
        val rightC0 = if (end) 0.0 else if (c0Idx >= 0) pairs(c0Idx, nextIdx) else LateWords.UNKNOWN_PAIR
        val lmC0 = lmW * (leftC0 + rightC0)
        if (taps != null) {
            val pool = maxOf(LateWords.READING_POOL, LateWords.MAX_READINGS)
            // English apostrophe words and one-letter words stay with ContextWords, as in LateWords.candidates.
            val readings = decoder.alternatives(typedLower, taps, prevIdx, suggestSwearWords, pool)
                .map { (reading, sp) -> lookup(reading.lowercase(Locale.ROOT)) to sp }.distinctBy { it.first }
                .filter { (reading, _) -> usable(reading) && reading != c0 &&
                    !(model.language == "en" && ('\'' in reading || reading.length < 2)) }
            // Rank by the search's own tap cost plus both pairs (key computed once); measure only the kept ones.
            val kept = if (LateWords.READING_POOL <= 0) readings.map { it.first } else readings
                .map { (reading, sp) -> val idx = index(reading); reading to sp + lmW * (pairs(prevIdx, idx) + follows(idx)) }
                .sortedBy { it.second }.take(LateWords.MAX_READINGS).map { it.first }
            for (reading in kept) {
                val sp = decoder.spatialCost(reading, taps)
                if (sp.isFinite()) add(reading, sp)
            }
        }
        for (source in listOf(c0, typedLower)) {
            for (candidate in LateWords.candidates(model.language, source, model, search.extra)) {
                if (!usable(candidate)) continue
                // A confusion spelling costs what its taps read, or what typing the current word
                // exactly and meaning the other one costs, whichever is cheaper.
                val own = if (taps != null) decoder.spatialCost(candidate, taps) else Double.POSITIVE_INFINITY
                add(candidate, minOf(own, spatialC0 + LateWords.confusionCost(model.language)))
            }
        }
        for (candidate in contractions) if (usable(candidate)) add(candidate, spatialC0 + LateWords.confusionCost(model.language))
        // Spellings one edit from the current word and from the letters typed, the cheapest search.edits by
        // taps plus both word pairs (as the kept readings), apart from those already in. A spelling the taps cannot
        // read at all (a slipped key far from the one meant) costs what its source costs plus editFallback, when set.
        if (search.edits > 0 && taps != null) {
            val near = LinkedHashMap<String, Double>()
            val twoEdits = LateWords.EDIT2_MIN_LEN > 0
            for (source in listOf(c0, typedLower).distinct()) {
                val base = spatial[source] ?: decoder.spatialCost(source, taps)
                val found = LateWords.edits(model, source, if (twoEdits && source.length >= LateWords.EDIT2_MIN_LEN) 2 else 1)
                    .let { if (model.language == "fr") it + LateWords.accents(model, source) else it }
                for (candidate in found) near.merge(candidate, base) { a, b -> minOf(a, b) }
            }
            val fallback = search.editFallback
            val ranked = ArrayList<Triple<String, Double, Double>>()
            for ((candidate, base) in near) {
                if (candidate in spatial || !usable(candidate) || (model.language == "en" && candidate.length < 2)) continue
                var sp = decoder.spatialCost(candidate, taps)
                if (sp.isInfinite() && fallback != null && base.isFinite()) sp = base + fallback
                if (sp.isInfinite()) continue
                val idx = index(candidate)
                ranked.add(Triple(candidate, sp, sp + lmW * (pairs(prevIdx, idx) + follows(idx))))
            }
            ranked.sortBy { it.third }
            for ((candidate, sp) in ranked.take(search.edits)) add(candidate, sp)
        }
        val costC0 = spatial.getValue(c0) + lmC0
        // Report the scored candidates at every exit from here on (the benchmark's [lateDump], or the model's
        // question); with nowhere to report, one null check runs and nothing else. c0 leads the map (added first).
        val hook = report
        fun report(chosen: String?): String? {
            if (hook == null) return chosen
            val list = ArrayList<LateCandidate>(spatial.size)
            for ((candidate, sp) in spatial) {
                val idx = index(candidate)
                if (candidate == c0) {
                    list.add(LateCandidate(c0, sp, lmC0, model.hasPair(c0, nextLower), 0.0))
                    continue
                }
                if (idx < 0) continue
                // The pairs do not spell contractions, so a missing one says nothing.
                val bare = candidate in contractions && '\'' in candidate
                val left = if (bare) model.languageCost(prevIdx, idx) else pairs(prevIdx, idx)
                val right = if (bare && !end) model.languageCost(idx, nextIdx) else follows(idx)
                list.add(LateCandidate(candidate, sp, lmW * (left + right), model.hasPair(candidate, nextLower), rightC0 - right))
            }
            // "jvas", a slip of slang, already reads "j'vas": the model looks at it as typed.
            val whole = if (c0Idx >= 0 && LateWords.slips(model.language, typedLower).isNotEmpty()) typedLower else c0
            val glued = if (search.unknown && whole.length in LateSplits.MIN_LETTERS..LateSplits.MAX_LETTERS && whole.all { it.isLetter() } &&
                (whole != c0 || c0Idx < 0 || model.unigramCost(c0Idx) >= LateSplits.RARE))
                LateGlued(model, whole, prevIdx, nextIdx, rightC0, spatialC0, lmW, suggestSwearWords,
                    // A capital and a held accent: "Maëlys", at a sentence's start.
                    name = word.accented && text.first().isUpperCase()) else null
            hook(LateDump(rest, text, nextWord, list, chosen, glued))
            return chosen
        }
        if (end) return report(null)
        var best: String? = null
        var bestIdx = -1
        var bestCost = Double.POSITIVE_INFINITY
        for ((candidate, sp) in spatial) {
            if (candidate == c0) continue
            val idx = index(candidate)
            if (idx < 0) continue
            val c = sp + lmW * (pairs(prevIdx, idx) + follows(idx))
            if (c < bestCost) { bestCost = c; best = candidate; bestIdx = idx }
        }
        val chosen = best ?: return report(null)
        if (costC0 - bestCost < LateWords.margin(model.language)) return report(null)
        // The next word must be real evidence: a stored pair with the candidate that favours it.
        if (!model.hasPair(chosen, nextLower)) return report(null)
        if (rightC0 - pairs(bestIdx, nextIdx) <= 0) return report(null)
        val result = if (text.firstOrNull()?.isUpperCase() == true)
            chosen.replaceFirstChar { it.uppercase(Locale.ROOT) } else chosen
        return report(result.takeIf { it != text })
    }

    /** Whether a dictionary has this spelling: the model's words, its spellings list, its shorthand or your own words. */
    fun knows(spelling: String) = lookup(spelling.lowercase()).let {
        model.index(it) >= 0 || model.known(it) || it in shorthand || (decoder.personal?.index(it) ?: -1) >= 0
    }

    // Keeps the word this space finished for the next word's revision or join. After a split or a
    // join it reads other letters than were typed: kept as it reads, without taps.
    private fun remember(result: Correction?, space: KeyPoint?, grid: KeyGrid?) {
        // The word pairs know nothing of half a compound: the next word leaves it.
        if (before.endsWith('-')) return
        val full = before + token
        val after = (if (result == null) full else full.dropLast(result.original.length) + result.replacement) + " "
        val text = after.dropLast(1).takeLastWhile { it.isLetter() || it == '\'' || it == '\u2019' }
        if (text.isEmpty()) return
        val sameLetters = text.count { it != '\'' && it != '\u2019' } == token.length
        val wordTaps = if (sameLetters && spatial && !literalOnly && drawn.size == token.length) ArrayList(drawn) else null
        val spaceTap = if (wordTaps != null && space != null && grid != null) decoder.score(grid, space.x, space.y) else null
        val reach = if (spaceTap != null) decoder.rowCost(grid!!, space!!.x, space.y) else Double.POSITIVE_INFINITY
        val kept = result == null && (literalOnly || decoder.personal?.owns(text) == true)
        // The letters and taps as typed when the instant fix changed their count (the word reads "hat" for a typed
        // "that"): only late correction's RAW_TAPS reads them, nothing else.
        val sameWord = result == null || (result.original == token && ' ' !in result.replacement)
        val rawTaps = if (!sameLetters && sameWord && spatial && !literalOnly && drawn.size == token.length) ArrayList(drawn) else null
        pending = Finished(text, if (sameLetters) token else text, wordTaps, spaceTap, reach, after, kept, model,
            if (rawTaps != null) token else null, rawTaps,
            kept && onlyAccents && literalOnly && model.language == "fr" && text.all(Char::isLetter) && decoder.personal?.owns(text) != true)
    }
    fun suggestions(): List<String> {
        if (standIn || token.length !in 1..MAX_LENGTH) return emptyList()
        val options = LinkedHashMap<String, Int>()
        for (w in model.completions(lookup(token.lowercase()), suggestSwearWords, previous)) options[model.text(w)] = model.frequencyCost(w)
        if (spatial && options.size < 3 && token.length >= 2 && !protected()) for (r in decision().readings)
            options.putIfAbsent(r.text, r.frequency)
        return options.entries.sortedWith(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(3).map { cased(it.key) }
    }
    companion object {
        const val MAX_LENGTH = 32
        // How much dearer, in nats, than a word already in the text another may be and still be offered in its place.
        private const val SIMILAR_MARGIN = 6.0
        // The rarest such a word may be, in eighths of a nat.
        private const val SIMILAR_COST = 93
        // Compounds' halves shorter than this stay as typed ("co-op", "celle-ci"), and so do these, which the word
        // lists take for slips of other words.
        private const val COMPOUND_LETTERS = 4
        private val COMPOUND_ONLY = "dokey nilly skelter bitsy goosey dovey peasy duddy mell shally".split(' ').toSet()
        // From this many letters on the strip offers words by their letters without the accents.
        private const val ACCENT_FREE_LETTERS = 3
        // How much commoner, in eighths of a nat, an elided word must be than what starts as typed to be offered first.
        private const val ELIDED_LEAD = 16
        // How much commoner, in eighths of a nat, the accented spelling of a word the list has both ways must be to be meant.
        private const val ACCENT_TWIN_LEAD = 8
        // The same for a word that starts so only with its accents, over the likeliest that starts as typed.
        private const val ACCENT_LEAD = 16
        /** Benchmark only: when on, [finish] records each late revision's own running time. */
        internal var sampleLateRevision = false
        /** Benchmark only: when set, each late revision that reaches scoring reports its candidates here. */
        internal var lateDump: ((LateDump) -> Unit)? = null
        /** Benchmark only: when set, each word late revision leaves alone before scoring reports why here. */
        internal var lateExit: ((LateExit) -> Unit)? = null
        /** Nanoseconds per late revision while [sampleLateRevision] is on; the benchmark clears it per run. */
        internal val lateRevisionSamples = ArrayList<Long>()
        /** The same for the model's wider search, on top of it. */
        internal val lateSearchSamples = ArrayList<Long>()
        /** How far past its own touch area a likelier letter may reach, in dp, and the nats of odds
         * (ln of how many times likelier) it needs for each dp it claims (iOS letterReach, letterOddsPerPoint). */
        const val REACH = 5.0
        const val ODDS_PER_DP = .8
        // Words the strip offers in place of these, but space never puts in: each is a word too.
        val suggestOnly = mapOf("ill" to "I'll", "id" to "I'd", "were" to "we're", "wed" to "we'd",
            "well" to "we'll", "its" to "it's", "lets" to "let's", "hell" to "he'll", "shell" to "she'll")
        // Hox's own short lists, as iOS: a sentence's common first words, a clause's after a comma, and
        // the commonest words for next-word slots the model can't fill.
        private val sentenceStarters = mapOf("en" to listOf("I", "the", "I'm"), "es" to listOf("yo", "el", "la"),
            "de" to listOf("ich", "das", "die"), "nb" to listOf("jeg", "det", "vi"), "fr" to listOf("je", "le", "la"),
            "it" to listOf("io", "il", "la"), "pt" to listOf("eu", "o", "a"))
        private val clauseStarters = mapOf("en" to listOf("I", "but", "and"), "es" to listOf("que", "pero", "y"),
            "de" to listOf("und", "aber", "ich"), "nb" to listOf("og", "men", "jeg"), "fr" to listOf("et", "mais", "je"),
            "it" to listOf("e", "ma", "che"), "pt" to listOf("e", "mas", "que"))
        private val commonWords = mapOf("en" to listOf("the", "to", "and", "a", "I", "of"),
            "es" to listOf("de", "que", "y", "la", "el", "en"), "de" to listOf("und", "die", "der", "ich", "ist", "das"),
            "nb" to listOf("og", "i", "det", "er", "på", "som"), "fr" to listOf("de", "la", "et", "le", "je", "à"),
            "it" to listOf("di", "e", "che", "la", "il", "a"), "pt" to listOf("de", "a", "o", "que", "e", "em"))
        private val midSentenceMarks = ",;:)\"'\u201D\u2019\u2014"
        /** The word right before the cursor, or null inside a handle, path, address or number. */
        fun currentToken(before: CharSequence): String? {
            var start = before.length
            while (start > 0) {
                val c = before[start - 1]
                if (c.isLetter() || ((c == '\'' || c == '\u2019') && start < before.length && start >= 2 &&
                        before[start - 2].isLetter())) start-- else break
            }
            if (start == before.length) return null
            if (start > 0 && before[start - 1].let { it in "@/.#_-:" || it.isDigit() }) return null
            return before.substring(start).takeIf { it.first().isLetter() }
        }
        /** Marks that close a word and correct it as space does. */
        fun endsWord(c: Char) = c in ",.!?;:)\"\u201D"
        // What closes a word that is then asked about by itself.
        private const val END_MARKS = ".,!?;:\n"
        // A period after these makes an abbreviation ("approx.", "etc."), never a typo.
        private val abbreviations = ("approx appt apt assn asst ave blvd cf co corp dept dr eg est etc fig govt ie inc jr lb " +
            "lbs ltd misc mr mrs ms mt no nr oz pp prof pt rd sr st vol vs wk yr").split(' ').toSet()
        // Whether the next word starts a sentence: the start, a new line, or . ! ? (and closing quotes
        // or brackets) and a space.
        fun startsSentence(before: String): Boolean {
            val last = before.lastOrNull() ?: return true
            if (last == '\n') return true
            if (!last.isWhitespace()) return false
            var rest = before.trimEnd { it.isWhitespace() && it != '\n' }
            val written = rest.lastOrNull() ?: return true
            if (written == '\n') return true
            rest = rest.trimEnd { it in "\"')]\u201D\u2019" }
            return rest.lastOrNull()?.let { it in ".!?" } ?: false
        }
        // After these German writes the noun with a capital ("das Haus", "im Haus", "mein Haus"), so
        // a word the books write both ways is a noun here (iOS GermanCapitals.determiners).
        private val germanDeterminers = ("der die das den dem des ein eine einen einem einer eines kein keine keinen keinem " +
            "keiner keines mein meine meinen meinem meiner meines dein deine deinen deinem deiner deines sein seine " +
            "seinen seinem seiner seines ihre ihren ihrem ihrer ihres unser unsere unseren unserem unserer unseres euer " +
            "eure euren eurem eurer eures dies dieser diese dieses diesem diesen jeder jede jedes jedem jeden im in am " +
            "zum zur vom beim ins ans").split(' ').toSet()
        // Hosts give a window of the text: compare its last 64 characters once both are that long.
        private fun sameText(a: String, b: String) =
            if (a.length >= 64 && b.length >= 64) a.takeLast(64) == b.takeLast(64) else a == b
        // `target` cased as `typed` was: all capitals, or a capital first letter unless `target` has internal capitals ("iPhone").
        private fun matchCase(typed: String, target: String) = when {
            typed.length >= 2 && typed.all { it.isUpperCase() } -> target.uppercase(Locale.ROOT)
            typed.firstOrNull()?.isUpperCase() == true && target.drop(1).none { it.isUpperCase() } ->
                target.replaceFirstChar { it.uppercase(Locale.ROOT) }
            else -> target
        }
        private val shorthand = "ok okay ty thx pls plz tmrw tbh idk imo imho lol lmao omg brb btw afaik fyi nvm rn irl jk np yw smh ikr ngl fr gg dm pr prs ci ui ux ios macos api apis url urls json sql ssh cli gpu cpu ram sdk hex wisp seer rune kit gonna wanna gotta kinda sorta yeah yep nope nah hey yo".split(' ').toSet()
        /** [text] with a smart apostrophe as the straight one the model and the personal dictionary store, so
         * a word typed with ’ completes and corrects as the same word typed with '. */
        private fun lookup(text: String) = text.replace('\u2019', '\'')
        // The word before the cursor, lowercase; an elided one without its apostrophe ("l'" as "l").
        fun previousWord(before: String) = before.trimEnd().takeLastWhile { it.isLetter() || it == '\'' || it == '\u2019' }
            .lowercase(Locale.ROOT).replace('\u2019', '\'').trimEnd('\'')
        // The remainder of an elision must be one of the model's reasonably common words: its unigram
        // cost in eighths of a nat at most this. "uva" (93) and "insalata" (98) fit; the junk report's
        // "om" (99), "ae" (100), "ol" (104) and the rest (114 to 120) do not.
        private const val ELISION_REST_COST = 98
        // A French remainder may be rarer still ("jaidais" -> "j'aidais" 124, "dilion" -> "d'ilion"), as
        // long as it is a word of three letters or more; a joined spelling the books list
        // ("sevanouir" -> "s'évanouir") carries its own.
        private const val FRENCH_ELISION_REST_COST = 128
        // A spelling outside the model, such as the verb "assoir", may be a remainder up to this cost.
        private const val VALID_REST_COST = 17.5
        // A valid spelling outside the model joins only when it is much likelier than the remainder.
        private const val LONG_ELISION_MARGIN = 6.5
        // A books spelling run together after "d" ("davoine") may sit closer to its remainder.
        private const val FRENCH_D_LONG_MARGIN = 4.5
        // A run-together spelling joins when its own cost reaches this ("dun" 13.375, "lhistoire" 15.375).
        private const val FRENCH_ELISION_JOIN = 13.375
        // A run-together French spelling this rare needs less of a lead over its remainder ("taie").
        private const val FRENCH_ELISION_JOIN_HIGH = 14.0
        private const val FRENCH_ELISION_HIGH_MARGIN = 3.0
        // The French pronouns and the negation that elide, all before a verb.
        private val PRONOUN_ELISIONS = setOf("c", "j", "m", "n", "s", "t")
        private const val ITALIAN_ELISION_JOIN = 14.5
        private const val ELISION_RUN_TOGETHER = 4.0
        // How much commoner than the elision's remainder a one-slip fix must be to win over the
        // elision ("selement" -> "seulement", never "s'élément").
        private val LOWERCASE_FIRST_NAMES = setOf("jean", "marie")
        private val FRENCH_BEFORE_DONT =
            setOf("le", "la", "les", "une", "des", "ce", "ces", "cette", "celui", "celle", "ceux", "celles", "façon")
        private const val SLIP_OVER_ELISION = 1.0
        private const val RARE_SURNAME_COST = 120
        private const val COMMON_AFTER_ARTICLE = 90
        // A fold-mate at this frequency cost or rarer is book noise, not a word the spelling is an
        // accentless form of ("jaen" folds to "jaén", 121): the one-slip guard above still applies.
        private const val RARE_FOLD_MATE_COST = 105
        // An accentless spelling outside the model ("dores") joins when its own spelling is this rare,
        // and the remainder is no rarer.
        private const val FRENCH_FOLDED_JOIN = 12.25
        private const val FRENCH_FOLDED_MARGIN = 0.0
        // How much cheaper a common accented spelling must be than the spelling typed to keep it when
        // the books have no joined spelling ("tete" for "tête").
        private const val FOLDED_WORD_MARGIN = 2.0
        // A lowercase spelling the decoder only adds a capital to is the elision's ("lorient", 12.875).
        private const val CASE_ONLY_JOIN = 13.0
        // A name the books also list as one word ("lorient") joins only when its remainder is a common
        // word of five letters or more and its own spelling sits at this rare cost.
        private const val NAME_JOIN = 12.85
        private const val NAME_JOIN_LIMIT = 13.0
        private const val NAME_REST_LENGTH = 5
        private const val NAME_REST_COST = 79
        // A spelling the books list as typed, outside the model ("dargent"), is read as an elision only
        // when the word after it is much likelier: at least this many nats, about 1,450 times, since a
        // books cost already includes a 0.92-nat backoff. It sits between the lowest wanted case
        // ("lanno", 8.55 nats) and the highest unwanted one ("noh", 8.05).
        private const val ELISION_MARGIN = 8.2
        // The only Italian words whose h an elision takes.
        private val ITALIAN_AVERE = setOf("ho", "hai", "ha", "hanno")
        // The articles and pronouns French and Italian elide before a vowel; a word starts after them.
        private val ELISIONS = mapOf(
            "fr" to setOf("c", "d", "j", "l", "m", "n", "s", "t", "qu", "quelqu", "jusqu", "lorsqu", "puisqu",
                "quoiqu", "presqu"),
            "it" to setOf("c", "d", "l", "m", "n", "s", "t", "v", "un", "all", "dall", "dell", "nell", "sull", "coll",
                "quest", "quell", "bell", "sant", "tutt", "nessun", "buon"))
        // Elisions that are also a masculine truncation, which takes no apostrophe ("un amico").
        private val TRUNCATIONS = mapOf("it" to setOf("un", "nessun", "buon"))
        // How much cheaper, in nats, the two words apart must be than an elided spelling to drop it
        // ("un'altro" by 5.25); words of either gender stay under it (the most, "un'ex", by 2.5).
        private const val TRUNCATION_MARGIN = 3.0
        fun boundary(c: Char?) = c == null || c.isWhitespace() || c in "([{“‘'«‹„¿¡\",;!?—–"
        /** Whether [before] ends in a word with no space after it yet ("up to", "you'll"): next words
         * follow it as if the space were typed, and a next word picked there puts that space in first. */
        fun endsBareWord(before: String) = before.lastOrNull()?.let { it.isLetter() || it == '\'' || it == '\u2019' } == true
    }
}
