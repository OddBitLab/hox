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
                                 val against: Map<String, Int> = emptyMap(),
                                 /** Times the heard words were left as they were. Unlike [contradictions], which is
                                  * taking an applied fix back, this is weak evidence and matters most in its own context. */
                                 val kept: Int = 0,
                                 /** Of [count], how many times the corrected words were the whole dictation. Null means
                                  * the record came from storage before this was counted, so the safe reading is all of them. */
                                 val solo: Int? = null) {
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

    fun id(heard: String, meant: String) = formKey(heard) + " → " + formKey(meant)

    /** A word sequence plus the separators between those words. Plain spaces and hyphens mean different spellings
     * ("long term" and "long-term"), so they are different patterns even though they have the same words. */
    private data class PhrasePattern(val keys: List<String>, val separators: List<String>)

    private fun pattern(phrase: String): PhrasePattern? {
        val words = DictationText.words(phrase)
        if (words.isEmpty()) return null
        val keys = ArrayList<String>(words.size)
        val separators = ArrayList<String>()
        keys += DictationText.key(words.first().text)
        for (index in 1 until words.size) {
            val separator = DictationText.separator(phrase.substring(words[index - 1].end, words[index].start)) ?: return null
            separators += separator
            keys += DictationText.key(words[index].text)
        }
        return PhrasePattern(keys, separators)
    }

    /** A lowercase, accent-preserving key that keeps the difference between spaces and hyphens. */
    private fun formKey(phrase: String): String {
        val parsed = pattern(phrase) ?: return DictationText.phraseKey(phrase)
        val out = StringBuilder(parsed.keys.first())
        for (index in 1 until parsed.keys.size) out.append(parsed.separators[index - 1]).append(parsed.keys[index])
        return out.toString()
    }

    /** The person's spelling with phrase gaps canonicalized, or null when another punctuation mark separates its
     * words. Only spaces and hyphens are matched as parts of a correction; apostrophes live inside words. */
    private fun cleanSurface(phrase: String): String? {
        val words = DictationText.words(phrase)
        if (words.isEmpty()) return null
        val out = StringBuilder(words.first().text)
        for (index in 1 until words.size) {
            val separator = DictationText.separator(phrase.substring(words[index - 1].end, words[index].start)) ?: return null
            out.append(separator).append(words[index].text)
        }
        return out.toString()
    }

    /** Whether both sides stay inside the ordinary three-word limit, or the longer limit for one cardinal number. */
    private fun withinWordLimits(heard: String, meant: String): Boolean {
        val heardCount = DictationText.words(heard).size
        val meantCount = DictationText.words(meant).size
        val limit = if (DictationNumbers.equivalent(heard, meant)) DictationEdits.maxNumberWords else DictationEdits.maxPairWords
        return heardCount in 1..limit && meantCount in 1..limit
    }

    /** Folds one dictation into the records: a count for each plausible fix. Leaving the heard words as they
     * were is weak negative evidence in that context; changing an applied fix back is strong evidence. [disabled]
     * fixes are switched off in Settings and take neither, so untouched dictations never retire them. */
    fun merge(records: List<DictationFix>, edit: DictationEdit, at: Long, disabled: Set<String> = emptySet()): List<DictationFix> {
        val out = records.toMutableList()
        val fresh = HashSet<Int>()   // records this edit just taught: eviction never drops them (bug L)
        for (pair in edit.pairs) {
            if (pattern(pair.heard) == null) continue
            val heardKey = formKey(pair.heard)
            val meantKey = formKey(pair.meant)
            val meantSurface = cleanSurface(pair.meant) ?: continue
            if (heardKey.isEmpty() || meantKey.isEmpty() || pair.meant.isBlank()) continue
            if (pair.meant == pair.heard) continue
            // A case change is not a fix, unless the capital is part of the spelling.
            if (heardKey == meantKey && pair.meant.none(Char::isUpperCase)) continue
            if (!withinWordLimits(heardKey, meantKey)) continue
            val solo = if (pair.before.isEmpty() && pair.after.isEmpty() &&
                DictationText.words(pair.inserted).size == edit.wordCount) 1 else 0
            // The meant side matches regardless of case, so "claude" and "Claude" stay one record.
            val index = out.indexOfFirst { formKey(it.heard) == heardKey && formKey(it.meant) == meantKey }
            if (index >= 0) {
                val old = out[index]
                // The latest spelling wins, as it is the one the person last typed — except a capital that only
                // marks the sentence start: a correction at the start of a sentence must not lowercase a name
                // spelling the person taught before ("ask cloud" -> "ask Claude", then "Cloud is fast" ->
                // "Claude is fast" still leaves "Claude"). A record without a solo count is legacy storage:
                // its old sightings are treated as solo until contradicted or recontextualized.
                val spelling = if (pair.before.isEmpty() && meantSurface.equals(old.meant, ignoreCase = true) &&
                    old.meant.any(Char::isUpperCase) && meantSurface.none(Char::isUpperCase)) old.meant else meantSurface
                out[index] = old.copy(meant = spelling, count = old.count + 1, lastAt = at,
                    near = counted(old.near, pair.before, pair.after), solo = soloEvidence(old) + solo)
                fresh += index
            } else {
                out += DictationFix(heardKey, meantSurface, 1, 0, at, counted(emptyMap(), pair.before, pair.after),
                    solo = solo)
                fresh += out.lastIndex
            }
        }
        for (index in out.indices) {
            val fix = out[index]
            if (fix.id in disabled) continue
            val negative = contradiction(edit, fix) ?: continue
            out[index] = if (negative.strong)
                fix.copy(contradictions = fix.contradictions + 1,
                    against = counted(fix.against, negative.before, negative.after))
            else fix.copy(kept = fix.kept + 1, against = counted(fix.against, negative.before, negative.after))
        }
        if (out.size > maxRecords) {
            // Evict the weakest, oldest records first; the ones this edit just learned sort last, so a single
            // new lesson is never the one dropped. When one giant edit teaches everything at once, the oldest
            // index goes.
            val drop = out.indices
                .sortedWith(compareBy({ it in fresh }, { out[it].count }, { out[it].lastAt }))
                .take(out.size - maxRecords)
                .sortedDescending()
            for (index in drop) out.removeAt(index)
        }
        return out
    }

    /** Fixes seen at least twice, never taken back or left unchanged, and the only meaning for those heard words.
     * This conservative list feeds recognition hints and forced spellings; contextual application uses [usable]. */
    fun learned(records: List<DictationFix>): List<DictationFix> {
        class Group(val heard: String, var meant: String, var count: Int = 0, var contradictions: Int = 0,
                    var kept: Int = 0, var lastAt: Long = 0, var near: Map<String, Int> = emptyMap(),
                    var against: Map<String, Int> = emptyMap(), var solo: Int = 0, var soloKnown: Boolean = false)
        val groups = LinkedHashMap<String, Group>()
        for (record in records) {
            val heardKey = formKey(record.heard)
            val meantKey = formKey(record.meant)
            if (heardKey.isEmpty() || meantKey.isEmpty() || !withinWordLimits(heardKey, meantKey)) continue
            val group = groups.getOrPut(heardKey + " → " + meantKey) { Group(heardKey, record.meant) }
            group.count += record.count
            group.contradictions += record.contradictions
            group.kept += record.kept
            group.lastAt = maxOf(group.lastAt, record.lastAt)
            group.near = joined(group.near, record.near)
            group.against = joined(group.against, record.against)
            group.solo += soloEvidence(record)
            if (record.solo != null) group.soloKnown = true
            if (record.meant.any(Char::isUpperCase)) group.meant = record.meant
        }
        // Only meanings never taken back count: a contradicted meaning must not block the newer one.
        val meanings = HashMap<String, Int>()
        for (group in groups.values) if (group.contradictions == 0)
            meanings[group.heard] = (meanings[group.heard] ?: 0) + 1
        return groups.values.mapNotNull { group ->
            if (group.count < minimumCount || group.contradictions != 0 || group.kept != 0 || meanings[group.heard] != 1) null
            else DictationFix(group.heard, group.meant, group.count, 0, group.lastAt, group.near,
                solo = if (group.soloKnown) group.solo else null)
        }
    }

    /** Every fix that may apply somewhere: seen at least once, within the word limits, and not switched off. Which
     * one applies, and where, [apply] decides from the words around each heard phrase. */
    fun usable(records: List<DictationFix>, disabled: Set<String>) = records.filter { record ->
        record.id !in disabled && record.count >= 1 && formKey(record.heard).isNotEmpty() &&
            formKey(record.meant).isNotEmpty() && withinWordLimits(record.heard, record.meant)
    }

    /** Legacy records do not know which sightings were one-word dictations; because a wrong replacement is worse
     * than a missed one, their sightings all count as solo until a newer merge records otherwise. */
    private fun soloEvidence(fix: DictationFix) = (fix.solo ?: fix.count).coerceIn(0, fix.count)

    /** Sightings with at least one real neighbouring word beside the corrected words. */
    private fun neighbourEvidence(fix: DictationFix) = (fix.count - soloEvidence(fix)).coerceAtLeast(0)

    /** Whether every heard word is closed-class or a number word. A misheard name or other uncommon word is not
     * constrained: one-word dictations are often exactly how people teach those. */
    internal fun commonHeard(heard: String): Boolean {
        val words = DictationText.words(heard)
        return words.isNotEmpty() && words.all {
            DictationText.folded(it.text) in commonWords || DictationNumbers.numberLike(it.text)
        }
    }

    /** Whether this fix is safe as a recognition hint or forced spelling, neither of which can see context. */
    private fun contextFree(fix: DictationFix) = !commonHeard(fix.heard) || neighbourEvidence(fix) >= minimumCount

    private fun matchingContexts(fix: DictationFix, before: String, after: String, realOnly: Boolean): Int {
        var matches = 0
        if (!realOnly || before.isNotEmpty()) matches += fix.near["<$before"] ?: 0
        if (!realOnly || after.isNotEmpty()) matches += fix.near[">$after"] ?: 0
        return matches
    }

    /** Edge keys are trustworthy once the record has any real-neighbour key: a boundary correction still had a
     * word on its other side. In a purely solo record they are the only keys there are, and prove nothing. */
    internal fun hasRealContext(fix: DictationFix) = fix.near.keys.any { it.length > 1 }

    /** How much the words around a heard phrase say it means [fix], on a doubled scale: two points a sighting,
     * four for a matching neighbour, plus four for a correction whose exact shape is distinctive here. Sightings
     * of a common word corrected as the whole dictation count only when it is the whole dictation again; inside a
     * sentence they are neither base evidence nor edge-context evidence. */
    fun support(fix: DictationFix, before: String, after: String): Int =
        support(fix, before, after, DictationOrdinary.Evidence(null))

    internal fun support(fix: DictationFix, before: String, after: String, ev: DictationOrdinary.Evidence,
                         nounGroupDet: Boolean = false): Int {
        val wholeTarget = before.isEmpty() && after.isEmpty()
        if (!ev.ordinaryHeard(fix)) return supportUnguarded(fix, before, after, wholeTarget)
        // --- The heard words are real, ordinary words: sightings alone never make the fix global. ---
        val beforeClass = ev.wordClass(before)
        val afterClass = ev.wordClass(after)
        val exactBefore = if (before.isEmpty()) 0 else fix.near["<$before"] ?: 0
        val exactAfter = if (after.isEmpty()) 0 else fix.near[">$after"] ?: 0
        val heardWords = DictationText.words(fix.heard)
        val determinerUse = heardWords.size == 1 &&
            DictationOrdinary.isPureDeterminer(DictationText.key(heardWords[0].text)) &&
            afterClass == DictationOrdinary.WClass.OPEN
        if (wholeTarget) return 2 * fix.count + 4 * (exactBefore + exactAfter)
        // An ordinary use: a common noun after a determiner or possessive, a verb after a subject pronoun, or a
        // determiner word in front of a noun ("un chat"). Only the exact taught neighbour counts there.
        val veto = beforeClass == DictationOrdinary.WClass.DET ||
            beforeClass == DictationOrdinary.WClass.PRON || determinerUse
        // A determiner anywhere in the noun group before the heard words ("a small cloud", "the big grey
        // cloud", "un petit nuage") makes this an ordinary noun use. Only an exact taught neighbour overrides
        // it; the generalization and veto-lifting rules below do not.
        val nounGroupVeto = nounGroupDet && exactBefore == 0 && exactAfter == 0
        val blocked = veto || nounGroupVeto
        var score = weightedExact(fix, before, after, exactBefore, exactAfter, ev, heardWords.size)
        if (!blocked) {
            // The same grammatical role generalizes to an unseen neighbour ("ask mark", "call mark" ->
            // "tell mark"), but only when neither neighbour was taught exactly: an exact neighbour already
            // speaks for itself. A name spelling generalizes further, since names fill the same slots.
            if (exactBefore == 0 && exactAfter == 0 && before.isNotEmpty() && after.isNotEmpty() &&
                DictationOrdinary.generalizes(beforeClass) && DictationOrdinary.generalizes(afterClass)) {
                val beforeRole = roleCount(fix, '<', beforeClass, ev)
                val afterRole = roleCount(fix, '>', afterClass, ev)
                if (beforeRole > 0 && afterRole > 0)
                    score += (if (ev.isNameFix(fix)) 4 else 2) * minOf(beforeRole, afterRole)
            }
            // A name spelling taught next to two different real before-words has shown it fills that slot
            // wherever a content word precedes it, not only after the exact words taught ("we met Brian",
            // "sat next to Brian" -> "we think Brian left").
            if (ev.isNameFix(fix) && exactBefore == 0 && exactAfter == 0 && before.isNotEmpty() &&
                distinctRealBefores(fix) >= 2 && roleCount(fix, '<', beforeClass, ev) > 0)
                score += 2 * fix.count
            // A name spelling may also apply at a sentence or clause start, where names sit. Taught at an edge,
            // the edge itself is the evidence; taught mid-sentence, a repeated fix earns the start position only
            // when the following word is not one the fix was taught with.
            if (ev.isNameFix(fix) && before.isEmpty() && after.isNotEmpty()) {
                val edge = fix.near["<"] ?: 0
                score += if (edge > 0) 4 * edge
                else if (afterClass !in taughtClasses(fix, '>', ev)) 2 * fix.count else 0
            }
            // Any fix taught in a role may earn the sentence start when the following word fills a role the
            // fix was taught with ("we hope its not raining" -> "its raining outside"). Taught at an edge
            // itself, the edge already speaks for the start position and this adds nothing new.
            if (before.isEmpty() && after.isNotEmpty() && !hasEdgeKeys(fix) &&
                DictationOrdinary.generalizes(afterClass) && roleCount(fix, '>', afterClass, ev) > 0)
                score += 2 * fix.count
            // A number phrase at the sentence start keeps its carrier word ("player won joins" ->
            // "player 1 joins"); a lone determiner never does ("un chat" stays "un chat").
            if (before.isEmpty() && after.isNotEmpty() && isNumberFix(fix) && heardWords.size >= 2)
                score += 2 * fix.count
            // A split, merged or hyphenated form at the sentence start, taught away from any edge, is a
            // distinctive shape rather than an ordinary phrase ("peut etre il viendra" -> "peut-être …").
            if (before.isEmpty() && after.isNotEmpty() && heardWords.size >= 2 && structuralShape(fix) &&
                !hasEdgeKeys(fix)) score += 2 * fix.count
            // The same distinctive shape taught at the sentence start itself earns the start position again
            // ("mother in law called" -> "mother-in-law arrived", "cant wait" -> "cant go"); a kept use at
            // that edge still contradicts it through [doubt].
            if (before.isEmpty() && after.isNotEmpty() && (fix.near["<"] ?: 0) > 0 && structuralShape(fix) &&
                fix.count >= 2) score += 2 * fix.count
            // The same distinctive shape at the end of a phrase, after a content word, when every real word
            // it was taught before is a function word ("voici le journal au jourd hui" -> "aujourd'hui").
            if (after.isEmpty() && before.isNotEmpty() && beforeClass == DictationOrdinary.WClass.OPEN &&
                (structuralShape(fix) || addsApostropheOrAccent(fix)) && realTaughtAftersAllFunction(fix, ev) &&
                !hasEdgeKeys(fix)) score += 2 * fix.count
            // A split or merged form generalizes to an unseen content-word neighbour when it was taught
            // before content words and after content words ("we saw alot birds", "she reads alot books" ->
            // "we see alot of birds").
            if (exactBefore == 0 && exactAfter == 0 && before.isNotEmpty() && after.isNotEmpty() &&
                wordCountChanged(fix) && fix.count >= 2 && roleCount(fix, '<', beforeClass, ev) > 0 &&
                realTaughtAftersAllOpen(fix, ev)) score += 2 * fix.count
            // A name spelling taught at the sentence start also fills the slot after an unseen content word
            // ("bruno marsh spoke" -> "ask bruno marsh tomorrow", "brigit appelle" -> "demande brigit demain").
            if (ev.isNameFix(fix) && before.isNotEmpty() && beforeClass == DictationOrdinary.WClass.OPEN &&
                (fix.near["<"] ?: 0) > 0 && fix.count >= 2) score += 2 * fix.count
            // Number fixes apply in the same kind of number context.
            if (exactBefore + exactAfter > 0) score += confidence(fix, before, after)
        }
        // A fix taught next to two different real before-words, never at a sentence edge, has shown it is not
        // tied to one ordinary phrase, so the determiner/pronoun veto lifts ("the pixel fold screen",
        // "we recieve letters"). Taught at an edge or next to one word only, the veto stands.
        if (veto && distinctRealBefores(fix) >= 2 && !hasEdgeKeys(fix)) score += 2 * fix.count
        // A multi-word shape taught at the sentence start also earns a determiner before it
        // ("mother in law called" -> "my mother in law laughed"); a single word taught that way does not
        // ("cant wait" must not rewrite "a cant phrase"). After a subject pronoun the heard words sit in
        // the verb slot ("il peut etre content" is the verb plus an infinitive, not the adverb "peut-être"),
        // so the pronoun veto stands.
        if (veto && beforeClass == DictationOrdinary.WClass.DET && heardWords.size >= 2 &&
            (fix.near["<"] ?: 0) > 0 && structuralShape(fix) && fix.count >= 2) score += 2 * fix.count
        // A number fix also applies after a determiner in a number context when it was taught after function
        // words ("to page 2", "from page 2" -> "print the page 2 again"); taught after a content word, the
        // determiner veto stands ("book room 4 now" never rewrites "a room for tomorrow").
        if (isNumberFix(fix) && numberContext(fix, before, after, beforeClass, afterClass) &&
            (!veto || functionTaughtBefore(fix, ev))) score += 4
        // A number phrase taught at the end of a dictation keeps its digit reading at the end of a phrase
        // too ("le numero quatre vingt treize" -> "au quatre vingt treize" -> "au 93").
        if (isNumberFix(fix) && after.isEmpty() && (fix.near[">"] ?: 0) > 0 && fix.count >= 2) score += 4
        // One sighting of a closed-class word with an added apostrophe or accent proves nothing (a change of
        // mind, not a mishearing); two sightings or a distinctive shape can still carry it. This holds on every
        // path, including the determiner veto, so "i know your right" -> "you're" once never rewrites
        // "i know your name".
        if (fix.count < 2 && commonHeard(fix.heard) && addsApostropheOrAccent(fix)) score = minOf(score, 2)
        return score
    }

    /** The legacy scale for heard forms that are not ordinary words (names, rare words, split nonsense): two
     * sightings make the fix global, as before. A correction whose two sides are the whole dictation still
     * counts when the whole text is the word again, apostrophe compounds included. A heard form the models
     * do not know as a real word or attested pair is never ordinary, so its taught fix applies everywhere
     * after the normal count, apostrophe and accent compounds included ("l ecole" -> "l'école"). */
    private fun supportUnguarded(fix: DictationFix, before: String, after: String, wholeTarget: Boolean): Int {
        val guarded = commonHeard(fix.heard) && !wholeTarget
        val singleCommon = guarded && DictationText.words(fix.heard).size == 1
        val contextMatches = matchingContexts(fix, before, after,
            realOnly = !hasRealContext(fix) || guarded && singleCommon)
        val evidenceCount = if (!guarded) fix.count else neighbourEvidence(fix)
        val shape = when {
            contextMatches > 0 -> confidence(fix, before, after)
            !guarded -> confidence(fix, before, after)
            !singleCommon && evidenceCount >= minimumCount -> confidence(fix, before, after)
            else -> 0
        }
        return (if (fix.kept == 0) 2 * evidenceCount else 0) + 2 * contextWeight * contextMatches + shape
    }

    /** Exact-neighbour points. A content word, adverb, preposition or conjunction next to the heard words says
     * the role directly and counts fully. A determiner, pronoun or number says little alone — it is an
     * ordinary-use signal first — so it counts fully only when the other side also has evidence: an exact
     * neighbour there, a function word, or a matching taught role (for a multi-word heard phrase, whose shape
     * is distinctive, or next to a pronoun, whose slot says the most). Alone it counts one point a sighting,
     * so repeated sightings in one ordinary context never add up to a global rewrite. */
    private fun weightedExact(fix: DictationFix, before: String, after: String,
                              exactBefore: Int, exactAfter: Int, ev: DictationOrdinary.Evidence,
                              heardWordCount: Int): Int {
        if (exactBefore == 0 && exactAfter == 0) return 0
        fun otherSideEvidence(side: Char, word: String, otherExact: Int,
                              exactClass: DictationOrdinary.WClass, detRespellingRole: Boolean = false): Boolean {
            if (otherExact > 0) return true
            // A taught sentence edge on an empty probe side still says the position was taught, when the
            // record also holds a real word on the other side; a purely solo record's edges prove nothing.
            if (word.isEmpty()) {
                if ((fix.near[side.toString()] ?: 0) == 0) return false
                val other = if (side == '<') '>' else '<'
                return fix.near.keys.any { it.first() == other && it.length > 1 }
            }
            val c = ev.wordClass(word)
            if (DictationOrdinary.boosts(c)) return true
            // A determiner taught before a respelled word ("the childs play", "une ecole proche") says the
            // word slot, not an ordinary use, when an unseen content word follows in the same role; a
            // case-only fix ("the ram" -> "the RAM") keeps the ordinary reading.
            val detRespelling = detRespellingRole && c == DictationOrdinary.WClass.OPEN &&
                exactClass == DictationOrdinary.WClass.DET && fix.count >= 2 &&
                formKey(fix.heard) != formKey(fix.meant)
            return DictationOrdinary.generalizes(c) && roleCount(fix, side, c, ev) > 0 &&
                (heardWordCount >= 2 || exactClass == DictationOrdinary.WClass.PRON || detRespelling)
        }
        fun weight(exact: Int, word: String, otherSide: Boolean, afterSide: Boolean): Int {
            if (exact == 0) return 0
            val c = ev.wordClass(word)
            if (DictationOrdinary.weakExact(c)) {
                // A number word after the heard words is a label slot ("rake 2", "numéro 1"), not the
                // ordinary counting use a number before them makes ("one bite"); taught twice, it carries
                // the fix on its own.
                if (afterSide && c == DictationOrdinary.WClass.NUMBER && fix.count >= 2) return 4 * exact
                // A weak neighbour after the heard words counts fully when the fix was taught next to
                // function words before it and an unseen content word precedes it now ("to loose the game",
                // "to loose his keys" -> "dont loose the keys").
                if (afterSide && exactBefore == 0 && before.isNotEmpty() &&
                    ev.wordClass(before) == DictationOrdinary.WClass.OPEN && functionTaughtBefore(fix, ev))
                    return 4 * exact
                return if (otherSide) 4 * exact else exact
            }
            return 4 * exact
        }
        val afterEvidence = otherSideEvidence('>', after, exactAfter, ev.wordClass(before), detRespellingRole = true)
        val beforeEvidence = otherSideEvidence('<', before, exactBefore, ev.wordClass(after))
        return weight(exactBefore, before, afterEvidence, afterSide = false) +
            weight(exactAfter, after, beforeEvidence, afterSide = true)
    }

    /** How often a taught neighbour on [side] ('<' before, '>' after) has the probe's class [c]. A taught
     * sentence edge counts only when the record also holds a real word on the other side — the position was
     * taught next to real words — while a purely solo record's edges prove nothing. Function words share a
     * role only across a conjunction — a taught conjunction marks the clause slot, which ports to the other
     * function words — while a determiner, preposition or pronoun beside the heard words marks an ordinary
     * use that must not port to a different function word. */
    private fun roleCount(fix: DictationFix, side: Char, c: DictationOrdinary.WClass, ev: DictationOrdinary.Evidence): Int {
        var total = 0
        val other = if (side == '<') '>' else '<'
        val realOther = fix.near.keys.any { it.first() == other && it.length > 1 }
        for ((key, count) in fix.near) {
            if (key.first() != side) continue
            val word = key.substring(1)
            if (word.isEmpty()) {
                if (realOther) total += count
                continue
            }
            val taught = ev.wordClass(word)
            if (taught == c || (DictationOrdinary.isFunction(taught) && DictationOrdinary.isFunction(c) &&
                    (taught == DictationOrdinary.WClass.CONJ || c == DictationOrdinary.WClass.CONJ))) total += count
        }
        return total
    }

    /** The classes of the taught neighbours on [side], for the sentence-start rule. */
    private fun taughtClasses(fix: DictationFix, side: Char, ev: DictationOrdinary.Evidence): Set<DictationOrdinary.WClass> {
        val out = HashSet<DictationOrdinary.WClass>()
        for (key in fix.near.keys) {
            if (key.first() != side) continue
            val word = key.substring(1)
            if (word.isNotEmpty()) out += ev.wordClass(word)
        }
        return out
    }

    /** Whether the fix writes a number where the heard words had one (or a small homophone of one). */
    private fun isNumberFix(fix: DictationFix): Boolean {
        if (DictationNumbers.equivalent(fix.heard, fix.meant)) return true
        val heardWords = DictationText.words(fix.heard).map { DictationText.key(it.text) }
        val meantWords = DictationText.words(fix.meant).map { DictationText.key(it.text) }
        return heardWords.size == meantWords.size &&
            heardWords.indices.any { DictationNumbers.equivalent(heardWords[it], meantWords[it]) }
    }

    /** Whether this context is a number context: a number word beside the fix, a taught sentence edge after
     * it, or a time word after it. */
    private fun numberContext(fix: DictationFix, before: String, after: String,
                              beforeClass: DictationOrdinary.WClass, afterClass: DictationOrdinary.WClass): Boolean {
        if (beforeClass == DictationOrdinary.WClass.NUMBER || afterClass == DictationOrdinary.WClass.NUMBER) return true
        if (after.isEmpty()) return before.isNotEmpty() || (fix.near[">"] ?: 0) > 0
        return after in openNumberContexts
    }

    /** Whether every real word the fix was taught before is a function word rather than a content word. */
    private fun functionTaughtBefore(fix: DictationFix, ev: DictationOrdinary.Evidence): Boolean {
        var seen = false
        for (key in fix.near.keys) {
            if (key.first() != '<') continue
            val word = key.substring(1)
            if (word.isEmpty()) continue
            seen = true
            if (ev.wordClass(word) == DictationOrdinary.WClass.OPEN) return false
        }
        return seen
    }

    /** How many different real words the fix was taught before (sentence edges do not count). */
    private fun distinctRealBefores(fix: DictationFix): Int =
        fix.near.keys.filter { it.first() == '<' && it.length > 1 }.map { it.substring(1) }.toSet().size

    /** Whether the record was ever taught at a sentence edge. */
    private fun hasEdgeKeys(fix: DictationFix) = fix.near.keys.any { it.length == 1 }

    /** Whether the correction changes the word count or the separators: a split, merge or hyphen change. */
    private fun structuralShape(fix: DictationFix): Boolean {
        if (DictationText.words(fix.heard).size != DictationText.words(fix.meant).size) return true
        val heardPattern = pattern(fix.heard) ?: return false
        val meantPattern = pattern(fix.meant) ?: return false
        return heardPattern.separators != meantPattern.separators
    }

    private fun wordCountChanged(fix: DictationFix) =
        DictationText.words(fix.heard).size != DictationText.words(fix.meant).size

    /** Whether the fix was taught at least once after a real word and every real word after it is a
     * function word (so the phrase end is a function-word slot, not a content slot). */
    private fun realTaughtAftersAllFunction(fix: DictationFix, ev: DictationOrdinary.Evidence): Boolean {
        var seen = false
        for (key in fix.near.keys) {
            if (key.first() != '>') continue
            val word = key.substring(1)
            if (word.isEmpty()) continue
            seen = true
            if (ev.wordClass(word) == DictationOrdinary.WClass.OPEN) return false
        }
        return seen
    }

    /** Whether the fix was taught at least once after a real word and every real word after it is a
     * content word. */
    private fun realTaughtAftersAllOpen(fix: DictationFix, ev: DictationOrdinary.Evidence): Boolean {
        var seen = false
        for (key in fix.near.keys) {
            if (key.first() != '>') continue
            val word = key.substring(1)
            if (word.isEmpty()) continue
            seen = true
            if (ev.wordClass(word) != DictationOrdinary.WClass.OPEN) return false
        }
        return seen
    }

    /** Whether the meant side adds an apostrophe, or an accent the heard side lacks. The comparison is per
     * side: a heard word that already carries an accent ("peut être") does not make a hyphen correction
     * ("peut-être") an accent change. */
    private fun addsApostropheOrAccent(fix: DictationFix): Boolean {
        val apostropheAdded = fix.meant.any { it == '\'' || it == '’' } && fix.heard.none { it == '\'' || it == '’' }
        val heardLetters = DictationText.letters(fix.heard)
        val meantLetters = DictationText.letters(fix.meant)
        val accentAdded = heardLetters != meantLetters &&
            DictationText.folded(heardLetters) == DictationText.folded(meantLetters)
        return apostropheAdded || accentAdded
    }

    /** Doubt in this context: taking an applied fix back counts heavily where it happened (everywhere when it
     * had no context), and kept or reverted uses count where they happened. For ordinary words an empty
     * neighbour is not evidence on either side, so support and doubt stay symmetric. */
    fun doubt(fix: DictationFix, before: String, after: String): Int =
        doubt(fix, before, after, DictationOrdinary.Evidence(null))

    internal fun doubt(fix: DictationFix, before: String, after: String, ev: DictationOrdinary.Evidence): Int {
        val edgeCounts = !ev.ordinaryHeard(fix)
        // An empty neighbour counts against an ordinary-word fix only when the record actually kept that edge
        // with a real word on the other side and the probe's other side has no exact taught neighbour of its
        // own — an exact neighbour already speaks for the context. A purely solo record's edges prove nothing.
        fun edgeAgainst(side: Char, otherExact: Int): Int {
            val count = fix.against[side.toString()] ?: 0
            if (count == 0 || edgeCounts) return count
            if (otherExact > 0) return 0
            val other = if (side == '<') '>' else '<'
            val realOther = (fix.near.keys + fix.against.keys).any { it.first() == other && it.length > 1 }
            return if (realOther) count else 0
        }
        val exactBefore = if (before.isEmpty()) 0 else fix.near["<$before"] ?: 0
        val exactAfter = if (after.isEmpty()) 0 else fix.near[">$after"] ?: 0
        val beforeDoubt = if (before.isEmpty()) edgeAgainst('<', exactAfter) else fix.against["<$before"] ?: 0
        val afterDoubt = if (after.isEmpty()) edgeAgainst('>', exactBefore) else fix.against[">$after"] ?: 0
        // A real neighbour where the person once kept the raw words counts twice. Two positive corrections
        // in exactly that context still do not rewrite it; sustained later corrections can.
        val beforeExact = if (before.isEmpty()) 0 else fix.against["<$before"] ?: 0
        val afterExact = if (after.isEmpty()) 0 else fix.against[">$after"] ?: 0
        val againstReal = fix.against.keys.any { it.length > 1 }
        val contradictionDoubt = when {
            fix.contradictions == 0 -> 0
            !againstReal -> 4 * fix.contradictions
            beforeExact > 0 || afterExact > 0 -> 4 * fix.contradictions
            else -> 0
        }
        return contradictionDoubt + 2 * contextWeight * (beforeDoubt + afterDoubt + beforeExact + afterExact)
    }

    /** Closed-class and very common words in English and French. A structural correction made only of these
     * ("in to" to "into", "peut etre" to "peut-être") still needs repeated or contextual proof. */
    internal val commonWords = ("a an the and or but to too of in on at for with without from by as is are was were be been " +
        "it its this that these those there their they we you i he she his her him them us my your our not no yes do does did " +
        "have has had can could will would should may might must if then than when where what who how all any some every thing " +
        "long term le la les un une des de du a à et ou mais dans sur sous avec sans pour par ce cet cette ces son sa ses mon ma mes " +
        "ton ta tes notre votre leur je tu il elle nous vous ils elles est sont était étaient ai as avez ont ne pas plus moins très " +
        "qui que quoi dont où quand comme si y en au aux se peut être etre cela ceci long terme").split(' ').toSet()

    /** Words after which a digit reading is plausible rather than an unfinished "to"/"for" phrase. This is a small
     * grammatical context class, not a list of corrections. */
    private val openNumberContexts = setOf("now", "today", "tomorrow", "tonight", "again", "soon", "later", "please",
        "first", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "maintenant", "demain", "ici", "soir", "heure", "heures", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")

    /** Four extra points when the heard phrase is distinctive enough that one correction is meaningful: a letter/number
     * mix, a number homophone where the ordinary reading does not fit here, or an uncommon split/merged/hyphenated form
     * at a phrase edge, or a missing apostrophe at the start. Single common words never get the structural bonus. */
    private fun confidence(fix: DictationFix, before: String, after: String): Int {
        val heardWords = DictationText.words(fix.heard).map { DictationText.key(it.text) }
        if (heardWords.size == 1 && before.isEmpty() && DictationText.letters(fix.heard) == DictationText.letters(fix.meant) &&
            formKey(fix.heard) != formKey(fix.meant) && (fix.heard.none { it == '\u0027' || it == '’' } ||
            fix.meant.none { it == '\u0027' || it == '’' })) return 4
        if (heardWords.size < 2) return 0
        val hasDigits = heardWords.any { word -> word.any(Char::isDigit) }
        val hasLetters = heardWords.any { word -> word.any(Char::isLetter) }
        if (hasDigits && hasLetters) return 4
        val meantWords = DictationText.words(fix.meant).map { DictationText.key(it.text) }
        val tokenNumber = heardWords.size == meantWords.size && heardWords.indices.any { DictationNumbers.equivalent(heardWords[it], meantWords[it]) }
        val wholeNumber = DictationNumbers.equivalent(fix.heard, fix.meant)
        if ((tokenNumber || wholeNumber) && (after.isEmpty() || after in openNumberContexts)) return 4
        val heardPattern = pattern(fix.heard) ?: return 0
        val meantPattern = pattern(fix.meant) ?: return 0
        val structural = heardWords.size != meantWords.size || heardPattern.separators != meantPattern.separators ||
            (DictationText.letters(fix.heard) == DictationText.letters(fix.meant) && formKey(fix.heard) != formKey(fix.meant))
        val contentful = heardWords.any { DictationText.folded(it) !in commonWords }
        return if (structural && contentful && after.isEmpty()) 4 else 0
    }

    /** The fix for one heard phrase between [before] and [after], or null to keep it: the best supported meaning,
     * when it has at least four points (two fixes, or one with matching context or a distinctive shape), more than
     * twice its doubt, and no other meaning as strong. So "there" fixed to "their" after "see you" stays "there"
     * after "went" when that was kept, and a capital fixed in one phrase isn't forced on every other. */
    fun choose(fixes: List<DictationFix>, before: String, after: String): DictationFix? =
        choose(fixes, before, after, DictationOrdinary.Evidence(null))

    internal fun choose(fixes: List<DictationFix>, before: String, after: String,
                        ev: DictationOrdinary.Evidence, nounGroupDet: Boolean = false): DictationFix? {
        var candidates = fixes
        // When one meaning of these heard words was taken back in favour of another, the phrase is ambiguous.
        // The meaning taught latest wins once it has its own support; the taken-back meaning stays retired
        // instead of blocking the newer one forever.
        if (fixes.mapTo(HashSet()) { formKey(it.meant) }.size > 1 && fixes.any { it.contradictions > 0 }) {
            val newest = fixes.maxOf { it.lastAt }
            candidates = fixes.filter { it.lastAt == newest }
        }
        var best: DictationFix? = null
        var bestScore = 0
        var tie = false
        for (fix in candidates) {
            val score = support(fix, before, after, ev, nounGroupDet)
            if (score < 2 * minimumCount || score <= 2 * doubt(fix, before, after, ev)) continue
            if (score > bestScore) { best = fix; bestScore = score; tie = false }
            else if (score == bestScore && formKey(fix.meant) != formKey(best!!.meant)) tie = true
        }
        return if (tie) null else best
    }

    /** The fixes Hox applies, with the ones switched off in Settings left out. */
    fun active(fixes: List<DictationFix>, disabled: Set<String>) = fixes.filter { it.id !in disabled }

    /** Learned spellings with capitals ("Claude", "OpenCode"), which formatting must not undo. A fix proved only
     * by solo common-word dictations is contextual and never becomes a forced spelling. */
    fun spellings(fixes: List<DictationFix>) = fixes.filter(::contextFree).map { it.meant.trim() }.filter { it.any(Char::isUpperCase) }

    /** Replaces each heard word or phrase, whole words only and never inside a longer token. Spaces and hyphens
     * in the heard phrase must be the same ones again; the meant spelling keeps its capitals or follows case. */
    @JvmOverloads
    fun apply(fixes: List<DictationFix>, text: String, frequency: WordFrequency? = null): String {
        if (fixes.isEmpty() || text.isEmpty()) return text
        val ev = DictationOrdinary.Evidence(frequency)
        val table = HashMap<PhrasePattern, MutableList<DictationFix>>()
        for (fix in fixes) {
            val key = pattern(fix.heard) ?: continue
            val meant = fix.meant.trim()
            if (!withinWordLimits(fix.heard, meant) || meant.isEmpty()) continue
            table.getOrPut(key) { ArrayList() } += fix
        }
        if (table.isEmpty() || text.isEmpty()) return text
        val longest = table.keys.maxOf { it.keys.size }
        val words = DictationText.words(text)
        val out = StringBuilder(text.length)
        var copied = 0
        var index = 0
        while (index < words.size) {
            var matched = 0
            // A word being talked about rather than used ("the word X", "le mot X") is a mention: a learned
            // fix describes how the word is written when used, so it must not rewrite a mention of it.
            if (isMention(words, index, text)) { index++; continue }
            for (count in minOf(longest, words.size - index) downTo 1) {
                val window = words.subList(index, index + count)
                val keys = ArrayList<String>(count)
                val separators = ArrayList<String>()
                keys += DictationText.key(window.first().text)
                var readable = true
                for (part in 1 until window.size) {
                    val separator = DictationText.separator(text.substring(window[part - 1].end, window[part].start))
                    if (separator == null) { readable = false; break }
                    separators += separator
                    keys += DictationText.key(window[part].text)
                }
                if (!readable) continue
                val found = table[PhrasePattern(keys, separators)] ?: continue
                val start = window.first().start
                val end = window.last().end
                if (!bounded(start, end, text)) continue
                val before = words.getOrNull(index - 1)?.let { previous ->
                    // A clause mark before the match starts a new clause: the word after it sits where a
                    // sentence-start word sits, so a name spelling taught mid-sentence may apply there
                    // ("i sent the letter, cloud replied" -> "Claude replied").
                    val gap = text.substring(previous.end, start)
                    if (gap.any { it in ",.;:!?…\n\r" }) "" else DictationText.key(previous.text)
                } ?: ""
                val after = words.getOrNull(index + count)?.let { DictationText.key(it.text) } ?: ""
                val nounGroupDet = determinerInNounGroup(words, index, text, ev)
                val meant = choose(found, before, after, ev, nounGroupDet)?.meant?.trim() ?: continue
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

    /** Whether a determiner sits anywhere in the noun group before the match at [index]: scanning back through
     * adjectives and other open-class words ("a small cloud", "the big grey cloud", "un petit nuage"), stopping
     * at a clause mark, a pronoun, a preposition or a conjunction, which end the noun group. An ordinary noun
     * with a determiner in its group is the ordinary word, not a name. */
    private fun determinerInNounGroup(words: List<DictationWord>, index: Int, text: String,
                                      ev: DictationOrdinary.Evidence): Boolean {
        var i = index - 1
        while (i >= 0) {
            val gap = text.substring(words[i].end, if (i + 1 < words.size) words[i + 1].start else words[i].end)
            if (gap.any { it in ",.;:!?…\n\r" }) return false
            when (ev.wordClass(DictationText.key(words[i].text))) {
                DictationOrdinary.WClass.DET -> return true
                DictationOrdinary.WClass.PRON, DictationOrdinary.WClass.PREP,
                DictationOrdinary.WClass.CONJ, DictationOrdinary.WClass.EDGE -> return false
                else -> i--
            }
        }
        return false
    }

    /** Nouns that introduce a mention when a determiner precedes them ("the word X", "le mot X"): the word
     * after them is being talked about, not used, so a learned fix must not rewrite it. A closed linguistic
     * class, not a list of corrected words. */
    private val mentionNouns = setOf("word", "words", "mot", "mots", "term", "terms", "terme", "termes",
        "letter", "letters", "lettre", "lettres", "spelling", "spellings", "orthographe", "orthographes")

    /** Determiners that can precede a mention noun. */
    private val mentionDeterminers = setOf("the", "a", "an", "this", "that", "these", "those",
        "le", "la", "les", "un", "une", "des", "ce", "cet", "cette", "ces",
        "mon", "ma", "mes", "ton", "ta", "tes", "son", "sa", "ses", "notre", "votre", "leur")

    /** Whether the match starting at [index] is a mention: a determiner plus a mention noun right before it,
     * with no clause punctuation in between ("the word X"), so "the letter, cloud replied" still uses the word. */
    private fun isMention(words: List<DictationWord>, index: Int, text: String): Boolean {
        if (index < 2) return false
        if (DictationText.key(words[index - 1].text) !in mentionNouns ||
            DictationText.key(words[index - 2].text) !in mentionDeterminers) return false
        // A comma or a sentence mark between the mention noun and the word ends the mention.
        for (gap in listOf(text.substring(words[index - 2].end, words[index - 1].start),
            text.substring(words[index - 1].end, words[index].start)))
            if (gap.any { it in ",.;:!?…\n\r" }) return false
        return true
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
        VocabularySpelling.sanitize(vocabulary + fixes.filter(::contextFree).map { it.meant })

    /** One fix a line, tab-separated: heard, meant, count, contradictions, lastAt, then the weak kept count
     * when needed, then the two context fields and the solo count. Five- through eight-field lines from older
     * installs still decode. */
    fun encode(records: List<DictationFix>) = records.joinToString("\n") {
        val fields = mutableListOf(it.heard, it.meant, it.count.toString(), it.contradictions.toString(), it.lastAt.toString())
        val hasContexts = it.near.isNotEmpty() || it.against.isNotEmpty()
        if (it.kept > 0 || hasContexts || it.solo != null) fields += it.kept.toString()
        if (hasContexts || it.solo != null) fields += listOf(contexts(it.near), contexts(it.against))
        if (it.solo != null) fields += it.solo.toString()
        fields.joinToString("\t") { value -> escape(value) }
    }

    /** Contexts as "<word" or ">word", a space, and the count, one per line inside the escaped field. */
    private fun contexts(map: Map<String, Int>) = map.entries.joinToString("\n") { it.key + " " + it.value }

    private fun contexts(field: String): Map<String, Int> = field.split('\n').mapNotNull { line ->
        val space = line.lastIndexOf(' ')
        if (space < 1 || (line[0] != '<' && line[0] != '>')) return@mapNotNull null
        val count = line.substring(space + 1).toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        line.substring(0, space) to count
    }.toMap()

    fun decode(text: String): List<DictationFix> = text.split('\n').mapNotNull { line ->
        if (line.isEmpty()) return@mapNotNull null
        val fields = line.split('\t')
        if (fields.size !in setOf(5, 6, 7, 8, 9)) return@mapNotNull null
        val heard = unescape(fields[0])
        val meant = unescape(fields[1])
        val count = fields[2].toIntOrNull() ?: return@mapNotNull null
        val contradictions = fields[3].toIntOrNull() ?: return@mapNotNull null
        val at = fields[4].toLongOrNull() ?: return@mapNotNull null
        val kept = if (fields.size == 6 || fields.size >= 8) fields[5].toIntOrNull() ?: return@mapNotNull null else 0
        val solo = if (fields.size == 9) fields[8].toIntOrNull() ?: return@mapNotNull null else null
        if (heard.isBlank() || meant.isBlank() || count < 1 || contradictions < 0 || kept < 0 ||
            solo != null && solo !in 0..count) return@mapNotNull null
        when (fields.size) {
            7 -> DictationFix(heard, meant, count, contradictions, at,
                near = contexts(unescape(fields[5])), against = contexts(unescape(fields[6])))
            8 -> DictationFix(heard, meant, count, contradictions, at,
                near = contexts(unescape(fields[6])), against = contexts(unescape(fields[7])), kept = kept)
            9 -> DictationFix(heard, meant, count, contradictions, at,
                near = contexts(unescape(fields[6])), against = contexts(unescape(fields[7])), kept = kept, solo = solo)
            else -> DictationFix(heard, meant, count, contradictions, at, kept = kept)
        }
    }

    /** Negative evidence against a fix. [strong] is the person changing an applied fix back; weak evidence is
     * only the raw words having been left unchanged. */
    private class Negative(val before: String, val after: String, val strong: Boolean)

    /** Where [edit] says [fix] was wrong, as the words before and after, or null when it doesn't. */
    private fun contradiction(edit: DictationEdit, fix: DictationFix): Negative? {
        val heardKey = formKey(fix.heard)
        val meantKey = formKey(fix.meant)
        val heardRun = DictationText.words(fix.heard).map { DictationText.key(it.text) }
        for (run in edit.keptHeard) {
            val at = runAt(run, heardRun)
            if (at >= 0) return Negative(run.getOrNull(at - 1) ?: "", run.getOrNull(at + heardRun.size) ?: "", false)
        }
        for (pair in edit.pairs) {
            val pairHeard = formKey(pair.heard)
            val pairInserted = formKey(pair.inserted)
            val pairMeant = formKey(pair.meant)
            val extended = DictationText.letters(pair.meant).length > DictationText.letters(fix.meant).length &&
                DictationText.letters(pair.meant).startsWith(DictationText.letters(fix.meant))
            val changedFix = pairHeard == heardKey && pairInserted == meantKey && pair.meant != fix.meant && !extended
            val reversed = pairMeant == heardKey && pairMeant != meantKey &&
                (pairInserted == meantKey || pairHeard == meantKey)
            if (changedFix || reversed) return Negative(pair.before, pair.after, true)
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
        out["<$before"] = (out["<$before"] ?: 0) + 1
        out[">$after"] = (out[">$after"] ?: 0) + 1
        return trimmed(out, setOf("<$before", ">$after"))
    }

    private fun joined(a: Map<String, Int>, b: Map<String, Int>): Map<String, Int> {
        if (b.isEmpty()) return a
        val out = LinkedHashMap(a)
        for ((key, value) in b) out[key] = (out[key] ?: 0) + value
        return trimmed(out)
    }

    private fun trimmed(map: Map<String, Int>, protected: Set<String> = emptySet()): Map<String, Int> {
        val sides = map.entries.groupBy { it.key.first() }
        if (sides.values.all { it.size <= maxContexts }) return map
        return sides.values.flatMap { side ->
            // The keys just learned are never evicted; the weakest others go first.
            val keep = side.filter { it.key in protected }
            val rest = side.filter { it.key !in protected }.sortedByDescending { it.value }
            (keep + rest.take(maxContexts - keep.size)).map { it.key to it.value }
        }.toMap()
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
    private var cachedRaw: String? = null
    private var cachedRecords: List<DictationFix> = emptyList()
    private var cachedDisabledRaw: String? = null
    private var cachedDisabled: Set<String> = emptySet()

    private val records get() = decoded(prefs.getString(FIXES, null).orEmpty())
    private fun decoded(raw: String): List<DictationFix> = synchronized(this) {
        if (raw != cachedRaw) {
            cachedRecords = DictationFixes.decode(raw)
            cachedRaw = raw
        }
        cachedRecords
    }

    fun learned() = DictationFixes.learned(records)

    /** Whether this phone keeps any fix at all, learned or still below the threshold. */
    fun hasRecords() = records.isNotEmpty()

    fun disabled(): Set<String> {
        val raw = prefs.getString(DISABLED, null).orEmpty()
        return synchronized(this) {
            if (raw != cachedDisabledRaw) {
                cachedDisabled = raw.split('\n').filter(String::isNotEmpty).toSet()
                cachedDisabledRaw = raw
            }
            cachedDisabled
        }
    }

    /** The fixes Hox applies, with the ones turned off in Settings left out. */
    fun active() = DictationFixes.active(learned(), disabled())

    /** Every fix Hox may apply where the words around it agree, learned or seen once. */
    fun usable() = DictationFixes.usable(records, disabled())

    /** The learned fixes and every usable fix, from one decode and one read of the disabled ids. */
    fun activeAndUsable(): Pair<List<DictationFix>, List<DictationFix>> {
        val all = records
        val off = disabled()
        return DictationFixes.active(DictationFixes.learned(all), off) to DictationFixes.usable(all, off)
    }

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
