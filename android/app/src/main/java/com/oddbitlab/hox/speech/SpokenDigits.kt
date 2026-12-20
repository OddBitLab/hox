package com.oddbitlab.hox.speech

import java.util.Locale

/** Spoken numbers as digits, French and English, pure string rules — no model, no network.
 *
 * The speech model sometimes writes a number in words ("vingt-trois euros") and sometimes in digits
 * ("23 euros"); people expect digits for prices, hours, dates, phone numbers, percentages, measures
 * and counts of ten or more, and words in "un ami", "les deux", "une fois", "one of them", "second".
 * This converter rewrites a number said in words into digits only inside clear patterns, and leaves
 * everything else exactly as heard:
 *
 * - number + money or percent ("vingt-trois euros" -> "23 euros", "twenty percent" -> "20 percent",
 *   "vingt pour cent" -> "20 pour cent");
 * - clock times ("quinze heures trente" -> "15 h 30", "six heures et demie" -> "6 h 30",
 *   "half past six" -> "6:30");
 * - dates ("le vingt-trois décembre" -> "le 23 décembre", "le premier mai" -> "le 1er mai",
 *   "December twenty-third" -> "December 23rd", "the fourth of July" -> "the 4th of July");
 * - measures ("vingt kilomètres" -> "20 kilomètres", "five miles" -> "5 miles",
 *   "dans vingt minutes" -> "dans 20 minutes");
 * - phone numbers said in pairs, after "numéro"/"number" or starting with zero
 *   ("zéro six douze trente-quatre…" -> "06 12 34 56 70", "five five five one two three…" ->
 *   "555-123-4567");
 * - "numéro", "page", "chapitre", "number", "chapter" + a number ("page vingt-trois" -> "page 23");
 * - decimals ("trois virgule cinq kilomètres" -> "3,5 kilomètres",
 *   "five point five kilometers" -> "5.5 kilometers");
 * - any number of ten or more standing alone as a count ("vingt-trois personnes" -> "23 personnes").
 *
 * Never below ten without a unit or one of the patterns above ("les deux", "one of them" stay).
 * Never two separate numbers joined ("vingt trente" stays, and neither half is rewritten). Never
 * fixed expressions ("mille mercis", "cent fois", "des mille et des cents", "one in a million",
 * "quatre-quarts", "soixante-huitard", "Deux-Sèvres"), never a name ("Vingt Mille Lieues sous les
 * mers", "Twenty One Pilots"), never an ordinal ("le premier", "the twenty first floor"), never
 * arithmetic ("dix moins trois", "ten minus five"). French reads soixante-dix, quatre-vingt-onze,
 * septante, huitante, nonante, "et demie" and "virgule". Digits already written stay as written,
 * and a number the model capitalised mid-sentence stays as said. A bare "mille" with no coefficient
 * stays a word outside the money and measure patterns ("le Pays des mille lacs" is a name, not a
 * count). Digits are written plain, without grouping separators. */
internal object SpokenDigits {
    private const val CAP = 1_000_000_000L

    fun apply(text: String, language: String?): String {
        val code = language?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT) ?: return text
        val french = when (code) {
            "fr" -> true
            "en" -> false
            else -> return text
        }
        if (text.isBlank()) return text
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return text
        val atoms = atomize(tokens, french)
        val walk = Walk(tokens, atoms, french)
        val edits = mutableListOf<Edit>()
        var i = 0
        while (i < tokens.size) {
            val span = walk.step(i)
            if (span != null) {
                edits += Edit(tokens[span.first].start, tokens[span.last].end, span.text)
                i = span.last + 1
            } else i++
        }
        if (edits.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        for (e in edits) {
            out.append(text, cursor, e.start).append(e.text)
            cursor = e.end
        }
        return out.append(text, cursor, text.length).toString()
    }

    private class Edit(val start: Int, val end: Int, val text: String)
    private class Span(val first: Int, val last: Int, val text: String)

    // Tokens

    private class Token(val start: Int, val end: Int, val lead: String, val core: String, val trail: String,
                        val hasDigit: Boolean, val startsSentence: Boolean) {
        val word: String = normalize(core)
        val open: Boolean get() = trail.isEmpty()
        val capital: Boolean get() = core.isNotEmpty() && core[0].isUpperCase()
    }

    private fun isWordChar(c: Char) = c.isLetterOrDigit() || c in "-'’%€$°"

    private fun tokenize(text: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var i = 0
        var previousEnd = 0
        var previousTrail = ""
        while (i < text.length) {
            if (text[i].isWhitespace()) { i++; continue }
            val start = i
            while (i < text.length && !text[i].isWhitespace()) i++
            val end = i
            var cs = start
            while (cs < end && !isWordChar(text[cs])) cs++
            var ce = end
            while (ce > cs && !isWordChar(text[ce - 1])) ce--
            val gap = text.substring(if (tokens.isEmpty()) 0 else previousEnd, start)
            val startsSentence = tokens.isEmpty() || '\n' in gap ||
                previousTrail.lastOrNull()?.let { it in ".!?…:" } == true
            val core = text.substring(cs, ce)
            tokens += Token(start, end, text.substring(start, cs), core, text.substring(ce, end),
                core.any { it.isDigit() }, startsSentence)
            previousEnd = end
            previousTrail = text.substring(ce, end)
        }
        return tokens
    }

    /** Lower case, folded accents and apostrophes, so French speech that drops them still matches;
     * the written words themselves are never touched, only replaced spans are. */
    private fun normalize(s: String): String {
        val out = StringBuilder(s.length)
        for (c in s.lowercase(Locale.ROOT)) {
            when (c) {
                'à', 'â', 'ä' -> out.append('a')
                'é', 'è', 'ê', 'ë' -> out.append('e')
                'î', 'ï' -> out.append('i')
                'ô', 'ö' -> out.append('o')
                'ù', 'û', 'ü' -> out.append('u')
                'ç' -> out.append('c')
                'œ' -> out.append("oe")
                'æ' -> out.append("ae")
                '’' -> out.append('\'')
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    // Number words

    private enum class Kind { UNIT, TEEN, TENS, HUNDRED, SCALE, ET }
    private class Atom(val kind: Kind, val value: Long, val word: String, val token: Int)

    private val frUnits = mapOf("zero" to 0L, "un" to 1L, "une" to 1L, "deux" to 2L, "trois" to 3L,
        "quatre" to 4L, "cinq" to 5L, "six" to 6L, "sept" to 7L, "huit" to 8L, "neuf" to 9L)
    private val frTeens = mapOf("dix" to 10L, "onze" to 11L, "douze" to 12L, "treize" to 13L,
        "quatorze" to 14L, "quinze" to 15L, "seize" to 16L)
    private val frTens = mapOf("vingt" to 20L, "vingts" to 20L, "trente" to 30L, "quarante" to 40L,
        "cinquante" to 50L, "soixante" to 60L, "septante" to 70L, "huitante" to 80L, "nonante" to 90L)
    private val frHundreds = mapOf("cent" to 100L, "cents" to 100L)
    private val frScales = mapOf("mille" to 1000L, "mil" to 1000L, "million" to 1_000_000L,
        "millions" to 1_000_000L, "milliard" to 1_000_000_000L, "milliards" to 1_000_000_000L)

    private val enUnits = mapOf("zero" to 0L, "one" to 1L, "two" to 2L, "three" to 3L, "four" to 4L,
        "five" to 5L, "six" to 6L, "seven" to 7L, "eight" to 8L, "nine" to 9L)
    private val enTeens = mapOf("ten" to 10L, "eleven" to 11L, "twelve" to 12L, "thirteen" to 13L,
        "fourteen" to 14L, "fifteen" to 15L, "sixteen" to 16L, "seventeen" to 17L, "eighteen" to 18L,
        "nineteen" to 19L)
    private val enTens = mapOf("twenty" to 20L, "thirty" to 30L, "forty" to 40L, "fifty" to 50L,
        "sixty" to 60L, "seventy" to 70L, "eighty" to 80L, "ninety" to 90L)
    private val enScales = mapOf("thousand" to 1000L, "million" to 1_000_000L, "billion" to 1_000_000_000L)

    private fun atomKind(word: String, french: Boolean): Pair<Kind, Long>? {
        if (french) {
            frUnits[word]?.let { return Kind.UNIT to it }
            frTeens[word]?.let { return Kind.TEEN to it }
            frTens[word]?.let { return Kind.TENS to it }
            frHundreds[word]?.let { return Kind.HUNDRED to it }
            frScales[word]?.let { return Kind.SCALE to it }
            if (word == "et") return Kind.ET to 0L
        } else {
            enUnits[word]?.let { return Kind.UNIT to it }
            enTeens[word]?.let { return Kind.TEEN to it }
            enTens[word]?.let { return Kind.TENS to it }
            if (word == "hundred") return Kind.HUNDRED to 100L
            enScales[word]?.let { return Kind.SCALE to it }
            if (word == "and") return Kind.ET to 0L
        }
        return null
    }

    /** A token whose hyphen parts are not all number words ("vingt-troisième", "Deux-Sèvres",
     * "quatre-quarts") yields no atoms at all, so it can never be read as a number. */
    private fun atomize(tokens: List<Token>, french: Boolean): List<Atom> {
        val atoms = mutableListOf<Atom>()
        for ((ti, t) in tokens.withIndex()) {
            if (t.hasDigit || t.core.isEmpty()) continue
            val parts = t.core.split('-').filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            val kinds = parts.map { atomKind(normalize(it), french) }
            if (kinds.any { it == null }) continue
            for (p in parts.indices) {
                val (kind, value) = kinds[p]!!
                atoms += Atom(kind, value, normalize(parts[p]), ti)
            }
        }
        return atoms
    }

    // Cardinal parsers: value and next atom index, or null. A sequence crosses into the next token
    // only when that token directly follows and the previous one carries no mark, so "vingt, trente"
    // and "vingt 23 trente" never read as one number.

    private class Parser(val atoms: List<Atom>, val tokens: List<Token>, val french: Boolean) {
        var from = 0

        private fun reachable(k: Int): Boolean {
            if (k <= 0) return true
            val prev = atoms[k - 1].token
            val cur = atoms[k].token
            if (cur == prev) return true
            if (cur != prev + 1) return false
            return tokens[prev].open
        }

        private fun at(k: Int): Atom? = atoms.getOrNull(k)?.takeIf { k == from || reachable(k) }

        fun parseNumber(start: Int): Pair<Long, Int>? {
            from = start
            val first = at(start) ?: return null
            var total = 0L
            var current = 0L
            var j = start
            if (first.kind == Kind.SCALE) {
                // French "mille" stands alone; a million or a thousand needs its coefficient.
                if (!french || first.value != 1000L) return null
                total = 1000L
                j = start + 1
                val sub = parseUnder1000(j)
                if (sub != null && sub.first > 0) { current = sub.first; j = sub.second }
            } else {
                val under = parseUnder1000(j) ?: return null
                current = under.first
                j = under.second
            }
            while (true) {
                val a = at(j) ?: break
                if (a.kind != Kind.SCALE || current <= 0) break
                total += current * a.value
                current = 0
                j++
                val subStart = if (!french && at(j)?.kind == Kind.ET) j + 1 else j
                val sub = parseUnder1000(subStart)
                if (sub != null && sub.first > 0) { current = sub.first; j = sub.second } else break
            }
            return (total + current) to j
        }

        fun parseUnder1000(start: Int): Pair<Long, Int>? {
            val a = at(start) ?: return null
            if (a.kind == Kind.HUNDRED) {
                if (!french) return null // English "hundred" needs a coefficient ("a hundred" stays)
                var v = a.value
                var j = start + 1
                val sub = parseUnder100(j)
                if (sub != null && sub.first > 0) { v += sub.first; j = sub.second }
                return v to j
            }
            val under = parseUnder100(start) ?: return null
            var v = under.first
            var j = under.second
            val h = at(j)
            if (h != null && h.kind == Kind.HUNDRED && v in 1..99) {
                v *= 100
                j++
                val subStart = if (!french && at(j)?.kind == Kind.ET) j + 1 else j
                val sub = parseUnder100(subStart)
                if (sub != null && sub.first > 0) { v += sub.first; j = sub.second }
            }
            return v to j
        }

        fun parseUnder100(start: Int): Pair<Long, Int>? {
            val a = at(start) ?: return null
            when (a.kind) {
                Kind.UNIT -> {
                    // "quatre-vingt(s)" and its compounds, with or without hyphens.
                    if (french && a.value == 4L) {
                        val b = at(start + 1)
                        if (b != null && b.kind == Kind.TENS && b.value == 20L) {
                            var v = 80L
                            var j = start + 2
                            val c = at(j)
                            if (c != null && c.kind == Kind.UNIT && c.value in 1..9) { v += c.value; j++ }
                            else if (c != null && c.kind == Kind.TEEN) {
                                v += c.value
                                j++
                                val d = at(j)
                                if (d != null && d.kind == Kind.UNIT && d.value in 1..9) { v += d.value; j++ }
                            }
                            return v to j
                        }
                    }
                    return a.value to (start + 1)
                }
                Kind.TEEN -> {
                    var v = a.value
                    var j = start + 1
                    // "dix-sept", "dix-huit", "dix-neuf", hyphenated or not.
                    if (french && a.value == 10L) {
                        val b = at(j)
                        if (b != null && b.kind == Kind.UNIT && b.value in 7..9) { v += b.value; j++ }
                    }
                    return v to j
                }
                Kind.TENS -> {
                    var v = a.value
                    var j = start + 1
                    val b = at(j)
                    if (french && b != null && b.kind == Kind.ET) {
                        // "vingt et un", "soixante et onze", "septante et un".
                        val c = at(j + 1)
                        if (c != null && ((c.kind == Kind.UNIT && c.value == 1L) ||
                                (c.kind == Kind.TEEN && c.value == 11L))) {
                            v += c.value
                            j += 2
                        }
                        return v to j
                    }
                    if (french && a.value == 60L) {
                        // "soixante-deux" to "soixante-neuf" (62-69), "soixante-dix" to
                        // "soixante-dix-neuf" (70-79).
                        if (b != null && b.kind == Kind.TEEN) {
                            v += b.value
                            j++
                            val c = at(j)
                            if (c != null && c.kind == Kind.UNIT && c.value in 1..9) { v += c.value; j++ }
                        } else if (b != null && b.kind == Kind.UNIT && b.value in 1..9) {
                            v += b.value
                            j++
                        }
                        return v to j
                    }
                    if (b != null && b.kind == Kind.UNIT && b.value in 1..9) { v += b.value; j++ }
                    return v to j
                }
                else -> return null
            }
        }
    }

    // Word sets

    private val frMonths = setOf("janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout",
        "septembre", "octobre", "novembre", "decembre")
    private val enMonths = setOf("january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december")
    private val enCapitalMonths = setOf("may", "march")

    private val frMoney = setOf("euro", "euros", "€", "dollar", "dollars", "$", "centime", "centimes", "%")
    private val enMoney = setOf("dollar", "dollars", "$", "euro", "euros", "€", "cent", "cents", "percent", "%")

    private val frMeasureUnits = setOf("kilometre", "kilometres", "km", "kilogramme", "kilogrammes", "kg", "kilo",
        "kilos", "gramme", "grammes", "metre", "metres", "centimetre", "centimetres", "cm", "millimetre",
        "millimetres", "mm", "litre", "litres", "degre", "degres", "°c", "°", "minute", "minutes",
        "seconde", "secondes", "an", "ans", "annee", "annees", "jour", "jours", "journee", "journees",
        "mile", "miles")
    /** The units "un"/"une" becomes 1 before; articles stay ("une minute", "un an"). */
    private val frOneUnits = setOf("km", "kilometre", "kilometres", "kg", "kilogramme", "kilogrammes",
        "kilo", "kilos", "gramme", "grammes", "metre", "metres", "centimetre", "centimetres", "cm",
        "millimetre", "millimetres", "mm", "litre", "litres", "degre", "degres", "°c", "°", "mile", "miles")
    private val enMeasureUnits = setOf("km", "kilometer", "kilometers", "kilometre", "kilometres", "kg",
        "kilogram", "kilograms", "kilo", "kilos", "gram", "grams", "pound", "pounds", "lb", "lbs",
        "ounce", "ounces", "oz", "mile", "miles", "meter", "meters", "metre", "metres", "centimeter",
        "centimeters", "centimetre", "centimetres", "cm", "millimeter", "millimeters", "mm", "liter",
        "liters", "litre", "litres", "gallon", "gallons", "degree", "degrees", "minute", "minutes",
        "second", "seconds", "year", "years", "day", "days", "inch", "inches")
    private val enOneUnits = setOf("km", "kilometer", "kilometers", "kilometre", "kilometres", "kg",
        "kilogram", "kilograms", "kilo", "kilos", "gram", "grams", "pound", "pounds", "lb", "lbs",
        "ounce", "ounces", "oz", "mile", "miles", "meter", "meters", "metre", "metres", "centimeter",
        "centimeters", "centimetre", "centimetres", "cm", "millimeter", "millimeters", "mm", "liter",
        "liters", "litre", "litres", "gallon", "gallons", "degree", "degrees", "inch", "inches")

    private val frMarkers = setOf("numero", "page", "chapitre")
    private val enMarkers = setOf("number", "page", "chapter")
    private val frPhoneMarkers = setOf("numero", "telephone")
    private val enPhoneMarkers = setOf("number", "phone")

    private val enOrdinals = mapOf("first" to 1L, "second" to 2L, "third" to 3L, "fourth" to 4L,
        "fifth" to 5L, "sixth" to 6L, "seventh" to 7L, "eighth" to 8L, "ninth" to 9L, "tenth" to 10L,
        "eleventh" to 11L, "twelfth" to 12L, "thirteenth" to 13L, "fourteenth" to 14L, "fifteenth" to 15L,
        "sixteenth" to 16L, "seventeenth" to 17L, "eighteenth" to 18L, "nineteenth" to 19L,
        "twentieth" to 20L, "thirtieth" to 30L)
    private val frOrdinals = setOf("premier", "premiere", "premiers", "premieres", "second", "seconde")

    /** Words after which a number is not a count: times, fractions, arithmetic, fixed expressions. */
    private val afterStop = setOf("heure", "heures", "hour", "hours", "o'clock", "oclock", "mercis",
        "huitard", "huitards", "quart", "quarts", "tiers", "tier", "moitie", "demi", "demie", "half",
        "third", "thirds", "quarter", "quarters", "fourth", "fourths", "fifth", "fifths", "sixth",
        "sixths", "seventh", "sevenths", "eighth", "eighths", "ninth", "ninths", "tenth", "tenths",
        "moins", "minus", "plus", "divise", "divisee", "multiplie", "multipliee", "egal", "egale",
        "font", "over", "divided", "equals", "virgule", "point", "pour", "pied", "pieds", "foot", "feet")
    private val beforeStop = setOf("heure", "heures", "hour", "hours", "o'clock", "oclock", "virgule",
        "point", "pour", "moins", "minus")
    private val operators = setOf("moins", "minus", "plus", "divise", "divisee", "multiplie", "multipliee",
        "egal", "egale", "font", "fois", "times", "over", "divided", "equals")
    private val scaleWords = setOf("cent", "cents", "mille", "mil", "hundred", "thousand")
    private val connectors = setOf("des", "de", "du", "les", "le", "la", "un", "une", "en", "dans", "sur",
        "sous", "par", "pour", "avec", "sans", "a", "au", "aux", "entre", "between", "from", "to", "of",
        "in", "on", "at", "by", "with", "without", "the", "an", "or", "ni")
    private val halfWords = setOf("demi", "demie", "quart", "half")
    private val heightWords = setOf("foot", "feet", "pied", "pieds")
    /** Words that may stand between a phone marker and the number ("mon numéro est le zéro six…"). */
    private val phoneGapWords = setOf("is", "est", "le", "la", "the", "de", "du")

    // The walk

    private class Cardinal(val value: Long, val start: Int, val end: Int, val lastWord: String,
                           val bareThousand: Boolean)

    private class Walk(val tokens: List<Token>, val atoms: List<Atom>, val french: Boolean) {
        private val parser = Parser(atoms, tokens, french)
        private val tokenAtom = IntArray(tokens.size) { -1 }
        private val units = if (french) frMeasureUnits else enMeasureUnits
        private val oneUnits = if (french) frOneUnits else enOneUnits
        private val money = if (french) frMoney else enMoney
        private val markers = if (french) frMarkers else enMarkers
        private val phoneMarkers = if (french) frPhoneMarkers else enPhoneMarkers

        init {
            for ((i, a) in atoms.withIndex()) if (tokenAtom[a.token] < 0) tokenAtom[a.token] = i
        }

        /** The normalized word at [i], or "" past the ends. */
        private fun wordAt(i: Int): String = tokens.getOrNull(i)?.word ?: ""

        fun cardinalAt(i: Int): Cardinal? {
            if (i < 0 || i >= tokens.size || tokens[i].hasDigit) return null
            val a0 = tokenAtom[i]
            if (a0 < 0) return null
            val parsed = parser.parseNumber(a0) ?: return null
            if (parsed.second <= a0) return null
            // A bare "mille"/"mil" (no coefficient, nothing after) stays a word outside the clear
            // patterns: "le Pays des mille lacs", "mille mercis" are names and expressions, not counts.
            val bareThousand = atoms[a0].kind == Kind.SCALE && atoms[a0].value == 1000L &&
                parsed.first == 1000L
            return Cardinal(parsed.first, i, atoms[parsed.second - 1].token,
                atoms[parsed.second - 1].word, bareThousand)
        }

        private fun ordinalValue(w: String): Long? {
            if (french || w.isEmpty()) return null
            enOrdinals[w]?.let { return it }
            val parts = w.split('-')
            if (parts.size == 2) {
                val tens = enTens[parts[0]]
                val unit = enOrdinals[parts[1]]
                if (tens != null && unit != null && unit < 10) return tens + unit
            }
            return null
        }

        private fun ordinalAt(i: Int): Pair<Long, Int>? {
            if (i >= tokens.size || tokens[i].hasDigit) return null
            val v = ordinalValue(wordAt(i)) ?: return null
            if (v !in 1..31) return null
            return v to i
        }

        private fun isOrdinalWord(w: String): Boolean {
            if (w.isEmpty()) return false
            if (french) {
                if (w in frOrdinals || w.endsWith("ieme")) return true
                return w.split('-').any { it in frOrdinals || it.endsWith("ieme") }
            }
            return ordinalValue(w) != null
        }

        private fun suffix(v: Long) = if (v % 100 in 11..13) "th" else when (v % 10) {
            1L -> "st"; 2L -> "nd"; 3L -> "rd"; else -> "th"
        }

        /** Whether a cardinal starts at or before [i-1] and reaches [i] or touches it: the number at
         * [i] would be half of one number or the second of two. Scans back over open words, since a
         * cardinal's first word cannot always parse alone (English "hundred" needs its coefficient). */
        private fun cardinalBefore(i: Int): Boolean {
            var j = i - 1
            var steps = 0
            while (j >= 0 && steps < 6) {
                val c = cardinalAt(j)
                if (c != null) {
                    if (c.end >= i) return true
                    if (c.end == i - 1 && tokens[c.end].open) return true
                    return false
                }
                if (!tokens[j].open) return false
                j--
                steps++
            }
            return false
        }

        /** A number that must stay as said wherever it appears: beside another number, capitalised
         * like a name, followed by an ordinal or an unconsumed "et"/"and", inside a height, or
         * carrying a "et demi" half. */
        private fun blocked(c: Cardinal, i: Int): Boolean {
            // A number word right after (the parse stopped at an invalid continuation, so this is
            // the first of two numbers, or half of one): "vingt trente", "one hundred two hundred".
            if (tokens[c.end].open && c.end + 1 < tokens.size && tokenAtom[c.end + 1] >= 0) return true
            if (cardinalBefore(i)) return true
            if (tokens[i].capital) {
                if (!tokens[i].startsSentence) return true
                if (c.end + 1 < tokens.size && tokens[c.end + 1].capital) return true
            }
            if (tokens[c.end].open && isOrdinalWord(wordAt(c.end + 1))) return true
            if (tokens[c.end].open && (wordAt(c.end + 1) == "et" || wordAt(c.end + 1) == "and")) return true
            // An "et"/"and" or operator before it with a number before that: a range with "et"
            // ("entre seize et vingt ans"), a fixed expression, arithmetic — every rule stays out.
            if (connectorBlockedBefore(i)) return true
            if (i >= 2 && wordAt(i - 1) in heightWords && tokens[i - 1].open &&
                cardinalAt(i - 2)?.end == i - 2) return true
            // "deux kilos et demi", "two kilos and a half": the half belongs to the measure.
            val w1 = wordAt(c.end + 1)
            if (tokens[c.end].open && (w1 in units || w1 in money) && tokens[c.end + 1].open &&
                halfAfter(c.end + 2)) return true
            return false
        }

        /** The "et demi" / "and a half" tail after a measure, starting at [j]. */
        private fun halfAfter(j: Int): Boolean {
            val e = wordAt(j)
            if (e != "et" && e != "and") return false
            if (tokens.getOrNull(j)?.open != true) return false
            if (wordAt(j + 1) in halfWords) return true
            return wordAt(j + 1) == "a" && wordAt(j + 2) == "half"
        }

        /** Guards that only keep a bare count from becoming digits; patterns with a unit or a marker
         * decide on their own word. */
        private fun standaloneBlocked(c: Cardinal, i: Int): Boolean {
            val end = c.end
            if (tokens[end].open) {
                val w = wordAt(end + 1)
                if (w == "fois" || w == "times") {
                    if (c.lastWord in scaleWords) return true // "cent fois", "mille fois", "a hundred times"
                    if (tokens[end + 1].open && cardinalAt(end + 2) != null) return true // "vingt fois trois"
                } else if (w in afterStop) return true
            }
            val before = wordAt(i - 1)
            if (before in beforeStop) return true
            return false
        }

        /** An "et"/"and" or an operator before the number with another number before it: a range
         * with "et", a fixed expression ("des mille et des cents"), arithmetic ("divisé par dix").
         * Scans back over connector words; a cardinal reached directly means a range ("vingt à
         * trente"), which converts each side on its own. */
        private fun connectorBlockedBefore(i: Int): Boolean {
            var j = i - 1
            var steps = 0
            while (j >= 0 && steps < 6) {
                val w = wordAt(j)
                if (w == "et" || w == "and") {
                    val b = cardinalAt(j - 1)
                    return b != null && b.end == j - 1 && tokens[j - 1].open
                }
                if (w in operators) return cardinalBefore(j)
                if (w in connectors) { j--; steps++; continue }
                return false
            }
            return false
        }

        fun step(i: Int): Span? {
            val t = tokens[i]
            if (t.hasDigit) return null
            val w = t.word
            // A phone number after its marker word, across small gap words ("number is five five…").
            if (w in phoneMarkers) {
                var s = i + 1
                var skips = 0
                while (s < tokens.size && wordAt(s) in phoneGapWords && skips < 3) { s++; skips++ }
                phoneRun(s, true)?.let { return it }
            }
            // A phone number starting with zero.
            if (w == "zero" || (!french && w == "oh")) phoneRun(i, false)?.let { return it }
            // "half past six" -> "6:30".
            if (!french && w == "half" && t.open && wordAt(i + 1) == "past" &&
                tokens.getOrNull(i + 1)?.open == true) {
                val c = cardinalAt(i + 2)
                if (c != null && c.value in 1..12 && !blocked(c, i + 2))
                    return Span(i, c.end, t.lead + "${c.value}:30" + tokens[c.end].trail)
            }
            // "le vingt-trois décembre" -> "le 23 décembre", "le premier mai" -> "le 1er mai".
            if (french && w == "le" && t.open) {
                val c = cardinalAt(i + 1)
                if (c != null && c.value in 1..31 && tokens[c.end].open && wordAt(c.end + 1) in frMonths &&
                    !blocked(c, i + 1))
                    return Span(i + 1, c.end, tokens[i + 1].lead + "${c.value}" + tokens[c.end].trail)
                if ((wordAt(i + 1) == "premier" || wordAt(i + 1) == "premiere") &&
                    tokens.getOrNull(i + 1)?.open == true && wordAt(i + 2) in frMonths)
                    return Span(i + 1, i + 1, tokens[i + 1].lead + "1er" + tokens[i + 1].trail)
            }
            // "December twenty-third" -> "December 23rd", "June fifteen" -> "June 15".
            if (!french && w in enMonths && (w !in enCapitalMonths || t.capital) && t.open) {
                val o = ordinalAt(i + 1)
                if (o != null)
                    return Span(i + 1, o.second, tokens[i + 1].lead + "${o.first}${suffix(o.first)}" +
                        tokens[o.second].trail)
                val c = cardinalAt(i + 1)
                if (c != null && c.value in 1..31 && !blocked(c, i + 1))
                    return Span(i + 1, c.end, tokens[i + 1].lead + "${c.value}" + tokens[c.end].trail)
            }
            // "the fourth of July" -> "the 4th of July".
            if (!french && w == "the" && t.open) {
                val o = ordinalAt(i + 1)
                if (o != null && tokens[o.second].open && wordAt(o.second + 1) == "of" &&
                    tokens.getOrNull(o.second + 1)?.open == true && wordAt(o.second + 2) in enMonths)
                    return Span(i + 1, o.second, tokens[i + 1].lead + "${o.first}${suffix(o.first)}" +
                        tokens[o.second].trail)
            }
            // "page vingt-trois", "chapitre trois", "number seven" -> digits ("numéro un" stays).
            if (w in markers) {
                val c = cardinalAt(i + 1)
                if (c != null && c.value >= 2 && c.value < CAP && !blocked(c, i + 1))
                    return Span(i + 1, c.end, tokens[i + 1].lead + "${c.value}" + tokens[c.end].trail)
            }
            // A number said in words at [i].
            val c = cardinalAt(i) ?: return null
            if (c.value >= CAP) return null
            if (blocked(c, i)) return null
            val end = c.end
            val open = tokens[end].open
            val next = if (open) wordAt(end + 1) else ""
            // Decimals: "trois virgule cinq kilomètres" -> "3,5 kilomètres".
            if (open && (next == if (french) "virgule" else "point") && tokens[end + 1].open) {
                decimal(i, c)?.let { return it }
            }
            // Clock: "quinze heures trente" -> "15 h 30", "six heures et demie" -> "6 h 30".
            if (french && open && (next == "heure" || next == "heures") && tokens[end + 1].open &&
                c.value in 1..23) {
                return clock(i, c) // incomplete pattern: "heures" blocks any other reading below
            }
            // Money and percent.
            if (open && next.isNotEmpty()) {
                if (next in money) return Span(i, end, t.lead + "${c.value}" + tokens[end].trail)
                if (french && next == "pour" && tokens[end + 1].open && wordAt(end + 2) == "cent") {
                    // "cent pour cent" is the expression, not a percentage.
                    if (c.value == 100L && c.lastWord in setOf("cent", "cents")) return null
                    return Span(i, end, t.lead + "${c.value}" + tokens[end].trail)
                }
            }
            // Measures.
            if (open && next in units && (c.value != 1L || next in oneUnits))
                return Span(i, end, t.lead + "${c.value}" + tokens[end].trail)
            // A count of ten or more standing alone (a bare "mille" stays a word).
            if (c.value >= 10 && c.value < 1_000_000 && !c.bareThousand && !standaloneBlocked(c, i))
                return Span(i, end, t.lead + "${c.value}" + tokens[end].trail)
            return null
        }

        private fun clock(i: Int, c: Cardinal): Span? {
            val h = c.end + 1 // the "heures" token
            val m = cardinalAt(h + 1)
            if (m != null && m.value in 0..59 && !blocked(m, h + 1))
                return Span(i, m.end, tokens[i].lead + "${c.value} h ${m.value.toString().padStart(2, '0')}" +
                    tokens[m.end].trail)
            if (wordAt(h + 1) == "et" && tokens.getOrNull(h + 1)?.open == true) {
                when (wordAt(h + 2)) {
                    "demie", "demi" -> return Span(i, h + 2, tokens[i].lead + "${c.value} h 30" +
                        tokens[h + 2].trail)
                    "quart" -> return Span(i, h + 2, tokens[i].lead + "${c.value} h 15" +
                        tokens[h + 2].trail)
                }
            }
            return null
        }

        private fun singleDigit(k: Int): Int? {
            if (k >= tokens.size || tokens[k].hasDigit) return null
            val a0 = tokenAtom[k]
            if (a0 < 0) return null
            val a = atoms[a0]
            if (a.kind != Kind.UNIT || a.token != k) return null
            if (a0 + 1 < atoms.size && atoms[a0 + 1].token == k) return null // a hyphenated compound
            return a.value.toInt()
        }

        private fun decimal(i: Int, c: Cardinal): Span? {
            val m = c.end + 1 // the "virgule"/"point" token
            val digits = StringBuilder()
            var end = m
            var k = m + 1
            while (k < tokens.size) {
                val d = singleDigit(k) ?: break
                digits.append(d)
                end = k
                k++
                if (!tokens[k - 1].open) break
            }
            if (digits.isEmpty()) {
                val f = cardinalAt(m + 1)
                if (f == null || f.value !in 0..99) return null
                digits.append(f.value)
                end = f.end
            }
            // Another number right after: two readings ("deux virgule cinq vingt") — leave it.
            if (tokens[end].open && cardinalAt(end + 1) != null) return null
            // Only with a unit after, or a number of ten or more.
            val after = if (tokens[end].open) wordAt(end + 1) else ""
            if (c.value < 10 && after.isNotEmpty() &&
                after !in units && after !in money && after != "pour" && after != "percent") return null
            if (c.value < 10 && after.isEmpty()) return null
            val sep = if (french) "," else "."
            return Span(i, end, tokens[i].lead + "${c.value}$sep$digits" + tokens[end].trail)
        }

        private fun pairValue(k: Int): Pair<Long, Int>? {
            if (!french && wordAt(k) == "oh" && tokens[k].core == "oh" && !tokens[k].startsSentence &&
                tokens[k].open) return 0L to k
            val c = cardinalAt(k) ?: return null
            if (c.value !in 0..99) return null
            return c.value to c.end
        }

        /** Ten digits said in pairs or one by one: "06 12 34 56 70" in French, "555-123-4567" in
         * English. Only after a marker word or starting with zero, so a count list is never read
         * as a phone number. */
        private fun phoneRun(start: Int, marker: Boolean): Span? {
            if (start >= tokens.size) return null
            val values = mutableListOf<Long>()
            var k = start
            var lastEnd = -1
            while (k < tokens.size) {
                val v = pairValue(k) ?: break
                values += v.first
                lastEnd = v.second
                k = v.second + 1
                if (k < tokens.size && !tokens[v.second].open) break
            }
            if (lastEnd < 0) return null
            val digits = values.joinToString("") { it.toString() }
            if (digits.length != 10) return null
            if (marker) {
                if (values.size < 3) return null
            } else {
                if (values.first() != 0L || values.size !in 4..8) return null
            }
            val formatted = if (french) digits.chunked(2).joinToString(" ")
                else "${digits.substring(0, 3)}-${digits.substring(3, 6)}-${digits.substring(6)}"
            return Span(start, lastEnd, tokens[start].lead + formatted + tokens[lastEnd].trail)
        }
    }
}
