package com.oddbitlab.hox.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure range logic of the voice editing commands: where the last word or sentence before the cursor
 * starts, and the small grapheme-safe steps a deletion takes. */
class VoiceEditTest {

    // Last word: what a held Delete takes (DeleteSlide.wordLengths), so the two agree.

    @Test fun lastWordStartBasic() {
        assertEquals(6, VoiceEdit.lastWordStart("Hello world"))
        assertEquals(6, VoiceEdit.lastWordStart("Hello world "))
        assertEquals(7, VoiceEdit.lastWordStart("Hello, world. "))
        assertEquals(6, VoiceEdit.lastWordStart("Hello\nworld"))
        assertEquals(6, VoiceEdit.lastWordStart("don't stop"))
        assertEquals(0, VoiceEdit.lastWordStart("l'amour"))
        assertEquals(0, VoiceEdit.lastWordStart("word"))
    }

    @Test fun lastWordStartKeepsEmojiAndAccentsWhole() {
        // 👍🏽 is one character as people see it, with its skin tone.
        assertEquals(3, VoiceEdit.lastWordStart("Hi \uD83D\uDC4D\uD83C\uDFFD "))
        // A combining accent stays with its letter.
        assertEquals(0, VoiceEdit.lastWordStart("cafe\u0301 "))
        assertEquals(3, VoiceEdit.lastWordStart("Hi cafe\u0301"))
    }

    @Test fun lastWordStartNothingThere() {
        assertNull(VoiceEdit.lastWordStart(""))
        assertNull(VoiceEdit.lastWordStart("   "))
        assertNull(VoiceEdit.lastWordStart("\n\n"))
    }

    // Last sentence: . ! ? … and line breaks end it, not the dot of an abbreviation, a decimal or a link.

    @Test fun lastSentenceStartBasic() {
        assertEquals("Two.", "One. Two.".substring(VoiceEdit.lastSentenceStart("One. Two.", "en")!!))
        assertEquals("Two. ", "One. Two. ".substring(VoiceEdit.lastSentenceStart("One. Two. ", "en")!!))
        assertEquals("Two", "One. Two".substring(VoiceEdit.lastSentenceStart("One. Two", "en")!!))
        assertEquals(0, VoiceEdit.lastSentenceStart("Hello world", "en")!!)
        assertEquals("Line two", "Line one\nLine two".substring(VoiceEdit.lastSentenceStart("Line one\nLine two", "en")!!))
        assertEquals("Yes.", "Really?! Yes.".substring(VoiceEdit.lastSentenceStart("Really?! Yes.", "en")!!))
        assertEquals("What?", "Wait… What?".substring(VoiceEdit.lastSentenceStart("Wait… What?", "en")!!))
        assertNull(VoiceEdit.lastSentenceStart("", "en"))
        assertNull(VoiceEdit.lastSentenceStart("   ", "en"))
    }

    @Test fun lastSentenceStartIgnoresAbbreviationDots() {
        assertEquals("Il est parti.", "M. Dupont est arrivé. Il est parti."
            .substring(VoiceEdit.lastSentenceStart("M. Dupont est arrivé. Il est parti.", "fr")!!))
        assertEquals("M. Dupont est arrivé.", "Il est parti. M. Dupont est arrivé."
            .substring(VoiceEdit.lastSentenceStart("Il est parti. M. Dupont est arrivé.", "fr")!!))
        assertEquals("He left.", "Mr. Smith arrived. He left."
            .substring(VoiceEdit.lastSentenceStart("Mr. Smith arrived. He left.", "en")!!))
        assertEquals("Mr. Smith arrived.", "He left. Mr. Smith arrived."
            .substring(VoiceEdit.lastSentenceStart("He left. Mr. Smith arrived.", "en")!!))
        assertEquals("That one.", "Use e.g. this one. That one."
            .substring(VoiceEdit.lastSentenceStart("Use e.g. this one. That one.", "en")!!))
        assertEquals("Use e.g. this one.", "That one. Use e.g. this one."
            .substring(VoiceEdit.lastSentenceStart("That one. Use e.g. this one.", "en")!!))
        assertEquals("We celebrated.", "The U.S. team won. We celebrated."
            .substring(VoiceEdit.lastSentenceStart("The U.S. team won. We celebrated.", "en")!!))
        assertEquals("The U.S. team won.", "We celebrated. The U.S. team won."
            .substring(VoiceEdit.lastSentenceStart("We celebrated. The U.S. team won.", "en")!!))
    }

    @Test fun lastSentenceStartIgnoresDecimalAndLinkDots() {
        assertEquals("Round it.", "Pi is 3.5. Round it."
            .substring(VoiceEdit.lastSentenceStart("Pi is 3.5. Round it.", "en")!!))
        assertEquals(0, VoiceEdit.lastSentenceStart("Pi is 3.5", "en")!!)
        assertEquals("Thanks.", "See https://example.com/a.b for info. Thanks."
            .substring(VoiceEdit.lastSentenceStart("See https://example.com/a.b for info. Thanks.", "en")!!))
        assertEquals("See https://example.com/a.b for info.", "Thanks. See https://example.com/a.b for info."
            .substring(VoiceEdit.lastSentenceStart("Thanks. See https://example.com/a.b for info.", "en")!!))
        assertEquals("Thanks.", "Mail john@example.com now. Thanks."
            .substring(VoiceEdit.lastSentenceStart("Mail john@example.com now. Thanks.", "en")!!))
        assertEquals("Mail john@example.com now.", "Thanks. Mail john@example.com now."
            .substring(VoiceEdit.lastSentenceStart("Thanks. Mail john@example.com now.", "en")!!))
        assertEquals("Thanks.", "Visit www.example.com. Thanks."
            .substring(VoiceEdit.lastSentenceStart("Visit www.example.com. Thanks.", "en")!!))
    }

    // A closing quote, bracket or guillemet after a sentence mark closes the sentence before it: the
    // last sentence starts past it, not on it.

    @Test fun lastSentenceStartStepsPastClosingMarks() {
        assertEquals("Puis il est parti.", "Il a dit « Stop. » Puis il est parti."
            .substring(VoiceEdit.lastSentenceStart("Il a dit « Stop. » Puis il est parti.", "fr")!!))
        assertEquals("Then left.", "He said \" Stop. \" Then left."
            .substring(VoiceEdit.lastSentenceStart("He said \" Stop. \" Then left.", "en")!!))
        assertEquals("Then gone.", "He left ( finally. ) Then gone."
            .substring(VoiceEdit.lastSentenceStart("He left ( finally. ) Then gone.", "en")!!))
    }

    @Test fun lastSentenceStartKeepsAnOpeningQuoteWithTheLastSentence() {
        // Currently right and must stay: a quote that opens the last sentence stays with it, and a dot
        // after the closing mark already ends the sentence with nothing to step past.
        assertEquals(9, VoiceEdit.lastSentenceStart("He left. \"Stop.\"", "en")!!)
        assertEquals("Puis il est parti.", "Il a dit « Stop ». Puis il est parti."
            .substring(VoiceEdit.lastSentenceStart("Il a dit « Stop ». Puis il est parti.", "fr")!!))
    }

    // A sentence mark inside a closing quote or bracket still ends its sentence when a gap follows
    // the closing mark: only the last sentence is taken, never the whole field.

    @Test fun lastSentenceStartLooksPastClosingMarksForTheGap() {
        assertEquals("Then left.", "He said \"Stop.\" Then left."
            .substring(VoiceEdit.lastSentenceStart("He said \"Stop.\" Then left.", "en")!!))
        assertEquals("Then ran.", "She yelled \"Stop!\" Then ran."
            .substring(VoiceEdit.lastSentenceStart("She yelled \"Stop!\" Then ran.", "en")!!))
        assertEquals("Then ran.", "She yelled \"Stop?\" Then ran."
            .substring(VoiceEdit.lastSentenceStart("She yelled \"Stop?\" Then ran.", "en")!!))
        assertEquals("Then left.", "(See the note.) Then left."
            .substring(VoiceEdit.lastSentenceStart("(See the note.) Then left.", "en")!!))
        assertEquals("Then left.", "He said “Stop.” Then left."
            .substring(VoiceEdit.lastSentenceStart("He said “Stop.” Then left.", "en")!!))
        assertEquals("Puis il est parti.", "Il a dit «Stop.» Puis il est parti."
            .substring(VoiceEdit.lastSentenceStart("Il a dit «Stop.» Puis il est parti.", "fr")!!))
        assertEquals("Three.", "One. \"Two.\" Three."
            .substring(VoiceEdit.lastSentenceStart("One. \"Two.\" Three.", "en")!!))
    }

    @Test fun lastSentenceStartKeepsWholeQuotedSentencesAsTheyAre() {
        // Currently right and must stay: a one-sentence field goes whole, a quoted sentence last
        // keeps its opening quote, and a dot outside the quote already ended the sentence.
        assertEquals(0, VoiceEdit.lastSentenceStart("He said \"Stop.\"", "en")!!)
        assertEquals(9, VoiceEdit.lastSentenceStart("He left. \"Stop.\"", "en")!!)
        assertEquals("Then left.", "He said \"Stop\". Then left."
            .substring(VoiceEdit.lastSentenceStart("He said \"Stop\". Then left.", "en")!!))
    }

    // A closing mark that doesn't touch its sentence mark is text of its own: it goes alone, never
    // with everything before it.

    @Test fun lastSentenceStartEndsOnAnAbbreviationBeforeACapital() {
        for (language in listOf("en", "fr")) {
            for (text in listOf("He bought eggs, etc. Then left.", "He got a Ph.D. Then left.",
                    "He got a B.Sc. Then left.", "I got an A. Then left.", "We saw the U.S. Then left.",
                    "He works at Acme Inc. Then left.", "He said \"eggs, etc.\" Then left.")) {
                assertEquals("$language $text", "Then left.",
                    text.substring(VoiceEdit.lastSentenceStart(text, language)!!))
            }
        }
    }

    @Test fun lastSentenceStartNeverEndsOnATitleOrAnExample() {
        for (language in listOf("en", "fr")) {
            for (text in listOf("I saw Mr. Smith", "I saw Mrs. Smith", "I saw Dr. Smith",
                    "I saw Mme. Dupont", "Bring fruit, e.g. Apples", "The first one, i.e. Paris",
                    "Un fruit, p.ex. Une figue", "He bought eggs, etc. and left.")) {
                assertEquals("$language $text", 0, VoiceEdit.lastSentenceStart(text, language)!!)
            }
        }
        // Mid-sentence "M." is a title only for a French command: "size M." ends an English sentence.
        assertEquals(0, VoiceEdit.lastSentenceStart("I saw M. Dupont", "fr")!!)
    }

    @Test fun lastSentenceStartKnowsAOneLetterDomain() {
        for (text in listOf("See x.com. Thanks.", "See t.co. Thanks.", "See (x.com. Thanks.")) {
            assertEquals("Thanks.", text.substring(VoiceEdit.lastSentenceStart(text, "en")!!))
        }
        // Initialisms and degrees are not addresses.
        for (text in listOf("He has a Ph.D. in art", "A B.Sc. in art", "Fruit, e.g. figs",
                "Un fruit, p.ex. une figue", "The U.S. team won")) {
            assertEquals(0, VoiceEdit.lastSentenceStart(text, "en")!!)
        }
    }

    @Test fun lastSentenceStartTakesOnlyALooseClosingMarkAtTheEnd() {
        assertEquals(7, VoiceEdit.lastSentenceStart("Hello. )", "en")!!)
        assertEquals(11, VoiceEdit.lastSentenceStart("Great day. \"", "en")!!)
        assertEquals(10, VoiceEdit.lastSentenceStart("One. Two.\n)", "en")!!)
        assertEquals(7, VoiceEdit.lastSentenceStart("Hello. ))", "en")!!)
        // A spaced straight quote is ambiguous: only the mark goes, the sentence stays.
        assertEquals(16, VoiceEdit.lastSentenceStart("He said \" Stop. \"", "en")!!)
    }

    @Test fun lastSentenceStartKeepsAFrenchGuillemetWithItsSentence() {
        for (space in listOf(" ", " ", " ")) {
            assertEquals(0, VoiceEdit.lastSentenceStart("Il a dit « Stop.$space»", "fr")!!)
            assertEquals("Puis il est parti.", "Il a dit « Stop.$space» Puis il est parti."
                .let { it.substring(VoiceEdit.lastSentenceStart(it, "fr")!!) })
        }
        assertEquals(0, VoiceEdit.lastSentenceStart("(He said \"Stop.\")", "en")!!)
    }

    // A bare web domain (no www., scheme or @) ends its sentence like a link does: its own final dot
    // is the sentence's period, not an initialism's dot.

    @Test fun lastSentenceStartTreatsABareDomainAsEndingItsSentence() {
        assertEquals("Thanks.", "See example.com. Thanks."
            .substring(VoiceEdit.lastSentenceStart("See example.com. Thanks.", "en")!!))
        assertEquals("Merci.", "Voir example.com. Merci."
            .substring(VoiceEdit.lastSentenceStart("Voir example.com. Merci.", "fr")!!))
        assertEquals("Merci beaucoup.", "Regarde le site example.com. Merci beaucoup."
            .substring(VoiceEdit.lastSentenceStart("Regarde le site example.com. Merci beaucoup.", "en")!!))
        assertEquals("Thanks.", "See sub.example.co.uk. Thanks."
            .substring(VoiceEdit.lastSentenceStart("See sub.example.co.uk. Thanks.", "en")!!))
    }

    @Test fun lastSentenceStartKeepsInitialismsAndFarDomainsAsTheyAre() {
        // Currently right and must stay: a one-sentence field with an initialism goes whole (a
        // single-letter part keeps the token an initialism, not a domain), and a domain that is not
        // right before the last sentence changes nothing.
        assertEquals(0, VoiceEdit.lastSentenceStart("He got a B.Sc. in 2020.", "en")!!)
        assertEquals(0, VoiceEdit.lastSentenceStart("He got a Ph.D. in 2020.", "en")!!)
        assertEquals(25, VoiceEdit.lastSentenceStart("See example.com. Thanks. Really.", "en")!!)
    }

    // French titles stay abbreviations when the command is English: the text's language is not the
    // command's.

    @Test fun lastSentenceStartKnowsFrenchTitlesUnderAnEnglishCommand() {
        for (title in listOf("M.", "Mme.", "Mlle.")) {
            val text = "Il est parti. $title Dupont est arrivé."
            assertEquals("$title Dupont est arrivé.", text.substring(VoiceEdit.lastSentenceStart(text, "en")!!))
            assertEquals(0, VoiceEdit.lastSentenceStart("$title Dupont est arrivé.", "en")!!)
        }
        assertEquals("M. Dupont est là.", "Il a dit « Non. » M. Dupont est là."
            .substring(VoiceEdit.lastSentenceStart("Il a dit « Non. » M. Dupont est là.", "en")!!))
    }

    @Test fun lastSentenceStartKeepsSingleCapitalsAsSentenceEndsInEnglish() {
        for (text in listOf("I got an A. Then left.", "I take a size M. Then left.", "Ask for J. M. Then left.")) {
            assertEquals("Then left.", text.substring(VoiceEdit.lastSentenceStart(text, "en")!!))
        }
    }

    // Deletion steps: small, nearest the cursor first, never splitting a character as people see it.

    @Test fun deletionStepsCoverTheRangeInSmallSteps() {
        val steps = VoiceEdit.deletionSteps("Hello world", 6)
        assertEquals(5, steps.sumOf { it.chars })
        assertEquals(5, steps.sumOf { it.clusters })
        // Bounded by maxClusters, nearest the cursor first.
        val small = VoiceEdit.deletionSteps("Hello world", 6, maxClusters = 2)
        assertEquals(listOf(2, 2, 1), small.map { it.clusters })
        assertEquals(listOf(2, 2, 1), small.map { it.chars })
        assertEquals(5, small.sumOf { it.chars })
    }

    @Test fun deletionStepsNeverSplitEmoji() {
        // A family emoji is one character as people see it, however many code points it holds.
        val family = "x\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66y"
        val steps = VoiceEdit.deletionSteps(family, 1, maxClusters = 1)
        // Nearest the cursor first: "y", then the whole family in one step.
        assertEquals(listOf(1, 11), steps.map { it.chars })
        assertEquals(listOf(1, 1), steps.map { it.clusters })
        assertEquals(family.length - 1, steps.sumOf { it.chars })
    }

    @Test fun deletionStepsNeverSplitAccents() {
        // "e" + combining acute is one character.
        val steps = VoiceEdit.deletionSteps("cafe\u0301x", 0, maxClusters = 1)
        assertEquals(listOf(1, 1, 1, 2, 1), steps.map { it.chars }.reversed())
        assertEquals(6, steps.sumOf { it.chars })
    }

    @Test fun deletionStepsSnapAMidClusterStartForward() {
        // 👍 is two UTF-16 units; a start inside it deletes less, never half the emoji.
        val steps = VoiceEdit.deletionSteps("a\uD83D\uDC4Db", 2)
        assertEquals(listOf(1), steps.map { it.chars })
        assertEquals("a\uD83D\uDC4D", "a\uD83D\uDC4Db".substring(0, 4 - steps.sumOf { it.chars }))
    }

    @Test fun deletionStepsNothingToDo() {
        assertTrue(VoiceEdit.deletionSteps("abc", 3).isEmpty())
        assertTrue(VoiceEdit.deletionSteps("abc", 5).isEmpty())
        assertTrue(VoiceEdit.deletionSteps("abc", -1).isEmpty())
        assertTrue(VoiceEdit.deletionSteps("", 0).isEmpty())
    }

    // A text ending with a line break: the range runs to the cursor, so the break after the last sentence
    // goes with it, exactly as the trailing spaces do ("One. Two. " -> "Two. " above). A break BEFORE the
    // last sentence stays ("Line one\nLine two" above). Checked against the house word rule below.

    @Test fun lastSentenceStartWithATrailingLineBreak() {
        assertEquals(5, VoiceEdit.lastSentenceStart("One. Two.\n", "en")!!)
        assertEquals("Two.\n", "One. Two.\n".substring(VoiceEdit.lastSentenceStart("One. Two.\n", "en")!!))
        assertEquals(0, VoiceEdit.lastSentenceStart("Hello world.\n", "en")!!)
        assertEquals(10, VoiceEdit.lastSentenceStart("One. Two.\nThree\n", "en")!!)
        assertEquals("Three\n", "One. Two.\nThree\n".substring(VoiceEdit.lastSentenceStart("One. Two.\nThree\n", "en")!!))
        assertEquals(0, VoiceEdit.lastSentenceStart("Hello\n", "en")!!)
        assertNull(VoiceEdit.lastSentenceStart("\n", "en"))
    }

    @Test fun lastSentenceStartWithEmoji() {
        // The emoji after a sentence mark is the last sentence, whole.
        assertEquals(4, VoiceEdit.lastSentenceStart("Hi. \uD83D\uDC4B", "en")!!)
        assertEquals("Hi. ", "Hi. \uD83D\uDC4B".substring(0, VoiceEdit.lastSentenceStart("Hi. \uD83D\uDC4B", "en")!!))
        // A ZWJ family is one character: the whole family, never half of it.
        val family = "Hi. \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        val start = VoiceEdit.lastSentenceStart(family, "en")!!
        assertEquals(4, start)
        val steps = VoiceEdit.deletionSteps(family, start)
        assertEquals(family.length - start, steps.sumOf { it.chars })
        assertEquals(1, steps.sumOf { it.clusters })
        // No gap after the mark, no boundary: the whole text is one sentence.
        assertEquals(0, VoiceEdit.lastSentenceStart("Hi.\uD83D\uDC4B", "en")!!)
    }

    @Test fun lastWordStartMirrorsTheHouseRuleOnALineBreak() {
        // What a held Delete takes (DeleteSlide.wordLengths) includes what sits between the word and the
        // cursor, a line break included; the voice command's range agrees with it.
        for (before in listOf("Hello world\n", "Hello\n", "Hi \n", "One. Two.\n")) {
            val start = VoiceEdit.lastWordStart(before)!!
            assertEquals("house rule agrees on '$before'",
                DeleteSlide.wordLengths(before).first(), before.length - start)
        }
    }

    @Test fun deletionStepsSnapAZwjWordStartForward() {
        // The word rule stops at a ZWJ, inside the family cluster; the steps snap forward past it, so the
        // command does nothing rather than leave half a family emoji behind.
        val family = "Hi. \uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        val wordStart = VoiceEdit.lastWordStart(family)!!
        assertTrue("the word rule stops inside the family", wordStart > 4)
        assertTrue(VoiceEdit.deletionSteps(family, wordStart).isEmpty())
    }
}
