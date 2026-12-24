package com.oddbitlab.hox

import com.oddbitlab.hox.speech.VoiceCommands
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Settings › Dictation › Edit by voice promises only what works: it names English and French, and every phrase
 * it quotes is a command in one of them. */
class VoiceEditTextTest {
    /** Each app language's own words for English and French. */
    private val named = mapOf(
        "values" to listOf("English", "French"), "values-de" to listOf("Englisch", "Französisch"),
        "values-es" to listOf("inglés", "francés"), "values-fr" to listOf("anglais", "français"),
        "values-it" to listOf("inglese", "francese"), "values-nb" to listOf("engelsk", "fransk"),
        "values-tr" to listOf("İngilizce", "Fransızca"), "values-zh-rCN" to listOf("英语", "法语"),
    )

    private fun detail(dir: String): String {
        val strings = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/$dir/strings.xml")).getElementsByTagName("string")
        return (0 until strings.length).map { strings.item(it) as Element }
            .single { it.getAttribute("name") == "dictation_voice_edit_detail" }.textContent
    }

    @Test fun everyQuotedPhraseIsACommandInALanguageTheTextNames() {
        for ((dir, languages) in named) {
            val text = detail(dir)
            for (language in languages) assertTrue("$dir does not name $language", text.contains(language))
            val quoted = Regex("[“„«]\\s*([^“”„«»]+?)\\s*[”“»]").findAll(text).map { it.groupValues[1] }.toList()
            assertEquals("$dir quotes $quoted", 3, quoted.size)
            for (phrase in quoted) assertNotNull("$dir: \"$phrase\" is typed as text",
                VoiceCommands.match(phrase, "en") ?: VoiceCommands.match(phrase, "fr"))
        }
    }
}
