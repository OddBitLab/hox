package com.oddbitlab.hox.speech

import org.junit.Test

/** In Notes, "new line", "new paragraph" and "bullet" inside a noun phrase stay words, in both settings. */
class SpokenTextNotesBreakWordsTest {
    private val nouns = arrayOf(
        "a new line of shoes" to "A new line of shoes",
        "the bullet points on the slide" to "The bullet points on the slide",
        "insert new paragraph here" to "Insert new paragraph here",
        "le bullet point" to "Le bullet point",
        "he had to bite the bullet yesterday" to "He had to bite the bullet yesterday",
        "nouvelle ligne ici" to "Nouvelle ligne ici",
    )

    @Test fun nounsStayWords() {
        for (french in listOf(true, false)) for (lists in listOf(true, false))
            DictatedPairs.check(french, *nouns, style = Style.Notes, lists = lists)
    }

    @Test fun commandsStillConvert() {
        for (french in listOf(true, false)) for (lists in listOf(true, false)) DictatedPairs.check(french,
            "bullet buy milk next bullet call Sam" to "- Buy milk\n- Call Sam",
            "call me new line tomorrow" to "Call me\nTomorrow",
            "call my son new line buy milk" to "Call my son\nBuy milk",
            style = Style.Notes, lists = lists)
    }
}
