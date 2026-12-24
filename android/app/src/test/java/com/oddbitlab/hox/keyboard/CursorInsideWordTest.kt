package com.oddbitlab.hox.keyboard

import android.text.InputType
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.LateAsk
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.LateJudge
import com.oddbitlab.hox.typing.Suggestion
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cursor put inside a word already in the text, or right before its first letter ("‸" in these texts): the strip
 * offers for the whole word what it offers at its end, and the keys go on as if it offered nothing. */
class CursorInsideWordTest {
    private fun at(text: String, lang: Spoken = Spoken.English, rereads: Boolean = true, inputType: Int = KeysHarness.MESSAGE,
                   fixer: LateFixer? = null): KeysHarness {
        val plain = text.replace("‸", ""); val place = text.indexOf('‸')
        // The cursor comes from the text's other end.
        val h = KeysHarness(lang, inputType, initial = plain, cursor = if (place == 0) plain.length else 0, fixer = fixer)
        h.rereads = rereads
        h.moveTo(place)
        return h
    }
    private val KeysHarness.marked get() = StringBuilder(text).insert(editor.start, "‸").toString()
    private fun KeysHarness.assertOffers(typed: String, first: String) {
        assertEquals("$marked $offered", listOf(typed, first), offered.take(2))
        assertEquals(Suggestion.Kind.Typed, slots[0].kind)
        assertTrue("$slots", slots.drop(1).all { it.kind == Suggestion.Kind.Word } && slots.size <= 3)
    }
    private class Case(val lang: Spoken, val before: String, val word: String, val after: String, val fixed: String, val from: Int = 0)
    private val cases = listOf(
        Case(Spoken.English, "I ", "recieve", " it", "receive"), Case(Spoken.English, "", "recieve", "", "receive"),
        Case(Spoken.English, "I ", "recieve", ", then", "receive"), Case(Spoken.English, "(", "recieve", ")", "receive"),
        Case(Spoken.English, "yes\n", "Recieve", "\nit", "Receive"), Case(Spoken.English, "I ", "RECIEVE", "!", "RECEIVE"),
        Case(Spoken.French, "je ", "mamge", " une pomme", "mange"), Case(Spoken.French, "", "Mamge", ".", "Mange"),
        Case(Spoken.French, "oui l'", "hpmme", " est", "homme", from = 1), Case(Spoken.French, "l’", "hpmme", ".", "homme", from = 1),
        Case(Spoken.French, "une ", "ecole", " x", "école"), Case(Spoken.French, "", "ecole", "", "école"))

    @Test fun everyPlaceInAWordOffersItsCorrectionAndAPickReplacesAllOfIt() {
        for (c in cases) for (i in c.from until c.word.length) {
            val h = at(c.before + c.word.take(i) + "‸" + c.word.drop(i) + c.after, c.lang)
            // "Mamge" alone may be "Marge" first; its correction is there too.
            assertEquals(c.word, h.offered.first()); assertTrue("${h.marked} ${h.offered}", c.fixed in h.offers(Suggestion.Kind.Word))
            if (c.word != "Mamge") h.assertOffers(c.word, c.fixed)
            assertEquals(at(c.before + c.word + "‸" + c.after, c.lang).offered, h.offered)
            assertEquals(c.before + c.word + c.after, h.text)
            h.editor.batches.clear()
            h.engine.pickSuggestion(c.fixed)
            assertEquals(c.before + c.fixed + "‸" + c.after, h.marked)
            assertEquals("one batch", listOf(h.text), h.editor.batches)
            assertEquals(h.editor.start, h.engine.cachedCaret)
            assertFalse(h.engine.canUndoAutocorrection)
        }
    }

    // These two were asserted empty until the owner asked for them.
    @Test fun aRightWordIsShownAsItStands() {
        for (place in listOf(4, 6)) {
            val h = KeysHarness(initial = "say hello now "); h.moveTo(place)
            assertEquals("hello", h.offered.first())
            assertTrue(h.offers(Suggestion.Kind.Fix).isEmpty() && h.offers(Suggestion.Kind.Next).isEmpty())
        }
        at("I came fo‸rm work").assertOffers("form", "from")
        at("il a man‸ger hier", Spoken.French).assertOffers("manger", "mangé")
    }

    @Test fun tappingTheWordItselfChangesNothing() {
        for (text in listOf("I rec‸ieve it", "I ‸recieve it")) {
            val h = at(text); val strip = h.offered; h.editor.batches.clear()
            h.engine.pickSuggestion("recieve")
            assertEquals(text, h.marked); assertEquals(strip, h.offered); assertTrue(h.editor.batches.isEmpty())
            h.tap("x"); assertEquals(text.replace("‸", "x‸"), h.marked)
        }
    }

    @Test fun afterAPickTheNextWordAndAMarkGoInAsAtTheEnd() {
        fun picked() = at("see t‸eh").also { it.engine.pickSuggestion("the") }
        picked().let { it.tap("dog"); assertEquals("see the dog", it.text) }
        picked().let { it.space(); assertEquals("see the ", it.text) }
        picked().let { it.engine.type("."); assertEquals("see the.", it.text) }
    }

    @Test fun everyKeyInsideTheWordDoesWhatItDidBefore() {
        val keys = listOf<Pair<String, KeysHarness.() -> Unit>>(
            "letter" to { tap("s") }, "letters and space" to { tap("se "); }, "space" to { space() }, "two spaces" to { tap("  ") },
            "mark" to { engine.type(",") }, "full stop" to { engine.type(".") }, "apostrophe" to { tap("'") }, "digit" to { engine.type("7") },
            "delete" to { engine.delete() }, "deletes" to { repeat(3) { engine.delete() } }, "delete and letter" to { engine.delete(); tap("a") },
            "enter" to { engine.enter() }, "symbols" to { engine.mode(); engine.type("?") }, "held" to { hold('e', "é") },
            "late report" to { tap("s"); report(); tap("t ") })
        for ((lang, text) in listOf(Spoken.English to "I rec‸ieve it", Spoken.English to "I ‸recieve it", Spoken.English to "‸teh dog",
                Spoken.French to "une ec‸ole x", Spoken.French to "oui l'hp‸mme", Spoken.French to "je m‸amge"))
            for ((name, act) in keys) {
                val now = at(text, lang); val then = at(text, lang, rereads = false)
                assertTrue(now.offered.isNotEmpty() && then.offered.isEmpty())
                now.act(); then.act()
                assertEquals("$text $name", then.marked, now.marked)
                assertEquals("$text $name", then.slots, now.slots)
                assertEquals("$text $name", then.engine.canUndoAutocorrection, now.engine.canUndoAutocorrection)
            }
    }

    @Test fun textThatChangedOnEitherSideIsLeftAlone() {
        for ((place, new) in listOf(2 to "a", 3 to "x", 6 to "x", 9 to "s", 10 to "y", 0 to "so ")) {
            val h = at("I rec‸ieve it")
            h.editor.text.insert(place, new)
            if (place < 5) { h.editor.start += new.length; h.editor.end = h.editor.start }
            val changed = h.marked
            h.engine.pickSuggestion("receive")
            assertEquals(changed, h.marked); assertTrue(h.offered.isEmpty())
        }
        val moved = at("I rec‸ieve it"); moved.editor.start = 3; moved.editor.end = 3
        moved.engine.pickSuggestion("receive"); assertEquals("I r‸ecieve it", moved.marked)
    }

    @Test fun anEditorThatRefusesLosesNothing() {
        val delete = at("I rec‸ieve it"); delete.editor.deleteRefused = true
        delete.engine.pickSuggestion("receive"); assertEquals("I rec‸ieve it", delete.marked)
        val commit = at("I rec‸ieve it"); commit.editor.commitRefused = true
        commit.engine.pickSuggestion("receive"); assertEquals("I recieve it", commit.text)
    }

    @Test fun anEditorThatCannotSayWhatIsThereKeepsTheEmptyStrip() {
        for (left in listOf(true, false)) for (place in listOf(2, 5)) {
            fun strip(rereads: Boolean) = KeysHarness(initial = "I recieve it", cursor = 0).let {
                it.rereads = rereads
                if (left) it.editor.beforeUnknown = true else it.editor.afterUnknown = true
                it.moveTo(place); it.offered
            }
            assertFalse("receive" in strip(true)); assertEquals(strip(false), strip(true))
            // With nothing said of what follows, "rec‸" has always read as a word's end, with its completions.
            if (left || place == 2) assertTrue("${strip(true)}", strip(true).isEmpty())
        }
        // Silent only once the strip is there: nothing changes either.
        for (left in listOf(true, false)) {
            val h = at("I rec‸ieve it")
            if (left) h.editor.beforeUnknown = true else h.editor.afterUnknown = true
            h.engine.pickSuggestion("receive"); assertEquals("I rec‸ieve it", h.marked)
        }
    }

    @Test fun whatIsNoPlainWordStaysEmpty() {
        for (text in listOf("me@te‸h x", "te‸h@home x", "@te‸h", "@‸teh", "#te‸h", "te‸h.com", "www.te‸h.com", "jo‸hn.smith@home.com", "te‸h.txt", "a/te‸h",
                "te‸h/x", "ht‸tp://teh.com", "~/te‸h", "te‸h\\x", "te‸h_x", "x_te‸h", "x86te‸h", "te‸h2", "te‸h-2", "1‸2", "4‸th", "jo‸hn+tag@home.com",
                "-‸teh", "x.‸teh", "te‸h'", "l‸'hpmme", " ‸ ", "‸, x"))
            // "l'hpmme" is one word in English, as "don't" is.
            for (lang in if (text.startsWith("l")) listOf(Spoken.French) else listOf(Spoken.English, Spoken.French)) {
                val h = at(text, lang)
                // The strip is what it was before words were read from inside: at most next words from where the cursor was.
                assertEquals(text, at(text, lang, rereads = false).slots, h.slots)
                assertTrue("$text ${h.slots}", h.slots.all { it.kind == Suggestion.Kind.Next })
            }
    }

    @Test fun betweenTwoWordsTheOneThatEndsThereWins() {
        at("teh‸ yoyr").assertOffers("teh", "the")
        at("teh ‸yoyr").assertOffers("yoyr", "your")
        for (open in listOf("(", "\"", "“", "«", "'", "¿")) at("so $open‸yoyr x").assertOffers("yoyr", "your")
        for (mark in listOf(",", ";", "—", ")")) assertTrue(mark, at("so$mark‸yoyr x").offered.isEmpty())
    }

    @Test fun wordsThatAreNeverOfferedForStayThatWay() {
        val password = KeysHarness(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, initial = "recieve ", cursor = 0)
        password.editor.reads = 0
        password.moveTo(3)
        assertTrue(password.offered.isEmpty()); assertEquals(0, password.editor.reads)
        for (variation in listOf(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS))
            assertTrue(at("rec‸ieve x", inputType = InputType.TYPE_CLASS_TEXT or variation).offered.isEmpty())
        val selected = at("I rec‸ieve it"); selected.moveTo(3, 6)
        assertTrue(selected.offered.isEmpty())
        selected.engine.pickSuggestion("receive"); assertEquals("I recieve it", selected.text)
        val symbols = KeysHarness(initial = "I recieve it", cursor = 0); symbols.engine.mode(); symbols.moveTo(5)
        assertTrue(symbols.offered.isEmpty())
        val search = KeysHarness(initial = "I recieve it", cursor = 0)
        search.engine.searchEmoji(EmojiQuery(changed = {}, done = {})); search.moveTo(5)
        assertTrue(search.offered.isEmpty())
    }

    @Test fun movingAboutShowsTheWordTheCursorIsIn() {
        val h = at("te‸h yoyr recieve")
        h.assertOffers("teh", "the")
        h.moveTo(6); h.assertOffers("yoyr", "your")
        h.moveTo(8); h.assertOffers("yoyr", "your")
        h.moveTo(5); h.assertOffers("yoyr", "your")
        h.moveTo(8); h.engine.pickSuggestion("your"); assertEquals("teh your‸ recieve", h.marked)
        h.moveTo(12); h.assertOffers("recieve", "receive")
        h.moveTo(3); h.assertOffers("teh", "the")
        h.moveTo(1); h.engine.pickSuggestion("the"); assertEquals("the‸ your recieve", h.marked)
        // A longer word that starts with the one the cursor was behind.
        val longer = at("yoyr‸ yoyrs"); longer.moveTo(9)
        assertEquals("yoyrs", longer.offered.first())
        val end = KeysHarness(initial = "one  recieve", cursor = 0); end.moveTo(8); end.moveTo(4)
        assertTrue("${end.offered}", end.slots.none { it.kind == Suggestion.Kind.Typed || it.text == "receive" })
    }

    @Test fun aWordBesideOneOfTheOtherLanguageLeavesTheTypingLanguageAlone() {
        val texts = listOf("I rec‸ieve it", "je m‸amge une")
        for (text in texts) {
            fun typed(rereads: Boolean) = KeysHarness(initial = text.replace("‸", ""), cursor = 0).let { h ->
                h.prefs.secondLanguage = Spoken.French; h.open(); h.rereads = rereads
                h.moveTo(text.indexOf('‸'))
                h.prefs.lastTypingLanguage to h
            }
            val (now, h) = typed(true); val (then, _) = typed(false)
            assertEquals(then, now)
            assertEquals(if (text.startsWith("je")) "mange" else "receive", h.offered[1])
        }
    }

    private class Judge(val answer: (LateAsk) -> String) : LateJudge {
        override val extra = emptyMap<String, Map<String, List<String>>>()
        val asked = ArrayList<LateAsk>()
        override fun decide(ask: LateAsk): String { asked += ask; return answer(ask) }
        override fun forget() {}
        override fun close() {}
    }
    private fun ArrayDeque<Runnable>.run() { while (isNotEmpty()) removeFirst().run() }

    @Test fun theLateModelIsAskedAboutTheWholeWordAndDroppedOnceTheCursorLeaves() {
        fun field(tasks: ArrayDeque<Runnable>, judge: Judge) = KeysHarness(initial = "I came form work", cursor = 0, fixer = LateFixer(load = { judge },
            background = Executor { tasks.addLast(it) }, main = Executor { it.run() }, later = { _, _ -> }, clock = { 0L }).also { it.warm() }).also { tasks.run(); it.moveTo(9) }
        val tasks = ArrayDeque<Runnable>(); val judge = Judge { "for" }
        val h = field(tasks, judge)
        h.assertOffers("form", "from")
        tasks.run()
        assertEquals(listOf("form", "for", "from"), h.offered)
        assertEquals(Triple("I came ", "form", "work"), judge.asked.single().let { Triple(it.left, it.word, it.next) })
        h.engine.pickSuggestion("for"); assertEquals("I came for‸ work", h.marked)
        for (leave in listOf<KeysHarness.() -> Unit>({ moveTo(3) }, { moveTo(11) }, { space() }, { tap("s") }, { engine.delete() }, { engine.pickSuggestion("from") })) {
            val left = ArrayDeque<Runnable>(); val k = field(left, Judge { if (it.word == "form" && it.left == "I came ") "for" else it.candidates[0].word })
            k.leave()
            val text = k.text; val typed = k.offered.firstOrNull()
            left.run()
            assertEquals(text, k.text); assertEquals(typed, k.offered.firstOrNull())
        }
    }

    /** What the strip really offers, for the report. */
    @Test fun examples() {
        for ((lang, text) in listOf(Spoken.English to "I rec‸ieve it", Spoken.English to "is this ‸yoyr book", Spoken.English to "I came fo‸rm work",
            Spoken.English to "YO‸YR book", Spoken.English to "say he‸llo now", Spoken.French to "je ma‸mge une", Spoken.French to "l'hpm‸me est",
            Spoken.French to "une ‸ecole", Spoken.French to "il a man‸ger hier")) println("EXAMPLE ${lang.layoutCode} $text -> ${at(text, lang).offered}")
    }
}
