package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** What the late-correction model is asked, and what it may choose among: the kinds of words only [LateSearch.forModel]
 * looks at. Without a model ([LateSearch.narrow]) none of these words is a question. Only the tests that read the
 * model's own answers need its files, and run with -PhoxFixerDir. */
class LateModelSearchTest {
    private val models = HashMap<String, TypingModel>()
    private fun model(lang: String) =
        models.getOrPut(lang) { TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang) }

    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    /** Types [text] with a tap in the middle of every key and returns the questions its spaces and marks ask, or with
     * [closing] those the marks ask about the word right before them. */
    private fun questions(text: String, lang: String, search: LateSearch? = LateSearch.forModel(emptyMap()),
                          personal: List<String> = emptyList(), second: String? = null, closing: Boolean = false): List<LateQuestion> {
        val decoder = SpatialDecoder(model(lang))
        if (personal.isNotEmpty()) decoder.personal = PersonalWords(decoder.model, personal, emptyMap())
        val grid = layout(lang)
        val w = TypingWord(decoder, spatial = true)
        w.lateCorrection = true
        w.modelSearch = search
        if (second != null) w.otherKnows = { model(second).index(it) >= 0 || model(second).known(it) }
        val out = StringBuilder()
        val asked = ArrayList<LateQuestion>()
        fun finish(ending: Char) {
            val fix = if (ending == ' ') w.finish(' ', KeyPoint(183.93, 234.5), grid) else w.finish(ending)
            if (fix != null) { out.setLength(out.length - fix.original.length); out.append(fix.replacement) }
            (if (closing) w.last else w.question)?.let { asked += it }
        }
        for (c in text) {
            if (c.isLetter()) {
                if (w.token.isEmpty()) w.reset(out.toString())
                if (w.startsWord(out.toString()) || w.token.isNotEmpty()) {
                    val p = if (c.code < 128) grid.centres[c.lowercaseChar()] else null
                    if (p != null) w.letter(c.toString(), p.x, p.y, grid) else w.explicit(c.toString())
                }
                out.append(c)
            } else {
                if (w.token.isNotEmpty() && (c == ' ' || TypingWord.endsWord(c))) finish(c)
                out.append(c); w.reset()
            }
        }
        return asked
    }

    private fun about(word: String, text: String, lang: String, search: LateSearch? = LateSearch.forModel(emptyMap()),
                      personal: List<String> = emptyList(), second: String? = null): LateQuestion? =
        questions(text, lang, search, personal, second).lastOrNull { it.previous.equals(word, ignoreCase = true) }

    @Test fun aWordNoListKnowsIsAskedAbout() {
        val ask = about("onbaording", "the onbaording went ", "en")!!.ask
        val typed = ask.candidates[0]
        assertEquals("onbaording", typed.word)
        assertTrue(ask.careful)
        // The training's cost for a word outside the list: 12 beside each neighbour, times the language weight.
        assertEquals(1.5 * 24.0, typed.lm, 1e-9)
        assertFalse(typed.hasNextPair)
        assertEquals(0.0, typed.nextDelta, 0.0)
        val meant = ask.candidates.single { it.word == "onboarding" }
        val m = model("en")
        assertEquals(12.0 - m.languageCost(m.index("onboarding"), m.index("went")), meant.nextDelta, 1.01)
        assertEquals(1.25 * 24.0, about("permanance", "la permanance de ", "fr")!!.ask.candidates[0].lm, 1e-9)
    }

    @Test fun aKnownWordKeepsTheOrdinaryMargin() {
        assertFalse(about("form", "I came form work ", "en")!!.ask.careful)
    }

    @Test fun withoutTheModelAnUnknownWordIsNoQuestionAndStays() {
        assertNull(about("onbaording", "the onbaording went ", "en", search = null))
        assertNull(about("onbaording", "the onbaording went ", "en", search = LateSearch.narrow()))
    }

    @Test fun unknownWordsThatAreMeantAreNeverAskedAbout() {
        // a name mid-sentence, capitals inside, all capitals, two letters
        assertNull(about("Onbaording", "the Onbaording went ", "en"))
        assertNull(about("onBaording", "the onBaording went ", "en"))
        assertNull(about("ONBAORDING", "the ONBAORDING went ", "en"))
        assertNull(about("zq", "the zq went ", "en"))
        // your own word, the keep list, slang
        assertNull(about("onbaording", "the onbaording went ", "en", personal = listOf("onbaording")))
        assertTrue(questions("jvais bien ", "fr").isEmpty())
        assertTrue(questions("that prolly works ", "en").none { it.previous == "prolly" })
        // a word of the second typing language
        assertTrue(!model("en").known("mercredi") && model("en").index("mercredi") < 0)
        assertNull(about("mercredi", "the mercredi went ", "en", second = "fr"))
    }

    @Test fun addressesAndHandlesAreNeverAskedAbout() {
        for (text in listOf("see www.onbaording.com went ", "mail me@onbaording.com went ", "the @onbaording went ",
                "the #onbaording went ", "the onbaording2 went ", "the /onbaording went "))
            assertTrue(text, questions(text, "en").none { "onbaording" in it.previous })
    }

    @Test fun onlyUnknownAndRareWordsMayBeSeveral() {
        assertEquals("szzyou", about("szzyou", "I will szzyou tomorrow ", "en")!!.ask.glued!!.word)
        for ((lang, text) in listOf("en" to "I came today with every form and house of mine ", "en" to "see the everyday life of ",
                "fr" to "bonjour je suis plutôt content de la maison ", "en" to "I came form work "))
            for (q in questions(text, lang)) {
                val word = q.ask.word.lowercase()
                if (word in setOf("today", "every", "form", "house", "bonjour", "plutôt", "suis", "maison", "came"))
                    assertNull(word, q.ask.glued)
            }
        assertTrue(questions("the szzyou went ", "en", LateSearch.narrow()).isEmpty())
    }

    @Test fun meantWordsAreNeverReadAsSeveral() {
        for (text in listOf("the Headspace went ", "see www.szzyou.com went ", "mail me@szzyou.com went ", "the @szzyou went ",
                "the szzyou2 went ", "the SZZYOU went "))
            assertTrue(text, questions(text, "en").none { it.ask.glued != null && it.ask.word.lowercase().let { w -> "szzyou" in w || "headspace" in w } })
        assertNull(about("szzyou", "the szzyou went ", "en", personal = listOf("szzyou")))
    }

    @Test fun theWordsOfASplitTakeTheirOwnCapitals() {
        val question = about("szzyou", "I will szzyou tomorrow ", "en")!!
        assertEquals("so I am", question.revisedBy("so i am"))
        assertEquals("so I'm", question.revisedBy("so i'm"))
        assertNull(question.revisedBy("szzyou"))
    }

    @Test fun aSlipBesideAHeldAccentIsAskedAbout() {
        val ask = about("pèrr", "mon pèrr est ", "fr")!!.ask
        assertTrue(ask.careful)
        assertTrue(LateSplits().complete(ask).candidates.any { it.word == "père" })
        // without the model a held accent is final, and so is one of a word the list has, or of your own
        assertNull(about("pèrr", "mon pèrr est ", "fr", LateSearch.narrow()))
        assertNull(about("pèrr", "mon pèrr est ", "fr", search = null))
        assertNull(about("père", "mon père est ", "fr"))
        assertNull(about("plutôt", "je suis plutôt content ", "fr"))
        assertNull(about("pèrr", "mon pèrr est ", "fr", personal = listOf("pèrr")))
        assertNull(about("Pèrr", "mon Pèrr est ", "fr"))
        // at a sentence's start it may be a name, never several words
        assertTrue(LateSplits().complete(about("Maëlys", "Maëlys est ", "fr")!!.ask).candidates.none { ' ' in it.word })
        // only French learned these slips
        assertNull(about("pèrr", "the pèrr went ", "en"))
    }

    @Test fun contractionsAreOfferedToTheModelAlone() {
        for ((word, meant, text) in listOf(Triple("your", "you're", "I think your right "), Triple("their", "they're", "I think their right "),
                Triple("were", "we're", "I think were going ")))
            assertTrue(word, about(word, text, "en")!!.ask.candidates.any { it.word == meant })
        for (text in listOf("I think your right ", "I think their right ", "I think were going ", "I think there coming "))
            for (q in questions(text, "en", LateSearch.narrow())) assertTrue(text, q.ask.candidates.drop(1).none { '\'' in it.word })
        // French has none of these
        assertTrue(LateWords.contractions("fr", "dont").isEmpty())
        // an apostrophe typed by hand is meant
        assertNull(about("you're", "I like you're house ", "en"))
    }

    @Test fun aContractionTakesItsOwnCapitals() {
        val question = LateQuestion(LateAsk("en", "I think ", "id", "like", listOf(LateCandidate("id", 0.0, 20.0, true, 0.0)), false), "id", "like", "like", null) { it.replace("i'd", "I'd") }
        assertEquals("I'd", question.revisedBy("i'd"))
    }

    @Test fun aSlipOfSlangMayBeSlang() {
        val splits = LateSplits()
        fun offered(word: String, text: String, lang: String) = splits.complete(about(word, text, lang)!!.ask).candidates.map { it.word }
        assertTrue(offered("bdw", "and bdw I ", "en").containsAll(listOf("btw", "by the way")))
        assertTrue("jvais" in offered("j'vas", "mais jvas bien ", "fr"))
        // the instant fix made it another word, the letters typed still tell
        assertTrue("tkt" in offered("tir", "mais tkr on ", "fr"))
        // slang itself is never asked about, nor is any of this without the model
        for (text in listOf("and btw I ", "idk what ")) assertTrue(text, questions(text, "en").none { it.previous in setOf("btw", "idk") })
        for (text in listOf("mais jvais bien ", "mais tkt on ", "ah mdr trop ")) assertTrue(text, questions(text, "fr").none { it.previous in setOf("jvais", "tkt", "mdr") })
        assertNull(about("bdw", "and bdw I ", "en", LateSearch.narrow()))
    }

    /** What the model of -PhoxFixerDir makes of every word of [text] it is asked about, the word before first. */
    private fun answers(text: String, lang: String, closing: Boolean = false): Map<String, String> {
        val dir = System.getProperty("hox.fixerDir")
        assumeTrue("needs -PhoxFixerDir", dir != null)
        val files = File(dir!!, FixerModel.FOLDER)
        val judge = FixerModel.load({ name ->
            RandomAccessFile(File(files, name), "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        }, { File(files, it).bufferedReader() })
        val splits = LateSplits()
        try {
            return questions(text, lang, LateSearch.forModel(judge.extra), closing = closing).associate {
                judge.forget()
                it.previous to (it.revisedBy(judge.decide(splits.complete(it.ask))) ?: it.previous)
            }
        } finally { judge.close() }
    }

    @Test fun theModelTakesGluedWordsApart() {
        assertEquals("see you", answers("I will szzyou tomorrow ", "en")["szzyou"])
        assertEquals("good day", answers("have a gooddzy my friend ", "en")["gooddzy"])
        assertEquals("tout le monde", answers("bonjour toutlemondz je suis là ", "fr")["toutlemondz"])
        assertEquals("s'il te plaît", answers("viens silteplait on t'attend ", "fr")["silteplait"])
    }

    @Test fun theModelTakesNoWordApartForOtherLetters() {
        for ((lang, text, word) in listOf(Triple("en", "there is a parcel for kellan on the porch ", "kellan"), Triple("en", "I made carbonara for dinner ", "carbonara"),
                Triple("fr", "je suis tombée sur un super podvast sur les astres ", "podvast"), Triple("fr", "mon passe navifo dans le métro ", "navifo")))
            assertEquals(word, answers(text, lang)[word])
        assertEquals("see you", answers("cant wait to szzyou soon ", "en")["szzyou"])
        assertEquals("by the way", answers("bythzway I am here ", "en").mapKeys { it.key.lowercase() }["bythzway"]?.lowercase())
    }

    @Test fun theModelReadsAccentsContractionsAndSlang() {
        assertEquals("père", answers("mon pèrr est là ", "fr")["pèrr"])
        assertEquals("soirée", answers("une soirér avec toi ", "fr")["soirér"])
        assertEquals("you're", answers("I think your gonna love it ", "en")["your"])
        assertEquals("btw", answers("and bdw I am here ", "en")["bdw"])
    }

    @Test fun theModelLeavesRightContractionsAndSlangAlone() {
        for ((lang, text) in listOf("en" to "I like your house a lot ", "en" to "they were going home ", "en" to "the dog wagged its tail again ",
                "en" to "she is ill today ", "en" to "show your id at the door ", "en" to "there is their house ",
                "fr" to "un café avec toi ", "fr" to "mais jvais bien merci ", "fr" to "je leur dis bonjour "))
            for ((word, answer) in answers(text, lang)) assertEquals(text, word, answer)
    }

    @Test fun theModelLeavesNamesAndWholeWordsAlone() {
        for ((lang, text) in listOf("en" to "Headspace is great today ", "en" to "I like Headspace a lot ", "en" to "Kellan is here ",
                "en" to "my everyday life is fine today ", "en" to "maybe everyone is into something ",
                "fr" to "bonjour je suis plutôt content ", "fr" to "Doctolib est en panne ", "fr" to "Maëlys est là aujourd'hui ", "fr" to "Loïck est là ", "fr" to "Anaëlle est là "))
            for ((word, answer) in answers(text, lang)) assertEquals(text, word, answer)
    }

    private fun ends(text: String, lang: String, search: LateSearch? = LateSearch.forModel(emptyMap()),
                     personal: List<String> = emptyList()) = questions(text, lang, search, personal, closing = true)

    @Test fun aMarkAsksAboutItsOwnWordWithNothingAfterIt() {
        for (mark in ".,!?;:") {
            val question = ends("I had a good meeitng$mark", "en").single()
            val ask = question.ask
            // the instant fix may have been first: whatever stands there is the word asked about
            assertEquals(question.previous.lowercase(), ask.candidates[0].word)
            assertEquals("", ask.next)
            assertEquals("I had a good ", ask.left)
            assertEquals("the word as typed, for Delete", "meeitng", question.token)
            assertTrue("no next word to go by", ask.careful)
            assertNull("the word pairs alone change nothing", question.stage1)
            assertTrue(ask.candidates.none { it.hasNextPair || it.nextDelta != 0.0 })
        }
        val unknown = ends("une grande fenêtrr.", "fr").single().ask
        assertEquals("only the side before counts", 1.25 * 12.0, unknown.candidates[0].lm, 1e-9)
        assertTrue(LateSplits().complete(unknown).candidates.any { it.word == "fenêtre" })
    }

    @Test fun aMarkNeverAsksAboutWhatIsNoWordToRead() {
        // a name, an abbreviation, slang, capitals, a word after a digit, a bracket or quote, a space
        for (text in listOf("I saw Onbaording.", "and so on etc.", "that is it tbh.", "that is ASPA.", "I like Headspace.", "write to a@form.",
                "see example.form.", "I came form)", "I came form\"", "I came form "))
            assertTrue(text, ends(text, "en").none { it.previous.equals(text.trimEnd { !it.isLetter() }.takeLastWhile { it.isLetter() }, true) })
        assertTrue(ends("oui jvais.", "fr").isEmpty())
        assertTrue("your own word", ends("the onbaording.", "en", personal = listOf("onbaording")).isEmpty())
        assertTrue("without the model", ends("I came form.", "en", search = null).isEmpty())
        assertTrue("without the model", ends("I came form.", "en", search = LateSearch.narrow()).isEmpty())
    }

    @Test fun theModelReadsTheLastWord() {
        assertEquals("père", answers("je vais voir mon pèrr.", "fr", closing = true)["pèrr"])
        assertEquals("fenêtre", answers("tu peux fermer la fenêtrr?", "fr", closing = true)["fenêtrr"])
    }

    @Test fun theModelLeavesRightLastWordsAlone() {
        for ((lang, text) in listOf("en" to "see you today.", "en" to "I do it everyday.", "en" to "please fill in the form.",
                "en" to "I like their house, it is over there!", "en" to "is it yours?", "en" to "I work from home.",
                "fr" to "bonjour!", "fr" to "oui plutôt.", "fr" to "il est là, je crois.", "fr" to "tu viens au café?", "fr" to "Maëlys!"))
            for ((word, answer) in answers(text, lang, closing = true)) assertEquals(text, word, answer)
    }
}
