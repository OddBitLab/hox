package com.oddbitlab.hox

import com.oddbitlab.hox.ChangeSection.Better
import com.oddbitlab.hox.ChangeSection.Changed
import com.oddbitlab.hox.ChangeSection.Fixed
import com.oddbitlab.hox.ChangeSection.New
import com.oddbitlab.hox.ChangeSection.Worse
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The few lines both update cards show. */
class ChangelogHighlightsTest {
    private fun of(vararg sections: Pair<ChangeSection, List<String>>) =
        highlights(ChangelogEntry("0.3.25", mapOf(*sections)))

    @Test fun takesNewThenBetterThenChangedAndNeverMoreThanThree() {
        assertEquals(listOf("N1", "B1", "C1"), of(Changed to listOf("C1", "C2"), Fixed to listOf("F1"),
            Better to listOf("B1"), New to listOf("N1")).lines)
        assertEquals(listOf("N1", "N2", "N3"), of(New to listOf("N1", "N2", "N3", "N4"), Better to listOf("B1")).lines)
        assertEquals(listOf("B1"), of(Better to listOf("B1"), Fixed to listOf("F1", "F2")).lines)
    }

    @Test fun fixesShowOnlyWhenThereIsNothingElse() {
        assertEquals(listOf("F1", "F2", "F3"), of(Fixed to listOf("F1", "F2", "F3", "F4")).lines)
        assertEquals(emptyList<String>(), of().lines)
    }

    @Test fun worseOrRemovedIsNeverLeftOut() {
        val shown = of(New to listOf("N1", "N2", "N3", "N4"),
            Worse to listOf("The Labs page is gone: its switches moved.", "Arabic is no longer offered. Use English."))
        assertEquals(3, shown.lines.size)
        assertEquals(listOf("The Labs page is gone", "Arabic is no longer offered"), shown.worse)
        assertEquals(listOf("The Labs page is gone"), of(Worse to listOf("The Labs page is gone: bye.")).worse)
    }

    @Test fun aSectionThisVersionDoesNotKnowIsTheLastResort() {
        assertEquals(listOf("Later"), highlights(ChangelogEntry("1", emptyMap(), mapOf("Future" to listOf("Later.")))).lines)
    }

    @Test fun aShortLeadingTitleStandsForTheItem() {
        assertEquals("Fix earlier words", shortened("Fix earlier words: in English and French, the next word can correct it. Off in Keyboard."))
        assertEquals("Corriger les mots d'avant", shortened("Corriger les mots d'avant : en français, le mot peut corriger."))
        assertEquals("Corriger à la voix", shortened("Corriger à la voix : dites « efface ça »."))
    }

    @Test fun aTitleThatIsTooLongTooShortOrOnlyLeadsInIsNotUsed() {
        for (item in listOf("Settings apply the moment you change them: keyboard layout, autocorrect",
            "Emoji: new ones", "In English and French: words are read better", "You can now say: undo that",
            "Hox can: listen", "Works with: German", "Say \"undo: that\" to go back"))
            assertEquals(item, shortened("$item."))
    }

    @Test fun otherwiseTheFirstSentenceWithoutItsFullStop() {
        assertEquals("The switch is back, in Keyboard, Clipboard", shortened("The switch is back, in Keyboard, Clipboard. It is off until you turn it on."))
        assertEquals("Is it on?", shortened("Is it on? Yes."))
        assertEquals("Say \"Stop. Go\" to start", shortened("Say \"Stop. Go\" to start. Then wait."))
        assertEquals("Il écrit « Bonjour. »", shortened("Il écrit « Bonjour. » Puis il attend."))
    }

    @Test fun abbreviationsVersionsAndAddressesAreNotCut() {
        for (item in listOf("Works with Android 13.1 and Hox 0.3.25 on any phone", "Reads e.g. German words",
            "Names such as J. Smith or Dr. House stay whole", "Made for the U.S. Market too", "Opens hox.app/help and notes.txt",
            "Emoji, dates, etc.", "Alarms at 7 a.m. No more misses", "La lettre, p. ex. Une lettre"))
            assertEquals(item, shortened(item))
        assertEquals("Hox 0.3.25 is faster", shortened("Hox 0.3.25 is faster. Really."))
    }

    @Test fun aCutKeepsWholeWords() {
        val text = "Emoji search in German, Spanish and Italian"
        assertEquals(text, wholeWords(text) { true })
        assertEquals("Emoji search in German…", wholeWords(text) { it.length <= 26 })
        assertEquals("Emoji…", wholeWords(text) { it.length <= 11 })
        assertEquals("Hox 0.3.25…", wholeWords("Hox 0.3.25 is here") { it.length <= 12 })
    }

    @Test fun aCutPrefersTheEndOfAThoughtAndLeavesNoWordHanging() {
        val text = "Choose what the bar shows while you talk, such as a timer or the last words"
        assertEquals("Choose what the bar shows while you talk…", wholeWords(text) { it.length <= 60 })
        assertEquals("Choose what the bar…", wholeWords(text) { it.length <= 20 })
        assertEquals("Swiping reads short words…", wholeWords("Swiping reads short words in the evening") { it.length <= 33 })
    }

    @Test fun everyBundledVersionHasShortWholeHighlights() {
        for (asset in listOf("en", "fr")) for (entry in parseChangelog(File("src/main/assets/changelog/$asset.txt").readText())) {
            val shown = highlights(entry)
            val items = entry.sections.values.flatten()
            assertTrue(entry.version, shown.lines.size in 1..HIGHLIGHTS)
            assertEquals(entry.sections[Worse].orEmpty().size, shown.worse.size)
            for (line in shown.lines + shown.worse) {
                val item = items.first { it.startsWith(line) }
                val rest = item.removePrefix(line)
                assertTrue(line, rest.isEmpty() || !rest.first().isLetterOrDigit())
            }
        }
    }
}
