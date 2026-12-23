package com.oddbitlab.hox.speech

import org.junit.Test

/** Words between a spoken "quote … unquote" stay words: no list, no count, no line break, no mark. */
class SpokenTextEnQuotedWordsTest {
    @Test fun noListNoCountNoBreakInsideAQuote() = DictatedPairs.check(french = false,
        "the coach said, quote, first warm up, second stretch, unquote, before practice" to
            "The coach said, “first warm up, second stretch”, before practice.",
        "he typed, quote, testing one two three, unquote, in the chat" to
            "He typed, “testing one two three”, in the chat.",
        "he wrote, quote, new line, unquote, where the break belonged" to
            "He wrote, “new line”, where the break belonged.",
        "he typed, quote, at sign, unquote, in the box" to "He typed, “at sign”, in the box.",
    )

    @Test fun noMarkInsideAQuote() = DictatedPairs.check(french = false,
        "he put, quote, colon, unquote, in the heading by mistake" to "He put, “colon”, in the heading by mistake.",
        "he typed, quote, question mark, unquote, where the mark belonged" to
            "He typed, “question mark”, where the mark belonged.",
        "he said, quote, dash it all, unquote, and slammed the door" to
            "He said, “dash it all”, and slammed the door.",
        "he said, quote, comma, unquote, twice" to "He said, “comma”, twice.",
        "she wrote, quote, open paren, unquote, on the board" to "She wrote, “open paren”, on the board.",
        "The word, quote, period, unquote, ends a sentence" to "The word, “period”, ends a sentence.",
        "i put, quote, question mark, unquote, in the sentence by mistake" to
            "I put, “question mark”, in the sentence by mistake.",
    )

    @Test fun theSameInNotes() = DictatedPairs.check(french = false,
        "he wrote, quote, new line, unquote, where the break belonged" to
            "He wrote, “new line”, where the break belonged",
        "quote bullet unquote is a word" to "“Bullet” is a word",
        style = Style.Notes)

    @Test fun quotesThatWereRightStayRight() = DictatedPairs.check(french = false,
        "he said, quote, stop, unquote, and left" to "He said, “stop”, and left.",
        "she said “question mark” and left" to "She said “question mark” and left.",
        "open quote hello close quote" to "“Hello”",
        "she got a quote from the plumber" to "She got a quote from the plumber.",
        "his quote unquote friend is here" to "His quote unquote friend is here.",
    )

    @Test fun anUnclosedQuoteLeavesTheCommandsOn() = DictatedPairs.check(french = false,
        "he said quote stop comma new line then he left" to "He said quote stop,\nThen he left.",
        "he gave me a quote comma testing one two three" to "He gave me a quote, testing 1, 2, 3.",
        "he said, quote, stop, unquote, comma then he left" to "He said, “stop”, then he left.",
    )
}
