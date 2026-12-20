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

    @Test fun aSuffixedVersionNameMatchesItsPlainEntry() {
        val entries = parseChangelog("# 0.3.23\n[New]\n- One thing\n")
        assertTrue(entries[0].matchesVersion("0.3.23"))
        assertTrue(entries[0].matchesVersion("0.3.23-test"))
        assertTrue(entries[0].matchesVersion("0.3.23-test-preview.2"))
        assertFalse(entries[0].matchesVersion("0.3.24-test"))
        assertFalse(entries[0].matchesVersion(""))
    }

    @Test fun bundledEnglishAndFrenchChangelogsHaveTheCurrentEntry() {
        // The running version, without a suffix after the first "-": a test build's entry is the plain version.
        // (This once asserted a hardcoded "0.3.17" and passed while the real version had no entry.)
        val version = BuildConfig.VERSION_NAME.substringBefore('-')
        val en = parseChangelog(java.io.File("src/main/assets/changelog/en.txt").readText())
        val fr = parseChangelog(java.io.File("src/main/assets/changelog/fr.txt").readText())
        assertTrue("en.txt has no entry for $version", en.any { it.version == version })
        assertTrue("fr.txt has no entry for $version", fr.any { it.version == version })
        assertFalse(en.first().empty)
        assertFalse(fr.first().empty)
    }
}
