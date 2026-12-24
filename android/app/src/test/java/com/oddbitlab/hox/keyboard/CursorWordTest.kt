package com.oddbitlab.hox.keyboard

import android.text.InputType
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.LateAsk
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.LateJudge
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TypingPreferences
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cursor put back at the end of a word already in the text ("‸" in these texts): the strip offers its correction and
 * words like it, and only a tap on one changes the text. */
class CursorWordTest {
    private fun at(text: String, lang: Spoken = Spoken.English, inputType: Int = KeysHarness.MESSAGE,
                   prefs: TypingPreferences = TypingPreferences(KeysPrefs()).apply { localCurrency = false },
                   fixer: LateFixer? = null): KeysHarness {
        val plain = text.replace("‸", "")
        // The field opens with its cursor before the text's first letter, as a tap elsewhere would leave it.
        val h = KeysHarness(lang, inputType, initial = plain, cursor = 0, prefs = prefs, fixer = fixer)
        h.moveTo(text.indexOf('‸'))
        return h
    }
    private val KeysHarness.marked get() = StringBuilder(text).insert(editor.start, "‸").toString()
    private val KeysHarness.words get() = offers(Suggestion.Kind.Word)
    private fun KeysHarness.assertOffers(typed: String, first: String) {
        assertEquals("$offered", listOf(typed, first), offered.take(2))
        assertEquals(Suggestion.Kind.Typed, slots[0].kind)
        assertTrue("$slots", slots.drop(1).all { it.kind == Suggestion.Kind.Word } && slots.size <= 3)
    }

    @Test fun aMisspeltWordGetsItsCorrectionFirst() {
        for ((text, typed, first) in listOf(
            Triple("is this yoyr‸ book", "yoyr", "your"), Triple("I recieve‸ it", "recieve", "receive"), Triple("see teh‸", "teh", "the"),
            Triple("becuase‸ of it", "becuase", "because"), Triple("dont‸ go", "dont", "don't"), Triple("a well-knwon‸ man", "knwon", "known")))
            at(text).assertOffers(typed, first)
        for ((text, typed, first) in listOf(
            Triple("je mamge‸ une pomme", "mamge", "mange"), Triple("une ecole‸", "ecole", "école"), Triple("bonjuor‸ tout", "bonjuor", "bonjour"),
            Triple("l'hpmme‸ est", "hpmme", "homme"), Triple("éleve‸ du", "éleve", "élevé")))
            at(text, Spoken.French).assertOffers(typed, first)
    }

    @Test fun aRealWordGetsWordsLikeItAndNeverJunk() {
        at("I came form‸ work").assertOffers("form", "from")
        at("over their‸ now").assertOffers("their", "there")
        at("I want to by‸ some").assertOffers("by", "buy")
        at("il a manger‸ hier", Spoken.French).assertOffers("manger", "mangé")
        at("ou‸ est", Spoken.French).assertOffers("ou", "où")
        val rare = listOf("nexuses", "timorous", "finite", "maisonneuve", "àdire", "computerized", "parishes")
        for (h in listOf(at("becuase‸ of"), at("tomorow‸"), at("computer‸"), at("Paris‸ is"), at("maison‸ est", Spoken.French), at("à‸ la", Spoken.French)))
            assertTrue("${h.offered}", h.words.none { it.lowercase() in rare })
    }

    @Test fun aPickReplacesTheWordAndNothingElse() {
        for ((lang, before, after) in listOf(
            Triple(Spoken.English, "is this yoyr‸ book", "is this your‸ book"), Triple(Spoken.English, "yoyr‸", "your‸"),
            Triple(Spoken.English, "see teh‸, then", "see the‸, then"), Triple(Spoken.English, "(teh‸) x", "(the‸) x"),
            Triple(Spoken.English, "teh‸\nnext", "the‸\nnext"), Triple(Spoken.English, "teh‸  dog", "the‸  dog"),
            Triple(Spoken.English, "Yoyr‸ book", "Your‸ book"), Triple(Spoken.English, "is YOYR‸ book", "is YOUR‸ book"),
            Triple(Spoken.English, "dont‸ go", "don't‸ go"), Triple(Spoken.French, "l'hpmme‸ est", "l'homme‸ est"),
            Triple(Spoken.French, "une ecole‸.", "une école‸."), Triple(Spoken.French, "Bonjuor‸ !", "Bonjour‸ !"))) {
            val h = at(before, lang)
            h.engine.pickSuggestion(h.words.first())
            assertEquals(after, h.marked)
            assertFalse(h.engine.canUndoAutocorrection)
        }
    }

    @Test fun afterAPickTheNextWordGetsOneSpaceAndAMarkNone() {
        val h = at("see teh‸"); h.engine.pickSuggestion("the")
        h.tap("dog"); assertEquals("see the dog", h.text)
        val spaced = at("see teh‸"); spaced.engine.pickSuggestion("the")
        spaced.space(); assertEquals("see the ", spaced.text)
        val mark = at("see teh‸"); mark.engine.pickSuggestion("the")
        mark.engine.type("."); assertEquals("see the.", mark.text)
    }

    @Test fun typingThereGoesOnAsBefore() {
        for ((lang, text) in listOf(Spoken.English to "is this yoyr‸ book", Spoken.English to "came form‸ work", Spoken.French to "une ecole‸ x")) {
            val rest = text.substringAfter('‸'); val left = text.substringBefore('‸')
            val space = at(text, lang); space.space(); assertEquals("$left ‸$rest", space.marked)
            val mark = at(text, lang); mark.engine.type(","); assertEquals("$left,‸$rest", mark.marked)
            val letter = at(text, lang); letter.tap("s"); assertEquals("${left}s‸$rest", letter.marked)
            val delete = at(text, lang); delete.engine.delete(); assertEquals("${left.dropLast(1)}‸$rest", delete.marked)
        }
    }

    // Inside a word that has something better: CursorInsideWordTest.
    @Test fun insideARightWordAndRightAfterAnElisionNothingElseIsOffered() {
        for (text in listOf("l'‸hpmme", "do‸n't", "don'‸t"))
            assertTrue(text, at(text, if (text.startsWith("l'")) Spoken.French else Spoken.English).let { it.words.isEmpty() && it.offers(Suggestion.Kind.Fix).isEmpty() })
    }

    @Test fun wordsThatAreNotOfferedForStayThatWay() {
        for (text in listOf("me@teh‸ x", "@teh‸ x", "www.teh‸ x", "a/teh‸ x", "x86teh‸ x", "teh‸@home", "teh‸/x", "teh‸_x", "12‸ x"))
            assertTrue(text, at(text).words.isEmpty())
        // An address or file name goes on after the cursor: what the strip had there, never the correction.
        for (text in listOf("teh‸.com", "teh‸.txt")) assertFalse(text, "the" == at(text).offered.getOrNull(1) && at(text).offered[0] == "teh")
        val password = KeysHarness(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, initial = "teh ", cursor = 0)
        password.editor.reads = 0
        password.moveTo(3)
        assertTrue(password.offered.isEmpty()); assertEquals(0, password.editor.reads)
        for (variation in listOf(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
            assertFalse(at("yoyr‸ x", inputType = InputType.TYPE_CLASS_TEXT or variation).offered.contains("your"))
        val selected = at("is teh‸ x"); selected.moveTo(3, 6)
        assertTrue(selected.offered.isEmpty())
        val symbols = KeysHarness(initial = "is teh x", cursor = 0); symbols.engine.mode(); symbols.moveTo(6)
        assertTrue(symbols.offered.isEmpty())
        val search = KeysHarness(initial = "is teh x", cursor = 0)
        search.engine.searchEmoji(EmojiQuery(changed = {}, done = {})); search.moveTo(6)
        assertTrue(search.offered.isEmpty())
    }

    @Test fun movingOnLeavesNoStripBehind() {
        val h = at("teh‸ yoyr recieve teh")
        h.assertOffers("teh", "the")
        h.moveTo(8); h.assertOffers("yoyr", "your")
        h.moveTo(16); h.assertOffers("recieve", "receive")
        h.moveTo(20); h.assertOffers("teh", "the")
        h.moveTo(18); h.assertOffers("teh", "the")
        h.moveTo(3); h.assertOffers("teh", "the")
        h.engine.pickSuggestion("the")
        assertEquals("the‸ yoyr recieve teh", h.marked)
        // The same letters at the start of a longer word are another word.
        val same = at("teh‸ tehran"); same.moveTo(7)
        assertEquals("tehran", same.offered.first()); assertFalse("${same.offered}", "the" in same.offered)
    }

    @Test fun textThatChangedSinceIsLeftAlone() {
        val gone = at("is teh‸ x")
        gone.editor.text.replace(3, 6, "abc"); gone.engine.pickSuggestion("the")
        assertEquals("is abc x", gone.text)
        val grown = at("is teh‸ x")
        grown.editor.text.insert(6, "ran"); grown.engine.pickSuggestion("the")
        assertEquals("is tehran x", grown.text)
        val led = at("is teh‸ x")
        led.editor.text.insert(3, "a"); led.editor.start = 7; led.editor.end = 7; led.engine.pickSuggestion("the")
        assertEquals("is ateh x", led.text)
    }

    @Test fun anEditorThatDoesNotSayWhatFollowsKeepsTheOldStrip() {
        val h = KeysHarness(initial = "is yoyr book", cursor = 0)
        h.editor.afterUnknown = true
        h.moveTo(7)
        assertFalse("${h.offered}", "your" in h.offered)
        assertEquals("is yoyr book", h.text)
    }

    @Test fun aPickLeavesLaterCorrectionsAsTheyWere() {
        val prefs = TypingPreferences(KeysPrefs()).apply { localCurrency = false }
        at("is yoyr‸ book", prefs = prefs).engine.pickSuggestion("your")
        assertFalse(prefs.blocked("en", "yoyr", "your"))
        val typed = KeysHarness(prefs = prefs, initial = "is ", cursor = 3)
        typed.tap("yoyr "); assertEquals("is your ", typed.text)
    }

    private class Judge(val answer: (LateAsk) -> String) : LateJudge {
        override val extra = emptyMap<String, Map<String, List<String>>>()
        val asked = ArrayList<LateAsk>()
        override fun decide(ask: LateAsk): String { asked += ask; return answer(ask) }
        override fun forget() {}
        override fun close() {}
    }
    private fun fixer(judge: LateJudge, waiting: ArrayDeque<Runnable>) = LateFixer(load = { judge }, background = Executor { waiting.addLast(it) },
        main = Executor { it.run() }, later = { _, _ -> }, clock = { 0L }).also { it.warm() }
    private fun ArrayDeque<Runnable>.run() { while (isNotEmpty()) removeFirst().run() }

    @Test fun theLateModelsChoiceComesFirstOnceItIsThere() {
        val tasks = ArrayDeque<Runnable>()
        val judge = Judge { ask -> if (ask.word == "form") "for" else ask.candidates[0].word }
        val h = KeysHarness(initial = "I came form work", cursor = 0, fixer = fixer(judge, tasks))
        tasks.run()
        h.moveTo(11)
        h.assertOffers("form", "from")
        tasks.run()
        assertEquals(listOf("form", "for", "from"), h.offered)
        assertEquals("I came " to "work", judge.asked.single().let { it.left to it.next })
        assertEquals("a strip never changes the text", "I came form work", h.text)
        h.engine.pickSuggestion("for")
        assertEquals("I came for‸ work", h.marked)
    }

    @Test fun aLateAnswerForAWordTheCursorLeftIsDropped() {
        for (leave in listOf<KeysHarness.() -> Unit>({ moveTo(3) }, { space() }, { tap("s") }, { engine.delete() }, { engine.pickSuggestion("from") })) {
            val tasks = ArrayDeque<Runnable>()
            val h = KeysHarness(initial = "I came form work", cursor = 0, fixer = fixer(Judge { if (it.word == "form") "for" else it.candidates[0].word }, tasks))
            tasks.run()
            h.moveTo(11); h.leave()
            val text = h.text; val strip = h.offered
            tasks.run()
            assertEquals(text, h.text); assertEquals(strip, h.offered)
        }
    }

    @Test fun aWordWithNothingBeforeItIsNotAskedAbout() {
        val tasks = ArrayDeque<Runnable>(); val judge = Judge { it.candidates[0].word }
        val h = KeysHarness(initial = "form work", cursor = 0, fixer = fixer(judge, tasks))
        tasks.run(); h.moveTo(4); tasks.run()
        assertTrue(judge.asked.isEmpty())
    }

    /** What the strip really offers, for the report. */
    @Test fun examples() {
        for (text in listOf("is this yoyr‸ book", "I recieve‸ it", "I came form‸ work", "over their‸ now", "tomorow‸", "YOYR‸ book", "Paris‸ is",
            "computer‸", "becuase‸ of", "say hello‸ now", "xqzt‸ a", "the house‸ is")) println("EXAMPLE en $text -> ${at(text).offered}")
        for (text in listOf("je mamge‸ une", "l'hpmme‸ est", "une ecole‸", "il a manger‸ hier", "il ces‸ fait", "c'est tres‸ bien", "maison‸ est",
            "à‸ la", "merci‸", "les enfant‸ sont")) println("EXAMPLE fr $text -> ${at(text, Spoken.French).offered}")
    }
}
