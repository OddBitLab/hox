package com.oddbitlab.hox.speech

import com.oddbitlab.hox.typing.TypingModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A replay of invented English and French dictations: corrections teach the store, ordinary sentences are kept,
 * then probes measure both fixes that apply and correct text that broke. The lines printed here are the benchmark;
 * no sentence comes from a real dictation. Each replay runs twice: with no frequency model (the cold-start
 * fallback) and with the shipped English+French typing models (the warm path the phone uses). */
class DictationLearningReplayTest {
    private data class Group(val heard: String, val inserted: String, val final: String, val times: Int,
                             val redictate: Boolean, val probes: List<Pair<String, String>>, val negatives: List<String>)

    private data class Run(val applied: Int, val wrong: Int, val trainDictations: Int,
                           val learnNanos: Long, val applyNanos: Long,
                           val misses: List<String>, val broken: List<String>)

    private fun group(heard: String, final: String, times: Int = 2, redictate: Boolean = false,
                      inserted: String = heard, probes: List<Pair<String, String>>, negatives: List<String>) =
        Group(heard, inserted, final, times, redictate, probes, negatives)

    private val groups = listOf(
        // English: sound-alike names and numbers.
        group("turn on rake 2 now", "turn on rig 2 now", times = 1, probes = listOf(
            "start rake 2 please" to "start rig 2 please",
            "is rake 2 ready" to "is rig 2 ready"), negatives = listOf(
            "rake the leaves before lunch",
            "the rake is beside the shed")),
        group("turn on rig to now", "turn on rig 2 now", times = 1, probes = listOf(
            "please start rig to" to "please start rig 2",
            "start rig to" to "start rig 2"), negatives = listOf(
            "the rig to use is outside",
            "a rig to carry boats is heavy")),
        group("ask cloud about the plan", "ask Claude about the plan", probes = listOf(
            "ask cloud tonight" to "ask Claude tonight",
            "please ask cloud again" to "please ask Claude again"), negatives = listOf(
            "the cloud is grey this morning",
            "a small cloud crossed the hill")),
        group("ask apple about earnings", "ask Apple about earnings", probes = listOf(
            "ask apple about the update" to "ask Apple about the update",
            "apple stock rose today" to "Apple stock rose today"), negatives = listOf(
            "i ate an apple after lunch",
            "the apple pie is cooling")),
        group("ask hacks about the build", "ask Hex about the build", probes = listOf(
            "ask hacks tonight" to "ask Hex tonight",
            "hacks built the keyboard" to "Hex built the keyboard"), negatives = listOf(
            "the hacks in the shed are old",
            "he hacks firewood outside")),

        // English: split and merged words.
        group("open code", "OpenCode", times = 1, probes = listOf(
            "open code" to "OpenCode",
            "use open code" to "use OpenCode"), negatives = listOf(
            "please open code review files",
            "open code reviews kindly")),
        group("note book", "notebook", probes = listOf(
            "my note book is blue" to "my notebook is blue",
            "the note book is full" to "the notebook is full"), negatives = listOf(
            "note book numbers carefully",
            "note book pages before class")),
        group("some times", "sometimes", probes = listOf(
            "some times it rains" to "sometimes it rains",
            "some times we walk" to "sometimes we walk"), negatives = listOf(
            "some times are harder than others",
            "some times on the clock are bright")),
        group("hyper text", "hypertext", probes = listOf(
            "the hyper text link" to "the hypertext link",
            "hyper text markup" to "hypertext markup"), negatives = listOf(
            "the hyper text message shouted",
            "hyper text lines excite readers")),
        group("every thing", "everything", probes = listOf(
            "every thing is ready" to "everything is ready",
            "every thing works" to "everything works"), negatives = listOf(
            "every thing on the shelf is tagged",
            "every thing in the box is mine")),

        // English: numbers written as words or heard as small words.
        group("room twenty one", "room 21", probes = listOf(
            "room twenty one is upstairs" to "room 21 is upstairs",
            "meet in room twenty one" to "meet in room 21"), negatives = listOf(
            "twenty one people came",
            "twenty one chairs are enough")),
        group("room twenty four", "room 24", probes = listOf(
            "room twenty four is open" to "room 24 is open",
            "meet in room twenty four" to "meet in room 24"), negatives = listOf(
            "twenty four chairs line the hall",
            "twenty four people signed up")),
        group("the year two thousand twenty four", "the year 2024", probes = listOf(
            "the year two thousand twenty four ended" to "the year 2024 ended",
            "in two thousand twenty four we moved" to "in 2024 we moved"), negatives = listOf(
            "two thousand twenty four grains were counted",
            "two thousand twenty four pebbles filled the jar")),
        group("meet at for today", "meet at 4 today", probes = listOf(
            "meet at for tomorrow" to "meet at 4 tomorrow",
            "we meet at for today" to "we meet at 4 today"), negatives = listOf(
            "this gift is for you",
            "the table is for four people")),
        group("the gate is at ate", "the gate is at 8", probes = listOf(
            "the bus is at ate" to "the bus is at 8",
            "the train is at ate" to "the train is at 8"), negatives = listOf(
            "she ate lunch at noon",
            "they ate bread for dinner")),

        // English: plurals.
        group("two cat sit outside", "two cats sit outside", probes = listOf(
            "two cat wait inside" to "two cats wait inside",
            "my two cat sleep late" to "my two cats sleep late"), negatives = listOf(
            "two cat toys are missing",
            "two cat bowls are clean")),
        group("many dog bark loudly", "many dogs bark loudly", probes = listOf(
            "many dog play outside" to "many dogs play outside",
            "many dog wait calmly" to "many dogs wait calmly"), negatives = listOf(
            "many dog breeds are gentle",
            "many dog toys squeak")),
        group("the childs play", "the children play", probes = listOf(
            "the childs sing" to "the children sing",
            "the childs sleep" to "the children sleep"), negatives = listOf(
            "the childish drawing is bright",
            "the word childs stayed lowercase")),

        // English: capitals and names.
        group("milo renard joined", "Milo Renard joined", probes = listOf(
            "milo renard called" to "Milo Renard called",
            "ask milo renard today" to "ask Milo Renard today"), negatives = listOf(
            "the words milo renard are invented",
            "the milo renard sign is invented")),
        group("bruno marsh spoke", "Bruno Marsh spoke", probes = listOf(
            "bruno marsh writes" to "Bruno Marsh writes",
            "ask bruno marsh tomorrow" to "ask Bruno Marsh tomorrow"), negatives = listOf(
            "the marsh is wet",
            "a marsh bird landed")),

        // English: hyphens and apostrophes.
        group("a long term plan", "a long-term plan", probes = listOf(
            "a long term solution" to "a long-term solution",
            "the long term proposal" to "the long-term proposal"), negatives = listOf(
            "think about the long term",
            "the long term matters here")),
        group("a well known method", "a well-known method", probes = listOf(
            "a well known answer" to "a well-known answer",
            "the well known method" to "the well-known method"), negatives = listOf(
            "she is well known locally",
            "the singer is well known")),
        group("mother in law called", "mother-in-law called", probes = listOf(
            "mother in law arrived" to "mother-in-law arrived",
            "my mother in law laughed" to "my mother-in-law laughed"), negatives = listOf(
            "the law called back",
            "a mother in law school helped")),
        group("dont leave", "don't leave", probes = listOf(
            "dont go" to "don't go",
            "dont stop" to "don't stop"), negatives = listOf(
            "le livre dont je parle",
            "la maison dont il reve")),
        group("cant wait", "can't wait", probes = listOf(
            "cant stop" to "can't stop",
            "cant go" to "can't go"), negatives = listOf(
            "the cant of the roof is steep",
            "a cant phrase sounded hollow")),

        // English: several fixes in one sentence and dictating again.
        group("cloud and there cat", "Claude and their cat", probes = listOf(
            "cloud and there dog" to "Claude and their dog",
            "cloud and there bird" to "Claude and their bird"), negatives = listOf(
            "they went there quickly",
            "the cloud and the tree darkened")),
        group("start bolt to now", "start bolt 2 now", times = 1, redictate = true, probes = listOf(
            "start bolt to" to "start bolt 2",
            "run bolt to" to "run bolt 2"), negatives = listOf(
            "the bolt to use is long",
            "a bolt to hold the wheel")),

        // French: accents.
        group("le cafe est bon", "le café est bon", probes = listOf(
            "le cafe est chaud" to "le café est chaud",
            "ce cafe est calme" to "ce café est calme"), negatives = listOf(
            "the cafe opens early",
            "our cafe table is small")),
        group("une ecole proche", "une école proche", probes = listOf(
            "une ecole ouverte" to "une école ouverte",
            "cette ecole est grande" to "cette école est grande"), negatives = listOf(
            "une echelle est proche",
            "le mot ecole reste sans accent")),
        group("un hopital moderne", "un hôpital moderne", probes = listOf(
            "un hopital proche" to "un hôpital proche",
            "cet hopital est calme" to "cet hôpital est calme"), negatives = listOf(
            "un hopital ne doit pas rester",
            "le mot hopital sans accent")),
        group("l ecole commence", "l'école commence", probes = listOf(
            "l ecole ouvre" to "l'école ouvre",
            "l ecole finit" to "l'école finit",
            "l ecole buissonniere est un jeu" to "l'école buissonniere est un jeu"), negatives = listOf(
            "l echo commence doucement",
            "lecole est un mot rare")),

        // French: apostrophes, hyphens and merged words.
        group("aujourdhui il pleut", "aujourd'hui il pleut", probes = listOf(
            "aujourdhui je viens" to "aujourd'hui je viens",
            "aujourdhui il neige" to "aujourd'hui il neige"), negatives = listOf(
            "auparavant il pleuvait",
            "aujourd hui est une faute volontaire")),
        group("peut etre demain", "peut-être demain", probes = listOf(
            "peut etre ce soir" to "peut-être ce soir",
            "peut etre apres" to "peut-être apres"), negatives = listOf(
            "cela peut etre vrai",
            "il peut etre content")),
        group("porte manteau", "portemanteau", times = 1, probes = listOf(
            "le porte manteau est gris" to "le portemanteau est gris",
            "un porte manteau solide" to "un portemanteau solide"), negatives = listOf(
            "je porte mon manteau",
            "porte ton manteau demain")),
        group("hyper marche", "hypermarché", times = 1, probes = listOf(
            "un hyper marche proche" to "un hypermarché proche",
            "le hyper marche ouvre" to "le hypermarché ouvre"), negatives = listOf(
            "un hyper marcheur rapide",
            "le hyper marcheur passe")),
        group("rendez vous demain", "rendez-vous demain", probes = listOf(
            "rendez vous ce soir" to "rendez-vous ce soir",
            "rendez vous lundi" to "rendez-vous lundi"), negatives = listOf(
            "rendez vous a demain",
            "rendez vous service")),

        // French: numbers written as words.
        group("rendez vous vingt et un", "rendez vous 21", probes = listOf(
            "le numero vingt et un" to "le numero 21",
            "a vingt et un heures" to "a 21 heures"), negatives = listOf(
            "vingt et un amis viennent",
            "vingt et un chaises suffisent")),
        group("le numero quatre vingt treize", "le numero 93", probes = listOf(
            "le numero quatre vingt treize sonne" to "le numero 93 sonne",
            "au quatre vingt treize" to "au 93"), negatives = listOf(
            "quatre vingt treize personnes sont la",
            "quatre vingt treize chaises suffisent")),
        group("le numero soixante dix sept", "le numero 77", probes = listOf(
            "le numero soixante dix sept sonne" to "le numero 77 sonne",
            "au soixante dix sept" to "au 77"), negatives = listOf(
            "soixante dix sept personnes sont la",
            "soixante dix sept chaises suffisent")),
        group("le numero quatre vingt dix sept", "le numero 97", probes = listOf(
            "le numero quatre vingt dix sept sonne" to "le numero 97 sonne",
            "au quatre vingt dix sept" to "au 97"), negatives = listOf(
            "quatre vingt dix sept personnes sont la",
            "quatre vingt dix sept chaises suffisent")),

        // French: plurals, capitals, accents and several fixes.
        group("deux chat dorment", "deux chats dorment", probes = listOf(
            "deux chat jouent" to "deux chats jouent",
            "mes deux chat dorment" to "mes deux chats dorment"), negatives = listOf(
            "deux chatons jouent",
            "deux chats dorment")),
        group("les cheval arrivent", "les chevaux arrivent", probes = listOf(
            "les cheval courent" to "les chevaux courent",
            "les cheval dorment" to "les chevaux dorment"), negatives = listOf(
            "le cheval arrive",
            "les chevaux arrivent")),
        group("marie curie arrive", "Marie Curie arrive", probes = listOf(
            "marie curie parle" to "Marie Curie parle",
            "demande marie curie" to "demande Marie Curie"), negatives = listOf(
            "marie curieuse arrive",
            "la marie curieuse parle")),
        group("brigit appelle", "Brigitte appelle", probes = listOf(
            "brigit ecoute" to "Brigitte ecoute",
            "demande brigit demain" to "demande Brigitte demain"), negatives = listOf(
            "brigitte appelle",
            "le mot brigit reste minuscule")),
        group("a quatre pattes", "à quatre pattes", probes = listOf(
            "a quatre roues" to "à quatre roues",
            "a quatre heures" to "à quatre heures"), negatives = listOf(
            "il a quatre livres",
            "elle a quatre stylos")),
        group("le cafe et l ecole", "le café et l'école", probes = listOf(
            "le cafe et l ecole ouvrent" to "le café et l'école ouvrent",
            "le cafe et l ecole ferment" to "le café et l'école ferment"), negatives = listOf(
            "le cafe et l ecole restent sans accents volontairement",
            "le cafe et l echo restent")),

        // Noun-group determiner: an ordinary noun with a determiner anywhere in its noun group is the
        // ordinary word, not a name. Only an exact taught neighbour overrides this. Ten invented EN and
        // ten FR sentences across five taught pairs each, none of them cloud.
        group("ask mark about the plan", "ask Mark about the plan", probes = listOf(
            "ask mark tonight" to "ask Mark tonight"), negatives = listOf(
            "a small mark on the wall",
            "the big grey mark by the door")),
        group("call bill tonight", "call Bill tonight", probes = listOf(
            "call bill tomorrow" to "call Bill tomorrow"), negatives = listOf(
            "a long bill arrived today",
            "the final bill was large")),
        group("email grant the file", "email Grant the file", probes = listOf(
            "email grant tomorrow" to "email Grant tomorrow"), negatives = listOf(
            "a small grant helped her",
            "the small grant was enough")),
        group("text rock the address", "text Rock the address", probes = listOf(
            "text rock tomorrow" to "text Rock tomorrow"), negatives = listOf(
            "a heavy rock fell down",
            "the big grey rock by the door")),
        group("ask block about the build", "ask Block about the build", probes = listOf(
            "ask block tonight" to "ask Block tonight"), negatives = listOf(
            "a new block of flats",
            "the old block behind the shop")),
        group("demande marc le dossier", "demande Marc le dossier", probes = listOf(
            "demande marc demain" to "demande Marc demain"), negatives = listOf(
            "un petit marc dans le verre",
            "le marc du verre est sale")),
        group("appelle rose ce soir", "appelle Rose ce soir", probes = listOf(
            "appelle rose demain" to "appelle Rose demain"), negatives = listOf(
            "une belle rose dans le jardin",
            "la rose rouge parfume la table")),
        group("ecris a violette demain", "ecris a Violette demain", probes = listOf(
            "ecris a violette ce soir" to "ecris a Violette ce soir"), negatives = listOf(
            "la petite violette est bleue",
            "une violette sauvage pousse dans le jardin")),
        group("parle a marguerite du projet", "parle a Marguerite du projet", probes = listOf(
            "parle a marguerite demain" to "parle a Marguerite demain"), negatives = listOf(
            "une grande marguerite pousse dans le jardin",
            "la marguerite blanche brille sur la table")),
        group("montre a pierre le chemin", "montre a Pierre le chemin", probes = listOf(
            "montre a pierre demain" to "montre a Pierre demain"), negatives = listOf(
            "une petite pierre roule dans le jardin",
            "la grande pierre grise bloque le chemin"))
    )

    /** The warm path: both shipped typing models, combined the way DictationOrdinary combines them. */
    private val warmFrequency by lazy {
        val en = TypingModelWordFrequency(TypingModel.file(File("src/main/assets/typing/en.hextm"), "en"))
        val fr = TypingModelWordFrequency(TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr"))
        object : WordFrequency {
            override fun unigramCost(word: String): Double? =
                listOfNotNull(en.unigramCost(word), fr.unigramCost(word)).minOrNull()
            override fun isKnown(word: String) = en.isKnown(word) || fr.isKnown(word)
            override fun pairCost(prev: String, word: String): Double? =
                listOfNotNull(en.pairCost(prev, word), fr.pairCost(prev, word)).minOrNull()
            override fun hasPair(prev: String, word: String) = en.hasPair(prev, word) || fr.hasPair(prev, word)
        }
    }

    private fun replay(frequency: WordFrequency? = null): Run {
        var records = emptyList<DictationFix>()
        var at = 1L
        var trainDictations = 0
        var learnNanos = 0L
        for (group in groups) {
            repeat(group.times) {
                val start = System.nanoTime()
                val edit = if (group.redictate) DictationEdits.redictation(group.heard, group.inserted, group.final)
                    else DictationEdits.classify(group.heard, group.inserted, group.final)
                if (edit != null) records = DictationFixes.merge(records, edit, at++)
                learnNanos += System.nanoTime() - start
                trainDictations++
            }
            // The first ordinary sentence of each correction family is a kept dictation, so the learner sees
            // correct use instead of only the mistakes. The second remains an unseen negative probe.
            group.negatives.firstOrNull()?.let { kept ->
                val start = System.nanoTime()
                DictationEdits.classify(kept, kept, kept)?.let { records = DictationFixes.merge(records, it, at++) }
                learnNanos += System.nanoTime() - start
                trainDictations++
            }
        }
        val fixes = DictationFixes.usable(records, emptySet())
        var applied = 0
        var wrong = 0
        var applyNanos = 0L
        val misses = ArrayList<String>()
        val broken = ArrayList<String>()
        for (group in groups) for ((input, expected) in group.probes) {
            val start = System.nanoTime()
            val actual = DictationFixes.apply(fixes, input, frequency)
            applyNanos += System.nanoTime() - start
            if (actual == expected) applied++ else misses += "$input => $actual (wanted $expected)"
        }
        for (group in groups) for (input in group.negatives) {
            val start = System.nanoTime()
            val actual = DictationFixes.apply(fixes, input, frequency)
            applyNanos += System.nanoTime() - start
            if (actual != input) { wrong++; broken += "$input => $actual" }
        }
        return Run(applied, wrong, trainDictations, learnNanos, applyNanos, misses, broken)
    }

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    @Test fun replayBenchmark() {
        val positive = groups.sumOf { it.probes.size }
        val negative = groups.sumOf { it.negatives.size }
        assertTrue("at least 150 invented cases", positive + negative >= 150)
        assertTrue("at least half must stay unchanged", negative * 2 >= positive + negative)

        for ((mode, frequency) in listOf("cold" to null, "warm" to warmFrequency)) {
            replay(frequency) // Warm the JVM before measuring; the first result is not used.
            val runs = (1..21).map { replay(frequency) }
            val result = runs.first()
            val learnMs = median(runs.map { it.learnNanos.toDouble() / it.trainDictations / 1_000_000.0 })
            val applyMs = median(runs.map { it.applyNanos.toDouble() / (positive + negative) / 1_000_000.0 })
            println("REPLAY[$mode] learnedApplied=${result.applied}/$positive wrongReplacements=${result.wrong}/$negative " +
                "learnMsPerDictation=$learnMs applyMsPerDictation=$applyMs totalMsPerDictation=${learnMs + applyMs}")
            println("REPLAY[${mode}]_MISSES " + result.misses.take(50).joinToString(" || "))
            println("REPLAY[${mode}]_BROKEN " + result.broken.take(50).joinToString(" || "))
        }
    }
}
