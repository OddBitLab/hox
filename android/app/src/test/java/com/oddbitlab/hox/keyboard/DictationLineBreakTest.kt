package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.SpokenLists
import com.oddbitlab.hox.speech.SpokenText
import com.oddbitlab.hox.speech.Style
import org.junit.Assert.assertEquals
import org.junit.Test

/** Dictated line breaks reach the field, and "new line" said alone is one. */
class DictationLineBreakTest {

    @Test fun insertionKeepsDictatedBreaks() {
        assertEquals(" Thanks.\n\n", dictationInsertion("Thanks.\n\n", "a", null, false))
        assertEquals("\n", dictationInsertion("\n", "Hello.", null, false))
        assertEquals("\n\n", dictationInsertion("\n\n", null, 'a', false))
        assertEquals("Point.\n", dictationInsertion("Point.\n", null, 'a', false))
        assertEquals("\nNext", dictationInsertion("\nNext", "Hello", null, false))
        assertEquals("\nHello.\n", dictationInsertion("Hello.\n", "signed", null, true))
    }

    @Test fun insertionWithoutBreaksSpacesAsBefore() {
        assertEquals(" Thanks. ", dictationInsertion("  Thanks. ", "a", 'b', false))
        assertEquals("", dictationInsertion("  ", "a", null, false))
    }

    @Test fun everyStyleKeepsABreakAtTheEndAndAlone() {
        for (style in listOf(Style.Polished, Style.Casual, Style.Notes)) {
            assertEquals(style.name, "\n", SpokenText.style("New line.", style, "en", lists = true))
            assertEquals(style.name, "\n\n",
                SpokenText.style("Thanks, new paragraph.", style, "en", lists = true).takeLastWhile { it == '\n' })
        }
    }

    @Test fun newLineSaidAloneIsABreak() {
        assertEquals("\n", SpokenLists.format("New line.", "en"))
        assertEquals("\n\n", SpokenLists.format("New paragraph", "en"))
        assertEquals("\n", SpokenLists.format("Nouvelle ligne.", "fr"))
        assertEquals("\n\n", SpokenLists.format("Nouveau paragraphe", "fr"))
    }

    @Test fun otherWaysOfSayingItStayWords() {
        for (text in listOf("New line?", "A new line.", "New line of clothes.", "Line break."))
            assertEquals(text, SpokenLists.format(text, "en"))
        assertEquals("La nouvelle ligne.", SpokenLists.format("La nouvelle ligne.", "fr"))
    }
}
