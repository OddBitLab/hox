package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** The just-copied chip's label is the first line of the clipboard preview text, for long, tabbed and CRLF input. */
class JustCopiedTest {
    @Test fun labelIsFirstPreviewLineOnLongTabbedAndCrlfText() {
        val long = (1..40).joinToString("\n") { "line $it " + "x".repeat(300) }
        val tabbed = "\t leading\tand\ttrailing \t\n\t\n\tmiddle\t\n"
        val crlf = "  first\r\n\r\n\tsecond\r\nthird\r\n"
        for (text in listOf(long, tabbed, crlf)) {
            assertEquals(ClipboardRules.preview(text).lineSequence().first(), JustCopied.label(text))
        }
    }

    @Test fun labelKeepsOnlyTheFirstNonBlankLineTrimmed() {
        assertEquals("first", JustCopied.label("  first\r\n\r\n\tsecond\r\nthird\r\n"))
        assertEquals("leading\tand\ttrailing", JustCopied.label("\t leading\tand\ttrailing \t\n\t\n\tmiddle\t\n"))
    }
}
