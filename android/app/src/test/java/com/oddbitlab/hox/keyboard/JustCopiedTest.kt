package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The just-copied chip's label is the first line of the clipboard preview text, for long, tabbed and CRLF input, with an
 * "…" when more lines follow. */
class JustCopiedTest {
    @Test fun labelIsFirstPreviewLineOnLongTabbedAndCrlfText() {
        val long = (1..40).joinToString("\n") { "line $it " + "x".repeat(300) }
        val tabbed = "\t leading\tand\ttrailing \t\n\t\n\tmiddle\t\n"
        val crlf = "  first\r\n\r\n\tsecond\r\nthird\r\n"
        for (text in listOf(long, tabbed, crlf)) {
            assertEquals(ClipboardRules.preview(text).lineSequence().first() + "…", JustCopied.label(text))
        }
    }

    @Test fun labelKeepsOnlyTheFirstNonBlankLineTrimmedAndSaysMoreFollows() {
        assertEquals("first…", JustCopied.label("  first\r\n\r\n\tsecond\r\nthird\r\n"))
        assertEquals("leading\tand\ttrailing…", JustCopied.label("\t leading\tand\ttrailing \t\n\t\n\tmiddle\t\n"))
    }

    @Test fun aSingleLineHasNoEllipsisEvenWithBlankLinesAround() {
        assertEquals("only line", JustCopied.label("\n\n  only line \n \t\n"))
        assertEquals("", JustCopied.label(" \n\t\n"))
    }

    @Test fun onlyDigitsWithTheirSeparatorsAreANumber() {
        for (text in listOf("+33 1 00 00 00 00", "(555) 010-0100", "482913", "01.00.00.00.00", "+33\u00a01\u00a000")) assertTrue(text, JustCopied.number(text))
        for (text in listOf("", "+", "12 rue", "a1b2", "call 555", "14:30 lunch", "00 00…")) assertFalse(text, JustCopied.number(text))
    }
}
