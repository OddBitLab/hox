package com.oddbitlab.hox.speech

import org.junit.Test

/** An open bracket or quote closes before any word, "is" and "of" too. */
class SpokenTextEnCloseMarkTest {
    @Test fun theClosingMarkIsWrittenBeforeIsAndOf() = DictatedPairs.check(french = false,
        "the password open paren all lowercase close paren is case sensitive" to
            "The password (all lowercase) is case sensitive.",
        "open quote the quick brown fox close quote is a typing test" to "“The quick brown fox” is a typing test.",
        "the list open paren the long one close paren of all things" to "The list (the long one) of all things.",
    )

    @Test fun otherUsesStayAsTheyWere() = DictatedPairs.check(french = false,
        "he wrote open paren urgent close paren in red ink" to "He wrote (urgent) in red ink.",
        "the draft open paren mine close paren needs review" to "The draft (mine) needs review.",
        "open quote hello close quote" to "“Hello”",
        "the close paren is missing" to "The close paren is missing.",
        "the period is over" to "The period is over.",
    )
}
