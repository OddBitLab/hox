package com.oddbitlab.hox.problems

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProblemReportTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun readableSummaryUsesResourceLabels() {
        val rows = ProblemReport.readableSummary(context).toMap()
        assertEquals(setOf("App", "Phone", "Android", "Default keyboard", "Speech model"), rows.keys)
        assertEquals("Another keyboard", rows["Default keyboard"])
    }

    @Test @Config(sdk = [34], qualifiers = "fr-rFR") fun readableSummaryIsFrenchInFrench() {
        val rows = ProblemReport.readableSummary(context).toMap()
        assertEquals(setOf("Application", "Téléphone", "Android", "Clavier par défaut", "Modèle vocal"), rows.keys)
        assertEquals("Autre clavier", rows["Clavier par défaut"])
        assertTrue(rows["Modèle vocal"].orEmpty().isNotBlank())
    }
}
