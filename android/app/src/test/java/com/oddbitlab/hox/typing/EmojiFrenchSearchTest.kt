package com.oddbitlab.hox.typing

import java.io.File
import com.oddbitlab.hox.keyboard.searchBoost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** French emoji search: the bundled French index finds what a French
 * person types, with or without accents and œ, TalkBack reads French names, and "lol" finds the
 * laugh before the lollipop in both languages. Runs against the shipped assets, as
 * EmojiKeywordsTest does, with the app's own boost (searchBoost: your recents, or 0.5 for an
 * everyday emoji), which the search always applies. */
class EmojiFrenchSearchTest {
    private fun parse(asset: String) =
        EmojiSearch.parse(File("src/main/assets/emoji/$asset").readLines(Charsets.UTF_8).asSequence())
    private val en by lazy { parse("search-en.txt") }
    private val fr by lazy { parse("search-fr.txt") }
    private val boost = searchBoost(emptyList())

    @Test fun theFrenchIndexCoversTheWholeCatalog() {
        assertTrue("English index: ${en.size}", en.size > 1800)
        assertEquals(en.size, fr.size)
    }

    @Test fun frenchQueriesFindTheirEmojiAmongTheFirstThree() {
        val expected = mapOf(
            // Everyday words, accented and not.
            "soleil" to "☀️", "etoile" to "⭐", "étoile" to "⭐", "feu" to "🔥",
            "chat" to "🐈", "chien" to "🐕", "voiture" to "🚗", "avion" to "✈️", "maison" to "🏠",
            "pain" to "🍞", "fromage" to "🧀", "pomme" to "🍎", "vin" to "🍷", "biere" to "🍺",
            "bière" to "🍺", "cafe" to "☕", "café" to "☕", "pizza" to "🍕", "croissant" to "🥐",
            "baguette" to "🥖", "bonbon" to "🍬", "chocolat" to "🍫", "tomate" to "🍅",
            "carotte" to "🥕", "fraise" to "🍓", "raisin" to "🍇", "banane" to "🍌", "citron" to "🍋",
            "arbre" to "🌳", "fleur" to "🌸", "rose" to "🌹", "tulipe" to "🌷", "tournesol" to "🌻",
            "montagne" to "⛰️", "volcan" to "🌋", "plage" to "🏖️", "pluie" to "🌧️",
            "nuage" to "☁️", "orage" to "⛈️", "oiseau" to "🐦", "papillon" to "🦋", "abeille" to "🐝",
            "escargot" to "🐌", "fourmi" to "🐜", "poisson" to "🐟", "requin" to "🦈", "pieuvre" to "🐙",
            "crabe" to "🦀", "tortue" to "🐢", "serpent" to "🐍", "cheval" to "🐎", "vache" to "🐄",
            "mouton" to "🐑", "cochon" to "🐖", "poule" to "🐔", "canard" to "🦆", "lapin" to "🐇",
            "souris" to "🐁", "elephant" to "🐘", "éléphant" to "🐘", "girafe" to "🦒", "singe" to "🐒",
            "ours" to "🐻", "loup" to "🐺", "renard" to "🦊", "panda" to "🐼", "koala" to "🐨",
            "pingouin" to "🐧", "train" to "🚆", "velo" to "🚲", "vélo" to "🚲", "moto" to "🏍️",
            "bus" to "🚌", "taxi" to "🚕", "ambulance" to "🚑", "lit" to "🛏️", "chaise" to "🪑",
            "porte" to "🚪", "fenetre" to "🪟", "fenêtre" to "🪟", "cle" to "🔑", "clé" to "🔑",
            "horloge" to "⏲️", "montre" to "⌚", "telephone" to "☎️", "téléphone" to "☎️",
            "ordinateur" to "💻", "clavier" to "⌨️", "ampoule" to "💡", "bougie" to "🕯️",
            "guitare" to "🎸", "piano" to "🎹", "violon" to "🎻", "trompette" to "🎺", "micro" to "🎤",
            "casque" to "🎧", "cadeau" to "🎁", "bouquet" to "💐", "mariage" to "💒",
            "ecole" to "🏫", "école" to "🏫", "hopital" to "🏥", "hôpital" to "🏥",
            "musique" to "🎵", "film" to "🎬", "livre" to "📖", "roi" to "👑", "fete" to "🎉",
            "fête" to "🎉", "rouge" to "❤️", "bleu" to "💙", "vert" to "💚", "jaune" to "💛",
            "noir" to "🖤", "blanc" to "🤍",
            // SMS words and expressions.
            "mdr" to "😂", "lol" to "😂", "ptdr" to "🤣", "bisous" to "😘", "bravo" to "👏",
            "anniv" to "🎂", "anniversaire" to "🎂", "merci" to "🙏", "bonjour" to "👋",
            "coucou" to "👋", "rire" to "😂", "amour" to "❤️", "bisou" to "💏",
        )
        assertTrue("at least 60 queries, got ${expected.size}", expected.size >= 60)
        for ((query, emoji) in expected) {
            val found = fr.search(query, 3, boost)
            assertTrue("$query should find $emoji among $found", emoji in found)
        }
    }

    @Test fun accentsAndOeAreOptionalWhenSearching() {
        for (query in listOf("coeur", "cœur", "COEUR", "Cœur")) {
            assertTrue("$query should find ❤️ among ${fr.search(query, 3, boost)}", "❤️" in fr.search(query, 3, boost))
        }
        for (query in listOf("gateau", "gâteau", "GÂTEAU")) {
            assertTrue("$query should find 🎂", "🎂" in fr.search(query, 3, boost))
        }
        for (query in listOf("oeil", "œil", "OEIL")) {
            assertTrue("$query should find 👁️", "👁️" in fr.search(query, 3, boost))
        }
        for (query in listOf("boeuf", "bœuf")) {
            assertTrue("$query should find 🐂", "🐂" in fr.search(query, 3, boost))
        }
        for (query in listOf("oeuf", "œuf")) {
            assertTrue("$query should find 🥚", "🥚" in fr.search(query, 3, boost))
        }
        for (query in listOf("noeud", "nœud")) {
            assertTrue("$query should find 🪢", "🪢" in fr.search(query, 3, boost))
        }
    }

    @Test fun talkBackReadsFrenchNames() {
        assertEquals("cœur rouge", fr.name("❤️"))
        assertEquals("visage riant aux larmes", fr.name("😂"))
        assertEquals("drapeau france", fr.name("🇫🇷"))
        assertEquals("sucette", fr.name("🍭"))
        // The English index is untouched.
        assertEquals("red heart", en.name("❤️"))
        assertEquals("face with tears of joy", en.name("😂"))
    }

    @Test fun lolFindsTheLaughBeforeTheLollipopInBothLanguages() {
        // With the app's boost, as the search always applies it.
        assertEquals("😂", en.search("lol", 3, boost).first())
        assertEquals("😂", fr.search("lol", 3, boost).first())
        // Even with no boost at all the lollipop no longer leads.
        assertTrue("en: ${en.search("lol", 3)}", en.search("lol", 3).first() != "🍭")
        assertTrue("fr: ${fr.search("lol", 3)}", fr.search("lol", 3).first() != "🍭")
    }

    @Test fun englishSearchIsUnchanged() {
        assertEquals("❤️", en.search("heart", 3, boost).first())
        assertEquals("👍", en.search("thumbs up", 3, boost).first())
        assertTrue("😂" in en.search("laugh", 10, boost))
    }
}
