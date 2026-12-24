package com.oddbitlab.hox.keyboard

import com.oddbitlab.hox.speech.Spoken
import com.oddbitlab.hox.typing.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The word after a hyphen is read too: completed, and corrected with more care than a word of its own. */
class CompoundWordTest {
    private fun typed(text: String, lang: Spoken = Spoken.English) = KeysHarness(lang).also { h ->
        for (c in text) if (c.isLetter() && h.grid.centres[c] == null)
            h.engine.letter(c.toString(), 0.0, 0.0, h.grid, explicit = true) else h.tap(c.toString())
    }

    @Test fun aSlipAfterTheHyphenIsPutRightAndDeletePutsItBack() {
        for ((text, meant, lang) in listOf(Triple("a well-knwon ", "a well-known ", Spoken.English), Triple("long-trem.", "long-term.", Spoken.English),
                Triple("peut-etre ", "peut-être ", Spoken.French), Triple("rendez-vosu ", "rendez-vous ", Spoken.French)))
            assertEquals(meant, typed(text, lang).text)
        val h = typed("well-knwon "); h.engine.delete()
        assertEquals("well-knwon", h.text)
        val enter = typed("well-knwon"); enter.engine.enter()
        assertEquals("well-known\n", enter.text)
    }

    @Test fun itIsCompletedToo() {
        val h = typed("well-kno")
        assertTrue(h.offered.toString(), "know" in h.offered)
        h.engine.pickSuggestion("know")
        assertEquals("well-know ", h.text)
        val back = typed("well-known "); back.engine.delete(); back.engine.delete()
        assertTrue(back.offered.toString(), "known" in back.offered)
    }

    @Test fun compoundsThatAreRightStay() {
        val changed = COMPOUNDS.flatMap { (lang, words) -> words.split(' ').map { it to typed("$it ", lang).text }.filter { (word, text) -> text != "$word " } }
        assertEquals(emptyList<Pair<String, String>>(), changed)
    }

    @Test fun flagsAddressesNamesAndNumbersStay() {
        for (text in listOf("--amned ", "npm --no-verfiy ", "www.my-stie ", "me@big-comapny ", "node.js-fiel ", "a/b-knwon ", "my_big-knwon ",
                "10-knwon ", "- knwon", "Smith-Jonse ", "a--knwon ")) {
            val h = KeysHarness()
            for (c in text) if (c.isUpperCase()) { h.engine.shiftDown(); h.engine.shiftUp(); h.tap(c.lowercase()) } else h.tap(c.toString())
            assertEquals(text, h.text)
        }
    }

    @Test fun theWordAfterItReadsNeitherHalfAgain() {
        // "form work" alone becomes "from work".
        val apart = KeysHarness(); apart.prefs.lateCorrection = true; apart.open(); apart.tap("i came form work ")
        assertEquals("I came from work ", apart.text)
        val h = KeysHarness(); h.prefs.lateCorrection = true; h.open()
        h.tap("came well-form work ")
        assertEquals("came well-form work ", h.text)
        assertTrue(typed("well-").offers(Suggestion.Kind.Next).isEmpty())
    }

    private companion object {
        val COMPOUNDS = mapOf(
            Spoken.English to ("e-mail co-op x-ray t-shirt check-in log-in follow-up mother-in-law state-of-the-art up-to-date co-worker pre-owned " +
                "re-enact hip-hop yo-yo uh-huh coca-cola wi-fi hi-fi sci-fi okey-dokey willy-nilly topsy-turvy helter-skelter namby-pamby mumbo-jumbo " +
                "hanky-panky itsy-bitsy teeny-weeny jiu-jitsu tae-kwon-do wishy-washy hoity-toity roly-poly argy-bargy loosey-goosey lovey-dovey " +
                "artsy-fartsy hurdy-gurdy razzle-dazzle easy-peasy super-duper heebie-jeebies fuddy-duddy harum-scarum hunky-dory pell-mell " +
                "shilly-shally nitty-gritty anti-vaxxer non-english mid-january jean-pierre"),
            Spoken.French to ("peut-être rendez-vous grand-mère après-midi week-end celui-là celle-ci est-ce vous-même eux-mêmes quelques-uns " +
                "porte-monnaie arc-en-ciel chou-fleur demi-heure vis-à-vis tohu-bohu pêle-mêle méli-mélo tam-tam ping-pong allez-y dis-moi donne-moi " +
                "sous-marin pique-nique tête-à-tête casse-croûte cache-cache extra-terrestre mi-août train-train entre-temps couci-couça tic-tac"),
            Spoken.Portuguese to ("disse-lhe chama-se fazê-lo dir-se-ia deu-lhes segunda-feira bem-vindo guarda-chuva vê-los comprá-las encontrá-lo dá-nos " +
                "levar-vos couve-flor beija-flor"),
            Spoken.German to "e-mail-adresse u-bahn s-bahn online-shop",
            Spoken.Spanish to "franco-alemán ex-presidente", Spoken.Italian to "franco-italiano week-end")
    }
}
