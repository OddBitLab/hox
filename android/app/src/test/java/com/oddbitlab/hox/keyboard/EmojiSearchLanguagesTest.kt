package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.typing.EmojiSearch
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Emoji search in German, Spanish, Italian, Norwegian and Turkish: the words people type, with and without accents,
 * English still found, and only the languages in use read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EmojiSearchLanguagesTest {
    private fun parse(language: String) =
        EmojiSearch.parse(File("src/main/assets/${EmojiSearch.asset(language)}").readLines(Charsets.UTF_8).asSequence())
    private val en by lazy { parse("en") }

    private fun check(language: String, finds: Map<String, String>, not: String) {
        val local = parse(language)
        fun results(query: String) = emojiResults(en, local, query, emptyList(), 30, localTyping = true)
        for ((query, emoji) in finds) assertTrue("$language: $query finds $emoji", emoji in results(query))
        assertEquals("$language: $not", emptyList<String>(), results(not))
        assertTrue("$language: English heart", "❤️" in results("heart"))
        assertTrue("$language: English thumbs", "👍" in results("thumbs"))
    }

    @Test fun german() = check("de", mapOf("herz" to "❤️", "Hund" to "🐶", "sonne" to "☀️", "geburtstag" to "🎂",
        "heiß" to "🔥", "heiss" to "🔥", "fröhlich" to "😂", "frohlich" to "😂"), not = "perro")

    @Test fun spanish() = check("es", mapOf("corazón" to "❤️", "corazon" to "❤️", "perro" to "🐶", "coche" to "🚗",
        "cumpleaños" to "🎂", "cumpleanos" to "🎂"), not = "hjerte")

    @Test fun italian() = check("it", mapOf("cuore" to "❤️", "cane" to "🐶", "torta" to "🎂", "falò" to "🔥",
        "falo" to "🔥", "felicità" to "😂", "felicita" to "😂"), not = "köpek")

    @Test fun norwegian() = check("nb", mapOf("hjerte" to "❤️", "hund" to "🐶", "bursdag" to "🎂", "rødt" to "❤️",
        "rodt" to "❤️", "kjøretøy" to "🚗", "kjoretoy" to "🚗", "vær" to "☀️"), not = "corazon")

    @Test fun turkish() = check("tr", mapOf("kalp" to "❤️", "köpek" to "🐶", "kopek" to "🐶", "güneş" to "☀️",
        "gunes" to "☀️", "kırmızı" to "❤️", "kirmizi" to "❤️", "KİRMİZİ" to "❤️", "ateş" to "🔥", "ates" to "🔥",
        "araba" to "🚗"), not = "hjerte")

    @Test fun namesKeepTheirAccentsForTalkBack() {
        val heart = mapOf("de" to "rotes herz", "es" to "corazón rojo", "it" to "cuore rosso", "nb" to "rødt hjerte",
            "tr" to "kırmızı kalp")
        for ((language, name) in heart) {
            assertEquals(name, emojiName(en, parse(language), "❤️", localApp = true))
            assertEquals("red heart", emojiName(en, parse(language), "❤️", localApp = false))
        }
    }

    @Test fun functionWordsAreNoKeywords() {
        // Each is in CLDR's phrases for many emoji; on its own it starts no name or keyword of the laugh.
        for ((language, word) in mapOf("de" to "mit", "es" to "para", "it" to "nella", "nb" to "med", "tr" to "ile")) {
            val lines = File("src/main/assets/${EmojiSearch.asset(language)}").readLines(Charsets.UTF_8)
            assertTrue(language, lines.filter { !it.startsWith("#") }.none { word in it.substringAfter('|').split(' ') })
        }
    }

    @Test fun onlyTheLanguagesInUseAreReadAndOffTheCallingThread() {
        val queued = ArrayList<Runnable>()
        val index = EmojiSearchIndex(RuntimeEnvironment.getApplication().assets, Executor { queued.add(it) })
        var ready = 0
        fun load(vararg languages: String) {
            index.load(languages.toSet()) { ready++ }
            queued.forEach { it.run() }
            queued.clear()
        }
        index.load(setOf("de", "en")) { ready++ }
        assertNull("nothing is read on the calling thread", index.index)
        queued.forEach { it.run() }
        queued.clear()
        assertNotNull(index.index)
        assertNotNull(index.local("de"))
        for (language in listOf("en", "es", "fr", "it", "nb", "tr")) assertNull(language, index.local(language))
        // The same languages again: nothing to do.
        load("de", "en")
        assertEquals(1, ready)
        // Another language: the one no longer used goes.
        load("es", "en")
        assertEquals(2, ready)
        assertNotNull(index.local("es"))
        assertNull(index.local("de"))
        // A language without an index, as Russian or Chinese: English alone.
        load("ru", "zh")
        assertNull(index.local("es"))
        assertNull(index.local("ru"))
        assertNotNull(index.index)
    }
}
