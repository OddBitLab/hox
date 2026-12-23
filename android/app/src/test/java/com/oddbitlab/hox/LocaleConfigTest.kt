package com.oddbitlab.hox

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** Android's per-app language list shows Hox only when the manifest names the languages it is complete in. */
class LocaleConfigTest {
    private val main = File("src/main")
    private fun elements(path: String, tag: String): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val nodes = factory.newDocumentBuilder().parse(File(main, path)).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test fun theManifestPointsAtTheLanguageList() {
        assertEquals("@xml/locales_config", elements("AndroidManifest.xml", "application").single()
            .getAttributeNS("http://schemas.android.com/apk/res/android", "localeConfig"))
    }

    @Test fun theListIsEnglishAndEveryTranslatedLanguage() {
        val translated = File(main, "res").listFiles()!!
            .filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }
            .map { it.name.removePrefix("values-").replace("-r", "-") }
        val listed = elements("res/xml/locales_config.xml", "locale")
            .map { it.getAttributeNS("http://schemas.android.com/apk/res/android", "name") }
        assertEquals((translated + "en").sorted(), listed.sorted())
    }
}
