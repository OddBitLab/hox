package com.oddbitlab.hox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogTest {
    @Test fun parsesVersionsSectionsAndItems() {
        val entries = parseChangelog("""
            # 1.0
            [New]
            - One thing
            [Fixed]
            - Another thing

            # 0.9
            [Better]
            - Earlier thing
        """.trimIndent())
        assertEquals(listOf("1.0", "0.9"), entries.map { it.version })
        assertEquals(listOf("One thing"), entries[0].sections[ChangeSection.New])
        assertEquals(listOf("Another thing"), entries[0].sections[ChangeSection.Fixed])
        assertEquals(null, entries[0].sections[ChangeSection.Worse])
    }

    @Test fun emptySectionsStayHidden() {
        val entries = parseChangelog("# 1.0\n[New]\n- One\n[Worse or removed]\n")
        assertEquals(listOf("One"), entries[0].sections[ChangeSection.New])
        assertTrue(entries[0].sections[ChangeSection.Worse].isNullOrEmpty())
    }

    @Test fun bundledEnglishAndFrenchChangelogsHaveTheCurrentEntry() {
        val en = java.io.File("src/main/assets/changelog/en.txt").readText()
        val fr = java.io.File("src/main/assets/changelog/fr.txt").readText()
        assertTrue(parseChangelog(en).any { it.version == "0.3.17" })
        assertTrue(parseChangelog(fr).any { it.version == "0.3.17" })
        assertFalse(parseChangelog(en).first().empty)
        assertFalse(parseChangelog(fr).first().empty)
    }
}
