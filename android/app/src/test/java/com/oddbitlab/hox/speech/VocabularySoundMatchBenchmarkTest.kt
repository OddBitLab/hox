package com.oddbitlab.hox.speech

import com.oddbitlab.hox.typing.TypingModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Benchmark and unit tests for [SoundKey] and [VocabularySoundMatch]. */
class VocabularySoundMatchBenchmarkTest {
    private val enModel by lazy { TypingModel.file(File("src/main/assets/typing/en.hextm"), "en") }
    private val frModel by lazy { TypingModel.file(File("src/main/assets/typing/fr.hextm"), "fr") }
    private val enFreq by lazy { TypingModelWordFrequency(enModel) }
    private val frFreq by lazy { TypingModelWordFrequency(frModel) }

    @After fun resetProvider() {
        VocabularySoundMatch.frequencyProvider = null
    }

    private data class Case(
        val lang: String,
        val terms: List<String>,
        val input: String,
        val expected: String,
        val shouldChange: Boolean,
    )

    private fun fix(lang: String, term: String, input: String, expected: String) =
        Case(lang, listOf(term), input, expected, shouldChange = true)

    private fun keep(lang: String, term: String, input: String) =
        Case(lang, listOf(term), input, input, shouldChange = false)

    // 160 invented EN + FR benchmark cases: 80 that should be corrected, 80 that must stay unchanged.
    private val cases: List<Case> = listOf(
        // === 50 EN fixes ===
        fix("en", "rig 2", "turn on rake 2 now", "turn on rig 2 now"),
        fix("en", "rig 2", "turn on rig to now", "turn on rig 2 now"),
        fix("en", "rig 2", "check rake to please", "check rig 2 please"),
        fix("en", "rig 2", "restart rig two", "restart rig 2"),
        fix("en", "rig 2", "check rick 2 logs", "check rig 2 logs"),
        fix("en", "rig 2", "stop reg 2", "stop rig 2"),
        fix("en", "rig 2", "switch to rigg 2", "switch to rig 2"),
        fix("en", "node 4", "reboot node four", "reboot node 4"),
        fix("en", "node 4", "ping note 4", "ping node 4"),
        fix("en", "bay 3", "open bay three", "open bay 3"),
        fix("en", "unit 7", "inspect unit seven", "inspect unit 7"),
        fix("en", "deck 5", "clear deck five", "clear deck 5"),
        fix("en", "pod 6", "delete pod six", "delete pod 6"),
        fix("en", "lab 1", "enter lab one", "enter lab 1"),
        fix("en", "port 8", "bind port eight", "bind port 8"),
        fix("en", "rack 8", "check rack eight", "check rack 8"),
        fix("en", "plan 4", "open plan four", "open plan 4"),
        fix("en", "room 9", "book room nine", "book room 9"),
        fix("en", "Kubernetes", "deploy to cooper netties", "deploy to Kubernetes"),
        fix("en", "Kubernetes", "we run kuber nettes", "we run Kubernetes"),
        fix("en", "Kubernetes", "update cubernetis cluster", "update Kubernetes cluster"),
        fix("en", "Kubernetes", "scale cooper net ease", "scale Kubernetes"),
        fix("en", "Kubernetes", "check kubernetis pods", "check Kubernetes pods"),
        fix("en", "Tailscale", "connect via tale scale", "connect via Tailscale"),
        fix("en", "Tailscale", "restart tail skale", "restart Tailscale"),
        fix("en", "WireGuard", "enable wyre guard", "enable WireGuard"),
        fix("en", "WireGuard", "fix wiregard tunnel", "fix WireGuard tunnel"),
        fix("en", "Postgres", "query post gres", "query Postgres"),
        fix("en", "Postgres", "migrate postgrez now", "migrate Postgres now"),
        fix("en", "Grafana", "open grafna dashboard", "open Grafana dashboard"),
        fix("en", "Grafana", "check graffana alerts", "check Grafana alerts"),
        fix("en", "Prometheus", "scrape promethus metrics", "scrape Prometheus metrics"),
        fix("en", "Prometheus", "restart pro metheus", "restart Prometheus"),
        fix("en", "Ansible", "run ansibel playbook", "run Ansible playbook"),
        fix("en", "Ansible", "update ansable inventory", "update Ansible inventory"),
        fix("en", "Redis", "flush reddis cache", "flush Redis cache"),
        fix("en", "Nginx", "reload engine x", "reload Nginx"),
        fix("en", "Nginx", "check enjin x config", "check Nginx config"),
        fix("en", "Docker", "rebuild doker image", "rebuild Docker image"),
        fix("en", "Terraform", "apply teraform plan", "apply Terraform plan"),
        fix("en", "Terraform", "run terra form init", "run Terraform init"),
        fix("en", "Cloudflare", "check cloud flair dns", "check Cloudflare dns"),
        fix("en", "Cloudflare", "purge claudflare cache", "purge Cloudflare cache"),
        fix("en", "Supabase", "open supa base studio", "open Supabase studio"),
        fix("en", "Vercel", "deploy on versel", "deploy on Vercel"),
        fix("en", "GitLab", "push to git lab", "push to GitLab"),
        fix("en", "Obsidian", "save in obsidien", "save in Obsidian"),
        fix("en", "Shopify", "check shopifly orders", "check Shopify orders"),
        fix("en", "Datadog", "check data dog logs", "check Datadog logs"),
        fix("en", "Synology", "backup to sinology", "backup to Synology"),

        // === 30 FR fixes ===
        fix("fr", "Maëlys", "j'appelle maelis demain", "j'appelle Maëlys demain"),
        fix("fr", "Maëlys", "salut maylis", "salut Maëlys"),
        fix("fr", "Maëlys", "merci maelyse", "merci Maëlys"),
        fix("fr", "Maëlys", "voici maeliss", "voici Maëlys"),
        fix("fr", "François", "parle avec fransoa", "parle avec François"),
        fix("fr", "François", "bonjour franswa", "bonjour François"),
        fix("fr", "Thibault", "demande à tibo", "demande à Thibault"),
        fix("fr", "Thibault", "appelle thibo ce soir", "appelle Thibault ce soir"),
        fix("fr", "Thibault", "merci tibaut", "merci Thibault"),
        fix("fr", "Stéphane", "écris à stefane", "écris à Stéphane"),
        fix("fr", "Stéphane", "salut stefan", "salut Stéphane"),
        fix("fr", "Raphaël", "demande à rafael", "demande à Raphaël"),
        fix("fr", "Benoît", "appelle benwa", "appelle Benoît"),
        fix("fr", "Benoît", "salut benoa", "salut Benoît"),
        fix("fr", "Guillaume", "vois avec giyom", "vois avec Guillaume"),
        fix("fr", "Chloé", "merci kloe", "merci Chloé"),
        fix("fr", "Jérôme", "appelle jerom", "appelle Jérôme"),
        fix("fr", "Sébastien", "écris à sebastin", "écris à Sébastien"),
        fix("fr", "Élodie", "parle à elodi", "parle à Élodie"),
        fix("fr", "Céline", "demande à seline", "demande à Céline"),
        fix("fr", "Aurélie", "salut oreli", "salut Aurélie"),
        fix("fr", "Mathieu", "merci matieu", "merci Mathieu"),
        fix("fr", "Anaïs", "voici anaisse", "voici Anaïs"),
        fix("fr", "Loïc", "appelle loik", "appelle Loïc"),
        fix("fr", "Bordeaux", "train pour bordo", "train pour Bordeaux"),
        fix("fr", "Toulouse", "vol vers tuluz", "vol vers Toulouse"),
        fix("fr", "Saint-Malo", "on va à san malo", "on va à Saint-Malo"),
        fix("fr", "Jean-Luc", "demande à jan luk", "demande à Jean-Luc"),
        fix("fr", "poste 2", "vérifie poste deux", "vérifie poste 2"),
        fix("fr", "ligne 4", "prends ligne quatre", "prends ligne 4"),

        // === 55 EN unchanged ===
        keep("en", "Claude", "the cloud is grey"),
        keep("en", "Claude", "look at the cloud above"),
        keep("en", "Docker", "call the doctor today"),
        keep("en", "Docker", "open the door please"),
        keep("en", "plan 4", "I have a plan for tomorrow"),
        keep("en", "plan 4", "we made a plan for dinner"),
        keep("en", "plan 4", "she paid for lunch"),
        keep("en", "bag 2", "go back 2 minutes"),
        keep("en", "rig 2", "take 2 steps forward"),
        keep("en", "rig 2", "I want to go home"),
        keep("en", "rig 2", "it is time to eat"),
        keep("en", "rig 2", "we need to talk"),
        keep("en", "rig 2", "turn on rig 3"),
        keep("en", "rig 2", "make 2 copies"),
        keep("en", "rig 2", "a big dog ran"),
        keep("en", "rig 2", "the bike is red"),
        keep("en", "rig 2", "bake a cake"),
        keep("en", "rig 2", "check the rack"),
        keep("en", "rig 2", "run to the store"),
        keep("en", "rig 2", "the lake is calm"),
        keep("en", "rig 2", "bring your bike"),
        keep("en", "rig 2", "check the time"),
        keep("en", "rig 2", "turn off the light"),
        keep("en", "Redis", "read the book"),
        keep("en", "Redis", "she likes to read"),
        keep("en", "gate 8", "she ate breakfast"),
        keep("en", "team 1", "the team won the game"),
        keep("en", "node 4", "write the note"),
        keep("en", "node 4", "drive down the road"),
        keep("en", "deck 5", "keep the deck clean"),
        keep("en", "pod 6", "put it in the box"),
        keep("en", "pod 6", "move the pot over"),
        keep("en", "Traefik", "the traffic is bad"),
        keep("en", "Ansible", "pay the bill now"),
        keep("en", "Nginx", "it is a nice day"),
        keep("en", "Nginx", "read the news"),
        keep("en", "Maëlys", "my house is small"),
        keep("en", "Maëlys", "check your email"),
        keep("en", "GitLab", "let us go out"),
        keep("en", "Tailscale", "close the tab"),
        keep("en", "Stripe", "send the file"),
        keep("en", "Grafana", "call my friend"),
        keep("en", "Benoît", "buy some fruit"),
        keep("en", "Benoît", "sit on the bench"),
        keep("en", "bay 3", "meet at the bar"),
        keep("en", "Supabase", "that was super nice"),
        keep("en", "LangChain", "stay in the lane"),
        keep("en", "Kubernetes", "grab a chair"),
        keep("en", "WireGuard", "wash the car"),
        keep("en", "Caddy", "feed the cat"),
        keep("en", "Synology", "sing a song"),
        keep("en", "port 8", "check the port"),
        keep("en", "bag 2", "drop the bag"),
        keep("en", "plan 4", "wait for me"),
        keep("en", "Claude", "look at the chart"),

        // === 25 FR unchanged ===
        keep("fr", "poste 2", "le poste de travail"),
        keep("fr", "salle 3", "une salle de réunion"),
        keep("fr", "ligne 4", "la ligne de métro"),
        keep("fr", "bureau 2", "un bureau de vote"),
        keep("fr", "Docker", "je vais chez le docteur"),
        keep("fr", "Thibault", "il fait beau demain"),
        keep("fr", "Thibault", "il est parti tôt"),
        keep("fr", "Maëlys", "elle aime la musique"),
        keep("fr", "Marseille", "c'est une belle maison"),
        keep("fr", "Marseille", "mercredi prochain"),
        keep("fr", "Benoît", "on mange du pain"),
        keep("fr", "Benoît", "à bientôt"),
        keep("fr", "Raphaël", "nous allons à la plage"),
        keep("fr", "Bordeaux", "prends ton manteau"),
        keep("fr", "Céline", "le ciel est gris"),
        keep("fr", "Élodie", "j'ai un ami fidèle"),
        keep("fr", "Toulouse", "bonjour tout le monde"),
        keep("fr", "François", "il parle français"),
        keep("fr", "Loïc", "le chat dort sur le lit"),
        keep("fr", "Aurélie", "elle lit un livre"),
        keep("fr", "porte 7", "ferme la porte svp"),
        keep("fr", "bloc 8", "je prends le bus"),
        keep("fr", "poste 2", "nous avons deux chiens"),
        keep("fr", "bureau 2", "il travaille au bureau"),
        keep("fr", "plan 4", "c'est un bon plan"),
    )

    @Test fun benchmarkAccuracyAndSafety() {
        val fixCases = cases.filter { it.shouldChange }
        val keepCases = cases.filter { !it.shouldChange }
        assertTrue("expected >= 150 cases, got ${cases.size}", cases.size >= 150)
        assertEquals("expected 50/50 split", fixCases.size, keepCases.size)

        fun eval(label: String, run: (Case) -> String): Pair<Int, Int> {
            var fixed = 0
            var broken = 0
            val missed = mutableListOf<String>()
            val broke = mutableListOf<String>()
            for (c in cases) {
                val got = run(c)
                if (c.shouldChange) {
                    if (got == c.expected) fixed++ else missed += "[${c.lang}] term=${c.terms} '${c.input}' -> '$got' (want '${c.expected}')"
                } else {
                    if (got != c.expected) {
                        broken++
                        broke += "[${c.lang}] term=${c.terms} '${c.input}' -> '$got'"
                    }
                }
            }
            println("=== $label ===")
            println("Fixed:  $fixed / ${fixCases.size}")
            println("Broken: $broken / ${keepCases.size}")
            if (missed.isNotEmpty()) {
                println("Missed (${missed.size}):")
                missed.forEach { println("  MISS $it") }
            }
            if (broke.isNotEmpty()) {
                println("Broken (${broke.size}):")
                broke.forEach { println("  BROKE $it") }
            }
            return fixed to broken
        }

        val (baseFixed, baseBroken) = eval("BEFORE (VocabularySpelling exact only)") { c ->
            VocabularySpelling.apply(c.terms, c.input)
        }
        val (fallbackFixed, fallbackBroken) = eval("AFTER (VocabularySoundMatch fallback, no TypingModel)") { c ->
            val exact = VocabularySpelling.apply(c.terms, c.input)
            VocabularySoundMatch.apply(c.terms, exact, c.lang, frequency = null)
        }
        val (modelFixed, modelBroken) = eval("AFTER (VocabularySoundMatch + TypingModel en/fr)") { c ->
            val exact = VocabularySpelling.apply(c.terms, c.input)
            val freq = if (c.lang == "fr") frFreq else enFreq
            VocabularySoundMatch.apply(c.terms, exact, c.lang, frequency = freq)
        }

        assertEquals("baseline must break nothing", 0, baseBroken)
        assertTrue("model mode must fix far more than baseline ($modelFixed vs $baseFixed)", modelFixed > baseFixed + 40)
        assertTrue("fallback mode must fix far more than baseline ($fallbackFixed vs $baseFixed)", fallbackFixed > baseFixed + 30)
        assertTrue("model mode must keep broken text very low (got $modelBroken)", modelBroken <= 2)
        assertTrue("fallback mode must keep broken text very low (got $fallbackBroken)", fallbackBroken <= 2)
    }

    @Test fun benchmarkLatencyWith10_100_500Terms() {
        val enVocab = buildList {
            addAll(listOf("rig 2", "Kubernetes", "Tailscale", "WireGuard", "Postgres", "Grafana", "Prometheus", "Ansible", "Redis", "Nginx"))
            var idx = 1
            while (size < 500) {
                add("Project${idx}Alpha")
                if (size < 500) add("node $idx")
                idx++
            }
        }
        val frVocab = buildList {
            addAll(listOf("Maëlys", "François", "Thibault", "Stéphane", "Raphaël", "Benoît", "Guillaume", "Chloé", "Jérôme", "poste 2"))
            var idx = 1
            while (size < 500) {
                add("Projet${idx}Beta")
                if (size < 500) add("ligne $idx")
                idx++
            }
        }
        val enSentence = "Please deploy the updated cooper netties cluster on rake 2 and check grafna logs before lunch today."
        val frSentence = "Bonjour fransoa, peux-tu appeler maelis et tibo pour vérifier poste deux avant demain matin."

        // Warm JIT
        repeat(50) {
            VocabularySoundMatch.apply(enVocab.take(10), enSentence, "en", enFreq)
            VocabularySoundMatch.apply(frVocab.take(10), frSentence, "fr", frFreq)
        }

        println("=== LATENCY BENCHMARK (ms per dictation) ===")
        for (n in listOf(10, 100, 500)) {
            val enTerms = enVocab.take(n)
            val frTerms = frVocab.take(n)
            val enIdx = VocabularySoundMatch.compile(enTerms, "en", enFreq)
            val frIdx = VocabularySoundMatch.compile(frTerms, "fr", frFreq)

            val iters = 200
            val enWarmStart = System.nanoTime()
            repeat(iters) { VocabularySoundMatch.apply(enIdx, enSentence) }
            val enWarmMs = (System.nanoTime() - enWarmStart) / 1e6 / iters

            val frWarmStart = System.nanoTime()
            repeat(iters) { VocabularySoundMatch.apply(frIdx, frSentence) }
            val frWarmMs = (System.nanoTime() - frWarmStart) / 1e6 / iters

            val coldIters = 20
            val enColdStart = System.nanoTime()
            repeat(coldIters) {
                val idx = VocabularySoundMatch.compile(enTerms, "en", enFreq)
                VocabularySoundMatch.apply(idx, enSentence)
            }
            val enColdMs = (System.nanoTime() - enColdStart) / 1e6 / coldIters

            val frColdStart = System.nanoTime()
            repeat(coldIters) {
                val idx = VocabularySoundMatch.compile(frTerms, "fr", frFreq)
                VocabularySoundMatch.apply(idx, frSentence)
            }
            val frColdMs = (System.nanoTime() - frColdStart) / 1e6 / coldIters

            println("n=%3d | EN warm=%.3f ms cold=%.3f ms | FR warm=%.3f ms cold=%.3f ms".format(n, enWarmMs, enColdMs, frWarmMs, frColdMs))
            assertTrue("EN warm latency with $n terms too slow: $enWarmMs ms", enWarmMs < 10.0)
            assertTrue("FR warm latency with $n terms too slow: $frWarmMs ms", frWarmMs < 10.0)
        }
    }

    @Test fun edgeCasesPreservesPossessivesPunctuationUrlsAndSkipsTies() {
        VocabularySoundMatch.frequencyProvider = { if (it == "fr") frFreq else enFreq }

        assertEquals("Ask Maëlys's team.", SpokenText.format("ask maelis's team",
            SpeechOptions(Style.Polished, DictationLanguage.French, false, false, vocabulary = listOf("Maëlys"))))

        // Exact listed spelling ("rig 2", lowercase) is preserved even at a sentence start (VocabularySpelling rule).
        assertEquals("rig 2, rig 2.", SpokenText.format("rake 2, rig to",
            SpeechOptions(Style.Polished, DictationLanguage.English, false, false, vocabulary = listOf("rig 2"))))

        // URLs and emails must never be rewritten.
        val url = "visit https://example.com/maelis or email maelis@example.com"
        assertEquals(url, VocabularySoundMatch.apply(listOf("Maëlys"), url, "fr", frFreq))

        // Translation mode skips sound matching.
        val translated = SpokenText.format("ask maelis",
            SpeechOptions(Style.Verbatim, DictationLanguage.English, false, translate = true, vocabulary = listOf("Maëlys")))
        assertEquals("ask maelis", translated)

        // Two equally close vocabulary terms tie -> leave text unchanged.
        val tied = VocabularySoundMatch.apply(listOf("Kaelor", "Kelor"), "call kaylor now", "en", enFreq)
        assertEquals("call kaylor now", tied)

        // Possessive with curly apostrophe.
        assertEquals("Kubernetes’s API", VocabularySoundMatch.apply(listOf("Kubernetes"), "cubernetis’s API", "en", enFreq))
    }

    @Test fun soundKeyRules() {
        assertEquals("maelys", SoundKey.fold("Maëlys"))
        assertEquals("fransois", SoundKey.fold("François"))
        assertEquals("soeur", SoundKey.fold("sœur"))
        assertEquals("aegir", SoundKey.fold("Ægir"))
        assertEquals(SoundKey.encode("rig", "en").coarse, SoundKey.encode("rake", "en").coarse)
        assertEquals(SoundKey.encode("Kubernetes", "en").coarse, SoundKey.encode("coopernetties", "en").coarse)
        assertEquals(SoundKey.encode("Maëlys", "fr").fine, SoundKey.encode("maelis", "fr").fine)
        assertEquals(SoundKey.encode("Stéphane", "fr").fine, SoundKey.encode("stefane", "fr").fine)
        assertEquals(SoundKey.encode("Thibault", "fr").fine, SoundKey.encode("tibo", "fr").fine)
        assertTrue(SoundKey.compatibleStart(SoundKey.encode("rig", "en"), SoundKey.encode("rake", "en")))
        assertFalse(SoundKey.compatibleStart(SoundKey.encode("rig", "en"), SoundKey.encode("take", "en")))
    }

    @Test fun printSampleModelCosts() {
        val enWords = listOf("the", "to", "for", "cloud", "doctor", "rake", "rig", "plan", "back", "cooper", "netties",
            "maelis", "cubernetis", "doker", "grafna", "reddis", "tale", "scale", "post", "gres", "engine", "super", "nice")
        val frWords = listOf("de", "poste", "deux", "docteur", "beau", "maison", "maelis", "maylis", "fransoa", "tibo",
            "stefane", "bordo", "tuluz", "san", "malo", "kloe", "jerom", "elodi", "seline")
        println("EN costs:")
        for (w in enWords) println("  $w: uni=${enFreq.unigramCost(w)} known=${enFreq.isKnown(w)}")
        println("EN pairs: (plan,for)=${enFreq.pairCost("plan", "for")} (rig,to)=${enFreq.pairCost("rig", "to")} " +
            "(go,back)=${enFreq.pairCost("go", "back")} (to,now)=${enFreq.pairCost("to", "now")} " +
            "(for,tomorrow)=${enFreq.pairCost("for", "tomorrow")} (for,dinner)=${enFreq.pairCost("for", "dinner")} " +
            "(post,grace)=${enFreq.pairCost("post", "grace")} (super,nice)=${enFreq.pairCost("super", "nice")} " +
            "(tale,scale)=${enFreq.pairCost("tale", "scale")} (the,cloud)=${enFreq.pairCost("the", "cloud")} " +
            "(on,rake)=${enFreq.pairCost("on", "rake")} (to,logs)=${enFreq.pairCost("to", "logs")}")
        println("FR costs:")
        for (w in frWords) println("  $w: uni=${frFreq.unigramCost(w)} known=${frFreq.isKnown(w)}")
    }

    /** The 40-word vocabulary of the independent damage check on ordinary public sentences. */
    private val damageCheckVocab = listOf(
        "Claude", "Devin", "Hox", "Mox", "Gemini", "Mistral", "Kubernetes", "Docker", "Vercel", "Figma",
        "Grenoble", "Élodie", "Maëlys", "Thibault", "Loïc", "Anaïs", "Gaëlle", "Nginx", "Python", "Linear",
        "Notion", "Slack", "Raycast", "GPT 5", "Poste 2", "rig 2", "Hugging Face", "PyTorch", "Supabase",
        "Tailscale", "Cloudflare", "Obsidian", "Syncthing", "OpenCode", "Postgres", "Saint-Malo", "Léa",
        "Théo", "Marc", "Antoine",
    )

    /** Ordinary sentences that must never be rewritten: every damage example found by the
     * independent check, plus other ordinary EN/FR sentences (invented or public). */
    private val ordinarySentences = listOf(
        // --- the damage examples (text -> wrong result found by the independent check) ---
        "en" to "she moved from yoga postures to meditation now",
        "fr" to "des statues géantes érigées en l'honneur des pharaons décédés",
        "fr" to "on réserve que la station possède deux radios",
        "en" to "they married after some time in this solace and satisfaction",
        "en" to "i will not find my brother peyton wanting in civility",
        "en" to "a creature who has all her past to reproach herself with",
        "fr" to "merger lorsqu'un manager devient le chef du service",
        "fr" to "elle se réunit et devint un corps solide",
        "en" to "uh something like uh the same thing that computers use",
        "en" to "sound and saw the black mark jerk forward an inch",
        "fr" to "ils jetaient de l'eau par la gueule",
        // --- other ordinary EN sentences ---
        "en" to "the cloud is grey this morning",
        "en" to "she paid for lunch with her card",
        "en" to "we made a plan for dinner tonight",
        "en" to "go back 2 minutes and wait",
        "en" to "take 2 steps forward please",
        "en" to "the team won the game last night",
        "en" to "she ate breakfast at seven",
        "en" to "he will mark the papers tomorrow",
        "en" to "the mark of a good leader is patience",
        "en" to "his past to forget is quite long",
        "en" to "she found solace in music after the loss",
        "en" to "in this solace he found peace",
        "en" to "the same thing happened yesterday",
        "en" to "this thing is broken",
        "en" to "my brother is coming to dinner",
        "en" to "the doctor will see you now",
        "en" to "she reads a book every night",
        "en" to "he drives to work every morning",
        "en" to "the rain stopped an hour ago",
        "en" to "please close the window before leaving",
        "en" to "we need to talk about the budget",
        "en" to "i want to go home now",
        "en" to "the meeting starts at nine tomorrow",
        "en" to "we need to rig the boat before sailing",
        // --- other ordinary FR sentences ---
        "fr" to "le chat dort sur le tapis",
        "fr" to "elle aime la musique classique",
        "fr" to "il fait beau demain matin",
        "fr" to "nous allons à la plage dimanche",
        "fr" to "je mange du pain avec du fromage",
        "fr" to "le ciel est gris ce matin",
        "fr" to "elle lit un livre interessant",
        "fr" to "bonjour tout le monde",
        "fr" to "il parle français couramment",
        "fr" to "merci beaucoup pour ton aide",
        "fr" to "la station de métro est bondée",
        "fr" to "elle possède deux vélos rouges",
        "fr" to "il devient médecin l'année prochaine",
        "fr" to "la gueule du loup est grande",
        "fr" to "l'honneur de la famille est intact",
        "fr" to "qu'il vienne me voir demain",
        "fr" to "j'habite dans le sud depuis deux ans",
        "fr" to "demande à thomas de passer",
        "fr" to "on se retrouve à midi devant la gare",
        "fr" to "les enfants jouent dans le jardin",
        "fr" to "c'est une belle maison avec un jardin",
        "fr" to "n'oublie pas tes clés en partant",
        "fr" to "s'il pleut nous resterons à la maison",
        "fr" to "l'eau de la source est froide",
        "fr" to "le poste de travail est au fond du couloir",
        "fr" to "nous avons deux chiens et un chat",
        "fr" to "je prends la ligne quatre ce soir",
    )

    @Test fun ordinarySentencesStayUnchangedWith40WordVocabulary() {
        assertTrue("expected the damage examples plus at least 40 other sentences",
            ordinarySentences.size >= 51)
        var runs = 0
        for ((lang, sentence) in ordinarySentences) {
            val freq = if (lang == "fr") frFreq else enFreq
            for (text in listOf(sentence, sentence.lowercase())) {
                // Same pipeline as the independent check: exact spelling first, then sound match,
                // with frequencies and in the fallback without them.
                val before = VocabularySpelling.apply(damageCheckVocab, text)
                for (frequency in listOf<WordFrequency?>(freq, null)) {
                    val out = VocabularySoundMatch.apply(damageCheckVocab, before, lang, frequency)
                    assertEquals("[$lang ${if (frequency == null) "fallback" else "freq"}] '$text'",
                        before, out)
                    runs++
                }
            }
        }
        println("ordinary sentences unchanged: $runs runs over ${ordinarySentences.size} sentences")
    }

    /** Positive control: the repairs that must keep working with the 40-word vocabulary. */
    @Test fun keepWorkingRepairsWith40WordVocabulary() {
        val freqFixes = listOf(
            Triple("en", "deploy to cooper netties", "deploy to Kubernetes"),
            Triple("en", "open engine x on the server", "open Nginx on the server"),
            Triple("en", "we deploy with versel", "we deploy with Vercel"),
            Triple("en", "the mock up is in figmah", "the mock up is in Figma"),
            Triple("en", "store it in post gres", "store it in Postgres"),
            Triple("en", "connect with tail scale", "connect with Tailscale"),
            Triple("en", "put it behind cloud flare", "put it behind Cloudflare"),
            Triple("en", "my notes are in obsidien", "my notes are in Obsidian"),
            Triple("en", "train it with pie torch", "train it with PyTorch"),
            Triple("en", "run open code again", "run OpenCode again"),
            Triple("en", "ask gemminy about it", "ask Gemini about it"),
            Triple("en", "launch ray cast please", "launch Raycast please"),
            Triple("en", "restart rake 2 now", "restart rig 2 now"),
            Triple("en", "turn on rig to", "turn on rig 2"),
            Triple("fr", "je mange avec elodi ce soir", "je mange avec Élodie ce soir"),
            Triple("fr", "on appelle maelis demain", "on appelle Maëlys demain"),
            Triple("fr", "tibo arrive à midi", "Thibault arrive à midi"),
            Triple("fr", "je vais au poste deux", "je vais au Poste 2"),
            Triple("fr", "on part à san malo", "on part à Saint-Malo"),
            Triple("fr", "le train pour grenobe", "le train pour Grenoble"),
            Triple("fr", "relance dockeur", "relance Docker"),
        )
        for ((lang, input, expected) in freqFixes) {
            val freq = if (lang == "fr") frFreq else enFreq
            val before = VocabularySpelling.apply(damageCheckVocab, input)
            assertEquals("[$lang freq] '$input'", expected,
                VocabularySoundMatch.apply(damageCheckVocab, before, lang, freq))
        }
        // Without frequencies only multi-word and number-anchored repairs remain (single words
        // are never rewritten without a language model).
        val fallbackFixes = listOf(
            Triple("en", "deploy to cooper netties", "deploy to Kubernetes"),
            Triple("en", "open engine x on the server", "open Nginx on the server"),
            Triple("en", "store it in post gres", "store it in Postgres"),
            Triple("en", "connect with tail scale", "connect with Tailscale"),
            Triple("en", "put it behind cloud flare", "put it behind Cloudflare"),
            Triple("en", "train it with pie torch", "train it with PyTorch"),
            Triple("en", "run open code again", "run OpenCode again"),
            Triple("en", "launch ray cast please", "launch Raycast please"),
            Triple("en", "restart rake 2 now", "restart rig 2 now"),
            Triple("en", "turn on rig to", "turn on rig 2"),
            Triple("fr", "je vais au poste deux", "je vais au Poste 2"),
            Triple("fr", "on part à san malo", "on part à Saint-Malo"),
        )
        for ((lang, input, expected) in fallbackFixes) {
            val before = VocabularySpelling.apply(damageCheckVocab, input)
            assertEquals("[$lang fallback] '$input'", expected,
                VocabularySoundMatch.apply(damageCheckVocab, before, lang, null))
        }
    }

}
