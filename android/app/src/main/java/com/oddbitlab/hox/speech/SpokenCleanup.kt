package com.oddbitlab.hox.speech

import java.util.Locale

/** Word-rule repairs. ES/DE/NO mirror SpokenCleanupRules; English uses explicit markers and
 * safe replacement anchors in lieu of iOS's learned English tagger. French pairs explicit markers
 * with same-kind words and repeated context. */
internal object SpokenCleanup {
    /** Whether cleanup has rules for [code]: English, French, Spanish, German and Norwegian (Bokmål or
     * Nynorsk, written "no" by Whisper). Another language keeps its words as heard, so a switch
     * reading On there would promise a cleanup nothing runs. */
    fun supports(code: String): Boolean =
        code.substringBefore('-').substringBefore('_').lowercase(Locale.ROOT) in supportedLanguages

    private val supportedLanguages = setOf("en", "es", "de", "no", "nb", "nn", "fr")

    val sounds = mapOf("en" to "um+|uh+|er+|ah+", "es" to "e+h+m*|e+m+|m{2,}|hm+",
        "de" to "ä+h+m*|ö+h+m*|hm+", "no" to "e+h+m*|ø+h+m*|ö+h+m*|hm+",
        "fr" to "e+u+h+|h+e+u+h*|hu+m+|hm+")
    private val soundPatterns = sounds.mapValues { (lang, sound) ->
        Regex("(?i)(?:" + sound + if (lang == "en") "|hmm+|erm|uhm|mm)" else ")")
    }
    // Real words that fully match a hesitation sound: "err" is a verb, not an "er" stutter.
    private val englishSoundWords = setOf("err")
    /** Spanish numbers as they come right before a unit. */
    const val SPANISH_NUMBER = "cero|un|uno|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce|trece|catorce|quince|" +
        "dieciséis|diecisiete|dieciocho|diecinueve|veinte|veinti\\p{L}{2,6}|treinta|cuarenta|cincuenta|sesenta|setenta|ochenta|" +
        "noventa|cien|doscientos|trescientos|cuatrocientos|quinientos|seiscientos|setecientos|ochocientos|novecientos|mil"
    private val spanishNumber = Regex(SPANISH_NUMBER)
    private const val open = "¿¡\"“«(„"
    private const val close = ",.;:!?…\"”»)"
    private fun phrases(s: String) = s.split('|').filter(String::isNotEmpty).map { it.split(' ') }.sortedByDescending { it.size }
    private class Rules(f: String, m: String, p: String, k: List<String>, nc: String) {
        val fillers = phrases(f); val markers = phrases(m); val plain = phrases(p)
        val kinds = k.map { it.split(' ').toSet() }; val noComma = nc.split(' ').toSet()
        fun kind(word: String) = if (word.any(Char::isDigit)) kinds.size else kinds.indexOfFirst { word in it }
    }
    private val englishUnitNumberWords = "one two three four five six seven eight nine".split(' ')
    private val englishTenNumberWords = "twenty thirty forty fifty sixty seventy eighty ninety".split(' ')
    private val englishNumberWords: String = run {
        val units = englishUnitNumberWords + "ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(' ')
        val words = (units + englishTenNumberWords).toMutableList()
        for (ten in englishTenNumberWords) for (unit in englishUnitNumberWords) words += "$ten-$unit"
        words.joinToString(" ")
    }
    private val rules = mapOf(
        "en" to Rules("you know|like", "no wait|wait no|oh no|i mean|i meant|or rather|or actually|actually no|scratch that|make that|correction|no sorry|oh sorry|no actually|actually|rather|wait|sorry|no",
            "i mean|i meant|or rather|scratch that|make that|no wait|wait no|no actually",
            listOf(englishNumberWords, "monday tuesday wednesday thursday friday saturday sunday",
                "january february march april may june july august september october november december",
                "today tomorrow yesterday tonight", "black white red yellow green blue purple orange gray grey brown",
                "first second third fourth fifth sixth seventh eighth ninth tenth"),
            "a an the to of for with at in on from by about into onto my your his her our their its i we you he she they can could would will should shall may might must do does did is are was were be been am have has had and or but if that because than just gonna wanna want need think thinking guess get got let's i'm we're you're they're it's there's i'll we'll you'll i'd we'd i've we've he's she's he'll she'll he'd she'd they'll they'd they've really very so like isn't don't can't won't didn't this these those some any every what where when how which who also go going then s"),
        "es" to Rules("este|o sea", "digo|perdón|perdon|no|no espera|no mejor|mejor dicho", "mejor dicho|no mejor",
            listOf("dos tres cuatro cinco seis siete ocho nueve diez once doce", "lunes martes miércoles jueves viernes sábado domingo",
                "enero febrero marzo abril mayo junio julio agosto septiembre setiembre octubre noviembre diciembre", "hoy mañana ayer anoche"),
            "y o pero que a de en con para por el la los las un una mi tu su porque si"),
        "de" to Rules("", "nein|nein warte|ich meine|besser gesagt|sorry|entschuldigung", "besser gesagt",
            listOf("zwei drei vier fünf sechs sieben acht neun zehn elf zwölf", "montag dienstag mittwoch donnerstag freitag samstag sonntag",
                "januar jänner februar märz april mai juni juli august september oktober november dezember", "heute morgen gestern übermorgen"),
            "und oder aber dass der die das ein eine mit zu in an auf für von ich du er sie wir"),
        "no" to Rules("", "nei|nei vent|jeg mener|rettere sagt|unnskyld|sorry", "rettere sagt",
            listOf("to tre fire fem seks sju syv åtte ni ti elleve tolv", "mandag tirsdag onsdag torsdag fredag lørdag søndag",
                "januar februar mars april mai juni juli august september oktober november desember"),
            "og eller men at jeg du han hun vi en et den det på i til med for som"),
        "fr" to Rules("", "non plutôt|non non|ah non|oh non|euh non|enfin non|non pardon|pardon|non attends|attends non|non en fait|en fait non|ou plutôt|je veux dire|je voulais dire|non",
            "non plutôt|non non|ah non|euh non|enfin non|non pardon|non attends|attends non|non en fait|en fait non|je veux dire|je voulais dire",
            listOf("deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize dix-sept dix-huit dix-neuf vingt vingt-et-un vingt-deux vingt-trois vingt-quatre vingt-cinq vingt-six vingt-sept vingt-huit vingt-neuf trente quarante cinquante soixante soixante-dix quatre-vingt quatre-vingts cent mille",
                "lundi mardi mercredi jeudi vendredi samedi dimanche",
                "janvier février mars avril mai juin juillet août septembre octobre novembre décembre",
                "aujourd'hui demain hier après-demain avant-hier", "matin midi minuit après-midi soir",
                "noir noire noirs noires blanc blanche blancs blanches rouge rouges bleu bleue bleus bleues vert verte verts vertes jaune jaunes orange violette violet violets violettes rose roses marron gris grise grises brun brune bruns brunes beige beiges"),
            "et ou mais ni car donc à de pour avec dans sur")
    )
    private val protect = ("not no never none nothing nobody nowhere neither nor cannot cant dont doesnt didnt " +
        "wont wouldnt shouldnt couldnt isnt arent wasnt werent hasnt havent hadnt mustnt neednt aint " +
        "nicht kein keine nunca ikke aldri").split(' ').toSet()
    private fun negation(word: String) = bare(word).replace('’', '\'').let { it in protect || it.endsWith("n't") }
    private fun capitalized(word: String) =
        if (word.firstOrNull()?.isLowerCase() == true && word.drop(1).none(Char::isUpperCase)) word.replaceFirstChar { it.uppercase(Locale.ROOT) } else word

    private fun bare(s: String) = s.trimStart { it in open }.trimEnd { it in close }.lowercase(Locale.ROOT)
    private fun end(s: String) = s.trimEnd { it in "\"”»)" }.lastOrNull() in listOf('.', '!', '?', '…')
    private fun pause(s: String) = s.lastOrNull() in listOf(',', ';', ':')
    /** Whether a verb taking the particle at [i] is within the four words before it, with no mark between. */
    private fun followsItsVerb(words: List<String>, i: Int): Boolean {
        val verbs = particleVerbs[bare(words[i])] ?: return false
        for (j in i - 1 downTo maxOf(0, i - 4)) {
            if (words[j].lastOrNull()?.let { it in close } == true) return false
            if (bare(words[j]) in verbs) return true
        }
        return false
    }
    // An answer may repeat its own cue ("Oh, no, no"), so cues also lead the one after them.
    private val answerLeads = setOf("oh", "ah", "euh", "actually", "no", "non")
    private val englishAnswers = setOf(listOf("no"), listOf("oh", "no"), listOf("actually", "no"), listOf("no", "actually"))
    private val frenchAnswers = setOf(listOf("non"), listOf("non", "non"), listOf("ah", "non"), listOf("oh", "non"))
    private fun answerOnly(words: List<String>, start: Int, markerStart: Int, key: (String) -> String): Boolean {
        var from = start
        for (at in start until markerStart) if (words[at].firstOrNull()?.let { it in open } == true) from = at
        return (from until markerStart).all { key(words[it]).let { k -> k.isEmpty() || k in answerLeads } }
    }
    private fun initialism(word: String): Boolean {
        val parts = word.trimStart { it in open }.trimEnd { it in close }.split('.')
        return parts.size >= 2 && parts.all { it.length == 1 && it[0].isUpperCase() }
    }
    // "no U.S. team": "no" is a determiner, not a correction cue.
    private fun determinerNo(words: List<String>, i: Int): Boolean {
        val next = words.getOrNull(i+1) ?: return false
        val after = words.getOrNull(i+2) ?: return false
        return initialism(next) && after.trimStart { it in open }.firstOrNull()?.isLowerCase() == true
    }
    private val englishTitles = "mr mrs ms dr prof".split(' ').toSet()
    private val frenchTitles = "m mme mlle me dr prof".split(' ').toSet()
    private fun titleWord(word: String, titles: Set<String>): Boolean {
        val key = bare(word)
        return key in titles && (word.trimStart { it in open }.firstOrNull()?.isUpperCase() == true || word.endsWith('.'))
    }
    // A correction that joins the replaced part to a word already standing before it never commits.
    private fun repeatsAtSeam(before: String?, rebuilt: List<String>, post: List<String>, tail: List<String>): Boolean {
        if (before != null && rebuilt.isNotEmpty() && bare(before) == bare(rebuilt.first())) return true
        return post.isNotEmpty() && tail.isNotEmpty() && bare(post.first()) == bare(tail.first())
    }
    private fun matches(words: List<String>, i: Int, p: List<String>) = i+p.size <= words.size &&
        p.indices.all { n -> bare(words[i+n]) == p[n] && (n == p.lastIndex || words[i+n].lastOrNull()?.let { it in close } != true || words[i+n].endsWith(',')) }

    // English markers that are corrections outright, so a repeated word or a name anchors them
    // with only a pause before ("ask Jordan, actually ask Sam"). "sorry" and "no" also start prose.
    private val explicit = phrases("oh no|i mean|i meant|or rather|or actually|actually no|scratch that|make that|correction|no sorry|oh sorry|no actually|actually|rather|wait|no wait|wait no")
    private val englishNoActually = listOf("no", "actually")
    private val englishNo = listOf("no")
    private fun englishTensStart(word: String): Boolean {
        val key = bare(word)
        return key in englishTenNumberWords || englishTenNumberWords.any { key.startsWith("$it-") }
    }
    // Words a speaker repeats by stumbling ("I I think", "We, we need"); "that that" and "had had" are English.
    // "her her" is not among them: "I gave her her keys" says both.
    private val repeatable = ("i we you he she they it my your our their his the a an to of in on at by for with from and but let's i'm it's we're you're " +
        "they're there's i'll we'll you'll i'd we'd i've we've he's she's he'll she'll he'd she'd they'll they'd they've").split(' ').toSet()
    // Verbs that take the particle, so the second one opens what follows: "turn the light on on Monday".
    private val particleVerbs = mapOf(
        "in" to "log logs logged logging sign signs signed signing check checks checked checking come comes came coming " +
            "fill fills filled filling drop drops dropped dropping plug plugs plugged plugging move moves moved moving " +
            "hand hands handed handing turn turns turned turning stay stays stayed staying get gets got getting " +
            "tune tunes tuned zoom zooms zoomed call calls called calling bring brings brought bringing let lets " +
            "send sends sent sending put puts putting pop pops popped break breaks broke join joins joined " +
            "sleep sleeps slept go goes went going",
        "on" to "turn turns turned turning switch switches switched switching log logs logged logging sign signs signed " +
            "put puts putting hold holds held carry carries carried come comes came coming keep keeps kept keeping " +
            "move moves moved moving try tries tried trying hang hangs hung count counts counted depend depends " +
            "leave leaves left leaving work works worked working get gets got getting go goes went going",
        "for" to "look looks looked looking wait waits waited waiting ask asks asked asking pay pays paid paying " +
            "care cares cared apply applies applied applying stand stands stood vote votes voted go goes went going " +
            "call calls called calling search searches searched searching hope hopes hoped hoping " +
            "prepare prepares prepared preparing thank thanks thanked",
        "to" to "talk talks talked talking speak speaks spoke speaking listen listens listened listening refer refers " +
            "referred log logs logged sign signs signed come comes came coming",
        "with" to "deal deals dealt dealing come comes came coming agree agrees agreed put puts putting work works " +
            "worked working help helps helped helping stay stays stayed staying live lives lived living",
        "at" to "look looks looked looking stare stares stared staring laugh laughs laughed laughing work works worked " +
            "working arrive arrives arrived point points pointed pointing smile smiles smiled shout shouts shouted",
    ).mapValues { it.value.split(' ').toSet() }
    // Words that leave a repeated phrase unfinished even across a comma: "at the, at the corner",
    // "I was, I was going". "I know, I know" and "come on, come on" are said on purpose.
    private val unfinishedPhraseEnds = ("the a an my your our their his her this to of by for with from at and but or if when because " +
        "is are was were am be has have had will would could should think want need i'm we're you're they're it's i you we they he she").split(' ').toSet()
    // A code or a phone number says the same numbers twice on purpose ("12 34 12 34", "one two one two").
    private val numberWords = englishNumberWords.split(' ').toSet() + setOf("zero", "hundred", "thousand", "million", "billion")
    private fun saysNumber(word: String) = bare(word).let { w -> w.any(Char::isDigit) || w.split('-').any { it in numberWords } }
    /** Whether word [i] only looks like a hesitation: "err", the ER, or millimetres right after a number ("5 mm"; "5, mm" and
     * "mm, 5" are hesitations). */
    private fun notASound(words: List<String>, i: Int, lang: String): Boolean {
        val word = bare(words[i])
        if (lang == "en" && (word in englishSoundWords || words[i].trim { it in open || it in close } == "ER")) return true
        if (word != "mm" || i == 0) return false
        val before = words[i-1].trimStart { it in open }.lowercase(Locale.ROOT)
        if (before.lastOrNull()?.isDigit() == true && before.none { it.isLetter() && it != 'x' }) return true
        return when (lang) {
            "en" -> before in numberWords
            "es" -> spanishNumber.matches(before)
            else -> false
        }
    }
    private val frenchSubject = Regex("(?iu)(?:" + SpokenText.FRENCH_SUBJECT + ").*")
    /** "Euh ben je sais pas": whether a lowercase "ben" or "bah" after the hesitation at [i] belongs to it, which
     * it does where the hesitation opens the clause or a new subject follows; "voir euh ben demain" is a name. */
    private fun benAfterSound(words: List<String>, i: Int): Boolean {
        if (words.getOrNull(i+1)?.trimEnd(',') !in setOf("ben", "bah") || end(words[i])) return false
        val following = words.getOrNull(i+2) ?: return false
        if (frenchSoundIsWord(words, i+1)) return false
        return i == 0 || pause(words[i-1]) || end(words[i-1]) || frenchSubject.matches(following)
    }
    /** "The hum of the fridge", "ben nevis": a French hesitation that is a word here. */
    private fun frenchSoundIsWord(words: List<String>, i: Int) = NearbyLanguage.isWord(words[i],
        words.subList(maxOf(0, i-3), i).joinToString(" "), words.subList(i+1, minOf(words.size, i+4)).joinToString(" "))
    /** Whether word [i] stands inside a quote pair (« … », “ … ” or " … "), where a hesitation sound
     * is the word being talked about (« euh »), not a filler. */
    private fun insideQuotes(words: List<String>, i: Int): Boolean {
        var guillemets = 0
        var curly = 0
        var straight = false
        for (at in 0 until i) {
            for (c in words[at]) when (c) {
                '«' -> guillemets++
                '»' -> guillemets = maxOf(0, guillemets - 1)
                '“' -> curly++
                '”' -> curly = maxOf(0, curly - 1)
                '"' -> straight = !straight
            }
        }
        return guillemets > 0 || curly > 0 || straight
    }
    private val fragment = Regex("[A-Za-z]{1,3}-")
    private val spaces = Regex("\\s+")
    private val tokenPattern = Regex("\\S+")

    // French speech sometimes drops accents, so French rule lookup folds them; the written
    // words themselves stay exactly as heard.
    private fun frenchNormalize(s: String): String {
        val out = StringBuilder()
        for (c in s.replace('’', '\'').lowercase(Locale.ROOT)) {
            when (c) {
                'à', 'â', 'ä' -> out.append('a')
                'é', 'è', 'ê', 'ë' -> out.append('e')
                'î', 'ï' -> out.append('i')
                'ô', 'ö' -> out.append('o')
                'ù', 'û', 'ü' -> out.append('u')
                'ç' -> out.append('c')
                'œ' -> out.append("oe")
                'æ' -> out.append("ae")
                else -> out.append(c)
            }
        }
        return out.toString()
    }
    private fun frenchBare(s: String) = frenchNormalize(bare(s))
    private val frenchKinds = rules.getValue("fr").kinds.map { kind -> kind.map(::frenchNormalize).toSet() }
    private fun frenchKind(word: String): Int {
        val key = frenchBare(word)
        if (key.any(Char::isDigit)) return frenchKinds.size
        return frenchKinds.indexOfFirst { key in it }
    }
    private val frenchMarkers = rules.getValue("fr").markers.map { marker -> marker.map(::frenchNormalize) }
    private val frenchNon = listOf("non")
    private val frenchNonNon = listOf("non", "non")
    private val frenchOuPlutot = listOf("ou", "plutot")
    private fun frenchExactBare(s: String) = bare(s).replace('’', '\'')
    private fun frenchMatches(words: List<String>, i: Int, p: List<String>) = i+p.size <= words.size &&
        p.indices.all { n -> frenchBare(words[i+n]) == p[n] }
    private fun frenchQuestionAhead(words: List<String>, from: Int): Boolean {
        var at = from
        while (at < words.size) {
            if ('?' in words[at]) return true
            if (frenchEnd(words, at)) return false
            at++
        }
        return false
    }
    private val frenchIndirectQuestionWords = ("si savoir sais sait savons savez savent demande demandes demandent demander préfère préfères préfèrent préférer " +
        "choisis choisit choisissons choisissez choisissent choisir hésite hésites hésitent hésiter").split(' ').map(::frenchNormalize).toSet()
    private fun frenchSentenceStart(words: List<String>, before: Int): Int {
        var at = before-1
        while (at > 0 && !frenchEnd(words, at-1)) at--
        return at
    }
    // "non" after only an opening Oh is the answer, not a correction of it.
    private fun frenchAnswer(words: List<String>, markerStart: Int, marker: List<String>): Boolean =
        marker in frenchAnswers &&
            answerOnly(words, frenchSentenceStart(words, markerStart), markerStart, ::frenchBare)
    private fun frenchIndirectQuestion(words: List<String>, markerStart: Int): Boolean {
        val start = frenchSentenceStart(words, markerStart)
        return (start until markerStart).any { frenchBare(words[it]) in frenchIndirectQuestionWords }
    }
    private fun frenchOuiContrast(words: List<String>, markerStart: Int): Boolean {
        val start = frenchSentenceStart(words, markerStart)
        return (start until markerStart).any { frenchBare(words[it]) == "oui" }
    }
    private fun frenchMarker(words: List<String>, i: Int): List<String>? {
        if (i <= 0 || end(words[i-1]) || words[i].firstOrNull()?.let { it in open } == true) return null
        return frenchMarkers.firstOrNull { p ->
            if (!frenchMatches(words, i, p) || i+p.size >= words.size || end(words[i+p.size-1])) false
            else when (p) {
                frenchNon -> words[i-1].endsWith(',') && words[i].endsWith(',') && !frenchOuiContrast(words, i) &&
                    !frenchAnswer(words, i, p)
                frenchNonNon -> pause(words[i-1]) && !frenchOuiContrast(words, i) && !frenchAnswer(words, i, p)
                frenchOuPlutot -> pause(words[i-1]) && !frenchQuestionAhead(words, i) && !frenchIndirectQuestion(words, i)
                else -> !frenchOuiContrast(words, i) && !frenchAnswer(words, i, p)
            }
        }
    }

    private val frenchProtect = "pas ne jamais rien sans ni aucun aucune plus".split(' ').toSet()
    private fun frenchNegation(word: String) = frenchBare(word).let { it in frenchProtect || it.startsWith("n'") }
    private val frenchRepeatedVerbs = ("suis es est sommes etes sont etais etait etaient serai sera serons serez seront serais serait seraient sois soit soyez soient " +
        "ai as avons avez ont avais avait avaient aurai aura aurons aurez auront aurais aurait auraient " +
        "vais vas va allons allez vont allais allait ira iras irons irez iront " +
        "fais fait faisons faites font faisais faisait ferai fera ferons ferez feront ferait " +
        "dis dit disons dites disent disais disait dirai dira diront dirait " +
        "vois voit voyons voyez voient voyais verrai verra verront verrait " +
        "viens vient venons venez viennent venais viendra viendront venir " +
        "peux peut pouvons pouvez peuvent pouvais pouvait pourrai pourra pourront pourrait pouvoir " +
        "veux veut voulons voulez veulent voulais voulait voudrai voudra voudront voudrait vouloir " +
        "dois doit devons devez doivent devais devait devrai devra devront devrait devoir " +
        "prends prend prenons prenez prennent prenais prendra prendront prendre " +
        "met mets mettons mettez mettent mettais mettra mettront mettre donne donnes donnent donnera donnerait donner " +
        "envoie envoies envoient enverra enverront envoyer reste restes restent restera resterait rester " +
        "commence commences commencent commencera finis finit finissons finissez finissent finira " +
        "arrive arrives arrivent arrivera conviens convient convenons convenez conviennent conviendra conviendrait " +
        "arrange arranges arrangent arrangera semble sembles semblent semblera parais parait paraissent paraitra " +
        "marche marches marchent marchera fonctionne fonctionnes fonctionnent fonctionnera " +
        "deviens devient devenons devenez deviennent deviendra vaut valent vaudra faut faudra " +
        "pense penses pensent crois croit croient croira sais sait savons savez savent saura sauront " +
        "passe passes passent passera pars part partons partez partent partira " +
        "sors sort sortons sortez sortent sortira plais plait plaisent plaira").split(' ').toSet()
    private val frenchNameStop = ("le la les des un une je tu il elle on nous vous ce cette ces est et ou mais dans sur sous avec pour sans chez entre vers apres avant")
        .split(' ').toSet()
    private val frenchElidedVerbs = ("c'est n'est c'était j'ai j'avais qu'il qu'elle qu'ils qu'elles s'est n'en").split(' ').map(::frenchNormalize)
        .toSet()
    private fun frenchName(word: String): Boolean {
        val core = word.trimStart { it in open }.trimEnd { it in close }
        val apostrophe = core.indexOfFirst { it == '\'' || it == '’' }
        val elided = apostrophe == 1 && core.getOrNull(apostrophe+1)?.isLowerCase() == true
        return core.length > 1 && core.first().isUpperCase() && core.drop(1).none(Char::isUpperCase) && !elided &&
            frenchKind(word) < 0 && frenchBare(word) !in frenchNameStop &&
            frenchBare(word) !in frenchElidedVerbs
    }
    private fun frenchTitleWord(word: String) = titleWord(word, frenchTitles)
    private fun frenchTitleUnit(words: List<String>, i: Int) =
        i+1 < words.size && frenchTitleWord(words[i]) && frenchName(words[i+1])
    private fun frenchEnd(words: List<String>, i: Int) = end(words[i]) && !frenchTitleUnit(words, i)
    private val frenchSubjects = "je tu il elle on nous vous ils elles".split(' ').toSet()
    private val frenchStumbles = "je le la de à et un une les des pour".split(' ').toSet()
    private val frenchNeverRepeated = "la un une".split(' ').toSet()
    private val frenchRepeatedArticles = "le la les un une des".split(' ').toSet()
    private fun frenchCommaRepeatProtected(key: String) =
        key in frenchRepeatedArticles || key.any(Char::isDigit) || frenchKind(key) == 0
    private fun collapseFrenchStumbles(words: MutableList<String>) {
        var i = 0
        while (i+1 < words.size) {
            val first = bare(words[i])
            val interrupted = words[i].lastOrNull()?.let { it in close } == true && !words[i].endsWith(',')
            val commaProtected = words[i].endsWith(',') && frenchCommaRepeatProtected(first)
            val capitalSecond = words[i+1].firstOrNull()?.isUpperCase() == true
            if (first in frenchStumbles && first !in frenchNeverRepeated && first == bare(words[i+1]) &&
                !interrupted && !commaProtected && !capitalSecond &&
                words[i].firstOrNull()?.let { it in open } != true && words[i+1].firstOrNull()?.let { it in open } != true) {
                words[i] = words[i].trimEnd(',', ';', ':') + words[i+1].takeLastWhile { it in close }
                words.removeAt(i+1)
            } else i++
        }
    }

    private fun frenchSentenceEnd(words: List<String>, from: Int): Int {
        var at = from
        while (at < words.lastIndex && !frenchEnd(words, at)) at++
        return at
    }
    private fun frenchTerminal(word: String): String {
        var at = word.length
        while (at > 0 && word[at-1] in ".!?…\"”»)") at--
        return word.substring(at)
    }
    private fun frenchTaken(source: String, target: String): String {
        val marks = source.takeWhile { it in open }
        var taken = target
        if (marks.isNotEmpty() && taken.firstOrNull()?.let { it in open } != true) taken = marks + taken
        val letter = taken.indexOfFirst(Char::isLetter)
        val from = source.drop(marks.length).firstOrNull()
        if (letter >= 0 && from != null && from.isLetter() && !taken.drop(letter+1).any(Char::isUpperCase)) {
            val c = taken[letter]
            taken = taken.replaceRange(letter, letter+1, if (from.isUpperCase()) c.uppercase(Locale.ROOT) else c.lowercase(Locale.ROOT))
        }
        return taken
    }
    private val frenchDoubtWords = listOf("je", "ne", "sais", "plus")
    private fun frenchDoubt(words: List<String>, repair: Int, end: Int): Boolean {
        for (at in repair..end) {
            if (at+frenchDoubtWords.size-1 <= end && frenchDoubtWords.indices.all { frenchBare(words[at+it]) == frenchDoubtWords[it] }) return true
        }
        return false
    }
    private fun frenchAdditive(words: List<String>, repair: Int, end: Int): Boolean {
        for (at in repair..end) {
            val word = frenchBare(words[at])
            if (word == "aussi" || word == "egalement") return true
            if (word == "non" && at+1 <= end && frenchBare(words[at+1]) == "plus") return true
        }
        return false
    }
    // In "demander pardon" the word is part of the apology, not a correction marker.
    private val frenchPardon = listOf("pardon")
    private val frenchApologyVerbs = "accorde accorder obtient obtenir crie crier dit dire".split(' ').toSet()
    private fun frenchApology(words: List<String>, markerStart: Int, marker: List<String>): Boolean =
        marker == frenchPardon && markerStart > 0 && frenchBare(words[markerStart-1]).let {
            it.startsWith("demand") || it.startsWith("implor") || it in frenchApologyVerbs
        }

    private enum class FrenchPhraseType { PREPOSITION, DATE, NOUN, NUMBER, KIND, NAME }
    private class FrenchPhrase(val start: Int, val end: Int, val type: FrenchPhraseType, val key: String,
        val numberType: Int = -1, val kind: Int = -1, val unitEnd: Int = end, val hasMonth: Boolean = false,
        val clockTime: Boolean = false)
    private val frenchClockWords = setOf("midi", "minuit")
    private fun frenchClockWord(word: String) = frenchBare(word) in frenchClockWords
    private val frenchClockSuffixes = setOf("heure", "heures")

    private val frenchExactPrepositions = "à au aux dans sur devant chez avec de du des en pour sans sous vers".split(' ').toSet()
    private val frenchRepeatedPrepositions = frenchExactPrepositions +
        "avant après apres fin début debut mi pendant depuis derrière derriere entre parmi contre par".split(' ')
    private val frenchNotElidedPreposition = "d'accord d'abord d'ailleurs d'après".split(' ').toSet()
    private fun frenchExactPreposition(word: String): String? {
        val key = frenchExactBare(word)
        if (key in frenchNotElidedPreposition) return null
        if (key.startsWith("d'")) return "d'"
        return if (key in frenchRepeatedPrepositions) key else null
    }

    private val frenchNumberAtoms = ("zéro zero deux trois quatre cinq six sept huit neuf dix onze douze treize quatorze quinze seize " +
        "vingt trente quarante cinquante soixante soixante-dix quatre-vingt quatre-vingts cent cents mille").split(' ').map(::frenchNormalize).toSet()
    private fun frenchNumberAtom(word: String): Boolean {
        val key = frenchBare(word)
        if (key in frenchNumberAtoms) return true
        if ('-' !in key) return false
        return key.split('-').all { it in frenchNumberAtoms || it == "et" }
    }
    private fun frenchDigitType(word: String): Int? {
        val key = frenchBare(word)
        if (key.none(Char::isDigit)) return null
        return if (Regex("\\d{1,2}h\\d*").matches(key)) 1 else 0
    }
    private val frenchUnitAfter = "vingt trente quarante cinquante soixante cent cents".split(' ').map(::frenchNormalize).toSet()
    private fun frenchTakesUnit(word: String): Boolean {
        val key = frenchBare(word)
        return key in frenchUnitAfter || key.substringAfterLast('-') in frenchUnitAfter
    }
    private fun frenchNumberSpan(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        if (at > limit) return null
        frenchDigitType(words[at])?.let { return FrenchPhrase(at, at, FrenchPhraseType.NUMBER, "number", it, clockTime = it == 1) }
        if (!frenchNumberAtom(words[at])) return null
        var end = at
        while (end < limit) {
            val next = end+1
            val key = frenchBare(words[next])
            val unit = key == "un" || key == "une"
            when {
                frenchNumberAtom(words[next]) -> end = next
                key == "et" && next+1 <= limit &&
                    (frenchNumberAtom(words[next+1]) || frenchBare(words[next+1]).let { it == "un" || it == "une" }) -> end = next+1
                unit && frenchTakesUnit(words[end]) -> end = next
                else -> break
            }
        }
        return FrenchPhrase(at, end, FrenchPhraseType.NUMBER, "number", 0)
    }
    private fun frenchNumericPhrase(words: List<String>, at: Int, limit: Int): Boolean =
        frenchNumberSpan(words, at, limit)?.let { it.end == limit } == true

    private val frenchDeterminers = ("le la les un une des ce cette ces mon ton son mes tes ses notre votre leur leurs l'").split(' ').toSet()
    private val frenchTitleNouns = ("docteur docteure professeur professeure maitre maitresse monsieur madame mademoiselle " +
        "directeur directrice").split(' ').map(::frenchNormalize).toSet()
    private fun frenchTitleNoun(word: String) = frenchBare(word) in frenchTitleNouns
    private val frenchAdjectives = ("grand grande grands grandes petit petite petits petites nouveau nouvelle nouveaux nouvelles nouvel ancien ancienne anciens anciennes " +
        "vieux vieille vieilles jeune jeunes premier premiere premiers premieres dernier derniere derniers dernieres prochain prochaine prochains prochaines " +
        "clair claire clairs claires fonce foncee fonces foncees pale pales vif vive vifs vives marine ciel sombre sombres cher chere chers cheres").split(' ').map(::frenchNormalize).toSet()
    private val frenchStructuralWords = ("et ou mais ni car donc puis alors comme quand que qui quoi dont je tu il elle on nous vous ils elles me te se le la les lui leur y en " +
        "à au aux dans sur devant chez avec de du des en pour sans sous vers avant après pendant depuis").split(' ').map(::frenchNormalize).toSet()
    private fun frenchContentWord(words: List<String>, at: Int): Boolean {
        val word = words[at]
        val key = frenchBare(word)
        return key.isNotEmpty() && key !in frenchStructuralWords && key !in frenchElidedVerbs && key !in frenchRepeatedVerbs
    }
    private fun frenchAdjective(words: List<String>, at: Int): Boolean {
        val key = frenchBare(words[at])
        return key in frenchAdjectives || frenchKind(words[at]) == 5
    }
    private fun frenchCapitalizedContent(words: List<String>, at: Int): Boolean {
        val core = words[at].trimStart { it in open }.trimEnd { it in close }
        return core.length > 1 && core.first().isUpperCase() && frenchContentWord(words, at)
    }
    private fun frenchObjectEnd(words: List<String>, at: Int, limit: Int): Int? {
        if (at > limit) return null
        val first = frenchBare(words[at])
        frenchNumberSpan(words, at, limit)?.let { return it.end }
        if (first in frenchDeterminers) {
            val noun = at+1
            if (noun > limit || !frenchContentWord(words, noun)) return null
            var end = noun
            if (end < limit && !words[end].endsWith(',') && !frenchEnd(words, end)) {
                if (frenchAdjective(words, end) && frenchContentWord(words, end+1) ||
                    frenchAdjective(words, end+1) ||
                    frenchCapitalizedContent(words, end) && frenchCapitalizedContent(words, end+1) ||
                    (frenchTitleNoun(words[end]) || frenchTitleWord(words[end])) && frenchName(words[end+1])) end++
            }
            return end
        }
        if (!frenchContentWord(words, at)) return null
        var end = at
        if (end < limit && !words[end].endsWith(',') && !frenchEnd(words, end)) {
            if (frenchAdjective(words, end) && frenchContentWord(words, end+1) ||
                frenchAdjective(words, end+1) ||
                frenchCapitalizedContent(words, end) && frenchCapitalizedContent(words, end+1) ||
                (frenchTitleNoun(words[end]) || frenchTitleWord(words[end])) && frenchName(words[end+1])) end++
        }
        return end
    }
    private val frenchPlaceHeads = ("face cote bout coin haut bas milieu interieur exterieur dessus dessous droite gauche " +
        "proximite dehors").split(' ').map(::frenchNormalize).toSet()
    private fun frenchPlaceConnector(word: String): Boolean {
        val key = frenchExactBare(word)
        return key == "de" || key == "du" || key == "des" || key.startsWith("d'")
    }
    private fun frenchPlaceEnd(words: List<String>, start: Int, limit: Int): Int {
        var end = start
        while (end < limit && !words[end].endsWith(',') && !frenchEnd(words, end) &&
            frenchBare(words[end]) in frenchPlaceHeads && frenchPlaceConnector(words[end+1])) {
            end = frenchObjectEnd(words, end+2, limit) ?: break
        }
        return end
    }
    private fun frenchParsePreposition(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        val key = frenchExactPreposition(words[at]) ?: return null
        val objectStart = at+1
        val objectEnd = frenchObjectEnd(words, objectStart, limit) ?: return null
        val numeric = frenchNumberSpan(words, objectStart, objectEnd)?.takeIf { it.end == objectEnd }?.numberType
            ?: if (objectStart == objectEnd && frenchClockWord(words[objectStart])) 1 else -1
        return FrenchPhrase(at, frenchPlaceEnd(words, objectEnd, limit), FrenchPhraseType.PREPOSITION, key, numeric)
    }
    private fun frenchParseDate(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        if (at+1 > limit || frenchBare(words[at]) != "le") return null
        val day = frenchNumberSpan(words, at+1, limit) ?: return null
        var end = day.end
        var month = false
        if (end+1 <= limit && frenchKind(words[end+1]) == 2) {
            end++
            month = true
        }
        return FrenchPhrase(at, end, FrenchPhraseType.DATE, "date", 0, unitEnd = day.end, hasMonth = month)
    }
    private fun frenchNounSemantics(words: List<String>, start: Int, end: Int): Pair<Int, Int> {
        for (at in start..end) {
            frenchNumberSpan(words, at, end)?.takeIf { it.end == end }?.let { return it.numberType to -1 }
            val kind = frenchKind(words[at])
            if (kind >= 0) return -1 to kind
        }
        return -1 to -1
    }
    private fun frenchParseNoun(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        val key = frenchBare(words[at])
        if (key !in frenchDeterminers || key.startsWith("l'") && key.length > 2) return null
        val end = frenchObjectEnd(words, at, limit) ?: return null
        val (numberType, kind) = frenchNounSemantics(words, at+1, end)
        return FrenchPhrase(at, end, FrenchPhraseType.NOUN, key, numberType, kind)
    }
    private fun frenchMultiwordNameStart(words: List<String>, at: Int, limit: Int): Boolean {
        val core = words[at].trimStart { it in open }.trimEnd { it in close }
        return at+1 <= limit && core.firstOrNull()?.isUpperCase() == true && frenchName(words[at+1])
    }
    private fun frenchParseName(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        if (!frenchTitleWord(words[at]) && at > 1 && !end(words[at-2]) && !words[at-1].endsWith(',') &&
            frenchName(words[at-1]) && frenchName(words[at])) return null
        if (!frenchTitleWord(words[at]) && at > 0 && frenchTitleWord(words[at-1]) && frenchName(words[at])) return null
        if (frenchTitleWord(words[at])) {
            if (at+1 > limit || !frenchName(words[at+1])) return null
            var end = at+1
            while (end+1 <= limit && end-at < 2 && !words[end].endsWith(',') && !frenchEnd(words,end) && frenchName(words[end+1])) end++
            return FrenchPhrase(at, end, FrenchPhraseType.NAME, "name")
        }
        val first = frenchName(words[at]) || frenchKind(words[at]) >= 0 && frenchMultiwordNameStart(words, at, limit)
        if (!first) return null
        if ((at == 0 || end(words[at-1])) && at+1 < words.size &&
            words[at+1].trimStart { it in open }.firstOrNull()?.isUpperCase() == true) return null
        var end = at
        while (end+1 <= limit && end-at < 2 && !words[end].endsWith(',') && !frenchEnd(words,end) && frenchName(words[end+1])) end++
        return FrenchPhrase(at, end, FrenchPhraseType.NAME, "name")
    }
    private fun frenchParsePhrase(words: List<String>, at: Int, limit: Int): FrenchPhrase? {
        frenchParsePreposition(words, at, limit)?.let { return it }
        frenchParseDate(words, at, limit)?.let { return it }
        frenchParseNoun(words, at, limit)?.let { return it }
        frenchNumberSpan(words, at, limit)?.let { return it }
        val kind = frenchKind(words[at])
        if (kind > 0 && kind < frenchKinds.size && !frenchMultiwordNameStart(words, at, limit)) {
            val clock = kind == 4 && frenchClockWord(words[at]) && (at == 0 || frenchBare(words[at-1]) !in frenchDeterminers)
            return FrenchPhrase(at, at, FrenchPhraseType.KIND, "kind", kind = kind, clockTime = clock)
        }
        return frenchParseName(words, at, limit)
    }

    private val frenchFixedExpressionStarts = listOf(
        listOf("a", "mon", "avis"), listOf("en", "fait"), listOf("en", "general"), listOf("en", "revanche"),
        listOf("en", "tout", "cas"), listOf("de", "toute", "facon"), listOf("d'apres"), listOf("en", "toute"),
        listOf("a", "vrai", "dire"), listOf("dans", "le", "fond"), listOf("sur", "le", "coup"),
        listOf("par", "contre"), listOf("pour", "l'instant"))
    private fun frenchFixedExpression(words: List<String>, at: Int, limit: Int): Boolean = frenchFixedExpressionStarts.any { fixed ->
        at+fixed.size-1 <= limit && fixed.indices.all { frenchBare(words[at+it]) == fixed[it] }
    }

    private val frenchContextPrepositionExact = ("à au aux dans sur devant chez avec de du des en pour sans sous vers avant après pendant depuis par près")
        .split(' ').toSet()
    private val frenchTimeDetails = ("prochain prochaine prochains prochaines dernier derniere derniers dernieres tot tard tôt très tres environ précisément precisement pile " +
        "matin midi minuit soir aujourd'hui demain hier").split(' ').map(::frenchNormalize).toSet()
    private fun frenchTimeContextStart(words: List<String>, at: Int, end: Int): Boolean {
        val key = frenchBare(words[at])
        if (key in frenchTimeDetails || frenchKind(words[at]) in 1..4) return true
        if (key in frenchTimeNouns) return true
        if (at+1 <= end && key in frenchContextDeterminers &&
            (frenchBare(words[at+1]) in frenchTimeNouns || frenchKind(words[at+1]) in 1..4)) return true
        return false
    }
    private fun frenchClauseSignal(words: List<String>, start: Int, end: Int): Boolean {
        var at = start
        while (at <= end) {
            val key = frenchBare(words[at])
            val objectPronoun = (key == "nous" || key == "vous") && at > start && frenchExactBare(words[at-1]) in frenchContextPrepositionExact
            if ((key in frenchSubjects && !objectPronoun) || key in frenchElidedVerbs || key in frenchRepeatedVerbs || key == "que") return true
            if (words[at].endsWith(',')) return false
            at++
        }
        return false
    }
    private fun frenchPlainContent(word: String): Boolean {
        val key = frenchBare(word)
        return key.isNotEmpty() && key !in frenchStructuralWords && key !in frenchElidedVerbs && key !in frenchRepeatedVerbs
    }
    private fun frenchSafeContinuation(words: List<String>, start: Int, end: Int, allowNoun: Boolean): Boolean {
        if (start > end) return true
        var at = start
        while (at <= end && frenchBare(words[at]).isEmpty()) return true
        val first = frenchExactBare(words[at])
        val normalized = frenchBare(words[at])
        if (first in frenchContextPrepositionExact || frenchTimeContextStart(words, at, end)) return !frenchClauseSignal(words, at, end)
        if (normalized in frenchTimeDetails) return !frenchClauseSignal(words, at, end)
        if (allowNoun && frenchPlainContent(words[at])) {
            var rest = at+1
            if (rest <= end && frenchAdjective(words, rest)) rest++
            if (rest > end) return true
            return frenchSafeContinuation(words, rest, end, false)
        }
        return false
    }

    private fun frenchAnchorLow(words: List<String>, markerStart: Int): Int {
        var low = frenchSentenceStart(words, markerStart)
        for (at in low until markerStart-1) if (words[at].endsWith(',')) low = at+1
        return low
    }
    private fun frenchPhraseMatches(replacement: FrenchPhrase, candidate: FrenchPhrase): Boolean {
        if (replacement.clockTime && candidate.clockTime &&
            (replacement.type == FrenchPhraseType.NUMBER || replacement.type == FrenchPhraseType.KIND) &&
            (candidate.type == FrenchPhraseType.NUMBER || candidate.type == FrenchPhraseType.KIND)) return true
        if (replacement.type != candidate.type) return false
        return when (replacement.type) {
            // Only a repeated preposition may take a differently shaped time ("à 18h, non, à 18h30").
            FrenchPhraseType.PREPOSITION -> replacement.key == candidate.key &&
                (replacement.numberType == candidate.numberType || replacement.numberType >= 0 && candidate.numberType >= 0)
            FrenchPhraseType.NOUN -> replacement.key == candidate.key && replacement.numberType == candidate.numberType && replacement.kind == candidate.kind
            FrenchPhraseType.NUMBER -> replacement.numberType == candidate.numberType
            FrenchPhraseType.KIND -> replacement.kind == candidate.kind
            FrenchPhraseType.DATE, FrenchPhraseType.NAME -> true
        }
    }
    private fun frenchNumberBeginning(words: List<String>, at: Int, low: Int): Boolean {
        if (at == low) return true
        val before = frenchBare(words[at-1])
        return !frenchNumberAtom(words[at-1]) && before != "et"
    }
    private fun frenchFindAnchor(words: List<String>, markerStart: Int, replacement: FrenchPhrase): Pair<FrenchPhrase, Int>? {
        val low = frenchAnchorLow(words, markerStart)
        val found = mutableListOf<Pair<FrenchPhrase, Int>>()
        for (at in low until markerStart) {
            if (replacement.type == FrenchPhraseType.NUMBER && !frenchNumberBeginning(words, at, low)) continue
            val candidate = frenchParsePhrase(words, at, markerStart-1) ?: continue
            if (candidate.end >= markerStart || !frenchPhraseMatches(replacement, candidate)) continue
            val end = if (candidate.type == FrenchPhraseType.DATE && candidate.hasMonth && !replacement.hasMonth) candidate.unitEnd else candidate.end
            found += candidate to end
        }
        val matches = found.distinctBy { it.first.start }
        if (replacement.type != FrenchPhraseType.NAME) return matches.singleOrNull()
        if (matches.size == 1) return matches.single()
        val length = replacement.end-replacement.start
        return matches.filter { it.first.end-it.first.start == length }.singleOrNull()
    }

    private fun frenchOverlapKeys(tokens: List<String>) = tokens.map(::frenchBare)
    private fun frenchMoveTerminal(from: MutableList<String>, to: MutableList<String>) {
        if (from.isEmpty() || to.isEmpty()) return
        val terminal = frenchTerminal(from.last()).filter { it in ".!?…" }
        if (terminal.isNotEmpty() && !end(to.last())) to[to.lastIndex] = to.last().trimEnd(',', ';', ':') + terminal
    }
    private fun frenchDropRepeatedContext(post: MutableList<String>, tail: MutableList<String>) {
        if (post.isEmpty() || tail.isEmpty()) return
        val postKeys = frenchOverlapKeys(post)
        val tailKeys = frenchOverlapKeys(tail)
        if (postKeys.size <= tailKeys.size && tailKeys.subList(0, postKeys.size) == postKeys) {
            post.clear()
            return
        }
        if (tailKeys.size <= postKeys.size && postKeys.subList(0, tailKeys.size) == tailKeys) {
            frenchMoveTerminal(tail, post)
            tail.clear()
            return
        }
        val most = minOf(post.size, tail.size)
        for (size in most downTo 1) {
            if (postKeys.subList(postKeys.size-size, postKeys.size) == tailKeys.subList(0, size)) {
                val repeated = tail.subList(0, size).toMutableList()
                repeat(size) { tail.removeAt(0) }
                if (tail.isEmpty()) frenchMoveTerminal(repeated, post)
                return
            }
        }
    }
    private fun frenchBoundaryMark(word: String): Pair<String, String> {
        if (word.endsWith(',')) return word.dropLast(1) to ","
        val terminal = frenchTerminal(word)
        return if (terminal.isEmpty()) word to "" else word.removeSuffix(terminal) to terminal
    }

    private fun applyFrenchStructuralCorrection(words: MutableList<String>, markerStart: Int, marker: List<String>): Boolean {
        val repair = markerStart + marker.size
        if (repair >= words.size) return false
        val end = frenchSentenceEnd(words, repair)
        if (end < repair || frenchFixedExpression(words, repair, end)) return false
        if (frenchDoubt(words, repair, end) || frenchAdditive(words, repair, end) || frenchApology(words, markerStart, marker)) return false
        val low = frenchAnchorLow(words, markerStart)
        if ((low until markerStart).any { frenchNegation(words[it]) }) return false
        val replacement = frenchParsePhrase(words, repair, end) ?: return false
        val meaningMarker = marker == listOf("je", "veux", "dire") || marker == listOf("je", "voulais", "dire")
        if (meaningMarker && replacement.type == FrenchPhraseType.NOUN && replacement.numberType < 0 && replacement.kind < 0) return false
        if (replacement.end > end) return false
        val quantity = replacement.type == FrenchPhraseType.NUMBER || replacement.numberType >= 0 || replacement.clockTime
        val separated = words[replacement.end].endsWith(',') || words[replacement.end].endsWith(';') || words[replacement.end].endsWith(':')
        if (replacement.end < end && !separated && !frenchSafeContinuation(words, replacement.end+1, end, quantity)) return false
        val (anchor, anchorEnd) = frenchFindAnchor(words, markerStart, replacement) ?: return false
        val postStart = anchorEnd+1
        val postEnd = markerStart-1
        if (postStart <= postEnd) {
            val firstPost = frenchBare(words[postStart])
            if (firstPost == "de" || firstPost.startsWith("d'")) return false
            if (!frenchSafeContinuation(words, postStart, postEnd, quantity)) return false
        }

        val replacementWords = words.subList(repair, replacement.end+1).map { it }.toMutableList()
        val post = if (postStart <= postEnd) words.subList(postStart, postEnd+1).map { it }.toMutableList() else mutableListOf()
        val tail = if (replacement.end+1 <= end) words.subList(replacement.end+1, end+1).map { it }.toMutableList() else mutableListOf()
        if (post.isNotEmpty()) post[post.lastIndex] = post.last().trimEnd(',', ';', ':')
        post.removeAll(String::isEmpty)
        frenchDropRepeatedContext(post, tail)
        if ((replacement.numberType == 1 || replacement.clockTime) && post.isNotEmpty() && frenchBare(post.first()) in frenchClockSuffixes)
            post.removeAt(0)
        if (!separated && post.isNotEmpty() && tail.isNotEmpty()) return false
        if (replacementWords.isEmpty()) return false
        val boundary = frenchBoundaryMark(replacementWords.last())
        replacementWords[replacementWords.lastIndex] = boundary.first
        if (replacementWords.last().isEmpty()) replacementWords.removeAt(replacementWords.lastIndex)
        if (replacementWords.isEmpty()) return false
        replacementWords[0] = frenchTaken(words[anchor.start], replacementWords[0])
        if (boundary.second.isNotEmpty()) {
            if (post.isNotEmpty()) post[post.lastIndex] = post.last() + boundary.second
            else replacementWords[replacementWords.lastIndex] = replacementWords.last() + boundary.second
        }
        val rebuilt = mutableListOf<String>()
        rebuilt += replacementWords
        rebuilt += post
        rebuilt += tail
        if (repeatsAtSeam(words.getOrNull(anchor.start-1), rebuilt, post, tail)) return false
        words.subList(anchor.start, end+1).clear()
        words.addAll(anchor.start, rebuilt)
        return true
    }

    private val frenchContextDeterminers = "le la les un une ce cette ces".split(' ').toSet()
    private val frenchTimeNouns = "semaine semaines mois année années an ans jour jours journée journées matinée matinées soirée soirées minute minutes heure heures".split(' ').map(::frenchNormalize).toSet()

    private fun applyFrenchCorrection(words: MutableList<String>, markerStart: Int, marker: List<String>): Boolean =
        applyFrenchStructuralCorrection(words, markerStart, marker)


    private enum class EnglishPhraseType { PREPOSITION, NOUN, NUMBER, KIND, NAME, CODE }
    private class EnglishPhrase(val start: Int, val end: Int, val type: EnglishPhraseType, val key: String,
        val numberType: Int = -1, val kind: Int = -1)

    private val englishRules = rules.getValue("en")
    private val englishClockWords = setOf("noon", "midnight")
    private fun englishClockWord(word: String) = bare(word) in englishClockWords
    private val englishClockSuffixes = setOf("am", "pm", "a.m", "p.m", "o'clock")
    private val englishNumberAtoms = ("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen " +
        "eighteen nineteen twenty thirty forty fifty sixty seventy eighty ninety hundred thousand million").split(' ').toSet()
    private fun englishNumberAtom(word: String): Boolean {
        val key = bare(word)
        if (key in englishNumberAtoms) return true
        if ('-' !in key) return false
        return key.split('-').all { it in englishNumberAtoms }
    }
    private fun englishDigitType(word: String): Int? {
        val key = bare(word)
        if (key.none(Char::isDigit)) return null
        return if (':' in key || key.endsWith("am") || key.endsWith("pm")) 1 else 0
    }
    private fun englishNumberSpan(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        if (at > limit) return null
        englishDigitType(words[at])?.let { return EnglishPhrase(at, at, EnglishPhraseType.NUMBER, "number", it) }
        if (!englishNumberAtom(words[at])) return null
        var end = at
        while (end < limit) {
            val next = end+1
            val key = bare(words[next])
            when {
                englishNumberAtom(words[next]) -> end = next
                key == "and" && next+1 <= limit && englishNumberAtom(words[next+1]) -> end = next+1
                else -> break
            }
        }
        return EnglishPhrase(at, end, EnglishPhraseType.NUMBER, "number", 0)
    }

    private val englishPrepositions = "to at in on for from with by into onto around".split(' ').toSet()
    private val englishRepeatedPrepositions = englishPrepositions +
        ("before after until since during without about behind under over near beside between above below inside outside " +
            "through across along against beneath beyond past toward towards upon within").split(' ')
    private val englishDeterminers = "a an the my your his her our their its this that these those".split(' ').toSet()
    private val englishSubjects = "i we you he she they it who what that there".split(' ').toSet()
    private val englishClauseWords = ("am is are was were be been being do does did have has had can could will would shall should may might must " +
        "say says said go goes went come comes came live lives lived cost costs cost make makes made take takes took give gives gave know knows knew " +
        "think thinks thought want wants wanted need needs needed work works worked stay stays stayed start starts started end ends ended").split(' ').toSet()
    private val englishAdjectives = ("red orange yellow green blue purple black white gray grey brown pink dark light pale bright small large big little tiny huge new old young " +
        "first second third fourth fifth sixth seventh eighth ninth tenth last next early late cheap expensive good bad hot cold warm cool left right total").split(' ').toSet()
    private val englishNameStop = (englishRules.noComma + englishSubjects + englishClauseWords + englishDeterminers +
        "yes no okay hi hey hello bye monday tuesday wednesday thursday friday saturday sunday today tomorrow yesterday tonight".split(' ')).toSet()
    private fun englishContentWord(words: List<String>, at: Int): Boolean {
        val key = bare(words[at])
        return key.isNotEmpty() && key !in englishSubjects && key !in englishClauseWords &&
            key !in englishPrepositions && key !in englishDeterminers && key !in setOf("and", "or", "but", "if", "because", "then", "so")
    }
    private fun englishNameWord(words: List<String>, at: Int): Boolean {
        val core = words[at].trimStart { it in open }.trimEnd { it in close }
        val key = bare(words[at])
        return core.length > 1 && core.first().isUpperCase() && key !in englishNameStop && englishRules.kind(key) < 0
    }
    private fun englishTitleWord(word: String) = titleWord(word, englishTitles)
    private fun englishTitleUnit(words: List<String>, i: Int) =
        i+1 < words.size && englishTitleWord(words[i]) && englishNameWord(words, i+1)
    private fun englishEnd(words: List<String>, i: Int) = end(words[i]) && !englishTitleUnit(words, i)
    private val englishPlaceHeads = ("front back top bottom corner middle center centre side end left right inside outside")
        .split(' ').toSet()
    private fun englishObjectEnd(words: List<String>, at: Int, limit: Int): Int? {
        if (at > limit) return null
        englishNumberSpan(words, at, limit)?.let { return it.end }
        val first = bare(words[at])
        if (first in englishDeterminers) {
            val noun = at+1
            if (noun > limit || (!englishContentWord(words, noun) && bare(words[noun]) !in englishPlaceHeads)) return null
            var end = noun
            val headOf = bare(words[end]) in englishPlaceHeads && end+1 <= limit && bare(words[end+1]) == "of"
            if (end < limit && !words[end].endsWith(',') && !englishEnd(words, end) &&
                !headOf && (bare(words[end]) in englishAdjectives || englishRules.kind(bare(words[end])) >= 0 ||
                    englishNameWord(words, end) && englishNameWord(words, end+1))) end++
            return end
        }
        if (!englishContentWord(words, at) && englishRules.kind(bare(words[at])) < 0) return null
        var end = at
        fun capitalizedPart(index: Int): Boolean {
            val core = words[index].trimStart { it in open }.trimEnd { it in close }
            return core.length > 1 && core.first().isUpperCase() && bare(words[index]) !in englishNameStop
        }
        while (end+1 <= limit && end-at < 2 && !words[end].endsWith(',') && !englishEnd(words, end) &&
            capitalizedPart(end) && capitalizedPart(end+1)) end++
        return end
    }
    private fun englishNounSemantics(words: List<String>, start: Int, end: Int): Pair<Int, Int> {
        for (at in start..end) {
            englishNumberSpan(words, at, end)?.takeIf { it.end == end }?.let { return it.numberType to -1 }
            val kind = englishRules.kind(bare(words[at]))
            if (kind >= 0) return -1 to kind
        }
        return -1 to -1
    }
    private fun englishPlaceEnd(words: List<String>, start: Int, limit: Int): Int {
        var end = start
        while (end < limit && !words[end].endsWith(',') && !englishEnd(words, end) &&
            bare(words[end]) in englishPlaceHeads && bare(words[end+1]) == "of") {
            end = englishObjectEnd(words, end+2, limit) ?: break
        }
        return end
    }
    private fun englishParsePreposition(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        val key = bare(words[at])
        val objectStart = when {
            key == "next" && at+1 <= limit && bare(words[at+1]) == "to" -> at+2
            key == "across" && at+1 <= limit && bare(words[at+1]) == "from" -> at+2
            key in englishRepeatedPrepositions -> at+1
            else -> return null
        }
        val objectEnd = englishObjectEnd(words, objectStart, limit) ?: return null
        val numeric = englishNumberSpan(words, objectStart, objectEnd)?.takeIf { it.end == objectEnd }?.numberType
            ?: if (objectStart == objectEnd && englishClockWord(words[objectStart])) 1 else -1
        return EnglishPhrase(at, englishPlaceEnd(words, objectEnd, limit), EnglishPhraseType.PREPOSITION, key, numeric)
    }
    private fun englishParseNoun(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        val key = bare(words[at])
        if (key !in englishDeterminers) return null
        val end = englishObjectEnd(words, at, limit) ?: return null
        val (numberType, kind) = englishNounSemantics(words, at+1, end)
        return EnglishPhrase(at, end, EnglishPhraseType.NOUN, key, numberType, kind)
    }
    private fun englishMultiwordNameStart(words: List<String>, at: Int, limit: Int): Boolean {
        val core = words[at].trimStart { it in open }.trimEnd { it in close }
        return at+1 <= limit && core.firstOrNull()?.isUpperCase() == true && englishNameWord(words, at+1)
    }
    private fun englishParseName(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        if (!englishTitleWord(words[at]) && at > 1 && !end(words[at-2]) && !words[at-1].endsWith(',') &&
            englishNameWord(words, at-1) && englishNameWord(words, at)) return null
        if (!englishTitleWord(words[at]) && at > 0 && englishTitleWord(words[at-1]) && englishNameWord(words, at)) return null
        if (englishTitleWord(words[at])) {
            if (at+1 > limit || !englishNameWord(words, at+1)) return null
            var end = at+1
            while (end+1 <= limit && end-at < 2 && !words[end].endsWith(',') && !englishEnd(words,end) && englishNameWord(words,end+1)) end++
            return EnglishPhrase(at, end, EnglishPhraseType.NAME, "name")
        }
        val first = englishNameWord(words, at) || englishRules.kind(bare(words[at])) >= 0 && englishMultiwordNameStart(words, at, limit)
        if (!first) return null
        if ((at == 0 || end(words[at-1])) && at+1 < words.size &&
            words[at+1].trimStart { it in open }.firstOrNull()?.isUpperCase() == true) return null
        var end = at
        while (end+1 <= limit && end-at < 2 && !words[end].endsWith(',') && !englishEnd(words,end) && englishNameWord(words, end+1)) end++
        return EnglishPhrase(at, end, EnglishPhraseType.NAME, "name")
    }
    private fun englishParseCode(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        val key = bare(words[at])
        val core = words[at].trimEnd { it in close }
        if (at+1 > limit || core.length < 2 || !core.all { it.isUpperCase() || it.isDigit() } || core.none(Char::isLetter)) return null
        if (!words[at+1].trimEnd { it in close }.any(Char::isDigit)) return null
        return EnglishPhrase(at, at+1, EnglishPhraseType.CODE, key)
    }
    private fun englishParsePhrase(words: List<String>, at: Int, limit: Int): EnglishPhrase? {
        englishParsePreposition(words, at, limit)?.let { return it }
        englishParseNoun(words, at, limit)?.let { return it }
        englishNumberSpan(words, at, limit)?.let { return it }
        if (englishClockWord(words[at]) && (at == 0 || bare(words[at-1]) !in englishDeterminers))
            return EnglishPhrase(at, at, EnglishPhraseType.NUMBER, "number", 1)
        englishParseCode(words, at, limit)?.let { return it }
        val kind = englishRules.kind(bare(words[at]))
        if (kind > 0 && kind < englishRules.kinds.size && !englishMultiwordNameStart(words, at, limit))
            return EnglishPhrase(at, at, EnglishPhraseType.KIND, "kind", kind = kind)
        return englishParseName(words, at, limit)
    }

    private val englishContextPrepositions = "at in on for from with by into onto around before after during until without about of".split(' ').toSet()
    private val englishTimeDetails = ("today tomorrow yesterday tonight noon midnight morning afternoon evening early late sharp soon afterwards afterward").split(' ').toSet()
    private fun englishClauseSignal(words: List<String>, start: Int, end: Int): Boolean {
        var at = start
        while (at <= end) {
            val key = bare(words[at])
            if (key in englishSubjects || key in englishClauseWords || key.endsWith("'s") || key.endsWith("'re") || key.endsWith("'ll")) return true
            if (words[at].endsWith(',')) return false
            at++
        }
        return false
    }
    private fun englishSafeContinuation(words: List<String>, start: Int, end: Int, allowNoun: Boolean): Boolean {
        if (start > end) return true
        val firstKey = bare(words[start])
        if (firstKey.isEmpty()) return true
        if (firstKey in englishContextPrepositions || firstKey in englishTimeDetails || englishRules.kind(firstKey) in 1..3)
            return !englishClauseSignal(words, start, end)
        if (allowNoun && englishContentWord(words, start)) {
            var rest = start+1
            if (rest <= end && bare(words[rest]) in englishAdjectives) rest++
            if (rest > end) return true
            return englishSafeContinuation(words, rest, end, false)
        }
        return false
    }

    private fun englishVerbMark(word: String): Boolean {
        val key = bare(word).replace('’', '\'')
        return key in englishClauseWords || key.endsWith("'s") || key.endsWith("'re") || key.endsWith("'ll") ||
            key.endsWith("'m") || key.endsWith("'ve") || key.endsWith("'d") || key.endsWith("'t")
    }
    private val englishPredicateAdjectives =
        "fine ready done good great okay ok sure late open closed full empty broken free busy here there back gone over right wrong left".split(' ').toSet()
    private val englishPronounStems = englishSubjects + "here where when why how this these those".split(' ').toSet()
    // A possessive before a noun ("today's plan", "my sister's house") is a fragment; before a
    // predicate ("today's fine", "John's ready") it is a sentence.
    private fun englishNounPossessive(words: List<String>, at: Int): Boolean {
        val key = bare(words[at]).replace('’', '\'')
        if (!key.endsWith("'s") || key.substringBefore("'s") in englishPronounStems) return false
        var next = at+1
        var adjective = false
        while (next < words.size && !englishEnd(words, next-1) && bare(words[next]) in englishAdjectives) {
            adjective = true
            next++
        }
        if (next >= words.size) return !adjective
        val nextKey = bare(words[next])
        return !(nextKey in englishPredicateAdjectives || nextKey in englishDeterminers ||
            nextKey in englishContextPrepositions || nextKey == "not" || englishRules.kind(nextKey) >= 0)
    }
    private fun englishSubjectMark(words: List<String>, at: Int): Boolean {
        val key = bare(words[at])
        if (key !in englishSubjects) return false
        // "that room", "what time" and "there" are noun phrases, not a sentence's subject.
        if (key == "that" || key == "what" || key == "there") {
            val next = words.getOrNull(at+1) ?: return false
            val nextKey = bare(next)
            return englishVerbMark(next) || (key == "what" && nextKey.length > 3 && nextKey.endsWith("ed"))
        }
        return true
    }
    private fun englishFragmentSignal(words: List<String>, at: Int): Boolean {
        val key = bare(words[at]).replace('’', '\'')
        val verb = englishVerbMark(words[at]) && !englishNounPossessive(words, at)
        val subject = englishSubjectMark(words, at)
        if (!verb && !subject) return false
        if (subject) return true
        // A kind name ("May") or a noun after a determiner or preposition ("the start") is no proof of a verb.
        val afterNoun = !key.contains('\'') && at > 0 &&
            (bare(words[at-1]) in englishDeterminers || bare(words[at-1]) in englishContextPrepositions)
        val kindName = englishRules.kind(key) >= 0
        return !(afterNoun || kindName)
    }
    // A cue after a sentence end with only a fragment (no verb of its own) must not lose its words:
    // either the whole correction is applied or every word and mark stays.
    private fun englishShortFragment(words: List<String>, from: Int): Boolean {
        if (from >= words.size) return true
        var end = from
        while (end < words.lastIndex && !englishEnd(words, end)) end++
        var at = from
        while (at <= end) {
            if (englishFragmentSignal(words, at)) return false
            if (words[at].endsWith(',')) return true
            at++
        }
        return true
    }

    private fun englishSentenceStart(words: List<String>, before: Int): Int {
        var at = before-1
        while (at > 0 && !englishEnd(words, at-1)) at--
        return at
    }
    private fun englishAnchorLow(words: List<String>, markerStart: Int): Int {
        var low = englishSentenceStart(words, markerStart)
        for (at in low until markerStart-1) if (words[at].endsWith(',')) low = at+1
        return low
    }
    private fun englishPhraseMatches(replacement: EnglishPhrase, candidate: EnglishPhrase): Boolean {
        if (replacement.type != candidate.type) return false
        return when (replacement.type) {
            // Only a repeated preposition may take a differently shaped time ("at 6, no, at 6:30").
            EnglishPhraseType.PREPOSITION -> replacement.key == candidate.key &&
                (replacement.numberType == candidate.numberType || replacement.numberType >= 0 && candidate.numberType >= 0)
            EnglishPhraseType.NOUN -> replacement.key == candidate.key && replacement.numberType == candidate.numberType && replacement.kind == candidate.kind
            EnglishPhraseType.NUMBER -> replacement.numberType == candidate.numberType
            EnglishPhraseType.KIND -> replacement.kind == candidate.kind
            EnglishPhraseType.NAME -> true
            EnglishPhraseType.CODE -> replacement.key == candidate.key
        }
    }
    private fun englishNumberBeginning(words: List<String>, at: Int, low: Int): Boolean {
        if (at == low) return true
        val before = bare(words[at-1])
        return !englishNumberAtom(words[at-1]) && before != "and"
    }
    // A repair that omits the anchor's head noun ("the first floor, actually the second") must not eat
    // it: refuse an anchor longer than the repair whose head is a content word, unless the head is a
    // number word — the pro-form "one" may still be dropped ("the red one, actually the blue").
    private fun englishNounAnchorOmitsHead(words: List<String>, candidate: EnglishPhrase, replacement: EnglishPhrase): Boolean {
        if (candidate.end - candidate.start <= replacement.end - replacement.start) return false
        val head = candidate.end
        return englishContentWord(words, head) && englishRules.kind(bare(words[head])) != 0
    }
    private fun englishFindAnchor(words: List<String>, markerStart: Int, replacement: EnglishPhrase): EnglishPhrase? {
        val low = englishAnchorLow(words, markerStart)
        val found = mutableListOf<EnglishPhrase>()
        for (at in low until markerStart) {
            if (replacement.type == EnglishPhraseType.NUMBER && !englishNumberBeginning(words, at, low)) continue
            val candidate = englishParsePhrase(words, at, markerStart-1) ?: continue
            if (candidate.end < markerStart && englishPhraseMatches(replacement, candidate) &&
                !(replacement.type == EnglishPhraseType.NOUN && englishNounAnchorOmitsHead(words, candidate, replacement)))
                found += candidate
        }
        val matches = found.distinctBy { it.start }
        if (replacement.type != EnglishPhraseType.NAME) return matches.singleOrNull()
        if (matches.size == 1) return matches.single()
        val length = replacement.end-replacement.start
        return matches.filter { it.end-it.start == length }.singleOrNull()
    }

    private fun englishBoundaryMark(word: String): Pair<String, String> {
        if (word.endsWith(',')) return word.dropLast(1) to ","
        var at = word.length
        while (at > 0 && word[at-1] in ".!?…\"”»)") at--
        val terminal = word.substring(at)
        return if (terminal.isEmpty()) word to "" else word.removeSuffix(terminal) to terminal
    }
    private fun englishMoveTerminal(from: MutableList<String>, to: MutableList<String>) {
        if (from.isEmpty() || to.isEmpty()) return
        var at = from.last().length
        while (at > 0 && from.last()[at-1] in ".!?…") at--
        val terminal = from.last().substring(at).filter { it in ".!?…" }
        if (terminal.isNotEmpty() && !end(to.last())) to[to.lastIndex] = to.last().trimEnd(',', ';', ':') + terminal
    }
    private fun englishDropRepeatedContext(post: MutableList<String>, tail: MutableList<String>) {
        if (post.isEmpty() || tail.isEmpty()) return
        val postKeys = post.map(::bare)
        val tailKeys = tail.map(::bare)
        if (postKeys.size <= tailKeys.size && tailKeys.subList(0, postKeys.size) == postKeys) {
            post.clear()
            return
        }
        if (tailKeys.size <= postKeys.size && postKeys.subList(0, tailKeys.size) == tailKeys) {
            englishMoveTerminal(tail, post)
            tail.clear()
            return
        }
        val most = minOf(post.size, tail.size)
        for (size in most downTo 1) {
            if (postKeys.subList(postKeys.size-size, postKeys.size) == tailKeys.subList(0, size)) {
                val repeated = tail.subList(0, size).toMutableList()
                repeat(size) { tail.removeAt(0) }
                if (tail.isEmpty()) englishMoveTerminal(repeated, post)
                return
            }
        }
    }
    private fun englishCapitalTaken(source: String, target: String): String {
        val letter = target.indexOfFirst(Char::isLetter)
        val from = source.firstOrNull(Char::isLetter)
        if (letter < 0 || from == null || target.drop(letter+1).any(Char::isUpperCase)) return target
        val c = target[letter]
        return target.replaceRange(letter, letter+1, if (from.isUpperCase()) c.uppercase(Locale.ROOT) else c.lowercase(Locale.ROOT))
    }

    private fun applyEnglishStructuralCorrection(words: MutableList<String>, markerStart: Int, marker: List<String>): Boolean {
        val repair = markerStart + marker.size
        if (repair >= words.size) return false
        var end = repair
        while (end < words.lastIndex && !englishEnd(words, end)) end++
        if (end < repair) return false
        val replacement = englishParsePhrase(words, repair, end) ?: return false
        val meaningMarker = marker == listOf("i", "mean") || marker == listOf("i", "meant")
        if (meaningMarker && replacement.type == EnglishPhraseType.NOUN && replacement.numberType < 0 && replacement.kind < 0) return false
        val quantity = replacement.type == EnglishPhraseType.NUMBER || replacement.numberType >= 0 ||
            replacement.type == EnglishPhraseType.KIND && replacement.kind == 5
        val separated = words[replacement.end].endsWith(',') || words[replacement.end].endsWith(';') || words[replacement.end].endsWith(':')
        if (replacement.end < end && !separated && !englishSafeContinuation(words, replacement.end+1, end, quantity)) return false
        if (marker == englishNoActually && !pause(words[markerStart-1]) && replacement.end != end) return false
        val anchor = englishFindAnchor(words, markerStart, replacement) ?: return false
        val low = englishAnchorLow(words, markerStart)
        if ((low until markerStart).any { negation(words[it]) }) return false
        val postStart = anchor.end+1
        val postEnd = markerStart-1
        if (postStart <= postEnd && !englishSafeContinuation(words, postStart, postEnd, quantity)) return false
        val post = if (postStart <= postEnd) words.subList(postStart, postEnd+1).map { it }.toMutableList() else mutableListOf()
        val tail = if (replacement.end+1 <= end) words.subList(replacement.end+1, end+1).map { it }.toMutableList() else mutableListOf()
        if (marker == listOf("make", "that") && post.isNotEmpty()) {
            val postKeys = post.map(::bare)
            val tailKeys = tail.map(::bare)
            val repeated = tailKeys.isNotEmpty() && (postKeys.size <= tailKeys.size && tailKeys.subList(0, postKeys.size) == postKeys ||
                tailKeys.size <= postKeys.size && postKeys.subList(0, tailKeys.size) == tailKeys)
            if (!repeated) return false
        }
        val replacementWords = words.subList(repair, replacement.end+1).map { it }.toMutableList()
        if (post.isNotEmpty()) post[post.lastIndex] = post.last().trimEnd(',', ';', ':')
        post.removeAll(String::isEmpty)
        englishDropRepeatedContext(post, tail)
        // "at 3 pm, no, at noon" drops the old "pm"; "at 3 pm, no, at 4:30" still needs it.
        val lastKey = bare(words[replacement.end])
        if ((englishClockWord(lastKey) || lastKey.endsWith("am") || lastKey.endsWith("pm")) && replacement.numberType == 1 &&
            post.isNotEmpty() && bare(post.first()) in englishClockSuffixes)
            post.removeAt(0)
        if (!separated && post.isNotEmpty() && tail.isNotEmpty()) return false
        if (replacementWords.isEmpty()) return false
        val boundary = englishBoundaryMark(replacementWords.last())
        replacementWords[replacementWords.lastIndex] = boundary.first
        if (replacementWords.last().isEmpty()) replacementWords.removeAt(replacementWords.lastIndex)
        if (replacementWords.isEmpty()) return false
        replacementWords[0] = englishCapitalTaken(words[anchor.start], replacementWords[0])
        if (boundary.second.isNotEmpty()) {
            if (post.isNotEmpty()) post[post.lastIndex] = post.last() + boundary.second
            else replacementWords[replacementWords.lastIndex] = replacementWords.last() + boundary.second
        }
        val rebuilt = mutableListOf<String>()
        rebuilt += replacementWords
        rebuilt += post
        rebuilt += tail
        if (repeatsAtSeam(words.getOrNull(anchor.start-1), rebuilt, post, tail)) return false
        words.subList(anchor.start, end+1).clear()
        words.addAll(anchor.start, rebuilt)
        return true
    }

    private fun englishNames(words: List<String>, a: Int, b: Int) = b < words.size && a > 0 && !end(words[a-1]) &&
        words[a].firstOrNull()?.isUpperCase() == true && words[b].firstOrNull()?.isUpperCase() == true &&
        bare(words[b]).let { it != "i" && !it.startsWith("i'") } &&
        englishRules.kind(bare(words[a])) < 0 && englishRules.kind(bare(words[b])) < 0
    // The word a hesitation corrects may sit past a determiner or preposition ("uh, the fourth floor",
    // "uh, at two"); a clock word ("noon") counts as the number kind it repairs ("two").
    private fun englishHesitationKind(words: List<String>, i: Int): Int {
        var at = i + 1
        var skipped = 0
        while (at < words.size && skipped < 2 && !end(words[at]) &&
            (bare(words[at]) in englishDeterminers || bare(words[at]) in englishRepeatedPrepositions)) {
            at++; skipped++
        }
        if (at >= words.size) return -1
        val kind = englishRules.kind(bare(words[at]))
        return if (kind >= 0) kind else if (englishClockWord(words[at])) 0 else -1
    }
    private fun englishKindSaidBefore(words: List<String>, low: Int, before: Int, kind: Int): Boolean =
        (low until before).any {
            val k = englishRules.kind(bare(words[it]))
            k == kind || (kind == 0 && k < 0 && englishClockWord(words[it]))
        }
    private fun englishCorrectingHesitation(words: List<String>, i: Int): Boolean {
        if (i <= 0 || i+1 >= words.size || !words[i].endsWith(',') || !pause(words[i-1])) return false
        val kind = englishHesitationKind(words, i)
        if (kind < 0) return false
        val low = englishAnchorLow(words, i)
        return englishKindSaidBefore(words, low, i, kind)
    }
    private val englishOrRather = listOf("or", "rather")
    private val englishIndirectQuestionWords = "if whether wonder wonders wondering ask asks asked know knows knew prefer prefers preferred decide decides decided unsure".split(' ').toSet()
    private fun englishQuestionAhead(words: List<String>, from: Int): Boolean {
        var at = from
        while (at < words.size) {
            if ('?' in words[at]) return true
            if (englishEnd(words, at)) return false
            at++
        }
        return false
    }
    // "no" after only an opening Oh is the answer, not a correction of it.
    private fun englishAnswer(words: List<String>, markerStart: Int, marker: List<String>): Boolean =
        marker in englishAnswers &&
            answerOnly(words, englishSentenceStart(words, markerStart), markerStart, ::bare)
    private fun englishIndirectQuestion(words: List<String>, markerStart: Int): Boolean {
        val start = englishSentenceStart(words, markerStart)
        return (start until markerStart).any { bare(words[it]) in englishIndirectQuestionWords }
    }
    private fun englishMarker(words: List<String>, i: Int): List<String>? {
        if (i <= 0 || end(words[i-1]) || words[i].firstOrNull()?.let { it in open } == true) return null
        val sound = soundPatterns.getValue("en")
        if (englishCorrectingHesitation(words, i) && sound.matches(bare(words[i]))) return listOf(bare(words[i]))
        return englishRules.markers.firstOrNull { p ->
            if (!matches(words, i, p) || i+p.size >= words.size || end(words[i+p.size-1])) false
            else if (p == englishOrRather && (englishQuestionAhead(words, i) || englishIndirectQuestion(words, i))) false
            else {
                val before = words[i-1]
                val last = words[i+p.lastIndex]
                if (p == englishNo && determinerNo(words, i)) false
                else if (p == englishNoActually && end(before)) false
                else if (englishAnswer(words, i, p)) false
                else ((pause(before) || end(before)) && last.endsWith(',')) ||
                    (p in englishRules.plain && !end(last)) ||
                    (pause(before) && !end(last) && (p in explicit || englishRules.kind(bare(words[i+p.size])) >= 0 || englishNames(words, i-1, i+p.size)))
            }
        }
    }
    private fun resolveEnglishCorrections(words: MutableList<String>) {
        var i = 1
        while (i < words.size) {
            val marker = englishMarker(words, i)
            if (marker == null) { i++; continue }
            if (applyEnglishStructuralCorrection(words, i, marker)) i = 1 else i++
        }
    }
    private fun resolveFrenchCorrections(words: MutableList<String>) {
        var i = 1
        while (i < words.size) {
            val marker = frenchMarker(words, i)
            if (marker == null) { i++; continue }
            if (applyFrenchCorrection(words, i, marker)) i = 1 else i++
        }
    }

    fun clean(text: String, lang: String): String {
        val r = rules[lang] ?: return text
        val input = text.split(spaces).filter(String::isNotBlank)
        val words = input.toMutableList()
        val sound = soundPatterns.getValue(lang)
        val english = lang == "en"
        val french = lang == "fr"
        fun remove(i: Int, n: Int): Int {
            val terminal = words[i+n-1].lastOrNull()?.takeIf { it in ".?!" }
            words.subList(i, i+n).clear()
            var at = i
            if (at > 0) {
                val previous = words[at-1].removeSuffix("...").removeSuffix("…")
                if (previous.isEmpty()) {
                    words.removeAt(at - 1)
                    at--
                } else {
                    words[at-1] = when {
                        at == words.size && !end(previous) -> previous.trimEnd(',',';',':') + (terminal?.toString() ?: "")
                        terminal != null && !end(previous) && words[at].firstOrNull()?.isUpperCase() == true -> previous.trimEnd(',',';',':') + terminal
                        previous.endsWith(',') && bare(previous) in r.noComma -> previous.dropLast(1)
                        else -> previous
                    }
                }
            }
            if (at < words.size && (at == 0 || end(words[at-1]))) words[at] = capitalized(words[at])
            return at
        }
        fun clause(i: Int): IntRange {
            var low = i-1
            while (low > 0 && i-low < 8 && !end(words[low-1])) low--
            return low..i-1
        }
        // Two names, the corrected one right before the marker ("Denver, no, Dallas"; Whisper also
        // wrote "Denver, no Dallas").
        fun names(a: Int, b: Int) = english && b < words.size && a > 0 && !end(words[a-1]) &&
            words[a].firstOrNull()?.isUpperCase() == true && words[b].firstOrNull()?.isUpperCase() == true &&
            bare(words[b]).let { it != "i" && !it.startsWith("i'") } &&
            r.kind(bare(words[a])) < 0 && r.kind(bare(words[b])) < 0
        // A hesitation between pauses before a word of a kind said earlier is a correction ("third floor, uh, fourth floor"),
        // also when a determiner or preposition stands between ("uh, the fourth floor", "uh, at two").
        fun correcting(i: Int) = english && i > 0 && i+1 < words.size && words[i].endsWith(',') && pause(words[i-1]) &&
            englishHesitationKind(words, i).let { k -> k >= 0 && englishKindSaidBefore(words, englishAnchorLow(words, i), i, k) }

        var i = 0
        while (i < words.size) {
            val word = words[i]
            if (word.isEmpty()) { words.removeAt(i); continue }
            val f = r.fillers.firstOrNull { matches(words, i, it) }
            val euhNon = french && frenchBare(word) == "euh" && words.getOrNull(i+1)?.let(::frenchBare) == "non"
            val n = when {
                word.first() !in open && word.last() !in "?!" && sound.matches(bare(word)) && !euhNon &&
                    !(french && (insideQuotes(words, i) || frenchSoundIsWord(words, i))) &&
                    !notASound(words, i, lang) &&
                    !(bare(word) == "uh" && words.getOrNull(i+1)?.let(::bare) == "oh") && !correcting(i) ->
                    if (french && benAfterSound(words, i)) 2 else 1
                english && fragment.matches(word) && i+1 < words.size && bare(words[i+1]).startsWith(word.dropLast(1).lowercase(Locale.ROOT)) -> 1
                f != null && i+f.size < words.size && word.first() !in open &&
                    (i == 0 || pause(words[i-1]) || end(words[i-1])) && words[i+f.size-1].endsWith(',') -> f.size
                else -> 0
            }
            if (n == 0) i++ else i = remove(i, n)
        }

        if (english) {
            i = 0
            while (i < words.size) {
                val n = (4 downTo 1).firstOrNull { n ->
                    i + 2*n <= words.size && (0 until n).all { bare(words[i+it]).isNotEmpty() && bare(words[i+it]) == bare(words[i+n+it]) } &&
                        (0 until n-1).none { words[i+it].lastOrNull()?.let { c -> c in close } == true || words[i+n+it].lastOrNull()?.let { c -> c in close } == true } &&
                        (0 until n).none { words[i+it].firstOrNull()?.let { c -> c in open } == true || words[i+n+it].firstOrNull()?.let { c -> c in open } == true } &&
                        words[i+n-1].let { it.lastOrNull()?.let { c -> c in close } != true || it.endsWith(',') } &&
                        (n > 1 || bare(words[i]) in repeatable && !followsItsVerb(words, i)) &&
                        (0 until n).none { saysNumber(words[i+it]) } &&
                        !(n > 1 && words[i+n-1].endsWith(',') && (bare(words[i+n-1]) !in unfinishedPhraseEnds || bare(words[i]) == "thank" ||
                            words[i+2*n-1].lastOrNull()?.let { c -> c in close } == true))
                }
                if (n == null) { i++; continue }
                // Keep the first copy, with the second's closing marks.
                words[i+n-1] = words[i+n-1].trimEnd(',') + words[i+2*n-1].takeLastWhile { it in close }
                words.subList(i+n, i+2*n).clear()
            }
        }

        if (french) {
            collapseFrenchStumbles(words)
            resolveFrenchCorrections(words)
            // Keep "euh non" long enough to read it as one correction marker, then sweep a
            // hesitation whose correction did not prove out.
            var soundAt = 0
            while (soundAt < words.size) {
                val word = words[soundAt]
                if (word.isNotEmpty() && word.first() !in open && word.last() !in "?!" && sound.matches(bare(word)) &&
                    !insideQuotes(words, soundAt) && !frenchSoundIsWord(words, soundAt))
                    soundAt = remove(soundAt, 1)
                else soundAt++
            }
        }

        if (english) {
            resolveEnglishCorrections(words)
            // A hesitation the gate kept but whose correction never proved out is swept like any
            // other sound, so the widened gate never leaves the cue word standing. Run last: a
            // correction that fires later in the loop may still consume the hesitation.
            var soundAt = 0
            while (soundAt < words.size) {
                val word = words[soundAt]
                if (word.isNotEmpty() && word.first() !in open && word.last() !in "?!" && sound.matches(bare(word)) &&
                    !notASound(words, soundAt, lang) &&
                    !(bare(word) == "uh" && words.getOrNull(soundAt+1)?.let(::bare) == "oh") &&
                    englishCorrectingHesitation(words, soundAt))
                    soundAt = remove(soundAt, 1)
                else soundAt++
            }
        }

        i = 1
        while (i < words.size && !french && !english) {
            val hesitation = correcting(i) && sound.matches(bare(words[i]))
            val noActuallyAfterEnd = english && i+1 < words.size && end(words[i-1]) &&
                bare(words[i]) == "no" && bare(words[i+1]) == "actually"
            val marker = if (noActuallyAfterEnd) null else if (hesitation) listOf(bare(words[i])) else r.markers.firstOrNull { p ->
                if (!matches(words,i,p) || i+p.size >= words.size || words[i].firstOrNull()?.let { it in open } == true) false
                else {
                    val before = words[i-1]; val last = words[i+p.lastIndex]
                    if (p == englishNoActually && end(before)) false
                    else ((pause(before) || end(before)) && last.endsWith(',')) ||
                        // English plain markers may also start a sentence ("20 chairs. Make that 25 chairs.").
                        (p in r.plain && !end(last) && (english || !end(before) && !pause(last))) ||
                        (english && pause(before) && !end(last) && (p in explicit || r.kind(bare(words[i+p.size])) >= 0 ||
                            names(i-1, i+p.size)))
                }
            }
            if (marker == null) { i++; continue }
            val repair = i + marker.size
            val first = bare(words[repair]); val kind = r.kind(first)
            val range = clause(i)
            val candidates = range.reversed()
            val sameKind = candidates.firstOrNull { kind >= 0 && r.kind(bare(words[it])) == kind }
            val name = (i-1).takeIf { pause(words[it]) && (it > range.first || marker == listOf("i", "mean")) && names(it, repair) }
            val repeated = if (hesitation) null else candidates.firstOrNull { bare(words[it]) == first }
            var anchor = repeated ?: (if (hesitation) sameKind else sameKind ?: name)
            if (english && anchor != null && anchor == sameKind && anchor > 0 &&
                bare(words[anchor]) in englishUnitNumberWords && bare(words[anchor-1]) in englishTenNumberWords &&
                englishTensStart(words[repair])) anchor--
            if (anchor == null || words.subList(anchor,i).any(::negation)) { i++; continue }
            // A repair shorter than what it replaces would cut the sentence ("Get two coffees, make that
            // three."); a repeated word restarts the phrase, so it may be shorter.
            var said = repair
            while (said < words.size - 1 && !end(words[said])) said++
            if (repeated == null && said - repair + 1 < i - anchor) { i++; continue }
            val source = words[anchor]
            val marks = source.takeWhile { it in open }
            var target = words[repair]
            if (marks.isNotEmpty() && target.firstOrNull()?.let { it in open } != true) target = marks + target
            val letter = target.indexOfFirst(Char::isLetter)
            val from = source.drop(marks.length).firstOrNull()
            if (letter >= 0 && from != null && from.isLetter() && !target.drop(letter+1).any(Char::isUpperCase)) {
                val c = target[letter]
                target = target.replaceRange(letter,letter+1,if (from.isUpperCase()) c.uppercase(Locale.ROOT) else c.lowercase(Locale.ROOT))
            }
            words[repair] = target
            words.subList(anchor,repair).clear()
            i = anchor+1
        }

        // "I mean," that corrects nothing is a filler at a sentence's start, after a one-word opener
        // ("Honestly, I mean, it could've gone worse"), or before a full sentence; a fragment stays.
        if (english) {
            i = 0
            while (i + 2 < words.size) {
                val cue = matches(words, i, listOf("i", "mean")) && words[i+1].endsWith(',')
                if (cue) {
                    val opensAfterEnd = i >= 2 && pause(words[i-1]) && end(words[i-2])
                    val opener = i == 1 && pause(words[0]) || opensAfterEnd
                    if (i == 0 || end(words[i-1]) || opener) {
                        val shortAfterEnd = i > 0 && (end(words[i-1]) || opensAfterEnd) &&
                            englishShortFragment(words, i+2)
                        if (!shortAfterEnd) { i = remove(i, 2); continue }
                    }
                }
                i++
            }
        }
        return if (words == input) text else words.joinToString(" ")
    }

    // Spoken symbols and counts (iOS SpokenCleanupRules.spokenSymbols/spokenCounts): English only,
    // in every style but Verbatim, with Clean up what I say on or off.
    private class Token(val word: String, val start: Int, val end: Int)
    private fun tokens(text: String) = tokenPattern.findAll(text).map { Token(it.value, it.range.first, it.range.last + 1) }.toList()
    private fun core(word: String) = word.trimEnd { it in close }
    private fun splice(text: String, edits: List<Triple<Int, Int, String>>): String {
        if (edits.isEmpty()) return text
        val out = StringBuilder()
        var cursor = 0
        for ((start, end, value) in edits) {
            if (start < cursor || end < start || end > text.length) continue
            out.append(text, cursor, start).append(value)
            cursor = end
        }
        return out.append(text, cursor, text.length).toString()
    }
    private fun english(lang: String?) = (lang ?: "en").substringBefore('-').lowercase(Locale.ROOT) == "en"

    /** "at the rate" (India's name for @) before a domain, and "at sign" anywhere, become "@"; an
     * address said around it joins up in lowercase: "John at the rate Gmail dot com" -> "john@gmail.com". */
    fun symbols(text: String, lang: String?): String {
        if (!english(lang) || !text.contains("at", ignoreCase = true)) return text
        val tokens = gluedDomains(tokens(text), text)
        val edits = mutableListOf<Triple<Int, Int, String>>()
        var consumedUntil = -1
        var i = 0
        while (i < tokens.size) {
            val marker = symbolMarker(tokens, i)
            if (marker == null) { i++; continue }
            val (end, ambiguous) = marker
            val next = end + 1
            // Words in a curly quote are words: “at sign”.
            val lead = text.substring(0, tokens[i].start) + tokens[i].word.takeWhile { it in open }
            if (lead.count { it == '“' } > lead.count { it == '”' }) { i = next; continue }
            if (ambiguous && next < tokens.size && bare(tokens[next].word) == "of") { i = next; continue }
            val domain = addressDomain(tokens, next)
            if (domain != null) {
                var start = i
                val local = mutableListOf<String>()
                if (i - 1 > consumedUntil) {
                    tokens.getOrNull(i - 1)?.let { localPart(it.word) }?.let { part ->
                        local += part; start = i - 1
                        while (start - 2 > consumedUntil && start >= 2 && tokens[start - 1].word.lowercase(Locale.ROOT) == "dot") {
                            val before = localPart(tokens[start - 2].word) ?: break
                            local.add(0, before); start -= 2
                        }
                    }
                }
                val address = (local.joinToString(".") + "@" + domain.first.joinToString(".")).lowercase(Locale.ROOT)
                edits += Triple(tokens[start].start, tokens[domain.second].end, address + domain.third)
                consumedUntil = domain.second
                i = domain.second + 1
            } else if (!ambiguous && bare(tokens.getOrNull(next)?.word ?: "") != "language" && !atSignIsNoun(tokens, i, end)) {
                val last = tokens[end].word
                edits += Triple(tokens[i].start, tokens[end].end, "@" + last.takeLastWhile { it in close })
                consumedUntil = end
                i = end + 1
            } else i = end + 1
        }
        return splice(text, edits)
    }

    private val pluralNoun = Regex("[a-z]{3,}[^su\\W\\d_i]s[,.;:!?…]*")
    private val handleLeads = setOf("is", "me", "us", "on", "to", "it", "tag", "follow", "handle", "username", "and", "or", "add")
    private val notPlural = setOf("this", "always", "perhaps", "sometimes", "besides", "yes")
    /** "Stared at sign posts": signs of some kind, after a verb. "The at sign is above the 2": a sentence that
     * opens with the sign's own name. */
    private fun atSignIsNoun(tokens: List<Token>, i: Int, end: Int): Boolean {
        val next = tokens.getOrNull(end + 1) ?: return false
        if (tokens[end].word.lowercase(Locale.ROOT) != "sign" || !next.word.first().isLetterOrDigit()) return false
        val previous = tokens.getOrNull(i - 1)?.word ?: return false
        if (previous.lowercase(Locale.ROOT) in setOf("the", "an", "this", "that", "every"))
            return i == 1 || end(tokens[i - 2].word)
        return previous.last().isLetter() && previous.lowercase(Locale.ROOT) !in handleLeads &&
            pluralNoun.matches(next.word) && bare(next.word) !in notPlural
    }

    // Apple's recognizer glued the domain to the marker ("at the rategmail.com"); Whisper small
    // glued "the rate" too ("john at therategmail.com", emulator microphone, Daniel voice).
    private fun gluedDomains(tokens: List<Token>, text: String): List<Token> = tokens.flatMapIndexed { i, token ->
        val lower = token.word.lowercase(Locale.ROOT)
        val before = tokens.getOrNull(i - 1)?.word?.lowercase(Locale.ROOT)
        if (before == "at" && lower.startsWith("therate") && isDomain(token.word.drop(7))) return@flatMapIndexed listOf(
            Token(token.word.take(3), token.start, token.start + 3), Token(token.word.substring(3, 7), token.start + 3, token.start + 7),
            Token(token.word.drop(7), token.start + 7, token.end))
        val prefix = when {
            before == "the" && tokens.getOrNull(i - 2)?.word?.lowercase(Locale.ROOT) == "at" && lower.startsWith("rate") -> "rate"
            before == "at" && lower.startsWith("sign") -> "sign"
            else -> null
        }
        if (prefix == null || !isDomain(token.word.drop(prefix.length))) listOf(token)
        else listOf(Token(token.word.take(prefix.length), token.start, token.start + prefix.length),
            Token(token.word.drop(prefix.length), token.start + prefix.length, token.end))
    }

    private fun isDomain(word: String): Boolean {
        val labels = core(word).split('.')
        val top = labels.last()
        return labels.size >= 2 && top.length >= 2 && top.all(Char::isLetter) && labels.all(::isLabel)
    }

    private fun symbolMarker(tokens: List<Token>, i: Int): Pair<Int, Boolean>? {
        fun word(offset: Int) = tokens.getOrNull(i + offset)?.word?.lowercase(Locale.ROOT)
        if (bare(tokens[i].word) == "at-sign") return i to false
        if (word(0) != "at") return null
        if (word(1)?.let(::bare) == "sign") return i + 1 to false
        if (word(1) == "the" && word(2)?.let(::bare) == "rate") return i + 2 to true
        return null
    }

    /** Labels joined by "dot" or "." (at least two, ending in letters), its end, and the marks after it. */
    private fun addressDomain(tokens: List<Token>, from: Int): Triple<List<String>, Int, String>? {
        val labels = mutableListOf<String>()
        var position = from
        var trailing = ""
        while (position < tokens.size) {
            val word = tokens[position].word
            val core = core(word)
            val parts = core.split('.')
            if (core.isEmpty() || !parts.all(::isLabel)) return null
            labels += parts
            trailing = word.drop(core.length)
            val following = tokens.getOrNull(position + 2)
            if (trailing.isNotEmpty() || tokens.getOrNull(position + 1)?.word?.lowercase(Locale.ROOT) != "dot" ||
                following == null || !isLabel(core(following.word).split('.').first())) break
            position += 2
        }
        val top = labels.lastOrNull() ?: return null
        if (labels.size < 2 || top.length < 2 || !top.all(Char::isLetter)) return null
        return Triple(labels, position, trailing)
    }

    private fun isLabel(label: String) = label.isNotEmpty() && label.length <= 63 && label.first() != '-' &&
        label.last() != '-' && label.all { it.code < 128 && (it.isLetterOrDigit() || it == '-') }

    private fun localPart(word: String): String? {
        if (word.isEmpty() || !word.last().isLetterOrDigit() || !word.first().isLetterOrDigit() ||
            !word.all { it.code < 128 && (it.isLetterOrDigit() || it in "._-+") }) return null
        return word
    }

    private val countWords = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen", "twenty")
        .withIndex().associate { it.value to it.index + 1 }

    private val codeCountPreceders = setOf("dial", "star", "pound", "hash", "press", "enter", "pin", "code", "password", "passcode",
        "combination")
    private val codeCountNouns = setOf("pin", "code", "password", "passcode", "number", "combination")
    private val spokenCountSeparators = setOf("period", "dot", "dash", "then", "comma")
    private fun saidNumber(word: String) = countNumber(word) != null || word == "zero" || word.isNotEmpty() && word.all(Char::isDigit)

    /** A count of three or more numbers from one, with only commas or spaces between, in digits:
     * "Test one, two, three." -> "Test 1, 2, 3."; "Testing 123" -> "Testing 1, 2, 3". */
    fun counts(text: String, lang: String?): String {
        if (!english(lang)) return text
        val tokens = tokens(text)
        val edits = mutableListOf<Triple<Int, Int, String>>()
        val quoted = BooleanArray(tokens.size)
        var straight = false
        var curly = 0
        for ((index, token) in tokens.withIndex()) {
            var inside = straight || curly > 0
            for (c in token.word) when (c) {
                '"' -> { straight = !straight; inside = true }
                '“' -> { curly++; inside = true }
                '”' -> { curly = maxOf(0, curly - 1); inside = true }
            }
            quoted[index] = inside
        }
        var i = 0
        while (i < tokens.size) {
            if (quoted[i]) { i++; continue }
            val joined = joinedCount(tokens, i)
            if (joined != null) { edits += Triple(tokens[i].start, tokens[i].end, joined); i++; continue }
            val count = mutableListOf<Pair<Int, String>>()
            while (true) {
                val number = tokens.getOrNull(i + count.size)?.let { countNumber(it.word) } ?: break
                if (number.first != count.size + 1) break
                count += number
                if (number.second.isNotEmpty() && number.second != ",") break
            }
            // A spoken separator between number groups ("five five five, period, one two three") must not
            // hide the number before it: look back past it when computing the guards.
            var back = i - 1
            var skipped = 0
            while (back >= 0 && skipped < 3 && bare(tokens[back].word) in spokenCountSeparators) { back--; skipped++ }
            val previous = tokens.getOrNull(back)?.let { bare(it.word) } ?: ""
            val beforePrevious = tokens.getOrNull(back - 1)?.let { bare(it.word) } ?: ""
            // "Five five five oh one two three": the "oh" after a number is a zero.
            val followsNumber = saidNumber(previous) || previous == "oh" && saidNumber(beforePrevious)
            val isCode = previous in codeCountPreceders || (previous == "is" && beforePrevious in codeCountNouns)
            if (count.size < 3 || followsNumber || isCode) { i++; continue }
            val last = i + count.size - 1
            val written = count.mapIndexed { n, (value, trailing) -> "$value" + if (n == count.lastIndex) trailing else "," }
            edits += Triple(tokens[i].start, tokens[last].end, written.joinToString(" "))
            i = last + 1
        }
        return splice(text, edits)
    }

    private fun countNumber(word: String): Pair<Int, String>? {
        val core = core(word)
        val trailing = word.drop(core.length)
        countWords[core.lowercase(Locale.ROOT)]?.let { return it to trailing }
        if (core.isEmpty() || core.length > 2 || core.first() == '0' || !core.all { it in '0'..'9' }) return null
        return core.toInt() to trailing
    }

    private fun joinedCount(tokens: List<Token>, i: Int): String? {
        val before = tokens.getOrNull(i - 1) ?: return null
        if (bare(before.word) !in setOf("test", "testing") || end(before.word)) return null
        val word = tokens[i].word
        val core = core(word)
        val trailing = word.drop(core.length)
        if (core.length < 3 || !"123456789".startsWith(core) || (trailing.isEmpty() && i != tokens.lastIndex)) return null
        return core.toList().joinToString(", ") + trailing
    }
}
