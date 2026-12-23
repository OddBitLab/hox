package com.oddbitlab.hox.speech

import org.junit.Assert.assertEquals

/** Runs dictated sentences through the whole pipeline and reports every wrong one at once. */
internal object DictatedPairs {
    fun format(text: String, french: Boolean, style: Style = Style.Polished, lists: Boolean = true) = SpokenText.format(
        text, SpeechOptions(
            style = style,
            spoken = if (french) DictationLanguage.French else DictationLanguage.English,
            clean = true,
            translate = false,
            lowercase = false,
            endWithPeriod = true,
            formatLists = lists,
            spokenPunctuation = true,
        ))

    fun check(french: Boolean, vararg pairs: Pair<String, String>, style: Style = Style.Polished, lists: Boolean = true) {
        val wanted = pairs.joinToString("\n") { (heard, written) -> "$heard => $written" }
        val got = pairs.joinToString("\n") { (heard, _) -> "$heard => ${format(heard, french, style, lists)}" }
        assertEquals(wanted, got)
    }
}
