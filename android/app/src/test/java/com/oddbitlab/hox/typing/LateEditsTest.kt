package com.oddbitlab.hox.typing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LateWords.edits / accents: the lexicon spellings one edit (or accents alone) from a word; the source is off by default. */
class LateEditsTest {
    private fun model(lang: String) = TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)

    @Test fun offByDefault() {
        assertEquals(0, LateWords.EDIT_CANDIDATES)
        assertEquals(0, LateWords.EDIT2_MIN_LEN)
        assertFalse(LateWords.RAW_TAPS)
        assertEquals(null, LateWords.EDIT_FALLBACK)
    }

    @Test fun englishOneEdit() {
        val m = model("en")
        val near = LateWords.edits(m, "hat", 1)
        for (w in listOf("that", "what", "hit", "ha", "hate", "hay")) assertTrue(w, w in near)
        assertFalse("hat" in near)
        assertTrue("them" in LateWords.edits(m, "the", 1))
        assertTrue("was" in LateWords.edits(m, "as", 1))
        // a swap of neighbours
        assertTrue("form" in LateWords.edits(m, "from", 1))
        assertTrue(near.none { '\'' in it })
        // two edits reach what one cannot
        assertTrue("thought" in LateWords.edits(m, "fought", 2))
    }

    @Test fun frenchAccents() {
        val m = model("fr")
        assertTrue("école" in LateWords.accents(m, "ecole"))
        assertTrue("était" in LateWords.accents(m, "etait"))
        assertTrue("la" in LateWords.edits(m, "ls", 1))
        assertTrue("dans" in LateWords.edits(m, "dana", 1))
    }
}
