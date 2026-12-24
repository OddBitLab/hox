package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.LateAsk
import com.oddbitlab.hox.typing.LateFixer
import com.oddbitlab.hox.typing.LateJudge
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.TouchPlane
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The engine with a late-correction model that is faked: its background thread, the hop back to the typing thread,
 * the timer and the clock are all run by hand. In "I came form work " the word pairs alone write "from". */
class LateFixerEngineTest {
    private class MemoryPrefs : SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val edits = HashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) edits[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) edits[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) edits[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) edits[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) edits[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) edits[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach(map::remove)
                map.putAll(edits)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private class FakeEditor : KeyboardTextTarget {
        val text = StringBuilder()
        var cursorStart = 0
        var cursorEnd = 0
        override val connected = true

        override fun before(length: Int): String? = text.substring(0, cursorStart).takeLast(length)
        override fun after(length: Int): String =
            text.substring(cursorEnd, minOf(text.length, cursorEnd + length))
        override fun selected(): String =
            if (cursorStart == cursorEnd) "" else text.substring(minOf(cursorStart, cursorEnd), maxOf(cursorStart, cursorEnd))
        override fun capsMode(mask: Int): Int {
            val beforeText = before(64) ?: ""
            return if (beforeText.isEmpty() || beforeText.endsWith(". ") || beforeText.endsWith("\n")) mask else 0
        }
        override fun commit(text: String): Boolean {
            val lo = minOf(cursorStart, cursorEnd)
            val hi = maxOf(cursorStart, cursorEnd)
            this.text.replace(lo, hi, text)
            cursorStart = lo + text.length
            cursorEnd = cursorStart
            return true
        }
        override fun deleteBefore(length: Int): Boolean {
            val lo = (cursorStart - length).coerceAtLeast(0)
            text.delete(lo, cursorStart)
            cursorStart = lo
            cursorEnd = lo
            return true
        }
        override fun deleteCodePointsBefore(count: Int): Boolean {
            var idx = cursorStart
            repeat(count) { if (idx > 0) idx = Character.offsetByCodePoints(text, idx, -1) }
            text.delete(idx, cursorStart)
            cursorStart = idx
            cursorEnd = idx
            return true
        }
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean {
            cursorStart = start.coerceIn(0, text.length)
            cursorEnd = end.coerceIn(0, text.length)
            return true
        }
        override fun performEditorAction(id: Int) = true
        override fun sendKey(code: Int) {}
    }

    /** Takes the word the pairs would take in "form work" and keeps every other word, unless told otherwise. */
    private class FakeJudge : LateJudge {
        override val extra = emptyMap<String, Map<String, List<String>>>()
        val asked = ArrayList<LateAsk>()
        var forgotten = 0
        var closed = false
        var broken = false
        var answer: (LateAsk) -> String = { ask ->
            if (ask.word == "form") "from" else ask.candidates[0].word
        }
        override fun decide(ask: LateAsk): String {
            asked += ask
            if (broken) throw IllegalStateException("broken")
            return answer(ask)
        }
        override fun forget() { forgotten++ }
        override fun close() { closed = true }
    }

    private companion object {
        const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val loadedModels = HashMap<String, TypingModel>()
        fun model(lang: String): TypingModel = loadedModels.getOrPut(lang) {
            TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)
        }

        fun layoutGrid(): KeyGrid {
            val rows = KeyboardLetters.rows("en")
            val cols = rows.maxOf { it.length }
            val centres = LinkedHashMap<Char, KeyPoint>()
            val caps = ArrayList<KeyRect>()
            val cells = ArrayList<KeyRect>()
            val rowIdx = ArrayList<Int>()
            val keys = ArrayList<Char>()
            for ((r, line) in rows.withIndex()) {
                for ((i, c) in line.withIndex()) {
                    if (!c.isLetter()) continue
                    val cx = ((cols - line.length) / 2.0 + i + 0.5) * 40.0
                    val cy = (r + 0.5) * 56.0
                    centres[c] = KeyPoint(cx, cy)
                    keys += c
                    caps += KeyRect(cx - 17.0, cy - 24.0, cx + 17.0, cy + 24.0)
                    cells += KeyRect(cx - 20.0, cy - 28.0, cx + 20.0, cy + 28.0)
                    rowIdx += r
                }
            }
            val plane = TouchPlane("38|portrait|", keys.toCharArray(), caps.toTypedArray(), cells.toTypedArray(),
                rowIdx.toIntArray(), 40.0, 56.0)
            return KeyGrid(centres, 40.0, 56.0, KeyRect(64.0, 212.0, 304.0, 257.0), plane)
        }
    }

    private class Harness(
        val prefs: TypingPreferences = TypingPreferences(MemoryPrefs()).apply { localCurrency = false },
        loadFails: Boolean = false,
        loaded: Boolean = true,
        inputType: Int = TEXT,
        available: () -> Boolean = { true },
    ) {
        val editor = FakeEditor()
        var now = 1_000L
        var language = "en"
        var loads = 0
        val judge = FakeJudge()
        val logs = ArrayList<String>()
        val problems = ArrayList<String>()
        private val backgroundTasks = ArrayDeque<Runnable>()
        private val mainTasks = ArrayDeque<Runnable>()
        private val timers = ArrayList<Pair<Long, Runnable>>()
        val grid = layoutGrid()
        val fixer = LateFixer(
            load = { loads++; if (loadFails) throw IllegalStateException("no files") else judge },
            background = Executor { backgroundTasks.addLast(it) },
            main = Executor { mainTasks.addLast(it) },
            later = { delay, task -> timers += now + delay to task },
            clock = { now },
            problem = { message, _ -> problems += message },
            log = { logs += it },
            available = available,
        )
        val engine = KeyboardEngine(
            target = editor,
            feedback = prefs,
            layoutLanguage = { Spoken.English },
            typingLanguage = { language },
            loadDecoder = { SpatialDecoder(model(it)) },
            clock = { now },
            main = null,
            adaptiveTouch = { null },
            fixer = fixer,
        )

        init {
            open(inputType)
            if (loaded) run()
        }

        fun open(type: Int, options: Int = 0) {
            engine.startInput(EditorInfo().apply { inputType = type; imeOptions = options; initialSelStart = 0; initialSelEnd = 0 })
            engine.configureTyping()
        }

        /** The background thread and then the typing thread do everything that was handed to them. */
        fun run() {
            while (backgroundTasks.isNotEmpty() || mainTasks.isNotEmpty()) {
                while (backgroundTasks.isNotEmpty()) backgroundTasks.removeFirst().run()
                while (mainTasks.isNotEmpty()) mainTasks.removeFirst().run()
            }
        }

        fun fireTimers() {
            val due = timers.filter { it.first <= now }
            timers.removeAll(due.toSet())
            due.forEach { it.second.run() }
        }

        fun tap(word: String) {
            for (ch in word) {
                val p = grid.centres.getValue(ch.lowercaseChar())
                engine.letter(if (engine.uppercase) ch.uppercaseChar().toString() else ch.toString(), p.x, p.y, grid)
                now += 80
            }
        }

        fun space() { engine.space(); now += 80 }

        /** "I came form work ", the model answering each space before the next word; the last answer is left waiting. */
        fun typeSentence(last: String = "work") {
            for (w in listOf("I", "came", "form")) { tap(w); space(); run() }
            tap(last); space()
        }

        val text get() = editor.text.toString()
    }

    @Test fun theModelsAnswerChangesTheWordBeforeOnceItArrives() {
        val h = Harness()
        h.typeSentence()
        assertEquals("the word before waits for the model", "I came form work ", h.text)
        h.run()
        assertEquals("I came from work ", h.text)
        assertTrue(h.engine.canUndoAutocorrection)
        assertTrue(h.logs.any { it.endsWith("source=model") })
        for (line in h.logs) assertTrue(line, line.matches(Regex("ms=\\d+ tokens=\\d+ source=[a-z-]+|loaded ms=\\d+ ")))
    }

    @Test fun aLateChangeNearbyKeepsAWordTypedWithAHeldKey() {
        val h = Harness()
        h.language = "fr"
        h.engine.configureTyping()
        h.run()
        h.judge.answer = { ask ->
            when {
                ask.word.equals("la", ignoreCase = true) -> "là"
                ask.word.equals("dû", ignoreCase = true) -> "du"
                else -> ask.candidates[0].word
            }
        }
        h.tap("la"); h.space(); h.run()
        h.tap("d")
        val u = h.grid.centres.getValue('u')
        h.engine.letter("û", u.x, u.y, h.grid, explicit = true)
        h.space()
        h.run()
        assertEquals("Là dû ", h.text)
        h.tap("temps"); h.space(); h.run()
        assertEquals("Là dû temps ", h.text)
    }

    @Test fun theModelKeepingTheWordOverrulesTheWordPairs() {
        val h = Harness()
        h.judge.answer = { it.candidates[0].word }
        h.typeSentence()
        h.run()
        h.tap("x")
        assertEquals("I came form work x", h.text)
    }

    @Test fun theNextLetterLeavesTheQuestionToTheModel() {
        val h = Harness()
        h.judge.answer = { it.candidates[0].word }
        h.typeSentence()
        h.tap("a")
        assertEquals("the pairs' answer waits too", "I came form work a", h.text)
        h.run()
        assertEquals("the model's answer counts", "I came form work a", h.text)
        assertTrue(h.logs.last().endsWith("source=model"))
        assertFalse(h.fixer.waiting)
    }

    @Test fun noAnswerInTimeTakesTheWordPairsAnswer() {
        val h = Harness()
        h.judge.answer = { it.candidates[0].word }
        h.typeSentence()
        h.now += LateFixer.WAIT_MS
        h.fireTimers()
        assertEquals("I came from work ", h.text)
        h.run()
        assertEquals("I came from work ", h.text)
    }

    @Test fun anAnswerThatArrivesAfterTheWaitIsNotUsedEvenBeforeTheTimer() {
        val h = Harness()
        h.judge.answer = { it.candidates[0].word }
        h.typeSentence()
        h.now += LateFixer.WAIT_MS + 1
        h.run()
        assertEquals("I came from work ", h.text)
    }

    @Test fun deleteFirstChangesNothing() {
        val h = Harness()
        h.typeSentence()
        h.engine.delete()
        h.run()
        h.fireTimers()
        assertEquals("I came form work", h.text)
    }

    @Test fun aCursorMoveChangesNothing() {
        val h = Harness()
        h.typeSentence()
        val end = h.text.length
        h.editor.setSelection(2, 2)
        h.engine.updateSelection(end, end, 2, 2)
        h.editor.setSelection(end, end)
        h.run()
        assertEquals("I came form work ", h.text)
    }

    @Test fun aCursorMoveInsideRepeatedTextChangesNothing() {
        val h = Harness()
        val unit = "form work "
        h.editor.text.append(unit.repeat(13))
        h.editor.setSelection(130, 130)
        h.engine.updateSelection(0, 0, 130, 130)
        h.tap("form"); h.space(); h.run()
        h.tap("work"); h.space()
        val typed = unit.repeat(14)
        assertEquals(typed, h.text)
        h.editor.setSelection(120, 120)
        h.engine.updateSelection(140, 140, 120, 120)
        assertFalse(h.fixer.waiting)
        h.run()
        assertEquals(typed, h.text)
    }

    @Test fun symbolsEmojiSearchAndHardwareKeysCancelAWaitingChange() {
        fun episode(action: Harness.() -> Unit): Pair<Boolean, String> {
            val h = Harness()
            h.typeSentence()
            h.action()
            val waiting = h.fixer.waiting
            h.run()
            return waiting to h.text
        }
        val unchanged = false to "I came form work "
        assertEquals(listOf(unchanged, unchanged, unchanged), listOf(
            episode { engine.mode() },
            episode { engine.searchEmoji(EmojiQuery(changed = {}, done = {})) },
            episode { engine.hardwareFinish() },
        ))
    }

    @Test fun moreSymbolsCancelsAChangeAskedOnTheSymbolPage() {
        val h = Harness()
        for (w in listOf("I", "came", "form")) { h.tap(w); h.space(); h.run() }
        h.tap("work")
        h.engine.mode()
        h.engine.type(".")
        assertEquals("I came form work.", h.text)
        assertTrue(h.fixer.waiting)
        h.engine.moreSymbols()
        assertFalse(h.fixer.waiting)
        h.run()
        assertEquals("I came form work.", h.text)
    }

    @Test fun anotherFieldChangesNothing() {
        val h = Harness()
        h.typeSentence()
        h.open(TEXT)
        h.run()
        h.now += LateFixer.WAIT_MS
        h.fireTimers()
        assertEquals("I came form work ", h.text)
    }

    @Test fun switchingLanguageBetweenAskAndAnswerChangesNothing() {
        val h = Harness()
        h.typeSentence()
        h.language = "fr"
        h.engine.configureTyping()
        h.run()
        assertEquals("I came form work ", h.text)
    }

    @Test fun settingOffBetweenAskAndAnswerChangesNothingAndFreesTheModel() {
        val h = Harness()
        h.typeSentence()
        h.prefs.lateCorrection = false
        h.engine.lateCorrectionChanged()
        h.run()
        assertEquals("I came form work ", h.text)
        assertTrue(h.judge.closed)
    }

    @Test fun settingOffNeverLoadsTheModel() {
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false; lateCorrection = false }
        val h = Harness(prefs)
        h.typeSentence()
        h.run()
        assertEquals("I came form work ", h.text)
        assertEquals(0, h.loads)
    }

    /** Type is a download: without its files the keyboard is as with the switch off, and one already running takes it
     * up when they arrive and lets go when they go, both through [KeyboardEngine.lateCorrectionChanged]. */
    @Test fun aRunningKeyboardPicksTypeUpAfterItsDownloadAndDropsItWhenDeleted() {
        var here = false
        val h = Harness(available = { here })
        h.typeSentence()
        h.run()
        assertEquals("I came form work ", h.text)
        assertEquals("not here: no load, no error", 0, h.loads)
        assertEquals(emptyList<String>(), h.problems)

        here = true
        h.engine.lateCorrectionChanged()
        h.run()
        assertEquals("not before a letter", 0, h.loads)
        h.typeSentence()
        h.run()
        assertEquals("loaded in the field already open", 1, h.loads)
        assertEquals("I came form work I came from work ", h.text)

        here = false
        h.engine.lateCorrectionChanged()
        h.run()
        assertTrue("released", h.judge.closed)
        h.typeSentence()
        h.run()
        assertEquals("not loaded again", 1, h.loads)
        assertEquals(emptyList<String>(), h.problems)
    }

    @Test fun aModelThatFailsToLoadLeavesTheWordPairsAsTheyAre() {
        val h = Harness(loadFails = true)
        h.typeSentence()
        assertEquals("applied with the space, as without a model", "I came from work ", h.text)
        h.run()
        assertEquals(listOf("fixer_model_load_failed"), h.problems.distinct())
        assertTrue(h.loads <= LateFixer.MAX_ERRORS)
        assertTrue(h.logs.any { it.endsWith("source=pairs-missing") })
    }

    @Test fun aModelStillLoadingIsWaitedForAndThenThePairsAnswer() {
        val h = Harness(loaded = false)
        for (w in listOf("I", "came", "form", "work")) { h.tap(w); h.space() }
        assertEquals("I came form work ", h.text)
        h.now += LateFixer.WAIT_MS
        h.fireTimers()
        assertEquals("I came from work ", h.text)
        assertTrue(h.judge.asked.isEmpty())
    }

    @Test fun aModelThatThrowsGivesTheWordPairsAnswerAndIsDroppedAfterThreeErrors() {
        val h = Harness()
        h.judge.broken = true
        h.typeSentence()
        h.run()
        assertEquals("I came from work ", h.text)
        repeat(3) { h.typeSentence(); h.run() }
        assertEquals(LateFixer.MAX_ERRORS, h.judge.asked.size)
        assertTrue(h.judge.closed)
        assertEquals(1, h.loads)
    }

    @Test fun releasedModelLeavesTheWordPairsUntilItIsBack() {
        val h = Harness()
        h.fixer.warm()
        h.run()
        h.fixer.release()
        h.run()
        assertTrue(h.judge.closed)
        // The background thread gets no time to load it again.
        for (w in listOf("I", "came", "form", "work")) { h.tap(w); h.space() }
        h.now += LateFixer.WAIT_MS
        h.fireTimers()
        assertEquals("I came from work ", h.text)
        h.run()
        assertEquals("the next letter loads it again", 2, h.loads)
    }

    @Test fun oneDeletePutsTheTypedWordBack() {
        val h = Harness()
        h.typeSentence()
        h.run()
        h.engine.delete()
        assertEquals("I came form work", h.text)
    }

    /** Two seconds without the model: the pairs' answer goes in behind the letter typed since. */
    private fun Harness.slowModel() { now += LateFixer.WAIT_MS; fireTimers() }

    @Test fun deletingTheLetterTypedBeforeALateChangeLeavesTheChangeUndoable() {
        val h = Harness()
        h.judge.answer = { it.candidates[0].word }
        h.typeSentence()
        h.tap("x")
        h.slowModel()
        assertEquals("I came from work x", h.text)
        h.engine.delete()
        assertEquals("I came from work ", h.text)
        assertTrue(h.engine.canUndoAutocorrection)
        h.engine.delete()
        assertEquals("I came form work", h.text)
    }

    @Test fun deletingWhatOtherKeysAddedAfterApplyingALateChangeLeavesItUndoable() {
        fun check(name: String, apply: Harness.() -> Unit, deletes: Int, exposed: String) {
            val h = Harness()
            h.judge.answer = { it.candidates[0].word }
            h.typeSentence()
            h.apply()
            repeat(deletes) { h.engine.delete() }
            assertEquals(name, exposed, h.text)
            assertTrue(name, h.engine.canUndoAutocorrection)
            h.engine.delete()
            assertEquals(name, "I came form work", h.text)
        }
        check("letter", { tap("x"); slowModel() }, 1, "I came from work ")
        check("typed space", { engine.type(" ") }, 2, "I came from work")
        check("quote", { engine.quote('\'') }, 1, "I came from work ")
        check("digit", { engine.type("7") }, 1, "I came from work ")
        check("pick", { engine.pickSuggestion("house") }, 6, "I came from work ")
        check("space", { engine.space() }, 2, "I came from work")
        check("swipe", {
            assertTrue(engine.beginSwipe() != null)
            engine.endSwipe(listOf("today"))
        }, 1, "I came from work ")

        val enter = Harness()
        enter.judge.answer = { it.candidates[0].word }
        enter.typeSentence()
        enter.engine.enter()
        enter.engine.delete()
        assertEquals("enter", "I came form work", enter.text)
    }

    @Test fun oneDeleteAlsoTakesBackTheInstantFixOfTheSameSpace() {
        val h = Harness()
        h.typeSentence(last = "wrok")
        assertEquals("the word just typed is fixed at once", "I came form work ", h.text)
        h.run()
        assertEquals("I came from work ", h.text)
        h.engine.delete()
        assertEquals("I came form wrok", h.text)
    }

    @Test fun refusedTwiceTheModelsChangeIsBlockedToo() {
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        repeat(2) {
            val h = Harness(prefs)
            h.typeSentence()
            h.run()
            h.engine.delete()
        }
        assertTrue(prefs.blocked("en", "form work", "from work"))
        val third = Harness(prefs)
        third.typeSentence()
        third.run()
        assertEquals("I came form work ", third.text)
    }

    @Test fun refusingTwiceAfterAnInstantFixStillBlocksTheChangeShown() {
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        repeat(2) {
            val h = Harness(prefs)
            h.typeSentence(last = "wrok")
            h.run()
            h.engine.delete()
        }
        assertTrue(prefs.blocked("en", "form work", "from work"))
        val third = Harness(prefs)
        third.typeSentence()
        third.run()
        assertEquals("I came form work ", third.text)
    }

    @Test fun doubleSpaceStillTypesAPeriodAfterALateChange() {
        val h = Harness()
        h.typeSentence()
        h.run()
        h.space()
        assertEquals("I came from work. ", h.text)
    }

    @Test fun twoSpacesInQuickSuccessionTakeTheWordPairsAnswerThenThePeriod() {
        val h = Harness()
        h.typeSentence()
        h.space()
        h.run()
        assertEquals("I came from work. ", h.text)
    }

    @Test fun aMarkAsksTheModelToo() {
        val h = Harness()
        for (w in listOf("I", "came", "form")) { h.tap(w); h.space(); h.run() }
        h.tap("work")
        h.engine.type(",")
        assertEquals("I came form work,", h.text)
        h.run()
        assertEquals("I came from work,", h.text)
        h.engine.delete()
        assertEquals("I came form work", h.text.removeSuffix(","))
    }

    @Test fun lateReportsOfTheCursorKeepTheUndo() {
        val h = Harness()
        h.typeSentence()
        val spaced = h.text.length
        h.run()
        // The editor reports the space, then the late change, after both are in.
        h.engine.updateSelection(spaced - 1, spaced - 1, spaced, spaced)
        h.engine.updateSelection(spaced, spaced, h.text.length, h.text.length)
        assertTrue(h.engine.canUndoAutocorrection)
        h.engine.delete()
        assertEquals("I came form work", h.text)
    }

    @Test fun dictatedTextIsNeverAskedAbout() {
        val h = Harness()
        h.engine.insertDictation("I came form work", "en")
        h.run()
        assertTrue(h.judge.asked.isEmpty())
        assertTrue(h.text.trim().endsWith("form work"))
    }

    @Test fun dictationBetweenAskAndAnswerChangesNothing() {
        val h = Harness()
        h.typeSentence()
        h.engine.insertDictation("today", "en")
        h.run()
        assertTrue(h.text, h.text.startsWith("I came form work "))
    }

    @Test fun aSwipeAfterAWaitingQuestionTakesTheFixThenDeleteTakesOnlyTheSwipedWord() {
        val h = Harness()
        h.typeSentence()
        h.judge.answer = { it.candidates[0].word }
        assertTrue(h.engine.beginSwipe() != null)
        h.engine.endSwipe(listOf("today"))
        h.run()
        assertEquals("I came from work today", h.text)
        h.engine.delete()
        assertEquals("I came from work ", h.text)
    }

    @Test fun aLateFixDoesNotReachIntoASwipedWord() {
        val h = Harness()
        for (w in listOf("I", "came")) { h.tap(w); h.space(); h.run() }
        h.engine.beginSwipe()
        h.engine.endSwipe(listOf("form"))
        h.tap("work"); h.space(); h.run()
        assertEquals("I came form work ", h.text)
        assertTrue(h.judge.asked.none { it.word == "form" })
    }

    @Test fun aMarkAfterALateFrenchFixGoesInAsWithoutOne() {
        val h = Harness()
        h.language = "fr"
        h.engine.configureTyping()
        h.run()
        var chosen = ""
        h.judge.answer = { ask ->
            if (ask.word == "est") ask.candidates[1].word.also { chosen = it } else ask.candidates[0].word
        }
        for (w in listOf("il", "est")) { h.tap(w); h.space(); h.run() }
        h.tap("la"); h.space()
        h.run()
        assertTrue(chosen.isNotEmpty())
        assertEquals("Il $chosen la ", h.text)
        h.engine.type("?")
        assertEquals("the typed space stays, as it does without a late fix", "Il $chosen la ?", h.text)
        h.engine.delete()
        assertEquals("Il $chosen la ", h.text)
    }

    @Test fun passwordAndNoSuggestionFieldsNeverReachTheModel() {
        for (type in listOf(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)) {
            val h = Harness(inputType = type)
            for (w in listOf("i", "came", "form", "work")) { h.tap(w); h.space(); h.run() }
            assertEquals(0, h.loads)
            assertTrue(h.judge.asked.isEmpty())
            assertFalse(h.text, h.text.contains("from"))
        }
    }

    private fun splitting(h: Harness, word: String, to: String) {
        h.judge.answer = { ask -> if (ask.word.equals(word, ignoreCase = true)) to else ask.candidates[0].word }
    }

    private fun Harness.words(vararg words: String) { for (w in words) { tap(w); space(); run() } }

    @Test fun aGluedWordBecomesSeveralAndOneDeletePutsItBack() {
        val h = Harness()
        splitting(h, "szzyou", "see you")
        h.words("szzyou", "tomorrow")
        assertTrue(h.judge.asked.last().candidates.any { it.word == "see you" })
        assertEquals("the capital of the sentence stays", "See you tomorrow ", h.text)
        assertEquals("the cursor stays behind the space", h.text.length, h.editor.cursorStart)
        assertTrue(h.engine.canUndoAutocorrection)
        h.engine.delete()
        assertEquals("Szzyou tomorrow", h.text)
        assertEquals(h.text.length, h.editor.cursorStart)
    }

    @Test fun afterASplitTheNextWordIsReadBesideItsLastPart() {
        val h = Harness()
        splitting(h, "seeyoulqter", "see you later")
        h.words("I", "will", "seeyoulqter", "form", "work")
        assertEquals("I will see you later form work ", h.text)
        val ask = h.judge.asked.last { it.word == "form" }
        assertEquals("I will see you later ", ask.left)
        val m = model("en")
        assertEquals(1.5 * (m.languageCost(m.index("later"), m.index("form")) + m.languageCost(m.index("form"), m.index("work"))),
            ask.candidates[0].lm, 1.5 * 2 * 2.0)
        h.engine.letter("a", h.grid.centres.getValue('a').x, h.grid.centres.getValue('a').y, h.grid)
        assertEquals("I will see you later form work a", h.text)
    }

    @Test fun aSplitRefusedTwiceIsBlocked() {
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        repeat(2) {
            val h = Harness(prefs)
            splitting(h, "szzyou", "see you")
            h.words("I", "will", "szzyou", "tomorrow")
            assertEquals("I will see you tomorrow ", h.text)
            h.engine.delete()
        }
        assertTrue(prefs.blocked("en", "szzyou tomorrow", "see you tomorrow"))
        val third = Harness(prefs)
        splitting(third, "szzyou", "see you")
        third.words("I", "will", "szzyou", "tomorrow")
        assertEquals("I will szzyou tomorrow ", third.text)
    }

    @Test fun aSplitTakesTheApostropheYouType() {
        for (smart in listOf(false, true)) {
            val h = Harness(TypingPreferences(MemoryPrefs()).apply { localCurrency = false; smartQuotes = smart })
            h.language = "fr"
            h.engine.configureTyping()
            h.run()
            splitting(h, "silteplqit", "s'il te plaît")
            h.words("viens", "silteplqit", "demain")
            assertEquals(if (smart) "Viens s\u2019il te plaît demain " else "Viens s'il te plaît demain ", h.text)
            h.engine.delete()
            assertEquals("Viens silteplqit demain", h.text)
        }
    }

    @Test fun aSlipAfterAHeldAccentIsPutRightAndOneDeletePutsItBack() {
        val h = Harness()
        h.language = "fr"
        h.engine.configureTyping()
        h.run()
        splitting(h, "pèrr", "père")
        h.words("mon")
        h.tap("p")
        val e = h.grid.centres.getValue('e')
        h.engine.letter("è", e.x, e.y, h.grid, explicit = true)
        h.tap("rr"); h.space(); h.run()
        h.words("est")
        assertEquals("Mon père est ", h.text)
        h.engine.delete()
        assertEquals("Mon pèrr est", h.text)
    }

    @Test fun aContractionTakesItsCapitalAndTheApostropheYouType() {
        for (smart in listOf(false, true)) {
            val h = Harness(TypingPreferences(MemoryPrefs()).apply { localCurrency = false; smartQuotes = smart })
            splitting(h, "your", "you're")
            h.words("your", "right")
            assertEquals(if (smart) "You’re right " else "You're right ", h.text)
            assertEquals(h.text.length, h.editor.cursorStart)
            h.engine.delete()
            assertEquals("Your right", h.text)
            splitting(h, "id", "i'd")
            h.words("", "id", "like")
            assertTrue(h.text, h.text.endsWith(if (smart) "I’d like " else "I'd like "))
        }
    }

    @Test fun theSplitIndexIsBuiltOnTheBackgroundThreadOnly() {
        val h = Harness(loaded = false)
        assertTrue("typing waits for neither model nor index", h.judge.asked.isEmpty())
        h.tap("szzyou"); h.space(); h.tap("tomorrow"); h.space()
        assertEquals("Szzyou tomorrow ", h.text)
    }

    private fun Harness.mark(value: String) { engine.type(value); now += 80 }

    @Test fun aMarkAsksAboutItsOwnWordAndOneDeletePutsItBack() {
        for (value in listOf(".", ",", "!", "?")) {
            val h = Harness()
            h.words("I", "came")
            h.tap("form"); h.mark(value)
            assertEquals("nothing waits for the model", "I came form$value", h.text)
            h.run()
            assertEquals("I came from$value", h.text)
            assertEquals("the cursor stays behind the mark", h.text.length, h.editor.cursorStart)
            assertEquals("", h.judge.asked.last().next)
            assertTrue(h.engine.canUndoAutocorrection)
            h.engine.delete()
            assertEquals("I came form", h.text.removeSuffix(value))
            assertEquals(h.text.length, h.editor.cursorStart)
        }
    }

    @Test fun theLastWordAloneInTheFieldTakesItsCapitalAndApostrophe() {
        val h = Harness(TypingPreferences(MemoryPrefs()).apply { localCurrency = false; smartQuotes = true })
        splitting(h, "its", "it's")
        h.tap("its"); h.mark("!"); h.run()
        assertEquals("It’s!", h.text)
    }

    @Test fun oneMarkChangesOneWordAtMost() {
        val h = Harness()
        h.words("I", "came", "form")
        h.tap("form"); h.mark("."); h.run()
        assertEquals("I came from form.", h.text)
        // the word before stays: then the last one is asked about too
        val k = Harness()
        k.words("we", "came")
        k.tap("form"); k.mark("."); k.run()
        assertEquals(listOf("came", "form"), k.judge.asked.takeLast(2).map { it.word })
        assertEquals("We came from.", k.text)
    }

    @Test fun theNextKeyOrTheWaitsEndLeavesTheLastWord() {
        val h = Harness()
        h.words("I", "came")
        h.tap("form"); h.mark(","); h.space(); h.run()
        assertEquals("I came form, ", h.text)
        val slow = Harness()
        slow.words("I", "came")
        slow.tap("form"); slow.mark(".")
        slow.now += LateFixer.WAIT_MS
        slow.fireTimers()
        slow.run()
        assertEquals("I came form.", slow.text)
        val moved = Harness()
        moved.words("I", "came")
        moved.tap("form"); moved.mark(".")
        moved.editor.setSelection(2, 2)
        moved.engine.updateSelection(moved.text.length, moved.text.length, 2, 2)
        moved.run()
        assertEquals("I came form.", moved.text)
    }

    @Test fun aSpaceAfterTheChangeAndTheNextWordGoInAsAlways() {
        val h = Harness()
        h.words("I", "came")
        h.tap("form"); h.mark("."); h.run(); h.space(); h.run()
        assertEquals("I came from. ", h.text)
        h.words("work")
        assertTrue(h.text, h.text.startsWith("I came from. ") && h.text.endsWith("ork "))
    }

    @Test fun aPeriodThatTurnsOutToBeInsideAnAddressPutsTheWordBack() {
        for (next in listOf("c", "1", "@", "/")) {
            val h = Harness()
            h.words("see")
            h.tap("form"); h.mark("."); h.run()
            assertEquals("See from.", h.text)
            if (next == "c") h.tap(next) else h.mark(next)
            assertEquals("See form.$next", h.text.lowercase().replaceFirstChar { it.uppercase() })
        }
    }

    @Test fun aLastWordRefusedTwiceIsBlocked() {
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        fun once(): Harness {
            val h = Harness(prefs)
            h.words("I", "came")
            h.tap("form"); h.mark("!"); h.run()
            return h
        }
        repeat(2) { once().engine.delete() }
        assertEquals("I came form!", once().text)
    }

    @Test fun aLineBreakAsksAboutItsWordAsAFullStopDoes() {
        val h = Harness()
        h.open(TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        h.words("I", "came")
        h.tap("form"); h.engine.enter()
        assertEquals("nothing waits for the model", "I came form\n", h.text)
        h.run()
        assertEquals("I came from\n", h.text)
        assertEquals(h.text.length, h.editor.cursorStart)
        h.engine.delete()
        assertEquals("I came form", h.text)
        // The next key ends the wait.
        val quick = Harness()
        quick.open(TEXT, EditorInfo.IME_FLAG_NO_ENTER_ACTION)
        quick.words("I", "came")
        quick.tap("form"); quick.engine.enter(); quick.tap("x"); quick.run()
        assertEquals("I came form\nx", quick.text.lowercase().replaceFirst('i', 'I'))
    }

    @Test fun anEnterThatSendsNeverAsksAndNothingChangesAfterIt() {
        val h = Harness()
        h.open(TEXT, EditorInfo.IME_ACTION_SEND)
        h.words("I", "came")
        val asked = h.judge.asked.size
        h.tap("form"); h.engine.enter()
        assertFalse(h.fixer.waiting)
        h.run()
        assertEquals("I came form", h.text)
        assertEquals(asked, h.judge.asked.size)
        // A question still open when Enter comes is settled before the message goes, never after.
        val open = Harness()
        open.open(TEXT, EditorInfo.IME_ACTION_SEND)
        open.typeSentence()
        open.engine.enter()
        val sent = open.text
        assertFalse(open.fixer.waiting)
        open.run(); open.now += LateFixer.WAIT_MS; open.fireTimers()
        assertEquals(sent, open.text)
    }

    @Test fun marksInAddressAndPasswordFieldsAskNothing() {
        for (type in listOf(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)) {
            val h = Harness(inputType = type)
            h.tap("form"); h.mark("."); h.run()
            assertTrue(h.judge.asked.isEmpty())
            assertTrue(h.text, h.text.equals("form.", ignoreCase = true))
        }
    }

    @Test fun withoutTheModelAMarkLeavesItsWord() {
        val h = Harness(loadFails = true)
        h.words("I", "came")
        h.tap("form"); h.mark("."); h.run()
        assertEquals("I came form.", h.text)
    }
}
