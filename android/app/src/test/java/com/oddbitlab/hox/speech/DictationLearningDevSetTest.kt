package com.oddbitlab.hox.speech

import org.junit.Assert.assertTrue
import org.junit.Test

/** Development set for tuning learned-correction rules: invented EN+FR dictations, disjoint in content
 * words from DictationLearningReplayTest (the held-out test set). Corrections teach the store, the first
 * ordinary sentence of each family is kept, then probes measure fixes that apply and correct text that
 * broke. Tune rules on THIS file; never on the replay test. No sentence comes from a real dictation. */
class DictationLearningDevSetTest {
    private data class Group(val heard: String, val inserted: String, val final: String, val times: Int,
                             val redictate: Boolean, val probes: List<Pair<String, String>>, val negatives: List<String>)

    private data class Run(val applied: Int, val wrong: Int, val trainDictations: Int,
                           val learnNanos: Long, val applyNanos: Long,
                           val misses: List<String>, val broken: List<String>)

    private fun group(heard: String, final: String, times: Int = 2, redictate: Boolean = false,
                      inserted: String = heard, probes: List<Pair<String, String>>, negatives: List<String>) =
        Group(heard, inserted, final, times, redictate, probes, negatives)

    private val groups = listOf(
        // ---- EN: sound-alike surnames that are also ordinary words (heard word -> Capitalized name) ----
        group("ask wade about the plan", "ask Wade about the plan", probes = listOf(
            "ask wade tonight" to "ask Wade tonight",
            "please ask wade again" to "please ask Wade again"), negatives = listOf(
            "the wade in the river was deep",
            "wade through the shallow water")),
        group("ask hope about the build", "ask Hope about the build", probes = listOf(
            "ask hope tomorrow" to "ask Hope tomorrow",
            "hope spoke first" to "Hope spoke first"), negatives = listOf(
            "do not lose hope today",
            "a hope crossed her mind")),
        group("ask grace about the design", "ask Grace about the design", probes = listOf(
            "ask grace tonight" to "ask Grace tonight",
            "grace built it" to "Grace built it"), negatives = listOf(
            "say grace before dinner",
            "the grace of the dance")),
        group("ask stone about the roof", "ask Stone about the roof", probes = listOf(
            "ask stone tomorrow" to "ask Stone tomorrow",
            "stone answered first" to "Stone answered first"), negatives = listOf(
            "the stone on the path is loose",
            "a stone skipped across the pond")),
        group("ask forge about the metal", "ask Forge about the metal", probes = listOf(
            "ask forge tonight" to "ask Forge tonight",
            "forge replied first" to "Forge replied first"), negatives = listOf(
            "the forge in the barn is hot",
            "a forge sparks at night")),
        group("ask hunter about the trail", "ask Hunter about the trail", probes = listOf(
            "ask hunter tomorrow" to "ask Hunter tomorrow",
            "hunter led the way" to "Hunter led the way"), negatives = listOf(
            "the hunter in the woods is quiet",
            "a hunter tracks deer at dawn")),
        group("ask mason about the wall", "ask Mason about the wall", probes = listOf(
            "ask mason tonight" to "ask Mason tonight",
            "mason laid the bricks" to "Mason laid the bricks"), negatives = listOf(
            "the mason in the crew is skilled",
            "a mason works with stone")),
        group("ask carter about the farm", "ask Carter about the farm", probes = listOf(
            "ask carter tomorrow" to "ask Carter tomorrow",
            "carter drove the truck" to "Carter drove the truck"), negatives = listOf(
            "the carter on the road is slow",
            "a carter hauls goods daily")),
        group("ask parker about the lot", "ask Parker about the lot", probes = listOf(
            "ask parker tonight" to "ask Parker tonight",
            "parker found a space" to "Parker found a space"), negatives = listOf(
            "the parker by the gate is old",
            "a parker guides cars in")),
        group("ask clay about the pots", "ask Clay about the pots", probes = listOf(
            "ask clay tomorrow" to "ask Clay tomorrow",
            "clay shaped the bowl" to "Clay shaped the bowl"), negatives = listOf(
            "the clay in the ground is wet",
            "a clay pot sits on the shelf")),
        group("ask brook about the bridge", "ask Brook about the bridge", probes = listOf(
            "ask brook tonight" to "ask Brook tonight",
            "brook crossed the line" to "Brook crossed the line"), negatives = listOf(
            "the brook behind the mill is narrow",
            "a brook runs through the valley")),
        group("ask frost about the windows", "ask Frost about the windows", probes = listOf(
            "ask frost tomorrow" to "ask Frost tomorrow",
            "frost covered the glass" to "Frost covered the glass"), negatives = listOf(
            "the frost on the pumpkin is thick",
            "a frost forms on cold nights")),
        group("ask fry about the pan", "ask Fry about the pan", probes = listOf(
            "ask fry tonight" to "ask Fry tonight",
            "fry answered first" to "Fry answered first"), negatives = listOf(
            "the fry in the pan is hot",
            "a fry cooks quickly")),

        // ---- EN: split and merged words ----
        group("a hand book for guests", "a handbook for guests", probes = listOf(
            "the hand book is blue" to "the handbook is blue",
            "my hand book is full" to "my handbook is full"), negatives = listOf(
            "hand book the flight early",
            "hand book pages before class")),
        group("any body can join", "anybody can join", probes = listOf(
            "any body is welcome" to "anybody is welcome",
            "can any body help" to "can anybody help"), negatives = listOf(
            "any body double can lift it",
            "any body of water freezes")),
        group("some one called today", "someone called today", probes = listOf(
            "some one is outside" to "someone is outside",
            "did some one call" to "did someone call"), negatives = listOf(
            "some one direction was clear",
            "some one horse pulled the cart")),
        group("a wide spread rumor", "a widespread rumor", probes = listOf(
            "the wide spread panic" to "the widespread panic",
            "wide spread fear grew" to "widespread fear grew"), negatives = listOf(
            "wide spread the blankets out",
            "wide spread wings glided")),
        group("the back drop fell", "the backdrop fell", probes = listOf(
            "a back drop of hills" to "a backdrop of hills",
            "the back drop is painted" to "the backdrop is painted"), negatives = listOf(
            "back drop the curtain slowly",
            "back drop leaves in autumn")),
        group("a fire wall blocks it", "a firewall blocks it", probes = listOf(
            "the fire wall is brick" to "the firewall is brick",
            "my fire wall is strong" to "my firewall is strong"), negatives = listOf(
            "fire wall the dry grass",
            "fire wall panels glow red")),
        group("the sound track plays", "the soundtrack plays", probes = listOf(
            "a sound track of birds" to "a soundtrack of birds",
            "the sound track is loud" to "the soundtrack is loud"), negatives = listOf(
            "sound track the footprints",
            "sound track the drum beat")),
        group("a work space near home", "a workspace near home", probes = listOf(
            "the work space is small" to "the workspace is small",
            "my work space is tidy" to "my workspace is tidy"), negatives = listOf(
            "work space the desks apart",
            "work space limits apply")),

        // ---- EN: numbers written as words or heard as small words ----
        group("office thirty two is upstairs", "office 32 is upstairs", probes = listOf(
            "office thirty two is open" to "office 32 is open",
            "meet in office thirty two" to "meet in office 32"), negatives = listOf(
            "thirty two people came",
            "thirty two chairs are enough")),
        group("stand at for noon", "stand at 4 noon", probes = listOf(
            "stand at for tomorrow" to "stand at 4 tomorrow",
            "we stand at for noon" to "we stand at 4 noon"), negatives = listOf(
            "this gift is for you",
            "the bench is for four people")),
        group("the row is at tree", "the row is at 3", probes = listOf(
            "the row is at tree today" to "the row is at 3 today",
            "our row is at tree" to "our row is at 3"), negatives = listOf(
            "the tree is tall at noon",
            "they plant tree seeds for dinner")),
        group("page twenty five is blank", "page 25 is blank", probes = listOf(
            "page twenty five is missing" to "page 25 is missing",
            "turn to page twenty five" to "turn to page 25"), negatives = listOf(
            "twenty five people came",
            "twenty five chairs are enough")),
        group("in nineteen ninety nine we moved", "in 1999 we moved", probes = listOf(
            "in nineteen ninety nine it rained" to "in 1999 it rained",
            "the year nineteen ninety nine ended" to "the year 1999 ended"), negatives = listOf(
            "nineteen ninety nine grains were counted",
            "nineteen ninety nine pebbles filled the jar")),
        group("a table for two please", "a table for 2 please", probes = listOf(
            "a table for two today" to "a table for 2 today",
            "book a table for two" to "book a table for 2"), negatives = listOf(
            "a table for two people waited",
            "the table for two is round")),

        // ---- EN: plurals ----
        group("two fox sit outside", "two foxes sit outside", probes = listOf(
            "two fox wait inside" to "two foxes wait inside",
            "my two fox sleep late" to "my two foxes sleep late"), negatives = listOf(
            "two fox holes are deep",
            "two fox pelts are warm")),
        group("many box sit stacked", "many boxes sit stacked", probes = listOf(
            "many box wait inside" to "many boxes wait inside",
            "my many box sleep late" to "my many boxes sleep late"), negatives = listOf(
            "many box lids are loose",
            "many box fans are loud")),
        group("three witch hats fell", "three witches hats fell", probes = listOf(
            "three witch hats fell" to "three witches hats fell",
            "my three witch hats match" to "my three witches hats match"), negatives = listOf(
            "three witch hazel shrubs",
            "three witch costumes hung")),

        // ---- EN: two-word capitals (names) ----
        group("lena marsh joined", "Lena Marsh joined", probes = listOf(
            "lena marsh called" to "Lena Marsh called",
            "ask lena marsh today" to "ask Lena Marsh today"), negatives = listOf(
            "the words lena marsh are invented",
            "the lena marsh sign is invented")),
        group("pierre dupont spoke", "Pierre Dupont spoke", probes = listOf(
            "pierre dupont writes" to "Pierre Dupont writes",
            "ask pierre dupont tomorrow" to "ask Pierre Dupont tomorrow"), negatives = listOf(
            "the dupont is wet",
            "a dupont bird landed")),
        group("ada lovelace wrote", "Ada Lovelace wrote", probes = listOf(
            "ada lovelace spoke" to "Ada Lovelace spoke",
            "ask ada lovelace today" to "ask Ada Lovelace today"), negatives = listOf(
            "the words ada lovelace are invented",
            "the ada lovelace sign is invented")),
        group("grace hopper built", "Grace Hopper built", probes = listOf(
            "grace hopper designed" to "Grace Hopper designed",
            "ask grace hopper tomorrow" to "ask Grace Hopper tomorrow"), negatives = listOf(
            "the hopper is empty",
            "a hopper bird landed")),

        // ---- EN: hyphens and apostrophes ----
        group("a short term plan", "a short-term plan", probes = listOf(
            "a short term solution" to "a short-term solution",
            "the short term proposal" to "the short-term proposal"), negatives = listOf(
            "think about the short term",
            "the short term matters here")),
        group("a well known singer", "a well-known singer", probes = listOf(
            "a well known answer" to "a well-known answer",
            "the well known actor" to "the well-known actor"), negatives = listOf(
            "she is well known locally",
            "the singer is well known")),
        group("sister in law called", "sister-in-law called", probes = listOf(
            "sister in law arrived" to "sister-in-law arrived",
            "my sister in law laughed" to "my sister-in-law laughed"), negatives = listOf(
            "the law called back",
            "a sister in law school helped")),
        group("wont stop now", "won't stop now", probes = listOf(
            "wont go" to "won't go",
            "wont quit" to "won't quit"), negatives = listOf(
            "he is wont to sleep late",
            "she is wont to arrive early")),
        group("a full time job", "a full-time job", probes = listOf(
            "a full time solution" to "a full-time solution",
            "the full time proposal" to "the full-time proposal"), negatives = listOf(
            "think about the full time",
            "the full time matters here")),
        group("a flash back scene", "a flashback scene", probes = listOf(
            "the flash back is brief" to "the flashback is brief",
            "my flash back is clear" to "my flashback is clear"), negatives = listOf(
            "flash back the light slowly",
            "flash back rounds before class")),

        // ---- FR: accents ----
        group("le theme est clair", "le thème est clair", probes = listOf(
            "le theme est chaud" to "le thème est chaud",
            "ce theme est calme" to "ce thème est calme"), negatives = listOf(
            "the theme opens early",
            "our theme table is small")),
        group("une etude proche", "une étude proche", probes = listOf(
            "une etude ouverte" to "une étude ouverte",
            "cette etude est grande" to "cette étude est grande"), negatives = listOf(
            "une echelle est proche",
            "le mot etude reste sans accent")),
        group("un hotel moderne", "un hôtel moderne", probes = listOf(
            "un hotel proche" to "un hôtel proche",
            "cet hotel est calme" to "cet hôtel est calme"), negatives = listOf(
            "un hotel ne doit pas rester",
            "le mot hotel sans accent")),
        group("le role est clair", "le rôle est clair", probes = listOf(
            "le role est chaud" to "le rôle est chaud",
            "ce role est calme" to "ce rôle est calme"), negatives = listOf(
            "the role opens early",
            "our role table is small")),
        group("une foret proche", "une forêt proche", probes = listOf(
            "une foret ouverte" to "une forêt ouverte",
            "cette foret est grande" to "cette forêt est grande"), negatives = listOf(
            "une echelle est proche",
            "le mot foret reste sans accent")),

        // ---- FR: apostrophes, hyphens, merged words ----
        group("porte feuille", "portefeuille", times = 1, probes = listOf(
            "le porte feuille est gris" to "le portefeuille est gris",
            "un porte feuille solide" to "un portefeuille solide"), negatives = listOf(
            "je porte mon feuille",
            "porte ton feuille demain")),
        group("on demande est ce que il vient", "on demande est-ce que il vient", probes = listOf(
            "est ce que il pleut" to "est-ce que il pleut",
            "on demande est ce que" to "on demande est-ce que"), negatives = listOf(
            "est ce une faute volontaire",
            "le est ce mot est rare")),
        group("le week end prochain", "le week-end prochain", probes = listOf(
            "le week end dernier" to "le week-end dernier",
            "bon week end" to "bon week-end"), negatives = listOf(
            "le weekend est proche",
            "un weekend prolongé")),
        group("l homme arrive", "l'homme arrive", probes = listOf(
            "l homme ouvre" to "l'homme ouvre",
            "l homme finit" to "l'homme finit"), negatives = listOf(
            "l ombre commence doucement",
            "lhomme est un mot rare")),

        // ---- FR: numbers written as words ----
        group("le numero trente deux", "le numero 32", probes = listOf(
            "le numero trente deux sonne" to "le numero 32 sonne",
            "au trente deux" to "au 32"), negatives = listOf(
            "trente deux personnes sont la",
            "trente deux chaises suffisent")),
        group("rendez vous vingt deux", "rendez vous 22", probes = listOf(
            "le numero vingt deux" to "le numero 22",
            "a vingt deux heures" to "a 22 heures"), negatives = listOf(
            "vingt deux amis viennent",
            "vingt deux chaises suffisent")),
        group("le numero quarante cinq", "le numero 45", probes = listOf(
            "le numero quarante cinq sonne" to "le numero 45 sonne",
            "au quarante cinq" to "au 45"), negatives = listOf(
            "quarante cinq personnes sont la",
            "quarante cinq chaises suffisent")),
        group("le numero soixante douze", "le numero 72", probes = listOf(
            "le numero soixante douze sonne" to "le numero 72 sonne",
            "au soixante douze" to "au 72"), negatives = listOf(
            "soixante douze personnes sont la",
            "soixante douze chaises suffisent")),
        group("le numero quatre vingt", "le numero 80", probes = listOf(
            "le numero quatre vingt sonne" to "le numero 80 sonne",
            "au quatre vingt" to "au 80"), negatives = listOf(
            "quatre vingt personnes sont la",
            "quatre vingt chaises suffisent")),

        // ---- FR: plurals ----
        group("deux chien dorment", "deux chiens dorment", probes = listOf(
            "deux chien jouent" to "deux chiens jouent",
            "mes deux chien dorment" to "mes deux chiens dorment"), negatives = listOf(
            "deux chiots jouent",
            "deux chiens dorment")),
        group("les oiseau arrivent", "les oiseaux arrivent", probes = listOf(
            "les oiseau courent" to "les oiseaux courent",
            "les oiseau dorment" to "les oiseaux dorment"), negatives = listOf(
            "le oiseau arrive",
            "les oiseaux arrivent")),
        group("trois lapin dorment", "trois lapins dorment", probes = listOf(
            "trois lapin jouent" to "trois lapins jouent",
            "mes trois lapin dorment" to "mes trois lapins dorment"), negatives = listOf(
            "trois lapereaux jouent",
            "trois lapins dorment")),
        group("les chapeau arrivent", "les chapeaux arrivent", probes = listOf(
            "les chapeau courent" to "les chapeaux courent",
            "les chapeau dorment" to "les chapeaux dorment"), negatives = listOf(
            "le chapeau arrive",
            "les chapeaux arrivent")),

        // ---- FR: capitals (names) ----
        group("pierre curie arrive", "Pierre Curie arrive", probes = listOf(
            "pierre curie parle" to "Pierre Curie parle",
            "demande pierre curie" to "demande Pierre Curie"), negatives = listOf(
            "pierre curieuse arrive",
            "la pierre curieuse parle")),
        group("celine appelle", "Céline appelle", probes = listOf(
            "celine ecoute" to "Céline ecoute",
            "demande celine demain" to "demande Céline demain"), negatives = listOf(
            "céline appelle",
            "le mot celine reste minuscule")),
        group("louis pasteur arrive", "Louis Pasteur arrive", probes = listOf(
            "louis pasteur parle" to "Louis Pasteur parle",
            "demande louis pasteur" to "demande Louis Pasteur"), negatives = listOf(
            "louis pasteurise arrive",
            "la louis pasteurise parle")),

        // ---- FR: a/à and mixed several-fix sentences ----
        group("a cinq pattes", "à cinq pattes", probes = listOf(
            "a cinq roues" to "à cinq roues",
            "a cinq heures" to "à cinq heures"), negatives = listOf(
            "il a cinq livres",
            "elle a cinq stylos")),
        group("le theme et la foret", "le thème et la forêt", probes = listOf(
            "le theme et la foret ouvrent" to "le thème et la forêt ouvrent",
            "le theme et la foret ferment" to "le thème et la forêt ferment"), negatives = listOf(
            "le theme et la foret restent sans accents volontairement",
            "le theme et la foret restent")),

        // ---- Solo-trained fixes: learned as a whole one-phrase dictation (tests edge-key handling) ----
        group("source forge", "SourceForge", times = 1, probes = listOf(
            "source forge" to "SourceForge",
            "use source forge" to "use SourceForge"), negatives = listOf(
            "please source forge review files",
            "source forge reviews kindly")),
        group("note pad", "notepad", times = 1, probes = listOf(
            "note pad" to "notepad",
            "use note pad" to "use notepad"), negatives = listOf(
            "please note pad review files",
            "note pad reviews kindly"))
    )

    private fun replay(): Run {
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
            val actual = DictationFixes.apply(fixes, input)
            applyNanos += System.nanoTime() - start
            if (actual == expected) applied++ else misses += "$input => $actual (wanted $expected)"
        }
        for (group in groups) for (input in group.negatives) {
            val start = System.nanoTime()
            val actual = DictationFixes.apply(fixes, input)
            applyNanos += System.nanoTime() - start
            if (actual != input) { wrong++; broken += "$input => $actual" }
        }
        return Run(applied, wrong, trainDictations, learnNanos, applyNanos, misses, broken)
    }

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    @Test fun devSetBenchmark() {
        val positive = groups.sumOf { it.probes.size }
        val negative = groups.sumOf { it.negatives.size }
        assertTrue("at least 60 groups", groups.size >= 60)
        assertTrue("at least half must stay unchanged", negative * 2 >= positive + negative)

        replay() // Warm the JVM before measuring; the first result is not used.
        val runs = (1..21).map { replay() }
        val result = runs.first()
        val learnMs = median(runs.map { it.learnNanos.toDouble() / it.trainDictations / 1_000_000.0 })
        val applyMs = median(runs.map { it.applyNanos.toDouble() / (positive + negative) / 1_000_000.0 })
        println("DEV groups=${groups.size} learnedApplied=${result.applied}/$positive wrongReplacements=${result.wrong}/$negative " +
            "learnMsPerDictation=$learnMs applyMsPerDictation=$applyMs totalMsPerDictation=${learnMs + applyMs}")
        println("DEV_MISSES " + result.misses.take(60).joinToString(" || "))
        println("DEV_BROKEN " + result.broken.take(60).joinToString(" || "))
    }
}
