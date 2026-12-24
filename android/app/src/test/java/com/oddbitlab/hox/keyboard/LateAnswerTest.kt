package com.oddbitlab.hox.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.LateAsk
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.LateJudge
import com.oddbitlab.hox.typing.TypingPreferences
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An answer that comes while the next word is typed, as on a phone, and the model in memory only while someone types. The
 * model's thread, the way back and the timers run by hand: an answer arrives when the test says so. */
class LateAnswerTest {
    private class Judge : LateJudge {
        override val extra = emptyMap<String, Map<String, List<String>>>()
        val asked = ArrayList<LateAsk>()
        val ahead = ArrayList<String>()
        var closed = false
        var answer: (LateAsk) -> String = { if (it.word == "form") "from" else it.candidates[0].word }
        override fun decide(ask: LateAsk): String {
            assertFalse("asked after it was closed", closed)
            asked += ask
            return answer(ask)
        }
        override fun readAhead(language: String, left: String, cut: Boolean, stop: () -> Boolean) { if (!stop()) ahead += left }
        override fun forget() {}
        override fun close() { closed = true }
    }

    private class Phone(lang: Spoken = Spoken.English, inputType: Int = KeysHarness.MESSAGE, initial: String = "",
                        val prefs: TypingPreferences = TypingPreferences(KeysPrefs()).apply { localCurrency = false },
                        val answer: ((LateAsk) -> String)? = null, val loads: (Int) -> Boolean = { true }) {
        var keys: KeysHarness? = null
        val h get() = keys!!
        private val background = ArrayDeque<Runnable>()
        private val main = ArrayDeque<Runnable>()
        private val timers = ArrayList<Pair<Long, Runnable>>()
        val judges = ArrayList<Judge>()
        val judge get() = judges.last()
        var tries = 0
        val broken = ArrayList<Boolean>()
        val fixer = LateFixer(
            load = {
                if (!loads(++tries)) throw IllegalStateException("does not start")
                Judge().also { j -> answer?.let { j.answer = it }; judges += j }
            },
            background = Executor { background.addLast(it) }, main = Executor { main.addLast(it) },
            later = { delay, task -> timers += (keys?.now ?: 0L) + delay to task }, clock = { keys?.now ?: 0L },
            brokenChanged = { broken += it },
        )
        init { keys = KeysHarness(lang, inputType, initial = initial, prefs = prefs, fixer = fixer) }

        /** The model's thread, and what it hands back, get their turn. */
        fun arrive() {
            while (background.isNotEmpty() || main.isNotEmpty()) (background.removeFirstOrNull() ?: main.removeFirst()).run()
        }
        fun pass(ms: Long) {
            val end = h.now + ms
            while (true) {
                val next = timers.filter { it.first <= end }.minByOrNull { it.first } ?: break
                timers.remove(next)
                h.now = maxOf(h.now, next.first)
                next.second.run()
            }
            h.now = end
        }
        fun pause() = pass(LateFixer.PAUSE_MS)
        /** Types [text], every question answered at once. */
        fun typed(text: String) { for (c in text) { h.tap(c.toString()); if (c == ' ') arrive() } }
        /** "I came form work", the answer still on its way, then [next]. */
        fun asked(next: String = ""): Phone { typed("i came form work"); h.tap(" $next"); return this }
        val text get() = h.text
        val loaded get() = judges.isNotEmpty() && !judge.closed
        fun atEnd() = assertEquals("the cursor stays at the end", text.length, h.editor.start)
    }

    @Test fun anAnswerAfterMoreLettersGoesInWithTheNextPauseAndLeavesTheWordInProgress() {
        for (n in listOf(1, 3, 5)) {
            val next = "today".take(n)
            val p = Phone().asked(next)
            assertEquals("I came form work $next", p.text)
            val strip = p.h.strip; val page = p.h.page
            p.arrive()
            assertEquals("no change between two letters", "I came form work $next", p.text)
            p.pause()
            assertEquals("I came from work $next", p.text)
            p.atEnd()
            assertEquals("the strip stays", strip, p.h.strip)
            assertEquals("so do the keys", page, p.h.page)
            p.h.tap("today".drop(n) + " ")
            assertEquals("I came from work today ", p.text)
        }
    }

    @Test fun theWordInProgressKeepsItsTapsAndItsOwnCorrection() {
        for (typed in 1..2) {
            val p = Phone().asked("teh".take(typed))
            p.arrive(); p.pause()
            p.h.tap("teh".drop(typed) + " ")
            assertEquals("I came from work the ", p.text)
            p.h.engine.delete()
            assertEquals("I came from work teh", p.text)
        }
    }

    @Test fun whileLettersKeepComingItWaitsForTheNextSpaceThenTheNewQuestionIsAsked() {
        val p = Phone().asked("t")
        p.arrive()
        for (c in "oday") { p.pass(LateFixer.PAUSE_MS - 100); p.h.tap(c.toString()) }
        assertEquals("I came form work today", p.text)
        p.h.tap(" ")
        assertEquals("I came from work today ", p.text)
        p.atEnd()
        p.arrive()
        assertEquals("the next question reads the changed text", "I came from " to "work", p.judge.asked.last().let { it.left to it.word })
        assertEquals("I came from work today ", p.text)
    }

    @Test fun aMarkTakesTheAnswerInToo() {
        val p = Phone().asked("today")
        p.arrive()
        p.h.tap(",")
        assertEquals("I came from work today,", p.text)
    }

    @Test fun theNextSpaceBeforeTheAnswerClosesTheQuestionWithThePairsAnswer() {
        val p = Phone(answer = { it.candidates[0].word }).asked("today")
        p.h.tap(" ")
        assertEquals("I came from work today ", p.text)
        p.arrive()
        assertEquals("work", p.judge.asked.last().word)
        assertEquals("the closed question was not worked out for nothing", 0, p.judge.asked.count { it.word == "form" && it.next == "work" })
    }

    @Test fun theModelStillOverrulesThePairsWhileTheNextWordIsTyped() {
        val p = Phone(answer = { it.candidates[0].word }).asked("to")
        p.arrive(); p.pause()
        p.h.tap("day ")
        assertEquals("I came form work today ", p.text)
    }

    @Test fun afterTwoSecondsThePairsAnswerGoesInAndTheModelsIsTooLate() {
        val p = Phone(answer = { if (it.word == "form") "for" else it.candidates[0].word }).asked("to")
        p.pass(LateFixer.WAIT_MS - 1_000)
        assertEquals("I came form work to", p.text)
        p.pass(1_000)
        assertEquals("I came from work to", p.text)
        p.arrive(); p.pause()
        assertEquals("I came from work to", p.text)
        assertFalse(p.fixer.waiting)
    }

    @Test fun anythingButLettersInBetweenLeavesTheTextAlone() {
        fun check(name: String, expected: String = "I came form work to", act: Phone.() -> Unit) {
            // Before the answer, and with the answer waiting for its pause.
            for (arrived in listOf(false, true)) {
                val p = Phone().asked("to")
                if (arrived) p.arrive()
                p.act()
                p.arrive(); p.pass(LateFixer.WAIT_MS); p.arrive()
                assertEquals("$name, answer first: $arrived", expected, p.text)
                assertFalse(name, p.fixer.waiting)
            }
        }
        check("cursor") { h.moveTo(3) }
        check("cursor and back") { val end = h.editor.start; h.moveTo(3); h.moveTo(end) }
        check("cursor before the word in progress and back") { val end = h.editor.start; h.moveTo(end - 2); h.moveTo(end) }
        check("selection") { h.moveTo(3, 6) }
        check("delete", "I came form work t") { h.engine.delete() }
        check("another field") { h.open() }
        check("dictation starts") { h.engine.clearForDictation() }
        check("dictation goes in", "I came form work to hello") { h.engine.insertDictation("hello", "en") }
        check("switched off") { prefs.lateCorrection = false; h.engine.lateCorrectionChanged() }
        check("typing set up again, as for another language") { h.engine.configureTyping() }
        check("symbols") { h.engine.mode() }
        check("the keyboard goes") { h.engine.leave() }
        check("the app changes the text", "I came form word to") { h.editor.text.replace(15, 16, "d") }
        check("the app moves the text", "xI came form work to") { h.editor.text.insert(0, "x"); h.editor.start++; h.editor.end++ }
    }

    @Test fun aPasswordFieldNeitherLoadsNorAsks() {
        val p = Phone(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD).asked("to")
        p.arrive(); p.pass(3_000); p.arrive()
        assertEquals(0, p.tries)
        assertEquals("i came form work to", p.text)
    }

    @Test fun aRefusedChangeStaysRefusedWhileTheNextWordIsTyped() {
        val prefs = TypingPreferences(KeysPrefs()).apply { localCurrency = false }
        repeat(2) {
            val p = Phone(prefs = prefs).asked("to")
            p.arrive(); p.pause()
            repeat(3) { p.h.engine.delete() }
            assertEquals("I came form work", p.text)
        }
        val p = Phone(prefs = prefs).asked("to")
        p.arrive(); p.pause()
        assertEquals("I came form work to", p.text)
    }

    /** The rule: Delete takes the letters typed since one by one; with all of them gone, one more takes the change back. */
    @Test fun deleteTakesTheLettersFirstThenTheChange() {
        val p = Phone().asked("to")
        p.arrive(); p.pause()
        p.h.tap("d")
        for (left in listOf("I came from work to", "I came from work t", "I came from work ")) {
            p.h.engine.delete()
            assertEquals(left, p.text)
        }
        p.h.engine.delete()
        assertEquals("I came form work", p.text)
        // Nothing typed since: one Delete, as ever.
        val at = Phone().asked()
        at.arrive(); at.h.engine.delete()
        assertEquals("I came form work", at.text)
    }

    @Test fun frenchAccentsAndApostrophes() {
        val answer = { ask: LateAsk -> if (ask.word.equals("la", true)) "là" else ask.candidates[0].word }
        for ((next, rest) in listOf("mai" to "son ", "l'" to "eau ", "l'ea" to "u ")) {
            val p = Phone(Spoken.French, answer = answer)
            p.typed("il est la avec"); p.h.tap(" $next")
            val before = p.text
            p.arrive(); p.pause()
            assertEquals(before.replace(" la ", " là "), p.text)
            assertNotEquals(before, p.text)
            p.atEnd()
            p.h.tap(rest)
            assertEquals(before.replace(" la ", " là ") + rest, p.text)
        }
        // A held accent in the word in progress stays, and stays the person's own.
        val p = Phone(Spoken.French, answer = answer)
        p.typed("il est la avec"); p.h.tap(" "); p.h.hold('e', "é"); p.h.tap("t")
        val before = p.text
        p.arrive(); p.pause()
        assertEquals(before.replace(" la ", " là "), p.text)
        assertTrue(p.text.endsWith(" ét"))
    }

    @Test fun anApostropheInsideTheNextWordLeavesTheQuestionOpen() {
        val p = Phone().asked("don't")
        p.arrive(); p.pause()
        assertEquals("I came from work don't", p.text)
        p.h.tap(" ")
        assertEquals("I came from work don't ", p.text)
    }

    @Test fun onlyTheWordAskedAboutChangesAmongTheSameWords() {
        var asked = 0
        val p = Phone(answer = { ask -> if (ask.word == "form" && ask.next == "work" && ++asked == 2) "from" else ask.candidates[0].word })
        p.typed("the form work form work"); p.h.tap(" form")
        p.arrive(); p.pause()
        assertEquals("The form work from work form", p.text.replaceFirstChar { it.uppercase() })
    }

    @Test fun aWordBeforeAMarkIsFixedWhileTheNextIsTypedUnlessItIsAnAddress() {
        fun after(mark: String): String {
            val p = Phone()
            p.typed("i came form"); p.h.tap(mark + "ye")
            p.arrive(); p.pause()
            return p.text
        }
        assertEquals("I came from,ye", after(","))
        assertEquals("I came from!ye", after("!"))
        assertEquals("I came form.ye", after("."))
        assertEquals("I came form:ye", after(":"))
        // A space after the mark closes the question, as the next key always did.
        val p = Phone()
        p.typed("i came form"); p.h.tap(", ")
        p.arrive(); p.pause()
        assertEquals("I came form, ", p.text)
    }

    @Test fun reportsOfTheCursorAtEveryLetterChangeNothing() {
        val p = Phone().asked()
        val space = p.h.editor.start
        p.h.engine.updateSelection(space - 1, space - 1, space, space)
        p.h.tap("t"); p.h.tap("o")
        // One behind the other, the first after the second letter is in.
        p.h.engine.updateSelection(space, space, space + 1, space + 1)
        p.h.engine.updateSelection(space + 1, space + 1, space + 2, space + 2)
        p.arrive(); p.pause()
        assertEquals("I came from work to", p.text)
        p.h.engine.updateSelection(space + 2, space + 2, p.h.editor.start, p.h.editor.start)
        p.h.tap("day ")
        assertEquals("I came from work today ", p.text)
    }

    /** Whenever the answer comes, the text ends up as if it had come at once. */
    @Test fun everyDelayGivesTheSameText() {
        val sentence = "she came form wrok and teh dogs form town ran home "
        fun type(delay: Int): String {
            val p = Phone()
            var since = -1
            for (c in sentence) {
                p.h.tap(c.toString())
                if (c == ' ') since = 0 else if (since >= 0) since++
                if (since == delay) { p.arrive(); p.pause(); since = -1 }
            }
            p.arrive(); p.pause()
            return p.text
        }
        val at = type(0)
        assertTrue(at, at.contains("from work") && at.contains("from town"))
        for (delay in 1..3) assertEquals("$delay letters late", at, type(delay))
    }

    // MARK: in memory only while typing

    @Test fun theModelLoadsWithTheFirstLetterNotWithTheField() {
        val p = Phone()
        p.arrive()
        assertEquals("the keyboard opened", 0, p.tries)
        p.h.tap("i"); p.arrive()
        assertEquals(1, p.tries)
        p.typed(" came form"); assertEquals("once", 1, p.tries)
    }

    @Test fun aQuestionWaitsForAModelStillLoading() {
        val p = Phone()
        p.h.tap("i came form work to")
        assertEquals("I came form work to", p.text)
        p.arrive(); p.pause()
        assertEquals("I came from work to", p.text)
        val never = Phone()
        never.h.tap("i came form work to")
        never.pass(LateFixer.WAIT_MS)
        assertEquals("two seconds, then the pairs' answer", "I came from work to", never.text)
        val fails = Phone(loads = { false })
        fails.h.tap("i came form work to")
        fails.arrive(); fails.pause()
        assertEquals("I came from work to", fails.text)
    }

    @Test fun aDictationFreesItAndTheNextLetterLoadsItAgain() {
        val p = Phone().asked()
        p.arrive(); assertTrue(p.loaded)
        p.h.engine.clearForDictation()
        assertFalse("not on the typing thread", p.judge.closed)
        p.arrive(); assertFalse(p.loaded)
        p.h.tap("a"); p.arrive()
        assertTrue(p.loaded); assertEquals(2, p.tries)
        // The emoji panel is no dictation.
        p.h.tap(" "); p.h.engine.openingEmoji(); p.arrive()
        assertTrue(p.loaded)
    }

    @Test fun aMinuteWithoutAKeyFreesIt() {
        val p = Phone().asked()
        p.arrive()
        p.pass(50_000); p.h.tap("a"); p.pass(50_000); p.arrive()
        assertTrue("a key in between keeps it", p.loaded)
        p.pass(10_000); p.arrive()
        assertFalse(p.loaded)
        p.h.tap("b"); p.arrive()
        assertTrue("the next letter, in the middle of a word", p.loaded)
    }

    @Test fun hiddenForHalfAMinuteFreesIt() {
        val p = Phone().asked()
        p.arrive()
        p.h.engine.leave(); p.pass(29_000); p.arrive()
        assertTrue(p.loaded)
        p.pass(1_000); p.arrive()
        assertFalse(p.loaded)
        p.h.open(); p.h.engine.shownAgain(); p.arrive()
        assertFalse("shown is not typed", p.loaded)
        p.h.tap("a"); p.arrive()
        assertTrue(p.loaded)
        p.h.engine.leave(); p.pass(20_000); p.h.open(); p.h.engine.shownAgain(); p.pass(20_000); p.arrive()
        assertTrue("back in time", p.loaded)
    }

    @Test fun freedWhileLoadingItIsClosedOnceItIsThereUnlessTypedOn() {
        val p = Phone()
        p.h.tap("a"); p.h.engine.clearForDictation(); p.arrive()
        assertFalse(p.loaded)
        val on = Phone()
        on.h.tap("a"); on.h.engine.clearForDictation(); on.h.tap("b"); on.arrive()
        assertTrue(on.loaded)
        assertEquals("never two at once", 1, on.tries)
    }

    @Test fun theModelReadsUpToTheWordInProgressAheadOfItsQuestion() {
        val p = Phone(initial = "We met at the station and ")
        p.h.tap("t"); p.arrive()
        assertEquals("text that was there, once the model is", listOf("We met at the station and "), p.judge.ahead)
        p.typed("hen came form work"); p.h.tap(" to")
        p.judge.ahead.clear()
        p.arrive(); p.pause(); p.arrive()
        assertEquals("the changed text", listOf("We met at the station and then came from work "), p.judge.ahead)
        p.judge.ahead.clear()
        p.h.tap("day a"); p.arrive()
        assertEquals("a question goes first", "work", p.judge.asked.last().word)
    }

    @Test fun threeFailuresAreSaidAndTryAgainStartsIt() {
        var works = false
        val p = Phone(loads = { works })
        for (word in listOf("one ", "two ", "three ", "four ")) p.typed(word)
        assertEquals(listOf(true), p.broken)
        assertEquals(LateFixer.MAX_ERRORS, p.tries)
        p.fixer.retry(); p.arrive()
        assertEquals("it still does not start: said again after one try", listOf(true, false, true), p.broken)
        assertEquals(LateFixer.MAX_ERRORS + 1, p.tries)
        works = true
        p.fixer.retry(); p.arrive()
        assertEquals(listOf(true, false, true, false), p.broken)
        assertTrue(p.loaded)
        p.asked("to"); p.arrive(); p.pause()
        assertTrue(p.text, p.text.endsWith("from work to"))
    }

    @Test fun anEnterThatSendsTakesTheAnswerThatWaitedAndNothingAfter() {
        val p = Phone()
        p.h.open(options = EditorInfo.IME_ACTION_SEND)
        p.typed("i came form work"); p.h.tap(" to")
        p.arrive()
        p.h.engine.enter()
        assertEquals("I came from work to", p.h.editor.actions.single().second)
        p.arrive(); p.pass(3_000)
        assertEquals("I came from work to", p.text)
    }
}
