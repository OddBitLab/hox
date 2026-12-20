package com.oddbitlab.hox

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** The whole app speaks French with « vous », setup included: no string may address the person as « tu »
 * (tu, ton, ta, tes, toi, or the elided t'), which the setup flow once did while every other screen said « vous ». */
class FrenchRegisterTest {
    private val informal = listOf(
        Regex("(?U)\\b[Tt]u\\b"),
        Regex("(?U)\\b[Tt]on\\b"),
        Regex("(?U)\\b[Tt]a\\b"),
        Regex("(?U)\\b[Tt]es\\b"),
        Regex("(?U)\\b[Tt]oi\\b"),
        Regex("t[’']"),
    )

    @Test fun noFrenchStringAddressesThePersonAsTu() {
        val root = File("src/main/res", "values-fr")
        val bad = ArrayList<String>()
        root.listFiles().orEmpty().filter { it.name.startsWith("strings") && it.extension == "xml" }
            .sortedBy { it.name }.forEach { file ->
                val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                val children = builder.parse(file).documentElement.childNodes
                (0 until children.length).mapNotNull { children.item(it) as? Element }
                    .filter { it.tagName == "string" || it.tagName == "plurals" }
                    .forEach { entry ->
                        val text = entry.textContent
                        val hits = informal.filter { it.containsMatchIn(text) }.map { it.pattern }
                        if (hits.isNotEmpty()) bad += "${entry.getAttribute("name")} (${file.name}): $hits"
                    }
            }
        assertEquals("French strings still saying tu: $bad", emptyList<String>(), bad.sorted())
    }
}
