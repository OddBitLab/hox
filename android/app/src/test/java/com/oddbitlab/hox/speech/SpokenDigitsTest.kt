package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/** The spoken-digits cases (src/test/resources/spoken-digits-cases.tsv): lang, kind, input, and for
 * positives the expected output; a negative must come out unchanged. Rows are split by
 * sha256(lang + input) into a tune half and a held-out half. The bar is on the held-out half: at
 * least 90 % of the positives right and zero negatives damaged; no negative is damaged on the tune
 * half either. Only tune-half failures are printed in detail. */
class SpokenDigitsTest {
    private data class Case(val lang: String, val positive: Boolean, val input: String, val expected: String)

    private val cases: List<Case> = load()

    private fun load(): List<Case> {
        val stream = requireNotNull(javaClass.classLoader!!.getResourceAsStream("spoken-digits-cases.tsv"))
            { "missing spoken-digits-cases.tsv" }
        return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
                val parts = line.split('\t')
                require(parts.size >= 3) { "bad case line: $line" }
                Case(parts[0], parts[1] == "positive", parts[2], if (parts.size >= 4) parts[3] else parts[2])
            }.toList()
        }
    }

    /** The held-out half: the first sha256 byte, unsigned, in the upper half. */
    private fun heldOut(c: Case): Boolean =
        MessageDigest.getInstance("SHA-256").digest("${c.lang}\t${c.input}".toByteArray(Charsets.UTF_8))[0]
            .toInt() and 0xFF >= 128

    @Test fun heldOutBarAndNoDamageAnywhere() {
        var tunePos = 0; var tunePosRight = 0; var tuneNeg = 0; var tuneNegDamaged = 0
        var heldPos = 0; var heldPosRight = 0; var heldNeg = 0; var heldNegDamaged = 0
        val tuneFailures = mutableListOf<String>()
        for (c in cases) {
            val actual = SpokenDigits.apply(c.input, c.lang)
            if (heldOut(c)) {
                if (c.positive) { heldPos++; if (actual == c.expected) heldPosRight++ }
                else { heldNeg++; if (actual != c.input) heldNegDamaged++ }
            } else {
                if (c.positive) {
                    tunePos++
                    if (actual == c.expected) tunePosRight++
                    else tuneFailures += "POS ${c.lang}: «${c.input}» -> «$actual» (wanted «${c.expected}»)"
                } else {
                    tuneNeg++
                    if (actual != c.input) {
                        tuneNegDamaged++
                        tuneFailures += "NEG ${c.lang}: «${c.input}» -> «$actual»"
                    }
                }
            }
        }
        println("tune:   positives $tunePosRight/$tunePos right, negatives $tuneNegDamaged/$tuneNeg damaged")
        println("heldout: positives $heldPosRight/$heldPos right, negatives $heldNegDamaged/$heldNeg damaged")
        tuneFailures.forEach(::println)

        val positives = cases.count { it.positive }
        val negatives = cases.size - positives
        assertTrue("need at least 300 positives, got $positives", positives >= 300)
        assertTrue("need at least 600 negatives, got $negatives", negatives >= 600)
        assertEquals("positives half French", positives / 2, cases.count { it.positive && it.lang == "fr" })
        assertEquals("positives half English", positives / 2, cases.count { it.positive && it.lang == "en" })
        assertEquals("negatives half French", negatives / 2, cases.count { !it.positive && it.lang == "fr" })
        assertEquals("negatives half English", negatives / 2, cases.count { !it.positive && it.lang == "en" })
        assertTrue("tune half empty — the hash split is broken", tunePos > 0 && tuneNeg > 0)
        assertTrue("held-out half empty — the hash split is broken", heldPos > 0 && heldNeg > 0)
        assertEquals("tune negatives damaged", 0, tuneNegDamaged)
        assertEquals("heldout negatives damaged", 0, heldNegDamaged)
        assertTrue("heldout positives $heldPosRight/$heldPos below 90 %",
            heldPos == 0 || heldPosRight * 100 >= heldPos * 90)
    }
}
