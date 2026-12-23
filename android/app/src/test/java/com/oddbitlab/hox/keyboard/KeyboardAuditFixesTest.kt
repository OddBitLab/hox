package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.AdaptiveTouch
import com.oddbitlab.hox.typing.KeyGrid
import com.oddbitlab.hox.typing.KeyPoint
import com.oddbitlab.hox.typing.KeyRect
import com.oddbitlab.hox.typing.PersonalWords
import com.oddbitlab.hox.typing.SpatialDecoder
import com.oddbitlab.hox.typing.Suggestion
import com.oddbitlab.hox.typing.TouchPlane
import com.oddbitlab.hox.typing.TypingModel
import com.oddbitlab.hox.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardAuditFixesTest {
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
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) edits[key] = values?.toSet() }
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

    /** Simulates an Android InputConnection whose selection updates and surrounding-text visibility can lag behind commits. */
    private class FakeEditor(
        initial: String = "",
        selStart: Int = initial.length,
        selEnd: Int = initial.length,
        var lagBeforeReadOnCommit: Boolean = false,
    ) : KeyboardTextTarget {
        val text = StringBuilder(initial)
        // The editor's own cursor, always valid; the engine may know nothing of it (initialSelStart -1).
        var cursorStart = selStart.coerceIn(0, initial.length)
        var cursorEnd = selEnd.coerceIn(0, initial.length)
        /** False: getTextBeforeCursor answers null, as a WebView or canvas bridge may. */
        var readsBefore = true
        var staleSnapshotBefore: String? = null
        val selections = ArrayList<Pair<Int, Int>>()
        override val connected = true

        override fun before(length: Int): String? {
            if (!readsBefore) return null
            val snap = staleSnapshotBefore
            if (snap != null) return snap.takeLast(length)
            return text.substring(0, cursorStart).takeLast(length)
        }

        override fun after(length: Int): String =
            text.substring(cursorEnd, minOf(text.length, cursorEnd + length))

        override fun selected(): String =
            if (cursorStart == cursorEnd) "" else text.substring(minOf(cursorStart, cursorEnd), maxOf(cursorStart, cursorEnd))

        override fun capsMode(mask: Int): Int {
            val beforeText = before(64) ?: ""
            return if (beforeText.isEmpty() || beforeText.endsWith(". ") || beforeText.endsWith("\n")) mask else 0
        }

        override fun commit(text: String): Boolean {
            val preCommitBefore = this.text.substring(0, minOf(cursorStart, cursorEnd))
            val lo = minOf(cursorStart, cursorEnd)
            val hi = maxOf(cursorStart, cursorEnd)
            this.text.replace(lo, hi, text)
            cursorStart = lo + text.length
            cursorEnd = cursorStart
            if (lagBeforeReadOnCommit) staleSnapshotBefore = preCommitBefore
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
            repeat(count) {
                if (idx <= 0) return@repeat
                idx = Character.offsetByCodePoints(text, idx, -1)
            }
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
            return selections.add(cursorStart to cursorEnd)
        }

        override fun performEditorAction(id: Int) = true
        override fun sendKey(code: Int) {}

        fun flushHostBefore() {
            staleSnapshotBefore = null
        }
    }

    private class RecordingSurface : KeyboardSurface {
        var lastPage: KeyboardPage? = null
        var lastShown: List<Suggestion?> = emptyList()
        override fun showPage(page: KeyboardPage) { lastPage = page }
        override fun shown(slots: List<Suggestion?>) { lastShown = slots }
        override fun undoDictation(shown: Boolean) {}
    }

    private companion object {
        val loadedModels = HashMap<String, TypingModel>()
        fun model(lang: String): TypingModel = loadedModels.getOrPut(lang) {
            TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)
        }

        fun layoutGrid(lang: String = "en"): KeyGrid {
            val rows = KeyboardLetters.rows(lang)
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
            val plane = TouchPlane("38|portrait|", keys.toCharArray(), caps.toTypedArray(), cells.toTypedArray(), rowIdx.toIntArray(), 40.0, 56.0)
            return KeyGrid(centres, 40.0, 56.0, KeyRect(64.0, 212.0, 304.0, 257.0), plane)
        }
    }

    private class Harness(
        initial: String = "",
        selStart: Int = initial.length,
        selEnd: Int = initial.length,
        var lang: Spoken = Spoken.English,
        val adaptive: AdaptiveTouch? = null,
    ) {
        // Hox turns Local currency on by default; it reads android.os.LocaleList, a stub in JVM unit tests.
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        val editor = FakeEditor(initial, selStart, selEnd)
        val surface = RecordingSurface()
        var now = 1_000L
        val grid = layoutGrid(lang.layoutCode)
        val engine = KeyboardEngine(
            target = editor,
            feedback = prefs,
            layoutLanguage = { lang },
            typingLanguage = { lang.layoutCode },
            loadDecoder = { SpatialDecoder(model(it)) },
            clock = { now },
            main = null,
            adaptiveTouch = { adaptive },
        ).also {
            it.surface = surface
            val info = EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                initialSelStart = selStart
                initialSelEnd = selEnd
            }
            it.startInput(info)
            it.configureTyping()
        }

        fun tap(word: String) {
            for (ch in word) {
                val lower = ch.lowercaseChar()
                val p = grid.centres.getValue(lower)
                val s = if (engine.uppercase) ch.uppercaseChar().toString() else ch.toString()
                engine.letter(s, p.x, p.y, grid)
                now += 80
            }
        }
    }

    @Test fun optimisticSelectionCollapseFixesDoubleDeleteAndAutocorrectBeforeHostEcho() {
        // 1. Select "world" in "Hello world", press Delete twice BEFORE onUpdateSelection arrives.
        val del = Harness("Hello world", selStart = 6, selEnd = 11)
        del.engine.delete()
        assertEquals("Hello ", del.editor.text.toString())
        assertEquals(6, del.engine.selectionStart)
        assertEquals(6, del.engine.selectionEnd)
        // Second Delete before any host onUpdateSelection must remove the space before 6, not no-op on stale selection.
        del.engine.delete()
        assertEquals("Hello", del.editor.text.toString())

        // 2. Select "world" in "Hello world", type "teh" and press Space BEFORE onUpdateSelection arrives.
        val replaceSel = Harness("Hello world", selStart = 6, selEnd = 11)
        replaceSel.tap("teh")
        replaceSel.engine.space()
        assertEquals("Hello the ", replaceSel.editor.text.toString())
    }

    @Test fun laggedSelectionEchoesAndHostPrefixMutationsDoNotWipeActiveWord() {
        val h = Harness("Wait -- ")
        // Start at caret 8 ("Wait -- "), type "teh" rapidly -> pending carets 9, 10, 11.
        h.tap("teh")
        // Host echoes lagged intermediate caret 9 ("t") while "eh" is still queued.
        h.engine.updateSelection(8, 8, 9, 9)
        // Host also replaces "--" with "—" earlier in the line (shifting offsets by -1 -> caret 10 instead of 11).
        h.editor.text.replace(5, 7, "—")
        h.editor.cursorStart = 10
        h.editor.cursorEnd = 10
        h.engine.updateSelection(9, 9, 10, 10)
        // Space still autocorrects "teh" -> "the "!
        h.engine.space()
        assertEquals("Wait — the ", h.editor.text.toString())
    }

    @Test fun localPostCommitAnchorsKeepDoubleSpacePickPunctuationAndSwipeDeleteWorkingInAsyncEditors() {
        // Double-space period when before() lags right after the first space commit.
        val ds = Harness("Hello")
        ds.editor.lagBeforeReadOnCommit = true
        ds.engine.space()
        // At commit time before() returned stale "Hello", but spaceAnchor was derived locally as "Hello ".
        ds.editor.flushHostBefore()
        ds.now += 150
        ds.engine.space()
        assertEquals("Hello. ", ds.editor.text.toString())

        // Picked suggestion + comma when before() lags right after pickSuggestion's commit.
        val pick = Harness("")
        pick.tap("hel")
        pick.editor.lagBeforeReadOnCommit = true
        pick.engine.pickSuggestion("Hello")
        pick.editor.flushHostBefore()
        pick.engine.type(",")
        assertEquals("Hello,", pick.editor.text.toString())

        // Swiped word + Backspace whole-word delete when before() lags right after endSwipe's commit.
        val sw = Harness("Hello")
        sw.editor.lagBeforeReadOnCommit = true
        assertNotNull(sw.engine.beginSwipe())
        sw.engine.endSwipe(listOf("world", "would"))
        assertEquals("Hello world", sw.editor.text.toString())
        sw.editor.flushHostBefore()
        sw.engine.delete()
        assertEquals("Hello ", sw.editor.text.toString())
    }

    @Test fun deleteSlideAndCursorSlideClampStaleOffsetsAndRestoreSelectionAtZero() {
        val editor = FakeEditor("hello world", selStart = 11, selEnd = 11)
        // Stale cursor (2) smaller than before.length (11) must never pass negative selection start.
        val deleteSlide = DeleteSlide(editor, cursor = 2, before = "hello world")
        deleteSlide.select(1)
        assertEquals(6 to 11, editor.selections.last())
        deleteSlide.select(2)
        assertEquals(0 to 11, editor.selections.last())

        // CursorSlide starting from an initial selection (3..7): sliding left (-1) then back to 0 restores (3..7).
        val selEditor = FakeEditor("abcdefghij", selStart = 3, selEnd = 7)
        val cursorSlide = CursorSlide(selEditor, start = 3, end = 7, readable = true)
        cursorSlide.moveTo(-1)
        assertEquals(2 to 2, selEditor.selections.last())
        cursorSlide.moveTo(0)
        assertEquals(3 to 7, selEditor.selections.last())
    }

    @Test fun slidesReportOnlyRealStepsForTheirTicks() {
        // Labs › Keyboard › Tick while sliding (#3453) ticks only when a step changed something.
        val editor = FakeEditor("ab cd", selStart = 5, selEnd = 5)
        val cursor = CursorSlide(editor, start = 5, end = 5, readable = true)
        assertTrue(cursor.moveTo(-1)); assertFalse(cursor.moveTo(-1))
        assertTrue(cursor.moveTo(-5)); assertFalse(cursor.moveTo(-9))  // already at the start
        assertFalse(cursor.moveTo(-5)); assertTrue(cursor.moveTo(0)); assertFalse(cursor.moveTo(3))  // at the end
        val delete = DeleteSlide(editor, cursor = 5, before = "ab cd")
        assertTrue(delete.select(1)); assertFalse(delete.select(1))
        assertTrue(delete.select(2)); assertFalse(delete.select(5))  // no more words
        assertTrue(delete.select(0))
    }

    @Test fun shiftPlusSymbolsChordNeverJumpsToMoreSymbolsOrLocksAllCaps() {
        val h = Harness("hello ")
        assertFalse(h.engine.uppercase)
        // Hold Shift, tap ?123 (mode()), then Shift receives ACTION_CANCEL -> shiftUp().
        h.engine.shiftDown()
        assertTrue(h.engine.uppercase)
        h.engine.mode()
        assertEquals(true, h.surface.lastPage?.symbols)
        assertEquals(false, h.surface.lastPage?.more)
        // Cancelled Shift lift must NOT flip to =< (more = true) and must release shift.held.
        h.engine.shiftUp()
        assertEquals(true, h.surface.lastPage?.symbols)
        assertEquals(false, h.surface.lastPage?.more)
        // Dedicated symbol-page switch toggles =< and back.
        h.engine.moreSymbols()
        assertEquals(true, h.surface.lastPage?.more)
        h.engine.moreSymbols()
        assertEquals(false, h.surface.lastPage?.more)
        // Returning to ABC must NOT leave Shift stuck in uppercase!
        h.engine.mode()
        assertEquals(false, h.surface.lastPage?.symbols)
        assertFalse(h.engine.uppercase)
    }

    @Test fun holdingDeleteDuringEmojiSearchNeverDeletesAppText() {
        val h = Harness("Important message")
        h.prefs.deleteWords = true
        val query = EmojiQuery(changed = {}, done = {})
        h.engine.searchEmoji(query)
        h.engine.type("smile")
        assertEquals("smile", query.text)
        // deleteWord() must return -1 so the app's text behind Emoji Search is completely untouched.
        assertEquals(-1, h.engine.deleteWord())
        assertEquals("Important message", h.editor.text.toString())
        // Single delete edits the emoji query only.
        h.engine.delete()
        assertEquals("smil", query.text)
        assertEquals("Important message", h.editor.text.toString())
    }

    @Test fun rolloverFlushCommitsHeldKeyBeforeOutOfPlaneActionWithoutDoubleTyping() {
        val events = ArrayList<String>()
        val roll = Rollover()
        roll.down("a") { events += "a" }
        // Strip suggestion tap flushes rollover first.
        roll.flush()
        events += "pick"
        // Finger lifting off "a" afterward must return false so "a" is not typed a second time.
        if (roll.up("a")) events += "a-again"
        assertEquals(listOf("a", "pick"), events)
    }

    @Test fun punctuationAutocorrectSupportsBackspaceUndoAndBlocksRepeatedRejections() {
        val h = Harness("say ")
        h.tap("teh")
        h.engine.type(".")
        assertEquals("say the.", h.editor.text.toString())
        assertTrue(h.engine.canUndoAutocorrection)

        // Backspace immediately reverts "the." back to "teh".
        h.engine.delete()
        assertEquals("say teh", h.editor.text.toString())
        // Typing "." again keeps the restored word as "teh.".
        h.engine.type(".")
        assertEquals("say teh.", h.editor.text.toString())

        // Rejecting the same correction a second time blocks it permanently.
        h.engine.type(" ")
        h.tap("teh")
        h.engine.type(",")
        assertEquals("say teh. the,", h.editor.text.toString())
        h.engine.delete()
        assertEquals("say teh. teh", h.editor.text.toString())
        assertTrue(h.prefs.blocked("en", "teh", "the"))

        h.engine.type("!")
        assertEquals("say teh. teh!", h.editor.text.toString())
    }

    @Test fun periodDoesNotDamageAddressesDomainsOrFilenamesWhileKeepingSentenceCapitals() {
        fun typeChars(h: Harness, text: String) {
            for (ch in text) when {
                ch.isLetter() -> h.tap(ch.toString())
                ch == ' ' -> h.engine.space()
                else -> h.engine.type(ch.toString())
            }
        }
        val email = Harness("email ")
        typeChars(email, "alice.smith@example.com")
        assertEquals("email alice.smith@example.com", email.editor.text.toString())

        val domain = Harness("visit ")
        typeChars(domain, "github.com")
        assertEquals("visit github.com", domain.editor.text.toString())

        val file = Harness("open ")
        typeChars(file, "paris.txt")
        assertEquals("open paris.txt", file.editor.text.toString())

        val typoFile = Harness("open ")
        typeChars(typoFile, "teh.txt")
        assertEquals("open teh.txt", typoFile.editor.text.toString())

        // A message sent with the app's own button right after the full stop has its capital already.
        val sentenceSent = Harness("I met ")
        typeChars(sentenceSent, "alice.")
        assertEquals("I met Alice.", sentenceSent.editor.text.toString())

        val sentenceSpace = Harness("I met ")
        typeChars(sentenceSpace, "alice. ")
        assertEquals("I met Alice. ", sentenceSpace.editor.text.toString())

        val sentenceEnter = Harness("I met ")
        typeChars(sentenceEnter, "alice.")
        sentenceEnter.engine.enter()
        assertEquals("I met Alice.", sentenceEnter.editor.text.toString())

        val sentenceNewLine = Harness("I met ")
        sentenceNewLine.engine.startInput(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            imeOptions = EditorInfo.IME_FLAG_NO_ENTER_ACTION
            initialSelStart = 6
            initialSelEnd = 6
        })
        sentenceNewLine.engine.configureTyping()
        typeChars(sentenceNewLine, "alice.")
        sentenceNewLine.engine.enter()
        assertEquals("I met Alice.\n", sentenceNewLine.editor.text.toString())
    }

    @Test fun explicitApostropheKeepsContractionTrackingWhilePreservingFrenchElisions() {
        val en = Harness("we ")
        en.tap("don")
        en.engine.quote('\'')
        assertTrue("don' keeps completions", en.surface.lastShown.filterNotNull().any { it.text.equals("don't", ignoreCase = true) })
        // Backspace after apostrophe removes only the apostrophe and keeps "don" tracked.
        en.engine.delete()
        assertEquals("we don", en.editor.text.toString())
        en.engine.quote('\'')
        en.tap("t")
        en.engine.space()
        assertEquals("we don't ", en.editor.text.toString())

        // French elision "l'" still starts a fresh word so "l'hpmme" autocorrects "hpmme" -> "homme".
        val fr = Harness("", lang = Spoken.French)
        fr.tap("l")
        fr.engine.quote('\'')
        fr.tap("hpmme")
        fr.engine.space()
        assertEquals("L'homme ", fr.editor.text.toString())
    }

    // Labs › Keyboard › Smart quotes: a quote before a digit stands for dropped digits, so it closes ("anni ’80"),
    // while a quote before a word still opens.
    @Test fun aDecadesQuoteClosesOnceItsDigitIsTyped() {
        val it = Harness("anni ", lang = Spoken.Italian)
        it.prefs.smartQuotes = true
        it.engine.quote('\'')
        assertEquals("anni ‘", it.editor.text.toString())
        it.engine.type("8"); it.engine.type("0")
        assertEquals("anni ’80", it.editor.text.toString())
        val en = Harness("he said ")
        en.prefs.smartQuotes = true
        en.engine.quote('\'')
        en.tap("hi")
        assertEquals("he said ‘hi", en.editor.text.toString())
    }

    @Test fun blockedFixPreservesWordForNextWordRevisionAndSentenceStartSwipeKeepsIPhoneCasing() {
        val h = Harness("Yes ")
        // Suppose user blocked "well" -> something else; "well" must still stay remembered so "well see" -> "we'll see".
        h.prefs.undo("en", "well", "we'll")
        h.prefs.undo("en", "well", "we'll")
        // Even with a blocked single-word entry, a valid context revision or sentence-start brand casing works:
        val sw = Harness("")
        assertNotNull(sw.engine.beginSwipe())
        sw.engine.endSwipe(listOf("iphone", "phone"))
        assertEquals("iPhone", sw.editor.text.toString())
    }

    private fun legacyPairKey(language: String, original: String, replacement: String): String {
        val bytes = (language + "\u0000" + original.lowercase(java.util.Locale.ROOT).replace('\u2019', '\'') + "\u0000" +
            replacement.lowercase(java.util.Locale.ROOT).replace('\u2019', '\'')).toByteArray()
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    @Test fun blockedPairKeyIsCachedButTheStoredKeyFormatAndRejectionsStayTheSame() {
        val prefs = MemoryPrefs()
        val typing = TypingPreferences(prefs)
        val key = legacyPairKey("en", "teh", "the")
        assertFalse(typing.blocked("en", "teh", "the"))
        typing.undo("en", "teh", "the")
        assertFalse("one rejection is not blocked yet", typing.blocked("en", "teh", "the"))
        typing.undo("en", "teh", "the")
        assertTrue("the cached pair still reads the updated count", typing.blocked("en", "teh", "the"))
        assertEquals("old blocked entries keep matching", 2, prefs.getInt(key, 0))

        // Curly apostrophes and case share the historical hash, with or without a cached triple for that spelling.
        val curlyKey = legacyPairKey("en", "Don\u2019t", "DONT")
        typing.undo("en", "Don\u2019t", "DONT")
        typing.undo("en", "don't", "dont")
        assertEquals(2, prefs.getInt(curlyKey, 0))
        assertTrue(typing.blocked("en", "DON\u2019T", "dont"))

        val cacheField = TypingPreferences::class.java.getDeclaredField("pairCache")
        cacheField.isAccessible = true
        val cache = cacheField.get(typing) as Map<*, *>
        for (i in 0 until 100) typing.blocked("en", "word$i", "fix$i")
        assertTrue("the pair cache stays bounded", cache.isNotEmpty() && cache.size <= 64)
    }

    @Test fun enterTeachesAdaptiveTouchBeforeResettingWord() {
        val adaptive = AdaptiveTouch()
        val h = Harness("", adaptive = adaptive)
        h.prefs.adaptiveTouch = true
        // Word 1 ("the ") followed by Word 2 ("cat") ended with Enter must admit Word 1's weak taps!
        h.tap("the")
        h.engine.space()
        assertEquals(0, adaptive.taps)
        h.tap("cat")
        h.engine.enter()
        assertTrue("Enter teaches AdaptiveTouch for the preceding stood word", adaptive.taps > 0)
    }

    @Test fun swipeStrokeNormalizesVerticalTravelByPitchYAndDictationFieldKeepsSameEditorRestart() {
        val stroke = SwipeStroke(0)
        stroke.add(100.0, 100.0, 0.0)
        // Move 45 px vertically on a 40x60 pitch grid: 45 px > pitchX (40), but only 0.75 * pitchY (< 1.0 pitch!).
        stroke.add(100.0, 145.0, 0.05)
        assertEquals(0.75, stroke.travelledPitches(40.0, 60.0), 1e-6)
        assertTrue(stroke.withinPitches(1.0, 40.0, 60.0))

        // DictationField: in-place restart on the same editor keeps current; normal start increments current.
        val field = DictationField()
        field.started("app.chat")
        val id = field.current
        field.started("app.chat", sameField = true)
        assertEquals(id, field.current)
        assertTrue(field.takes(id, connected = true, secure = false))
        field.started("app.chat", sameField = false)
        assertFalse(field.takes(id, connected = true, secure = false))
    }

    // Settings › Keyboard › Second typing language: a sentence that turns out English reads its first words again.
    private fun bilingual(): Harness = Harness(lang = Spoken.French).also {
        it.prefs.secondLanguage = Spoken.English
        it.engine.configureTyping()
    }

    private fun Harness.typed(vararg words: String): String {
        for (w in words) { tap(w); engine.space() }
        return editor.text.toString()
    }

    @Test fun anEnglishSentenceRereadsTheWordsFrenchReadFirst() {
        assertEquals("Can't you do ", bilingual().typed("cannt", "you", "do"))
    }

    @Test fun aFrenchSentenceKeepsItsWords() {
        assertEquals("Je pense que ça va ", bilingual().typed("je", "pense", "que", "ca", "va"))
    }

    @Test fun aWordBeforeTheSentenceIsNeverReadAgain() {
        val h = bilingual()
        h.tap("cannt")
        h.engine.type(".")
        h.engine.space()
        assertEquals("cant. you do ", h.typed("you", "do").lowercase())
    }

    private fun Harness.swipe(vararg words: String): String {
        for (w in words) engine.beginSwipe().let { assertNotNull(it); engine.endSwipe(listOf(w), it!!.reader) }
        return editor.text.toString()
    }
    /** A finger drawn over [words]' keys, read as the keyboard reads it at lift. */
    private fun Harness.drawn(vararg words: String): String {
        for (w in words) {
            val s = engine.beginSwipe()!!
            val keys = w.map { grid.centres.getValue(it) }
            val path = listOf(keys[0]) + keys.zipWithNext().flatMap { (a, b) ->
                (1..6).map { KeyPoint(a.x + (b.x - a.x) * it / 6, a.y + (b.y - a.y) * it / 6) } }
            val read = s.reader.read(DoubleArray(path.size) { path[it].x }, DoubleArray(path.size) { path[it].y },
                DoubleArray(path.size) { it * .015 }, path.size, grid, s.previous, s.other)
            engine.endSwipe(read.words, read.by)
        }
        return editor.text.toString()
    }
    private fun Harness.swipeLanguage(): String? =
        engine.beginSwipe()?.reader?.model?.language.also { engine.cancelSwipe() }

    @Test fun aSwipeReadsWithTheLanguageOfTheSentenceBeforeIt() {
        val h = bilingual()
        h.swipe("you", "are")
        assertEquals("en", h.swipeLanguage())
        // A French sentence after it goes back to French, and a shared word changes nothing.
        h.engine.type(".")
        h.swipe("je", "pense")
        assertEquals("fr", h.swipeLanguage())
        val shared = bilingual()
        shared.swipe("taxi")
        assertEquals("fr", shared.swipeLanguage())
        // The strip and the next tapped word follow the same list.
        val next = bilingual()
        next.swipe("you", "are")
        next.swipeLanguage()
        next.tap("cannt"); next.engine.space()
        assertTrue(next.editor.text.toString(), next.editor.text.toString().endsWith(" can't "))
    }

    @Test fun theFirstSwipedWordIsReadInEitherLanguage() {
        assertEquals("Hello how are you today", bilingual().drawn("hello", "how", "are", "you", "today"))
        assertEquals("Bonjour tu vas bien", bilingual().drawn("bonjour", "tu", "vas", "bien"))
        // From one language to the other and back, a sentence each.
        val h = bilingual()
        h.drawn("thank", "you"); h.engine.type("."); h.drawn("merci", "beaucoup"); h.engine.type("."); h.drawn("hello")
        assertEquals("Thank you. Merci beaucoup. Hello", h.editor.text.toString())
        // Once the sentence is clear, one list reads: no second decode.
        assertNotNull(bilingual().engine.beginSwipe()!!.other)
        assertNull(bilingual().also { it.swipe("je", "pense") }.engine.beginSwipe()!!.other)
    }

    @Test fun withoutASecondLanguageASwipeKeepsItsList() {
        val h = Harness(lang = Spoken.French)
        h.swipe("you", "are", "the")
        assertEquals("fr", h.swipeLanguage())
        assertNull(h.engine.beginSwipe()!!.other)
    }

    // French typography: the space before ? ! ; : after a word that brought its own space.
    private val narrow = '\u202F'
    private val noBreak = '\u00A0'
    private fun Harness.picked(word: String): Harness { tap(word.take(3)); engine.pickSuggestion(word); return this }
    private fun Harness.marks(marks: String): String { for (m in marks) engine.type(m.toString()); return editor.text.toString() }
    private fun Harness.field(type: Int): Harness {
        engine.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or type; initialSelStart = editor.cursorStart; initialSelEnd = editor.cursorEnd })
        engine.configureTyping(); return this
    }
    private fun french() = Harness(lang = Spoken.French)

    @Test fun frenchMarksKeepTheirSpaceAfterAPickedOrSwipedWord() {
        for ((mark, space) in listOf('?' to narrow, '!' to narrow, ';' to narrow, ':' to noBreak)) {
            assertEquals("Bonjour$space$mark", french().picked("Bonjour").marks("$mark"))
            assertEquals("Bonjour$space$mark", french().also { it.swipe("bonjour") }.marks("$mark"))
        }
        for (mark in listOf(',', '.', ')')) {
            assertEquals("Bonjour$mark", french().picked("Bonjour").marks("$mark"))
            assertEquals("Bonjour$mark", french().also { it.swipe("bonjour") }.marks("$mark"))
        }
        assertEquals("Bonjour$narrow?!", french().picked("Bonjour").marks("?!"))
        assertEquals("Bonjour$narrow!!!", french().also { it.swipe("bonjour") }.marks("!!!"))
        assertEquals("Bonjour...", french().picked("Bonjour").marks("..."))
        assertEquals("Bonjour$noBreak:)", french().picked("Bonjour").marks(":)"))
        // The next word follows as ever.
        val next = french().picked("Bonjour"); next.marks("!"); next.swipe("ça")
        assertEquals("Bonjour$narrow! Ça", next.editor.text.toString())
    }

    @Test fun frenchMarksKeepTheirSpaceFromTheSymbolPage() {
        for ((mark, space) in listOf('?' to narrow, '!' to narrow, ';' to narrow, ':' to noBreak)) {
            for (h in listOf(french().picked("Bonjour"), french().also { it.swipe("bonjour") })) {
                h.engine.mode()
                assertEquals("Bonjour$space$mark", h.marks("$mark"))
                h.engine.delete()
                assertEquals("Bonjour", h.editor.text.toString())
            }
            // There and back, the word is still the one that just ended.
            val back = french().also { it.swipe("bonjour") }; back.engine.mode(); back.engine.mode()
            assertEquals("Bonjour$space$mark", back.marks("$mark"))
        }
        // Everything else on that page types as before.
        val digit = french().picked("Bonjour"); digit.engine.mode()
        assertEquals("Bonjour 8:", digit.marks("8:"))
        val address = french().field(InputType.TYPE_TEXT_VARIATION_URI).also { it.swipe("bonjour") }; address.engine.mode()
        assertEquals("bonjour:", address.marks(":"))
        val english = Harness().also { it.swipe("hello") }; english.engine.mode()
        assertEquals("Hello!", english.marks("!"))
    }

    @Test fun typedTextTimesAndAddressesKeepTheirMarks() {
        val typed = french(); typed.tap("bonjour")
        assertEquals("Bonjour?", typed.marks("?"))
        assertEquals("10:30", french().marks("10:30"))
        assertEquals("https:", french().picked("https").marks(":"))
    }

    @Test fun englishAndExactFieldsKeepMarksAgainstTheWord() {
        for (mark in "?!;:") {
            assertEquals("Hello$mark", Harness().picked("Hello").marks("$mark"))
            assertEquals("Hello$mark", Harness().also { it.swipe("hello") }.marks("$mark"))
            for (type in listOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)) {
                assertEquals("bonjour$mark", french().field(type).picked("bonjour").marks("$mark"))
                assertEquals("bonjour$mark", french().field(type).also { it.swipe("bonjour") }.marks("$mark"))
            }
            for (type in listOf(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD))
                assertEquals("$mark", french().field(type).marks("$mark"))
            // The second typing language decides, not the layout.
            val english = bilingual(); english.typed("you", "are"); english.picked("here")
            assertEquals("You are here$mark", english.marks("$mark"))
        }
    }

    @Test fun deleteTakesBackAFrenchMarkWithTheSpaceItBrought() {
        for (h in listOf(french().picked("Bonjour"), french().also { it.swipe("bonjour") })) {
            h.marks("?"); h.engine.delete()
            assertEquals("Bonjour", h.editor.text.toString())
            h.engine.delete()
            assertEquals("Bonjou", h.editor.text.toString())
        }
        // Later deletes go a character at a time.
        val later = french().picked("Bonjour"); later.marks("?!"); later.engine.delete()
        assertEquals("Bonjour$narrow?", later.editor.text.toString())
    }

    @Test fun unreadyPrimaryLanguageUsesStandInUntilPrepared() {
        var ready = false
        val loaded = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
        val editor = FakeEditor("", 0, 0)
        val surface = RecordingSurface()
        val engine = KeyboardEngine(
            target = editor,
            feedback = prefs,
            layoutLanguage = { Spoken.German },
            typingLanguage = { "de" },
            loadDecoder = { lang -> loaded += lang; SpatialDecoder(model(lang)) },
            clock = { 1_000L },
            main = null,
            isLanguageReady = { it == "en" || ready },
            prepareLanguage = { prepared += it },
        ).also {
            it.surface = surface
            it.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
            it.configureTyping()
        }
        assertEquals(listOf("en"), loaded)
        assertEquals(listOf("de"), prepared)

        // While "de" is not ready, English must not autocorrect German text.
        val grid = layoutGrid("de")
        for (ch in "dont") {
            val p = grid.centres.getValue(ch)
            engine.letter(ch.toString(), p.x, p.y, grid)
        }
        engine.space()
        assertEquals("dont ", editor.text.toString())

        // Once extraction finishes, reconfiguring loads "de".
        ready = true
        engine.configureTyping(keepWord = true)
        assertTrue("de" in loaded)
    }

    @Test fun unreadySecondLanguageDefersPairingUntilPrepared() {
        var ready = false
        val loaded = mutableListOf<String>()
        val prepared = mutableListOf<String>()
        val prefs = TypingPreferences(MemoryPrefs()).apply {
            localCurrency = false
            secondLanguage = Spoken.German
        }
        val engine = KeyboardEngine(
            target = FakeEditor("", 0, 0),
            feedback = prefs,
            layoutLanguage = { Spoken.English },
            typingLanguage = { "en" },
            loadDecoder = { lang -> loaded += lang; SpatialDecoder(model(lang)) },
            clock = { 1_000L },
            main = null,
            isLanguageReady = { it == "en" || ready },
            prepareLanguage = { prepared += it },
        ).also {
            it.surface = RecordingSurface()
            it.startInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
            it.configureTyping()
        }
        assertEquals(listOf("en"), loaded)
        assertEquals(listOf("de"), prepared)

        ready = true
        engine.configureTyping(keepWord = true)
        assertEquals(listOf("en", "de"), loaded)
    }

    @Test fun enterDoesNotExpandATextShortcutInAnAddressField() {
        val grid = layoutGrid()
        fun shortcutted(inputType: Int): Pair<KeyboardEngine, FakeEditor> {
            val prefs = TypingPreferences(MemoryPrefs()).apply { localCurrency = false }
            val editor = FakeEditor("")
            val engine = KeyboardEngine(
                target = editor,
                feedback = prefs,
                layoutLanguage = { Spoken.English },
                typingLanguage = { "en" },
                loadDecoder = { SpatialDecoder(model(it)) },
                readPersonal = { m -> PersonalWords(m, emptyList(), mapOf("myem" to "my@email.com")) },
                clock = { 1_000L },
                main = null,
            ).also { it.surface = RecordingSurface() }
            engine.startInput(EditorInfo().apply {
                this.inputType = inputType
                initialSelStart = 0
                initialSelEnd = 0
            })
            engine.configureTyping()
            return engine to editor
        }
        fun typeMyem(engine: KeyboardEngine) {
            for (ch in "myem") {
                val p = grid.centres.getValue(ch)
                engine.letter(ch.toString(), p.x, p.y, grid)
            }
        }
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        // Enter in a web address field keeps the shortcut as typed.
        val (enterUri, enterEditor) = shortcutted(uri)
        typeMyem(enterUri)
        enterUri.enter()
        assertEquals("myem", enterEditor.text.toString())
        // Space and marks already keep it.
        val (spaceUri, spaceEditor) = shortcutted(uri)
        typeMyem(spaceUri)
        spaceUri.space()
        assertEquals("myem ", spaceEditor.text.toString())
        val (markUri, markEditor) = shortcutted(uri)
        typeMyem(markUri)
        markUri.type(".")
        assertEquals("myem.", markEditor.text.toString())
        // A normal field still expands the shortcut on Enter.
        val (enterPlain, plainEditor) = shortcutted(InputType.TYPE_CLASS_TEXT)
        typeMyem(enterPlain)
        enterPlain.enter()
        assertEquals("my@email.com", plainEditor.text.toString())
    }

    @Test fun deleteWhatHoxLearnedClearsATwiceRejectedCorrection() {
        val h = Harness("say ")
        // Reject "teh" -> "the" twice, as the rejection-memory test does.
        h.tap("teh")
        h.engine.type(".")
        assertEquals("say the.", h.editor.text.toString())
        h.engine.delete()
        h.engine.type(".")
        h.engine.type(" ")
        h.tap("teh")
        h.engine.type(",")
        assertEquals("say teh. the,", h.editor.text.toString())
        h.engine.delete()
        assertTrue(h.prefs.blocked("en", "teh", "the"))
        h.engine.type("!")
        assertEquals("say teh. teh!", h.editor.text.toString())
        // "Delete what Hox learned" clears what the typing preferences hold for it.
        h.prefs.forgetFastTapsGain()
        h.prefs.forgetRefusedCorrections()
        assertFalse("a twice-refused correction must come back after Delete what Hox learned",
            h.prefs.blocked("en", "teh", "the"))
        // And the correction fires again on a freshly typed word.
        h.engine.type(" ")
        h.tap("teh")
        h.engine.type(" ")
        assertEquals("say teh. teh! the ", h.editor.text.toString())
    }

    @Test fun aPickHeldMidTextDeletesAndSpacesLikeARealEditor() {
        // "hello  world" with the cursor between the spaces: type, pick, and the picked word holds its
        // space because one already follows the cursor.
        val h = Harness("hello  world", selStart = 6, selEnd = 6)
        h.tap("beau")
        h.engine.pickSuggestion("beautiful")
        assertEquals("hello beautiful world", h.editor.text.toString())
        // Delete removes a character (it used to do nothing), and the held space stays for the next word.
        h.engine.delete()
        assertEquals("hello beautifu world", h.editor.text.toString())
        h.tap("x")
        assertEquals("hello beautifu x world", h.editor.text.toString())
        // A space press puts the held space in where it can be seen, and a quick second press is the
        // double-space period, keeping the one space that already follows the cursor.
        val s = Harness("hello  world", selStart = 6, selEnd = 6)
        s.tap("beau")
        s.engine.pickSuggestion("beautiful")
        s.engine.space()
        assertEquals("hello beautiful  world", s.editor.text.toString())
        s.now += 150
        s.engine.space()
        assertEquals("hello beautiful. world", s.editor.text.toString())
        s.tap("x")
        assertEquals("hello beautiful. x world", s.editor.text.toString())
    }

    @Test fun aNumberRowDigitDoesNotEatATappedShift() {
        val h = Harness("say ")
        h.tap("a")                                   // consume the field-start auto-capital
        h.engine.shiftDown(); h.engine.shiftUp()     // one tap: one capital wanted
        assertTrue(h.engine.uppercase)
        h.engine.type("1")                           // what the number row's digit key calls
        assertTrue("a digit neither changes shift nor is changed by it", h.engine.uppercase)
        h.tap("b")
        assertEquals("say a1B", h.editor.text.toString())
        assertFalse(h.engine.uppercase)
    }

    @Test fun shiftDeleteShiftWithinTheDoubleTapWindowDoesNotLockCaps() {
        val h = Harness("abc def", selStart = 7, selEnd = 7)
        h.tap("x")                                   // a letter, so the field-start capital is consumed
        h.now += 500
        h.engine.shiftDown(); h.engine.shiftUp()     // tap 1
        assertTrue(h.engine.uppercase)
        val t0 = h.now
        val cursor = h.editor.cursorStart
        h.engine.delete()                            // backspace: types no character
        h.engine.updateSelection(cursor, cursor, cursor - 1, cursor - 1) // the editor's report
        h.now = t0 + 250
        h.engine.shiftDown(); h.engine.shiftUp()     // tap 2, inside the 300 ms window
        h.tap("y")
        h.tap("z")
        // The second tap is a fresh one-shot shift, not caps lock: only its own letter is capital.
        assertEquals("abc defYz", h.editor.text.toString())
        assertFalse(h.engine.uppercase)
    }

    @Test fun aDictationLandedMidWordLeavesCleanTypingState() {
        // A kept dictation tapped while a word is half-typed reaches insertDictation without
        // clearForDictation(), which beginSpeech makes on a dictation's own path.
        val h = Harness("say ")
        h.tap("hel")
        assertTrue(h.engine.insertDictation("dictated text.", "en"))
        assertEquals("say hel dictated text.", h.editor.text.toString())
        // The strip no longer offers the half-typed word.
        assertTrue(h.surface.lastShown.all { it == null || !it.text.startsWith("hel") })
        // And the next letters start fresh instead of joining the stale token into a word the field
        // does not hold (the field text itself stays correct either way).
        h.tap("lo")
        assertEquals("say hel dictated text.lo", h.editor.text.toString())
        assertTrue(h.surface.lastShown.none { it?.kind == Suggestion.Kind.Typed && it.text.startsWith("hel") })
        // Typing still works normally after it: a space, then a fresh tracked word.
        h.engine.space()
        h.tap("lo")
        assertEquals("say hel dictated text.lo lo", h.editor.text.toString())
        assertTrue(h.surface.lastShown.any { it?.kind == Suggestion.Kind.Typed && it.text.equals("lo", ignoreCase = true) })
    }

    @Test fun anEditorThatNeverReportsItsCursorDropsTheWordTheAppEmptied() {
        val h = Harness("", selStart = -1, selEnd = -1)
        h.tap("teh")
        assertEquals("Teh", h.editor.text.toString())
        // The app's Send empties the field and reports the new selection; the engine never knew its cursor.
        h.editor.text.setLength(0)
        h.editor.cursorStart = 0; h.editor.cursorEnd = 0
        h.engine.updateSelection(3, 3, 0, 0)
        assertTrue("the stale word's chips leave the strip",
            h.surface.lastShown.all { it == null || !it.text.startsWith("Teh") })
        h.tap("hi")
        assertEquals("Hi", h.editor.text.toString())
        assertTrue(h.surface.lastShown.any { it?.kind == Suggestion.Kind.Typed && it.text == "Hi" })
        assertTrue(h.surface.lastShown.none { it?.text?.startsWith("Teh") == true })
    }

    @Test fun aDictationInAnEditorThatGivesNoTextBeforeTheCursorKeepsItsSpace() {
        val h = Harness("Hello", selStart = 5, selEnd = 5)
        h.editor.readsBefore = false
        assertTrue(h.engine.insertDictation("world", "en"))
        assertEquals("Hello world", h.editor.text.toString())
        // An empty field never starts with a space.
        val empty = Harness("", selStart = 0, selEnd = 0)
        empty.editor.readsBefore = false
        assertTrue(empty.engine.insertDictation("world", "en"))
        assertEquals("world", empty.editor.text.toString())
    }
}
