package com.oddbitlab.hox.typing

import com.oddbitlab.hox.keyboard.KeyboardLetters
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A word typed exactly as intended is almost never replaced: brands, tech terms, file types, first
 * names, slang and the other language's everyday words survive space, while real slips are still
 * fixed. The curated keep lists (assets typing/<lang>.keep) carry the spellings no list knew; the
 * margins in [SpatialDecoder] and the gates in [TypingWord] and [ContextWords] do the rest. Every
 * case here is a reported rewrite, verified to fail on the code before them.
 */
class NeverRewriteTest {
    private fun model(lang: String) = TypingModel.file(File("src/main/assets/typing/$lang.hextm"), lang)

    private fun layout(language: String): KeyGrid {
        val rows = KeyboardLetters.rows(language)
        val columns = rows.maxOf { it.length }
        return KeyGrid(buildMap {
            for ((row, letters) in rows.withIndex()) for ((i, c) in letters.withIndex())
                if (c.isLetter()) put(c, KeyPoint(((columns - letters.length) / 2.0 + i + 0.5) * 40.0, (row + 0.5) * 56.0))
        }, 40.0, 56.0, KeyRect(64.76, 212.0, 303.1, 257.0))
    }

    private val SPACE = KeyPoint(183.93, 234.5)

    /** Types [text] as the keyboard does, word by word with its left context, and returns the text
     * as space and the closing marks left it. [second] is Settings › Keyboard › Second typing
     * language: the other word list stays loaded and the sentence chooses between the two. */
    private fun type(text: String, lang: String, second: String? = null): String {
        val decoders = mapOf("en" to SpatialDecoder(model("en")), "fr" to SpatialDecoder(model("fr")))
        val grids = mapOf("en" to layout("en"), "fr" to layout("fr"))
        var cur = lang
        val w = TypingWord(decoders.getValue(cur), spatial = true)
        if (second != null) w.otherKnows = { s ->
            val other = if (w.decoder.model.language == second) cur else second
            val m = decoders.getValue(other).model
            m.index(s) >= 0 || m.known(s)
        }
        fun spells(l: String, word: String): Boolean {
            val m = decoders.getValue(l).model
            return m.index(word) >= 0 || m.known(word)
        }
        val out = StringBuilder()
        var grid = grids.getValue(cur)
        var tracking = false
        fun finish(ending: Char) {
            val fix = if (ending == ' ') w.finish(' ', SPACE, grid) else w.finish(ending)
            if (fix != null) {
                val idx = out.length - fix.original.length
                check(idx >= 0 && out.substring(idx) == fix.original) { "correction off the text: $fix" }
                out.setLength(idx); out.append(fix.replacement)
            }
        }
        for (c in text) {
            when {
                c == ' ' -> {
                    if (tracking && w.token.isNotEmpty()) finish(' ')
                    out.append(' '); tracking = false; w.reset()
                }
                c.isLetter() -> {
                    if (!tracking) {
                        if (second != null && w.token.isEmpty()) {
                            val other = if (cur == second) lang else second
                            val next = TypingLanguages.choose(out.toString(), cur, other, ::spells)
                            if (next != cur) { w.use(decoders.getValue(next)); cur = next }
                        }
                        w.reset(out.toString())
                        tracking = w.startsWord(out.toString())
                    }
                    if (tracking) {
                        if (c.code < 128) {
                            val p = grid.centres[c.lowercaseChar()]
                            if (p != null) w.letter(c.toString(), p.x, p.y, grid)
                        } else {
                            // A held option (é, à, ç…): the keyboard puts it in the word as typed.
                            w.explicit(c.toString())
                        }
                    }
                    out.append(c)
                }
                c == '\'' -> {
                    if (tracking && w.token.isNotEmpty() && !w.startsWord(out.toString() + "'")) {
                        w.apostrophe("'"); out.append(c)
                    } else {
                        out.append(c); w.reset(); tracking = false
                    }
                }
                TypingWord.endsWord(c) -> {
                    if (tracking && w.token.isNotEmpty()) finish(c)
                    out.append(c); tracking = false; w.reset()
                }
                else -> { out.append(c); w.reset(); tracking = false }
            }
        }
        return out.toString()
    }

    @Test fun brandsAndTechTermsSurviveSpace() {
        assertEquals("my gmail address is gmail ", type("my gmail address is gmail ", "en"))
        assertEquals("send the png file ", type("send the png file ", "en"))
        assertEquals("ask siri to call ", type("ask siri to call ", "en"))
        assertEquals("the aws bill ", type("the aws bill ", "en"))
        assertEquals("use oauth login ", type("use oauth login ", "en"))
        assertEquals("json macos gpu ", type("json macos gpu ", "fr"))
    }

    @Test fun theOtherLanguagesEverydayWordsSurvive() {
        // French typed on an English phone, second language off
        for (word in listOf("des", "une", "salut", "merci", "demain", "trop", "tes", "ou"))
            assertEquals("$word ", type("$word ", "en"))
        // unaccented forms of French words are French words typed as intended, not English slips
        for (word in listOf("etes", "aout", "tres", "etre"))
            assertEquals("$word ", type("$word ", "en"))
        // First word unknown to both lists, second language on
        assertEquals("tkt ", type("tkt ", "en", "fr"))
        assertEquals("la pierre est lourde ", type("la pierre est lourde ", "en"))
    }

    @Test fun rareRealWordsAndNamesAreNotRewrittenOrSplit() {
        assertEquals("the nit in his hair ", type("the nit in his hair ", "en"))
        assertEquals("that was a goof ", type("that was a goof ", "en"))
        assertEquals("my fave song ", type("my fave song ", "en"))
        // a proper noun keeps its capital but is never rewritten to a commoner neighbour
        assertEquals("the Dior ", type("the dior ", "en"))
        assertEquals("the Mosel ", type("the mosel ", "en"))
        assertEquals("the Wyat ", type("the wyat ", "en"))
        assertEquals("hi manon ", type("hi manon ", "en"))
        assertEquals("the homedepot ", type("the homedepot ", "en"))
        assertEquals("the roomba ", type("the roomba ", "en"))
    }

    @Test fun ordinaryWordsAreNotCapitalizedIntoNames() {
        assertEquals("Ça va peter ! ", type("Ca va peter ! ", "fr"))
        assertEquals("Je porte un jean bleu . ", type("Je porte un jean bleu . ", "fr"))
        assertEquals("c'est trop nice ", type("c'est trop nice ", "fr"))
        assertEquals("the ernest effort ", type("the ernest effort ", "en"))
        assertEquals("a grande coffee ", type("a grande coffee ", "en"))
    }

    @Test fun oneWordBrandsAreNotSplitOrJoined() {
        assertEquals("Je vais sur Leboncoin ce soir . ", type("Je vais sur Leboncoin ce soir . ", "fr"))
        assertEquals("Je commande sur Shein ", type("Je commande sur Shein ", "fr"))
    }

    @Test fun realSlipsAreStillFixed() {
        // The obvious decoder fix beats the nonsense elision
        assertEquals("Je ecris seulement pour toi . ", type("Je ecris selement pour toi . ", "fr"))
        assertEquals("Il devient fou . ", type("Il devent fou . ", "fr"))
        assertEquals("Les moyens de transport . ", type("Les myens de transport . ", "fr"))
        assertEquals("jean ", type("jaen ", "fr"))
        // one-slip typos keep working
        assertEquals("coffee ", type("cofee ", "en"))
        assertEquals("starts ", type("satrts ", "en"))
        assertEquals("jardin ", type("jardn ", "fr"))
    }

    @Test fun smsSlangSurvives() {
        assertEquals("c est bsr . ", type("c est bsr . ", "fr"))
        assertEquals("tjs ", type("tjs ", "fr"))
    }

    // Words that [type] changes after [before], each as "typed>shown".
    private fun rewritten(words: String, before: String, lang: String) = words.split(' ').mapNotNull { word ->
        type("$before$word ", lang).removePrefix(before).trim().takeIf { it != word }?.let { "$word>$it" }
    }

    @Test fun textingSlangSurvives() {
        val french = "jvais j'vais jsuis j'suis jveux jpeux frr tkt tqt mdr ptdr xptdr jsp jpp wesh ouais ouaip bcp dsl stp svp " +
            "ajd pk pq pcq pck tt pr qd nn slt cc bjr bsr trkl vrmt mtn oklm cimer sah vsy vasy att pg tlm rdv aprem appart " +
            "resto flemme chelou ouf bg exo exos amphi prépa"
        val english = "btw tbh ngl idk imo imho rn af fr smh omg lol lmao brb nvm fyi tmrw pls plz thx ty np yw jk irl bc ur " +
            "thru wanna gonna gotta kinda sorta bruh bro fam lowkey highkey sus legit prolly fav convo msg txt dm gg afk yep " +
            "nope nah yo sup broski"
        val all = listOf(rewritten(french, "", "fr"), rewritten(french, "je pense que ", "fr"),
            rewritten(english, "", "en"), rewritten(english, "that was ", "en"))
        assertEquals(List(4) { emptyList<String>() }, all)
    }

    @Test fun shortSlangThatIsOftenerASlipIsNotKept() {
        for (word in listOf("tt", "pr", "nn")) assertFalse(word, model("fr").kept(word))
        for (word in listOf("fr", "ur", "bc", "ty", "yo", "sup")) assertFalse(word, model("en").kept(word))
        assertTrue(model("fr").kept("jvais"))
        assertTrue(model("en").kept("fav"))
        // Slips next to the slang are still fixed.
        assertEquals("j'avais ", type("j'abais ", "fr"))
        assertEquals("the coffee ", type("the cofee ", "en"))
    }

    @Test fun ouStaysUnlessTheWordBeforeFavoursWhere() {
        // The conjunction is not flipped by the next word alone
        assertEquals("Tu viens ou il vient ? ", type("Tu viens ou il vient ? ", "fr"))
        assertEquals("On part ou on reste. ", type("On part ou on reste. ", "fr"))
        // the desired direction still fires when the word before pairs with "où"
        assertEquals("je sais où il est. ", type("je sais ou il est. ", "fr"))
    }

    @Test fun homographAccentsNeedContext() {
        // The verb "cote" is not rewritten to the noun "côté"
        assertEquals("Il cote les actions en bourse . ", type("Il cote les actions en bourse . ", "fr"))
    }

    @Test fun rareWordOneSlipFromANameKeepsTheCommonMargin() {
        // The rare-word margin must not block a fix whose reading is a name the books always
        // capitalize: names get typed a letter off often (paros for Paris). A rare word re-read as
        // a commoner ordinary word (mosel for model, above) still needs the higher margin.
        // Also pinned by SpeechAndTypingAuditFixesTest.
        assertEquals("à Paris ", type("à paros ", "fr"))
    }
}
